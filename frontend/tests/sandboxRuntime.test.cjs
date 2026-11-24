const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { execFileSync, spawnSync } = require('node:child_process');
const runtime = import('../scripts/build-sandbox-runtime.mjs');

const ARCH = process.arch;
const NODE_VERSION = 'v24.22.0';

function writeFile(root, relative, content = 'stub') {
  const file = path.join(root, ...relative.split('/'));
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, content);
}

/** 造一份「发行包目录」，默认只有 node；可删掉它以验证报错。 */
function fixture(t, platform) {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'lingxi-sandbox-runtime-'));
  t.after(() => {
    assert.equal(path.dirname(root), fs.realpathSync(os.tmpdir()));
    fs.rmSync(root, { recursive: true, force: true });
  });
  const source = path.join(root, 'vendor', `${platform}-${ARCH}`);
  writeFile(source, 'node/node.exe');
  writeFile(source, 'node/node');
  const stage = async (sourceOverride = source) => {
    const { buildSandboxRuntime } = await runtime;
    return buildSandboxRuntime(root, sourceOverride, { platform, nodeVersion: NODE_VERSION });
  };
  return { root, source, stage };
}

test('随包发布：只有 Node 落进 build/runtime（SRT/MXC/PortableGit 已随旧沙箱方案删除）', async t => {
  const destination = await fixture(t, 'win32').stage();
  assert.ok(fs.existsSync(path.join(destination, 'node', 'node.exe')));
  for (const gone of ['git', 'srt', 'mxc', 'mxc-deployment.json']) {
    assert.ok(!fs.existsSync(path.join(destination, gone)), `${gone} 不应再随包分发`);
  }
});

test('Linux 的 Node 相对路径不带 .exe', async t => {
  const destination = await fixture(t, 'linux').stage();
  assert.ok(fs.existsSync(path.join(destination, 'node', 'node')));
});

test('发行包缺 Node 时拒绝打包，且不破坏上一次的有效产物', async t => {
  const f = fixture(t, 'win32');
  const destination = await f.stage();
  fs.writeFileSync(path.join(f.source, 'node', 'node.exe'), '');
  fs.rmSync(path.join(f.source, 'node'), { recursive: true, force: true });
  await assert.rejects(f.stage(), /运行资源不完整/);
  assert.ok(fs.existsSync(path.join(destination, 'node', 'node.exe')), '上一次产物应保持可用');
});

test('发行包目录名必须与目标平台架构一致', async t => {
  const f = fixture(t, 'win32');
  const renamed = path.join(f.root, 'vendor', `win32-${ARCH === 'x64' ? 'arm64' : 'x64'}`);
  fs.renameSync(f.source, renamed);
  await assert.rejects(f.stage(renamed), /目录名必须为/);
});

test('随包 Node 低于 24 时拒绝打包', async t => {
  const f = fixture(t, 'win32');
  const { buildSandboxRuntime } = await runtime;
  await assert.rejects(
    Promise.resolve().then(() => buildSandboxRuntime(f.root, f.source, { platform: 'win32', nodeVersion: 'v20.11.0' })),
    /随包 Node 需要 24/);
});

test('版本判定只看主版本，且拒收非法版本串', async () => {
  const { nodeVersionMeetsRequirement } = await runtime;
  assert.equal(nodeVersionMeetsRequirement('v24.22.0'), true);
  assert.equal(nodeVersionMeetsRequirement('v26.0.0'), true);
  assert.equal(nodeVersionMeetsRequirement('v23.11.0'), false);
  assert.equal(nodeVersionMeetsRequirement('not-a-version'), false);
  assert.equal(nodeVersionMeetsRequirement(undefined), false);
});

test('打包校验拦下缺 Node 的运行目录', async t => {
  const destination = await fixture(t, 'win32').stage();
  const { verifyRuntime } = await runtime;
  assert.equal(verifyRuntime(destination, 'win32', { nodeVersion: NODE_VERSION }), destination);
  fs.rmSync(path.join(destination, 'node'), { recursive: true, force: true });
  assert.throws(() => verifyRuntime(destination, 'win32', { nodeVersion: NODE_VERSION }),
    /随包运行资源缺失.*Node 可执行文件/);
});

test('Windows 复制受限子目录时返回可捕获异常，不得在原生层终止进程',
  { skip: process.platform !== 'win32' }, t => {
    const f = fixture(t, 'win32');
    const blocked = path.join(f.source, 'node', 'restricted');
    writeFile(blocked, 'blocked.txt');
    const account = execFileSync('whoami', [], { encoding: 'utf8', windowsHide: true }).trim();
    const scriptUrl = require('node:url').pathToFileURL(path.resolve(__dirname, '../scripts/build-sandbox-runtime.mjs')).href;
    const script = `
      import { buildSandboxRuntime } from ${JSON.stringify(scriptUrl)};
      try {
        buildSandboxRuntime(${JSON.stringify(f.root)}, ${JSON.stringify(f.source)},
          { platform: 'win32', nodeVersion: ${JSON.stringify(NODE_VERSION)} });
        process.exitCode = 2;
      } catch (error) {
        console.error(error.code);
        process.exitCode = /^(EACCES|EPERM)$/.test(error.code) ? 0 : 3;
      }
    `;
    try {
      execFileSync('icacls', [blocked, '/deny', `${account}:(OI)(CI)(RX)`], { windowsHide: true });
      const result = spawnSync(process.execPath, ['--input-type=module', '-e', script],
        { encoding: 'utf8', windowsHide: true });
      assert.equal(result.status, 0, `复制异常未被捕获: status=${result.status}, stderr=${result.stderr}`);
      assert.match(result.stderr, /EACCES|EPERM/);
    } finally {
      execFileSync('icacls', [blocked, '/remove:d', account], { windowsHide: true });
    }
  });

test('发布缓存只覆盖随包 Node，且暂存步骤排在 backend:runtime 之前', t => {
  const f = fixture(t, 'win32');
  const cacheRoot = 'frontend/vendor/runtime/win32-x64';
  writeFile(f.root, `${cacheRoot}/node/node.exe`);
  const yaml = require('../node_modules/js-yaml');
  const glob = require('glob');
  const workflow = yaml.load(fs.readFileSync(path.resolve(__dirname, '../../.github/workflows/release.yml'), 'utf8'));
  const cache = workflow.jobs.release.steps.find(step => step.uses?.startsWith('actions/cache@'));
  const selected = cache.with.path.split(/\r?\n/).filter(Boolean)
    .flatMap(pattern => glob.sync(pattern, { cwd: f.root, absolute: true }));
  const covers = (directories, relative) => directories.some(directory => {
    const remaining = path.relative(directory, path.join(f.root, relative));
    return !remaining.startsWith('..') && !path.isAbsolute(remaining);
  });
  assert.equal(covers(selected, `${cacheRoot}/node`), true, '缺少缓存组件: node');
  // 直接看文本，别靠「文件不存在所以命中不了」的假绿
  const cachedText = cache.with.path;
  for (const gone of ['/git', '/srt', '/mxc']) {
    assert.ok(!cachedText.includes(`${gone}\n`) && !new RegExp(`\\${gone}\\s*$`, 'm').test(cachedText.trim()),
      `${gone} 已不再随包，不该留在缓存路径里`);
  }
  const steps = workflow.jobs.release.steps;
  const fetchIndex = steps.findIndex(step => /npm run sandbox:fetch/.test(step.run ?? ''));
  const buildIndex = steps.findIndex(step => /npm run backend:runtime/.test(step.run ?? ''));
  assert.ok(fetchIndex >= 0 && fetchIndex < buildIndex, '暂存之前必须按锁文件补齐随包 Node');
});
