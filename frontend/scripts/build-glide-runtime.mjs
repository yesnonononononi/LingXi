#!/usr/bin/env node
/**
 * 把钉死版本的 Glide 运行时落到 `frontend/build/glide/`（幂等）。
 *
 * <p>为什么单独一棵运行时树：上游 1.1.2 依赖 `vite@^6` / `svelte@^5`，主前端是 `vite@7`，
 * 混装会互相解析出错误版本。因此它只活在 `vendor/glide/`（声明）与 `build/glide/`（产物）里，
 * 既不进 `frontend/package.json` 依赖，也不进 `build.files` 打包白名单——只经
 * `build.extraResources` 作为资源随包分发。</p>
 *
 * <p>流程：校验 <code>vendor/glide/package.json</code> 与 lock 一致 → 缺依赖或 lock 变更时
 * 执行 <code>npm ci --omit=dev</code> → 复制 <code>{package.json, LICENSE, NOTICE.md, PATCHES.md, node_modules}</code>
 * 到 <code>build/glide/</code> → 断言编辑器运行时静态资源（lucide / @fontsource/inter）可解析
 * → 打印版本与 tarball sha512。</p>
 *
 * <p>幂等判据：<code>build/glide/.runtime-stamp.json</code> 里记录 lock 的 sha256 与版本，
 * 两者都没变且产物完整时直接跳过复制（复制数百 MB 不值得每次都做）。</p>
 *
 * 用法：`node scripts/build-glide-runtime.mjs [--force]`
 */

import {createHash} from 'node:crypto';
import {spawn} from 'node:child_process';
import {createRequire} from 'node:module';
import fs from 'node:fs/promises';
import path from 'node:path';
import process from 'node:process';

const SCRIPT_DIR = path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'));
const FRONTEND_ROOT = path.resolve(SCRIPT_DIR, '..');
const VENDOR_DIR = path.join(FRONTEND_ROOT, 'vendor', 'glide');
const BUILD_DIR = path.join(FRONTEND_ROOT, 'build', 'glide');
const STAMP_FILE = path.join(BUILD_DIR, '.runtime-stamp.json');
const PACKAGE_NAME = '@srivarsank/glide';
/** 编辑器运行时按包名解析的静态资源（上游 `editor-assets.ts` 的固定白名单）。 */
const RUNTIME_ASSET_PACKAGES = Object.freeze(['lucide', '@fontsource/inter']);
/** 复制清单（`node_modules` 必须带着，其余是可追溯性文件）。 */
const COPY_ENTRIES = Object.freeze(['package.json', 'package-lock.json', 'LICENSE', 'NOTICE.md', 'PATCHES.md', 'node_modules']);

/** 允许覆盖写入已有产物（否则走 stamp 幂等判断）。 */
const force = process.argv.slice(2).includes('--force');

/**
 * 读取并解析 JSON 文件。
 *
 * @param {string} filePath 绝对路径。
 * @returns {Promise<any>} 解析结果。
 * @throws {Error} 文件缺失或不是合法 JSON。
 */
async function readJson(filePath) {
  const text = await fs.readFile(filePath, 'utf8');
  try {
    return JSON.parse(text);
  } catch (error) {
    throw new Error(`${path.relative(FRONTEND_ROOT, filePath)} 不是合法 JSON: ${error.message}`);
  }
}

/**
 * 判断路径是否存在。
 *
 * @param {string} target 绝对路径。
 * @returns {Promise<boolean>} 存在为 true。
 */
async function exists(target) {
  try {
    await fs.access(target);
    return true;
  } catch {
    return false;
  }
}

/**
 * 计算文件 sha256（用于判断 lock 是否变化）。
 *
 * @param {string} filePath 绝对路径。
 * @returns {Promise<string>} 十六进制摘要。
 */
async function sha256File(filePath) {
  const content = await fs.readFile(filePath);
  return createHash('sha256').update(content).digest('hex');
}

/**
 * 执行子命令并把输出转到当前进程（npm 的进度信息对排障有用）。
 *
 * @param {string} command 可执行文件。
 * @param {string[]} args 参数列表。
 * @param {string} cwd 工作目录。
 * @returns {Promise<number>} 退出码。
 */
function run(command, args, cwd) {
  return new Promise((resolve, reject) => {
    // Windows 上 npm 是 .cmd，必须经 shell 才能命中；参数中含有空格时 shell 会自行加引号。
    const child = spawn(command, args, {cwd, stdio: 'inherit', shell: process.platform === 'win32'});
    child.once('error', (error) => reject(new Error(`无法执行 ${command}: ${error.message}`)));
    child.once('exit', (code) => resolve(typeof code === 'number' ? code : 1));
  });
}

/**
 * 安装上游依赖（首次或 lock 变更时）。
 *
 * @returns {Promise<void>}
 * @throws {Error} npm 退出码非 0，或安装后 CLI 入口仍不存在。
 */
async function installVendorDependencies(version) {
  const cliPath = path.join(VENDOR_DIR, 'node_modules', PACKAGE_NAME, 'dist', 'cli.js');
  if (await exists(cliPath)) {
    const installed = await readJson(path.join(VENDOR_DIR, 'node_modules', PACKAGE_NAME, 'package.json'));
    if (installed.version === version) {
      console.log(`[glide-runtime] vendor 依赖已就位（${PACKAGE_NAME}@${installed.version}），跳过安装`);
      return;
    }
    console.log(`[glide-runtime] vendor 里版本是 ${installed.version}，需要 ${version}，重装`);
  }
  // 先有 lock 才能 `npm ci`；仓库里 lock 是入库的，这里以 ci 保证可复现。
  const hasLock = await exists(path.join(VENDOR_DIR, 'package-lock.json'));
  const npmArgs = hasLock ? ['ci', '--omit=dev', '--no-audit', '--no-fund'] : ['install', '--omit=dev', '--no-audit', '--no-fund'];
  console.log(`[glide-runtime] 安装运行时依赖: npm ${npmArgs.join(' ')}（可能耗时数分钟）`);
  const code = await run('npm', npmArgs, VENDOR_DIR);
  if (code !== 0) {
    throw new Error(`npm ${npmArgs[0]} 失败（退出码 ${code}）`);
  }
  if (!(await exists(cliPath))) {
    throw new Error(`安装后仍找不到 CLI 入口: ${path.relative(FRONTEND_ROOT, cliPath)}`);
  }
}

/**
 * 校验目标包的静态资源依赖可被 Node 解析（上游用 `createRequire().resolve()` 读文件）。
 *
 * @param {string} packageRoot 产物里 `@srivarsank/glide` 的目录。
 * @returns {Promise<string[]>} 解析成功的资源包说明。
 * @throws {Error} 任一资源包解析失败。
 */
async function assertRuntimeAssets(packageRoot) {
  const requireFromGlide = createRequire(path.join(packageRoot, 'package.json'));
  const resolved = [];
  for (const name of RUNTIME_ASSET_PACKAGES) {
    try {
      resolved.push(`${name} -> ${requireFromGlide.resolve(`${name}/package.json`)}`);
    } catch (error) {
      throw new Error(`编辑器运行时资源包不可解析: ${name} (${error.message})`);
    }
  }
  return resolved;
}

/**
 * 主流程。
 *
 * @returns {Promise<void>}
 */
async function main() {
  const manifestPath = path.join(VENDOR_DIR, 'package.json');
  const lockPath = path.join(VENDOR_DIR, 'package-lock.json');
  if (!(await exists(manifestPath))) {
    throw new Error(`缺少 ${path.relative(FRONTEND_ROOT, manifestPath)}`);
  }
  const manifest = await readJson(manifestPath);
  const pinnedVersion = manifest?.dependencies?.[PACKAGE_NAME];
  if (typeof pinnedVersion !== 'string' || !/^\d+\.\d+\.\d+$/.test(pinnedVersion)) {
    throw new Error(`vendor/glide/package.json 必须钉死精确版本（当前: ${JSON.stringify(pinnedVersion)}）`);
  }

  await installVendorDependencies(pinnedVersion);

  if (!(await exists(lockPath))) {
    throw new Error('缺少 vendor/glide/package-lock.json：首次安装请用 npm install 生成并入库');
  }
  const lockDigest = await sha256File(lockPath);
  const expectedCli = path.join(BUILD_DIR, 'node_modules', PACKAGE_NAME, 'dist', 'cli.js');
  if (!force && (await exists(STAMP_FILE)) && (await exists(expectedCli))) {
    const stamp = await readJson(STAMP_FILE);
    if (stamp.lockDigest === lockDigest && stamp.version === pinnedVersion) {
      const assets = await assertRuntimeAssets(path.join(BUILD_DIR, 'node_modules', PACKAGE_NAME));
      console.log(`[glide-runtime] 产物已是最新（${pinnedVersion}），跳过复制`);
      console.log(`[glide-runtime] 资源解析: ${assets.join(' | ')}`);
      console.log(`glide-runtime ready: ${pinnedVersion} (${stamp.integrity}) -> build/glide`);
      return;
    }
  }

  // 干净重建：产物里残留上一版依赖会比缺文件更难查。
  await fs.rm(BUILD_DIR, {recursive: true, force: true});
  await fs.mkdir(BUILD_DIR, {recursive: true});
  for (const entry of COPY_ENTRIES) {
    const from = path.join(VENDOR_DIR, entry);
    if (!(await exists(from))) {
      if (entry === 'node_modules') {
        throw new Error('vendor/glide/node_modules 不存在，安装步骤似乎没有真正执行');
      }
      console.warn(`[glide-runtime] 跳过缺失条目: ${entry}`);
      continue;
    }
    await fs.cp(from, path.join(BUILD_DIR, entry), {recursive: true, dereference: true});
  }

  const builtManifest = await readJson(path.join(BUILD_DIR, 'node_modules', PACKAGE_NAME, 'package.json'));
  if (builtManifest.version !== pinnedVersion) {
    throw new Error(`产物版本不符：期望 ${pinnedVersion}，实际 ${builtManifest.version}`);
  }
  if (!(await exists(expectedCli))) {
    throw new Error(`产物里缺少 CLI 入口: ${path.relative(FRONTEND_ROOT, expectedCli)}`);
  }
  const assets = await assertRuntimeAssets(path.join(BUILD_DIR, 'node_modules', PACKAGE_NAME));

  // lock 里记录了 tarball 的 integrity（sha512），它就是 NOTICE 里那一串的来源。
  const lock = await readJson(lockPath);
  const entry = lock?.packages?.[`node_modules/${PACKAGE_NAME}`] ?? {};
  const integrity = typeof entry.integrity === 'string' ? entry.integrity : 'sha512-UNKNOWN';
  if (integrity === 'sha512-UNKNOWN') {
    console.warn('[glide-runtime] lock 中缺少 integrity，NOTICE.md 的 sha512 无法自动核对');
  }
  await fs.writeFile(STAMP_FILE, `${JSON.stringify({version: pinnedVersion, lockDigest, integrity, builtAt: new Date().toISOString()}, null, 2)}\n`, 'utf8');

  console.log(`[glide-runtime] 资源解析: ${assets.join(' | ')}`);
  console.log(`[glide-runtime] CLI: ${path.relative(FRONTEND_ROOT, expectedCli)}`);
  console.log(`glide-runtime ready: ${pinnedVersion} (${integrity}) -> build/glide`);
}

main().catch((error) => {
  console.error(`[glide-runtime] 构建失败: ${error instanceof Error ? error.message : String(error)}`);
  process.exitCode = 1;
});
