/**
 * Glide 编辑通道的 Electron 真机闸门（本批只做 gate 部分，交互/写入在 T05 扩展）。
 *
 * <p>本文件证明两件**只有真 Chromium 才成立**的事实：</p>
 * <ol>
 *   <li><b>G-Strip-XFO</b>：`session.webRequest.onHeadersReceived` 仅对本机 Glide 端口 +
 *       `resourceType==='subFrame'` 剥掉 `X-Frame-Options` 之后，嵌套 iframe 真的能加载
 *       编辑器根（`did-frame-finish-load` 命中 editor origin，frame 内可读 title 与 DOM 规模）；</li>
 *   <li><b>未波及</b>：其它端口（同样带 `X-Frame-Options: SAMEORIGIN` 的对照服务）仍然被拒，
 *       frame 内也没有 Node 能力。</li>
 * </ol>
 *
 * <p>为什么不用 jsdom：这条链路是「浏览器按响应头决定是否渲染跨源子帧」，纯 JS 环境里
 * 根本没有这个决策过程，跑绿也不能证明任何事。</p>
 *
 * <p>产物（日志、截图、Glide 日志）落在 `node_modules/.tmp/glide-phase2/`，
 * 默认结束时清空，`--keep` 保留。</p>
 */

const assert = require('node:assert/strict');
const fsp = require('node:fs/promises');
const fs = require('node:fs');
const http = require('node:http');
const net = require('node:net');
const path = require('node:path');
const {app, BrowserWindow} = require('electron');
const {GlideServiceManager, METADATA_FILE} = require('../electron/glide-service.cjs');
const {installGlideFrameHeaderPolicy, resolveHeaderFilter} = require('../electron/glide-frame-headers.cjs');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const SAMPLE_ROOT = path.join(FRONTEND_ROOT, 'samples', 'glide-react-sample');
const OUTPUT_DIR = path.join(FRONTEND_ROOT, 'node_modules', '.tmp', 'glide-phase2');
const keepArtifacts = process.argv.includes('--keep');
const gateOnly = process.argv.includes('--gate-only');

app.setPath('userData', path.join(OUTPUT_DIR, 'profile'));
app.on('window-all-closed', () => {});

/** @type {BrowserWindow|null} */
let window = null;
/** @type {GlideServiceManager|null} */
let manager = null;
/** @type {http.Server[]} */
const servers = [];

const deadline = setTimeout(() => {
  console.error('Glide 编辑通道闸门超时（180s）');
  app.exit(1);
}, 180000);

/** 轮询等待条件成立。 */
async function waitFor(predicate, description, attempts = 240, intervalMs = 100) {
  for (let attempt = 0; attempt < attempts; attempt += 1) {
    if (await predicate()) {
      return;
    }
    await new Promise((resolve) => setTimeout(resolve, intervalMs));
  }
  throw new Error(`未达到预期状态: ${description}`);
}

/**
 * 起一个本地 HTTP 服务并登记，结束时统一关闭。
 *
 * @param {(request: http.IncomingMessage, response: http.ServerResponse) => void} handler 请求处理。
 * @returns {Promise<{server: http.Server, port: number, origin: string}>} 服务与端口。
 */
function serve(handler) {
  const server = http.createServer(handler);
  servers.push(server);
  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const port = server.address().port;
      resolve({server, port, origin: `http://127.0.0.1:${port}`});
    });
  });
}

/**
 * 取当前没被监听的本地端口。
 *
 * @returns {Promise<number>} 端口号。
 */
async function freePort() {
  const server = net.createServer();
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const port = server.address().port;
  await new Promise((resolve) => server.close(resolve));
  return port;
}

/**
 * 解析任意 URL 的 origin（失败返回空串）。
 *
 * @param {string} url URL。
 * @returns {string} origin 或空串。
 */
function safeOrigin(url) {
  try {
    return new URL(url).origin;
  } catch {
    return '';
  }
}

/**
 * 在窗口的 frame 树里找一个 origin 匹配的 frame。
 *
 * @param {string} origin 目标 origin。
 * @returns {import('electron').WebFrameMain|null} 命中的 frame。
 */
function findFrame(origin) {
  let frames = [];
  try {
    frames = window.webContents.mainFrame.frames || [];
  } catch {
    frames = [];
  }
  for (const frame of frames) {
    let url = '';
    try {
      url = typeof frame.url === 'string' ? frame.url : '';
    } catch {
      url = '';
    }
    if (url && safeOrigin(url) === origin) {
      return frame;
    }
  }
  return null;
}

/**
 * 闸门主体。
 *
 * @returns {Promise<Record<string, unknown>>} 证据汇总。
 */
async function runGate() {
  await fsp.mkdir(OUTPUT_DIR, {recursive: true});
  assert.ok(fs.existsSync(path.join(FRONTEND_ROOT, 'build', 'glide', 'node_modules', '@srivarsank', 'glide', 'dist', 'cli.js')),
    '缺少 build/glide 运行时，请先执行 node scripts/build-glide-runtime.mjs');

  // ---- 1. 用户 dev server（Glide 会把它嵌进内层代理帧） ----
  const devServer = await serve((_request, response) => {
    response.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'});
    response.end('<!doctype html><html><head><title>sample dev server</title></head><body><h1>dev</h1></body></html>');
  });

  // ---- 2. 对照服务：同样发 X-Frame-Options: SAMEORIGIN，但不在 Glide 端口上 ----
  const otherServer = await serve((_request, response) => {
    response.writeHead(200, {
      'Content-Type': 'text/html; charset=utf-8',
      'X-Frame-Options': 'SAMEORIGIN',
    });
    response.end('<!doctype html><html><head><title>other</title></head><body>other</body></html>');
  });

  // ---- 3. Glide 服务（cwd = 真实样板工程根） ----
  manager = new GlideServiceManager({
    frontendRoot: FRONTEND_ROOT,
    isPackaged: false,
    resourcesPath: '',
    userDataDir: path.join(OUTPUT_DIR, 'userData'),
    log: (message) => console.log(message),
  });
  const started = await manager.start({workspaceRoot: SAMPLE_ROOT, targetPort: devServer.port});
  const editorOrigin = `http://127.0.0.1:${started.editorPort}`;
  console.log(`gate: glide ready pid=${started.pid} editor=${started.editorUrl} target=${started.targetPort} runtime=${started.runtimeSource}`);

  // 上游确实发 X-Frame-Options：这证明「iframe 能加载」是剥头的结果，而不是上游本来就没设。
  const upstreamResponse = await fetch(`${editorOrigin}/`, {signal: AbortSignal.timeout(5000)});
  const upstreamXfo = upstreamResponse.headers.get('x-frame-options');
  await upstreamResponse.body?.cancel?.().catch?.(() => {});
  console.log(`gate: 上游编辑器根 X-Frame-Options=${JSON.stringify(upstreamXfo)}（未剥前）`);
  assert.equal(String(upstreamXfo || '').toUpperCase(), 'SAMEORIGIN', '上游编辑器根必须带 X-Frame-Options: SAMEORIGIN');

  // ---- 4. 宿主窗口（offscreen，与阶段一同一写法） ----
  window = new BrowserWindow({
    width: 1440,
    height: 900,
    show: false,
    webPreferences: {
      nodeIntegration: false,
      contextIsolation: true,
      backgroundThrottling: false,
      offscreen: true,
    },
  });
  const failures = [];
  window.webContents.on('did-fail-load', (_event, errorCode, errorDescription, validatedURL, isMainFrame) => {
    failures.push({errorCode, errorDescription, validatedURL, isMainFrame});
  });
  // 只对本机 Glide 端口 + subFrame 剥头
  const policy = installGlideFrameHeaderPolicy(window.webContents.session);
  policy.allowPort(started.editorPort);

  // 宿主页面：编辑器帧 + 对照帧（不同端口）同页共存，一次加载即可对比。
  const hostServer = await serve((_request, response) => {
    response.writeHead(200, {'Content-Type': 'text/html; charset=utf-8'});
    response.end(`<!doctype html><html><head><meta charset="utf-8"><title>gate host</title></head><body>
      <iframe id="editor" src="${editorOrigin}/" style="width:1200px;height:760px;border:0"></iframe>
      <iframe id="other" src="${otherServer.origin}/" style="width:200px;height:100px;border:0"></iframe>
    </body></html>`);
  });

  await window.loadURL(`${hostServer.origin}/`);

  // ---- 5. 编辑器帧必须真的加载成功 ----
  await waitFor(() => Boolean(findFrame(editorOrigin)), '编辑器帧出现');
  const editorFrame = findFrame(editorOrigin);
  assert.ok(editorFrame, '编辑器帧必须存在');

  await waitFor(async () => {
    try {
      return Boolean(await editorFrame.executeJavaScript('document.readyState === "complete"'));
    } catch {
      return false;
    }
  }, '编辑器帧 document.readyState === complete', 300, 150);

  const title = await editorFrame.executeJavaScript('document.title');
  const elementCount = await editorFrame.executeJavaScript('document.querySelectorAll("*").length');
  const hasNode = await editorFrame.executeJavaScript('typeof require !== "undefined"');
  console.log(`gate: 编辑器帧 title=${JSON.stringify(title)} 元素数=${elementCount} require=${hasNode}`);
  assert.ok(elementCount > 200, `编辑器 DOM 规模异常（${elementCount}），可能没真正加载编辑器`);
  assert.equal(hasNode, false, '被嵌入页不得拥有 Node 能力');

  // ---- 6. 对照端口必须仍被拒（剥头未波及） ----
  await waitFor(
    () => failures.some((entry) => safeOrigin(entry.validatedURL) === otherServer.origin),
    '对照帧出现失败事件（证明其它端口仍被 X-Frame-Options 拦住）',
    200,
  );
  const otherFailure = failures.find((entry) => safeOrigin(entry.validatedURL) === otherServer.origin);
  console.log(`gate: 对照端口失败码=${otherFailure.errorCode} (${otherFailure.errorDescription})`);
  assert.equal(otherFailure.errorCode, -27, '对照端口的 X-Frame-Options 必须仍然生效（ERR_BLOCKED_BY_RESPONSE）');
  assert.equal(failures.some((entry) => safeOrigin(entry.validatedURL) === editorOrigin), false,
    '编辑器帧不应出现任何加载失败事件（-27 表示剥头没生效）');

  // 纯函数口径也在这里兜一道：非 subFrame / 非目标端口一律不剥。
  assert.equal(resolveHeaderFilter(`${editorOrigin}/`, 'subFrame', new Set([started.editorPort])), true);
  assert.equal(resolveHeaderFilter(`${editorOrigin}/`, 'mainFrame', new Set([started.editorPort])), false);
  assert.equal(resolveHeaderFilter(`${editorOrigin}/sw.js`, 'script', new Set([started.editorPort])), false);
  assert.equal(resolveHeaderFilter(`${otherServer.origin}/`, 'subFrame', new Set([started.editorPort])), false);
  assert.equal(resolveHeaderFilter('https://127.0.0.1:7811/', 'subFrame', new Set([7811])), false);

  await fsp.writeFile(path.join(OUTPUT_DIR, 'gate-editor.png'), (await window.webContents.capturePage()).toPNG());

  return {
    editorOrigin,
    editorPort: started.editorPort,
    targetPort: started.targetPort,
    runtimeSource: started.runtimeSource,
    title,
    elementCount,
    upstreamXfo,
    otherPort: otherServer.port,
  };
}

/**
 * 收尾：停服、校验副作用回收、清理产物。
 *
 * @returns {Promise<void>}
 */
async function cleanup() {
  const stopResult = manager ? await manager.stopAll() : [];
  for (const result of stopResult) {
    console.log(`gate: 停服 ${result.workspaceRoot} stopped=${result.stopped} writesUnconfirmed=${result.writesUnconfirmed} 残留tmp=${result.residualTempFiles.length}`);
  }
  assert.equal(fs.existsSync(path.join(SAMPLE_ROOT, METADATA_FILE)), false, '停止后 glide-components.json 必须已被回收');
  const leftovers = (await fsp.readdir(SAMPLE_ROOT)).filter((name) => /^\.glide-.*\.tmp$/.test(name));
  assert.deepEqual(leftovers, [], '样板工程根不应残留 .glide-*.tmp');
  if (window && !window.isDestroyed()) {
    window.destroy();
  }
  for (const server of servers) {
    server.close();
  }
  if (!keepArtifacts) {
    await fsp.rm(path.join(OUTPUT_DIR, 'profile'), {recursive: true, force: true}).catch(() => {});
  }
}

runGate()
  .then(async (evidence) => {
    await cleanup();
    clearTimeout(deadline);
    console.log('gate: XFO strip OK');
    console.log(`gate: 证据 ${JSON.stringify({...evidence, gateOnly})}`);
    if (keepArtifacts) {
      console.log(`gate: 产物保留在 ${OUTPUT_DIR}`);
    }
    app.exit(0);
  })
  .catch(async (error) => {
    console.error('gate: FAILED');
    console.error(error);
    try {
      await cleanup();
    } catch (cleanupError) {
      console.error('gate: 收尾也失败', cleanupError);
    }
    clearTimeout(deadline);
    app.exit(1);
  });
