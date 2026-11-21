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
const MAX_ENTRY_BYTES = 5 * 1024 * 1024;
const MAX_ASSET_BYTES = 10 * 1024 * 1024;

const MIME_BY_EXT = {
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

/** 清单归一化：缺 id / name / version、入口非法或宿主版本不兼容时整包拒绝。 */
function normalizeManifest(raw) {
  if (!raw || typeof raw !== 'object') return null;
  const id = sanitizePluginId(raw.id);
  const name = typeof raw.name === 'string' ? raw.name.trim() : '';
  const version = typeof raw.version === 'string' ? raw.version.trim() : '';
  const main = sanitizeRelativePath(typeof raw.main === 'string' ? raw.main : 'index.js');
  if (!id || !name || !version || !main) return null;
  const hostApiVersion = typeof raw.hostApiVersion === 'string' ? raw.hostApiVersion.trim() : SUPPORTED_HOST_API_VERSION;
  if (hostApiVersion !== SUPPORTED_HOST_API_VERSION) return null;
  return {
    id,
    name,
    version,
    main,
    hostApiVersion,
    description: typeof raw.description === 'string' ? raw.description.trim() : '',
    author: typeof raw.author === 'string' ? raw.author.trim() : '',
  };
}

function readManifestFromDir(dir) {
  const resolvedDir = path.resolve(dir);
  const manifestPath = path.join(resolvedDir, 'manifest.json');
  if (!fs.existsSync(manifestPath)) throw new Error(`目录中缺少 manifest.json：${dir}`);
  const manifest = normalizeManifest(JSON.parse(fs.readFileSync(manifestPath, 'utf8')));
  if (!manifest) throw new Error(`manifest.json 缺少 id / name / version，或 hostApiVersion 不是 ${SUPPORTED_HOST_API_VERSION}`);
  const entryPath = path.resolve(resolvedDir, manifest.main);
  if (!entryPath.startsWith(resolvedDir + path.sep) || !fs.existsSync(entryPath) || !fs.statSync(entryPath).isFile()) {
    throw new Error(`插件入口文件不存在：${manifest.main}`);
  }
  const realDir = fs.realpathSync(resolvedDir);
  const realEntry = fs.realpathSync(entryPath);
  if (!realEntry.startsWith(realDir + path.sep)) {
    throw new Error(`插件入口路径越界：${manifest.main}`);
  }
  return manifest;
}

function listInstalledPlugins(pluginsRoot) {
  if (!fs.existsSync(pluginsRoot)) return [];
  const result = [];
  for (const dirent of fs.readdirSync(pluginsRoot, { withFileTypes: true })) {
    if (!dirent.isDirectory() || dirent.name.startsWith('.')) continue;
    try {
      const manifest = readManifestFromDir(path.join(pluginsRoot, dirent.name));
      if (manifest.id === dirent.name) result.push(manifest);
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

function readEntrySource(pluginsRoot, rawId) {
  const dir = resolveInstalledDir(pluginsRoot, rawId);
  const manifest = readManifestFromDir(dir);
  const entryPath = path.resolve(dir, manifest.main);
  if (fs.statSync(entryPath).size > MAX_ENTRY_BYTES) throw new Error('插件入口文件超过 5MB');
  return { manifest, source: fs.readFileSync(entryPath, 'utf8') };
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

/** 从源目录安装：先拷到临时目录再整体替换，安装失败不会留下半个插件。 */
function installFromDir(pluginsRoot, sourceDir) {
  const source = path.resolve(sourceDir);
  const manifest = readManifestFromDir(source);
  const targetDir = path.resolve(pluginsRoot, manifest.id);
  if (targetDir.startsWith(source + path.sep)) {
    throw new Error('不能从包含插件目录的父目录直接安装');
  }
  if (source === targetDir) return manifest;
  const tempDir = path.resolve(pluginsRoot, `.tmp-${manifest.id}-${Date.now()}`);
  try {
    fs.mkdirSync(pluginsRoot, { recursive: true });
    fs.cpSync(source, tempDir, {
      recursive: true,
      filter: src => !path.basename(src).startsWith('.') || src === source,
    });
    fs.rmSync(targetDir, { recursive: true, force: true });
    fs.renameSync(tempDir, targetDir);
    return manifest;
  } catch (err) {
    fs.rmSync(tempDir, { recursive: true, force: true });
    throw err;
  }
}

function toError(err) {
  return { ok: false, error: err instanceof Error ? err.message : String(err) };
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
  sanitizePluginId,
  sanitizeRelativePath,
  normalizeManifest,
  listInstalledPlugins,
  readEntrySource,
  readAssetDataUrl,
  installFromDir,
  registerPluginsManager,
};
