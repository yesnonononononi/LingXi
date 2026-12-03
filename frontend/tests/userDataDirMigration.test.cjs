'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { resolveUserDataDir } = require('../electron/user-data-dir.cjs');

/**
 * 迁移逻辑是真文件系统操作，不用 mock：mock 能验证「我按我以为的方式调了 API」，
 * 验证不了「复制出来的目录里真有文件、中断后不会留下半个档案」。
 * 每个用例一个临时 appData 根，互不干扰。
 */
function createAppData(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-userdata-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return root;
}

/** 造一份「老用户」的目录：多层目录 + 文件，用来证明是整体复制而不是只搬顶层。 */
function seedLegacy(root, name, files) {
  for (const [relative, content] of Object.entries(files)) {
    const target = path.join(root, name, relative);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, content);
  }
}

test('旧目录存在时复制成新目录，旧目录原样保留作回滚点', t => {
  const appData = createAppData(t);
  seedLegacy(appData, 'aether-agent-chat', {
    'data/lingxi.mv.db': 'db-content',
    'Local Storage/leveldb/000001.log': 'local-storage',
    '.lingxi/memory/wiki/模块.md': 'wiki',
  });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 深层文件必须都在：只复制顶层会让应用起来却没会话
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', 'data', 'lingxi.mv.db'), 'utf8'), 'db-content');
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', '.lingxi', 'memory', 'wiki', '模块.md'), 'utf8'), 'wiki');
  // 旧目录是回滚点，一个字节都不许删
  assert.equal(fs.readFileSync(path.join(appData, 'aether-agent-chat', 'data', 'lingxi.mv.db'), 'utf8'), 'db-content');
  // 中转目录不能残留，否则下次启动会被当成「现行目录已存在」
  assert.equal(fs.existsSync(path.join(appData, 'LingXi.migrating')), false);
});

test('新目录已存在时不再迁移，也不会被旧目录覆盖', t => {
  const appData = createAppData(t);
  seedLegacy(appData, 'aether-agent-chat', { 'data/lingxi.mv.db': 'old' });
  seedLegacy(appData, 'LingXi', { 'data/lingxi.mv.db': 'new' });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 迁移只能发生一次：再次启动绝不能拿旧数据覆盖用户已经写了一天的新数据
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', 'data', 'lingxi.mv.db'), 'utf8'), 'new');
});

test('全新用户两个目录都没有时直接用新目录', t => {
  const appData = createAppData(t);

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 解析阶段不建目录：那是 Chromium 与后端的事，这里建了反而会干扰「首次启动」判断
  assert.equal(fs.existsSync(path.join(appData, 'LingXi')), false);
});

test('开发态与安装版各用一份目录，互不迁移', t => {
  const appData = createAppData(t);
  seedLegacy(appData, 'aether-agent-chat', { 'data/packed.txt': 'packed' });
  seedLegacy(appData, 'aether-agent-chat-development', { 'data/dev.txt': 'dev' });

  const dev = resolveUserDataDir({ appDataDir: appData, isPackaged: false });
  const packed = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(dev, path.join(appData, 'LingXi-development'));
  assert.equal(packed, path.join(appData, 'LingXi'));
  // 交叉污染会让开发态的调试数据混进安装版
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi-development', 'data', 'dev.txt'), 'utf8'), 'dev');
  assert.equal(fs.existsSync(path.join(appData, 'LingXi-development', 'data', 'packed.txt')), false);
});

test('上一轮中断留下的中转目录会被清掉，不会混进这次迁移结果', t => {
  const appData = createAppData(t);
  seedLegacy(appData, 'aether-agent-chat', { 'data/lingxi.mv.db': 'good' });
  // 模拟上次复制到一半被杀：中转目录里是半成品
  seedLegacy(appData, 'LingXi.migrating', { 'data/lingxi.mv.db': 'truncated', 'data/stale.tmp': 'leftover' });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', 'data', 'lingxi.mv.db'), 'utf8'), 'good');
  // 半成品里的残留文件一旦被当成真实数据，用户会看到不存在于任何会话的内容
  assert.equal(fs.existsSync(path.join(appData, 'LingXi', 'data', 'stale.tmp')), false);
});

test('迁移失败时回落到旧目录，不让用户打不开应用', t => {
  const appData = createAppData(t);
  seedLegacy(appData, 'aether-agent-chat', { 'data/lingxi.mv.db': 'db' });

  // 复制失败的真实成因是磁盘满、杀软锁文件、权限不足 —— 本地没法稳定复现，
  // 这里直接让 cpSync 抛 ENOSPC 穿过真实的 catch 分支。
  const realCpSync = fs.cpSync;
  fs.cpSync = () => {
    const error = new Error('ENOSPC: no space left on device');
    error.code = 'ENOSPC';
    throw error;
  };
  t.after(() => { fs.cpSync = realCpSync; });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  // 复制失败时本次沿用旧目录：数据能用远比目录名叫什么重要
  assert.equal(resolved, path.join(appData, 'aether-agent-chat'));
  assert.equal(fs.readFileSync(path.join(appData, 'aether-agent-chat', 'data', 'lingxi.mv.db'), 'utf8'), 'db');
  // 失败也必须清掉中转目录，否则下次启动会被当成「现行目录已存在」而永远不再迁移
  assert.equal(fs.existsSync(path.join(appData, 'LingXi.migrating')), false);
  assert.equal(fs.existsSync(path.join(appData, 'LingXi')), false);
});
