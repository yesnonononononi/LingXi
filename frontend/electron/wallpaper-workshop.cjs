'use strict';

/**
 * Steam Wallpaper Engine 工坊扫描、壁纸库管理与 `lx-media://` 流式本地媒体服务（主进程模块）。
 *
 * <p>保持不直接 `require('electron')`，由 `main.cjs` 注入能力，便于普通 Node 单测全覆盖。</p>
 */

const fs = require('node:fs');
const path = require('node:path');
const {Readable} = require('node:stream');

const ALLOWED_MEDIA_EXTS = new Set([
  '.mp4',
  '.m4v',
  '.webm',
  '.gif',
  '.jpg',
  '.jpeg',
  '.png',
  '.webp',
]);

const ALLOWED_PREVIEW_EXTS = new Set(['.jpg', '.jpeg', '.png', '.webp', '.gif']);

const MIME_BY_EXT = Object.freeze({
  '.mp4': 'video/mp4',
  '.m4v': 'video/mp4',
  '.webm': 'video/webm',
  '.gif': 'image/gif',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.png': 'image/png',
  '.webp': 'image/webp',
});

const SAFE_ID_RE = /^[A-Za-z0-9._-]{1,160}$/;
const WORKSHOP_ITEM_RE = /^[A-Za-z0-9._-]{1,64}$/;

function resolveKind(ext) {
  const mime = MIME_BY_EXT[ext.toLowerCase()];
  if (!mime) return null;
  return mime.startsWith('video/') ? 'video' : 'image';
}

function sanitizeId(raw) {
  if (typeof raw !== 'string') return null;
  if (path.basename(raw) !== raw) return null;
  if (!SAFE_ID_RE.test(raw)) return null;
  const ext = path.extname(raw).toLowerCase();
  if (!ALLOWED_MEDIA_EXTS.has(ext)) return null;
  return raw;
}

function sanitizeBaseName(raw) {
  const cleaned = String(raw ?? '')
    .replace(/[^A-Za-z0-9._-]/g, '_')
    .replace(/^[._-]+/, '')
    .slice(0, 64);
  return cleaned || 'wallpaper';
}

function resolveInside(rootDir, relPath) {
  if (typeof relPath !== 'string' || relPath.trim().length === 0) return null;
  if (path.isAbsolute(relPath)) return null;
  const resolvedRoot = path.resolve(rootDir);
  const target = path.resolve(resolvedRoot, relPath);
  if (target !== resolvedRoot && !target.startsWith(resolvedRoot + path.sep)) {
    return null;
  }
  return target;
}

function detectDefaultWorkshopDir(extraCandidates = []) {
  const candidates = [
    process.env.LX_WALLPAPER_WORKSHOP_ROOT,
    ...extraCandidates,
    'C:\\Program Files (x86)\\Steam\\steamapps\\workshop\\content\\431960',
    'D:\\Steam\\steamapps\\workshop\\content\\431960',
    'D:\\SteamLibrary\\steamapps\\workshop\\content\\431960',
    'E:\\SteamLibrary\\steamapps\\workshop\\content\\431960',
  ].filter(Boolean);
  for (const dir of candidates) {
    try {
      const resolved = path.resolve(dir);
      if (fs.existsSync(resolved) && fs.statSync(resolved).isDirectory()) {
        return resolved;
      }
    } catch {
      // 忽略不可访问盘符
    }
  }
  return null;
}

function readWorkshopConfig(configPath) {
  try {
    if (!fs.existsSync(configPath)) return {};
    const raw = JSON.parse(fs.readFileSync(configPath, 'utf8'));
    return raw && typeof raw === 'object' ? raw : {};
  } catch {
    return {};
  }
}

function writeWorkshopConfig(configPath, next) {
  fs.mkdirSync(path.dirname(configPath), {recursive: true});
  fs.writeFileSync(configPath, JSON.stringify(next, null, 2), 'utf8');
}

function scanWorkshopDir(workshopDir) {
  if (!workshopDir || !fs.existsSync(workshopDir)) return [];
  const items = [];
  for (const dirent of fs.readdirSync(workshopDir, {withFileTypes: true})) {
    if (!dirent.isDirectory() || !WORKSHOP_ITEM_RE.test(dirent.name)) continue;
    const itemDir = path.join(workshopDir, dirent.name);
    const projectPath = path.join(itemDir, 'project.json');
    if (!fs.existsSync(projectPath)) continue;
    let project;
    try {
      project = JSON.parse(fs.readFileSync(projectPath, 'utf8'));
    } catch {
      continue;
    }
    if (!project || typeof project !== 'object') continue;

    const rawFile = typeof project.file === 'string' ? project.file : '';
    const fileTarget = rawFile ? resolveInside(itemDir, rawFile) : null;
    const fileExt = fileTarget ? path.extname(fileTarget).toLowerCase() : '';
    const kind = fileTarget && fs.existsSync(fileTarget) ? resolveKind(fileExt) : null;

    const rawPreview = typeof project.preview === 'string' ? project.preview : '';
    const previewTarget = rawPreview ? resolveInside(itemDir, rawPreview) : null;
    const previewExt = previewTarget ? path.extname(previewTarget).toLowerCase() : '';
    const hasPreview = Boolean(
      previewTarget && ALLOWED_PREVIEW_EXTS.has(previewExt) && fs.existsSync(previewTarget),
    );

    items.push({
      id: dirent.name,
      title: typeof project.title === 'string' && project.title.trim() ? project.title.trim() : dirent.name,
      type: typeof project.type === 'string' ? project.type.toLowerCase() : 'unknown',
      file: kind ? rawFile : null,
      kind,
      playable: kind !== null,
      previewUrl: hasPreview
        ? `lx-media://workshop-preview/${encodeURIComponent(dirent.name)}/${rawPreview.replace(/\\/g, '/')}`
        : null,
    });
  }
  items.sort((a, b) => Number(b.playable) - Number(a.playable) || a.title.localeCompare(b.title));
  return items;
}

function listLibraryWallpapers(wallpapersDir) {
  if (!fs.existsSync(wallpapersDir)) return [];
  const entries = [];
  for (const fileName of fs.readdirSync(wallpapersDir)) {
    const id = sanitizeId(fileName);
    if (!id) continue;
    const full = path.join(wallpapersDir, id);
    let stat;
    try {
      stat = fs.statSync(full);
    } catch {
      continue;
    }
    if (!stat.isFile()) continue;
    const ext = path.extname(id).toLowerCase();
    const kind = resolveKind(ext);
    if (!kind) continue;
    entries.push({
      id,
      name: id.slice(0, -ext.length),
      ext,
      kind,
      size: stat.size,
      mtime: stat.mtimeMs,
      mediaUrl: `lx-media://wallpapers/${encodeURIComponent(id)}`,
    });
  }
  entries.sort((a, b) => b.mtime - a.mtime);
  return entries;
}

function importWorkshopItem(wallpapersDir, workshopDir, {itemId, file}) {
  if (!workshopDir) {
    throw new Error('尚未选择 Wallpaper Engine 工坊目录');
  }
  if (typeof itemId !== 'string' || !WORKSHOP_ITEM_RE.test(itemId)) {
    throw new Error('非法的工坊壁纸 ID');
  }
  const itemDir = resolveInside(workshopDir, itemId);
  if (!itemDir || !fs.existsSync(itemDir)) {
    throw new Error('工坊壁纸目录不存在');
  }
  const srcPath = resolveInside(itemDir, file);
  if (!srcPath || !fs.existsSync(srcPath) || !fs.statSync(srcPath).isFile()) {
    throw new Error('工坊媒体文件不存在或路径非法');
  }
  const ext = path.extname(srcPath).toLowerCase();
  const kind = resolveKind(ext);
  if (!kind) {
    throw new Error(`暂不支持该格式壁纸（仅支持视频/图片）: ${ext || 'unknown'}`);
  }

  fs.mkdirSync(wallpapersDir, {recursive: true});
  const baseName = sanitizeBaseName(`${itemId}_${path.basename(srcPath, ext)}`);
  const id = `${baseName}${ext}`;
  const destPath = path.join(wallpapersDir, id);
  fs.copyFileSync(srcPath, destPath);
  const stat = fs.statSync(destPath);
  return {
    id,
    name: baseName,
    ext,
    kind,
    size: stat.size,
    mtime: stat.mtimeMs,
    mediaUrl: `lx-media://wallpapers/${encodeURIComponent(id)}`,
  };
}

function deleteLibraryWallpaper(wallpapersDir, rawId) {
  const id = sanitizeId(rawId);
  if (!id) throw new Error('非法的壁纸 ID');
  const full = path.join(wallpapersDir, id);
  if (fs.existsSync(full)) {
    fs.unlinkSync(full);
  }
  return {deleted: true};
}

/**
 * 解析 `lx-media://` 请求到安全物理文件：
 * - `lx-media://wallpapers/<id>`
 * - `lx-media://workshop-preview/<itemId>/<relativePreviewPath>`
 */
function resolveMediaRequest(rawUrl, {wallpapersDir, getWorkshopDir}) {
  let parsed;
  try {
    parsed = new URL(rawUrl);
  } catch {
    return null;
  }
  if (parsed.protocol !== 'lx-media:') return null;
  const host = parsed.hostname;
  const rawPathname = decodeURIComponent(parsed.pathname.replace(/^\/+/, ''));

  if (host === 'wallpapers') {
    const id = sanitizeId(rawPathname);
    if (!id) return null;
    const full = path.join(wallpapersDir, id);
    if (!fs.existsSync(full)) return null;
    const ext = path.extname(id).toLowerCase();
    return {filePath: full, mimeType: MIME_BY_EXT[ext] ?? 'application/octet-stream'};
  }

  if (host === 'workshop-preview') {
    const workshopDir = getWorkshopDir?.();
    if (!workshopDir) return null;
    const slashIdx = rawPathname.indexOf('/');
    if (slashIdx <= 0) return null;
    const itemId = rawPathname.slice(0, slashIdx);
    const rel = rawPathname.slice(slashIdx + 1);
    if (!WORKSHOP_ITEM_RE.test(itemId)) return null;
    const itemDir = resolveInside(workshopDir, itemId);
    if (!itemDir) return null;
    const full = resolveInside(itemDir, rel);
    if (!full || !fs.existsSync(full)) return null;
    const ext = path.extname(full).toLowerCase();
    if (!ALLOWED_PREVIEW_EXTS.has(ext)) return null;
    return {filePath: full, mimeType: MIME_BY_EXT[ext] ?? 'application/octet-stream'};
  }

  return null;
}

/** 生成支持 Range (206) 的 Web Response（供 Electron `protocol.handle` 与单测共用）。 */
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

function registerWallpaperWorkshop({
  ipcMain,
  dialog,
  userDataDir,
  getWindow,
  assertTrustedSender,
}) {
  const wallpapersDir = path.join(userDataDir, 'wallpapers');
  const configPath = path.join(wallpapersDir, '.workshop.json');
  const channels = [
    'wallpaper:pick-workshop',
    'wallpaper:scan-workshop',
    'wallpaper:import',
    'wallpaper:list',
    'wallpaper:delete',
  ];

  const resolveActiveWorkshopDir = () => {
    const saved = readWorkshopConfig(configPath);
    if (typeof saved.workshopDir === 'string' && fs.existsSync(saved.workshopDir)) {
      return saved.workshopDir;
    }
    return detectDefaultWorkshopDir();
  };

  ipcMain.handle('wallpaper:pick-workshop', async (event) => {
    assertTrustedSender(event);
    const win = getWindow?.() ?? null;
    const res = await dialog.showOpenDialog(win, {
      title: '选择 Steam Wallpaper Engine 工坊目录（431960）',
      properties: ['openDirectory'],
    });
    if (res.canceled || !res.filePaths?.[0]) {
      return {ok: false, canceled: true};
    }
    const chosen = path.resolve(res.filePaths[0]);
    writeWorkshopConfig(configPath, {workshopDir: chosen});
    return {ok: true, workshopDir: chosen, items: scanWorkshopDir(chosen)};
  });

  ipcMain.handle('wallpaper:scan-workshop', async (event) => {
    assertTrustedSender(event);
    const workshopDir = resolveActiveWorkshopDir();
    if (!workshopDir) {
      return {ok: true, workshopDir: null, items: []};
    }
    return {ok: true, workshopDir, items: scanWorkshopDir(workshopDir)};
  });

  ipcMain.handle('wallpaper:import', async (event, payload) => {
    assertTrustedSender(event);
    const workshopDir = resolveActiveWorkshopDir();
    const item = importWorkshopItem(wallpapersDir, workshopDir, payload ?? {});
    return {ok: true, item};
  });

  ipcMain.handle('wallpaper:list', async (event) => {
    assertTrustedSender(event);
    return {ok: true, items: listLibraryWallpapers(wallpapersDir)};
  });

  ipcMain.handle('wallpaper:delete', async (event, id) => {
    assertTrustedSender(event);
    return {ok: true, ...deleteLibraryWallpaper(wallpapersDir, id)};
  });

  return {
    handleMediaRequest(request) {
      const resolved = resolveMediaRequest(request.url, {
        wallpapersDir,
        getWorkshopDir: resolveActiveWorkshopDir,
      });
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
  ALLOWED_MEDIA_EXTS,
  ALLOWED_PREVIEW_EXTS,
  buildMediaResponse,
  deleteLibraryWallpaper,
  detectDefaultWorkshopDir,
  importWorkshopItem,
  listLibraryWallpapers,
  registerWallpaperWorkshop,
  resolveInside,
  resolveMediaRequest,
  sanitizeId,
  scanWorkshopDir,
};
