/**
 * Tauri 宿主命令双向契约测试。
 *
 * <p>验证前端 `src/utils/tauriBridge.ts` 中 `SHELL_CMD` 常量表与 Rust 宿主
 * `src-tauri/src/lib.rs` 中 `tauri::generate_handler![...]` 注册表 1-to-1 对齐，
 * 避免两端命令名漂移或漏注册。</p>
 */
const {test, describe} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const BRIDGE_PATH = path.join(FRONTEND_ROOT, 'src', 'utils', 'tauriBridge.ts');
const LIB_RS_PATH = path.join(FRONTEND_ROOT, 'src-tauri', 'src', 'lib.rs');

function extractShellCmds(source) {
  const match = /export const SHELL_CMD = \{([\s\S]*?)\} as const;/.exec(source);
  assert.ok(match, 'tauriBridge.ts 中未找到 SHELL_CMD 常量表');
  const cmds = [];
  for (const line of match[1].split(/\r?\n/)) {
    const m = /^\s*[A-Za-z0-9_]+:\s*'([a-z0-9_]+)',?\s*$/.exec(line);
    if (m) cmds.push(m[1]);
  }
  return cmds;
}

function extractRustHandlers(source) {
  const match = /tauri::generate_handler!\[([\s\S]*?)\]/.exec(source);
  assert.ok(match, 'src-tauri/src/lib.rs 中未找到 tauri::generate_handler![...]');
  const cmds = [];
  for (const rawLine of match[1].split(/\r?\n/)) {
    const line = rawLine.replace(/\/\/.*$/, '').trim();
    const m = /^([a-z0-9_]+),?$/.exec(line);
    if (m) cmds.push(m[1]);
  }
  return cmds;
}

describe('Tauri 宿主命令双向契约', () => {
  test('SHELL_CMD 与 lib.rs generate_handler! 双向 1-to-1 对齐且无重复', () => {
    const bridgeSource = fs.readFileSync(BRIDGE_PATH, 'utf8');
    const libSource = fs.readFileSync(LIB_RS_PATH, 'utf8');

    const frontendCmds = extractShellCmds(bridgeSource);
    const rustCmds = extractRustHandlers(libSource);

    assert.ok(frontendCmds.length >= 90, `SHELL_CMD 命令数异常偏少: ${frontendCmds.length}`);
    assert.ok(rustCmds.length >= 90, `generate_handler! 命令数异常偏少: ${rustCmds.length}`);

    const frontendSet = new Set(frontendCmds);
    const rustSet = new Set(rustCmds);
    assert.equal(frontendSet.size, frontendCmds.length, 'SHELL_CMD 中存在重复命令名');
    assert.equal(rustSet.size, rustCmds.length, 'generate_handler! 中存在重复命令名');

    const missingInRust = frontendCmds.filter(cmd => !rustSet.has(cmd));
    const unusedInFrontend = rustCmds.filter(cmd => !frontendSet.has(cmd));

    assert.deepEqual(missingInRust, [], `前端调用但 Rust 未注册的命令: ${missingInRust.join(', ')}`);
    assert.deepEqual(unusedInFrontend, [], `Rust 已注册但前端 SHELL_CMD 未声明的命令: ${unusedInFrontend.join(', ')}`);
  });
});
