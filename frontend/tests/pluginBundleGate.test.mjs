/**
 * 插件产物门禁的 C-1 / C-6 双轨守卫。
 *
 * <p>形态决定规则：单文件形态走 Blob/data URL，任何外部引用都解析不到；包形态走
 * `lx-plugin://`，闭在插件目录内的相对引用是合法的、也是它存在的意义。这条规则一旦放松到
 * 裸包名，前端产物就开始偷偷依赖宿主依赖树。</p>
 */
import assert from 'node:assert/strict';
import {mkdirSync, mkdtempSync, rmSync, writeFileSync} from 'node:fs';
import {tmpdir} from 'node:os';
import {join} from 'node:path';
import {test} from 'node:test';

import {
    findBadUrls,
    findExternalRefs,
    findHostDependencyLeaks,
    normalizeInsidePlugin
} from '../scripts/check-plugin-bundles.mjs';

test('C-1 单文件形态：任何外部引用都不行', () => {
  assert.deepEqual(findExternalRefs("import x from './chunk.js';", 'single'), ['./chunk.js']);
  assert.deepEqual(findExternalRefs("import x from 'vue';", 'single'), ['vue']);
  assert.deepEqual(findExternalRefs("const m = await import('./x.js');", 'single'), ['./x.js']);
  assert.equal(findExternalRefs('export function activate() { return 1; }', 'single').length, 0);
});

test('C-1 包形态：放行插件目录内的相对引用，裸包名与越界引用仍然禁止', () => {
  assert.deepEqual(findExternalRefs("import x from './chunk.js';", 'package'), []);
  assert.deepEqual(findExternalRefs("import x from '../assets/a.js';", 'package'), []);
  assert.deepEqual(findExternalRefs("import x from 'node-pty';", 'package'), ['node-pty']);
  assert.deepEqual(findExternalRefs("import x from '../../outside.js';", 'package'), ['越界引用 ../../outside.js']);
});

test('C-1 不误伤对象字面量里的 from 键', () => {
  const js = 'const t = () => ({ from: e.glow, light: e.light });\nexport {t as activate};';
  assert.deepEqual(findExternalRefs(js, 'single'), []);
});

test('C-1 只认代码区：字符串与模板串里的 from / import 不算引用', () => {
  // three 的 GLTFLoader 真有一条模板串：`Converting vertex colors from "srgb-linear"`
  const template = 'const msg = (cs) => console.warn(`Converting vertex colors from "srgb-linear" to ${cs}`);';
  assert.deepEqual(findExternalRefs(template, 'single'), []);

  const inString = "const doc = 'import x from \\\'./y.js\\\'';\nconst re = /['\"]/;";
  assert.deepEqual(findExternalRefs(inString, 'single'), []);
});

test('C-1 模板插值与正则之后的真引用照样抓得到', () => {
  // 正则里的引号不该把后续代码一起吐成字面量
  const afterRegex = "const re = /['\"]/g;\nimport x from 'vue';\nexport {x};";
  assert.deepEqual(findExternalRefs(afterRegex, 'single'), ['vue']);

  // `${}` 里是代码：动态 import 必须报
  const interpolation = 'const s = `head ${await import("./chunk.js")} tail`;';
  assert.deepEqual(findExternalRefs(interpolation, 'single'), ['./chunk.js']);

  // 嵌套模板串也要能正确退出
  const nested = 'const s = `a${`b${name}`}c`;\nimport y from \'three\';';
  assert.deepEqual(findExternalRefs(nested, 'single'), ['three']);
});

test('C-6 包形态放行相对 url()，越界与绝对地址仍拦', () => {
  assert.deepEqual(findBadUrls("a{background:url('./img/x.png')}", 'package'), []);
  assert.deepEqual(findBadUrls("a{background:url('./img/x.png')}", 'single'), ['./img/x.png']);
  assert.deepEqual(findBadUrls("a{background:url('../../x.png')}", 'package'), ['../../x.png']);
  assert.deepEqual(findBadUrls("a{background:url('data:image/png;base64,AA')}", 'package'), []);
});

test('相对地址归一化：越出插件根返回 null', () => {
  assert.equal(normalizeInsidePlugin('./a/b.js'), 'dist/a/b.js');
  assert.equal(normalizeInsidePlugin('../a.js'), 'a.js');
  assert.equal(normalizeInsidePlugin('../../a.js'), null);
});

test('C-8 插件构建期依赖不得出现在宿主 dependencies（会被打进安装包）', () => {
  const root = mkdtempSync(join(tmpdir(), 'lx-host-deps-'));
  const pluginDir = join(root, 'plugins', 'demo-plugin');
  mkdirSync(pluginDir, {recursive: true});
  writeFileSync(
    join(pluginDir, 'package.json'),
    JSON.stringify({name: 'demo-plugin', devDependencies: {'demo-lib': '^1.0.0'}}),
  );

  // 宿主把它当运行期依赖：产物已内联过，安装包里会白送一份
  writeFileSync(
    join(root, 'package.json'),
    JSON.stringify({dependencies: {'demo-lib': '^1.0.0'}, devDependencies: {}}),
  );
  assert.deepEqual(findHostDependencyLeaks(root, [pluginDir]), ['demo-plugin: demo-lib']);

  // 挪到 devDependencies 就合规
  writeFileSync(
    join(root, 'package.json'),
    JSON.stringify({dependencies: {}, devDependencies: {'demo-lib': '^1.0.0'}}),
  );
  assert.deepEqual(findHostDependencyLeaks(root, [pluginDir]), []);
  rmSync(root, {recursive: true, force: true});
});
