#!/usr/bin/env node
/**
 * 构建随包 lx CLI 产物：按 lockfile 安装包内依赖，再用 esbuild 打出单文件 dist/index.js。
 *
 * 为什么不直接 `npm --prefix ../packages/lx-cli ci` 或在 npm 脚本里 `cd` 后调 npm：
 * npm 11 会把父 npm 进程导出的 npm_config_* 环境变量当成项目作用域安装的参数，
 * `npm ci` 直接报 EALLOWSCRIPTS（--allow-scripts is not allowed in project-scoped installs）。
 * 这里把 npm_config_* 剔干净再 spawn，行为等价于在该包目录里手工执行 npm ci + npm run build。
 *
 * 用法：
 *   node scripts/build-cli-runtime.mjs
 */
import {spawnSync} from 'node:child_process';
import fs from 'node:fs';
import path from 'node:path';
import {fileURLToPath} from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const cliRoot = path.resolve(__dirname, '..', '..', 'packages', 'lx-cli');
const distFile = path.join(cliRoot, 'dist', 'index.js');
const env = Object.fromEntries(
  Object.entries(process.env).filter(([key]) => !key.toLowerCase().startsWith('npm_config_')),
);

function fail(message) {
  console.error(`\n[cli-runtime] 失败: ${message}\n`);
  process.exit(1);
}

function runNpm(args) {
  const result = spawnSync('npm', args, {
    cwd: cliRoot,
    env,
    stdio: 'inherit',
    shell: process.platform === 'win32',
  });
  if (result.error) fail(`npm ${args.join(' ')} 执行失败: ${result.error.message}`);
  if (result.status !== 0) fail(`npm ${args.join(' ')} 退出码 ${result.status}`);
}

console.log('[cli-runtime] 1/2 安装包内依赖（npm ci）...');
runNpm(['ci']);

console.log('[cli-runtime] 2/2 构建 CLI 产物（typecheck + esbuild）...');
runNpm(['run', 'build']);

if (!fs.existsSync(distFile)) fail(`构建后缺少产物: ${distFile}`);

console.log('\n[cli-runtime] 完成');
console.log(`  CLI 产物   ${distFile}`);
console.log(`  体积       ${(fs.statSync(distFile).size / 1024).toFixed(1)} KB`);
