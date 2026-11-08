/**
 * Glide 服务编排的纯函数与契约测试（无 Electron、无真实 spawn）。
 *
 * <p>覆盖设计任务 T03 要求的五项：布局解析两条路径、端口挑选、就绪判据（两条都要）、
 * 元数据回收、头过滤未波及断言。真机部分（两层 iframe）由 `tests/glideEditor.smoke.cjs` 负责。</p>
 *
 * 运行：`npx tsx --test tests/glideService.test.cjs`
 */

const assert = require('node:assert/strict');
const {EventEmitter} = require('node:events');
const fsp = require('node:fs/promises');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {PassThrough} = require('node:stream');
const test = require('node:test');

const {
  GlideServiceManager,
  resolveGlideLayout,
  resolveRuntimeCandidates,
  normalizeTargetPort,
  resolveTargetPortFromAddress,
  parseListeningPort,
  matchesReadyLine,
  pickEditorPort,
  createRingLog,
  resolveDrainDecision,
  hashWorkspace,
  assertWorkspaceRoot,
  scanResidualTempFiles,
  resolveWorkspaceRoot,
  normalizeProxyPath,
  EDITOR_PORT_MIN,
  EDITOR_PORT_MAX,
  SERVICE_STATES,
  ERROR_CODES,
  METADATA_FILE,
} = require('../electron/glide-service.cjs');
const {
  resolveHeaderFilter,
  stripFramingHeaders,
  stripFrameAncestors,
} = require('../electron/glide-frame-headers.cjs');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const TMP_ROOT = path.join(FRONTEND_ROOT, 'node_modules', '.tmp', 'glide-service-test');

/**
 * 建一个临时目录（每个用例独立，避免互相踩）。
 *
 * @param {string} name 目录名。
 * @returns {Promise<string>} 绝对路径。
 */
async function tempDir(name) {
  const dir = path.join(TMP_ROOT, name);
  await fsp.mkdir(dir, {recursive: true});
  return dir;
}

// ────────────────────────────── 布局解析 ──────────────────────────────

test('resolveGlideLayout: 开发态优先用 build/glide 产物', async () => {
  const root = await tempDir('layout-build');
  const packageRoot = path.join(root, 'build', 'glide', 'node_modules', '@srivarsank', 'glide');
  await fsp.mkdir(path.join(packageRoot, 'dist'), {recursive: true});
  await fsp.writeFile(path.join(packageRoot, 'dist', 'cli.js'), '// cli\n');
  await fsp.writeFile(path.join(packageRoot, 'package.json'), JSON.stringify({version: '1.1.2'}));

  const layout = resolveGlideLayout(root, false, '');
  assert.equal(layout.exists, true);
  assert.equal(layout.source, 'build');
  assert.equal(layout.packaged, false);
  assert.equal(layout.version, '1.1.2');
  assert.equal(layout.cliPath, path.join(packageRoot, 'dist', 'cli.js'));
});

test('resolveGlideLayout: 开发态 build 缺失时回退 vendor', async () => {
  const root = await tempDir('layout-vendor');
  const packageRoot = path.join(root, 'vendor', 'glide', 'node_modules', '@srivarsank', 'glide');
  await fsp.mkdir(path.join(packageRoot, 'dist'), {recursive: true});
  await fsp.writeFile(path.join(packageRoot, 'dist', 'cli.js'), '// cli\n');

  const layout = resolveGlideLayout(root, false, '');
  assert.equal(layout.source, 'vendor');
  assert.equal(layout.exists, true);
});

test('resolveGlideLayout: 打包态只认 resourcesPath/glide，缺失时 exists=false', async () => {
  const root = await tempDir('layout-packaged');
  const resources = path.join(root, 'resources');
  const missing = resolveGlideLayout(root, true, resources);
  assert.equal(missing.exists, false);
  assert.equal(missing.source, 'packaged');
  assert.equal(missing.cliPath, path.join(resources, 'glide', 'node_modules', '@srivarsank', 'glide', 'dist', 'cli.js'));

  const packageRoot = path.join(resources, 'glide', 'node_modules', '@srivarsank', 'glide');
  await fsp.mkdir(path.join(packageRoot, 'dist'), {recursive: true});
  await fsp.writeFile(path.join(packageRoot, 'dist', 'cli.js'), '// cli\n');
  const present = resolveGlideLayout(root, true, resources);
  assert.equal(present.exists, true);
  assert.equal(present.packaged, true);
});

test('resolveGlideLayout: 真实仓库里 build/glide 可解析（运行时已落盘时）', () => {
  const layout = resolveGlideLayout(FRONTEND_ROOT, false, '');
  if (!layout.exists) {
    // 未构建运行时的机器不判失败，只跳过；构建后必须命中 1.1.2。
    return;
  }
  assert.match(layout.cliPath, /dist[\\/]cli\.js$/);
  assert.equal(layout.version, '1.1.2');
});

// ────────────────────────────── 端口 ──────────────────────────────

test('normalizeTargetPort: 只接受 1024–65535 的整数', () => {
  assert.equal(normalizeTargetPort(5199), 5199);
  assert.equal(normalizeTargetPort('5199'), 5199);
  assert.equal(normalizeTargetPort(1024), 1024);
  assert.equal(normalizeTargetPort(65535), 65535);
  for (const bad of [0, 1, 1023, 65536, -1, 5199.5, 'abc', '', null, undefined, {}]) {
    assert.throws(() => normalizeTargetPort(bad), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  }
});

test('pickEditorPort: 跳过已占用，区间耗尽返回 0', () => {
  assert.equal(pickEditorPort(7800, 7899, new Set()), 7800);
  assert.equal(pickEditorPort(7800, 7899, new Set([7800, 7801])), 7802);
  assert.equal(pickEditorPort(7800, 7801, new Set([7800, 7801])), 0);
  const all = [];
  for (let port = EDITOR_PORT_MIN; port <= EDITOR_PORT_MAX; port += 1) {
    all.push(port);
  }
  assert.equal(pickEditorPort(EDITOR_PORT_MIN, EDITOR_PORT_MAX, new Set(all)), 0);
});

test('resolveTargetPortFromAddress: 端口必须来自地址且是回环', () => {
  assert.equal(resolveTargetPortFromAddress('http://localhost:5199/'), 5199);
  assert.equal(resolveTargetPortFromAddress('http://127.0.0.1:5199/app?x=1#y'), 5199);
  assert.equal(resolveTargetPortFromAddress('https://localhost:3000/'), 3000);
  assert.throws(() => resolveTargetPortFromAddress('http://localhost/'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => resolveTargetPortFromAddress('http://example.com:5199/'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => resolveTargetPortFromAddress('http://user:pw@localhost:5199/'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => resolveTargetPortFromAddress('not a url'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => resolveTargetPortFromAddress(''), (error) => error.code === ERROR_CODES.BAD_REQUEST);
});

// ────────────────────────────── 就绪判据 ──────────────────────────────

test('就绪判据一：日志行必须解析出本实例端口', () => {
  assert.equal(parseListeningPort('Visual design workspace server listening on ws://localhost:7811'), 7811);
  assert.equal(parseListeningPort('Listening on ws://127.0.0.1:7820'), 7820);
  assert.equal(parseListeningPort('server listening on ws://localhost'), 0);
  assert.equal(parseListeningPort('Component registry -> glide-components.json (3 buckets)'), null);
  assert.equal(parseListeningPort(''), null);

  assert.equal(matchesReadyLine('listening on ws://localhost:7811', 7811), true);
  assert.equal(matchesReadyLine('listening on ws://localhost:7811', 7812), false);
  // 无端口形态仍需 HTTP 探活做第二判据，这里只承认「命中」。
  assert.equal(matchesReadyLine('listening on ws://localhost', 7811), true);
  assert.equal(matchesReadyLine('unrelated line', 7811), false);
});

test('就绪判据二：probeHttp 只有 200 才算就绪', async () => {
  const {probeHttp} = require('../electron/glide-service.cjs');
  const http = require('node:http');
  const ok = http.createServer((_request, response) => {
    response.writeHead(200, {'Content-Type': 'text/html'});
    response.end('<html></html>');
  });
  const denied = http.createServer((_request, response) => {
    response.writeHead(500);
    response.end('boom');
  });
  await new Promise((resolve) => ok.listen(0, '127.0.0.1', resolve));
  await new Promise((resolve) => denied.listen(0, '127.0.0.1', resolve));
  try {
    assert.equal(await probeHttp(ok.address().port), true);
    assert.equal(await probeHttp(denied.address().port), false);
    assert.equal(await probeHttp(await freePortNumber()), false, '没人监听的端口必须返回 false');
  } finally {
    ok.close();
    denied.close();
  }
});

/**
 * 取一个当前空闲的本地端口。
 *
 * @returns {Promise<number>} 端口号。
 */
async function freePortNumber() {
  const net = require('node:net');
  const server = net.createServer();
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port;
  await new Promise((resolve) => server.close(resolve));
  return port;
}

test('停服排空判定：安静即 drained、超时即 force、其余 continue', () => {
  assert.equal(resolveDrainDecision({elapsedMs: 600, quietMs: 500}), 'drained');
  assert.equal(resolveDrainDecision({elapsedMs: 6000, quietMs: 10}), 'force');
  assert.equal(resolveDrainDecision({elapsedMs: 500, quietMs: 100}), 'continue');
  // 自定义窗口优先级：安静窗口先判 drained，即使总超时已到。
  assert.equal(resolveDrainDecision({elapsedMs: 9000, quietMs: 900, timeoutMs: 5000, quietWindowMs: 800}), 'drained');
});

test('环形日志：上限生效且清掉 ANSI 控制符', () => {
  const ring = createRingLog(3);
  ring.push('line-1');
  ring.push('\u001b[32mline-2\u001b[0m');
  ring.push('line-3\r');
  ring.push('line-4');
  assert.deepEqual(ring.all(), ['line-2', 'line-3', 'line-4']);
  assert.deepEqual(ring.tail(2), ['line-3', 'line-4']);
  assert.deepEqual(ring.tail(), ['line-2', 'line-3', 'line-4']);
  // 非字符串与空行不入队
  ring.push(undefined);
  ring.push('   ');
  assert.equal(ring.all().length, 3);
});

// ────────────────────────────── 帧头过滤 ──────────────────────────────

test('头过滤命中条件：仅 http + 回环 + 目标端口 + subFrame', () => {
  const ports = new Set([7811]);
  assert.equal(resolveHeaderFilter('http://127.0.0.1:7811/', 'subFrame', ports), true);
  assert.equal(resolveHeaderFilter('http://localhost:7811/index.html', 'subFrame', ports), true);
  assert.equal(resolveHeaderFilter('http://127.0.0.1:7812/', 'subFrame', ports), false, '其它端口不得剥');
  assert.equal(resolveHeaderFilter('http://127.0.0.1:7811/', 'mainFrame', ports), false, '主帧不得剥');
  assert.equal(resolveHeaderFilter('http://127.0.0.1:7811/main.js', 'script', ports), false, '子资源不得剥');
  assert.equal(resolveHeaderFilter('https://127.0.0.1:7811/', 'subFrame', ports), false, 'https 不得剥');
  assert.equal(resolveHeaderFilter('http://example.com:7811/', 'subFrame', ports), false, '远程站点不得剥');
  assert.equal(resolveHeaderFilter('http://127.0.0.1:7811/', 'subFrame', new Set()), false, '端口集合为空时不得剥');
  assert.equal(resolveHeaderFilter('', 'subFrame', ports), false);
});

test('stripFramingHeaders: 剥 XFO 与 CSP frame-ancestors，其它原样', () => {
  const input = {
    'X-Frame-Options': 'SAMEORIGIN',
    'Content-Security-Policy': "default-src 'self'; frame-ancestors 'none'; script-src 'unsafe-inline'",
    'Content-Type': 'text/html',
    'Cache-Control': 'no-store',
  };
  const output = stripFramingHeaders(input);
  assert.equal(output['X-Frame-Options'], undefined);
  assert.equal(output['Content-Security-Policy'], "default-src 'self'; script-src 'unsafe-inline'");
  assert.equal(output['Content-Type'], 'text/html');
  assert.equal(output['Cache-Control'], 'no-store');
  // 原对象不被修改
  assert.equal(input['X-Frame-Options'], 'SAMEORIGIN');
});

test('stripFramingHeaders: 大小写不敏感、数组形态、空 CSP 被丢弃', () => {
  const output = stripFramingHeaders({
    'x-frame-options': ['DENY'],
    'content-security-policy': ["frame-ancestors 'self'"],
    'X-Other': ['keep'],
  });
  assert.deepEqual(Object.keys(output), ['X-Other']);
  assert.deepEqual(output['X-Other'], ['keep']);
});

test('stripFrameAncestors: 只摘该指令，其余指令保留顺序', () => {
  assert.equal(stripFrameAncestors("frame-ancestors 'none'; default-src 'self'"), "default-src 'self'");
  assert.equal(stripFrameAncestors("frame-ancestors 'none'"), '');
  assert.equal(stripFrameAncestors("default-src 'self'"), "default-src 'self'");
});

// ────────────────────────────── 工作区与元数据 ──────────────────────────────

test('assertWorkspaceRoot: 目录通过并 realpath，文件/不存在一律 WORKSPACE_UNAVAILABLE', async () => {
  const dir = await tempDir('workspace-ok');
  const real = await assertWorkspaceRoot(dir);
  assert.equal(real, await fsp.realpath(dir));

  const file = path.join(dir, 'not-a-dir.txt');
  await fsp.writeFile(file, 'x');
  await assert.rejects(() => assertWorkspaceRoot(file), (error) => error.code === ERROR_CODES.WORKSPACE_UNAVAILABLE);
  await assert.rejects(() => assertWorkspaceRoot(path.join(dir, 'missing')), (error) => error.code === ERROR_CODES.WORKSPACE_UNAVAILABLE);
  await assert.rejects(() => assertWorkspaceRoot(''), (error) => error.code === ERROR_CODES.WORKSPACE_UNAVAILABLE);
});

test('scanResidualTempFiles: 只报 .glide-*.tmp', async () => {
  const dir = await tempDir('temp-scan');
  await fsp.writeFile(path.join(dir, '.glide-abc.tmp'), 'x');
  await fsp.writeFile(path.join(dir, '.glide-123-456.tmp'), 'x');
  await fsp.writeFile(path.join(dir, 'App.tsx'), 'x');
  await fsp.writeFile(path.join(dir, '.glide-abc.txt'), 'x');
  const found = await scanResidualTempFiles(dir);
  assert.deepEqual(found.sort(), ['.glide-123-456.tmp', '.glide-abc.tmp']);
});

test('hashWorkspace: 稳定 12 位十六进制', () => {
  const one = hashWorkspace('D:\\work\\sample');
  assert.equal(one, hashWorkspace('D:\\work\\sample'));
  assert.equal(one.length, 12);
  assert.match(one, /^[0-9a-f]{12}$/);
  assert.notEqual(one, hashWorkspace('D:\\work\\other'));
});

test('元数据回收契约：自己建的删、别人留的不动', async () => {
  const ownDir = await tempDir('metadata-own');
  const foreignDir = await tempDir('metadata-foreign');
  await fsp.writeFile(path.join(ownDir, METADATA_FILE), '{"buckets":[]}');
  await fsp.writeFile(path.join(foreignDir, METADATA_FILE), '{"buckets":[]}');

  const manager = new GlideServiceManager({frontendRoot: FRONTEND_ROOT, isPackaged: false, resourcesPath: '', userDataDir: path.join(ownDir, 'userData')});
  // 直接放合成实例：本用例只验回收语义，不真 spawn。
  manager.instances.set(ownDir, {workspaceRoot: ownDir, editorPort: 7800, targetPort: 5199, pid: 0, state: SERVICE_STATES.ready, alive: false, child: null, metadataPreexisted: false, logPath: '', ring: createRingLog(5), lastError: ''});
  manager.instances.set(foreignDir, {workspaceRoot: foreignDir, editorPort: 7801, targetPort: 5199, pid: 0, state: SERVICE_STATES.ready, alive: false, child: null, metadataPreexisted: true, logPath: '', ring: createRingLog(5), lastError: ''});

  const ownResult = await manager.stop(ownDir);
  assert.equal(ownResult.stopped, true);
  assert.equal(fs.existsSync(path.join(ownDir, METADATA_FILE)), false, '启动前不存在 ⇒ 停止后必须删除');

  const foreignResult = await manager.stop(foreignDir);
  assert.equal(foreignResult.stopped, true);
  assert.equal(fs.existsSync(path.join(foreignDir, METADATA_FILE)), true, '启动前已存在 ⇒ 停止后必须保留');
});

test('status(): 快照形状与渲染层契约一致', async () => {
  const dir = await tempDir('status-snapshot');
  const manager = new GlideServiceManager({frontendRoot: FRONTEND_ROOT, isPackaged: false, resourcesPath: '', userDataDir: path.join(dir, 'userData')});
  manager.instances.set(dir, {
    workspaceRoot: dir, editorPort: 7811, targetPort: 5199, pid: 4321, state: SERVICE_STATES.ready,
    alive: true, child: null, metadataPreexisted: false, logPath: 'x.log', ring: createRingLog(5), lastError: '',
    version: '1.1.2', runtimeSource: 'electron', startedAt: 1700000000000,
  });
  const [snapshot] = manager.status();
  assert.equal(snapshot.editorUrl, 'http://127.0.0.1:7811/');
  assert.equal(snapshot.state, 'ready');
  assert.equal(snapshot.version, '1.1.2');
  assert.equal(snapshot.runtimeSource, 'electron');
  assert.deepEqual(snapshot.logTail, []);
});

test('resolveWorkspaceRoot: 只认后端 hostDir，绝不接受渲染层传路径', async () => {
  const dir = await tempDir('workspace-resolve');
  const calls = [];
  const fetchImpl = async (url) => {
    calls.push(url);
    if (url.endsWith('/session/7')) {
      return {ok: true, json: async () => ({code: 1, data: {workspaceId: 42}})};
    }
    if (url.endsWith('/workspace/find/42')) {
      return {ok: true, json: async () => ({code: 1, data: {id: 42, hostDir: dir}})};
    }
    return {ok: false, json: async () => ({})};
  };
  const resolved = await resolveWorkspaceRoot({baseUrl: 'http://localhost:8088', sessionId: '7'}, fetchImpl);
  assert.equal(resolved.workspaceRoot, await fsp.realpath(dir));
  assert.equal(resolved.sessionId, '7');
  assert.deepEqual(calls, ['http://localhost:8088/session/7', 'http://localhost:8088/workspace/find/42']);

  // 非数字 sessionId 直接被挡
  await assert.rejects(
    () => resolveWorkspaceRoot({baseUrl: 'http://localhost:8088', sessionId: 'abc'}, fetchImpl),
    (error) => error.code === ERROR_CODES.BAD_REQUEST,
  );
  // 工作区没有宿主目录 ⇒ WORKSPACE_UNAVAILABLE，且不会 spawn
  const noHost = async (url) => {
    if (url.endsWith('/session/7')) {
      return {ok: true, json: async () => ({code: 1, data: {workspaceId: 42}})};
    }
    return {ok: true, json: async () => ({code: 1, data: {id: 42}})};
  };
  await assert.rejects(
    () => resolveWorkspaceRoot({baseUrl: 'http://localhost:8088', sessionId: '7'}, noHost),
    (error) => error.code === ERROR_CODES.WORKSPACE_UNAVAILABLE,
  );
  // 远程 baseUrl 一律拒绝
  await assert.rejects(
    () => resolveWorkspaceRoot({baseUrl: 'https://example.com:8088', sessionId: '7'}, fetchImpl),
    (error) => /远程服务|本机/.test(error.message) || error.code === ERROR_CODES.BAD_REQUEST,
  );
});

test('normalizeProxyPath: 只接受 /__glide_proxy__/ 相对路径', () => {
  assert.equal(normalizeProxyPath('/__glide_proxy__/settings/profile?tab=theme#colors'),
    '/__glide_proxy__/settings/profile?tab=theme#colors');
  assert.throws(() => normalizeProxyPath('http://localhost:5199/'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => normalizeProxyPath('//evil.example.com/x'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => normalizeProxyPath('/__glide_proxy__/@evil'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => normalizeProxyPath('/other/path'), (error) => error.code === ERROR_CODES.BAD_REQUEST);
  assert.throws(() => normalizeProxyPath(''), (error) => error.code === ERROR_CODES.BAD_REQUEST);
});

test('start(): 运行时缺失时明确报 RUNTIME_MISSING（不静默）', async () => {
  const dir = await tempDir('runtime-missing');
  const manager = new GlideServiceManager({frontendRoot: dir, isPackaged: false, resourcesPath: '', userDataDir: path.join(dir, 'userData')});
  await assert.rejects(
    () => manager.start({workspaceRoot: dir, targetPort: 5199}),
    (error) => error.code === ERROR_CODES.RUNTIME_MISSING && /浏览通道/.test(error.message),
  );
  assert.deepEqual(manager.status(), []);
});

test('start(): 端口与地址不一致直接被拒（避免代理打空）', async () => {
  const dir = await tempDir('port-mismatch');
  const manager = new GlideServiceManager({frontendRoot: FRONTEND_ROOT, isPackaged: false, resourcesPath: '', userDataDir: path.join(dir, 'userData')});
  await assert.rejects(
    () => manager.start({workspaceRoot: dir, targetPort: 5199, targetUrl: 'http://localhost:5200/'}),
    (error) => error.code === ERROR_CODES.BAD_REQUEST && /不一致/.test(error.message),
  );
});

test('stopAll(): 无实例时是空数组且不抛', async () => {
  const dir = await tempDir('stop-all-empty');
  const manager = new GlideServiceManager({frontendRoot: FRONTEND_ROOT, isPackaged: false, resourcesPath: '', userDataDir: path.join(dir, 'userData')});
  assert.deepEqual(await manager.stopAll(), []);
});

test('并发 start 被串行化（队列不互相踩端口）', async () => {
  const dir = await tempDir('serialize');
  const manager = new GlideServiceManager({frontendRoot: dir, isPackaged: false, resourcesPath: '', userDataDir: path.join(dir, 'userData')});
  const order = [];
  const first = manager.withLock(async () => {
    order.push('first-in');
    await new Promise((resolve) => setTimeout(resolve, 30));
    order.push('first-out');
    return 1;
  });
  const second = manager.withLock(async () => {
    order.push('second-in');
    return 2;
  });
  assert.deepEqual(await Promise.all([first, second]), [1, 2]);
  assert.deepEqual(order, ['first-in', 'first-out', 'second-in']);
});

// ──────────────────── 运行时回落（取消预探测，T06-A） ────────────────────

/**
 * 造一个可控的假 spawn：按 behaviors 顺序决定每次 spawn 的行为。
 *
 * <p>三种行为：`ready`（打印 listening 行）、`crash`（立刻报错并退出）、`silent`（什么都不发，
 * 用来触发就绪超时）。假进程的 pid 取一个一亿量级的值，避免 Windows 上 `taskkill` 误杀真实进程。</p>
 *
 * @param {Array<'ready'|'crash'|'silent'>} behaviors 每次 spawn 的行为。
 * @returns {{spawnImpl: Function, calls: Array<object>}} spawn 实现与调用记录。
 */
function createFakeRunner(behaviors) {
  const queue = [...behaviors];
  const calls = [];
  const spawnImpl = (command, args, options) => {
    const mode = queue.shift() || 'ready';
    calls.push({command, args, mode, env: options && options.env});
    const child = new EventEmitter();
    child.stdout = new PassThrough();
    child.stderr = new PassThrough();
    child.killed = false;
    child.pid = 1000000000 + calls.length;
    child.kill = () => {
      if (child.killed) {
        return;
      }
      child.killed = true;
      setImmediate(() => child.emit('exit', null, 'SIGTERM'));
    };
    setImmediate(() => {
      if (mode === 'ready') {
        const port = options && options.env ? options.env.PORT : '';
        child.stdout.write(`Glide editor listening on ws://localhost:${port}\n`);
      } else if (mode === 'crash') {
        child.emit('error', new Error('spawn ENOENT'));
        child.emit('exit', 1, null);
      }
    });
    return child;
  };
  return {spawnImpl, calls};
}

/**
 * 构造一个跑在真仓库前端根上的管理器（布局必须能解析到 build/glide 才走得到 spawn）。
 *
 * @param {string} workspaceRoot 工作区目录。
 * @param {object} extra 额外注入项。
 * @returns {object} 管理器。
 */
function createFallbackManager(workspaceRoot, extra) {
  return new GlideServiceManager({
    frontendRoot: FRONTEND_ROOT,
    isPackaged: false,
    resourcesPath: '',
    userDataDir: path.join(workspaceRoot, 'userData'),
    isPortOpenImpl: async () => false,
    probeHttpImpl: async () => true,
    ...extra,
  });
}

test('T06-A 回落：electron 启动即失败 → 自动改试 system-node，并把原因写进日志', async () => {
  const dir = await tempDir('runtime-fallback-crash');
  const runner = createFakeRunner(['crash', 'ready']);
  const logs = [];
  const manager = createFallbackManager(dir, {
    spawnImpl: runner.spawnImpl,
    readyTimeoutMs: 2000,
    log: (message) => logs.push(message),
  });
  const result = await manager.start({workspaceRoot: dir, targetPort: 5199});
  assert.equal(result.runtimeSource, 'system-node', 'electron 起不来时必须回落到系统 node');
  assert.equal(runner.calls.length, 2, '必须真的试了两个运行时');
  assert.equal(runner.calls[0].mode, 'crash');
  assert.equal(runner.calls[1].env.ELECTRON_RUN_AS_NODE, undefined, '系统 node 不该带 ELECTRON_RUN_AS_NODE');
  assert.ok(
    logs.some((line) => line.includes('electron') && line.includes('SPAWN_FAILED')),
    `日志必须写明回落原因，实际=${JSON.stringify(logs)}`,
  );
  assert.ok(
    logs.some((line) => line.includes('已回落到 system-node')),
    `日志必须给出回落结论，实际=${JSON.stringify(logs)}`,
  );
  await manager.stopAll();
});

test('T06-A 回落：electron 到点没有 listening 行（READY_TIMEOUT）同样回落', async () => {
  const dir = await tempDir('runtime-fallback-timeout');
  const runner = createFakeRunner(['silent', 'ready']);
  const manager = createFallbackManager(dir, {spawnImpl: runner.spawnImpl, readyTimeoutMs: 800});
  const result = await manager.start({workspaceRoot: dir, targetPort: 5199});
  assert.equal(result.runtimeSource, 'system-node');
  assert.equal(runner.calls.length, 2);
  await manager.stopAll();
});

test('T06-A 回落：两个运行时都起不来 → RUNTIME_MISSING，消息里带两边证据（不静默）', async () => {
  const dir = await tempDir('runtime-fallback-both-fail');
  const runner = createFakeRunner(['crash', 'crash']);
  const manager = createFallbackManager(dir, {spawnImpl: runner.spawnImpl, readyTimeoutMs: 1500});
  await assert.rejects(
    () => manager.start({workspaceRoot: dir, targetPort: 5199}),
    (error) => {
      assert.equal(error.code, ERROR_CODES.RUNTIME_MISSING);
      assert.match(error.message, /electron/);
      assert.match(error.message, /system-node/);
      assert.match(error.message, /浏览通道/);
      return true;
    },
  );
  assert.deepEqual(manager.status(), [], '全部失败时不得留下实例');
});

test('T06-A 首选运行时成功时不再试第二个（不做多余 spawn）', async () => {
  const dir = await tempDir('runtime-first-ok');
  const runner = createFakeRunner(['ready']);
  const manager = createFallbackManager(dir, {spawnImpl: runner.spawnImpl});
  const result = await manager.start({workspaceRoot: dir, targetPort: 5199});
  assert.equal(result.runtimeSource, 'electron', '首选 electron 成功时必须如实记录 electron');
  assert.equal(runner.calls.length, 1, '成功就不该再起第二个进程');
  assert.equal(runner.calls[0].env.ELECTRON_RUN_AS_NODE, '1', 'electron 候选必须带 ELECTRON_RUN_AS_NODE=1');
  await manager.stopAll();
});

test('resolveRuntimeCandidates: electron 优先，系统 node 兜底', () => {
  const candidates = resolveRuntimeCandidates('C:/fake/electron.exe');
  assert.deepEqual(candidates.map((item) => item.source), ['electron', 'system-node']);
  assert.deepEqual(candidates[0].envPatch, {ELECTRON_RUN_AS_NODE: '1'});
  assert.deepEqual(candidates[1].envPatch, {});
  assert.equal(candidates[0].command, 'C:/fake/electron.exe');
});

test('resolveRuntimeOrder: 上次跑通的运行时排在候选最前', async () => {
  const dir = await tempDir('runtime-order');
  const manager = createFallbackManager(dir, {});
  assert.deepEqual(manager.resolveRuntimeOrder().map((item) => item.source), ['electron', 'system-node']);
  manager.runtime = {source: 'system-node'};
  assert.deepEqual(manager.resolveRuntimeOrder().map((item) => item.source), ['system-node', 'electron']);
});

test('isRuntimeFallbackError: 只有「起不来」类错误才允许换运行时', () => {
  const {isRuntimeFallbackError} = require('../electron/glide-service.cjs');
  assert.equal(isRuntimeFallbackError({code: ERROR_CODES.SPAWN_FAILED}), true);
  assert.equal(isRuntimeFallbackError({code: ERROR_CODES.READY_TIMEOUT}), true);
  assert.equal(isRuntimeFallbackError({code: ERROR_CODES.PORT_EXHAUSTED}), false);
  assert.equal(isRuntimeFallbackError({code: ERROR_CODES.WORKSPACE_UNAVAILABLE}), false);
  assert.equal(isRuntimeFallbackError(null), false);
});

// 清理临时目录（保留最近一次失败现场的成本太高，这里直接清）
test.after(async () => {
  await fsp.rm(TMP_ROOT, {recursive: true, force: true}).catch(() => {});
});
