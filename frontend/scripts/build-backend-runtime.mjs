#!/usr/bin/env node
/**
 * 生成桌面端/远端要分发的后端运行产物（bundle）：精简 JRE + Spring Boot fat jar + 启动清单。
 *
 * 产物落到按平台分家的 stage 目录 frontend/build/backend/<platform>/：
 *   manifest.json    ← 启动契约（jvmArgs）与分层指纹（appSha256 / runtimeSha256）
 *   app/             ← 平台无关：Spring Boot fat jar 解包后的 app.jar + lib/
 *   app.jsa          ← 平台 + JDK 强绑定的 AppCDS 归档，桌面包携带；远端不传
 *   runtime/         ← jlink 产出的精简 JRE（win 含 javaw.exe，unix 含 java）
 * Tauri 打包时通过 resources 把整个 stage 目录拷进安装包的 resources/backend。
 *
 * 用法：
 *   node scripts/build-backend-runtime.mjs                   # 按宿主平台打 jar + JRE + 清单
 *   node scripts/build-backend-runtime.mjs --platform=win-x64 # 显式指定平台（必须等于宿主平台）
 *   node scripts/build-backend-runtime.mjs --pack-tar         # 额外产出分层 tar.gz（release/bundles/）
 *   node scripts/build-backend-runtime.mjs --skip-jar          # 复用已有 target/*.jar
 *   node scripts/build-backend-runtime.mjs --jar=<path>        # 指定现成 jar
 *   node scripts/build-backend-runtime.mjs --all-modules       # 全模块 JRE（体积大但绝对不缺模块）
 *   node scripts/build-backend-runtime.mjs --offline           # maven 加 -o
 */

import {spawnSync} from 'child_process';
import crypto from 'node:crypto';
import fs from 'fs';
import os from 'os';
import path from 'path';
import {fileURLToPath} from 'url';
import {buildBackend} from './build-backend.mjs';
import {
  DEFAULT_JVM_ARGS,
  MANIFEST_SCHEMA_VERSION,
  PROTOCOL_VERSION,
  bundleDir,
  hostPlatform,
  resolvePlatformArg,
  sha256File,
  writeManifest,
} from './backend-bundle.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const frontendRoot = path.resolve(__dirname, '..');
const repoRoot = path.resolve(frontendRoot, '..');
const isWin = process.platform === 'win32';

const argv = process.argv.slice(2);
const skipJar = argv.includes('--skip-jar');
const allModules = argv.includes('--all-modules');
const offline = argv.includes('--offline');
const packTar = argv.includes('--pack-tar');
const explicitJar = argv.find((a) => a.startsWith('--jar='))?.slice('--jar='.length);

/**
 * jlink 模块清单：按 Spring Boot 3 + Tomcat + MyBatis-Plus + Druid + MySQL 连接器 + Jackson 的实际依赖裁剪。
 * 每一条都别随手删：
 *   java.desktop    → Spring 的 BeanWrapper 用 java.beans.Introspector，缺了直接起不来
 *   java.instrument → Spring 的 Instrumentation 支持
 *   jdk.unsupported → sun.misc.Unsafe，Netty / Jackson / Druid 都靠它
 *   jdk.crypto.ec   → TLS ECDHE 套件，调 DeepSeek / OpenAI 这类 HTTPS 接口必需
 *   jdk.charsets    → GBK 等非 UTF-8 字符集
 *   jdk.localedata  → 中文 locale 的日期 / 数字格式
 * 真缺模块时的症状是运行期 NoClassDefFoundError，届时用 --all-modules 兜底。
 */
const MODULES = [
  'java.base',
  'java.logging',
  'java.naming',
  'java.management',
  'java.instrument',
  'java.sql',
  'java.desktop',
  'java.xml',
  'java.net.http',
  'java.security.jgss',
  'java.security.sasl',
  'jdk.unsupported',
  'jdk.crypto.ec',
  'jdk.zipfs',
  'jdk.charsets',
  'jdk.localedata',
  'jdk.management',
  'jdk.naming.dns',
];
const INCLUDE_LOCALES = 'zh,en';

function fail(message) {
  console.error(`\n[backend-runtime] 失败: ${message}\n`);
  process.exit(1);
}

function run(command, args, options = {}) {
  const result = spawnSync(command, args, {
    stdio: 'inherit',
    shell: isWin && /\.cmd$/i.test(command),
    ...options,
  });
  if (result.error) fail(`${command} 执行失败: ${result.error.message}`);
  if (result.status !== 0) fail(`${command} 退出码 ${result.status}`);
}

function dirSizeMb(dir) {
  let total = 0;
  const walk = (current) => {
    for (const entry of fs.readdirSync(current, { withFileTypes: true })) {
      const full = path.join(current, entry.name);
      if (entry.isDirectory()) walk(full);
      else total += fs.statSync(full).size;
    }
  };
  if (fs.existsSync(dir)) walk(dir);
  return (total / 1024 / 1024).toFixed(1);
}

// ---------------------------------------------------------------- 0. 平台与 JDK

const platform = resolvePlatformArg(argv);
// jlink 镜像与 AppCDS 归档都原生绑定：在错平台的机器上裁出来的 runtime 一上目标机就起不来
if (platform !== hostPlatform()) {
  fail(`平台 ${platform} 与宿主 ${hostPlatform()} 不一致：jlink 镜像与 app.jsa 都是原生绑定产物，`
      + '只能在目标平台的机器（或对应 CI runner）上生成。');
}

const productVersion = JSON.parse(fs.readFileSync(path.join(frontendRoot, 'package.json'), 'utf8')).version;
const stageDir = bundleDir(frontendRoot, platform);
const runtimeDir = path.join(stageDir, 'runtime');
const explodedDir = path.join(stageDir, 'app');
const explodedJar = path.join(explodedDir, 'app.jar');
const appcdsPath = path.join(stageDir, 'app.jsa');
const stagedJar = path.join(stageDir, 'app.jar');

/** jlink 只存在于 JDK（JRE 没有 jmods），所以必须先拿到一个真 JDK：只认 JAVA_HOME 与 PATH */
function resolveJdk() {
  const home = process.env.JAVA_HOME;
  if (home) {
    const jlink = path.join(home, 'bin', isWin ? 'jlink.exe' : 'jlink');
    if (fs.existsSync(jlink)) return { home, jlink, modulePath: path.join(home, 'jmods') };
  }
  return { home: null, jlink: 'jlink', modulePath: null };
}

const jdk = resolveJdk();

// ---------------------------------------------------------------- 1. 打后端 jar

fs.mkdirSync(stageDir, { recursive: true });

function findExistingJar() {
  const targetDir = path.join(repoRoot, 'target');
  if (!fs.existsSync(targetDir)) return null;
  const jars = fs
    .readdirSync(targetDir)
    .filter((name) => name.endsWith('.jar') && !name.endsWith('.original'))
    .map((name) => ({ name, mtime: fs.statSync(path.join(targetDir, name)).mtimeMs }))
    .sort((a, b) => b.mtime - a.mtime);
  return jars.length > 0 ? path.join(targetDir, jars[0].name) : null;
}

// 显式 --jar 的相对路径按调用方工作目录解析（发布工作流在 frontend 下跑，传的是 ../target/xxx.jar）
let jarPath = explicitJar ? path.resolve(explicitJar) : null;

if (!jarPath && !skipJar) {
  console.log('[backend-runtime] 1/5 构建锁定框架与后端 jar...');
  try {
    // 版本号由 buildBackend 从 frontend/package.json 取，写进 jar 清单的 Implementation-Version
    buildBackend(repoRoot, 'package', { offline });
  } catch (error) {
    fail(error.message);
  }
} else {
  console.log('[backend-runtime] 1/5 跳过 maven，复用已有 jar');
}

if (!jarPath) jarPath = findExistingJar();
if (!jarPath || !fs.existsSync(jarPath)) {
  const where = explicitJar ?? `${path.join(repoRoot, 'target')} 下没有非 .original 的 .jar`;
  fail(`未找到可用 jar（${where}）。`);
}

// 先删旧产物再复制：copyFileSync 本身能覆盖，但复制中途失败会留下「上一个版本的完整内容」且毫无报错，
// 结果是一个装着旧后端的安装包。先删让这种失败变成显性错误，而不是静默过期。
if (fs.existsSync(stagedJar)) {
  fs.rmSync(stagedJar, { force: true });
}
if (fs.existsSync(explodedDir)) {
  fs.rmSync(explodedDir, { recursive: true, force: true });
}
if (fs.existsSync(appcdsPath)) {
  ensureWritable(appcdsPath);
  fs.rmSync(appcdsPath, { force: true });
}
fs.copyFileSync(jarPath, stagedJar);
const appSha256 = sha256File(stagedJar);
console.log(`[backend-runtime]      ${path.basename(jarPath)} → build/backend/${platform}/app.jar`);
console.log(`[backend-runtime]      版本 ${productVersion}, appSha256 ${appSha256.slice(0, 16)}…`);

// ---------------------------------------------------------------- 2. jlink 精简 JRE

console.log('[backend-runtime] 2/5 生成精简 JRE (jlink)...');
// jlink 要求输出目录不存在或为空，先清干净，避免上次残留的旧模块混进来
if (fs.existsSync(runtimeDir)) {
  ensureWritable(runtimeDir);
  fs.rmSync(runtimeDir, { recursive: true, force: true });
}

const jlinkArgs = [
  '--add-modules',
  allModules ? 'ALL-MODULE-PATH' : MODULES.join(','),
  // jdk.localedata 实测占 10.7 MB，装的是全世界所有地区的日期/数字/货币格式。
  // 本项目只需要中文与英文两套（启动参数固定 -Duser.language=zh -Duser.country=CN），
  // 用 --include-locales 只裁出这几份，其余全部丢弃。
  `--include-locales=${INCLUDE_LOCALES}`,
  '--strip-debug',
  '--no-header-files',
  '--no-man-pages',
  '--compress=zip-6',
  // 预生成基础 CDS 归档（lib/server/classes.jsa）：没有它，动态 AppCDS
  // （-XX:ArchiveClassesAtExit）会直接报 unsupported，训练永远不会出 app.jsa。
  '--generate-cds-archive',
  '--output',
  runtimeDir,
];
if (jdk.modulePath) jlinkArgs.push('--module-path', jdk.modulePath);

console.log(`[backend-runtime]      JDK: ${jdk.home || '(PATH 上的 jlink)'}`);
console.log(`[backend-runtime]      模块: ${allModules ? 'ALL-MODULE-PATH' : MODULES.join(', ')}`);
run(jdk.jlink, jlinkArgs);
ensureWritable(runtimeDir);

// ---------------------------------------------------------------- 3. 自检并解包 Spring Boot jar

console.log('[backend-runtime] 3/5 自检内置 JRE 并解包后端...');
const javawExe = path.join(runtimeDir, 'bin', isWin ? 'javaw.exe' : 'java');
const javaExe = path.join(runtimeDir, 'bin', isWin ? 'java.exe' : 'java');
if (!fs.existsSync(javawExe)) fail(`jlink 产物缺少 ${javawExe}`);
run(javaExe, ['-version']);
const jdkVersion = readJdkVersion(runtimeDir);

run(javaExe, ['-Djarmode=tools', '-jar', stagedJar, 'extract', '--destination', explodedDir, '--force']);
if (!fs.existsSync(explodedJar)) fail(`解包产物缺少 ${explodedJar}`);
fs.rmSync(stagedJar, { force: true });

// ---------------------------------------------------------------- 4. 生成 AppCDS 归档

console.log('[backend-runtime] 4/5 训练 AppCDS 类数据归档 (app.jsa)...');
const cdsTmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-appcds-'));
try {
  const cdsArgs = [
    ...DEFAULT_JVM_ARGS,
    `-Duser.home=${cdsTmpDir}`,
    '-Dspring.context.exit=onRefresh',
    '-XX:ArchiveClassesAtExit=app.jsa',
    // 相对路径 + cwd=stageDir：归档里记录的 classpath 才能跟着目录整体搬家（安装目录 / 远端 <root>）
    '-jar', 'app/app.jar',
    '--server.port=0',
    '--spring.profiles.active=prod',
    '--lingxi.skill.dir=',
    `--lingxi.home=${cdsTmpDir}`,
    `--lingxi.sandbox.application-directory=${repoRoot}`,
  ];
  const cdsRes = spawnSync(javaExe, cdsArgs, { cwd: stageDir, stdio: 'inherit' });
  if (cdsRes.status !== 0 || !fs.existsSync(appcdsPath)) {
    console.warn(`[backend-runtime] 警告: AppCDS 训练未成功（exit=${cdsRes.status ?? cdsRes.error?.message}），将跳过 app.jsa 继续打包`);
    if (fs.existsSync(appcdsPath)) fs.rmSync(appcdsPath, { force: true });
  }
} catch (error) {
  console.warn(`[backend-runtime] 警告: AppCDS 训练异常（${error?.message || error}），将跳过 app.jsa 继续打包`);
  if (fs.existsSync(appcdsPath)) fs.rmSync(appcdsPath, { force: true });
} finally {
  ensureWritable(appcdsPath);
  fs.rmSync(cdsTmpDir, { recursive: true, force: true });
}

// ---------------------------------------------------------------- 5. 清单与分层 tar

console.log('[backend-runtime] 5/5 写出 manifest.json...');
const manifest = writeManifest(stageDir, {
  schemaVersion: MANIFEST_SCHEMA_VERSION,
  version: productVersion,
  protocolVersion: PROTOCOL_VERSION,
  platform,
  jdkVersion,
  appSha256,
  runtimeSha256: runtimeFingerprint(jdkVersion, allModules),
  hasRuntime: true,
  hasAppcds: fs.existsSync(appcdsPath),
  jvmArgs: DEFAULT_JVM_ARGS,
});

if (packTar) packBundles(manifest);

console.log('\n[backend-runtime] 完成');
console.log(`  platform   ${platform}`);
console.log(`  app/       ${dirSizeMb(explodedDir)} MB`);
console.log(`  app.jsa    ${fs.existsSync(appcdsPath) ? `${(fs.statSync(appcdsPath).size / 1024 / 1024).toFixed(1)} MB` : '已跳过'}`);
console.log(`  runtime/   ${dirSizeMb(runtimeDir)} MB`);
console.log(`  输出目录   ${stageDir}`);
console.log(`  manifest   runtimeSha256 ${manifest.runtimeSha256.slice(0, 16)}…`);
// 打印来源与时间戳：安装包里的后端到底是哪一版，只能靠这两行核对，别让「打了旧 jar」变成事后猜谜。
console.log(`  jar 来源   ${path.relative(repoRoot, jarPath)}`);
console.log(`  jar 时间   ${fs.statSync(jarPath).mtime.toLocaleString('zh-CN')}`);

/** jlink 产出的 runtime/release 里有 JAVA_VERSION="21.0.x"；读不到就回落 null，不猜。 */
function readJdkVersion(dir) {
  const release = path.join(dir, 'release');
  if (!fs.existsSync(release)) return null;
  const match = fs.readFileSync(release, 'utf8').match(/^JAVA_VERSION="([^"]+)"/m);
  return match ? match[1] : null;
}

/** 运行时指纹：JRE 变了才需要重传 runtime 层，只看它而不看 app 版本。 */
function runtimeFingerprint(version, all) {
  const shape = {
    jdkVersion: version,
    modules: all ? 'ALL-MODULE-PATH' : MODULES,
    includeLocales: INCLUDE_LOCALES,
    jlink: 'strip-debug,no-header-files,no-man-pages,zip-6,generate-cds-archive',
  };
  return sha256Text(JSON.stringify(shape));
}

function sha256Text(text) {
  return crypto.createHash('sha256').update(text).digest('hex');
}

/** JDK 生成的 .jsa 在 Windows 上带只读属性，会导致 tauri_build 二次拷贝覆盖目标时报错 os error 5。 */
function ensureWritable(targetPath) {
  if (!fs.existsSync(targetPath)) return;
  const stat = fs.lstatSync(targetPath);
  if (stat.isSymbolicLink()) return;
  if (stat.isDirectory()) {
    for (const entry of fs.readdirSync(targetPath)) {
      ensureWritable(path.join(targetPath, entry));
    }
    return;
  }
  if ((stat.mode & 0o200) === 0) {
    fs.chmodSync(targetPath, stat.mode | 0o200);
  }
}

/**
 * 分层 tar：远端按层拉，升级时只传 app。
 *   backend-app-<version>.tar.gz                 仅 app/（平台无关）
 *   backend-runtime-<version>-<platform>.tar.gz   仅 runtime/ + manifest.json（平台相关，不含 app.jsa）
 */
function packBundles(manifest) {
  const releaseDir = path.join(frontendRoot, 'release', 'bundles');
  fs.mkdirSync(releaseDir, { recursive: true });
  const appTar = path.join(releaseDir, `backend-app-${productVersion}.tar.gz`);
  const runtimeTar = path.join(releaseDir, `backend-runtime-${productVersion}-${platform}.tar.gz`);
  for (const target of [appTar, runtimeTar]) {
    if (fs.existsSync(target)) fs.rmSync(target, { force: true });
  }
  // 归档路径只给相对名（cwd=releaseDir）：Windows 上 GNU tar 会把带盘符冒号的绝对路径
  // 当成远端主机（tar (child): Cannot connect to D: resolve failed）。
  run('tar', ['-czf', path.basename(appTar), '-C', stageDir, 'app'], { cwd: releaseDir });
  // 分发用 runtime 包不含 app.jsa，包内清单必须如实写成 hasAppcds: false，而不动桌面包的 stageDir/manifest.json
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-runtime-manifest-'));
  try {
    writeManifest(tmpDir, { ...manifest, hasAppcds: false });
    run('tar', ['-czf', path.basename(runtimeTar), '-C', stageDir, 'runtime', '-C', tmpDir, 'manifest.json'], { cwd: releaseDir });
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
  console.log(`\n[backend-runtime] 分层 tar 已产出:`);
  console.log(`  ${path.relative(repoRoot, appTar)} (${(fs.statSync(appTar).size / 1024 / 1024).toFixed(1)} MB)`);
  console.log(`  ${path.relative(repoRoot, runtimeTar)} (${(fs.statSync(runtimeTar).size / 1024 / 1024).toFixed(1)} MB)`);
}
