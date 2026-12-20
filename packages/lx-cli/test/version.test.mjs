/**
 * `lx --version` 的契约：输出就是 package.json 的语义版本。
 *
 * <p>这个值同时也是 ACP initialize 的 agentInfo.version，Orca 一类宿主会解析它做版本门槛判定，
 * 因此不接受「哪个顺手写哪个」。</p>
 */
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { readFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const CLI_ENTRY = fileURLToPath(new URL('../dist/index.js', import.meta.url));
const PKG_VERSION = JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')).version;

test('lx --version 打印 package.json 的语义版本', () => {
  const result = spawnSync(process.execPath, [CLI_ENTRY, '--version'], { encoding: 'utf8' });
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout.trim(), PKG_VERSION);
  assert.match(result.stdout.trim(), /^\d+\.\d+\.\d+/);
});
