'use strict';
/**
 * `lx-plugin://` 协议的路径解析守卫。
 *
 * <p>它是渲染进程读取插件目录的唯一入口，越界与点开头这两条防线必须钉住：
 * 解析放宽一格，等于把整个插件目录（含 `.source.json`）暴露给渲染层。</p>
 */
const {test, describe, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const {parsePluginUrl, resolvePluginAsset, mimeTypeFor} = require('../electron/plugin-protocol.cjs');

const created = [];

afterEach(() => {
  while (created.length > 0) fs.rmSync(created.pop(), {recursive: true, force: true});
});

function makeTempDir(prefix) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), prefix));
  created.push(dir);
  return dir;
}

describe('lx-plugin URL 解析', () => {
  test('合法地址解析出插件 id 与相对路径', () => {
    assert.deepEqual(parsePluginUrl('lx-plugin://demo/dist/index.js'), {id: 'demo', relative: 'dist/index.js'});
    assert.deepEqual(parsePluginUrl('lx-plugin://my-plugin-2/a.css'), {id: 'my-plugin-2', relative: 'a.css'});
    // host 会被 URL 规范化成小写，插件 id 本身就是小写约定
    assert.deepEqual(parsePluginUrl('lx-plugin://Demo/x.js'), {id: 'demo', relative: 'x.js'});
  });

  test('越界、点开头、非法 id、其它协议一律拒绝', () => {
    const bad = [
      'lx-plugin://demo/.source.json',
      'lx-plugin://demo/deps/node_modules/.bin/x',
      'lx-plugin://demo/',
      'lx-plugin:///x.js',
      'lx-plugin://UPPER_CASE/x.js',
      'https://demo/x.js',
      'lx-plugin://demo/a%ZZ.js',
    ];
    for (const url of bad) {
      assert.equal(parsePluginUrl(url), null, url);
    }
    // WHATWG URL 会把明文与编码的点段一并规范化掉（`demo/%2e%2e/x` → `demo/x`），
    // 所以这里能断言的是「解析结果里不可能出现越界段」，而不是「必须拒绝」。
    for (const url of ['lx-plugin://demo/../secret.js', 'lx-plugin://demo/%2e%2e/secret.js']) {
      const parsed = parsePluginUrl(url);
      assert.equal(parsed?.id, 'demo', url);
      assert.doesNotMatch(parsed.relative, /\.\./, url);
    }
  });
});

describe('资源定位', () => {
  test('内置根优先，越界与非常规扩展名不给', () => {
    const root = makeTempDir('lx-plugin-proto-');
    const builtin = path.join(root, 'builtin', 'demo');
    const user = path.join(root, 'user', 'demo');
    fs.mkdirSync(path.join(builtin, 'dist'), {recursive: true});
    fs.mkdirSync(path.join(user, 'dist'), {recursive: true});
    fs.mkdirSync(path.join(builtin, 'src'), {recursive: true});
    fs.writeFileSync(path.join(builtin, 'dist', 'index.js'), 'builtin');
    fs.writeFileSync(path.join(user, 'dist', 'index.js'), 'user');
    fs.writeFileSync(path.join(builtin, 'package.json'), '{}');
    fs.writeFileSync(path.join(builtin, 'src', 'index.ts'), 'x');
    const roots = [builtin, user];

    assert.equal(resolvePluginAsset(roots, 'dist/index.js'), path.join(builtin, 'dist', 'index.js'));
    // 白名单外的扩展名：插件目录里的源码不该给渲染层
    assert.equal(resolvePluginAsset(roots, 'src/index.ts'), null);
    assert.equal(resolvePluginAsset(roots, 'dist'), null);
    assert.equal(resolvePluginAsset(roots, '../user/dist/index.js'), null);
    assert.equal(resolvePluginAsset([null, user], 'dist/index.js'), path.join(user, 'dist', 'index.js'));
  });

  test('MIME 按扩展名给出，未知按二进制', () => {
    assert.match(mimeTypeFor('a/b.js'), /javascript/);
    assert.match(mimeTypeFor('a/b.css'), /text\/css/);
    assert.match(mimeTypeFor('a/b.woff2'), /font\/woff2/);
    assert.equal(mimeTypeFor('a/b.unknown'), 'application/octet-stream');
  });
});
