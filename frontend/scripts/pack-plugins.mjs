/**
 * 把仓库里的 `plugins/<id>/` 打成 `<id>.zip`，供应用随包分发。
 *
 * <p><b>为什么内置插件也要 zip：</b>打包态的内置插件在 `resources/` 下（asar 外），
 * 目录形态意味着一堆散文件、且与用户安装的插件是两套加载/校验路径。统一成 zip 后，
 * 内置与第三方走同一套「解压 → 校验 → 装到 userData」的流程，只有信任级别不同。</p>
 *
 * <p>产物写到仓库根的 `plugins-dist/`（不进源码树，也不被打包进 asar）：
 * `electron-builder` 的 `extraResources` 只搬这一目录里的 `*.zip`。</p>
 *
 * <p>zip 结构是 `<id>/manifest.json` + `<id>/dist/…`，与 `plugins:install-from-zip`
 * 要求的「顶层单目录且名等于 id」一致 —— 内置包与用户包同构，安装器不必分支。</p>
 */
import AdmZip from 'adm-zip';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(SCRIPT_DIR, '..');
const PLUGINS_ROOT = path.resolve(FRONTEND_ROOT, '..', 'plugins');
const OUT_ROOT = path.resolve(FRONTEND_ROOT, '..', 'plugins-dist');
const BUILTIN_OUT_ROOT = path.join(OUT_ROOT, 'builtin');
const MARKET_OUT_ROOT = path.join(OUT_ROOT, 'market');

/** 排除插件根的源码、构建期依赖树、美术母版（art）与测试/脚本目录，避免市场包体积失控。 */
const EXCLUDED_ROOT_DIRS = new Set(['src', 'node_modules', '.git', 'art', 'docs', 'tests', 'scripts']);

function collectFiles(dir, base = '') {
  const out = [];
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    if (entry.name.startsWith('.')) continue;
    const rel = base ? `${base}/${entry.name}` : entry.name;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (!base && EXCLUDED_ROOT_DIRS.has(entry.name)) continue;
      out.push(...collectFiles(full, rel));
      continue;
    }
    out.push({full, rel});
  }
  return out;
}

/** 打一个插件目录，返回产物路径与条目数。 */
export function packPlugin(dir, outRoot = OUT_ROOT) {
  const name = path.basename(dir);
  const manifestPath = path.join(dir, 'manifest.json');
  if (!fs.existsSync(manifestPath)) throw new Error(`${name}: 缺少 manifest.json`);
  const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
  if (manifest.id !== name) throw new Error(`${name}: 清单 id 是 ${manifest.id}，与目录名不一致`);
  const entry = path.join(dir, 'dist', 'index.js');
  if (!fs.existsSync(entry)) throw new Error(`${name}: 缺少产物 dist/index.js（先跑 npm run plugins:build）`);

  const zip = new AdmZip();
  for (const file of collectFiles(dir)) {
    const dirInZip = path.posix.dirname(`${name}/${file.rel}`);
    zip.addLocalFile(file.full, dirInZip === '.' ? name : dirInZip, path.basename(file.rel));
  }
  fs.mkdirSync(outRoot, {recursive: true});
  const target = path.join(outRoot, `${name}.zip`);
  zip.writeZip(target);
  return {id: name, target, bytes: fs.statSync(target).size};
}

/**
 * 列出可打包的插件目录。
 *
 * <p>白名单是清单里的 `builtin: true`，不是「目录存在就打」：仓库 `plugins/` 里还躺着本地实验插件
 * （主题包、壁纸工坊之类），把它们打进包里就会以「随应用预置、不可卸载」的身份出现在用户面前 ——
 * 那既不是内置插件的语义，用户也没法卸载。`_` 开头的脚手架模板同理跳过。</p>
 */
export function listPackablePlugins(root = PLUGINS_ROOT) {
  if (!fs.existsSync(root)) return [];
  return fs
    .readdirSync(root, {withFileTypes: true})
    .filter(entry => entry.isDirectory() && !entry.name.startsWith('.') && !entry.name.startsWith('_'))
    .map(entry => path.join(root, entry.name))
    .filter(dir => fs.existsSync(path.join(dir, 'manifest.json')))
    .filter(dir => {
      const manifest = JSON.parse(fs.readFileSync(path.join(dir, 'manifest.json'), 'utf8'));
      return manifest.builtin === true;
    })
    .sort();
}

export function listMarketPlugins(root = PLUGINS_ROOT) {
  if (!fs.existsSync(root)) return [];
  return fs
    .readdirSync(root, {withFileTypes: true})
    .filter(entry => entry.isDirectory() && !entry.name.startsWith('.') && !entry.name.startsWith('_'))
    .map(entry => path.join(root, entry.name))
    .filter(dir => fs.existsSync(path.join(dir, 'manifest.json')))
    .filter(dir => {
      const manifest = JSON.parse(fs.readFileSync(path.join(dir, 'manifest.json'), 'utf8'));
      return manifest.builtin !== true && Array.isArray(manifest.contributes?.windows) && manifest.contributes.windows.length > 0;
    })
    .sort();
}

function main() {
  const builtinDirs = listPackablePlugins();
  const marketDirs = listMarketPlugins();
  if (builtinDirs.length === 0 && marketDirs.length === 0) {
    console.log('[plugin-pack] 没有可打包的插件 —— 跳过');
    return;
  }
  fs.rmSync(OUT_ROOT, {recursive: true, force: true});
  for (const dir of builtinDirs) {
    const result = packPlugin(dir, BUILTIN_OUT_ROOT);
    console.log(`[plugin-pack:builtin] ✓ ${result.id}  ${(result.bytes / 1024).toFixed(0)}KB`);
  }
  for (const dir of marketDirs) {
    const result = packPlugin(dir, MARKET_OUT_ROOT);
    console.log(`[plugin-pack:market] ✓ ${result.id}  ${(result.bytes / 1024).toFixed(0)}KB`);
  }
  console.log(`[plugin-pack] 输出目录 ${OUT_ROOT}`);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    main();
  } catch (err) {
    console.error(`[plugin-pack] ✗ ${err instanceof Error ? err.message : err}`);
    process.exitCode = 1;
  }
}
