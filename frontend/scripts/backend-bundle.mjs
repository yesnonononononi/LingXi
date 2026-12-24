/**
 * 后端运行产物（bundle）的平台口径与清单契约，供构建脚本、启动自检与远端部署共用。
 *
 * <p>平台键与后端 {@code com.summit.lx.shared.platform.PlatformId} 是同一套词表：
 * {@code win-x64} / {@code linux-x64} / {@code linux-aarch64} / {@code osx-arm64}。</p>
 *
 * <p>硬约束：jlink 镜像与 {@code app.jsa} 都是原生绑定的产物，严禁跨平台裁剪 ——
 * 只能在目标 OS/Arch 的机器（或 CI runner）上跑同一套参数生成。</p>
 */

import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const PLATFORMS = ['win-x64', 'linux-x64', 'linux-aarch64', 'osx-arm64'];
export const MANIFEST_NAME = 'manifest.json';
export const MANIFEST_SCHEMA_VERSION = 1;
/** 接入层协议版本；与后端 AppBuildInfo.PROTOCOL_VERSION 同步，仅在不兼容变更时递增。 */
export const PROTOCOL_VERSION = 1;

/** 后端启动参数：清单、桌面宿主、启动自检与远端启动器读的是同一份。 */
export const DEFAULT_JVM_ARGS = [
  '-Dfile.encoding=UTF-8',
  '-Duser.language=zh',
  '-Duser.country=CN',
  '-Xms192m',
  '-Xmx768m',
  '-Xss512k',
  '-XX:MaxMetaspaceSize=192m',
  '-XX:ReservedCodeCacheSize=96m',
  '-XX:G1PeriodicGCInterval=30000',
  '-XX:MinHeapFreeRatio=10',
  '-XX:MaxHeapFreeRatio=40',
];

/** 当前机器的平台键；不在词表内直接报错，而不是猜一个近似值。 */
export function hostPlatform() {
  const os = process.platform === 'win32' ? 'win'
    : process.platform === 'linux' ? 'linux'
    : process.platform === 'darwin' ? 'osx' : null;
  const arch = process.arch === 'x64' ? 'x64'
    : process.arch === 'arm64' ? (os === 'osx' ? 'arm64' : 'aarch64') : null;
  const key = os && arch ? `${os}-${arch}` : null;
  if (!PLATFORMS.includes(key)) {
    throw new Error(`不支持的宿主平台: ${process.platform}/${process.arch}`);
  }
  return key;
}

/** 某个平台的 stage 目录：frontend/build/backend/<platform>。 */
export function bundleDir(frontendRoot, platform) {
  if (!PLATFORMS.includes(platform)) {
    throw new Error(`未知平台键: ${platform}`);
  }
  return path.join(frontendRoot, 'build', 'backend', platform);
}

/** 解析命令行里的 `--platform=<key>`；缺省取当前宿主平台。 */
export function resolvePlatformArg(argv) {
  const raw = argv.find(value => value.startsWith('--platform='))?.slice('--platform='.length);
  const platform = raw ?? hostPlatform();
  if (!PLATFORMS.includes(platform)) {
    throw new Error(`--platform 不是已知平台键: ${platform}（可用: ${PLATFORMS.join(' / ')}）`);
  }
  return platform;
}

/** 读 stage 目录里的 manifest.json；不存在返回 null。 */
export function readManifest(dir) {
  const file = path.join(dir, MANIFEST_NAME);
  if (!fs.existsSync(file)) return null;
  return validateManifest(JSON.parse(fs.readFileSync(file, 'utf8')), file);
}

/** 校验清单结构；字段缺失或口径不符时抛出带文件路径的错误。 */
export function validateManifest(manifest, where = MANIFEST_NAME) {
  const problems = [];
  if (manifest?.schemaVersion !== MANIFEST_SCHEMA_VERSION) {
    problems.push(`schemaVersion 必须为 ${MANIFEST_SCHEMA_VERSION}`);
  }
  if (!PLATFORMS.includes(manifest?.platform)) problems.push('platform 不在平台词表内');
  if (typeof manifest?.version !== 'string' || !manifest.version) problems.push('缺少 version');
  if (manifest?.protocolVersion !== PROTOCOL_VERSION) {
    problems.push(`protocolVersion 必须为 ${PROTOCOL_VERSION}`);
  }
  if (!Array.isArray(manifest?.jvmArgs) || manifest.jvmArgs.length === 0) {
    problems.push('jvmArgs 不能为空');
  }
  if (problems.length > 0) {
    throw new Error(`${where} 不合法: ${problems.join('; ')}`);
  }
  return manifest;
}

/** 写清单（固定键序、两空格缩进，便于人读与 diff）。 */
export function writeManifest(dir, manifest) {
  validateManifest(manifest, path.join(dir, MANIFEST_NAME));
  const ordered = {
    schemaVersion: manifest.schemaVersion,
    version: manifest.version,
    protocolVersion: manifest.protocolVersion,
    platform: manifest.platform,
    jdkVersion: manifest.jdkVersion ?? null,
    appSha256: manifest.appSha256 ?? null,
    runtimeSha256: manifest.runtimeSha256 ?? null,
    hasRuntime: Boolean(manifest.hasRuntime),
    hasAppcds: Boolean(manifest.hasAppcds),
    jvmArgs: manifest.jvmArgs,
    builtAt: manifest.builtAt ?? new Date().toISOString(),
  };
  const file = path.join(dir, MANIFEST_NAME);
  fs.writeFileSync(file, `${JSON.stringify(ordered, null, 2)}\n`, 'utf8');
  return ordered;
}

/** 文件内容的 sha256 十六进制摘要。 */
export function sha256File(file) {
  return crypto.createHash('sha256').update(fs.readFileSync(file)).digest('hex');
}
