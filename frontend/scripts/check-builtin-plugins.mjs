/**
 * 随包内置插件门禁：`plugins-dist/builtin` 的 zip 集合必须恰好等于 `BUILTIN_PLUGIN_IDS`。
 *
 * <p>`pack-plugins.mjs` 的打包白名单读的是各插件清单的 `builtin: true`，只判「空不空」拦不住
 * 本地实验/测试素材被手滑标成内置 —— 那样它会以「随应用预置、不可卸载」的身份进安装包。
 * 这里把内置清单固定成显式期望值，多一个少一个都直接红。</p>
 */
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

/** 随包内置插件清单：只有这两个允许出现在安装包里。 */
export const BUILTIN_PLUGIN_IDS = ['lingxi-3d-viewer', 'lingxi-terminal'];

/** 读取目录里的 zip 名（去扩展名，排序）；目录不存在视为空。 */
export function readBuiltinZipIds(dir) {
  if (!fs.existsSync(dir)) return [];
  return fs
    .readdirSync(dir)
    .filter((name) => name.endsWith('.zip'))
    .map((name) => name.slice(0, -4))
    .sort();
}

/** 比对 zip 集合与内置清单，返回问题列表；空列表即通过。 */
export function checkBuiltinZips(dir) {
  const ids = readBuiltinZipIds(dir);
  if (ids.length === 0) return [`${dir} 里没有 zip，安装包会缺内置插件`];
  const expected = [...BUILTIN_PLUGIN_IDS].sort();
  const missing = expected.filter((id) => !ids.includes(id));
  const unexpected = ids.filter((id) => !expected.includes(id));
  const problems = [];
  if (missing.length > 0) problems.push(`缺少内置插件 zip：${missing.join(', ')}`);
  if (unexpected.length > 0) problems.push(`混入非内置插件 zip：${unexpected.join(', ')}（本地实验/测试素材不得随包）`);
  return problems;
}

function main() {
  const here = path.dirname(fileURLToPath(import.meta.url));
  const dir = path.resolve(here, '..', '..', 'plugins-dist', 'builtin');
  const problems = checkBuiltinZips(dir);
  if (problems.length > 0) {
    for (const problem of problems) console.error(`::error::${problem}`);
    process.exitCode = 1;
    return;
  }
  console.log(`[plugin-check] 内置插件 zip: ${readBuiltinZipIds(dir).join(', ')}`);
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  main();
}
