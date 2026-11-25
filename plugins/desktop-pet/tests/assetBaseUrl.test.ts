/**
 * §4.2 资产基址单一真源守卫：
 * 源码 `src/**` 内不得再出现 `lxa://` 字面量，`lx-plugin://` 只允许出现在 `src/assets/base-url.ts`。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { readdirSync, readFileSync } from 'node:fs';
import { dirname, join, relative } from 'node:path';
import { fileURLToPath } from 'node:url';
import { resolveAssetBase, resolveAssetUrl } from '../src/assets/base-url';

const PLUGIN_ROOT = join(dirname(fileURLToPath(import.meta.url)), '..');
const SRC_ROOT = join(PLUGIN_ROOT, 'src');

function collectTsFiles(dir: string): string[] {
  const out: string[] = [];
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) out.push(...collectTsFiles(full));
    else if (entry.name.endsWith('.ts') || entry.name.endsWith('.css')) out.push(full);
  }
  return out;
}

test('resolveAssetUrl 归一化相对路径与旧协议路径', () => {
  assert.equal(resolveAssetUrl('pet-poses/sit/sit_neutral@2x.webp'), 'lx-plugin://desktop-pet/assets/live2d/pet-poses/sit/sit_neutral@2x.webp');
  assert.equal(resolveAssetUrl('lxa://pet-v3/body.webp'), 'lx-plugin://desktop-pet/assets/live2d/pet-v3/body.webp');
  assert.equal(resolveAssetBase('pet-p1'), 'lx-plugin://desktop-pet/assets/live2d/pet-p1/');
});

test('src/** 不得出现 lxa://，且 lx-plugin:// 只允许出现在 src/assets/base-url.ts', () => {
  const files = collectTsFiles(SRC_ROOT);
  assert.ok(files.length > 10, '扫描集过小');
  const lxaOffenders: string[] = [];
  const pluginSchemeOffenders: string[] = [];
  for (const file of files) {
    const rel = relative(PLUGIN_ROOT, file).replace(/\\/g, '/');
    const code = readFileSync(file, 'utf8')
      .replace(/\/\*[\s\S]*?\*\//g, '')
      .replace(/(^|[^:])\/\/[^\n]*/g, '$1');
    if (code.includes('lxa://')) lxaOffenders.push(rel);
    if (code.includes('lx-plugin://') && rel !== 'src/assets/base-url.ts') {
      pluginSchemeOffenders.push(rel);
    }
  }
  assert.deepEqual(lxaOffenders, [], `源码中仍存在 lxa:// 字面量：${lxaOffenders.join(', ')}`);
  assert.deepEqual(pluginSchemeOffenders, [], `lx-plugin:// 只能出现在 base-url.ts：${pluginSchemeOffenders.join(', ')}`);
});
