import fs from 'node:fs';
import path from 'node:path';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';

/**
 * 随包发布的沙箱运行资源：只有一个随包 Node。
 *
 * <p>把发行包暂存到 `build/runtime`，由 electron-builder 的 extraResources 落到安装目录的
 * `resources/runtime`；后端 `SandboxRuntimeLayout` 再把它拼进沙箱 PATH 的最前面，
 * 因此安装包与安装位置无关，换机器/换盘符都不用重新打包。</p>
 *
 * <p>为什么只剩 Node：SRT / MXC SDK 与 PortableGit 都随旧沙箱方案一起删了 ——
 * 当前 Windows 沙箱是原生双账号实现（框架 `harness-sandbox-windows`），不消费它们；
 * 沙箱里的 git 用宿主已装的那份（后续可能换成随包 Python，届时在这里加组件）。</p>
 */

export const RUNTIME_LAYOUT = Object.freeze({node: 'node'});

/** 随包 Node 的下界：与 `vendor/runtime.lock.json` 钉的版本一致，低于它说明有人手工塞了旧包。 */
export const MIN_NODE_MAJOR = 24;
/** 兜底：发行包不入库（见 frontend/.gitignore 的 /vendor/runtime/），由构建方下载或解压提供。 */
export const RUNTIME_SOURCE_ENV = 'LINGXI_RUNTIME_SOURCE';

function nodeRelativePath(platform) {
  return platform === 'win32' ? `${RUNTIME_LAYOUT.node}/node.exe` : `${RUNTIME_LAYOUT.node}/node`;
}

/** 发行包目录里必须已经有的组件。 */
export function vendoredEntries(platform = process.platform) {
  return [['Node 可执行文件', nodeRelativePath(platform)]];
}

/** 打包产物里必须同时存在的组件（当前与发行包同一份清单）。 */
export function requiredEntries(platform = process.platform) {
  return vendoredEntries(platform);
}

export function runtimeSourceDirectory(frontendRoot, platform = process.platform) {
  return path.join(frontendRoot, 'vendor', 'runtime', `${platform}-${process.arch}`);
}

function missingEntries(directory, entries) {
  return entries.filter(([, relative]) => !fs.existsSync(path.join(directory, ...relative.split('/'))));
}

function describe(missing) {
  return missing.map(([label, relative]) => `${label}(${relative})`).join('、');
}

function nodeExecutableIn(directory, platform) {
  return path.join(directory, ...nodeRelativePath(platform).split('/'));
}

/** 纯函数：随包 Node 是否达标（只判主版本，锁文件负责钉死小版本）。 */
export function nodeVersionMeetsRequirement(version) {
  const match = /^v?(\d+)\.(\d+)\.(\d+)/.exec(String(version ?? '').trim());
  if (match === null) return false;
  return Number(match[1]) >= MIN_NODE_MAJOR;
}

function assertNodeVersion(version) {
  if (nodeVersionMeetsRequirement(version)) return;
  throw new Error(`随包 Node 需要 ${MIN_NODE_MAJOR} 及以上，当前为 ${version}`);
}

/** 实际执行一次随包 Node，确认它在宿主上可运行且版本达标。 */
function probeNodeVersion(node) {
  try {
    return execFileSync(node, ['--version'], {encoding: 'utf8', windowsHide: true}).trim();
  } catch (error) {
    throw new Error(`随包 Node 无法执行: ${error.message}`);
  }
}

/** 校验发行包目录：组件齐全、目录名与目标平台架构一致、Node 版本满足要求。 */
export function verifySource(directory, platform = process.platform, options = {}) {
  const expectedName = `${platform}-${process.arch}`;
  if (!fs.existsSync(directory)) {
    throw new Error(`缺少运行资源目录: ${directory}；请运行 npm run sandbox:fetch 按锁文件准备，或用 ${RUNTIME_SOURCE_ENV} 指定`);
  }
  if (path.basename(directory) !== expectedName) {
    throw new Error(`运行资源目录名必须为 ${expectedName}（当前 ${path.basename(directory)}）`);
  }
  const missing = missingEntries(directory, vendoredEntries(platform));
  if (missing.length > 0) throw new Error(`运行资源不完整，缺少 ${describe(missing)}`);

  const node = nodeExecutableIn(directory, platform);
  const version = options.nodeVersion ?? probeNodeVersion(node);
  assertNodeVersion(version);
  return {node, version};
}

/** 校验打包产物：随包组件齐全且 Node 可执行。beforePack 复用它，快速构建也不会静默漏包。 */
export function verifyRuntime(directory, platform = process.platform, options = {}) {
  const missing = missingEntries(directory, requiredEntries(platform));
  if (missing.length > 0) throw new Error(`随包运行资源缺失，缺少 ${describe(missing)}`);
  assertNodeVersion(options.nodeVersion ?? probeNodeVersion(nodeExecutableIn(directory, platform)));
  return directory;
}

/**
 * 把发行包整棵暂存到 `build/runtime`。
 * 先校验源目录再清理目标目录，校验失败不会破坏上一次的有效产物。
 */
export function buildSandboxRuntime(frontendRoot, sourceDirectory, options = {}) {
  const platform = options.platform ?? process.platform;
  const source = path.resolve(
    sourceDirectory ?? process.env[RUNTIME_SOURCE_ENV] ?? runtimeSourceDirectory(frontendRoot, platform),
  );
  console.log(`校验随包运行资源: source=${source}, hostNode=${process.version}`);
  verifySource(source, platform, options);

  const buildRoot = path.resolve(frontendRoot, 'build');
  const destination = path.join(buildRoot, 'runtime');
  fs.mkdirSync(buildRoot, {recursive: true});
  const relative = path.relative(fs.realpathSync(buildRoot), fs.realpathSync(source));
  if (!relative.startsWith('..') && !path.isAbsolute(relative)) throw new Error('运行资源源目录不能位于 build 内');

  if (fs.existsSync(destination)) {
    const existing = fs.realpathSync(destination);
    if (path.dirname(existing) !== fs.realpathSync(buildRoot)) throw new Error('运行资源清理路径超出 build');
    fs.rmSync(existing, {recursive: true, force: true});
  }
  fs.mkdirSync(destination);
  console.log(`暂存随包运行资源: destination=${destination}`);

  // 下载/解压过程的残留清单不属于随包资源。
  const transient = new Set(['package.json', 'package-lock.json']);
  for (const entry of fs.readdirSync(source)) {
    if (transient.has(entry)) continue;
    console.log(`复制随包运行组件: name=${entry}`);
    // filter 让 Node 绕过遇到文件系统错误会崩溃的原生复制路径（nodejs/node#63970）。
    fs.cpSync(path.join(source, entry), path.join(destination, entry),
      {recursive: true, force: true, filter: () => true});
    console.log(`复制随包运行组件完成: name=${entry}`);
  }
  verifyRuntime(destination, platform, options);
  return destination;
}

if (process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  try {
    const frontendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
    const source = process.argv.slice(2).find(arg => arg.startsWith('--source='))?.slice(9);
    console.log(`随包运行资源已暂存: ${buildSandboxRuntime(frontendRoot, source)}`);
  } catch (error) {
    // Windows 子进程退出前同步写出异常，避免管道缓冲丢失构建失败原因。
    fs.writeSync(2, `${error.stack ?? error.message}\n`);
    process.exitCode = 1;
  }
}
