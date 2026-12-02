'use strict';
/**
 * 插件 node 运行时宿主的契约守卫。
 *
 * <p>只守「进程表这条公共契约」：谁能起、起的时候给什么环境、调用怎么结算、
 * 崩了和停了分别怎么回收。真的用 `utilityProcess` 起进程不在单测里做（那要 Electron 环境），
 * 所以 `fork` 是注入点，这里喂假子进程。</p>
 */
const {test, describe, beforeEach, afterEach} = require('node:test');
const assert = require('node:assert/strict');
const {EventEmitter} = require('node:events');
const fs = require('node:fs');
const path = require('node:path');
const {TMP_ROOT} = require('./support/tmp-paths.cjs');

const {
  createPluginRuntimeHost,
  registerPluginRuntime,
  appendLog,
  buildChildEnv,
} = require('../electron/plugin-runtime.cjs');

/** 假子进程：照 utilityProcess 的事件/方法面来，方便驱动 spawn / message / exit。 */
class FakeChild extends EventEmitter {
  constructor(spec) {
    super();
    this.spec = spec;
    this.pid = undefined;
    this.killed = false;
    this.posted = [];
    this.stdout = new EventEmitter();
    this.stderr = new EventEmitter();
  }

  postMessage(message) {
    if (this.killed) throw new Error('channel closed');
    this.posted.push(message);
  }

  kill() {
    this.killed = true;
  }

  spawn(pid = 4321) {
    this.pid = pid;
    this.emit('spawn');
  }

  exit(code) {
    this.emit('exit', code);
  }

  reply(id, result) {
    this.emit('message', {t: 'res', id, ok: true, result});
  }

  fail(id, error) {
    this.emit('message', {t: 'res', id, ok: false, error});
  }
}

let root;
let children;
let events;

beforeEach(() => {
  root = fs.mkdtempSync(path.join(TMP_ROOT, 'lx-plugin-runtime-'));
  children = [];
  events = [];
});

afterEach(() => {
  fs.rmSync(root, {recursive: true, force: true});
});

/** 造一个插件目录，清单默认声明 runtime + native。 */
function makePlugin(id, manifestExtra = {}, files = {}, rootDir = root) {
  const dir = path.join(rootDir, id);
  fs.mkdirSync(path.join(dir, 'dist'), {recursive: true});
  fs.mkdirSync(path.join(dir, 'runtime'), {recursive: true});
  const manifest = {
    schemaVersion: 3,
    id,
    name: 'Demo',
    version: '1.0.0',
    frontend: {main: 'dist/index.js'},
    runtime: {node: 'runtime/host.cjs'},
    permissions: ['native'],
    ...manifestExtra,
  };
  fs.writeFileSync(path.join(dir, 'manifest.json'), JSON.stringify(manifest, null, 2));
  fs.writeFileSync(path.join(dir, 'dist', 'index.js'), 'export function activate() {}');
  fs.writeFileSync(path.join(dir, 'runtime', 'host.cjs'), 'module.exports = {}');
  for (const [rel, content] of Object.entries(files)) {
    const target = path.join(dir, rel);
    fs.mkdirSync(path.dirname(target), {recursive: true});
    fs.writeFileSync(target, content);
  }
  return dir;
}

function createHost(overrides = {}) {
  return createPluginRuntimeHost({
    fork: spec => {
      const child = new FakeChild(spec);
      children.push(child);
      return child;
    },
    resolveDir: pluginId => path.join(root, pluginId),
    onEvent: payload => events.push(payload),
    baseEnv: {PATH: 'C:\\bin', SECRET_TOKEN: 'should-not-leak'},
    ...overrides,
  });
}

describe('启动门禁', () => {
  test('没声明 runtime.node 的插件拒绝启动', async () => {
    makePlugin('demo', {runtime: undefined});
    const host = createHost();
    await assert.rejects(host.start('demo'), /没有声明 runtime\.node/);
    assert.equal(children.length, 0);
  });

  test('声明了 runtime 但没 native 权限时拒绝，且不 fork', async () => {
    makePlugin('demo', {permissions: []});
    const host = createHost();
    await assert.rejects(host.start('demo'), /native/);
    assert.equal(children.length, 0);
  });

  test('体检复用安装器：runtime 入口文件缺失即拒绝', async () => {
    const dir = makePlugin('demo');
    fs.rmSync(path.join(dir, 'runtime', 'host.cjs'));
    const host = createHost();
    await assert.rejects(host.start('demo'), /runtime\.node 指向的文件不存在/);
  });
});

describe('启动与调用', () => {
  test('start 起进程后给出 pid，env 只带白名单与 LX_*', async () => {
    const dir = makePlugin('demo', {}, {'deps/node_modules/node-pty/package.json': '{"version":"1.1.0"}'});
    const host = createHost();
    const starting = host.start('demo', 7);
    children[0].spawn(999);
    assert.deepEqual(await starting, {status: 'running', pid: 999});

    const spec = children[0].spec;
    assert.equal(spec.modulePath, path.join(dir, 'runtime', 'host.cjs'));
    assert.equal(spec.options.cwd, dir);
    assert.equal(spec.options.env.LX_PLUGIN_ID, 'demo');
    assert.equal(spec.options.env.LX_PLUGIN_DIR, dir);
    assert.equal(spec.options.env.LX_PLUGIN_DEPS, path.join(dir, 'deps', 'node_modules'));
    assert.equal(spec.options.env.PATH, 'C:\\bin');
    assert.equal(spec.options.env.SECRET_TOKEN, undefined, '宿主环境里的密钥不能进插件进程');
    assert.equal(host.status('demo').status, 'running');
  });

  test('重复 start 幂等：不会起第二个进程', async () => {
    makePlugin('demo');
    const host = createHost();
    const first = host.start('demo');
    children[0].spawn();
    await first;
    const second = await host.start('demo');
    assert.equal(second.status, 'running');
    assert.equal(children.length, 1);
  });

  test('request 往返：结果原样返回，失败带插件给的错误文案', async () => {
    makePlugin('demo');
    const host = createHost();
    const starting = host.start('demo');
    children[0].spawn();
    await starting;

    const ok = host.call('demo', 'pty.spawn', {shell: 'pwsh'});
    const sent = children[0].posted[0];
    assert.equal(sent.t, 'req');
    assert.equal(sent.method, 'pty.spawn');
    assert.deepEqual(sent.params, {shell: 'pwsh'});
    children[0].reply(sent.id, {pid: 42});
    assert.deepEqual(await ok, {pid: 42});

    const failing = host.call('demo', 'pty.spawn');
    children[0].fail(children[0].posted[1].id, '找不到 shell');
    await assert.rejects(failing, /找不到 shell/);
  });

  test('未启动就调用：明确说没启动，不静默排队', async () => {
    makePlugin('demo');
    const host = createHost();
    await assert.rejects(host.call('demo', 'pty.spawn'), /运行时未启动/);
  });

  test('调用超时后结算，迟到的应答被丢弃（不会 unhandled）', async () => {
    makePlugin('demo');
    const host = createHost({requestTimeoutMs: 20});
    const starting = host.start('demo');
    children[0].spawn();
    await starting;

    const pending = host.call('demo', 'pty.spawn');
    await assert.rejects(pending, /调用超时：pty\.spawn/);
    assert.doesNotThrow(() => children[0].reply('r1', {late: true}));
  });
});

describe('异常与回收', () => {
  test('子进程崩溃：在飞请求被拒、状态 crashed、事件带 stderr 尾部', async () => {
    makePlugin('demo');
    const host = createHost();
    const starting = host.start('demo');
    children[0].spawn();
    await starting;
    children[0].stderr.emit('data', 'Error: node-pty 加载失败\n');

    const pending = host.call('demo', 'pty.spawn');
    children[0].exit(3);
    await assert.rejects(pending, /已退出（code=3）/);
    const detail = host.status('demo');
    assert.equal(detail.status, 'crashed');
    assert.equal(detail.exit.code, 3);
    assert.deepEqual(events, [
      {pluginId: 'demo', kind: 'exit', code: 3, starting: false, stderrTail: ['Error: node-pty 加载失败']},
    ]);
    assert.equal(detail.diagnostics.at(-1), 'Error: node-pty 加载失败');
  });

  test('起来之前就退出（入口不存在）：start 直接失败，不留「运行中」假象', async () => {
    makePlugin('demo');
    const host = createHost();
    const starting = host.start('demo');
    children[0].exit(1);
    await assert.rejects(starting, /启动失败（退出码 1）/);
  });

  test('等不到 spawn：按启动超时收场并 kill', async () => {
    makePlugin('demo');
    const host = createHost({spawnTimeoutMs: 20});
    await assert.rejects(host.start('demo'), /启动超时（20ms）/);
    assert.equal(children[0].killed, true);
    assert.equal(host.status('demo').status, 'stopped');
  });

  test('主动 stop：结算在飞请求、kill 进程、exit 0 不算崩溃', async () => {
    makePlugin('demo');
    const host = createHost();
    const starting = host.start('demo');
    children[0].spawn();
    await starting;

    const pending = host.call('demo', 'pty.spawn');
    host.stop('demo');
    children[0].exit(0);
    await assert.rejects(pending, /运行时已停止/);
    assert.equal(children[0].killed, true);
    assert.deepEqual(events, []);
    assert.equal(host.status('demo').status, 'stopped');
  });

  test('进程数上限与按归属回收', async () => {
    makePlugin('a');
    makePlugin('b');
    const host = createHost({maxProcesses: 1});
    const first = host.start('a', 1);
    children[0].spawn();
    await first;
    await assert.rejects(host.start('b', 1), /进程数已达上限（1 个）/);

    // 别的渲染进程来收：不该带走 1 号名下的会话
    assert.deepEqual(host.stopAll(2), {stopped: 0});
    assert.equal(host.status('a').status, 'running');
    assert.deepEqual(host.stopAll(1), {stopped: 1});
    assert.equal(host.status('a').status, 'stopped');
  });
});

describe('诊断与 IPC', () => {
  test('诊断尾部按行切、单行截断、总量封顶', () => {
    const lines = [];
    appendLog(lines, 'a\r\nb\n\n');
    assert.deepEqual(lines, ['a', 'b']);
    appendLog(lines, `${'x'.repeat(500)}\n`);
    assert.equal(lines.at(-1).length, 401);
    for (let i = 0; i < 100; i += 1) appendLog(lines, `line-${i}`);
    assert.equal(lines.length, 40);
    assert.equal(lines.at(-1), 'line-99');
  });

  test('IPC：未授权来源被拒，退出事件推给渲染层', async () => {
    const pluginsRoot = path.join(root, 'plugins');
    fs.mkdirSync(pluginsRoot, {recursive: true});
    makePlugin('demo', {}, {}, pluginsRoot);

    const handlers = new Map();
    const sent = [];
    const runtime = registerPluginRuntime({
      ipcMain: {
        handle: (channel, fn) => handlers.set(channel, fn),
        removeHandler: channel => handlers.delete(channel),
      },
      utilityProcess: {
        fork: spec => {
          const child = new FakeChild(spec);
          children.push(child);
          return child;
        },
      },
      userDataDir: root,
      builtinPluginsRoot: null,
      getWindow: () => ({
        isDestroyed: () => false,
        webContents: {send: (channel, payload) => sent.push({channel, payload})},
      }),
      assertTrustedSender: event => event.sender.id === 1,
    });

    assert.deepEqual(await handlers.get('plugins:runtime-start')({sender: {id: 2}}, 'demo'), {
      ok: false,
      error: '来源未授权',
    });

    const starting = handlers.get('plugins:runtime-start')({sender: {id: 1}}, 'demo');
    children[0].spawn(77);
    assert.deepEqual(await starting, {ok: true, result: {status: 'running', pid: 77}});

    // runtime-call 的返回值必须整块挂在 result 下：早先摊平进信封，渲染层照 result.result 取就是 undefined
    const calling = handlers.get('plugins:runtime-call')({sender: {id: 1}}, {
      pluginId: 'demo',
      method: 'pty.spawn',
      params: {shell: 'cmd'},
    });
    const request = children[0].posted[children[0].posted.length - 1];
    children[0].reply(request.id, {sessionId: 'p1'});
    assert.deepEqual(await calling, {ok: true, result: {sessionId: 'p1'}});

    children[0].exit(9);
    assert.deepEqual(sent, [
      {channel: 'plugins:runtime-event', payload: {pluginId: 'demo', kind: 'exit', code: 9, starting: false, stderrTail: []}},
    ]);
    assert.equal(runtime.host.status('demo').status, 'crashed');

    runtime.close();
    assert.equal(handlers.size, 0);
  });

  test('child env 只挑白名单，LX_* 由宿主补齐', () => {
    const env = buildChildEnv('demo', 'C:\\plugins\\demo', {PATH: 'C:\\bin', SECRET_TOKEN: 'x', HOME: '/home/u'});
    assert.deepEqual(env, {
      PATH: 'C:\\bin',
      HOME: '/home/u',
      LX_PLUGIN_ID: 'demo',
      LX_PLUGIN_DIR: 'C:\\plugins\\demo',
      LX_PLUGIN_DEPS: path.join('C:\\plugins\\demo', 'deps', 'node_modules'),
    });
  });
});
