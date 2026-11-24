'use strict';
/**
 * 插件契约守卫：manifest v3 的形态/依赖/运行时/能力声明，以及加载前体检的失败路径。
 *
 * <p>只守「公共契约」：字段语义、依赖判定、原生模块必须声明权限、整体失败不半注册。
 * 样式与文案不在这里管。</p>
 */
const {test, describe, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const manager = require('../electron/plugins-manager.cjs');

const created = [];

afterEach(() => {
  while (created.length > 0) {
    const dir = created.pop();
    fs.rmSync(dir, {recursive: true, force: true});
  }
});

function makePluginDir(manifest, files = {}) {
  const base = fs.mkdtempSync(path.join(os.tmpdir(), 'lx-plugin-contract-'));
  created.push(base);
  const dir = path.join(base, 'demo');
  fs.mkdirSync(path.join(dir, 'dist'), {recursive: true});
  fs.writeFileSync(path.join(dir, 'manifest.json'), JSON.stringify(manifest, null, 2));
  fs.writeFileSync(path.join(dir, 'dist', 'index.js'), 'export function activate() {}');
  for (const [rel, content] of Object.entries(files)) {
    const target = path.join(dir, rel);
    fs.mkdirSync(path.dirname(target), {recursive: true});
    fs.writeFileSync(target, content);
  }
  return dir;
}

function baseManifest(extra = {}) {
  return {schemaVersion: 3, id: 'demo', name: 'Demo', version: '1.0.0', frontend: {main: 'dist/index.js'}, ...extra};
}

describe('manifest 契约', () => {
  test('单文件形态是默认值，且不携带依赖', () => {
    const manifest = manager.normalizeManifest(baseManifest());
    assert.equal(manifest.module, 'single');
    assert.deepEqual(manifest.dependencies, {});
    assert.equal(manifest.runtime, null);
    assert.deepEqual(manifest.permissions, []);
  });

  test('包形态解析 dependencies / runtime / permissions', () => {
    const manifest = manager.normalizeManifest(
      baseManifest({
        frontend: {main: 'dist/index.js', module: 'package'},
        dependencies: {'node-pty': '^1.1.0', '@scope/pkg': '~2.0.0'},
        runtime: {node: 'runtime/host.js'},
        permissions: ['native'],
      }),
    );
    assert.equal(manifest.module, 'package');
    assert.deepEqual(manifest.dependencies, {'node-pty': '^1.1.0', '@scope/pkg': '~2.0.0'});
    assert.deepEqual(manifest.runtime, {node: 'runtime/host.js'});
    assert.deepEqual(manifest.permissions, ['native']);
  });

  test('未知权限、非法形态、非法依赖名一律拒绝（不允许静默忽略）', () => {
    assert.throws(() => manager.normalizeManifest(baseManifest({permissions: ['root']})), /未知权限/);
    assert.throws(
      () => manager.normalizeManifest(baseManifest({frontend: {main: 'dist/index.js', module: 'bundle'}})),
      /module 只能是/,
    );
    assert.throws(() => manager.normalizeManifest(baseManifest({dependencies: {'bad name': '1.0.0'}})), /依赖名非法/);
    assert.throws(() => manager.normalizeManifest(baseManifest({runtime: {node: '../escape.js'}})), /路径非法/);
  });
});

describe('版本声明判定', () => {
  test('caret / tilde / 精确 / 通配', () => {
    assert.equal(manager.satisfiesDeclared('^1.1.0', '1.1.0'), true);
    assert.equal(manager.satisfiesDeclared('^1.1.0', '1.9.3'), true);
    assert.equal(manager.satisfiesDeclared('^1.1.0', '2.0.0'), false);
    assert.equal(manager.satisfiesDeclared('~1.1.0', '1.1.5'), true);
    assert.equal(manager.satisfiesDeclared('~1.1.0', '1.2.0'), false);
    assert.equal(manager.satisfiesDeclared('1.1.0', '1.1.0'), true);
    assert.equal(manager.satisfiesDeclared('1.1.0', '1.1.1'), false);
    assert.equal(manager.satisfiesDeclared('*', '9.9.9'), true);
    assert.equal(manager.satisfiesDeclared('^1.0.0', null), false);
    assert.throws(() => manager.satisfiesDeclared('>=1.0.0 <2.0.0', '1.2.0'), /不支持的版本声明/);
  });
});

describe('加载前体检', () => {
  test('合规包形态插件通过，依赖记下实际版本', () => {
    const dir = makePluginDir(
      baseManifest({
        frontend: {main: 'dist/index.js', module: 'package'},
        dependencies: {'node-pty': '^1.1.0'},
        permissions: ['native'],
      }),
      {
        'deps/node_modules/node-pty/package.json': JSON.stringify({name: 'node-pty', version: '1.1.0'}),
        'deps/node_modules/node-pty/build/Release/pty.node': 'binary',
      },
    );
    const result = manager.inspectPluginAt(dir);
    assert.equal(result.ok, true, JSON.stringify(result.errors));
    assert.equal(result.deps['node-pty'].actual, '1.1.0');
    assert.equal(result.deps['node-pty'].path, 'deps/node_modules/node-pty');
    assert.equal(result.nativeBinary, true);
  });

  test('声明了依赖但 deps 下没装 → DEP_MISSING 且整体失败', () => {
    const dir = makePluginDir(
      baseManifest({
        frontend: {main: 'dist/index.js', module: 'package'},
        dependencies: {'node-pty': '^1.1.0'},
      }),
    );
    const result = manager.inspectPluginAt(dir);
    assert.equal(result.ok, false);
    assert.deepEqual(result.errors.map(item => item.code), ['DEP_MISSING']);
  });

  test('依赖版本不符 → DEP_VERSION', () => {
    const dir = makePluginDir(
      baseManifest({
        frontend: {main: 'dist/index.js', module: 'package'},
        dependencies: {'node-pty': '^2.0.0'},
        permissions: ['native'],
      }),
      {'deps/node_modules/node-pty/package.json': JSON.stringify({version: '1.1.0'})},
    );
    const result = manager.inspectPluginAt(dir);
    assert.equal(result.ok, false);
    assert.deepEqual(result.errors.map(item => item.code), ['DEP_VERSION']);
  });

  test('带原生二进制却没声明 native → PERMISSION_REQUIRED', () => {
    const dir = makePluginDir(
      baseManifest({frontend: {main: 'dist/index.js', module: 'package'}}),
      {'deps/node_modules/fake/build/x.node': 'binary'},
    );
    const result = manager.inspectPluginAt(dir);
    assert.equal(result.ok, false);
    assert.deepEqual(result.errors.map(item => item.code), ['PERMISSION_REQUIRED']);
  });

  test('单文件形态声明了依赖 → MODULE_KIND', () => {
    const dir = makePluginDir(baseManifest({dependencies: {'node-pty': '^1.1.0'}}));
    const result = manager.inspectPluginAt(dir);
    assert.equal(result.ok, false);
    assert.deepEqual(result.errors.map(item => item.code), ['MODULE_KIND']);
  });

  test('安装记录里的 permissions 覆盖 manifest（防插件自己提权）', () => {
    const dir = makePluginDir(
      baseManifest({frontend: {main: 'dist/index.js', module: 'package'}}),
      {
        'deps/node_modules/fake/build/x.node': 'binary',
        '.source.json': JSON.stringify({zipPath: 'demo.zip', permissions: [], installedAt: '2026-01-01T00:00:00.000Z'}),
      },
    );
    const result = manager.inspectPluginAt(dir);
    // 安装时没确认 native，manifest 里也没有 → 仍然拒绝，且不算被覆盖成"通过"
    assert.equal(result.ok, false);
    assert.deepEqual(result.errors.map(item => item.code), ['PERMISSION_REQUIRED']);
  });
});

test('deps 文件数超过扫描上限时明确失败，不当成"没有原生模块"', () => {
  // 造一个超过上限的 deps 目录：结论不可信时必须报错，否则就能绕过 native 权限门槛
  const dir = makePluginDir(
    baseManifest({frontend: {main: 'dist/index.js', module: 'package'}}),
  );
  const depsDir = path.join(dir, 'deps', 'node_modules', 'fake');
  fs.mkdirSync(depsDir, {recursive: true});
  for (let i = 0; i < 4001; i += 1) {
    fs.writeFileSync(path.join(depsDir, `f${i}.js`), '');
  }
  const result = manager.inspectPluginAt(dir);
  assert.equal(result.ok, false);
  assert.deepEqual(result.errors.map(item => item.code), ['DEP_SCAN_LIMIT']);
});
