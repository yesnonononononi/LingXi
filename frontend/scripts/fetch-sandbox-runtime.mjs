import fs from 'node:fs';
import path from 'node:path';
import {spawnSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';

/**
 * 按 `vendor/runtime.lock.json` 的固定版本准备随包 Node。
 *
 * <p>为什么需要这个脚本：`frontend/vendor/runtime/` 不入 Git（见 frontend/.gitignore），
 * 而 CI 的干净 runner 上没有这棵目录 —— 没有它 `backend:runtime` 只能报「缺少运行资源目录」，
 * 直接卡住发版。这里把「发行包从哪来」变成可复现的一步：版本号在锁文件里，来源是 nodejs.org 的固定 URL。</p>
 */

export const RUNTIME_LOCK_FILE = 'vendor/runtime.lock.json';

/** 读取固定版本。缺条目或版本号为空即报错，避免静默用一个漂移的版本出包。 */
export function readRuntimeLock(frontendRoot, platform = process.platform, arch = process.arch) {
  const file = path.join(frontendRoot, RUNTIME_LOCK_FILE);
  if (!fs.existsSync(file)) throw new Error(`缺少运行资源锁文件: ${file}`);
  const key = `${platform}-${arch}`;
  const entry = JSON.parse(fs.readFileSync(file, 'utf8'))[key];
  if (!entry) throw new Error(`运行资源锁文件缺少 ${key} 条目: ${file}`);
  for (const name of ['node']) {
    if (typeof entry[name] !== 'string' || entry[name].length === 0) {
      throw new Error(`运行资源锁文件的 ${name} 必须是非空版本号`);
    }
  }
  return entry;
}

/** 纯函数：把版本号翻成下载计划，便于单测。 */
export function runtimePlan(entry, arch = process.arch) {
  const nodeDist = `node-v${entry.node}-${arch === 'x64' ? 'win-x64' : `win-${arch}`}`;
  return {
    node: {
      url: `https://nodejs.org/dist/v${entry.node}/${nodeDist}.zip`,
      archive: `${nodeDist}.zip`,
      extractedRoot: nodeDist,
    },
  };
}

function run(command, args, options = {}) {
  const result = spawnSync(command, args, {stdio: 'inherit', ...options});
  if (result.error) throw new Error(`${command} 执行失败: ${result.error.message}`);
  if (result.status !== 0) throw new Error(`${command} 退出码 ${result.status}`);
}

async function download(url, destination) {
  const response = await fetch(url);
  if (!response.ok) throw new Error(`下载失败 ${response.status} ${response.statusText}: ${url}`);
  await fs.promises.writeFile(destination, Buffer.from(await response.arrayBuffer()));
}

/**
 * 解压 zip。
 *
 * <p><b>Windows 优先用系统自带 bsdtar</b>（Win10 1803+ 自带）：PowerShell 的
 * {@code Expand-Archive} 在 GitHub runner 上会炸在 Microsoft.PowerShell.Archive 内部
 * ——`Cannot find an overload for "ExtractToDirectory" and the argument count: "3"`，
 * 解压目录没产出，随后的 rename 报 ENOENT，整条发版流断在「准备随包沙箱运行资源」这一步
 * （2026-12 Release v0.0.29 实际事故）。tar 不可用时才回落到 PowerShell，其余平台照旧。
 *
 * @param {string} archive zip 路径
 * @param {string} destination 目标目录
 * @param {string} [platform] 平台标识
 */
function extractZip(archive, destination, platform = process.platform) {
  fs.mkdirSync(destination, {recursive: true});
  if (platform === 'win32') {
    const tar = spawnSync('tar', ['-xf', archive, '-C', destination], {stdio: 'inherit'});
    if (!tar.error && tar.status === 0) return;
    run('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command',
      `Expand-Archive -LiteralPath '${archive}' -DestinationPath '${destination}' -Force`]);
    return;
  }
  const unzip = spawnSync('unzip', ['-q', '-o', archive, '-d', destination], {stdio: 'inherit'});
  if (unzip.error || unzip.status !== 0) run('tar', ['-xf', archive, '-C', destination]);
}

function moveDirectory(from, to) {
  fs.rmSync(to, {recursive: true, force: true});
  fs.renameSync(from, to);
}

/**
 * 准备 `frontend/vendor/runtime/<platform>-<arch>/node`。
 * 已存在的组件默认保留（`--force` 才重下），便于离线补装。
 */
export async function fetchSandboxRuntime(frontendRoot, options = {}) {
  const platform = options.platform ?? process.platform;
  const arch = options.arch ?? process.arch;
  if (platform !== 'win32' || arch !== 'x64') {
    throw new Error(`尚未提供 ${platform}-${arch} 的随包 Node 来源；请在 vendor/runtime/${platform}-${arch}/ 手工放入 node`);
  }
  const entry = readRuntimeLock(frontendRoot, platform, arch);
  const plan = runtimePlan(entry, arch);
  const target = path.join(frontendRoot, 'vendor', 'runtime', `${platform}-${arch}`);
  const staging = path.join(frontendRoot, 'build', 'runtime-fetch');
  fs.mkdirSync(target, {recursive: true});
  fs.mkdirSync(staging, {recursive: true});

  const nodeExecutable = path.join(target, 'node', platform === 'win32' ? 'node.exe' : 'node');
  if (options.force || !fs.existsSync(nodeExecutable)) {
    console.log(`[sandbox:fetch] 下载 Node v${entry.node}`);
    const archive = path.join(staging, plan.node.archive);
    await download(plan.node.url, archive);
    extractZip(archive, staging, platform);
    moveDirectory(path.join(staging, plan.node.extractedRoot), path.join(target, 'node'));
    console.log(`[sandbox:fetch]     Node → vendor/runtime/${platform}-${arch}/node`);
  } else {
    console.log('[sandbox:fetch] Node 已存在，跳过');
  }

  fs.rmSync(staging, {recursive: true, force: true});
  return target;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const frontendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
    const force = process.argv.includes('--force');
    const target = await fetchSandboxRuntime(frontendRoot, {force});
    const {verifySource} = await import('./build-sandbox-runtime.mjs');
    verifySource(target);
    console.log(`随包运行资源已就绪: ${target}`);
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
