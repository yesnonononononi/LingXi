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
      permissions: Array.isArray(raw.permissions) ? raw.permissions.filter(p => typeof p === 'string') : [],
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

/** 读插件目录内的安装来源记录；缺失或损坏一律当作「没有来源」。 */
function readSourceMetaIn(dir) {
  const metaPath = path.join(dir, SOURCE_META_FILE);
  if (!fs.existsSync(metaPath)) return null;
  try {
    const raw = JSON.parse(fs.readFileSync(metaPath, 'utf8'));
    const sourceDir = typeof raw?.sourceDir === 'string' ? raw.sourceDir.trim() : '';
    if (!sourceDir) return null;
    return { sourceDir: path.resolve(sourceDir), installedAt: typeof raw?.installedAt === 'string' ? raw.installedAt : '' };
  } catch {
    return null;
  }
}

/** 写来源记录：必须在快照整体落盘之后写，否则会被下一次整目录替换覆盖掉。 */
function writeSourceMeta(dir, sourceDir) {
  fs.writeFileSync(
    path.join(dir, SOURCE_META_FILE),
    `${JSON.stringify({ sourceDir: path.resolve(sourceDir), installedAt: new Date().toISOString() }, null, 2)}\n`,
  );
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
      // 来源路径只给界面判断「能不能刷新快照」并显示出处，不参与插件加载。
      result.push({ ...manifest, sourceDir: readSourceMetaIn(dir)?.sourceDir ?? '' });
    } catch {
      // 单个坏插件不影响其余插件列出
    }
  }
  return result;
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

function readEntrySource(pluginsRoot, rawId) {
  const dir = resolveInstalledDir(pluginsRoot, rawId);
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
function readAssetDataUrl(pluginsRoot, rawId, rawRelPath) {
  const dir = resolveInstalledDir(pluginsRoot, rawId);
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
  try {
    fs.cpSync(source, tempDir, {
      recursive: true,
      filter: src => !path.basename(src).startsWith('.') || src === source,
    });
    // 来源记录写进临时目录：换入后它就是完整快照，不必在 target 上再补一次写（那一步失败会留下无 meta 的快照）。
    writeSourceMeta(tempDir, source);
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
  if (!meta) throw new Error(`插件 ${id} 没有记录安装来源，无法刷新快照（请重新「从目录安装」一次）`);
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

/**
 * 内置插件根目录（随包分发的插件）。
 *
 * <p>打包态 = `<resourcesPath>/plugins`；开发态返回 null —— 仓库里的 `plugins/` 是**源码**，
 * 不是已安装快照，把它当内置根会绕开「安装即复制」的信任边界。</p>
 *
 * <p>只解析路径，不读盘、不注册、不复制：当前打包清单（`build.files` / `extraResources`）
 * 都不含 `plugins/`，所以这个函数暂时没有调用方，属于预留入口。
 * 将来要启用，必须在打包清单里真的放入 `resources/plugins/`，否则这里会指向一个空目录。</p>
 */
function resolveBuiltinPluginsRoot(options = {}) {
  const { isPackaged = false, resourcesPath = '' } = options;
  if (!isPackaged) return null;
  const base = typeof resourcesPath === 'string' ? resourcesPath.trim() : '';
  if (!base) return null;
  return path.join(base, 'plugins');
}

function registerPluginsManager({ ipcMain, dialog, shell, getWindow, userDataDir, assertTrustedSender }) {
  const pluginsRoot = path.resolve(userDataDir, 'plugins');
  const handlers = {
    'plugins:list': async () => ({ ok: true, plugins: listInstalledPlugins(pluginsRoot) }),
    'plugins:read-entry': async (pluginId) => ({ ok: true, ...readEntrySource(pluginsRoot, pluginId) }),
    'plugins:read-asset': async (request) => ({ ok: true, dataUrl: readAssetDataUrl(pluginsRoot, request?.id, request?.path) }),
    'plugins:install-from-dir': async () => {
      if (!dialog) return { ok: false, error: '当前环境不支持目录选择对话框' };
      const win = typeof getWindow === 'function' ? getWindow() : undefined;
      const picked = await dialog.showOpenDialog(win, { title: '选择插件目录（包含 manifest.json）', properties: ['openDirectory'] });
      if (picked.canceled || !picked.filePaths?.length) return { ok: false, canceled: true };
      return { ok: true, manifest: installFromDir(pluginsRoot, picked.filePaths[0]) };
    },
    'plugins:refresh': async (pluginId) => ({ ok: true, manifest: refreshFromSource(pluginsRoot, pluginId) }),
    'plugins:uninstall': async (pluginId) => {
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
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
  installFromDir,
  refreshFromSource,
  resolveBuiltinPluginsRoot,
  registerPluginsManager,
};
