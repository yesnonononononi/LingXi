'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

const {
  buildMediaResponse,
  deleteLibraryWallpaper,
  importWorkshopItem,
  listLibraryWallpapers,
  registerWallpaperWorkshop,
  resolveMediaRequest,
  scanWorkshopDir,
} = require('../electron/wallpaper-workshop.cjs');

function withTempDir(t, prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  t.after(() => fs.rmSync(dir, {recursive: true, force: true}));
  return dir;
}

test('scanWorkshopDir：解析工坊 project.json，区分可播放视频/图片与 scene，拦截路径穿越', (t) => {
  const tmp = withTempDir(t, 'lx-workshop-');
  const itemVideo = path.join(tmp, '1001');
  fs.mkdirSync(itemVideo, {recursive: true});
  fs.writeFileSync(path.join(itemVideo, 'project.json'), JSON.stringify({
    title: 'Neon Rain',
    type: 'video',
    file: 'bg.mp4',
    preview: 'preview.jpg',
  }));
  fs.writeFileSync(path.join(itemVideo, 'bg.mp4'), Buffer.from('0123456789abcdef'));
  fs.writeFileSync(path.join(itemVideo, 'preview.jpg'), Buffer.from('img'));

  const itemScene = path.join(tmp, '1002');
  fs.mkdirSync(itemScene, {recursive: true});
  fs.writeFileSync(path.join(itemScene, 'project.json'), JSON.stringify({
    title: '3D Scene',
    type: 'scene',
    file: 'scene.pkg',
    preview: 'preview.png',
  }));
  fs.writeFileSync(path.join(itemScene, 'scene.pkg'), Buffer.from('pkg'));
  fs.writeFileSync(path.join(itemScene, 'preview.png'), Buffer.from('png'));

  const itemEvil = path.join(tmp, '1003');
  fs.mkdirSync(itemEvil, {recursive: true});
  fs.writeFileSync(path.join(itemEvil, 'project.json'), JSON.stringify({
    title: 'Traversal',
    type: 'video',
    file: '../../secret.mp4',
    preview: '../evil.png',
  }));

  const scanned = scanWorkshopDir(tmp);
  assert.equal(scanned.length, 3);
  const video = scanned.find(x => x.id === '1001');
  assert.equal(video.playable, true);
  assert.equal(video.kind, 'video');
  assert.equal(video.previewUrl, 'lx-media://workshop-preview/1001/preview.jpg');

  const scene = scanned.find(x => x.id === '1002');
  assert.equal(scene.playable, false);
  assert.equal(scene.file, null);
  assert.equal(scene.previewUrl, 'lx-media://workshop-preview/1002/preview.png');

  const evil = scanned.find(x => x.id === '1003');
  assert.equal(evil.playable, false);
  assert.equal(evil.previewUrl, null);
});

test('importWorkshopItem / listLibraryWallpapers / deleteLibraryWallpaper 与 Range 206 流式响应', async (t) => {
  const tmp = withTempDir(t, 'lx-wp-lib-');
  const workshopDir = path.join(tmp, 'workshop');
  const wallpapersDir = path.join(tmp, 'wallpapers');
  const itemDir = path.join(workshopDir, '2001');
  fs.mkdirSync(itemDir, {recursive: true});
  fs.writeFileSync(path.join(itemDir, 'loop.mp4'), Buffer.from('0123456789'));
  fs.writeFileSync(path.join(itemDir, 'preview.jpg'), Buffer.from('prev'));

  const imported = importWorkshopItem(wallpapersDir, workshopDir, {itemId: '2001', file: 'loop.mp4'});
  assert.equal(imported.kind, 'video');
  assert.match(imported.mediaUrl, /^lx-media:\/\/wallpapers\//);

  const list = listLibraryWallpapers(wallpapersDir);
  assert.equal(list.length, 1);
  assert.equal(list[0].id, imported.id);

  // Range 206 请求
  const resolved = resolveMediaRequest(imported.mediaUrl, {wallpapersDir, getWorkshopDir: () => workshopDir});
  const res206 = buildMediaResponse(resolved, 'bytes=2-5');
  assert.equal(res206.status, 206);
  assert.equal(res206.headers.get('Content-Range'), 'bytes 2-5/10');
  assert.equal(await res206.text(), '2345');

  // 路径穿越一律返回 null / 404
  assert.equal(
    resolveMediaRequest('lx-media://wallpapers/../secret.mp4', {wallpapersDir, getWorkshopDir: () => workshopDir}),
    null,
  );
  assert.equal(
    resolveMediaRequest('lx-media://workshop-preview/2001/../../etc/passwd', {wallpapersDir, getWorkshopDir: () => workshopDir}),
    null,
  );

  assert.throws(() => importWorkshopItem(wallpapersDir, workshopDir, {itemId: '../evil', file: 'loop.mp4'}));

  deleteLibraryWallpaper(wallpapersDir, imported.id);
  assert.equal(listLibraryWallpapers(wallpapersDir).length, 0);
});

test('registerWallpaperWorkshop IPC 来源校验与 close 注销', async (t) => {
  const tmp = withTempDir(t, 'lx-wp-ipc-');
  const handlers = new Map();
  const removed = [];
  const ipcMain = {
    handle: (ch, fn) => handlers.set(ch, fn),
    removeHandler: (ch) => {
      removed.push(ch);
      handlers.delete(ch);
    },
  };
  const workshop = registerWallpaperWorkshop({
    ipcMain,
    dialog: {showOpenDialog: async () => ({canceled: true, filePaths: []})},
    userDataDir: tmp,
    getWindow: () => null,
    assertTrustedSender: (event) => {
      if (!event?.trusted) throw new Error('untrusted sender');
    },
  });

  assert.equal(handlers.size, 5);
  await assert.rejects(() => handlers.get('wallpaper:list')({trusted: false}), /untrusted sender/);
  const listRes = await handlers.get('wallpaper:list')({trusted: true});
  assert.deepEqual(listRes, {ok: true, items: []});

  workshop.close();
  assert.equal(removed.length, 5);
  assert.equal(handlers.size, 0);
});
