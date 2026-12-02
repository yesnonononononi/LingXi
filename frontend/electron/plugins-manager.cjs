/**
 * 前端插件管理器（Electron 主进程）。
 *
 * <p>插件以目录为单位安装在 `<userData>/plugins/<id>/`，安装来源有两种：用户选中的目录，
 * 或一个 zip 安装包（解压后落成同样的目录形态，所以加载链路只认目录，不关心它怎么来的）。</p>
 *
 * <p>信任边界在「安装」这一步：插件可执行任意脚本，所以只接受用户在系统对话框里亲手选中的路径，
 * 渲染进程只能按 id 读已安装插件，不能传任意路径。</p>
 */
const fs = require('node:fs');
const crypto = require('node:crypto');
const path = require('node:path');
const AdmZip = require('adm-zip');

const PLUGIN_ID_PATTERN = /^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$/;
const SUPPORTED_HOST_API_VERSION = '2';
const SUPPORTED_SCHEMA_VERSION = 3;
const MAX_ENTRY_BYTES = 5 * 1024 * 1024;
const MAX_ASSET_BYTES = 10 * 1024 * 1024;
/** 安装来源记录：跟快照放同一个目录，卸载删目录即一并清掉，不会留孤儿记录。 */
const SOURCE_META_FILE = '.source.json';

/** 包名合法形态：`name` 或 `@scope/name`，与 npm 的宽松规则对齐。 */
const PACKAGE_NAME_PATTERN = /^(?:@[a-z0-9][a-z0-9._-]*\/)?[a-z0-9][a-z0-9._-]*$/i;

/**
 * 已知能力声明。
 *
 * <p>分两类，别混：`native` 是硬门槛（含原生模块或 node 运行时的插件必须声明，安装时要用户
 * 明确确认）；`storage` / `slots` / `settings` 是纯声明 —— 插件本来就能用这些宿主能力，
 * 写出来只是让用户安装前看清它会动什么，不产生额外放行。</p>
 *
 * <p>表外的名字一律拒绝：拼错的能力名不会生效，写进来只会让用户误以为"这个插件被限制了"，
 * 而实际上什么都没挡。新增硬门槛必须同时实现消费方，否则就是假限制。</p>
 */
const KNOWN_PERMISSIONS = ['native', 'window', 'storage', 'slots', 'settings', 'mcp'];

/** 需要安装时明确确认的能力（硬门槛）。其余已知能力只是声明。 */
const CONFIRMABLE_PERMISSIONS = ['native', 'window', 'mcp'];

const WINDOW_ID_PATTERN = /^[a-z0-9][a-z0-9_-]{0,31}$/;
const MAX_PLUGIN_WINDOW_DIMENSION = 1200;
const VALID_WINDOW_PLACEMENTS = new Set(['bottom-right', 'bottom-left', 'top-right', 'top-left', 'center']);
const VALID_CLICK_THROUGH = new Set(['manual', 'always', 'never']);
const VALID_TRAY_TYPES = new Set(['normal', 'checkbox', 'separator']);

/** 依赖扫描上限：插件 deps 目录不该有更多文件，超了说明装错了东西。 */
const MAX_DEP_SCAN_FILES = 4000;

/**
 * zip 安装包上限：挡解压炸弹。
 *
 * <p>按「未压缩总大小」而不是包体积算 —— 几 KB 的 zip 能解出几十 GB，
 * 用压缩后体积做门禁等于没设。条目数一起限，防的是海量小文件把 inode 耗干。</p>
 */
const MAX_ZIP_ENTRIES = 20000;
const MAX_ZIP_FILE_BYTES = 256 * 1024 * 1024;
const MAX_ZIP_TOTAL_BYTES = 512 * 1024 * 1024;
/** 包内可选的自校验清单：`{ files: { "相对路径": "sha256hex" } }`，存在就逐文件强校验。 */
const ZIP_INTEGRITY_FILE = 'integrity.json';


const MIME_BY_EXT = {
  '.js': 'application/javascript; charset=utf-8',
  '.css': 'text/css',
  '.json': 'application/json',
  '.woff2': 'font/woff2',
  '.woff': 'font/woff',
  '.ttf': 'font/ttf',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
  '.svg': 'image/svg+xml',
};

function sanitizePluginId(raw) {
  if (typeof raw !== 'string') return null;
  const trimmed = raw.trim();
  if (!PLUGIN_ID_PATTERN.test(trimmed) || trimmed.includes('..')) return null;
  return trimmed;
}

/** 插件目录内的相对路径：禁止绝对路径、`..` 与隐藏段，防止读到插件目录之外。 */
function sanitizeRelativePath(raw) {
  if (typeof raw !== 'string') return null;
  const normalized = raw.replace(/\\/g, '/').trim().replace(/^\.\//, '');
  if (!normalized || normalized.startsWith('/') || /^[a-zA-Z]:/.test(normalized)) return null;
  const segments = normalized.split('/');
  if (segments.some(seg => !seg || seg === '.' || seg === '..' || seg.startsWith('.'))) return null;
  return normalized;
}

/**
 * 入口形态：`single` 是单文件 ESM（历史形态），`package` 是「构建产物 + 自带 deps」的包形态。
 *
 * <p>必须显式声明而不是猜：包形态允许产物保留 import、由 `lx-plugin://` 解析依赖，
 * 单文件形态禁止一切外部引用。猜错会让一个装坏的插件表现为「能列出来但激活即失败」。</p>
 */
function normalizeModuleKind(raw) {
  if (raw === undefined || raw === null) return 'single';
  if (raw !== 'single' && raw !== 'package') {
    throw new Error(`frontend.module 只能是 single 或 package，收到：${String(raw)}`);
  }
  return raw;
}

/** 插件自带依赖：`{包名: 版本声明}`。宿主不提供任何包，所以这份清单就是解析依据。 */
function normalizeDependencies(raw) {
  if (raw === undefined || raw === null) return {};
  if (typeof raw !== 'object' || Array.isArray(raw)) throw new Error('manifest.json 的 dependencies 必须是对象');
  const result = {};
  for (const [name, declared] of Object.entries(raw)) {
    if (!PACKAGE_NAME_PATTERN.test(name)) throw new Error(`依赖名非法：${name}`);
    if (typeof declared !== 'string' || !declared.trim()) throw new Error(`依赖 ${name} 缺少版本声明`);
    result[name] = declared.trim();
  }
  return result;
}

/** 插件自己的 node 运行时入口（相对插件目录）；声明了才允许起 utilityProcess。 */
function normalizeRuntime(raw) {
  if (raw === undefined || raw === null) return null;
  if (typeof raw !== 'object' || Array.isArray(raw)) throw new Error('manifest.json 的 runtime 必须是对象');
  const node = typeof raw.node === 'string' ? raw.node.trim() : '';
  if (!node) return null;
  const rel = sanitizeRelativePath(node);
  if (!rel) throw new Error(`runtime.node 路径非法：${node}`);
  return {node: rel};
}

/**
 * 能力声明：表外名字直接拒绝。
 *
 * <p>静默忽略未知权限会让插件作者以为申请生效了，实际宿主什么都没做 —— 这类「看着有权限模型、
 * 其实没有」的字段比没有字段更坏。</p>
 */
function normalizePermissions(raw) {
  if (raw === undefined || raw === null) return [];
  if (!Array.isArray(raw)) throw new Error('manifest.json 的 permissions 必须是数组');
  const result = [];
  for (const item of raw) {
    if (typeof item !== 'string') throw new Error('permissions 的元素必须是字符串');
    const name = item.trim();
    if (!KNOWN_PERMISSIONS.includes(name)) {
      throw new Error(`未知权限：${name}（当前支持：${KNOWN_PERMISSIONS.join('、')}）`);
    }
    if (!result.includes(name)) result.push(name);
  }
  return result;
}

/**
 * 版本声明解析：只接受 `*` / `^x.y.z` / `~x.y.z` / `x.y.z`。
 *
 * <p>不实现完整 semver 区间：插件依赖由插件自己随包带，真正的冲突只有「声明了但没装」，
 * 那由存在性校验拦。复杂语法一律报错要求改写，比半吊子解析安全。</p>
 */
function parseVersionRange(declared) {
  const text = String(declared).trim();
  if (text === '*') return {kind: 'any'};
  const caret = text.startsWith('^');
  const tilde = text.startsWith('~');
  const body = caret || tilde ? text.slice(1) : text;
  const match = body.match(/^(\d+)\.(\d+)\.(\d+)/);
  if (!match) throw new Error(`不支持的版本声明：${declared}（只接受 *、^x.y.z、~x.y.z、x.y.z）`);
  return {
    kind: caret ? 'caret' : tilde ? 'tilde' : 'exact',
    version: {major: Number(match[1]), minor: Number(match[2]), patch: Number(match[3])},
  };
}

function compareVersionTriple(left, right) {
  if (left.major !== right.major) return left.major - right.major;
  if (left.minor !== right.minor) return left.minor - right.minor;
  return left.patch - right.patch;
}

/** 实际版本是否满足声明。`^0.x` 锁 minor、`^x` 锁 major，与 npm 的常见预期一致。 */
function satisfiesDeclared(declared, actualVersion) {
  const range = parseVersionRange(declared);
  if (range.kind === 'any') return true;
  const match = String(actualVersion ?? '').match(/^(\d+)\.(\d+)\.(\d+)/);
  if (!match) return false;
  const actual = {major: Number(match[1]), minor: Number(match[2]), patch: Number(match[3])};
  const want = range.version;
  if (range.kind === 'exact') return compareVersionTriple(actual, want) === 0;
  if (range.kind === 'tilde') {
    return actual.major === want.major && actual.minor === want.minor && actual.patch >= want.patch;
  }
  if (want.major > 0) return actual.major === want.major && compareVersionTriple(actual, want) >= 0;
  return actual.major === 0 && actual.minor === want.minor && actual.patch >= want.patch;
}

/**
 * 扫 deps 下是否有原生二进制。
 *
 * <p>扫描上限到了必须**明确报错**，不能当成"没有"：装了 `node-pty` 这种依赖却因为文件多
 * 没扫到，就会绕过 `native` 权限门槛 —— 静默放行比误报更危险。</p>
 *
 * @returns `{found, truncated}`：truncated 表示文件数超限、结论不可信
 */
function scanNativeBinary(dir) {
  const depsDir = path.join(dir, 'deps');
  if (!fs.existsSync(depsDir)) return {found: false, truncated: false};
  let visited = 0;
  const stack = [depsDir];
  while (stack.length > 0) {
    const current = stack.pop();
    let entries;
    try {
      entries = fs.readdirSync(current, {withFileTypes: true});
    } catch {
      continue;
    }
    for (const entry of entries) {
      visited += 1;
      if (visited > MAX_DEP_SCAN_FILES) return {found: false, truncated: true};
      if (entry.isDirectory()) {
        stack.push(path.join(current, entry.name));
      } else if (entry.name.endsWith('.node')) {
        return {found: true, truncated: false};
      }
    }
  }
  return {found: false, truncated: false};
}

function validateWindowSpec(rawSpec, isBuiltin) {
  if (!rawSpec || typeof rawSpec !== 'object' || Array.isArray(rawSpec)) {
    throw new Error('manifest.json 的 contributes.windows 元素必须是对象');
  }
  const winId = typeof rawSpec.id === 'string' ? rawSpec.id.trim() : '';
  if (!WINDOW_ID_PATTERN.test(winId)) {
    throw new Error(`contributes.windows.id 非法：${String(rawSpec.id)}`);
  }
  const entry = sanitizeRelativePath(rawSpec.entry);
  if (!entry) {
    throw new Error(`contributes.windows[${winId}].entry 路径非法：${String(rawSpec.entry)}`);
  }
  const defaultVisible = rawSpec.defaultVisible === true;
  if (isBuiltin && defaultVisible) {
    throw new Error(`内置插件不能在 contributes.windows[${winId}] 中声明 defaultVisible: true`);
  }
  const rawWin = rawSpec.window && typeof rawSpec.window === 'object' && !Array.isArray(rawSpec.window) ? rawSpec.window : {};
  if (rawWin.fullscreen !== undefined || rawWin.fullscreenable === true) {
    throw new Error(`contributes.windows[${winId}] 不允许声明全屏窗口`);
  }
  if (rawWin.webPreferences !== undefined) {
    throw new Error(`contributes.windows[${winId}] 不允许自定义 webPreferences`);
  }
  if (rawWin.alwaysOnTop !== undefined && typeof rawWin.alwaysOnTop !== 'boolean') {
    throw new Error(`contributes.windows[${winId}].window.alwaysOnTop 必须是布尔值`);
  }
  for (const dimKey of ['width', 'height']) {
    if (rawWin[dimKey] !== undefined) {
      const val = Number(rawWin[dimKey]);
      if (!Number.isFinite(val) || val <= 0 || val > MAX_PLUGIN_WINDOW_DIMENSION) {
        throw new Error(`contributes.windows[${winId}].window.${dimKey} 必须在 1..${MAX_PLUGIN_WINDOW_DIMENSION} 之间`);
      }
    }
  }
  if (rawWin.placement !== undefined && !VALID_WINDOW_PLACEMENTS.has(rawWin.placement)) {
    throw new Error(`contributes.windows[${winId}].window.placement 非法：${String(rawWin.placement)}`);
  }
  if (rawWin.clickThrough !== undefined && !VALID_CLICK_THROUGH.has(rawWin.clickThrough)) {
    throw new Error(`contributes.windows[${winId}].window.clickThrough 非法：${String(rawWin.clickThrough)}`);
  }
  return winId;
}

function validateTrayItems(rawTray, declaredWindowIds) {
  const seenIds = new Set();
  for (const item of rawTray) {
    if (!item || typeof item !== 'object' || Array.isArray(item)) {
      throw new Error('manifest.json 的 contributes.tray 元素必须是对象');
    }
    const type = item.type === undefined ? 'normal' : item.type;
    if (!VALID_TRAY_TYPES.has(type)) {
      throw new Error(`contributes.tray.type 非法：${String(item.type)}`);
    }
    if (type === 'separator') continue;
    const itemId = typeof item.id === 'string' ? item.id.trim() : '';
    const label = typeof item.label === 'string' ? item.label.trim() : '';
    const target = typeof item.target === 'string' ? item.target.trim() : '';
    if (!itemId || !label || !target) {
      throw new Error('contributes.tray 非分隔项必须提供 id、label 与 target');
    }
    if (seenIds.has(itemId)) {
      throw new Error(`contributes.tray 存在重复 id：${itemId}`);
    }
    seenIds.add(itemId);
    if (target.startsWith('window:')) {
      const winId = target.slice('window:'.length);
      if (!declaredWindowIds.has(winId)) {
        throw new Error(`contributes.tray[${itemId}] 引用了未声明的窗口 id：${winId}`);
      }
    } else if (!target.startsWith('command:') || target.length <= 'command:'.length) {
      throw new Error(`contributes.tray[${itemId}].target 必须是 window:<id> 或 command:<name>`);
    }
  }
}

function validateContributes(raw, permissions, isBuiltin) {
  if (raw === undefined) return {};
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error('manifest.json 的 contributes 必须是对象');
  }
  const arrayKeys = ['themes', 'settings.section', 'commands', 'canvasImage', 'keybindings', 'windows', 'tray'];
  for (const key of arrayKeys) {
    if (raw[key] !== undefined && !Array.isArray(raw[key])) {
      throw new Error(`manifest.json 的 contributes.${key} 必须是数组`);
    }
  }
  const declaredWindowIds = new Set();
  if (Array.isArray(raw.windows) && raw.windows.length > 0) {
    if (!permissions.includes('window')) {
      throw new Error('声明了 contributes.windows 的插件必须在 permissions 中申请 window 权限');
    }
    for (const spec of raw.windows) {
      const winId = validateWindowSpec(spec, isBuiltin);
      if (declaredWindowIds.has(winId)) {
        throw new Error(`contributes.windows 存在重复 id：${winId}`);
      }
      declaredWindowIds.add(winId);
    }
  }
  if (Array.isArray(raw.tray) && raw.tray.length > 0) {
    validateTrayItems(raw.tray, declaredWindowIds);
  }
  return raw;
}

/** 校验并归一化 manifest（默认只接受 v3；需显式传入 allowV2:true 才兼容 v2）。 */
function normalizeManifest(raw, options = {}) {
  const allowV2 = options.allowV2 === true;
  if (!raw || typeof raw !== 'object') return null;
  const id = sanitizePluginId(raw.id);
  const name = typeof raw.name === 'string' ? raw.name.trim() : '';
  const version = typeof raw.version === 'string' ? raw.version.trim() : '';
  if (!id || !name || !version) return null;

  if (raw.schemaVersion === SUPPORTED_SCHEMA_VERSION) {
    if (raw.backend !== undefined && raw.backend !== null) {
      throw new Error('本版本暂不支持后端插件');
    }
    const rawMain = raw.frontend && typeof raw.frontend === 'object' ? raw.frontend.main : undefined;
    let main = null;
    if (rawMain !== undefined) {
      main = sanitizeRelativePath(rawMain);
      if (!main) return null;
    }
    // styles 是清单声明的构建产物样式表；缺失不算错（手写单文件插件自己注入样式）
    const rawStyles = raw.frontend && typeof raw.frontend === 'object' ? raw.frontend.styles : undefined;
    let styles = null;
    if (rawStyles !== undefined) {
      styles = sanitizeRelativePath(rawStyles);
      if (!styles) return null;
    }
    const permissions = normalizePermissions(raw.permissions);
    const isBuiltin = raw.builtin === true;
    const contributes = validateContributes(raw.contributes, permissions, isBuiltin);
    const rawFrontend = raw.frontend && typeof raw.frontend === 'object' ? raw.frontend : {};
    const rawEngine = raw.engine && typeof raw.engine === 'object' && !Array.isArray(raw.engine) ? raw.engine : {};
    return {
      schemaVersion: SUPPORTED_SCHEMA_VERSION,
      id,
      name,
      version,
      main,
      styles,
      hostApiVersion: '3',
      publisher: typeof raw.publisher === 'string' ? raw.publisher.trim() : '',
      description: typeof raw.description === 'string' ? raw.description.trim() : '',
      author: typeof raw.author === 'string' ? raw.author.trim() : '',
      contributes,
      module: normalizeModuleKind(rawFrontend.module),
      dependencies: normalizeDependencies(raw.dependencies),
      runtime: normalizeRuntime(raw.runtime),
      engine: {electron: typeof rawEngine.electron === 'string' ? rawEngine.electron.trim() : ''},
      permissions,
      // 内置身份由清单自己声明：随应用根分发不等于内置（仓库里还躺着本地实验插件）
      builtin: isBuiltin,
      legacyV2: false,
    };
  }

  if (raw.schemaVersion !== undefined) {
    return null;
  }

  if (!allowV2) {
    throw new Error('该插件为旧协议（v2），请升级到 v3');
  }

  const main = sanitizeRelativePath(typeof raw.main === 'string' ? raw.main : 'index.js');
  if (!main) return null;
  const hostApiVersion = typeof raw.hostApiVersion === 'string' ? raw.hostApiVersion.trim() : SUPPORTED_HOST_API_VERSION;
  if (hostApiVersion !== SUPPORTED_HOST_API_VERSION) return null;
  return {
    id,
    name,
    version,
    main,
    styles: null,
    hostApiVersion,
    description: typeof raw.description === 'string' ? raw.description.trim() : '',
    author: typeof raw.author === 'string' ? raw.author.trim() : '',
    module: 'single',
    dependencies: {},
    runtime: null,
    engine: {electron: ''},
    permissions: [],
    builtin: false,
  };
}

function readManifestFromDir(dir, options = {}) {
  const resolvedDir = path.resolve(dir);
  const manifestPath = path.join(resolvedDir, 'manifest.json');
  if (!fs.existsSync(manifestPath)) throw new Error(`目录中缺少 manifest.json：${dir}`);
  const manifest = normalizeManifest(JSON.parse(fs.readFileSync(manifestPath, 'utf8')), options);
  if (!manifest) throw new Error(`manifest.json 缺少 id / name / version，或协议版本不兼容`);
  if (manifest.main) {
    const entryPath = path.resolve(resolvedDir, manifest.main);
    if (!entryPath.startsWith(resolvedDir + path.sep) || !fs.existsSync(entryPath) || !fs.statSync(entryPath).isFile()) {
      throw new Error(`插件入口文件不存在：${manifest.main}`);
    }
    const realDir = fs.realpathSync(resolvedDir);
    const realEntry = fs.realpathSync(entryPath);
    if (!realEntry.startsWith(realDir + path.sep)) {
      throw new Error(`插件入口路径越界：${manifest.main}`);
    }
  }
  return manifest;
}

/**
 * 读插件目录内的安装来源记录。
 *
 * <p>记录里除了来源还要存**安装时用户确认过的 permissions**：manifest 是插件自己写的，
 * 以它为准等于让插件自己给自己提权。加载时以这份快照为准，两边不一致要告警。</p>
 */
function readSourceMetaIn(dir) {
  const metaPath = path.join(dir, SOURCE_META_FILE);
  if (!fs.existsSync(metaPath)) return null;
  try {
    const raw = JSON.parse(fs.readFileSync(metaPath, 'utf8'));
    const sourceDir = typeof raw?.sourceDir === 'string' ? raw.sourceDir.trim() : '';
    const zipPath = typeof raw?.zipPath === 'string' ? raw.zipPath.trim() : '';
    if (!sourceDir && !zipPath) return null;
    return {
      type: sourceDir ? 'dir' : 'zip',
      sourceDir: sourceDir ? path.resolve(sourceDir) : '',
      zipPath,
      zipSha256: typeof raw?.zipSha256 === 'string' ? raw.zipSha256 : '',
      permissions: Array.isArray(raw?.permissions) ? raw.permissions.filter(item => typeof item === 'string') : [],
      installedAt: typeof raw?.installedAt === 'string' ? raw.installedAt : '',
    };
  } catch {
    return null;
  }
}

/** 写来源记录：必须在快照整体落盘之后写，否则会被下一次整目录替换覆盖掉。 */
function writeSourceMeta(dir, meta) {
  const payload = {
    sourceDir: meta.sourceDir ? path.resolve(meta.sourceDir) : '',
    zipPath: meta.zipPath ?? '',
    zipSha256: meta.zipSha256 ?? '',
    permissions: Array.isArray(meta.permissions) ? meta.permissions : [],
    installedAt: new Date().toISOString(),
  };
  fs.writeFileSync(path.join(dir, SOURCE_META_FILE), `${JSON.stringify(payload, null, 2)}\n`);
}

/**
 * 插件加载前的一次性体检：清单 + 自带依赖 + node 运行时 + 能力声明。
 *
 * <p>任何一项不过就整体失败，不返回「部分可用」：半注册的插件会抢到槽位却渲染不出内容,
 * 用户看到的是空白面板而不是「这个插件坏了」。`code` 供界面分支，`message` 直接给人看。</p>
 *
 * <p>permissions 以安装记录为准：manifest 是插件自己写的，让它按自己写的权限跑，
 * 等于把"安装时用户确认过什么"这一步彻底作废。</p>
 */
function inspectPluginAt(dir) {
  const errors = [];
  const warnings = [];
  let manifest;
  try {
    manifest = readManifestFromDir(dir);
  } catch (err) {
    return {
      ok: false,
      manifest: null,
      deps: {},
      runtime: null,
      nativeBinary: false,
      warnings,
      errors: [{code: 'MANIFEST_INVALID', message: err instanceof Error ? err.message : String(err)}],
    };
  }

  const meta = readSourceMetaIn(dir);
  if (meta && meta.permissions.length > 0) {
    const declared = [...manifest.permissions].sort().join(',');
    const confirmed = [...meta.permissions].sort().join(',');
    if (declared !== confirmed) {
      warnings.push(`manifest 的 permissions 与安装时确认的不一致，已按安装记录执行（${confirmed}）`);
    }
    manifest = {...manifest, permissions: meta.permissions.slice()};
  }

  const deps = {};
  // 形态配错时依赖检查没有意义：先给出"该怎么改"，别让用户先去装一堆用不上的包
  if (manifest.module !== 'package' && Object.keys(manifest.dependencies).length > 0) {
    errors.push({code: 'MODULE_KIND', message: '声明了 dependencies 就必须设置 frontend.module = "package"'});
    return {ok: false, manifest, deps, runtime: null, nativeBinary: false, warnings, errors};
  }
  for (const [name, declared] of Object.entries(manifest.dependencies)) {
    const depDir = path.join(dir, 'deps', 'node_modules', ...name.split('/'));
    const pkgPath = path.join(depDir, 'package.json');
    if (!fs.existsSync(pkgPath)) {
      errors.push({
        code: 'DEP_MISSING',
        message: `插件 ${manifest.id} 声明了依赖 ${name}@${declared}，但 deps/node_modules 下没有安装`,
      });
      continue;
    }
    let actual = null;
    try {
      actual = JSON.parse(fs.readFileSync(pkgPath, 'utf8')).version ?? null;
    } catch {
      actual = null;
    }
    let versionOk = false;
    try {
      versionOk = satisfiesDeclared(declared, actual);
    } catch (err) {
      errors.push({code: 'DEP_VERSION_SYNTAX', message: err instanceof Error ? err.message : String(err)});
      continue;
    }
    if (!versionOk) {
      errors.push({code: 'DEP_VERSION', message: `依赖 ${name} 声明 ${declared}，实际 ${actual ?? '未知'}`});
    }
    deps[name] = {
      declared,
      actual,
      path: path.relative(dir, depDir).split(path.sep).join('/'),
    };
  }

  let runtime = null;
  if (manifest.runtime?.node) {
    const runtimePath = path.join(dir, manifest.runtime.node);
    if (!fs.existsSync(runtimePath) || !fs.statSync(runtimePath).isFile()) {
      errors.push({code: 'RUNTIME_MISSING', message: `runtime.node 指向的文件不存在：${manifest.runtime.node}`});
    } else {
      runtime = {entry: manifest.runtime.node};
    }
  }

  const nativeScan = scanNativeBinary(dir);
  const nativeBinary = nativeScan.found;
  if (nativeScan.truncated) {
    errors.push({
      code: 'DEP_SCAN_LIMIT',
      message: `插件 ${manifest.id} 的 deps 目录文件数超过扫描上限 ${MAX_DEP_SCAN_FILES}，无法确认是否含原生模块（请精简依赖后重试）`,
    });
  }
  if ((nativeBinary || runtime) && !manifest.permissions.includes('native')) {
    errors.push({
      code: 'PERMISSION_REQUIRED',
      message: `插件 ${manifest.id} 包含原生模块或 node 运行时，必须在 manifest.permissions 声明 native，并重新安装确认`,
    });
  }

  if (manifest.module !== 'package' && Object.keys(manifest.dependencies).length > 0) {
    errors.push({code: 'MODULE_KIND', message: '声明了 dependencies 就必须设置 frontend.module = "package"'});
  }
  if (manifest.module === 'package' && !manifest.main) {
    errors.push({code: 'ENTRY_MISSING', message: '包形态插件必须声明 frontend.main'});
  }

  return {ok: errors.length === 0, manifest, deps, runtime, nativeBinary, warnings, errors};
}

function listInstalledPlugins(pluginsRoot) {
  if (!fs.existsSync(pluginsRoot)) return [];
  const result = [];
  for (const dirent of fs.readdirSync(pluginsRoot, { withFileTypes: true })) {
    if (!dirent.isDirectory() || dirent.name.startsWith('.')) continue;
    try {
      const dir = path.join(pluginsRoot, dirent.name);
      const manifest = readManifestFromDir(dir);
      if (manifest.id !== dirent.name) continue;
      // 来源只给界面判断「能不能刷新快照」并显示出处，不参与插件加载。
      const meta = readSourceMetaIn(dir);
      result.push({...manifest, sourceDir: meta?.sourceDir ?? '', sourceType: meta?.type ?? '', builtin: false, removable: true});
    } catch {
      // 单个坏插件不影响其余插件列出
    }
  }
  return result;
}

/**
 * 扫内置根下每个目录的清单（只读 manifest.json，不判产物）。
 *
 * <p>目录名必须等于清单 id，否则这份目录不受管；单个坏清单跳过，不拦应用启动。</p>
 */
function readBuiltinManifests(builtinRoot) {
  if (!builtinRoot || !fs.existsSync(builtinRoot)) return [];
  const result = [];
  for (const dirent of fs.readdirSync(builtinRoot, { withFileTypes: true })) {
    if (!dirent.isDirectory() || dirent.name.startsWith('.')) continue;
    try {
      const dir = path.join(builtinRoot, dirent.name);
      const manifest = readManifestFromDir(dir);
      if (manifest.id !== dirent.name) continue;
      result.push({ id: manifest.id, dir, manifest });
    } catch {
      // 内置插件坏掉不该拦住应用启动，交给渲染层少一个能力
    }
  }
  return result;
}

/**
 * 列出随包分发的内置插件。
 *
 * <p>布局与已安装快照一致（`<id>/manifest.json` + `dist/`），所以能共用同一套清单校验；
 * 区别是**不复制**：内置根在 `resources/` 下，是应用自身只读资源，不需要经过安装对话框那道信任边界。</p>
 *
 * <p>产物缺失的目录直接不列：开发态内置根就是仓库 `plugins/`，没 build 的插件进去只会让激活阶段抛错。
 * 「改了源码忘了 build」不靠这里防，靠产物门禁 C-7 把提交拦下来。</p>
 */
function listBuiltinPlugins(builtinRoot) {
  const result = [];
  for (const { id, dir, manifest } of readBuiltinManifests(builtinRoot)) {
    // 清单归一化后入口字段是 `main`（不是原始 frontend.main），指向 dist/index.js
    const entry = manifest.main;
    if (!entry || !fs.existsSync(path.join(dir, entry))) {
      console.warn(`内置插件跳过: id=${id}, reason=产物缺失，先跑 npm run plugins:build`);
      continue;
    }
    result.push({ ...manifest, sourceDir: '', builtin: manifest.builtin === true, removable: false });
  }
  return result;
}

/** 预置插件 id 由内核占用：用户装同名插件会顶掉受信身份，安装阶段直接拒绝。 */
function assertNotBuiltinId(builtinRoot, id) {
  if (!builtinRoot) return;
  const dir = path.join(path.resolve(builtinRoot), id);
  if (fs.existsSync(dir)) throw new Error(`插件 ID ${id} 已被随应用预置的插件占用，请改名后再安装`);
}

/**
 * 按 id 定位插件目录：内置优先。
 *
 * <p>内置优先不是偏好问题：受信插件要拿到写盘与 MCP 通道，若允许已安装副本用同一个 id 顶掉它，
 * 等于让一份用户可改的代码继承受信身份。</p>
 */
function resolvePluginDir(builtinRoot, pluginsRoot, rawId) {
  const id = sanitizePluginId(rawId);
  if (!id) throw new Error('插件 ID 非法');
  if (builtinRoot) {
    const builtinDir = path.resolve(builtinRoot, id);
    if (builtinDir.startsWith(path.resolve(builtinRoot) + path.sep) && fs.existsSync(builtinDir)) {
      return { dir: builtinDir, builtin: true };
    }
  }
  return { dir: resolveInstalledDir(pluginsRoot, id), builtin: false };
}

function resolveInstalledDir(pluginsRoot, rawId) {
  const id = sanitizePluginId(rawId);
  if (!id) throw new Error('插件 ID 非法');
  const root = path.resolve(pluginsRoot);
  const dir = path.resolve(root, id);
  if (!dir.startsWith(root + path.sep) || !fs.existsSync(dir)) throw new Error(`插件未安装：${id}`);
  return dir;
}

/** 读清单声明的可选文本文件（样式表）：缺失、越界或不是文件都当作「没有」，不阻断入口加载。 */
function readOptionalTextFile(dir, rel, maxBytes, label) {
  if (!rel) return '';
  const filePath = path.resolve(dir, rel);
  if (!filePath.startsWith(dir + path.sep) || !fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) return '';
  if (fs.statSync(filePath).size > maxBytes) throw new Error(`${label}超过大小上限：${rel}`);
  return fs.readFileSync(filePath, 'utf8');
}

function readEntrySourceAt(dir) {
  const manifest = readManifestFromDir(dir);
  const styles = readOptionalTextFile(dir, manifest.styles, MAX_ASSET_BYTES, '插件样式文件');
  if (!manifest.main) {
    return { manifest, source: '', styles };
  }
  const entryPath = path.resolve(dir, manifest.main);
  if (fs.statSync(entryPath).size > MAX_ENTRY_BYTES) throw new Error('插件入口文件超过 5MB');
  return { manifest, source: fs.readFileSync(entryPath, 'utf8'), styles };
}

/** 插件资源转成 data URL：渲染进程按相对路径取字体、图片，不暴露真实磁盘路径。 */
function readAssetDataUrlAt(dir, rawRelPath) {
  const rel = sanitizeRelativePath(rawRelPath);
  if (!rel) throw new Error(`插件资源路径非法：${String(rawRelPath ?? '')}`);
  const filePath = path.resolve(dir, rel);
  if (!filePath.startsWith(dir + path.sep) || !fs.existsSync(filePath) || !fs.statSync(filePath).isFile()) {
    throw new Error(`插件资源不存在：${rel}`);
  }
  const realDir = fs.realpathSync(dir);
  const realFile = fs.realpathSync(filePath);
  if (!realFile.startsWith(realDir + path.sep)) {
    throw new Error(`插件资源路径越界：${rel}`);
  }
  if (fs.statSync(filePath).size > MAX_ASSET_BYTES) throw new Error(`插件资源超过 10MB：${rel}`);
  const mime = MIME_BY_EXT[path.extname(rel).toLowerCase()] ?? 'application/octet-stream';
  return `data:${mime};base64,${fs.readFileSync(filePath).toString('base64')}`;
}

/** 已安装插件视角的入口读取：内部仍走 `*At`，测试与旧调用方不用改签名。 */
function readEntrySource(pluginsRoot, rawId) {
  return readEntrySourceAt(resolveInstalledDir(pluginsRoot, rawId));
}

function readAssetDataUrl(pluginsRoot, rawId, rawRelPath) {
  return readAssetDataUrlAt(resolveInstalledDir(pluginsRoot, rawId), rawRelPath);
}

/**
 * 从源目录安装：拷到临时目录 → 旧快照换成 `.trash-*` 让位 → 新快照 rename 进来 → 删 trash。
 *
 * <p>不能用「rmSync 旧目录再 rename 新目录」：Windows 上删除大目录可能被 EPERM 或杀软占用
 * 中途打断，删了一半再失败就留下半个快照。两次同盘 rename 都是目录项改名，不会半途而废，
 * 所以任一步失败时旧快照都还完整；最坏情况只多一个 `.trash-*` 垃圾目录可手动清理。</p>
 */
/**
 * zip 条目名归一成 posix 相对路径。
 *
 * <p>和插件内相对路径规则不同：这里允许点开头的段（`.bin`、`.source.json` 都是合法的依赖内容），
 * 但仍然拒绝绝对路径与 `..` —— 条目名是攻击者可控的，`../../` 就是 zip slip。</p>
 */
function normalizeZipEntryName(raw) {
  const unified = String(raw).replace(/\\/g, '/').trim();
  if (unified.startsWith('/') || /^[a-zA-Z]:/.test(unified)) {
    throw new Error(`安装包条目使用了绝对路径：${raw}`);
  }
  const parts = [];
  for (const segment of unified.split('/')) {
    if (segment === '' || segment === '.') continue;
    if (segment === '..') throw new Error(`安装包条目存在路径穿越：${raw}`);
    parts.push(segment);
  }
  if (parts.length === 0) throw new Error(`安装包条目名为空：${raw}`);
  return parts.join('/');
}

/**
 * 条目类型校验：只放行普通文件与目录。
 *
 * <p>zip 里能塞符号链接（unix mode 的 S_IFLNK），解出来就指向目标机器上的任意路径；
 * 后面按路径写文件的校验全都失效，因为链接本身就在目标目录内。</p>
 *
 * <p>不看 `made` 里的平台标记：标记是打包方写的，而 attr 高 16 位在各种打包器里都放 unix mode，
 * 按平台跳过检查等于给了一个「声明自己是 DOS 就能塞链接」的后门。没有类型位（0）才放行。</p>
 */
function assertRegularZipEntry(entry, name) {
  if (entry.isDirectory) return;
  const size = entry.header?.size;
  if (typeof size !== 'number' || size < 0) throw new Error(`安装包条目大小非法：${name}`);
  const fileType = ((entry.attr ?? 0) >>> 16) & 0xf000;
  if (fileType === 0 || fileType === 0x8000) return;
  if (fileType === 0xa000) throw new Error(`安装包条目是符号链接，已拒绝：${name}`);
  throw new Error(`安装包条目不是普通文件（mode=${fileType.toString(8)}）：${name}`);
}

/** 打开安装包并做全量条目校验，返回「解压计划」，此时还不动磁盘。 */
function readZipPlan(zipPath) {
  let entries;
  try {
    entries = new AdmZip(zipPath).getEntries();
  } catch (err) {
    throw new Error(`无法读取安装包：${err instanceof Error ? err.message : String(err)}`);
  }
  if (entries.length === 0) throw new Error('安装包是空的');
  if (entries.length > MAX_ZIP_ENTRIES) {
    throw new Error(`安装包条目过多：${entries.length} 个，上限 ${MAX_ZIP_ENTRIES}`);
  }
  const plan = [];
  let total = 0;
  for (const entry of entries) {
    const name = normalizeZipEntryName(entry.entryName);
    assertRegularZipEntry(entry, name);
    const size = Number(entry.header?.size ?? 0);
    if (size > MAX_ZIP_FILE_BYTES) throw new Error(`安装包内单个文件过大：${name}`);
    total += size;
    if (total > MAX_ZIP_TOTAL_BYTES) {
      throw new Error(`安装包解压后体积过大：已超过上限 ${Math.round(MAX_ZIP_TOTAL_BYTES / 1024 / 1024)}MB`);
    }
    plan.push({name, size, isDirectory: entry.isDirectory, entry});
  }
  return plan;
}

/** 顶层目录必须唯一：多根目录说明打包时选错了范围，装进去会散成一堆没有归属的文件。 */
function resolveZipRoot(plan) {
  const roots = new Set(plan.map(item => item.name.split('/')[0]));
  if (roots.size !== 1) {
    throw new Error(`插件包顶层必须是单一目录，实际有 ${roots.size} 个：${[...roots].sort().join('、')}`);
  }
  return [...roots][0];
}

/** 从计划里读清单，并校验"顶层目录名 == 插件 ID"这条换身份的硬约束。 */
function readZipManifest(plan, root) {
  const entry = plan.find(item => item.name === `${root}/manifest.json`);
  if (!entry || entry.isDirectory) throw new Error(`插件包缺少 ${root}/manifest.json`);
  let raw;
  try {
    raw = JSON.parse(entry.entry.getData().toString('utf8'));
  } catch (err) {
    throw new Error(`安装包里的 manifest.json 无法解析：${err instanceof Error ? err.message : String(err)}`);
  }
  const manifest = normalizeManifest(raw);
  if (manifest.id !== root) {
    throw new Error(`插件包顶层目录名 ${root} 与清单 ID ${manifest.id} 不一致，请重新打包`);
  }
  return manifest;
}

/** 解压到目标目录：逐条按解析后的绝对路径校验，任何一条落点跑出去就整包失败。 */
function extractZipPlan(plan, root, targetDir) {
  const base = path.resolve(targetDir);
  for (const item of plan) {
    const rel = item.name.slice(root.length + 1);
    if (!rel) continue;
    const target = path.resolve(base, rel);
    if (!target.startsWith(base + path.sep)) {
      throw new Error(`安装包条目会写到目标目录之外：${item.name}`);
    }
    if (item.isDirectory) {
      fs.mkdirSync(target, {recursive: true});
      continue;
    }
    fs.mkdirSync(path.dirname(target), {recursive: true});
    const data = item.entry.getData();
    // header 里的 size 是打包方写的，可能撒谎；落盘前按真实字节再挡一次。
    if (data.length > MAX_ZIP_FILE_BYTES) throw new Error(`安装包内单个文件过大：${item.name}`);
    fs.writeFileSync(target, data);
  }
}

/** 包内自带 integrity.json 时逐文件比对 sha256；没有就跳过（自校验是可选增强，不是安装前提）。 */
function verifyZipIntegrity(dir) {
  const manifestPath = path.join(dir, ZIP_INTEGRITY_FILE);
  if (!fs.existsSync(manifestPath)) return;
  let raw;
  try {
    raw = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  } catch (err) {
    throw new Error(`integrity.json 无法解析：${err instanceof Error ? err.message : String(err)}`);
  }
  const files = raw?.files;
  if (!files || typeof files !== 'object' || Array.isArray(files)) {
    throw new Error('integrity.json 格式错误：缺少 files 映射');
  }
  const base = path.resolve(dir);
  for (const [rel, expected] of Object.entries(files)) {
    const target = path.resolve(base, rel);
    if (!target.startsWith(base + path.sep)) throw new Error(`integrity.json 里的路径非法：${rel}`);
    if (!fs.existsSync(target)) throw new Error(`integrity.json 声明的文件不存在：${rel}`);
    const actual = crypto.createHash('sha256').update(fs.readFileSync(target)).digest('hex');
    if (actual !== String(expected).toLowerCase()) throw new Error(`文件校验失败：${rel}`);
  }
}

function sha256File(file) {
  return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}

/**
 * 把准备好的临时目录换入插件根，旧快照先挪到 `.trash-*`。
 *
 * <p>换入失败必须把旧目录改回原名，否则插件会凭空消失；`.trash-*` 不匹配插件目录规则，
 * 删不掉也不算安装失败。</p>
 */
function swapPluginDir(pluginsRoot, id, tempDir) {
  const targetDir = path.resolve(pluginsRoot, id);
  const trashDir = path.resolve(pluginsRoot, `.trash-${id}-${Date.now()}`);
  const hasOld = fs.existsSync(targetDir);
  try {
    if (hasOld) fs.renameSync(targetDir, trashDir);
    fs.renameSync(tempDir, targetDir);
  } catch (err) {
    if (hasOld && !fs.existsSync(targetDir)) {
      try {
        fs.renameSync(trashDir, targetDir);
      } catch {
        // 旧目录也改不回来时只能留一个 `.trash-*`：报错信息里带上路径，交给用户手动恢复。
        err.message = `${err.message}（旧快照保留在 ${trashDir}）`;
      }
    }
    fs.rmSync(tempDir, {recursive: true, force: true});
    throw err;
  }
  fs.rmSync(trashDir, {recursive: true, force: true});
}

/**
 * 从 zip 安装包安装插件。
 *
 * <p>顺序是刻意的：先把整个包验完再落盘，落盘后再体检一次。装完才发现缺依赖等于让用户
 * 先去点开面板看空白，不如安装当场拒绝。</p>
 *
 * <p>`confirmedPermissions` 是用户在前端确认过的能力清单；少确认一个就拒绝，
 * 因为 manifest 是插件自己写的，让它按自己写的权限跑等于安装确认这一步不存在。</p>
 */
function installFromZip(pluginsRoot, zipPath, options = {}) {
  const source = path.resolve(zipPath);
  if (!fs.existsSync(source) || !fs.statSync(source).isFile()) {
    throw new Error(`安装包不存在：${source}`);
  }
  const plan = readZipPlan(source);
  const root = resolveZipRoot(plan);
  const manifest = readZipManifest(plan, root);
  const confirmed = Array.isArray(options.confirmedPermissions) ? options.confirmedPermissions : null;
  if (confirmed) {
    // 只对硬门槛校验：storage/slots/settings 是纯声明，用户不必逐个勾
    const missing = manifest.permissions.filter(
      item => CONFIRMABLE_PERMISSIONS.includes(item) && !confirmed.includes(item),
    );
    if (missing.length > 0) {
      throw new Error(`插件 ${manifest.id} 需要未确认的能力：${missing.join('、')}，请重新确认后再安装`);
    }
  }
  fs.mkdirSync(pluginsRoot, {recursive: true});
  const tempDir = path.resolve(pluginsRoot, `.tmp-${manifest.id}-${Date.now()}`);
  try {
    extractZipPlan(plan, root, tempDir);
    verifyZipIntegrity(tempDir);
    const inspected = inspectPluginAt(tempDir);
    if (!inspected.ok) {
      const first = inspected.errors[0];
      throw new Error(`插件包体检不通过（${first.code}）：${first.message}`);
    }
    writeSourceMeta(tempDir, {
      zipPath: source,
      zipSha256: sha256File(source),
      permissions: manifest.permissions,
    });
  } catch (err) {
    fs.rmSync(tempDir, {recursive: true, force: true});
    throw err;
  }
  swapPluginDir(pluginsRoot, manifest.id, tempDir);
  return manifest;
}

/**
 * 只读安装包摘要：给前端弹「这个包要什么权限」用，此步不安装也不落盘。
 */
function previewZipPackage(zipPath) {
  const plan = readZipPlan(zipPath);
  const root = resolveZipRoot(plan);
  const manifest = readZipManifest(plan, root);
  const bytes = plan.reduce((sum, item) => sum + item.size, 0);
  return {
    manifest,
    zipPath: path.resolve(zipPath),
    entryCount: plan.length,
    totalBytes: bytes,
    hasIntegrity: plan.some(item => item.name === `${root}/${ZIP_INTEGRITY_FILE}`),
  };
}

/** 从目录安装：拷一份完整快照，本机开发态改完可以再刷。 */
function installFromDir(pluginsRoot, sourceDir) {
  const source = path.resolve(sourceDir);
  const manifest = readManifestFromDir(source);
  const targetDir = path.resolve(pluginsRoot, manifest.id);
  if (targetDir.startsWith(source + path.sep)) {
    throw new Error('不能从包含插件目录的父目录直接安装');
  }
  if (source === targetDir) return manifest;
  fs.mkdirSync(pluginsRoot, {recursive: true});
  const tempDir = path.resolve(pluginsRoot, `.tmp-${manifest.id}-${Date.now()}`);
  // 依赖目录整棵放行：`.bin`、`.pnp.cjs` 这类点开头条目是依赖的一部分，被过滤掉就是"装好了但跑不起来"。
  const depsRoot = path.join(source, 'deps');
  try {
    fs.cpSync(source, tempDir, {
      recursive: true,
      filter: src => {
        if (src === source) return true;
        if (src === depsRoot || src.startsWith(depsRoot + path.sep)) return true;
        return !path.basename(src).startsWith('.');
      },
    });
    // 来源记录写进临时目录：换入后它就是完整快照，不必在 target 上再补一次写（那一步失败会留下无 meta 的快照）。
    writeSourceMeta(tempDir, {sourceDir: source, permissions: manifest.permissions});
  } catch (err) {
    fs.rmSync(tempDir, {recursive: true, force: true});
    throw err;
  }
  swapPluginDir(pluginsRoot, manifest.id, tempDir);
  return manifest;
}

/**
 * 用安装时记录的源目录重刷快照（开发态改完插件不必手点两次「从目录安装」）。
 *
 * <p>三条硬校验，防的不是手滑而是串包：没有来源记录 → 直接拒绝，不静默退化成「重新扫描清单」；
 * 源目录不存在 → 明确报路径，旧快照保持可用；源清单 id 与安装目录 id 不一致 → 拒绝，
 * 否则等于把另一个插件的代码塞进这个身份里跑。</p>
 */
function refreshFromSource(pluginsRoot, rawId) {
  const id = sanitizePluginId(rawId);
  if (!id) throw new Error('插件 ID 非法');
  const installedDir = resolveInstalledDir(pluginsRoot, id);
  const meta = readSourceMetaIn(installedDir);
  if (!meta) throw new Error(`插件 ${id} 没有记录安装来源，无法刷新快照（请重新安装一次）`);
  if (!meta.sourceDir) throw new Error(`插件 ${id} 是从 zip 安装包安装的，没有源目录可刷新（请重新安装新版本）`);
  if (!fs.existsSync(meta.sourceDir)) throw new Error(`源目录已不存在：${meta.sourceDir}（请重新「从目录安装」）`);
  if (path.resolve(meta.sourceDir) === installedDir) throw new Error('来源目录就是安装目录，无需刷新快照');
  const sourceManifest = readManifestFromDir(meta.sourceDir);
  if (sourceManifest.id !== id) {
    throw new Error(`源目录里的插件 ID 是 ${sourceManifest.id}，与已安装的 ${id} 不一致，请卸载后重新安装`);
  }
  return installFromDir(pluginsRoot, meta.sourceDir);
}

function toError(err) {
  return { ok: false, error: err instanceof Error ? err.message : String(err) };
}

/** 内置插件 id 集合（安装/刷新/卸载要挡住这些 id）。只按清单判，不看产物 —— 产物缺失也占着这个 id。 */
function listBuiltinIds(builtinRoot) {
  return new Set(readBuiltinManifests(builtinRoot).map(item => item.id));
}

/** 仓库里的 `plugins/<id>`（开发态内置根）：本文件在 `frontend/electron`，向上两级。 */
const DEV_BUILTIN_PLUGINS_ROOT = path.resolve(__dirname, '../../plugins');

/**
 * 内置插件根目录（随包分发的插件）。
 *
 * <p>打包态 = `<resourcesPath>/plugins`；开发态 = 仓库 `plugins/`，这样 `npm run app:dev` 开箱就能看到
 * 内置插件，不必先设环境变量。</p>
 *
 * <p>只解析路径，不读盘、不注册、不复制：打包清单（`extraResources` 的 `../plugins`）会把仓库里的
 * `plugins/<id>/`（`manifest.json` + `dist/`）放到 `resources/plugins/`，与已安装快照同构。</p>
 *
 * <p>开发态直接读仓库产物，风险是「改了源码忘了 build」跑旧 dist。这由产物门禁 C-7
 * （`npm run plugins:check`，CI 与本地都跑）兜：dist 里戳的源哈希对不上 src 就红，
 * 不能靠「开发期不加载」来防 —— 那只会让人以为插件丢了。</p>
 */
function resolveBuiltinPluginsRoot(options = {}) {
  const { isPackaged = false, resourcesPath = '', env } = options;
  const override = typeof env?.LINGXI_BUILTIN_PLUGINS_ROOT === 'string' ? env.LINGXI_BUILTIN_PLUGINS_ROOT.trim() : '';
  if (override) return path.resolve(override);
  if (!isPackaged) return DEV_BUILTIN_PLUGINS_ROOT;
  const base = typeof resourcesPath === 'string' ? resourcesPath.trim() : '';
  if (!base) return null;
  return path.join(base, 'plugins');
}

/**
 * 内置插件解压标记：内容没变就不重复解压，避免每次启动都写一遍磁盘。
 *
 * <p>点开头所以不会被当成插件目录，也不会被 `lx-plugin://` 读到。</p>
 */
const BUILTIN_STAMP_FILE = '.builtin-zip-stamp';

/**
 * 把内置插件 zip 解到可写目录，返回宿主实际读取的内置插件根。
 *
 * <p><b>为什么必须解压而不是直接读 resources：</b>asar/安装目录在多数部署下对普通用户只读，
 * 而插件运行期要写自己的私有数据；更关键的是「随包内置」与「用户安装」若走两套加载路径，
 * 校验规则就会慢慢分叉。解压后两者同构：都是 `plugins/<id>/` 目录。
 *
 * <p><b>zip 结构与校验复用安装器那一套</b>：顶层单目录且名等于 id、拒绝符号链接与越界条目、
 * 条目数与解压体积上限。内置包也是构建产物，不该有特权绕过这些。
 *
 * <p>任何单个插件解压失败只跳过它自己（记日志），不阻断应用启动 —— 一个内置插件坏掉
 * 不该让整个应用起不来。没有 zip 时按开发态目录形态直接用。</p>
 */
function prepareBuiltinPlugins({zipRoot, targetRoot}) {
  if (!zipRoot || !fs.existsSync(zipRoot)) return zipRoot ?? null;
  const zips = fs
    .readdirSync(zipRoot, {withFileTypes: true})
    .filter(entry => entry.isFile() && entry.name.toLowerCase().endsWith('.zip'))
    .map(entry => path.join(zipRoot, entry.name));
  // 没有 zip ⇒ 开发态目录形态（仓库 plugins/），不复制、不落盘
  if (zips.length === 0) return zipRoot;

  fs.mkdirSync(targetRoot, {recursive: true});
  const seen = new Set();
  for (const zipPath of zips) {
    const id = sanitizePluginId(path.basename(zipPath, path.extname(zipPath)));
    if (!id) {
      console.warn(`内置插件包名非法，已跳过: file=${path.basename(zipPath)}`);
      continue;
    }
    try {
      const sha = sha256File(zipPath);
      const stampPath = path.join(targetRoot, id, BUILTIN_STAMP_FILE);
      if (fs.existsSync(stampPath) && fs.readFileSync(stampPath, 'utf8').trim() === sha) {
        seen.add(id);
        continue;
      }
      const plan = readZipPlan(zipPath);
      const root = resolveZipRoot(plan);
      if (root !== id) throw new Error(`包内顶层目录是 ${root}，与文件名 ${id} 不一致`);
      readZipManifest(plan, root);
      const tempDir = path.join(targetRoot, `.tmp-${id}-${Date.now()}`);
      try {
        extractZipPlan(plan, root, tempDir);
        fs.writeFileSync(path.join(tempDir, BUILTIN_STAMP_FILE), `${sha}\n`);
      } catch (err) {
        fs.rmSync(tempDir, {recursive: true, force: true});
        throw err;
      }
      swapPluginDir(targetRoot, id, tempDir);
      seen.add(id);
    } catch (err) {
      console.warn(`内置插件解压失败，已跳过: id=${id}, error=${(err && err.message) || err}`);
    }
  }
  // 应用升级后不再随包分发的插件：解压目录留着只会被当成仍在支持的插件
  for (const entry of fs.readdirSync(targetRoot, {withFileTypes: true})) {
    if (!entry.isDirectory() || entry.name.startsWith('.') || seen.has(entry.name)) continue;
    fs.rmSync(path.join(targetRoot, entry.name), {recursive: true, force: true});
  }
  return targetRoot;
}

function registerPluginsManager({
  ipcMain,
  dialog,
  shell,
  getWindow,
  userDataDir,
  builtinPluginsRoot,
  assertTrustedSender,
  /** 覆盖安装/刷新/卸载前停掉该插件的 node 运行时：旧进程占着的 .node 换不动，也会跑旧代码。 */
  stopPluginRuntime,
}) {
  const pluginsRoot = path.resolve(userDataDir, 'plugins');
  const builtinRoot = builtinPluginsRoot ? path.resolve(builtinPluginsRoot) : null;
  // 用户刚选中的安装包：install 只认这一份，渲染进程无法指定任意路径去解压。
  let pendingZipPath = '';
  const handlers = {
    'plugins:list': async () => {
      // 内置优先：同 id 时已安装副本会被内置覆盖（前端只拿到一份身份，不能出现两个受信判定）
      const builtinIds = listBuiltinIds(builtinRoot);
      const installed = listInstalledPlugins(pluginsRoot).filter(item => !builtinIds.has(item.id));
      return { ok: true, plugins: [...listBuiltinPlugins(builtinRoot), ...installed] };
    },
    'plugins:read-entry': async (pluginId) => {
      const { dir } = resolvePluginDir(builtinRoot, pluginsRoot, pluginId);
      return { ok: true, ...readEntrySourceAt(dir) };
    },
    'plugins:read-asset': async (request) => {
      const { dir } = resolvePluginDir(builtinRoot, pluginsRoot, request?.id);
      return { ok: true, dataUrl: readAssetDataUrlAt(dir, request?.path) };
    },
    // 加载前体检：依赖、node 运行时、能力声明一次验完；失败要整体跳过而不是半注册
    'plugins:inspect': async (pluginId) => {
      const {dir, builtin} = resolvePluginDir(builtinRoot, pluginsRoot, pluginId);
      return {ok: true, inspect: {...inspectPluginAt(dir), builtin}};
    },
    'plugins:install-from-dir': async () => {
      if (!dialog) return { ok: false, error: '当前环境不支持目录选择对话框' };
      const win = typeof getWindow === 'function' ? getWindow() : undefined;
      const picked = await dialog.showOpenDialog(win, { title: '选择插件目录（包含 manifest.json）', properties: ['openDirectory'] });
      if (picked.canceled || !picked.filePaths?.length) return { ok: false, canceled: true };
      const pickedId = readManifestFromDir(picked.filePaths[0]).id;
      assertNotBuiltinId(builtinRoot, pickedId);
      stopPluginRuntime?.(pickedId);
      return { ok: true, manifest: installFromDir(pluginsRoot, picked.filePaths[0]) };
    },
    // 选包 + 摘要：只解出清单与权限，不落盘。前端拿这份摘要让用户确认能力后再装。
    'plugins:pick-zip': async () => {
      if (!dialog) return { ok: false, error: '当前环境不支持文件选择对话框' };
      const win = typeof getWindow === 'function' ? getWindow() : undefined;
      const picked = await dialog.showOpenDialog(win, {
        title: '选择插件安装包（.zip）',
        properties: ['openFile'],
        filters: [{name: '插件安装包', extensions: ['zip']}],
      });
      if (picked.canceled || !picked.filePaths?.length) return { ok: false, canceled: true };
      const preview = previewZipPackage(picked.filePaths[0]);
      assertNotBuiltinId(builtinRoot, preview.manifest.id);
      pendingZipPath = preview.zipPath;
      return {ok: true, preview};
    },
    // 装刚才选中的包；permissions 是用户确认过的能力清单，少一个就拒绝。
    'plugins:install-from-zip': async (payload) => {
      if (!pendingZipPath) return {ok: false, error: '请先选择插件安装包'};
      const zipPath = pendingZipPath;
      const confirmed = Array.isArray(payload?.permissions) ? payload.permissions : [];
      // 解压前就得停旧进程：Windows 上被占用的 .node 换不掉，安装会以"文件拒绝访问"失败
      stopPluginRuntime?.(previewZipPackage(zipPath).manifest.id);
      const manifest = installFromZip(pluginsRoot, zipPath, {confirmedPermissions: confirmed});
      pendingZipPath = '';
      return {ok: true, manifest};
    },
    'plugins:refresh': async (pluginId) => {
      if (listBuiltinIds(builtinRoot).has(sanitizePluginId(pluginId) ?? '')) {
        return { ok: false, error: '预置插件随应用版本分发，不能刷新快照' };
      }
      stopPluginRuntime?.(pluginId);
      return { ok: true, manifest: refreshFromSource(pluginsRoot, pluginId) };
    },
    'plugins:uninstall': async (pluginId) => {
      if (listBuiltinIds(builtinRoot).has(sanitizePluginId(pluginId) ?? '')) {
        return { ok: false, error: '预置插件不能卸载，可以在插件管理里停用' };
      }
      stopPluginRuntime?.(pluginId);
      fs.rmSync(resolveInstalledDir(pluginsRoot, pluginId), { recursive: true, force: true });
      return { ok: true };
    },
    'plugins:open-dir': async () => {
      if (!shell) return { ok: false, error: '当前环境不支持打开目录' };
      fs.mkdirSync(pluginsRoot, { recursive: true });
      const openErr = await shell.openPath(pluginsRoot);
      return openErr ? { ok: false, error: openErr } : { ok: true };
    },
  };

  for (const [channel, handler] of Object.entries(handlers)) {
    ipcMain.handle(channel, async (event, payload) => {
      if (!assertTrustedSender?.(event, channel)) {
        return { ok: false, error: '来源未授权' };
      }
      try {
        return await handler(payload);
      } catch (err) {
        return toError(err);
      }
    });
  }

  return {
    dir: pluginsRoot,
    close() {
      for (const channel of Object.keys(handlers)) ipcMain.removeHandler(channel);
    },
  };
}

module.exports = {
  SUPPORTED_HOST_API_VERSION,
  SUPPORTED_SCHEMA_VERSION,
  sanitizePluginId,
  sanitizeRelativePath,
  normalizeManifest,
  inspectPluginAt,
  satisfiesDeclared,
  listInstalledPlugins,
  listBuiltinPlugins,
  readEntrySource,
  readAssetDataUrl,
  readEntrySourceAt,
  readAssetDataUrlAt,
  resolvePluginDir,
  installFromDir,
  installFromZip,
  previewZipPackage,
  refreshFromSource,
  resolveBuiltinPluginsRoot,
  prepareBuiltinPlugins,
  registerPluginsManager,
};
