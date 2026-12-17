'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { EventEmitter } = require('node:events');

/** 替换进程和端口，只检查真实启动器交给 JVM 的参数。 */
async function launch({ platform = 'win32', packaged = true, env = {}, root: customRoot } = {}) {
  const paths = platform === 'win32' ? path.win32 : path.posix;
  const root = customRoot ?? (platform === 'win32' ? 'D:\\Custom Apps\\LX' : '/opt/custom apps/LX');
  const userDataDir = paths.join(root, 'user data');
  const frontendRoot = paths.join(root, 'source', 'frontend');
  let invocation;
  const checkedPorts = [];
  const readyProbes = [];
  let checks = 0;
  let probes = 0;
  const child = new EventEmitter();
  child.stdout = child.stderr = { pipe() {} };
  child.exitCode = null;
  const dependencies = {
    './backend-ports.cjs': require('../electron/backend-ports.cjs'),
    child_process: { spawn(file, args, options) { invocation = { file, args, options }; return child; } },
    fs: { existsSync: () => true, readFileSync() { throw new Error('启动器不应读取组件部署说明'); },
      mkdirSync() {}, accessSync() {}, constants: { W_OK: 2 }, createWriteStream: () => ({ write() {} }) },
    path: paths,
    // 就绪探针：第一次报未就绪、第二次报就绪，模拟「端口已监听但启动期还没走完」。
    fetch: async (url) => {
      readyProbes.push(url);
      return { ok: probes++ > 0 };
    },
    AbortSignal: { timeout: () => undefined },
    net: { connect(options) {
      checkedPorts.push(options.port);
      const socket = new EventEmitter();
      socket.destroy = socket.setTimeout = () => {};
      queueMicrotask(() => socket.emit(checks++ === 0 ? 'error' : 'connect'));
      return socket;
    } },
  };
  const module = { exports: {} };
  vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../electron/backend.cjs'), 'utf8'), {
    module, require: name => dependencies[name], process: { platform, env }, console: { log() {} }, setTimeout,
    // 就绪探针用的是全局 fetch / AbortSignal（Electron 主进程自带），不是 require 得来的模块。
    fetch: dependencies.fetch, AbortSignal: dependencies.AbortSignal,
  });
  const result = await module.exports.start({ frontendRoot, isPackaged: packaged,
    executablePath: paths.join(root, 'LX.exe'), resourcesPath: paths.join(root, 'resources'),
    userDataDir, logPath: paths.join(userDataDir, 'backend.log'), isDev: !packaged });
  return { invocation, result, checkedPorts, readyProbes, root, userDataDir, frontendRoot, paths };
}

for (const platform of ['win32', 'linux']) {
  test(`${platform} 启动器只传安装根目录和独立状态目录，组件路径留给后端解析`, async () => {
    const { invocation, readyProbes, root, userDataDir, paths } = await launch({ platform });
    assert.ok(invocation.args.includes(`--lingxi.sandbox.application-directory=${root}`));
    assert.ok(invocation.args.includes(`--lingxi.sandbox.state-directory=${paths.join(userDataDir, 'sandbox')}`));
    assert.equal(invocation.options.cwd, userDataDir);
    const isComponentArgument = argument => /--lingxi\.sandbox\.(node-executable|sdk-directory|git-executable|bash-executable)=/.test(argument);
    assert.equal(isComponentArgument('--lingxi.sandbox.node-executable=canary'), true);
    assert.equal(invocation.args.some(isComponentArgument), false);
    // 就绪信号必须是后端自报的 /startup/ready，而不是「端口能连」：
    // 建库与接入码下发都晚于端口监听，端口一开就发请求会拿到与真实原因无关的错误。
    assert.ok(readyProbes.length > 0, "必须轮询 /startup/ready");
    assert.ok(readyProbes.every(url => url.endsWith('/startup/ready')), readyProbes.join(','));
  });
}

test('开发态只检查 8089，后端未启动时不运行可能过期的 jar', async () => {
  const { invocation, result, checkedPorts } = await launch({ packaged: false, root: 'E:\\Moved Checkout' });
  assert.equal(invocation, undefined);
  assert.equal(result.skipped, true);
  assert.deepEqual(checkedPorts, [8089]);
});

test('安装版实际传给 JVM 的堆上限为 512MiB，与实测常驻峰值匹配', async () => {
  const { invocation } = await launch();
  const heapArguments = [...invocation.args].filter(argument => argument.startsWith('-Xmx'));
  assert.equal(heapArguments.length, 1);
  const heapSize = heapArguments[0].match(/^-Xmx(\d+)([kmg])$/i);
  assert.ok(heapSize);
  const unitBytes = { k: 1024, m: 1024 ** 2, g: 1024 ** 3 };
  // 128m 起步、512m 封顶：线上实测活跃集 141.8 MB、常驻 420 MB，
  // 512m 的上限由 LimitedHeapCheckpointOomTest 守着（c3a7867d 的瘦身结论）。
  assert.equal(Number(heapSize[1]) * unitBytes[heapSize[2].toLowerCase()], 512 * 1024 ** 2);
});

test('安装目录与状态目录可分别覆盖，宿主 PATH 保持原值', async () => {
  const env = { LINGXI_SANDBOX_APPLICATION_DIRECTORY: 'E:/Installed LX',
    LINGXI_SANDBOX_STATE_DIRECTORY: 'F:/Writable State', PATH: 'C:/Windows' };
  const { invocation } = await launch({ env });
  assert.ok(invocation.args.includes('--lingxi.sandbox.application-directory=E:/Installed LX'));
  assert.ok(invocation.args.includes('--lingxi.sandbox.state-directory=F:/Writable State'));
  assert.equal(invocation.options.env.PATH, env.PATH);
});
