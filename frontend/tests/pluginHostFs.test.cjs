'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const test = require('node:test');

const {
  buildMediaResponse,
  registerPluginHostFs,
  resolveMediaRequest,
} = require('../electron/plugin-host-fs.cjs');

function withTempDir(t, prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  t.after(() => fs.rmSync(dir, {recursive: true, force: true}));
  return dir;
}

test('registerPluginHostFs：目录授权、跨插件隔离、只读目录/文本、导入与 Range 206 流式协议', async (t) => {
  const tmp = withTempDir(t, 'lx-host-fs-');
  const grantedDir = path.join(tmp, 'granted');
  const userDataDir = path.join(tmp, 'userData');
  fs.mkdirSync(path.join(grantedDir, 'sub'), {recursive: true});
  fs.writeFileSync(path.join(grantedDir, 'sub', 'meta.json'), '{"ok":true}');
  fs.writeFileSync(path.join(grantedDir, 'sub', 'clip.mp4'), Buffer.from('0123456789'));

  const handlers = new Map();
  const removed = [];
  const hostFs = registerPluginHostFs({
    ipcMain: {
      handle: (ch, fn) => handlers.set(ch, fn),
      removeHandler: (ch) => {
        removed.push(ch);
        handlers.delete(ch);
      },
    },
    dialog: {showOpenDialog: async () => ({canceled: false, filePaths: [grantedDir]})},
    userDataDir,
    getWindow: () => null,
    assertTrustedSender: (event) => {
      if (!event?.trusted) throw new Error('untrusted sender');
    },
  });

  // 未授权来源全拒
  await assert.rejects(
    () => handlers.get('host-fs:list-grants')({trusted: false}, {pluginId: 'plugin-a'}),
    /untrusted sender/,
  );

  // plugin-a 授权目录并读取
  const pick = await handlers.get('host-fs:pick-directory')({trusted: true}, {pluginId: 'plugin-a'});
  assert.equal(pick.ok, true);
  assert.ok(pick.grantId);

  const dirRes = await handlers.get('host-fs:read-dir')(
    {trusted: true},
    {pluginId: 'plugin-a', grantId: pick.grantId, relPath: 'sub'},
  );
  assert.equal(dirRes.entries.some(e => e.name === 'clip.mp4'), true);

  const textRes = await handlers.get('host-fs:read-text')(
    {trusted: true},
    {pluginId: 'plugin-a', grantId: pick.grantId, relPath: 'sub/meta.json'},
  );
  assert.equal(textRes.content, '{"ok":true}');

  // 批量读取子目录下指定文件（不漏出越界路径）
  const batchRes = await handlers.get('host-fs:read-subdir-text-batch')(
    {trusted: true},
    {pluginId: 'plugin-a', grantId: pick.grantId, targetFile: 'meta.json'},
  );
  assert.deepEqual(batchRes.items, [{dirName: 'sub', content: '{"ok":true}'}]);

  const batchEscapeRes = await handlers.get('host-fs:read-subdir-text-batch')(
    {trusted: true},
    {pluginId: 'plugin-a', grantId: pick.grantId, targetFile: '../../outside.txt'},
  );
  assert.deepEqual(batchEscapeRes.items, []);

  // 跨插件隔离：plugin-b 不能使用 plugin-a 的 grantId
  await assert.rejects(
    () => handlers.get('host-fs:read-text')(
      {trusted: true},
      {pluginId: 'plugin-b', grantId: pick.grantId, relPath: 'sub/meta.json'},
    ),
    /未授权/,
  );

  // 路径穿越拒绝
  await assert.rejects(
    () => handlers.get('host-fs:read-text')(
      {trusted: true},
      {pluginId: 'plugin-a', grantId: pick.grantId, relPath: '../outside.txt'},
    ),
    /非法/,
  );

  // 导入到 plugin-data/<pluginId> 并通过 lx-media:// Range 206 流式读取
  const imported = await handlers.get('host-fs:import-file')(
    {trusted: true},
    {pluginId: 'plugin-a', grantId: pick.grantId, relPath: 'sub/clip.mp4', targetName: 'demo.mp4'},
  );
  assert.equal(imported.item.mediaUrl, 'lx-media://plugin-data/plugin-a/demo.mp4');

  const grantsPath = path.join(userDataDir, 'plugin-data', '.grants.json');
  const resolved = resolveMediaRequest(imported.item.mediaUrl, {userDataDir, grantsPath});
  const res206 = buildMediaResponse(resolved, 'bytes=3-6');
  assert.equal(res206.status, 206);
  assert.equal(res206.headers.get('Content-Range'), 'bytes 3-6/10');
  assert.equal(await res206.text(), '3456');

  // grant 媒体越界访问拦截
  assert.equal(
    resolveMediaRequest(`lx-media://grant/plugin-a/${pick.grantId}/../../etc/passwd`, {userDataDir, grantsPath}),
    null,
  );

  // grant 支持 scene.pkg 等只读场景资产，但 plugin-data 仍限制流式音视频/图片
  const pkgPath = path.join(grantedDir, 'sub', 'scene.pkg');
  fs.writeFileSync(pkgPath, 'PKGV0001');
  const resolvedPkg = resolveMediaRequest(`lx-media://grant/plugin-a/${pick.grantId}/sub/scene.pkg`, {userDataDir, grantsPath});
  assert.ok(resolvedPkg);
  assert.equal(resolvedPkg.mimeType, 'application/octet-stream');

  // 列举与删除
  const listRes = await handlers.get('host-fs:list-data-files')({trusted: true}, {pluginId: 'plugin-a'});
  assert.equal(listRes.items.length, 1);
  await handlers.get('host-fs:delete-data-file')({trusted: true}, {pluginId: 'plugin-a', fileName: 'demo.mp4'});
  const afterDel = await handlers.get('host-fs:list-data-files')({trusted: true}, {pluginId: 'plugin-a'});
  assert.equal(afterDel.items.length, 0);

  hostFs.close();
  assert.equal(removed.length, 8);
});
