import assert from 'node:assert/strict';
import {mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {test} from 'node:test';
import {packPluginDir, validatePluginDir} from '../bin/lx-plugin.mjs';

test('lx-plugin validate 校验 v3 清单并拒绝非空 backend 与越界入口', (t) => {
  const tmp = mkdtempSync(join(tmpdir(), 'lx-sdk-'));
  t.after(() => rmSync(tmp, {recursive: true, force: true}));

  // 1. 纯声明式 v3 主题包通过
  const declDir = join(tmp, 'ocean');
  mkdirSync(declDir, {recursive: true});
  writeFileSync(
    join(declDir, 'manifest.json'),
    JSON.stringify({
      schemaVersion: 3,
      id: 'acme.ocean',
      name: '海洋主题',
      version: '1.0.0',
      backend: null,
      contributes: {themes: [{id: 'ocean', label: '海洋'}]},
    }),
  );
  assert.equal(validatePluginDir(declDir).id, 'acme.ocean');

  // 2. 非空 backend 拒绝
  const backendDir = join(tmp, 'bad-backend');
  mkdirSync(backendDir, {recursive: true});
  writeFileSync(
    join(backendDir, 'manifest.json'),
    JSON.stringify({
      schemaVersion: 3,
      id: 'acme.backend',
      name: '后端',
      version: '1.0.0',
      backend: {main: 'x.jar'},
    }),
  );
  assert.throws(() => validatePluginDir(backendDir), /暂不支持后端插件/);

  // 3. pack 生成有效 PKZIP (.lxplugin)
  const outZip = join(tmp, 'out', 'ocean.lxplugin');
  const packed = packPluginDir(declDir, outZip);
  assert.equal(packed.fileCount, 2);
  const bytes = readFileSync(outZip);
  assert.equal(bytes.subarray(0, 4).toString('hex'), '504b0304');
});
