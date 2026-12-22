#!/usr/bin/env node
/**
 * 生成桌面端要随包分发的 Node 运行时：官方 win-x64 发行版里的 node.exe 单文件。
 *
 * 产物落到 frontend/build/node/node.exe，Tauri 打包时通过 resources 拷进安装包的 resources/node，
 * 供随包 lx CLI（resources/lx-cli/index.js）使用。
 *
 * 为什么只取 node.exe：lx CLI 是 esbuild 打出的单文件 bundle，不需要 node_modules，
 * 有个能执行它的解释器就够；zip 里的 npm、corepack、头文件与文档一概不取。
 *
 * 用法：
 *   node scripts/build-node-runtime.mjs
 */
import AdmZip from 'adm-zip';
import {spawnSync} from 'child_process';
import fs from 'fs';
import path from 'path';
import {fileURLToPath} from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(__dirname, '..');
const stageDir = path.join(frontendRoot, 'build', 'node');
const cacheDir = path.join(frontendRoot, 'build', 'node-downloads');

/** 与随包 lx CLI 的 engines（>=20）一致，取当前 LTS 主版本线。 */
const NODE_VERSION = '24.24.0';
const ZIP_NAME = `node-v${NODE_VERSION}-win-x64.zip`;
const ZIP_URL = `https://nodejs.org/dist/v${NODE_VERSION}/${ZIP_NAME}`;
const ENTRY_NAME = `node-v${NODE_VERSION}-win-x64/node.exe`;

/** node.exe 本体约 89 MB，涨破预算说明误打了别的发行版。 */
const SIZE_WARN_MB = 100;
const SIZE_LIMIT_MB = 120;

function fail(message) {
  console.error(`\n[node-runtime] 失败: ${message}\n`);
  process.exit(1);
}

function run(command, args) {
  const result = spawnSync(command, args, {encoding: 'utf8'});
  if (result.error) fail(`${command} 执行失败: ${result.error.message}`);
  if (result.status !== 0) fail(`${command} 退出码 ${result.status}: ${result.stderr}`);
  return (result.stdout ?? '').trim();
}

if (process.platform !== 'win32') {
  fail('随包 Node 只服务 Windows 安装包，官方发行版也只有 Windows 版本。');
}

console.log('[node-runtime] 1/3 下载 Node win-x64 发行版...');
fs.mkdirSync(cacheDir, {recursive: true});
const zipPath = path.join(cacheDir, ZIP_NAME);
if (fs.existsSync(zipPath) && fs.statSync(zipPath).size > 0) {
  console.log(`[node-runtime]     复用缓存 ${ZIP_NAME}`);
} else {
  console.log(`[node-runtime]     下载 ${ZIP_URL}`);
  const response = await fetch(ZIP_URL);
  if (!response.ok) fail(`下载失败 ${ZIP_URL} → HTTP ${response.status}`);
  fs.writeFileSync(zipPath, Buffer.from(await response.arrayBuffer()));
}

console.log('[node-runtime] 2/3 从 zip 里取出 node.exe...');
const entry = new AdmZip(zipPath).getEntry(ENTRY_NAME);
if (!entry) fail(`${ZIP_NAME} 里找不到 ${ENTRY_NAME}`);
fs.rmSync(stageDir, {recursive: true, force: true});
fs.mkdirSync(stageDir, {recursive: true});
const nodeExe = path.join(stageDir, 'node.exe');
fs.writeFileSync(nodeExe, entry.getData());

console.log('[node-runtime] 3/3 自检随包 Node...');
const version = run(nodeExe, ['-v']);
if (version !== `v${NODE_VERSION}`) fail(`node.exe 版本不符: 期望 v${NODE_VERSION}，实际 ${version}`);

const sizeMb = fs.statSync(nodeExe).size / 1024 / 1024;
if (sizeMb > SIZE_LIMIT_MB) fail(`node.exe 体积 ${sizeMb.toFixed(1)} MB 超过 ${SIZE_LIMIT_MB} MB 上限`);
if (sizeMb > SIZE_WARN_MB) console.warn(`[node-runtime] 注意: node.exe 体积 ${sizeMb.toFixed(1)} MB 越过 ${SIZE_WARN_MB} MB 目标`);

console.log('\n[node-runtime] 完成');
console.log(`  Node       ${version} (win-x64)`);
console.log(`  体积       ${sizeMb.toFixed(1)} MB`);
console.log(`  解释器     ${nodeExe}`);
