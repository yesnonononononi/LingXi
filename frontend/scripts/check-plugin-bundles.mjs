/**
 * 插件产物契约门禁（C-1…C-7）。
 *
 * <p>门禁读的是 `plugins/<id>/dist/`，不是源码 —— 插件出问题一定是产物出问题，
 * 而产物是宿主真正加载的那份东西。源码合规、产物跑偏（构建配置被改）的情况这条能抓住。</p>
 *
 * <p>只检查「有 `src/index.ts` 的插件」：还没迁到构建链的老插件（单文件 `index.js`）
 * 不在这里判，它们由手写插件的严格作用域模式（`ctx.styles.add(css, {scoped: true})`）管。</p>
 */
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {hashSourceTree, listPluginDirs, MAX_CSS_BYTES, MAX_JS_BYTES, SOURCE_HASH_MARK,} from './plugin-build.mjs';

/** 哈希类名形态：`lx-<module>-<local>-<base64:5>`。只认「带 `lx-` 前缀且够长」，不锁死分隔细节。 */
const HASHED_CLASS = /^lx-[a-z0-9-]{6,}$/i;

function stripCssComments(css) {
  return css.replace(/\/\*[\s\S]*?\*\//g, '');
}

/**
 * C-3：CSS 里出现的每个类名都必须是哈希类名。
 *
 * <p>先剥掉 `@keyframes` 的动画名（那是标识符不是类名）与 `var(--…)` 里的内容，
 * 再逐个检查 `.ident`。出现 `.card` 这种裸名，说明 CSS Modules 没生效
 * （典型原因是文件没叫 `*.module.css`，或者作者写了 `:global(.card)`）。</p>
 */
function findBareClassNames(css) {
  let text = stripCssComments(css);
  text = text.replace(/@keyframes\s+[\w-]+/g, '@keyframes ');
  text = text.replace(/var\(\s*--[\w-]+/g, 'var(--');
  const offenders = new Set();
  for (const match of text.matchAll(/\.(-?[a-zA-Z_][\w-]*)/g)) {
    const name = match[1];
    if (!HASHED_CLASS.test(name)) offenders.add(name);
  }
  return [...offenders];
}

/** C-4：插件 CSS 不得**声明** `--lx-*`（消费 `var(--lx-*)` 是允许的，别误伤）。 */
function findTokenDeclarations(css) {
  return [...stripCssComments(css).matchAll(/(--lx-[\w-]+)\s*:/g)].map(match => match[1]);
}

/**
 * 归一化相对地址，返回相对插件根的路径；越出插件目录时返回 null。
 *
 * <p>基准是产物所在目录 `dist/`：说明符与 CSS 的 `url()` 都相对它解析，
 * 所以 `../assets/a.js` 落在插件根下仍然合法，而 `../../x.js` 就越界了。</p>
 */
function normalizeInsidePlugin(raw, baseDir = 'dist') {
  const out = baseDir ? baseDir.split('/').filter(Boolean) : [];
  for (const segment of String(raw).split('/')) {
    if (!segment || segment === '.') continue;
    if (segment === '..') {
      if (out.length === 0) return null;
      out.pop();
      continue;
    }
    out.push(segment);
  }
  return out.join('/');
}

/** C-6：`url()` 只许 `data:` / `#fragment`；包形态放行相对地址（宿主会改写成 `lx-plugin://`）。 */
function findBadUrls(css, moduleKind) {
  return [...stripCssComments(css).matchAll(/url\(\s*(['"]?)([^'")]*)\1\s*\)/g)]
    .map(match => match[2].trim())
    .filter(value => value.length > 0 && !value.startsWith('data:') && !value.startsWith('#'))
    .filter(value => moduleKind !== 'package' || /^[a-z][a-z0-9+.-]*:/i.test(value) || normalizeInsidePlugin(value) === null);
}

/**
 * C-1：产物不得含外部模块引用。
 *
 * <p>单文件形态全禁：宿主用 Blob/data URL 执行它，任何说明符都解析不到。</p>
 *
 * <p>包形态放行**闭合在插件目录内的相对引用**（`./x.js`、`../assets/x.js`）—— 那类产物由
 * `lx-plugin://` 协议按 URL 解析，正是包形态存在的意义。裸包名仍然禁止：前端产物必须自包含，
 * node 侧依赖由插件自带 `deps/node_modules` 在 utilityProcess 里 require，两套账不能混。</p>
 */
function findExternalRefs(js, moduleKind) {
  const stripped = js.replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:])\/\/[^\n]*/g, '$1');
  const hits = [];
  const specifiers = [
    ...stripped.matchAll(
      /(?:\b(?:import|export)\b[^'"`\n;]*?\bfrom\s+|\bimport\s*\(\s*|\brequire\s*\(\s*|\bimport\s+)(['"])([^'"\n;{}]+)\1/g,
    ),
  ].map(match => match[2]);
  for (const specifier of specifiers) {
    const isRelative = specifier.startsWith('./') || specifier.startsWith('../');
    if (moduleKind === 'package' && isRelative) {
      if (normalizeInsidePlugin(specifier) !== null) continue;
      hits.push(`越界引用 ${specifier}`);
      continue;
    }
    hits.push(specifier);
  }
  if (specifiers.length === 0) {
    // 兜底：抓不到说明符但确实有 import/export…from 语句，一样判外部引用
    if (/^\s*import\s+[^(]/m.test(stripped)) hits.push('import 语句');
    else if (/^\s*export\s+[^;{]*\bfrom\b/m.test(stripped)) hits.push('export…from 语句');
  }
  return hits;
}

function readSourceHash(js) {
  const matched = js.match(new RegExp(`^/\\* ${SOURCE_HASH_MARK} ([0-9a-f]+) \\*/`));
  return matched ? matched[1] : null;
}

export function checkPlugin(dir) {
  const name = path.basename(dir);
  const problems = [];
  const distDir = path.join(dir, 'dist');
  const entryPath = path.join(distDir, 'index.js');
  const stylesPath = path.join(distDir, 'index.css');
  // 形态决定超集规则：包形态走 lx-plugin:// 协议，单文件走 Blob/data URL
  const manifestPath = path.join(dir, 'manifest.json');
  let moduleKind = 'single';
  let manifest = null;
  if (fs.existsSync(manifestPath)) {
    try {
      manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
      moduleKind = manifest?.frontend?.module === 'package' ? 'package' : 'single';
    } catch {
      moduleKind = 'single';
    }
  }

  if (!fs.existsSync(entryPath)) {
    return {name, problems: ['缺少产物 dist/index.js（先跑 npm run plugins:build）']};
  }

  // 产物目录只允许契约里的入口与已声明窗口产物：多出来的 chunk 说明 cssCodeSplit 或分包又开了。
  const produced = fs.readdirSync(distDir).sort();
  const expectedSet = new Set(['index.js']);
  if (fs.existsSync(stylesPath)) expectedSet.add('index.css');
  const windowEntries = [];
  for (const winSpec of Array.isArray(manifest?.contributes?.windows) ? manifest.contributes.windows : []) {
    const rel = typeof winSpec?.entry === 'string' ? winSpec.entry.replace(/^\.?\//, '') : '';
    if (!rel.startsWith('dist/')) continue;
    const jsName = rel.slice('dist/'.length);
    expectedSet.add(jsName);
    windowEntries.push(jsName);
    const cssName = jsName.replace(/\.m?js$/i, '.css');
    if (cssName !== jsName && fs.existsSync(path.join(distDir, cssName))) {
      expectedSet.add(cssName);
    }
  }
  const extra = produced.filter(file => !expectedSet.has(file));
  if (extra.length > 0) {
    problems.push(`C-1 产物含多余文件 ${extra.join(', ')}（必须单 chunk + 单 CSS）`);
  }

  const js = fs.readFileSync(entryPath, 'utf8');
  const jsBytes = Buffer.byteLength(js);
  if (jsBytes > MAX_JS_BYTES) problems.push(`C-2 入口 ${(jsBytes / 1024).toFixed(0)}KB 超过上限 5MB`);

  const externals = findExternalRefs(js, moduleKind);
  if (externals.length > 0) {
    const reason = moduleKind === 'package' ? '包形态只放行插件目录内的相对引用' : '宿主用 Blob/data URL 执行，解析不到';
    problems.push(`C-1 产物含外部引用 ${externals.slice(0, 3).join(' / ')}（${reason}）`);
  }

  if (fs.existsSync(stylesPath)) {
    const css = fs.readFileSync(stylesPath, 'utf8');
    if (Buffer.byteLength(css) > MAX_CSS_BYTES) problems.push('C-2 CSS 超过 1MB');

    const bare = findBareClassNames(css);
    if (bare.length > 0) {
      problems.push(`C-3 CSS 出现裸类名 ${bare.slice(0, 5).join(', ')}（CSS Modules 没生效，会污染宿主）`);
    }
    const tokenDecls = findTokenDeclarations(css);
    if (tokenDecls.length > 0) {
      problems.push(`C-4 CSS 声明了宿主令牌 ${[...new Set(tokenDecls)].slice(0, 5).join(', ')}（只能消费，不能声明）`);
    }
    if (/!important/.test(css)) problems.push('C-5 CSS 出现 !important（改外观请走槽位）');
    const badUrls = findBadUrls(css, moduleKind);
    if (badUrls.length > 0) {
      problems.push(`C-6 CSS 出现非内联 url() ${badUrls.slice(0, 3).join(', ')}（单文件形态下相对路径必裂）`);
    }
  }

  // C-7：产物必须是这份 src 编译出来的，防「改了源码忘了 build」。
  const stamped = readSourceHash(js);
  if (!stamped) {
    problems.push('C-7 产物里没有源哈希戳（可能被手改过，请重新构建）');
  } else {
    const expectedHash = hashSourceTree(path.join(dir, 'src'));
    if (stamped !== expectedHash) {
      problems.push(`C-7 产物与源码不一致（dist=${stamped.slice(0, 8)} src=${expectedHash.slice(0, 8)}），请重新构建`);
    }
  }

  return {name, problems};
}

export {findExternalRefs, findBadUrls, normalizeInsidePlugin};

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(HERE, '..');

/**
 * C-8：插件在源码里 import 的纯 JS 依赖，不得同时出现在宿主 `dependencies`。
 *
 * <p>这类依赖由构建期内联进插件产物（见 `plugin-build.mjs` 的 `hostDependencyResolver`），
 * 宿主只需要在 `devDependencies` 里装一份供构建解析。写进 `dependencies` 会被打包进运行时依赖，
 * 打进安装包 —— 用户白白多装一份已经内联过的包。</p>
 *
 * @param frontendRoot 宿主目录（读它的 `package.json`）
 * @param pluginDirs 插件目录列表；省略时扫仓库 `plugins/`
 * @returns 形如 `my-plugin: some-pkg` 的泄漏项
 */
export function findHostDependencyLeaks(frontendRoot = FRONTEND_ROOT, pluginDirs = listPluginDirs()) {
  let hostDeps = {};
  try {
    const hostPkg = JSON.parse(fs.readFileSync(path.join(frontendRoot, 'package.json'), 'utf8'));
    hostDeps = hostPkg.dependencies && typeof hostPkg.dependencies === 'object' ? hostPkg.dependencies : {};
  } catch {
    return [];
  }
  const leaks = [];
  for (const dir of pluginDirs) {
    const pkgPath = path.join(dir, 'package.json');
    if (!fs.existsSync(pkgPath)) continue;
    let pkg;
    try {
      pkg = JSON.parse(fs.readFileSync(pkgPath, 'utf8'));
    } catch {
      continue;
    }
    const dev = pkg.devDependencies && typeof pkg.devDependencies === 'object' ? pkg.devDependencies : {};
    for (const name of Object.keys(dev)) {
      if (Object.prototype.hasOwnProperty.call(hostDeps, name)) leaks.push(`${path.basename(dir)}: ${name}`);
    }
  }
  return leaks;
}

function main() {
  const dirs = listPluginDirs();
  if (dirs.length === 0) {
    console.log('[plugin-bundles] 没有走构建链的插件（需要 src/index.ts）—— 跳过');
    return;
  }
  let failed = 0;
  for (const dir of dirs) {
    const result = checkPlugin(dir);
    if (result.problems.length === 0) {
      console.log(`[plugin-bundles] ✓ ${result.name}`);
      continue;
    }
    failed += 1;
    console.error(`[plugin-bundles] ✗ ${result.name}`);
    for (const problem of result.problems) console.error(`    - ${problem}`);
  }
  if (failed > 0) {
    console.error(`[plugin-bundles] ${failed} 个插件未通过产物契约`);
    process.exitCode = 1;
    return;
  }
  const leaks = findHostDependencyLeaks();
  if (leaks.length > 0) {
    console.error(`[plugin-bundles] ✗ C-8 插件构建期依赖泄漏进宿主 dependencies：${leaks.join(' / ')}`);
    console.error('    - 这些包会被内联进插件产物，宿主只需在 devDependencies 里装一份；挪出 dependencies 才能不进安装包');
    process.exitCode = 1;
    return;
  }
  console.log(`[plugin-bundles] 全部通过（${dirs.length} 个插件）`);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main();
}
