/**
 * 裁剪 vendored `node-pty`：只留运行时真正要的东西。
 *
 * <p>npm 包带的全是「能重新编译」的家当：`third_party`（winpty 源码）、`src`、`binding.gyp`、
 * `build/`（本地编译残渣）、以及每个二进制旁边的 `.pdb` 调试符号（光 win32-x64 就 27MB）。
 * 这些都不参与运行，随包分发等于让安装包白长十几 MB。</p>
 *
 * <p>保留清单：`lib/`（JS 加载器）、`prebuilds/<平台>/`（.node + conpty/winpty）、
 * `package.json`、`LICENSE`、`typings/`。`lib/utils.js` 的加载顺序是
 * `build/Release` → `build/Debug` → `prebuilds/<平台-架构>`，删掉前面的目录正好直落预编译。</p>
 *
 * <p>用法：`node prune.cjs`（在 `deps/` 下，`npm install` 之后跑）。已裁剪过的目录再跑是幂等的。</p>
 */
const fs = require('node:fs');
const path = require('node:path');

const ROOT = path.join(__dirname, 'node_modules');
const KEEP_PREBUILDS = new Set(['win32-x64', 'darwin-arm64', 'darwin-x64']);
/** 相对 `node_modules/node-pty/` 的删除清单：全是构建期或调试用文件。 */
const DROP_IN_PACKAGE = ['third_party', 'src', 'deps', 'scripts', 'build', 'binding.gyp', 'node-addon-api'];

function removeIfExists(target) {
  if (!fs.existsSync(target)) return false;
  fs.rmSync(target, {recursive: true, force: true});
  return true;
}

function dropDebugSymbols(dir) {
  let removed = 0;
  for (const entry of fs.readdirSync(dir, {withFileTypes: true})) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      removed += dropDebugSymbols(full);
      continue;
    }
    if (entry.name.endsWith('.pdb')) {
      fs.rmSync(full, {force: true});
      removed += 1;
    }
  }
  return removed;
}

const ptyRoot = path.join(ROOT, 'node-pty');
if (!fs.existsSync(ptyRoot)) {
  console.error('找不到 node-pty：先在 deps/ 下 npm install');
  process.exit(1);
}

// node-addon-api 是 node-gyp 的头文件依赖，运行期不需要
removeIfExists(path.join(ROOT, 'node-addon-api'));
for (const name of DROP_IN_PACKAGE) removeIfExists(path.join(ptyRoot, name));

const prebuildsRoot = path.join(ptyRoot, 'prebuilds');
let droppedPrebuilds = 0;
for (const entry of fs.readdirSync(prebuildsRoot, {withFileTypes: true})) {
  if (!entry.isDirectory()) continue;
  if (KEEP_PREBUILDS.has(entry.name)) continue;
  fs.rmSync(path.join(prebuildsRoot, entry.name), {recursive: true, force: true});
  droppedPrebuilds += 1;
}

const droppedPdb = dropDebugSymbols(prebuildsRoot);
console.log(`node-pty 已裁剪: pdb=${droppedPdb}, 其它平台=${droppedPrebuilds}`);
