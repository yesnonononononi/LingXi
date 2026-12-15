'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const { resolveUserDataDir } = require('../electron/user-data-dir.cjs');

/**
 * 接管逻辑是真文件系统操作，不用 mock 掉文件系统：mock 能验证「我按我以为的方式调了 API」，
 * 验证不了「接管完文件还在、旧名字真的消失」。每个用例一个临时 appData 根，互不干扰。
 */
function createAppData(t) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-userdata-'));
  t.after(() => fs.rmSync(root, { recursive: true, force: true }));
  return root;
}

/** 造一份「老用户」的目录：多层目录 + 文件，用来证明是整棵树接管而不是只搬顶层。 */
function seedDir(root, name, files) {
  for (const [relative, content] of Object.entries(files)) {
    const target = path.join(root, name, relative);
    fs.mkdirSync(path.dirname(target), { recursive: true });
    fs.writeFileSync(target, content);
  }
}

/** 废弃旧目录是异步删除的，等到它真的从盘上消失（带上限，避免删不掉时挂死用例）。 */
async function waitUntilGone(target, timeoutMs = 5000) {
  const deadline = Date.now() + timeoutMs;
  while (fs.existsSync(target) && Date.now() < deadline) {
    await new Promise(resolve => setTimeout(resolve, 20));
  }
}

test('旧目录存在时整棵改名成现行目录，旧名字不再存在于盘上', t => {
  const appData = createAppData(t);
  seedDir(appData, 'aether-agent-chat', {
    'data/lingxi.mv.db': 'db-content',
    'Local Storage/leveldb/000001.log': 'local-storage',
    '.lingxi/memory/wiki/模块.md': 'wiki',
  });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 深层文件必须都在：只搬顶层会让应用起来却没会话
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', 'data', 'lingxi.mv.db'), 'utf8'), 'db-content');
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', '.lingxi', 'memory', 'wiki', '模块.md'), 'utf8'), 'wiki');
  // 改名接管：旧目录名一并消失，不会留下两份档案
  assert.equal(fs.existsSync(path.join(appData, 'aether-agent-chat')), false);
});

test('现行目录已存在时不再接管，并存的废弃旧目录被清掉', async t => {
  const appData = createAppData(t);
  seedDir(appData, 'aether-agent-chat', { 'data/lingxi.mv.db': 'old' });
  seedDir(appData, 'LingXi', { 'data/lingxi.mv.db': 'new' });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 接管只能发生一次：再次启动绝不能拿旧数据覆盖用户已经写了一天的新数据
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi', 'data', 'lingxi.mv.db'), 'utf8'), 'new');
  await waitUntilGone(path.join(appData, 'aether-agent-chat'));
  assert.equal(fs.existsSync(path.join(appData, 'aether-agent-chat')), false);
});

test('全新用户两个目录都没有时直接用新目录', t => {
  const appData = createAppData(t);

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(resolved, path.join(appData, 'LingXi'));
  // 解析阶段不建目录：那是 Chromium 与后端的事，这里建了反而会干扰「首次启动」判断
  assert.equal(fs.existsSync(path.join(appData, 'LingXi')), false);
});

test('开发态与安装版各用一份目录，互不接管', t => {
  const appData = createAppData(t);
  seedDir(appData, 'aether-agent-chat', { 'data/packed.txt': 'packed' });
  seedDir(appData, 'aether-agent-chat-development', { 'data/dev.txt': 'dev' });

  const dev = resolveUserDataDir({ appDataDir: appData, isPackaged: false });
  const packed = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  assert.equal(dev, path.join(appData, 'LingXi-development'));
  assert.equal(packed, path.join(appData, 'LingXi'));
  // 交叉污染会让开发态的调试数据混进安装版
  assert.equal(fs.readFileSync(path.join(appData, 'LingXi-development', 'data', 'dev.txt'), 'utf8'), 'dev');
  assert.equal(fs.existsSync(path.join(appData, 'LingXi-development', 'data', 'packed.txt')), false);
});

test('改名失败时回落到旧目录，不让用户打不开应用', t => {
  const appData = createAppData(t);
  seedDir(appData, 'aether-agent-chat', { 'data/lingxi.mv.db': 'db' });

  // 真实成因是旧目录里有文件被占用（Windows 对含打开句柄的目录拒改），POSIX 上复现不了，
  // 这里直接让 renameSync 抛 EPERM 穿过真实的 catch 分支。
  const realRenameSync = fs.renameSync;
  fs.renameSync = () => {
    const error = new Error('EPERM: operation not permitted, rename');
    error.code = 'EPERM';
    throw error;
  };
  t.after(() => { fs.renameSync = realRenameSync; });

  const resolved = resolveUserDataDir({ appDataDir: appData, isPackaged: true });

  // 改名失败时本次沿用旧目录：数据能用远比目录名叫什么重要
  assert.equal(resolved, path.join(appData, 'aether-agent-chat'));
  assert.equal(fs.readFileSync(path.join(appData, 'aether-agent-chat', 'data', 'lingxi.mv.db'), 'utf8'), 'db');
  assert.equal(fs.existsSync(path.join(appData, 'LingXi')), false);
});
