'use strict';
/**
 * 内置插件 zip 分发的守卫：解压到可写目录、zip 变了才重解、应用升级删掉的插件要清掉。
 *
 * <p>内置插件走的是与第三方安装**同一套**结构校验（顶层单目录、名等于 id、拒绝越界条目），
 * 唯一区别是不经过用户确认 —— 它随应用签名分发。这条一旦分叉，就会出现
 * 「用户包被拦、内置包放行」的规则漏洞。</p>
 */
const {test, describe, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const AdmZip = require('adm-zip');

const {prepareBuiltinPlugins} = require('../electron/plugins-manager.cjs');

const created = [];

afterEach(() => {
  while (created.length > 0) fs.rmSync(created.pop(), {recursive: true, force: true});
});

function makeTempDir(prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  created.push(dir);
  return dir;
}

function writeBuiltinZip(zipRoot, id, files) {
  fs.mkdirSync(zipRoot, {recursive: true});
  const zip = new AdmZip();
  for (const [rel, content] of Object.entries(files)) {
    zip.addFile(`${id}/${rel}`, Buffer.from(content));
  }
  zip.writeZip(path.join(zipRoot, `${id}.zip`));
}

function manifestOf(id) {
  return JSON.stringify({schemaVersion: 3, id, name: id, version: '1.0.0', frontend: {main: 'dist/index.js'}});
}

describe('内置插件 zip 分发', () => {
  test('没有 zip 时按目录形态原样返回（开发态）', () => {
    const root = makeTempDir('lx-builtin-dev-');
    fs.mkdirSync(path.join(root, 'demo'), {recursive: true});
    const result = prepareBuiltinPlugins({zipRoot: root, targetRoot: path.join(root, 'out')});
    assert.equal(result, root);
    assert.equal(fs.existsSync(path.join(root, 'out')), false);
  });

  test('解压到可写目录；zip 内容不变时不重复解压', () => {
    const root = makeTempDir('lx-builtin-zip-');
    const zipRoot = path.join(root, 'resources', 'plugins');
    const targetRoot = path.join(root, 'userData', 'plugins-builtin');
    writeBuiltinZip(zipRoot, 'demo', {'manifest.json': manifestOf('demo'), 'dist/index.js': 'export function activate(){}'});

    const first = prepareBuiltinPlugins({zipRoot, targetRoot});
    assert.equal(first, targetRoot);
    const installed = path.join(targetRoot, 'demo');
    assert.equal(fs.existsSync(path.join(installed, 'dist', 'index.js')), true);
    assert.equal(fs.existsSync(path.join(installed, 'demo')), false);

    // 内容没变：记录解压时间，再跑一次不该改动文件
    const before = fs.statSync(path.join(installed, 'dist', 'index.js')).mtimeMs;
    prepareBuiltinPlugins({zipRoot, targetRoot});
    assert.equal(fs.statSync(path.join(installed, 'dist', 'index.js')).mtimeMs, before);

    // 内容变了：必须重解，否则用户升级应用后还在跑旧插件
    writeBuiltinZip(zipRoot, 'demo', {'manifest.json': manifestOf('demo'), 'dist/index.js': 'export function activate(){return 2}'});
    prepareBuiltinPlugins({zipRoot, targetRoot});
    assert.match(fs.readFileSync(path.join(installed, 'dist', 'index.js'), 'utf8'), /return 2/);
  });

  test('结构违规的包跳过且不影响其它插件，不再分发的旧插件被清掉', () => {
    const root = makeTempDir('lx-builtin-bad-');
    const zipRoot = path.join(root, 'resources', 'plugins');
    const targetRoot = path.join(root, 'userData', 'plugins-builtin');
    writeBuiltinZip(zipRoot, 'good', {'manifest.json': manifestOf('good'), 'dist/index.js': 'ok'});
    // 包内 id 与文件名不一致：必须拒绝（否则可以顶掉另一个内置插件的身份）
    fs.mkdirSync(zipRoot, {recursive: true});
    const bad = new AdmZip();
    bad.addFile('other/manifest.json', Buffer.from(manifestOf('other')));
    bad.writeZip(path.join(zipRoot, 'mismatch.zip'));

    const result = prepareBuiltinPlugins({zipRoot, targetRoot});
    assert.equal(result, targetRoot);
    assert.equal(fs.existsSync(path.join(targetRoot, 'good', 'dist', 'index.js')), true);
    assert.equal(fs.existsSync(path.join(targetRoot, 'mismatch')), false);
    assert.equal(fs.existsSync(path.join(targetRoot, 'other')), false);

    // 应用升级后不再随包分发的插件：解压目录留着会被当成仍在支持
    fs.mkdirSync(path.join(targetRoot, 'removed-plugin'), {recursive: true});
    prepareBuiltinPlugins({zipRoot, targetRoot});
    assert.equal(fs.existsSync(path.join(targetRoot, 'removed-plugin')), false);
  });
});
