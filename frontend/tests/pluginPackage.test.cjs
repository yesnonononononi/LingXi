'use strict';
/**
 * zip 安装包契约守卫：结构、越界、符号链接、内容校验、能力确认。
 *
 * <p>这里自己拼 zip 而不借打包库：需要构造「符号链接」「`..` 条目」这类打包库
 * 会顺手规范掉的恶意包，这正是要守的东西。</p>
 */
const {test, describe, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const manager = require('../electron/plugins-manager.cjs');

const created = [];

afterEach(() => {
  while (created.length > 0) {
    fs.rmSync(created.pop(), {recursive: true, force: true});
  }
});

function makeTempDir(prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  created.push(dir);
  return dir;
}

function crc32(buffer) {
  let crc = ~0;
  for (const byte of buffer) {
    crc ^= byte;
    for (let bit = 0; bit < 8; bit += 1) {
      crc = (crc >>> 1) ^ (0xedb88320 & -(crc & 1));
    }
  }
  return ~crc >>> 0;
}

/**
 * 用 store 方式拼一个 zip。`entries` 每项：`{name, data?, mode?}`，
 * 目录条目自己给 `mode: 0o040755` 并以 `/` 结尾。
 */
function buildZip(entries) {
  const locals = [];
  const centrals = [];
  let offset = 0;
  for (const item of entries) {
    const nameBuf = Buffer.from(item.name, 'utf8');
    const data = item.data ?? Buffer.alloc(0);
    const crc = crc32(data);
    const local = Buffer.alloc(30);
    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(0, 8);
    local.writeUInt16LE(0, 10);
    local.writeUInt16LE(0, 12);
    local.writeUInt32LE(crc, 14);
    local.writeUInt32LE(data.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(nameBuf.length, 26);
    local.writeUInt16LE(0, 28);
    locals.push(local, nameBuf, data);

    const central = Buffer.alloc(46);
    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(0x033f, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(0, 10);
    central.writeUInt16LE(0, 12);
    central.writeUInt16LE(0, 14);
    central.writeUInt32LE(crc, 16);
    central.writeUInt32LE(data.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(nameBuf.length, 28);
    central.writeUInt16LE(0, 30);
    central.writeUInt16LE(0, 32);
    central.writeUInt16LE(0, 34);
    central.writeUInt16LE(0, 36);
    const mode = item.mode ?? (item.name.endsWith('/') ? 0o040755 : 0o100644);
    central.writeUInt32LE((mode * 0x10000) >>> 0, 38);
    central.writeUInt32LE(offset, 42);
    centrals.push(central, nameBuf);

    offset += local.length + nameBuf.length + data.length;
  }
  const centralBuf = Buffer.concat(centrals);
  const eocd = Buffer.alloc(22);
  eocd.writeUInt32LE(0x06054b50, 0);
  eocd.writeUInt16LE(0, 4);
  eocd.writeUInt16LE(0, 6);
  eocd.writeUInt16LE(entries.length, 8);
  eocd.writeUInt16LE(entries.length, 10);
  eocd.writeUInt32LE(centralBuf.length, 12);
  eocd.writeUInt32LE(offset, 16);
  eocd.writeUInt16LE(0, 20);
  return Buffer.concat([...locals, centralBuf, eocd]);
}

function manifestEntry(id, extra = {}) {
  const manifest = {
    schemaVersion: 3,
    id,
    name: `插件 ${id}`,
    version: '1.0.0',
    frontend: {main: 'index.js'},
    ...extra,
  };
  return {name: `${id}/manifest.json`, data: Buffer.from(JSON.stringify(manifest))};
}

function writeZip(dir, name, entries) {
  const file = path.join(dir, name);
  fs.writeFileSync(file, buildZip(entries));
  return file;
}

function readSourceMeta(dir) {
  return JSON.parse(fs.readFileSync(path.join(dir, '.source.json'), 'utf8'));
}

describe('zip 安装', () => {
  test('合规包安装成功，来源记为 zip 且不允许刷新快照', () => {
    const root = makeTempDir('lx-zip-ok-');
    const pluginsRoot = path.join(root, 'plugins');
    const zipPath = writeZip(root, 'demo.zip', [
      manifestEntry('demo', {frontend: {main: 'dist/index.js', module: 'package'}}),
      {name: 'demo/dist/index.js', data: Buffer.from('export function activate() {}')},
    ]);

    const manifest = manager.installFromZip(pluginsRoot, zipPath);
    assert.equal(manifest.id, 'demo');
    const installedDir = path.join(pluginsRoot, 'demo');
    // 顶层目录在解压时被剥掉，装完就是插件自己的根
    assert.equal(fs.existsSync(path.join(installedDir, 'demo')), false);
    assert.equal(fs.existsSync(path.join(installedDir, 'dist', 'index.js')), true);
    const meta = readSourceMeta(installedDir);
    assert.equal(meta.zipPath, zipPath);
    assert.equal(meta.sourceDir, '');
    assert.equal(meta.zipSha256, crypto.createHash('sha256').update(fs.readFileSync(zipPath)).digest('hex'));
    assert.throws(() => manager.refreshFromSource(pluginsRoot, 'demo'), /没有源目录可刷新/);
    // 失败安装不留临时目录
    assert.deepEqual(fs.readdirSync(pluginsRoot).filter(name => name.startsWith('.tmp-')), []);
  });

  test('结构违规的包一律拒绝：多顶层、id 不符、缺清单、路径穿越、符号链接', () => {
    const root = makeTempDir('lx-zip-bad-');
    const pluginsRoot = path.join(root, 'plugins');
    const cases = [
      {
        label: '多顶层目录',
        file: writeZip(root, 'multi.zip', [manifestEntry('demo'), {name: 'other/index.js', data: Buffer.from('')}]),
        pattern: /顶层必须是单一目录/,
      },
      {
        label: '顶层目录名与 id 不一致',
        file: writeZip(root, 'mismatch.zip', [
          {name: 'demo/manifest.json', data: Buffer.from(JSON.stringify({schemaVersion: 3, id: 'other', name: 'X', version: '1.0.0', frontend: {main: 'index.js'}}))},
        ]),
        pattern: /与清单 ID other 不一致/,
      },
      {
        label: '缺清单',
        file: writeZip(root, 'no-manifest.zip', [{name: 'demo/index.js', data: Buffer.from('')}]),
        pattern: /缺少 demo\/manifest\.json/,
      },
      {
        label: '路径穿越',
        file: writeZip(root, 'slip.zip', [manifestEntry('demo'), {name: 'demo/../../escape.js', data: Buffer.from('x')}]),
        pattern: /路径穿越/,
      },
      {
        label: '符号链接',
        file: writeZip(root, 'symlink.zip', [manifestEntry('demo'), {name: 'demo/link', data: Buffer.from('/etc/passwd'), mode: 0o120777}]),
        pattern: /符号链接/,
      },
    ];
    for (const item of cases) {
      assert.throws(() => manager.installFromZip(pluginsRoot, item.file), item.pattern, item.label);
    }
    // 一个都没落地：拒绝要发生在落盘之前
    assert.equal(fs.existsSync(path.join(pluginsRoot, 'demo')), false);
    assert.equal(fs.existsSync(path.join(root, 'escape.js')), false);
  });

  test('内容校验与能力确认：integrity 不符、权限未确认都拒绝，且不留半截快照', () => {
    const root = makeTempDir('lx-zip-integrity-');
    const pluginsRoot = path.join(root, 'plugins');
    const broken = writeZip(root, 'broken.zip', [
      manifestEntry('demo'),
      {name: 'demo/index.js', data: Buffer.from('evil')},
      {name: 'demo/integrity.json', data: Buffer.from(JSON.stringify({files: {'index.js': 'deadbeef'}}))},
    ]);
    assert.throws(() => manager.installFromZip(pluginsRoot, broken), /文件校验失败：index\.js/);
    assert.equal(fs.existsSync(path.join(pluginsRoot, 'demo')), false);

    const native = writeZip(root, 'native.zip', [
      manifestEntry('demo', {permissions: ['native']}),
      {name: 'demo/index.js', data: Buffer.from('export function activate() {}')},
      {name: 'demo/deps/node_modules/fake/build/x.node', data: Buffer.from('binary')},
    ]);
    assert.throws(
      () => manager.installFromZip(pluginsRoot, native, {confirmedPermissions: []}),
      /未确认的能力：native/,
    );
    assert.equal(fs.existsSync(path.join(pluginsRoot, 'demo')), false);
    // 确认过就能装，且能力快照落进来源记录
    const installed = manager.installFromZip(pluginsRoot, native, {confirmedPermissions: ['native']});
    assert.deepEqual(installed.permissions, ['native']);
    assert.deepEqual(readSourceMeta(path.join(pluginsRoot, 'demo')).permissions, ['native']);
  });

  test('声明式能力（storage/slots/settings）只是说明，不构成安装门槛', () => {
    const root = makeTempDir('lx-zip-declarative-');
    const pluginsRoot = path.join(root, 'plugins');
    const zipPath = writeZip(root, 'wallpaper.zip', [
      manifestEntry('demo', {permissions: ['storage', 'slots', 'settings']}),
      {name: 'demo/index.js', data: Buffer.from('export function activate() {}')},
    ]);
    // 一个都没勾也能装：这些能力不需要用户放行
    const manifest = manager.installFromZip(pluginsRoot, zipPath, {confirmedPermissions: []});
    assert.deepEqual(manifest.permissions, ['storage', 'slots', 'settings']);
    assert.deepEqual(readSourceMeta(path.join(pluginsRoot, 'demo')).permissions, ['storage', 'slots', 'settings']);
  });
});
