'use strict';

/**
 * 插件通用受控本地文件与流式媒体底座（主进程模块）。
 *
 * <p>提供与具体插件业务完全解耦的 3 项通用基础设施：</p>
 * <ol>
 *   <li>用户显式目录授权（`host-fs:pick-directory` / `host-fs:list-grants`），持久化为不透明 `grantId`；</li>
 *   <li>受控只读遍历/读文本与插件私有数据目录（`userData/plugin-data/<pluginId>/`）文件导入/列举/删除；</li>
 *   <li>通用 `lx-media://` Range/206 流式协议（`grant/<grantId>/...` 与 `plugin-data/<pluginId>/...`）。</li>
 * </ol>
 */

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const {Readable} = require('node:stream');

const MAX_TEXT_BYTES = 2 * 1024 * 1024;
const SAFE_SEGMENT_RE = /^[A-Za-z0-9._-]{1,128}$/;

const MIME_BY_EXT = Object.freeze({
  '.mp4': 'video/mp4',
  '.m4v': 'video/mp4',
  '.webm': 'video/webm',
  '.mp3': 'audio/mpeg',
  '.wav': 'audio/wav',
  '.ogg': 'audio/ogg',
  '.gif': 'image/gif',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml',
  '.json': 'application/json; charset=utf-8',
  '.txt': 'text/plain; charset=utf-8',
  '.html': 'text/html; charset=utf-8',
  '.htm': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.mjs': 'application/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.wasm': 'application/wasm',
  '.pkg': 'application/octet-stream',
  '.tex': 'application/octet-stream',
  '.bin': 'application/octet-stream',
  '.vert': 'text/plain; charset=utf-8',
  '.frag': 'text/plain; charset=utf-8',
  '.glsl': 'text/plain; charset=utf-8',
  '.xml': 'application/xml; charset=utf-8',
  '.otf': 'font/otf',
  '.ttf': 'font/ttf',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
});

const STREAMABLE_MEDIA_EXTS = new Set([
  '.mp4',
  '.m4v',
  '.webm',
  '.mp3',
  '.wav',
  '.ogg',
  '.gif',
  '.jpg',
  '.jpeg',
  '.png',
  '.webp',
]);

// 授权目录在 lx-media://grant 下的只读资产白名单：除音视频图片外，放行 scene.pkg / 网页壁纸所需资源
const GRANT_ASSET_EXTS = new Set([
  ...STREAMABLE_MEDIA_EXTS,
  '.svg',
  '.json',
  '.txt',
  '.html',
  '.htm',
  '.js',
  '.mjs',
  '.css',
  '.wasm',
  '.pkg',
  '.tex',
  '.bin',
  '.vert',
  '.frag',
  '.glsl',
  '.xml',
  '.otf',
  '.ttf',
  '.woff',
  '.woff2',
]);

function sanitizeSegment(raw) {
  if (typeof raw !== 'string') return null;
  if (path.basename(raw) !== raw) return null;
  if (!SAFE_SEGMENT_RE.test(raw)) return null;
  return raw;
}

function resolveInside(rootDir, relPath = '') {
  if (typeof relPath !== 'string') return null;
  const trimmed = relPath.trim();
  const resolvedRoot = path.resolve(rootDir);
  if (!trimmed || trimmed === '.') return resolvedRoot;
  if (path.isAbsolute(trimmed)) return null;
  const target = path.resolve(resolvedRoot, trimmed);
  if (target !== resolvedRoot && !target.startsWith(resolvedRoot + path.sep)) {
    return null;
  }
  return target;
}

function readGrantsFile(grantsPath) {
  try {
    if (!fs.existsSync(grantsPath)) return {};
    const parsed = JSON.parse(fs.readFileSync(grantsPath, 'utf8'));
    return parsed && typeof parsed === 'object' ? parsed : {};
  } catch {
    return {};
  }
}

function writeGrantsFile(grantsPath, grants) {
  fs.mkdirSync(path.dirname(grantsPath), {recursive: true});
  fs.writeFileSync(grantsPath, JSON.stringify(grants, null, 2), 'utf8');
}

function resolveGrantRoot(grantsPath, pluginId, grantId) {
  const safePlugin = sanitizeSegment(pluginId);
  const safeGrant = sanitizeSegment(grantId);
  if (!safePlugin || !safeGrant) return null;
  const grants = readGrantsFile(grantsPath);
  const entry = grants[safeGrant];
  if (!entry || entry.pluginId !== safePlugin || typeof entry.dir !== 'string') return null;
  if (!fs.existsSync(entry.dir)) return null;
  return path.resolve(entry.dir);
}

function resolvePluginDataDir(userDataDir, pluginId) {
  const safePlugin = sanitizeSegment(pluginId);
  if (!safePlugin) throw new Error('非法的插件 ID');
  return path.join(userDataDir, 'plugin-data', safePlugin);
}

function listDirectoryEntries(targetDir) {
  if (!fs.existsSync(targetDir) || !fs.statSync(targetDir).isDirectory()) return [];
  const entries = [];
  for (const dirent of fs.readdirSync(targetDir, {withFileTypes: true})) {
    const full = path.join(targetDir, dirent.name);
    let stat;
    try {
      stat = fs.statSync(full);
    } catch {
      continue;
    }
    entries.push({
      name: dirent.name,
      isDirectory: dirent.isDirectory(),
      size: stat.size,
      mtime: stat.mtimeMs,
    });
  }
  return entries;
}

function readTextFile(rootDir, relPath) {
  const target = resolveInside(rootDir, relPath);
  if (!target || !fs.existsSync(target) || !fs.statSync(target).isFile()) {
    throw new Error('目标文件不存在或路径非法');
  }
  const stat = fs.statSync(target);
  if (stat.size > MAX_TEXT_BYTES) {
    throw new Error(`文本文件超过大小上限 (${MAX_TEXT_BYTES} bytes)`);
  }
  return fs.readFileSync(target, 'utf8');
}

function readSubdirTextBatch(rootDir, {relPath = '', targetFile, maxEntries = 500} = {}) {
  if (typeof targetFile !== 'string' || !targetFile.trim()) {
    throw new Error('目标文件名不能为空');
  }
  const baseDir = resolveInside(rootDir, relPath);
  if (!baseDir || !fs.existsSync(baseDir) || !fs.statSync(baseDir).isDirectory()) {
    return [];
  }
  const limit = Math.min(2000, Math.max(1, Number(maxEntries) || 500));
  const items = [];
  for (const dirent of fs.readdirSync(baseDir, {withFileTypes: true})) {
    if (!dirent.isDirectory()) continue;
    if (items.length >= limit) break;
    const subdir = path.join(baseDir, dirent.name);
    const target = resolveInside(subdir, targetFile);
    if (!target) continue;
    try {
      const stat = fs.statSync(target);
      if (!stat.isFile() || stat.size > MAX_TEXT_BYTES) continue;
      items.push({dirName: dirent.name, content: fs.readFileSync(target, 'utf8')});
    } catch {
      // 跳过不存在或不可读的子目录文件
    }
  }
  return items;
}

function importFileToPluginData({grantRoot, relPath, pluginDataDir, pluginId, targetName}) {
  const srcPath = resolveInside(grantRoot, relPath);
  if (!srcPath || !fs.existsSync(srcPath) || !fs.statSync(srcPath).isFile()) {
    throw new Error('源文件不存在或路径非法');
  }
  const ext = path.extname(srcPath).toLowerCase();
  if (!STREAMABLE_MEDIA_EXTS.has(ext)) {
    throw new Error(`不支持导入该文件类型: ${ext || 'unknown'}`);
  }
  const rawBase = targetName
    ? path.basename(String(targetName), path.extname(String(targetName)))
    : path.basename(srcPath, ext);
  const safeBase = rawBase.replace(/[^A-Za-z0-9._-]/g, '_').replace(/^[._-]+/, '').slice(0, 80) || 'file';
  const fileName = `${safeBase}${ext}`;
  fs.mkdirSync(pluginDataDir, {recursive: true});
  const destPath = path.join(pluginDataDir, fileName);
  fs.copyFileSync(srcPath, destPath);
  const stat = fs.statSync(destPath);
  return {
    fileName,
    ext,
    size: stat.size,
    mtime: stat.mtimeMs,
    mediaUrl: `lx-media://plugin-data/${encodeURIComponent(pluginId)}/${encodeURIComponent(fileName)}`,
  };
}

function resolveMediaRequest(rawUrl, {userDataDir, grantsPath}) {
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return null;
  }
  if (parsed.protocol !== 'lx-media:') return null;
  const host = parsed.hostname;
  const segments = parsed.pathname.replace(/^\/+/, '').split('/').map(s => decodeURIComponent(s));

  if (host === 'plugin-data' && segments.length === 2) {
    const [pluginId, fileName] = segments;
    const safePlugin = sanitizeSegment(pluginId);
    const safeFile = sanitizeSegment(fileName);
    if (!safePlugin || !safeFile) return null;
    const ext = path.extname(safeFile).toLowerCase();
    if (!STREAMABLE_MEDIA_EXTS.has(ext)) return null;
    const full = path.join(userDataDir, 'plugin-data', safePlugin, safeFile);
    if (!fs.existsSync(full) || !fs.statSync(full).isFile()) return null;
    return {filePath: full, mimeType: MIME_BY_EXT[ext] ?? 'application/octet-stream'};
  }

  if (host === 'grant' && segments.length >= 3) {
    const [pluginId, grantId, ...rest] = segments;
    const grantRoot = resolveGrantRoot(grantsPath, pluginId, grantId);
    if (!grantRoot) return null;
    const full = resolveInside(grantRoot, rest.join('/'));
    if (!full || !fs.existsSync(full) || !fs.statSync(full).isFile()) return null;
    const ext = path.extname(full).toLowerCase();
    if (!GRANT_ASSET_EXTS.has(ext)) return null;
    return {filePath: full, mimeType: MIME_BY_EXT[ext] ?? 'application/octet-stream'};
  }

  return null;
}

function buildMediaResponse(resolved, rangeHeader) {
  if (!resolved) {
    return new Response('Not Found', {status: 404});
  }
  const {filePath, mimeType} = resolved;
  const stat = fs.statSync(filePath);
  const total = stat.size;

  if (typeof rangeHeader === 'string' && rangeHeader.startsWith('bytes=')) {
    const [startStr, endStr] = rangeHeader.replace('bytes=', '').split('-');
    const start = startStr ? Number.parseInt(startStr, 10) : 0;
    const end = endStr ? Math.min(total - 1, Number.parseInt(endStr, 10)) : total - 1;
    if (Number.isNaN(start) || Number.isNaN(end) || start < 0 || start > end || start >= total) {
      return new Response('Range Not Satisfiable', {
        status: 416,
        headers: {'Content-Range': `bytes */${total}`},
      });
    }
    const chunkSize = end - start + 1;
    const nodeStream = fs.createReadStream(filePath, {start, end});
    return new Response(Readable.toWeb(nodeStream), {
      status: 206,
      headers: {
        'Content-Type': mimeType,
        'Content-Range': `bytes ${start}-${end}/${total}`,
        'Accept-Ranges': 'bytes',
        'Content-Length': String(chunkSize),
      },
    });
  }

  const nodeStream = fs.createReadStream(filePath);
  return new Response(Readable.toWeb(nodeStream), {
    status: 200,
    headers: {
      'Content-Type': mimeType,
      'Accept-Ranges': 'bytes',
      'Content-Length': String(total),
    },
  });
}

function registerPluginHostFs({
  ipcMain,
  dialog,
  userDataDir,
  getWindow,
  assertTrustedSender,
}) {
  const grantsPath = path.join(userDataDir, 'plugin-data', '.grants.json');
  const channels = [
    'host-fs:pick-directory',
    'host-fs:list-grants',
    'host-fs:read-dir',
    'host-fs:read-text',
    'host-fs:read-subdir-text-batch',
    'host-fs:import-file',
    'host-fs:list-data-files',
    'host-fs:delete-data-file',
  ];

  ipcMain.handle('host-fs:pick-directory', async (event, {pluginId, title, defaultPath} = {}) => {
    assertTrustedSender(event);
    const safePlugin = sanitizeSegment(pluginId);
    if (!safePlugin) throw new Error('非法的插件 ID');
    const win = getWindow?.() ?? null;
    const dialogOptions = {
      title: typeof title === 'string' && title.trim() ? title.trim() : '选择授权目录',
      properties: ['openDirectory'],
    };
    if (typeof defaultPath === 'string' && defaultPath.trim()) {
      const candidate = path.resolve(defaultPath.trim());
      if (fs.existsSync(candidate) && fs.statSync(candidate).isDirectory()) {
        dialogOptions.defaultPath = candidate;
      }
    }
    const res = await dialog.showOpenDialog(win, dialogOptions);
    if (res.canceled || !res.filePaths?.[0]) {
      return {ok: false, canceled: true};
    }
    const chosen = path.resolve(res.filePaths[0]);
    const grants = readGrantsFile(grantsPath);
    const existing = Object.entries(grants).find(
      ([, v]) => v && v.pluginId === safePlugin && v.dir === chosen,
    );
    const grantId = existing ? existing[0] : crypto.randomUUID().replace(/-/g, '').slice(0, 16);
    grants[grantId] = {pluginId: safePlugin, dir: chosen, updatedAt: Date.now()};
    writeGrantsFile(grantsPath, grants);
    return {ok: true, grantId, dir: chosen};
  });

  ipcMain.handle('host-fs:list-grants', async (event, {pluginId} = {}) => {
    assertTrustedSender(event);
    const safePlugin = sanitizeSegment(pluginId);
    if (!safePlugin) throw new Error('非法的插件 ID');
    const grants = readGrantsFile(grantsPath);
    const items = Object.entries(grants)
      .filter(([, v]) => v && v.pluginId === safePlugin && typeof v.dir === 'string' && fs.existsSync(v.dir))
      .map(([grantId, v]) => ({grantId, dir: v.dir, updatedAt: v.updatedAt ?? 0}))
      .sort((a, b) => b.updatedAt - a.updatedAt);
    return {ok: true, items};
  });

  ipcMain.handle('host-fs:read-dir', async (event, {pluginId, grantId, relPath} = {}) => {
    assertTrustedSender(event);
    const grantRoot = resolveGrantRoot(grantsPath, pluginId, grantId);
    if (!grantRoot) throw new Error('目录未授权或已失效');
    const target = resolveInside(grantRoot, relPath ?? '');
    if (!target) throw new Error('非法的目录路径');
    return {ok: true, entries: listDirectoryEntries(target)};
  });

  ipcMain.handle('host-fs:read-text', async (event, {pluginId, grantId, relPath} = {}) => {
    assertTrustedSender(event);
    const grantRoot = resolveGrantRoot(grantsPath, pluginId, grantId);
    if (!grantRoot) throw new Error('目录未授权或已失效');
    return {ok: true, content: readTextFile(grantRoot, relPath)};
  });

  ipcMain.handle(
    'host-fs:read-subdir-text-batch',
    async (event, {pluginId, grantId, relPath, targetFile, maxEntries} = {}) => {
      assertTrustedSender(event);
      const grantRoot = resolveGrantRoot(grantsPath, pluginId, grantId);
      if (!grantRoot) throw new Error('目录未授权或已失效');
      return {
        ok: true,
        items: readSubdirTextBatch(grantRoot, {relPath, targetFile, maxEntries}),
      };
    },
  );

  ipcMain.handle('host-fs:import-file', async (event, {pluginId, grantId, relPath, targetName} = {}) => {
    assertTrustedSender(event);
    const grantRoot = resolveGrantRoot(grantsPath, pluginId, grantId);
    if (!grantRoot) throw new Error('目录未授权或已失效');
    const pluginDataDir = resolvePluginDataDir(userDataDir, pluginId);
    const item = importFileToPluginData({grantRoot, relPath, pluginDataDir, pluginId, targetName});
    return {ok: true, item};
  });

  ipcMain.handle('host-fs:list-data-files', async (event, {pluginId} = {}) => {
    assertTrustedSender(event);
    const safePlugin = sanitizeSegment(pluginId);
    if (!safePlugin) throw new Error('非法的插件 ID');
    const pluginDataDir = resolvePluginDataDir(userDataDir, safePlugin);
    const items = listDirectoryEntries(pluginDataDir)
      .filter(e => !e.isDirectory && STREAMABLE_MEDIA_EXTS.has(path.extname(e.name).toLowerCase()))
      .map(e => ({
        fileName: e.name,
        ext: path.extname(e.name).toLowerCase(),
        size: e.size,
        mtime: e.mtime,
        mediaUrl: `lx-media://plugin-data/${encodeURIComponent(safePlugin)}/${encodeURIComponent(e.name)}`,
      }))
      .sort((a, b) => b.mtime - a.mtime);
    return {ok: true, items};
  });

  ipcMain.handle('host-fs:delete-data-file', async (event, {pluginId, fileName} = {}) => {
    assertTrustedSender(event);
    const pluginDataDir = resolvePluginDataDir(userDataDir, pluginId);
    const safeFile = sanitizeSegment(fileName);
    if (!safeFile) throw new Error('非法的文件名');
    const full = path.join(pluginDataDir, safeFile);
    if (fs.existsSync(full)) fs.unlinkSync(full);
    return {ok: true, deleted: true};
  });

  return {
    handleMediaRequest(request) {
      const resolved = resolveMediaRequest(request.url, {userDataDir, grantsPath});
      const rangeHeader =
        typeof request.headers?.get === 'function' ? request.headers.get('range') : null;
      return buildMediaResponse(resolved, rangeHeader);
    },
    close() {
      for (const ch of channels) {
        ipcMain.removeHandler(ch);
      }
    },
  };
}

module.exports = {
  STREAMABLE_MEDIA_EXTS,
  buildMediaResponse,
  importFileToPluginData,
  listDirectoryEntries,
  readSubdirTextBatch,
  readTextFile,
  registerPluginHostFs,
  resolveInside,
  resolveMediaRequest,
  sanitizeSegment,
};
