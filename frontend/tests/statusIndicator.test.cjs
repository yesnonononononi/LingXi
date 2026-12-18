/**
 * 状态指示样式契约（彩色状态圆点已移除）。
 *
 * 锁三件事：
 * 1. 圆点样式层与映射函数不得回归：`status-indicator.css` 不再存在，`style.css` 不再引入。
 * 2. 全仓不得再引入 `lx-live-dot` 或三处色点映射函数 —— 状态改由文字（`toolStatusText`）表达。
 * 3. 全仓不再出现 Tailwind 默认 animate-pulse —— 它会让「进行中」的节奏跟着框架默认值漂移。
 *
 * 例外：主侧栏会话行（`SessionStateIndicator.vue`）用本地类名 `.session-state-dot` 呈现彩色圆点，
 * 是有意保留的例外，不在本文件「全仓不得回退到彩色状态圆点」断言的覆盖范围内。
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '..');
const read = rel => fs.readFileSync(path.join(root, rel), 'utf8');

/** 递归收集 src 下的源码文件（.vue / .ts / .css），用于「全仓不得回退」类断言。 */
function collectSources(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectSources(full, out);
    else if (/\.(vue|ts|css)$/.test(entry.name)) out.push(full);
  }
  return out;
}

const stripComments = text => text
  .replace(/\/\*[\s\S]*?\*\//g, '')
  .replace(/^\s*\/\/.*$/gm, '');

test('圆点样式层与入口引入一并退场', () => {
  assert.equal(fs.existsSync(path.join(root, 'src/styles/status-indicator.css')), false,
    'status-indicator.css 已随圆点样式删除');
  assert.doesNotMatch(read('src/style.css'), /status-indicator\.css/, 'style.css 不得再引入圆点样式层');
});

test('全仓不得回退到彩色状态圆点', () => {
  const offenders = collectSources(path.join(root, 'src'))
    .filter(file => /\blx-live-dot\b|\bcardDotClass\b|\bsubItemStatusDotClass\b|\btoolStatusDotClass\b/
      .test(stripComments(fs.readFileSync(file, 'utf8'))))
    .map(file => path.relative(root, file));
  assert.deepEqual(offenders, [], `以下文件仍在用状态圆点：${offenders.join(', ')}`);
});

test('全仓不再使用 Tailwind 默认 animate-pulse', () => {
  // 注释里允许解释「为什么不用它」，所以剥离注释后再扫：豁免整个文件会放过真实回退。
  const offenders = collectSources(path.join(root, 'src'))
    .filter(file => /animate-pulse/.test(stripComments(fs.readFileSync(file, 'utf8'))))
    .map(file => path.relative(root, file));
  assert.deepEqual(offenders, [], `以下文件仍在使用 animate-pulse：${offenders.join(', ')}`);
});
