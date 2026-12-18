#!/usr/bin/env node
/**
 * 生成桌面端要随包分发的 Python 解释器：Python 官方 embeddable 发行版 + pip。
 *
 * 产物落到 frontend/build/python/：
 *   python.exe / pythonw.exe / python313.dll / python313.zip / *.pyd  ← 官方 embeddable 原样解包
 *   python313._pth                  ← 打开 Lib\site-packages 与 import site，pip 才落得进、看得见
 *   Lib/site-packages/pip           ← 只有 pip，不预装任何第三方库
 * electron-builder 通过 extraResources 把它整体拷进安装包的 resources/python。
 *
 * 为什么选 embeddable：标准库压在 python313.zip 里，不带 tcl/tk、测试套件与 ensurepip，
 * 解包 32 MB 上下、安装包增量约 12 MB；python-build-standalone 的 install_only 解包就 90 MB+，
 * 整包裁到同一量级要自己删模块，得不偿失。
 *
 * 为什么不删掉 python313._pth 让解释器走普通模式：实测删掉后 Windows 会顺着注册表
 * 找回宿主装的同版本 Python 的 Lib / DLLs，随包解释器就不自包含了。._pth 里那行
 * import site 已经把用户级 site-packages 打开，`pip install --user` 因此可用。
 *
 * 用法：
 *   node scripts/build-python-runtime.mjs
 */

import AdmZip from 'adm-zip';
import {spawnSync} from 'child_process';
import fs from 'fs';
import path from 'path';
import {fileURLToPath} from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(__dirname, '..');
const stageDir = path.join(frontendRoot, 'build', 'python');
const cacheDir = path.join(frontendRoot, 'build', 'python-downloads');

const PYTHON_VERSION = '3.13.7';
const PYTHON_TAG = `python${PYTHON_VERSION.split('.').slice(0, 2).join('')}`;
const EMBED_ZIP = `python-${PYTHON_VERSION}-embed-amd64.zip`;
const EMBED_URL = `https://www.python.org/ftp/python/${PYTHON_VERSION}/${EMBED_ZIP}`;
const GET_PIP_URL = 'https://bootstrap.pypa.io/get-pip.py';

/** 解包体积目标 35 MB（用户给的区间是 ±5 MB），顶到 40 MB 才算超标。 */
const SIZE_TARGET_MB = 35;
const SIZE_LIMIT_MB = 40;

function fail(message) {
  console.error(`\n[python-runtime] 失败: ${message}\n`);
  process.exit(1);
}

function run(command, args) {
  const result = spawnSync(command, args, {stdio: 'inherit'});
  if (result.error) fail(`${command} 执行失败: ${result.error.message}`);
  if (result.status !== 0) fail(`${command} 退出码 ${result.status}`);
}

function dirSizeMb(dir) {
  let total = 0;
  const walk = (current) => {
    for (const entry of fs.readdirSync(current, {withFileTypes: true})) {
      const full = path.join(current, entry.name);
      if (entry.isDirectory()) walk(full);
      else total += fs.statSync(full).size;
    }
  };
  if (fs.existsSync(dir)) walk(dir);
  return total / 1024 / 1024;
}

/** 下载并缓存：同一台机器上反复打包不该每次都重新拉一遍。 */
async function download(url, fileName) {
  fs.mkdirSync(cacheDir, {recursive: true});
  const target = path.join(cacheDir, fileName);
  if (fs.existsSync(target) && fs.statSync(target).size > 0) {
    console.log(`[python-runtime]     复用缓存 ${fileName}`);
    return target;
  }
  console.log(`[python-runtime]     下载 ${url}`);
  const response = await fetch(url);
  if (!response.ok) fail(`下载失败 ${url} → HTTP ${response.status}`);
  fs.writeFileSync(target, Buffer.from(await response.arrayBuffer()));
  return target;
}

// ---------------------------------------------------------------- 0. 平台门槛

if (process.platform !== 'win32') {
  fail('随包 Python 只服务 Windows 安装包，官方 embeddable 发行版也只有 Windows 版本。');
}

// ---------------------------------------------------------------- 1. 解包 embeddable

console.log('[python-runtime] 1/4 解包 Python embeddable 发行版...');
if (fs.existsSync(stageDir)) {
  fs.rmSync(stageDir, {recursive: true, force: true});
}
const embedZip = await download(EMBED_URL, EMBED_ZIP);
new AdmZip(embedZip).extractAllTo(stageDir, true);
console.log(`[python-runtime]      ${EMBED_ZIP} → build/python/`);

// ---------------------------------------------------------------- 2. 打开 site-packages

console.log('[python-runtime] 2/4 打开 Lib/site-packages 与 import site...');
// embeddable 默认把 import site 注释掉、也不带 Lib\site-packages：不补这两行，
// pip 既没地方装也进不了 sys.path。
const sitePackages = path.join(stageDir, 'Lib', 'site-packages');
fs.mkdirSync(sitePackages, {recursive: true});
fs.writeFileSync(
  path.join(stageDir, `${PYTHON_TAG}._pth`),
  [`${PYTHON_TAG}.zip`, '.', 'Lib\\site-packages', 'import site'].join('\n') + '\n',
);

// ---------------------------------------------------------------- 3. 装 pip

console.log('[python-runtime] 3/4 装 pip...');
const pythonExe = path.join(stageDir, 'python.exe');
if (!fs.existsSync(pythonExe)) fail(`解包产物缺少 ${pythonExe}`);
const getPip = await download(GET_PIP_URL, 'get-pip.py');
// ensurepip 在 embeddable 里被剥掉了，只能走 get-pip.py；--no-cache-dir 免得把 wheel 缓进宿主用户目录。
run(pythonExe, [getPip, '--no-warn-script-location', '--no-cache-dir']);

// ---------------------------------------------------------------- 4. 自检

console.log('[python-runtime] 4/4 自检随包 Python...');
run(pythonExe, ['-c', 'import json, sqlite3, ssl, sys; print(sys.version)']);
run(pythonExe, ['-m', 'pip', '--version']);

const sizeMb = dirSizeMb(stageDir);
if (sizeMb > SIZE_LIMIT_MB) {
  fail(`解包体积 ${sizeMb.toFixed(1)} MB 超过 ${SIZE_LIMIT_MB} MB 上限`);
}
if (sizeMb > SIZE_TARGET_MB) {
  console.warn(`[python-runtime] 注意: 解包体积 ${sizeMb.toFixed(1)} MB 越过 ${SIZE_TARGET_MB} MB 目标`);
}

console.log('\n[python-runtime] 完成');
console.log(`  Python     ${PYTHON_VERSION} (embeddable amd64) + pip`);
console.log(`  解包体积   ${sizeMb.toFixed(1)} MB`);
console.log(`  解释器     ${pythonExe}`);
