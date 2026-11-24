/**
 * 前端插件管理器（Electron 主进程）。
 *
 * <p>插件以目录为单位安装到 `<userData>/plugins/<id>/`：`manifest.json` 只描述身份，
 * `main` 指向单文件 ESM 入口。宿主不解析插件改了哪些界面，渲染进程拿到源码后自行执行 `activate`。</p>
 *
 * <p>信任边界在「安装」这一步：插件可执行任意脚本，所以只接受用户在系统对话框里亲手选中的目录，
 * 渲染进程只能按 id 读已安装插件，不能传任意路径。</p>
 */
const fs = require('node:fs');
const path = require('node:path');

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
 * <p>只列真正有人读的权限：写进来的名字如果没人消费，就是在暗示用户"这个插件被限制了"，
 * 而实际上什么都没挡。新增能力必须同时改这里与消费方。</p>
 */
const KNOWN_PERMISSIONS = ['native'];

/** 依赖扫描上限：插件 deps 目录不该有更多文件，超了说明装错了东西。 */
const MAX_DEP_SCAN_FILES = 4000;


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
 * 能力声明：未知权限直接拒绝。
 *
 * <p>静默忽略未知权限会让插件作者以为申请生效了，实际宿主什么都没做——这类「看着有权限模型、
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

/** 扫 deps 下是否有原生二进制：带了 `.node` 却没申请 native 权限，必须拒绝加载。 */
function hasNativeBinary(dir) {
  const depsDir = path.join(dir, 'deps');
  if (!fs.existsSync(depsDir)) return false;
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
      if (visited > MAX_DEP_SCAN_FILES) return false;
      if (entry.isDirectory()) {
        stack.push(path.join(current, entry.name));
      } else if (entry.name.endsWith('.node')) {
        return true;
      }
    }
  }
  return false;
}

function validateContributes(raw) {
  if (raw === undefined) return {};
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    throw new Error('manifest.json 的 contributes 必须是对象');
  }
  const arrayKeys = ['themes', 'settings.section', 'commands', 'canvasImage'];
  for (const key of arrayKeys) {
    if (raw[key] !== undefined && !Array.isArray(raw[key])) {
      throw new Error(`manifest.json 的 contributes.${key} 必须是数组`);
    }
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
    const contributes = validateContributes(raw.contributes);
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
      permissions: normalizePermissions(raw.permissions),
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

  const nativeBinary = hasNativeBinary(dir);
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
      result.push({...manifest, sourceDir: meta?.sourceDir ?? '', sourceType: meta?.type ?? '', builtin: false});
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
    result.push({ ...manifest, sourceDir: '', builtin: true });
  }
  return result;
}

/** 内置 id 由内核占用：用户装同名插件会顶掉受信身份，安装阶段直接拒绝。 */
function assertNotBuiltinId(builtinRoot, id) {
  if (!builtinRoot) return;
  const dir = path.join(path.resolve(builtinRoot), id);
  if (fs.existsSync(dir)) throw new Error(`插件 ID ${id} 由内置插件占用，请改名后再安装`);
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
function installFromDir(pluginsRoot, sourceDir) {
  const source = path.resolve(sourceDir);
  const manifest = readManifestFromDir(source);
  const targetDir = path.resolve(pluginsRoot, manifest.id);
  if (targetDir.startsWith(source + path.sep)) {
    throw new Error('不能从包含插件目录的父目录直接安装');
  }
  if (source === targetDir) return manifest;
  fs.mkdirSync(pluginsRoot, { recursive: true });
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
    fs.rmSync(tempDir, { recursive: true, force: true });
    throw err;
  }
  const trashDir = path.resolve(pluginsRoot, `.trash-${manifest.id}-${Date.now()}`);
  const hasOld = fs.existsSync(targetDir);
  try {
    if (hasOld) fs.renameSync(targetDir, trashDir);
    fs.renameSync(tempDir, targetDir);
  } catch (err) {
    // 新快照没换上去 → 把旧目录改回原名，否则插件会凭空消失。
    if (hasOld && !fs.existsSync(targetDir)) {
      try {
        fs.renameSync(trashDir, targetDir);
      } catch {
        // 旧目录也改不回来时只能留一个 `.trash-*`：报错信息里带上路径，交给用户手动恢复。
        err.message = `${err.message}（旧快照保留在 ${trashDir}）`;
      }
    }
    fs.rmSync(tempDir, { recursive: true, force: true });
    throw err;
  }
  // 删不掉不是安装失败：新快照已生效，`.trash-*` 不会出现在插件清单里。
  fs.rmSync(trashDir, { recursive: true, force: true });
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

function registerPluginsManager({ ipcMain, dialog, shell, getWindow, userDataDir, builtinPluginsRoot, assertTrustedSender }) {
  const pluginsRoot = path.resolve(userDataDir, 'plugins');
  const builtinRoot = builtinPluginsRoot ? path.resolve(builtinPluginsRoot) : null;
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
      assertNotBuiltinId(builtinRoot, readManifestFromDir(picked.filePaths[0]).id);
      return { ok: true, manifest: installFromDir(pluginsRoot, picked.filePaths[0]) };
    },
    'plugins:refresh': async (pluginId) => {
      if (listBuiltinIds(builtinRoot).has(sanitizePluginId(pluginId) ?? '')) {
        return { ok: false, error: '内置插件随应用版本分发，不能刷新快照' };
      }
      return { ok: true, manifest: refreshFromSource(pluginsRoot, pluginId) };
    },
    'plugins:uninstall': async (pluginId) => {
      if (listBuiltinIds(builtinRoot).has(sanitizePluginId(pluginId) ?? '')) {
        return { ok: false, error: '内置插件不能卸载，可以在插件管理里停用' };
      }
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
  installFromDir,
  refreshFromSource,
  resolveBuiltinPluginsRoot,
  registerPluginsManager,
};
