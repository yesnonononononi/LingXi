'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const backendRsPath = path.join(__dirname, '../src-tauri/src/backend.rs');
const backendRs = fs.readFileSync(backendRsPath, 'utf8');

test('Rust 后端托管区分安装版 8088 与开发态 8089，开发态不自动拉起本地 jar', () => {
  assert.match(backendRs, /pub const BACKEND_PORT:\s*u16\s*=\s*8088;/);
  assert.match(backendRs, /pub const DEV_BACKEND_PORT:\s*u16\s*=\s*8089;/);
  assert.match(backendRs, /if !user_data::is_packaged\(\)\s*\{\s*self\.set_state\(BootState::Unmanaged\);\s*return;\s*\}/);
});

test('安装版启动器只传安装根目录与独立状态目录，并轮询 /startup/ready 就绪信号', () => {
  assert.match(backendRs, /--lingxi\.sandbox\.application-directory=/);
  assert.match(backendRs, /--lingxi\.sandbox\.state-directory=/);
  assert.match(backendRs, /LINGXI_SANDBOX_APPLICATION_DIRECTORY/);
  assert.doesNotMatch(
    backendRs,
    /--lingxi\.sandbox\.(node-executable|sdk-directory|git-executable|bash-executable)=/,
    '组件路径应留给后端解析，不由宿主硬编码覆盖'
  );
  assert.match(backendRs, /\/startup\/ready/);
});

test('安装版 JVM 堆上限固定为 768MiB，并剥离 Windows verbatim 路径前缀', () => {
  const productionRs = backendRs.split('#[cfg(test)]')[0];
  const xmxMatches = [...productionRs.matchAll(/"-Xmx(\d+)([kmg])"/gi)];
  assert.equal(xmxMatches.length, 1, '应仅配置一条 -Xmx 堆上限参数');
  const unitBytes = { k: 1024, m: 1024 ** 2, g: 1024 ** 3 };
  const heapBytes = Number(xmxMatches[0][1]) * unitBytes[xmxMatches[0][2].toLowerCase()];
  assert.equal(heapBytes, 768 * 1024 ** 2);
  assert.match(backendRs, /fn strip_verbatim_prefix\(/);
});

test('启动参数以 bundle 清单为准，安装目录绝对 jar 配用户数据目录工作目录', () => {
  const productionRs = backendRs.split('#[cfg(test)]')[0];
  assert.match(productionRs, /fn read_jvm_args\(backend_dir: &Path\)/);
  assert.match(productionRs, /const BUNDLE_JAR_RELATIVE: &str = "app\/app\.jar";/);
  assert.match(productionRs, /let jar_path = backend_dir\.join\(BUNDLE_JAR_RELATIVE\);/);
  assert.match(productionRs, /fn build_backend_command\(/);
  assert.match(productionRs, /cmd\.current_dir\(user_data_dir\)/);
  assert.match(productionRs, /cmd\.arg\("-jar"\)\.arg\(jar_path\)/, '-jar 必须传安装目录解析出的绝对路径，不受工作目录影响');
  assert.match(
    productionRs,
    /embedded_jvm::launch\(EmbeddedJvmLaunchSpec \{\s*runtime_dir,\s*jar_path,\s*user_data_dir: user_data_dir\.clone\(\),/,
    'Windows 内嵌 JVM 同样只接受安装目录解析出的绝对 jar 与用户数据目录'
  );
  assert.doesNotMatch(productionRs, /-Duser\.dir=/, '工作目录已是用户数据目录，不再用 -Duser.dir 另钉一份');
  assert.doesNotMatch(productionRs, /SharedArchiveFile/, '动态 AppCDS 归档已下线');
});

test('Rust 兜底 JVM 参数与构建脚本一致，JS 与 Java 接入协议版本一致', async () => {
  const { pathToFileURL } = require('node:url');
  const bundleModule = await import(pathToFileURL(path.join(__dirname, '../scripts/backend-bundle.mjs')).href);

  const rustArgsBlock = /const DEFAULT_JVM_ARGS:\s*&\[&str\]\s*=\s*&\[([\s\S]*?)\];/.exec(backendRs);
  assert.ok(rustArgsBlock, 'backend.rs 缺少 DEFAULT_JVM_ARGS');
  const rustArgs = [...rustArgsBlock[1].matchAll(/"([^"]+)"/g)].map(match => match[1]);
  assert.deepEqual(rustArgs, bundleModule.DEFAULT_JVM_ARGS, 'backend.rs 兜底 JVM 参数必须与 backend-bundle.mjs 逐项一致');

  const appBuildInfo = fs.readFileSync(
    path.join(__dirname, '../../src/main/java/com/summit/lx/shared/build/AppBuildInfo.java'),
    'utf8'
  );
  const javaProtocol = /public static final int PROTOCOL_VERSION\s*=\s*(\d+);/.exec(appBuildInfo);
  assert.ok(javaProtocol, 'AppBuildInfo.java 缺少 PROTOCOL_VERSION');
  assert.equal(
    Number(javaProtocol[1]),
    bundleModule.PROTOCOL_VERSION,
    'backend-bundle.mjs 与 AppBuildInfo.java 的 PROTOCOL_VERSION 必须一致'
  );
});
