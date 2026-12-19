'use strict';
/**
 * 「宿主零插件专属痕迹」门禁的守卫用例。
 *
 * <p>为什么单独守这两条：判据曾是「任意位置出现 pe+t 三个字母」，既漏掉词根形式
 * （宿主里这类命名的常态），又把 `ScopeTest` 的 `peT`、`snippet` 的 `pet` 误判成命中。
 * 只在一个方向上出错的门禁等于没有门禁，所以命中集与豁免集都钉在这里。</p>
 *
 * <p><b>本文件为什么拼接字符串、变量也不叫那个词</b>：它自己就落在宿主的 `tests/`
 * 扫描范围内，写死被测词会让「真实仓库零残留」那条用例永远红。拼接是既有先例
 * （见 `developmentIsolation.test.cjs` 的 TMPDIR 针）。</p>
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { TMP_ROOT } = require('./support/tmp-paths.cjs');

const WORD = ['pe', 't'].join('');
const withWord = (suffix) => WORD + suffix;
const withCamelWord = (suffix) => WORD.charAt(0).toUpperCase() + WORD.slice(1) + suffix;

const GATE_PATH = path.join(__dirname, '..', 'scripts', 'check-host-residue.mjs');
const REPO_ROOT = path.resolve(__dirname, '..', '..');

async function loadGate() {
  return import(pathToFileURL(GATE_PATH).href);
}

function buildSandbox(label) {
  const root = path.join(TMP_ROOT, `lx-host-clean-${process.pid}-${label}`);
  fs.rmSync(root, { recursive: true, force: true });
  const frontend = path.join(root, 'frontend');
  for (const dir of ['src-tauri/src', 'src-tauri/capabilities', 'src', 'scripts', 'tests', 'public']) {
    fs.mkdirSync(path.join(frontend, dir), { recursive: true });
  }
  fs.mkdirSync(path.join(root, '.github', 'workflows'), { recursive: true });
  fs.writeFileSync(path.join(frontend, 'package.json'), '{}\n');
  fs.writeFileSync(path.join(root, '.gitignore'), '/docs/*\n');
  return { root, frontend };
}

test('词根判据：常见写法全部命中', async () => {
  const { RESIDUE_PATTERN } = await loadGate();
  const hit = [
    WORD,
    withWord('-poses'),
    withWord('DevServer'),
    'get' + withCamelWord('Prefs'),
    WORD.toUpperCase() + '_ORPHAN',
    withWord(':prefs-set'),
    withWord('.html'),
    'vite.' + WORD + '.config.ts',
    'lx_' + WORD,
  ];
  for (const sample of hit) assert.equal(RESIDUE_PATTERN.test(sample), true, `应命中: ${sample}`);
});

test('词根判据：同形词不误判', async () => {
  const { RESIDUE_PATTERN } = await loadGate();
  const miss = ['ScopeTest', 'snippet', 'competition', 'trumpet', withWord('ition'), 'Petal', 'repeat', 'type'];
  for (const sample of miss) assert.equal(RESIDUE_PATTERN.test(sample), false, `不应命中: ${sample}`);
});

test('中文判据：中文写法命中，邻近词不误判', async () => {
  const { CN_RESIDUE_PATTERN } = await loadGate();
  // 用码位拼接，避免本文件自己带中文被禁词（它就在扫描范围内）
  const cnWord = '\u684c\u5ba0';
  assert.equal(CN_RESIDUE_PATTERN.test(`// ${cnWord}与托盘已在前面建好`), true, '中文写法必须命中');
  for (const sample of ['便签', '计时器', '桌面宠物'.slice(0, 2) + '物', '桌']) {
    assert.equal(CN_RESIDUE_PATTERN.test(sample), false, `不应命中: ${sample}`);
  }
});

test('沙箱：Rust 源码与注释里的残留也要报红，缺目录直接报错', async () => {
  const { root, frontend } = buildSandbox('cn');
  const cnWord = '\u684c\u5ba0';
  fs.writeFileSync(path.join(frontend, 'src-tauri', 'src', 'legacy.rs'), `// ${cnWord}迁移前的遗留说明\npub fn ok() {}\n`);
  const { runResidueCheck } = await loadGate();
  const joined = runResidueCheck({ frontendRoot: frontend, repoRoot: root }).problems.join('\n');
  assert.match(joined, /legacy\.rs/, 'Rust 源码注释里的中文写法必须报红');
  fs.rmSync(path.join(frontend, 'src-tauri', 'src'), { recursive: true, force: true });
  const missingJoined = runResidueCheck({ frontendRoot: frontend, repoRoot: root }).problems.join('\n');
  assert.match(missingJoined, /门禁扫描目标目录缺失/, '关键目录缺失必须报红');
  fs.rmSync(root, { recursive: true, force: true });
});

test('沙箱：源码里的词根被抓住，注释与同形词不算', async () => {
  const { root, frontend } = buildSandbox('source');
  fs.writeFileSync(path.join(frontend, 'src', 'leak.ts'), `export const ${withWord('DevServer')} = 1;\n`);
  fs.writeFileSync(path.join(frontend, 'src', 'noted.ts'), `// 历史说明：${withWord('-poses')}\nexport const ok = 1;\n`);
  fs.writeFileSync(path.join(frontend, 'src', 'scoped.ts'), 'export class ScopeTest {}\nexport const snippet = 1;\n');
  const { runResidueCheck } = await loadGate();
  const joined = runResidueCheck({ frontendRoot: frontend, repoRoot: root }).problems.join('\n');
  assert.match(joined, /leak\.ts/, '源码里的词根必须报红');
  assert.doesNotMatch(joined, /noted\.ts/, '注释里的提法不该报红');
  assert.doesNotMatch(joined, /scoped\.ts/, 'ScopeTest / snippet 不该报红');
  fs.rmSync(root, { recursive: true, force: true });
});

test('沙箱：根配置与忽略规则也在扫描范围内', async () => {
  const { root, frontend } = buildSandbox('config');
  fs.writeFileSync(path.join(root, '.gitignore'), `/docs/*\n!docs/assets/desktop-${WORD}/\n`);
  const { runResidueCheck } = await loadGate();
  const joined = runResidueCheck({ frontendRoot: frontend, repoRoot: root }).problems.join('\n');
  assert.match(joined, /\.gitignore/, '.gitignore 里的例外规则必须报红');
  fs.rmSync(root, { recursive: true, force: true });
});

test('真实仓库当前状态：宿主零残留', async () => {
  const { runResidueCheck } = await loadGate();
  const result = runResidueCheck({
    frontendRoot: path.join(REPO_ROOT, 'frontend'),
    repoRoot: REPO_ROOT,
  });
  assert.deepEqual(result.problems, []);
});
