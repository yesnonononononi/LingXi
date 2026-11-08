/**
 * 阶段二端到端验收的 Electron 驱动（由 `scripts/verify-glide-phase2.mjs` 拉起）。
 *
 * <p><b>为什么不直接在 node 里做</b>：这条链路的判定点几乎全是「真 Chromium 的决定」——
 * 跨源子帧是否被响应头拒绝、编辑器里那层 iframe 能不能加载、`data-gl-source` 有没有真的
 * 进入页面、写入是不是真落盘。jsdom 里这些全都不存在，跑绿什么也证明不了。</p>
 *
 * <p><b>为什么要挂真实面板</b>：本驱动用 vite 把**真实**的 `FilePreviewPanel` +
 * `useProjectPagePreview`（内含阶段二编辑通道）打成宿主页，配**真实** preload +
 * **真实** `registerGlideService`，从面板按钮进编辑通道。因此这里跑的不是「模拟 UI」，
 * 而是用户点的那条路径（差别只在于宿主页是简化版 `App.vue` 而不是完整 ChatView）。</p>
 *
 * <p>用法（由验收脚本调用，一般不需要手动跑）：</p>
 * <pre>
 *   electron tests/glidePhase2.driver.cjs --sections=1,2,3,4,5,6 \
 *     --backend=http://127.0.0.1:8123 --sample=D:\...\samples\glide-react-sample \
 *     --output=D:\...\node_modules\.tmp\glide-phase2 --port=5199
 * </pre>
 *
 * <p>产物：`result.json`（逐项结论）、`driver.log`（逐步进度）、`artifacts/*.png`、
 * `profile/`（Electron userData）、`userData/`（Glide 服务日志）。是否清理由调用方决定。</p>
 */
const assert = require('node:assert/strict');
const fsp = require('node:fs/promises');
const fs = require('node:fs');
const net = require('node:net');
const path = require('node:path');
const {app, BrowserWindow, ipcMain, shell} = require('electron');
const {registerGlideService, GLIDE_CHANNELS} = require('../electron/glide-service.cjs');
const {registerProjectPagePreview} = require('../electron/project-page-preview.cjs');
const {registerFilePreview} = require('../electron/file-preview.cjs');

const FRONTEND_ROOT = path.resolve(__dirname, '..');

/**
 * 解析 `--name=value` 形式的参数。
 *
 * @param {string} name 参数名（不含 `--`）。
 * @param {string} fallback 缺省值。
 * @returns {string} 参数值。
 */
function arg(name, fallback) {
  const prefix = `--${name}=`;
  const hit = process.argv.find((item) => item.startsWith(prefix));
  return hit ? hit.slice(prefix.length) : fallback;
}

const OUTPUT_DIR = arg('output', path.join(FRONTEND_ROOT, 'node_modules', '.tmp', 'glide-phase2'));
const ARTIFACT_DIR = path.join(OUTPUT_DIR, 'artifacts');
const BACKEND = arg('backend', 'http://127.0.0.1:8099');
const SAMPLE_ROOT = arg('sample', path.join(FRONTEND_ROOT, 'samples', 'glide-react-sample'));
const DEV_PORT = Number(arg('port', '5199'));
const SECTIONS = arg('sections', '1,2,3,4,5,6')
  .split(',')
  .map((item) => Number(item.trim()))
  .filter((item) => Number.isInteger(item) && item >= 1 && item <= 6);
/** 额外步骤：无源码映射时的「拒绝写入」正向断言（T06-B，跑在不装插件的 dev server 上）。 */
const NO_SOURCE_STEP = arg('nosource', '0') === '1';
/** 额外步骤：强制 prefill 失败，验 fail-soft 的界面表现（T06-D）。 */
const PREFILL_FAIL_STEP = arg('prefill-fail', '0') === '1';
const PROXY_PATH = '/__glide_proxy__/notes?tab=theme#section';
/** 浏览通道打开的深层地址：编辑通道的预填必须原样带上 path/search/hash（验收 4）。 */
const DEEP_ADDRESS = `http://localhost:5199/notes?tab=theme#section`;
const EDITED_TEXT = '点我加一 · 已改';
const EDITED_RADIUS = '16px';

app.setPath('userData', path.join(OUTPUT_DIR, 'profile'));
app.on('window-all-closed', () => {});

/** 结果收集：section → {ok, detail}。 */
const results = {};
/** 验收脚本据此断言磁盘与端口。 */
const evidence = {
  editedText: EDITED_TEXT,
  editedRadius: EDITED_RADIUS,
  proxyPath: PROXY_PATH,
  backend: BACKEND,
  devPort: DEV_PORT,
};

/** @type {BrowserWindow|null} */
let window = null;
/** @type {ReturnType<typeof registerGlideService>|null} */
let glideRegistration = null;
/** @type {Array<() => void>} */
const closers = [];

const deadline = setTimeout(() => {
  note('phase2 driver: 总超时（300s），按失败退出');
  process.exit(1);
}, 300000);

/**
 * 打印一行进度。
 *
 * <p>⚠️ 必须同时写文件：Windows 上 stdout 被重定向到文件时是块缓冲的，
 * 只靠 console.log 在「进程卡住」时看不到任何上下文（踩过一次）。</p>
 *
 * @param {string} message 内容。
 */
function note(message) {
  const line = `[${new Date().toISOString()}] ${message}`;
  console.log(message);
  try {
    fs.appendFileSync(path.join(OUTPUT_DIR, 'driver.log'), `${line}\n`);
  } catch {
    /* 输出目录不可写时只走 stdout */
  }
}

/**
 * 等待若干毫秒。
 *
 * @param {number} ms 毫秒。
 * @returns {Promise<void>} 完成。
 */
const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * 轮询直到条件成立。
 *
 * @param {() => Promise<boolean>|boolean} predicate 条件。
 * @param {string} description 失败时的说明。
 * @param {number} timeoutMs 超时。
 * @returns {Promise<void>} 条件成立。
 */
async function waitFor(predicate, description, timeoutMs = 30000) {
  const started = Date.now();
  let lastError = '';
  while (Date.now() - started < timeoutMs) {
    try {
      if (await predicate()) {
        return;
      }
      lastError = '';
    } catch (error) {
      lastError = error && error.message ? error.message : String(error);
    }
    await sleep(120);
  }
  throw new Error(`等待超时(${timeoutMs}ms): ${description}${lastError ? ` — ${lastError}` : ''}`);
}

/**
 * 宿主页里执行一段脚本。
 *
 * @param {string} script 脚本。
 * @returns {Promise<any>} 结果。
 */
function host(script) {
  return window.webContents.executeJavaScript(script, true);
}

/**
 * 解析 origin（失败返回空串）。
 *
 * @param {string} url URL。
 * @returns {string} origin。
 */
function safeOrigin(url) {
  try {
    return new URL(url).origin;
  } catch {
    return '';
  }
}

/**
 * 取主 frame 的直接子 frame 列表。
 *
 * @returns {import('electron').WebFrameMain[]} 子 frame。
 */
function childFrames() {
  try {
    return window.webContents.mainFrame.frames || [];
  } catch {
    return [];
  }
}

/**
 * 按 origin 找直接子 frame（编辑器帧）。
 *
 * @param {string} origin 目标 origin。
 * @returns {import('electron').WebFrameMain|null} 命中的 frame。
 */
function frameByOrigin(origin) {
  for (const frame of childFrames()) {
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
 * 找编辑器里的内层代理帧（编辑器帧的子 frame，url 带 `__glide_proxy__`）。
 *
 * @param {import('electron').WebFrameMain|null} editorFrame 编辑器帧。
 * @returns {import('electron').WebFrameMain|null} 内层 frame。
 */
function innerFrameOf(editorFrame) {
  if (!editorFrame) {
    return null;
  }
  let children = [];
  try {
    children = editorFrame.frames || [];
  } catch {
    children = [];
  }
  for (const frame of children) {
    let url = '';
    try {
      url = typeof frame.url === 'string' ? frame.url : '';
    } catch {
      url = '';
    }
    if (url.includes('__glide_proxy__')) {
      return frame;
    }
  }
  return null;
}

/**
 * 端口是否仍在监听（TCP 连接能否建立）。
 *
 * @param {number} port 端口。
 * @param {number} timeoutMs 连接超时。
 * @returns {Promise<boolean>} 有监听为 true。
 */
function portListening(port, timeoutMs = 700) {
  return new Promise((resolve) => {
    const socket = new net.Socket();
    let settled = false;
    const done = (value) => {
      if (settled) {
        return;
      }
      settled = true;
      socket.destroy();
      resolve(value);
    };
    socket.setTimeout(timeoutMs);
    socket.once('connect', () => done(true));
    socket.once('timeout', () => done(false));
    socket.once('error', () => done(false));
    socket.connect(port, '127.0.0.1');
  });
}

/**
 * 截图落到 artifacts。
 *
 * @param {string} name 文件名（不含扩展名）。
 * @returns {Promise<string>} 落盘路径。
 */
async function shoot(name) {
  await fsp.mkdir(ARTIFACT_DIR, {recursive: true});
  const target = path.join(ARTIFACT_DIR, `${name}.png`);
  const image = await window.webContents.capturePage();
  await fsp.writeFile(target, image.toPNG());
  return target;
}

/**
 * 读样板工程源码（驱动用它判断写入是否落地；最终判定在验收脚本里独立再做一遍）。
 *
 * @param {string} file 相对样板工程根的路径。
 * @returns {Promise<string>} 文件内容（不存在为空串）。
 */
async function readSample(file) {
  try {
    return await fsp.readFile(path.join(SAMPLE_ROOT, file), 'utf8');
  } catch {
    return '';
  }
}
/**
 * 构造宿主页（真实面板 + 真实 composable），并用 vite 打出来。
 *
 * @returns {Promise<string>} 入口 index.html 路径。
 */
async function buildHostApp() {
  const output = path.join(OUTPUT_DIR, 'host');
  await fsp.mkdir(output, {recursive: true});
  const source = `<script setup lang="ts">
import {provide, ref} from 'vue';
import FilePreviewPanel from '../../../../src/components/chat/FilePreviewPanel.vue';
import {useFilePreview} from '../../../../src/composables/useFilePreview';
import {useProjectPagePreview} from '../../../../src/composables/useProjectPagePreview';
import {t} from '../../../../src/i18n';
import {PROJECT_PAGE_PREVIEW_KEY} from '../../../../src/types/projectPagePreview';
import type {PreviewPanelMode} from '../../../../src/types/projectPagePreview';

const file = useFilePreview();
const page = useProjectPagePreview();
// 唯一真源必须 provide 给面板，否则面板会自建兜底实例（两份真相，断言全部落空）。
provide(PROJECT_PAGE_PREVIEW_KEY, page);
// 会话上下文：编辑通道要靠它让主进程解析工作区（这里固定用 1 号会话）。
page.setSessionContext(() => '1');
const mode = ref<PreviewPanelMode>('page');
page.open.value = true;
window.__phase2 = {
  page,
  file,
  mode,
  labels: {
    maximize: t('filePreview.maximize'),
    closePreview: t('filePreview.closePreview'),
  },
};
</script>
<template>
  <main style="display:flex;height:100vh;margin:0">
    <section style="flex:1;min-width:0;padding:24px">LX phase2 host</section>
    <FilePreviewPanel
      v-show="true"
      :tabs="file.fileTabs.value"
      :activeId="file.activeFileId.value"
      :isDark="false"
      :mode="mode"
      @update:mode="mode = $event"
      @activate="file.activeFileId.value = $event"
      @closeTab="file.closeFileTab"
      @close="() => page.close()"
      @refresh="file.refreshFile"
      @open="() => file.runFileAction('open')"
      @reveal="() => file.runFileAction('reveal')"
    />
  </main>
</template>`;
  await fsp.writeFile(path.join(output, 'App.vue'), source);
  await fsp.writeFile(
    path.join(output, 'entry.js'),
    "import { createApp } from 'vue'; import App from './App.vue'; createApp(App).mount('#app');",
  );
  await fsp.writeFile(
    path.join(output, 'index.html'),
    `<!doctype html><html><head><meta charset="utf-8"><title>phase2 host</title></head>
     <body style="margin:0"><div id="app"></div>
     <script>localStorage.setItem('lingxi_api_base_url', ${JSON.stringify(BACKEND)});</script>
     <script type="module" src="./entry.js"></script></body></html>`,
  );
  const {build} = await import('vite');
  const {default: vue} = await import('@vitejs/plugin-vue');
  await build({
    configFile: false,
    root: output,
    base: './',
    plugins: [vue()],
    logLevel: 'error',
    build: {outDir: path.join(output, 'dist'), emptyOutDir: true},
  });
  return path.join(output, 'dist', 'index.html');
}

/**
 * 在面板里输入地址并点「打开」（浏览通道）。
 *
 * @returns {Promise<void>} 完成。
 */
async function openBrowseChannel() {
  await waitFor(() => host(`!!document.querySelector('.address-input')`), '地址输入框出现');
  const typed = await host(`(() => {
    const input = document.querySelector('.address-input');
    input.value = ${JSON.stringify(DEEP_ADDRESS)};
    input.dispatchEvent(new Event('input', {bubbles: true}));
    const button = document.querySelector('.address-bar').querySelector('button.primary');
    button.click();
    return {
      inputValue: input.value,
      stateValue: window.__phase2.page.addressInput.value,
      disabled: button.disabled,
      hasForm: !!input.form
    };
  })()`);
  note(`driver: 浏览通道已提交 ${JSON.stringify(typed)}`);
  assert.equal(typed.stateValue, DEEP_ADDRESS, '地址必须写进唯一真源（不是组件自建实例）');
  await waitFor(
    async () => (await host(`window.__phase2.page.loadState.value`)) === 'loaded',
    '浏览通道收到页面加载事件',
    20000,
  ).catch(async (error) => {
    const state = await host(`({
      loadState: window.__phase2.page.loadState.value,
      address: window.__phase2.page.committedUrl.value,
      addressError: window.__phase2.page.addressError.value,
      diagnose: window.__phase2.page.diagnoseText.value
    })`);
    throw new Error(`${error.message} — 状态=${JSON.stringify(state)}`);
  });
}

/**
 * 点面板上的「编辑」通道按钮，等编辑器帧 + 内层项目帧都就绪。
 *
 * @param {{requireSource?: boolean, allowFallback?: boolean}} [options]
 *   `requireSource`：是否要求内层页面带 `data-gl-source`（无源码标记场景要关掉）；
 *   `allowFallback`：预填没生效时驱动是否自己调一次 `loadApp` 兜底
 *   （验 fail-soft 时必须关掉，否则会把要验的失败分支掩盖掉）。
 * @returns {Promise<{editorOrigin: string, editorFrame: any, innerFrame: any}>} 两层 frame。
 */
async function enterEditChannel(options = {}) {
  const requireSource = options.requireSource !== false;
  const allowFallback = options.allowFallback !== false;
  await waitFor(() => host(`!!document.querySelector('.channel-edit')`), '通道切换按钮出现');
  note('driver: 点击「编辑」通道');
  await host(`(() => { document.querySelector('.channel-edit').click(); return true; })()`);
  await waitFor(
    async () => (await host(`window.__phase2.page.glide.editorUrl.value`)) !== '',
    '编辑服务启动并给出编辑器地址',
    120000,
  );
  const editorUrl = await host(`window.__phase2.page.glide.editorUrl.value`);
  const editorPortValue = Number(await host(`window.__phase2.page.glide.editorPort.value`));
  if (editorPortValue > 0) {
    evidence.editorPort = editorPortValue;
  }
  note(`driver: 编辑服务就绪 ${editorUrl}`);
  const editorOrigin = safeOrigin(editorUrl);
  assert.ok(editorOrigin, '编辑器地址必须是合法 URL');
  await waitFor(() => Boolean(frameByOrigin(editorOrigin)), '编辑器 iframe 出现在 frame 树里', 60000);
  note('driver: 编辑器帧已出现，等待 readyState');
  const editorFrame = frameByOrigin(editorOrigin);
  assert.ok(editorFrame, '编辑器帧必须存在');
  await waitFor(
    async () => {
      try {
        return Boolean(
          await editorFrame.executeJavaScript(
            'document.readyState === "complete" && typeof loadApp === "function"',
            false,
          ),
        );
      } catch {
        return false;
      }
    },
    '编辑器页面就绪（loadApp 钩子可用）',
    60000,
  );
  note('driver: 编辑器页面就绪，等待预填');
  // 预填由主进程走 `#app-url` + `loadApp(相对代理路径)`，失败是 fail-soft。
  if (allowFallback) {
    await waitFor(
      async () => (await host(`window.__phase2.page.glide.prefillApplied.value`)) === true,
      '主进程预填生效',
      30000,
    ).catch(() => note('driver: 预填未生效（fail-soft），改由驱动调用同一个钩子'));
    if (!innerFrameOf(editorFrame)) {
      const invoked = await Promise.race([
        editorFrame
          .executeJavaScript(
            `(() => { if (typeof loadApp === 'function') { loadApp(${JSON.stringify(PROXY_PATH)}); return 'called'; } return 'no-hook'; })()`,
            false,
          )
          .catch((error) => `error: ${error && error.message}`),
        sleep(8000).then(() => 'exec-timeout'),
      ]);
      note(`driver: loadApp 调用结果 ${JSON.stringify(invoked)}`);
    }
  } else {
    // 不兜底：只等 fail-soft 状态落到界面（applied=false 且已经有手工粘贴提示）。
    await waitFor(
      async () => {
        const state = await host(`({
          applied: window.__phase2.page.glide.prefillApplied.value,
          hint: window.__phase2.page.glide.prefillHint.value
        })`);
        return state.applied === false && String(state.hint || '') !== '';
      },
      '预填失败状态落到界面（applied=false + 手工粘贴提示）',
      30000,
    );
    note('driver: 预填失败已被观察（驱动不兜底，留给断言步骤）');
  }
  const frameWaitStarted = Date.now();
  if (allowFallback) {
    await waitFor(
      () => {
        const found = Boolean(innerFrameOf(editorFrame));
        if (!found && Date.now() - frameWaitStarted > 5000 && Date.now() - frameWaitStarted < 5200) {
          let urls = [];
          try {
            urls = (editorFrame.frames || []).map((item) => String(item.url));
          } catch {
            urls = [];
          }
          note(`driver: 内层帧仍未出现，编辑器子帧=${JSON.stringify(urls)}`);
        }
        return found;
      },
      '内层项目页面 frame 出现',
      45000,
    );
  }
  const innerFrame = innerFrameOf(editorFrame);
  if (allowFallback) {
    assert.ok(innerFrame, '内层项目页面帧必须存在');
    note(`driver: 两层 frame 就绪（内层 ${innerFrame.url}）`);
  }
  if (requireSource) {
    await waitFor(
      async () => {
        try {
          return Boolean(
            await innerFrame.executeJavaScript(
              'document.readyState === "complete" && !!document.querySelector("[data-gl-source]")',
              false,
            ),
          );
        } catch {
          return false;
        }
      },
      '内层页面加载完成且带 data-gl-source（源码标记插件生效）',
      45000,
    );
  }
  await ensureLiveWriteMode(editorFrame);
  if (allowFallback) {
    await waitFor(
      async () => (await host(`window.__phase2.page.glide.phase.value`)) === 'editing',
      '内层加载完成必须进入 editing，不能停在 editorReady',
      15000,
    );
  }
  return {editorOrigin, editorFrame, innerFrame};
}

/**
 * 在内层页面里真实选中一个带 data-gl-source 的元素（Ctrl 深选，锁定按钮自身）。
 *
 * @param {any} innerFrame 内层 frame。
 * @param {string} selector 目标选择器。
 * @returns {Promise<Record<string, unknown>>} 选择结果。
 */
async function selectElement(innerFrame, selector) {
  const picked = await innerFrame.executeJavaScript(
    `(() => {
      const el = document.querySelector(${JSON.stringify(selector)});
      if (!el) return {ok: false, reason: 'not-found'};
      el.scrollIntoView({block: 'center'});
      const rect = el.getBoundingClientRect();
      const opts = {
        clientX: rect.left + rect.width / 2,
        clientY: rect.top + rect.height / 2,
        bubbles: true, cancelable: true, view: window,
        pointerId: 1, pointerType: 'mouse', isPrimary: true, button: 0, buttons: 1,
        ctrlKey: true
      };
      el.dispatchEvent(new PointerEvent('pointerdown', opts));
      const selected = document.querySelector('[data-glide-selected]');
      return {
        ok: Boolean(selected),
        tag: selected ? selected.tagName.toLowerCase() : '',
        source: selected ? (selected.getAttribute('data-gl-source') || '') : '',
        rect: {x: rect.left, y: rect.top, width: rect.width, height: rect.height}
      };
    })()`,
    false,
  );
  assert.equal(picked.ok, true, `元素 ${selector} 必须被选中（data-glide-selected 出现）`);
  assert.ok(picked.source, '选中元素必须带 data-gl-source');
  // 断言按后缀匹配：实测 data-gl-source 是**绝对路径**，写死盘符会在别的机器上炸。
  assert.match(String(picked.source), /src\/App\.tsx/, 'data-gl-source 应指向 src/App.tsx');
  note(`driver: 已选中 <${picked.tag}> source=${picked.source}`);
  return picked;
}

/**
 * 分区 1：浏览通道下页面可点击 / 可滚动 / 可路由跳转。
 *
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section1() {
  const frame = childFrames().find((item) => safeOrigin(item.url) === `http://localhost:${DEV_PORT}`);
  assert.ok(frame, '浏览通道必须加载出用户 dev server 的帧');
  const opened = await frame.executeJavaScript(
    '({path: location.pathname, search: location.search, hash: location.hash})',
    false,
  );
  assert.equal(opened.path, '/notes', '浏览通道必须真的加载到深层路径');
  assert.equal(opened.search, '?tab=theme', '浏览通道必须保留 query');
  // 页面加载事件不等于应用已挂载：必须等到 React 真的渲染出计数器再操作。
  await waitFor(
    async () => {
      try {
        return Boolean(
          await frame.executeJavaScript(
            `!!document.querySelector('[data-testid="click-count"]') && !!document.querySelector('.primary-button')`,
            false,
          ),
        );
      } catch {
        return false;
      }
    },
    '样板应用挂载出计数器与按钮',
    20000,
  ).catch(async (error) => {
    const snapshot = await frame.executeJavaScript(
      `({title: document.title, body: (document.body ? document.body.innerText : '').slice(0, 200), scripts: document.scripts.length})`,
      false,
    );
    throw new Error(`${error.message} — 页面快照=${JSON.stringify(snapshot)}`);
  });
  const before = await frame.executeJavaScript(
    `(() => {
      window.__phase2Clicks = 0;
      document.addEventListener('click', () => { window.__phase2Clicks += 1; }, true);
      return document.querySelector('[data-testid="click-count"]').textContent;
    })()`,
    false,
  );
  await frame.executeJavaScript(`document.querySelector('.primary-button').click()`, false);
  await waitFor(
    async () =>
      (await frame.executeJavaScript(
        `document.querySelector('[data-testid="click-count"]').textContent`,
        false,
      )) !== before,
    '点击按钮后计数变化（页面真的可交互）',
    12000,
  ).catch(async (error) => {
    const snapshot = await frame.executeJavaScript(
      `({counter: (document.querySelector('[data-testid="click-count"]') || {}).textContent, url: location.href, clicks: window.__phase2Clicks, hasFocus: document.hasFocus(), visibility: document.visibilityState})`,
      false,
    );
    throw new Error(`${error.message} — ${JSON.stringify(snapshot)}`);
  });
  const after = await frame.executeJavaScript(
    `document.querySelector('[data-testid="click-count"]').textContent`,
    false,
  );
  // 内容在完整面板高度下可能刚好放得下：把 iframe 视口压到 340px（等价于用户把窗口拉小）再滚，
  // 这样「可滚动」证明的是内容真的溢出，而不是伪造一个 scrollY。
  const overflow = await frame.executeJavaScript(
    `(() => Math.round(document.documentElement.scrollHeight - window.innerHeight))()`,
    false,
  );
  if (overflow <= 0) {
    await host(`(() => {
      const frameEl = document.querySelector('.page-frame');
      if (frameEl) frameEl.style.height = '340px';
      return true;
    })()`);
    await sleep(400);
  }
  const scrolled = await frame.executeJavaScript(
    `(() => { window.scrollTo(0, 220); return Math.round(window.scrollY); })()`,
    false,
  );
  assert.ok(scrolled > 0, `页面必须可滚动（scrollY=${scrolled}, 溢出=${overflow}px）`);
  await frame.executeJavaScript(
    `(() => { history.pushState({}, '', '/notes?tab=theme'); window.dispatchEvent(new PopStateEvent('popstate')); return true; })()`,
    false,
  );
  const location = await frame.executeJavaScript('({path: location.pathname, search: location.search})', false);
  assert.equal(location.path, '/notes', '路由跳转必须改掉 pathname');
  assert.equal(location.search, '?tab=theme', '路由跳转必须改掉 query');
  evidence.browseCounter = `${before} → ${after}`;
  await shoot('section1-browse');
  return {counter: evidence.browseCounter, scrollY: scrolled, location, opened};
}

/**
 * 分区 2：设计模式选中按钮，出现选中标记与属性面板，且不触发业务动作。
 *
 * @param {{innerFrame: any, editorFrame: any}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section2(frames) {
  // 上游可能先载入默认页再应用预填，观察窗口必须在初始化导航真正稳定后开始。
  let stableSince = Date.now();
  let lastTimeOrigin = 0;
  await waitFor(async () => {
    const currentFrame = innerFrameOf(frames.editorFrame);
    if (!currentFrame) return false;
    try {
      const currentTimeOrigin = await currentFrame.executeJavaScript('performance.timeOrigin', false);
      if (currentTimeOrigin !== lastTimeOrigin) {
        lastTimeOrigin = currentTimeOrigin;
        stableSince = Date.now();
      }
      frames.innerFrame = currentFrame;
      return Date.now() - stableSince >= 1000;
    } catch {
      stableSince = Date.now();
      return false;
    }
  }, '画布初始化后必须连续一秒没有重载', 10000);
  const timeOrigin = await frames.innerFrame.executeJavaScript('performance.timeOrigin', false);
  let reloads = 0;
  const onNavigate = (_event, url, _code, _text, isMainFrame) => {
    if (isMainFrame === false && String(url).startsWith(`${frames.editorOrigin}/__glide_proxy__/`)) reloads += 1;
  };
  window.webContents.on('did-frame-navigate', onNavigate);
  try {
    await sleep(2000);
    assert.equal(reloads, 0, '画布就绪后不得因重复预填而自动重载');
    assert.equal(await frames.innerFrame.executeJavaScript('performance.timeOrigin', false), timeOrigin);
  } finally {
    window.webContents.removeListener('did-frame-navigate', onNavigate);
  }
  const beforeCount = await frames.innerFrame.executeJavaScript(
    `document.querySelector('[data-testid="click-count"]').textContent`,
    false,
  );
  const picked = await selectElement(frames.innerFrame, '.primary-button');
  // 选中之后补一次真实点击：桥接在 document 捕获阶段拦住，React 不该收到它。
  await frames.innerFrame.executeJavaScript(
    `(() => {
      const el = document.querySelector('.primary-button');
      const rect = el.getBoundingClientRect();
      el.dispatchEvent(new MouseEvent('click', {
        clientX: rect.left + rect.width / 2, clientY: rect.top + rect.height / 2,
        bubbles: true, cancelable: true, view: window
      }));
      return true;
    })()`,
    false,
  );
  await sleep(500);
  const afterCount = await frames.innerFrame.executeJavaScript(
    `document.querySelector('[data-testid="click-count"]').textContent`,
    false,
  );
  assert.equal(afterCount, beforeCount, '设计模式下选中/点击不得触发按钮业务动作');
  // 属性面板被填：文字框有值、圆角输入框存在（这就是「看到正确属性」的可观察形式）
  const panel = await frames.editorFrame.executeJavaScript(
    `(() => {
      const text = document.getElementById('prop-text-content');
      const radius = document.getElementById('prop-br-tl');
      return {hasText: !!text, textValue: text ? text.value : '', hasRadius: !!radius};
    })()`,
    false,
  );
  assert.equal(panel.hasText, true, '属性面板必须有文字输入框');
  assert.equal(panel.hasRadius, true, '属性面板必须有圆角输入框');
  assert.ok(panel.textValue.length > 0, '文字输入框应被填入所选元素的文字');
  await shoot('section2-selected');
  return {source: picked.source, counter: `${beforeCount} → ${afterCount}`, textValue: panel.textValue};
}

/**
 * 读取编辑器内部状态（排障用；读不到就返回空对象，不影响判定）。
 *
 * @param {any} editorFrame 编辑器帧。
 * @returns {Promise<Record<string, unknown>>} 状态快照。
 */
async function dumpEditor(editorFrame) {
  try {
    return await editorFrame.executeJavaScript(
      `(() => {
        const toast = document.querySelector('#toast, .toast, [data-toast]');
        let parsed = null;
        try {
          if (typeof selectedElement !== 'undefined' && selectedElement && typeof parseSource === 'function') {
            parsed = parseSource(selectedElement.source);
          }
        } catch (error) { parsed = 'ERR:' + error.message; }
        return {
          toast: toast ? String(toast.textContent).trim() : '',
          currentFile: (typeof currentFile === 'string' ? currentFile : null),
          digestCount: (typeof fileDigests !== 'undefined' && fileDigests && fileDigests.size) || 0,
          selectedSource: (typeof selectedElement !== 'undefined' && selectedElement) ? selectedElement.source : null,
          socketState: (typeof socket !== 'undefined' && socket) ? socket.readyState : -1,
          generation: (typeof currentGeneration === 'number' ? currentGeneration : -1),
          representation: (document.getElementById('edit-representation') || {}).value || '',
          parsed: parsed === null ? null : JSON.parse(JSON.stringify(parsed))
        };
      })()`,
      false,
    );
  } catch (error) {
    return {error: error && error.message ? error.message : String(error)};
  }
}

/**
 * 分区 3：走编辑器 UI 改一次文字 + 一次样式，并等到磁盘真的变了。
 *
 * @param {{editorFrame: any}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section3(frames) {
  const original = await readSample('src/App.tsx');
  assert.ok(original.length > 0, '样板工程 src/App.tsx 必须存在');
  await installEditorProbe(frames.editorFrame);
  note(`driver: 写入前编辑器状态 ${JSON.stringify(await dumpEditor(frames.editorFrame))}`);

  // ① 文字：属性面板的文字输入框（input 事件即触发 sendEdit({type:'text'})）
  await frames.editorFrame.executeJavaScript(
    `(() => {
      const input = document.getElementById('prop-text-content');
      input.value = ${JSON.stringify(EDITED_TEXT)};
      input.dispatchEvent(new Event('input', {bubbles: true}));
      return input.value;
    })()`,
    false,
  );
  await waitFor(
    async () => (await readSample('src/App.tsx')).includes(EDITED_TEXT),
    '文字修改写入 src/App.tsx',
    30000,
  ).catch(async (error) => {
    throw new Error(
      `${error.message} — 编辑器状态=${JSON.stringify(await dumpEditor(frames.editorFrame))} 探针=${JSON.stringify(await readEditorProbe(frames.editorFrame))}`,
    );
  });

  // ② 样式：切到 inline 表示法（非 Tailwind 工程的合法路径），再改左上圆角
  await frames.editorFrame.executeJavaScript(
    `(() => {
      const repr = document.getElementById('edit-representation');
      repr.value = 'inline';
      repr.dispatchEvent(new Event('change', {bubbles: true}));
      const radius = document.getElementById('prop-br-tl');
      radius.value = '16';
      radius.dispatchEvent(new Event('change', {bubbles: true}));
      return {repr: repr.value, radius: radius.value};
    })()`,
    false,
  );
  await waitFor(
    async () => /borderTopLeftRadius\s*:\s*['"]16px['"]/.test(await readSample('src/App.tsx')),
    '圆角修改写入 src/App.tsx（borderTopLeftRadius: 16px）',
    30000,
  );

  const written = await readSample('src/App.tsx');
  assert.notEqual(written, original, '写入后文件内容必须与写入前不同');
  await shoot('section3-written');
  note(`driver: 写入完成，文件长度 ${original.length} → ${written.length}`);
  return {
    textWritten: written.includes(EDITED_TEXT),
    radiusWritten: /borderTopLeftRadius\s*:\s*['"]16px['"]/.test(written),
    bytes: `${original.length} → ${written.length}`,
  };
}

/**
 * 取一个文档（用于证明「Glide 代理确实打到了用户的 dev server」）。
 *
 * <p>走主进程的 fetch：不是渲染层同源策略能拦住的那条路，拿的是服务端字节，不是渲染后的 DOM。</p>
 *
 * @param {string} url 目标地址。
 * @returns {Promise<{ok: boolean, status: number, body: string, detail: string}>} 响应。
 */
async function fetchDocument(url) {
  try {
    const response = await fetch(url, {signal: AbortSignal.timeout(8000)});
    const body = response.ok ? await response.text() : '';
    return {ok: response.ok, status: response.status, body, detail: `status=${response.status}`};
  } catch (error) {
    return {ok: false, status: 0, body: '', detail: String(error && error.message ? error.message : error)};
  }
}

/**
 * 分区 4：深层路径 / query / hash 与实际目标端口；调整视口后选框仍对准元素。
 *
 * @param {{innerFrame: any, editorFrame: any}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section4(frames) {
  const location = await frames.innerFrame.executeJavaScript(
    '({path: location.pathname, search: location.search, hash: location.hash, origin: location.origin, href: location.href})',
    false,
  );
  // 内层页面的 pathname 天然带代理前缀（上游把用户路径放在 `/__glide_proxy__` 之后），
  // 因此断言的是「前缀 + 用户深层路径」，而不是裸 `/notes`。
  assert.equal(location.path, '/__glide_proxy__/notes', '内层帧必须落在代理下的深层路径 /notes');
  assert.equal(location.search, '?tab=theme', '内层帧必须保留 query');

  /**
   * 内层页面的 origin 是**编辑器 origin**，不是用户 dev server 的 origin。
   *
   * <p>这不是缺陷而是机制：上游把用户页面挂在 `/__glide_proxy__/` 下同源代理，
   * 才不会再撞一次跨源 framing。所以「目标端口对不对」不能从 `location` 读，
   * 只能三方对齐：①渲染层上报的 targetPort；②代理取回的文档与 dev server 直接取回的一致；
   * ③内层 DOM 就是样板工程（`data-gl-source` 指向 src/App.tsx，section 2 已选中过它）。</p>
   */
  const editorOrigin = await host(`window.__phase2.page.glide.editorOrigin.value`);
  assert.equal(
    String(location.origin),
    String(editorOrigin),
    '内层页面必须挂在编辑器同源代理下（跨源会重新触发 framing 拦截）',
  );
  const targetPort = await host(`window.__phase2.page.glide.targetPort.value`);
  assert.equal(Number(targetPort), DEV_PORT, '编辑通道上报的目标端口必须与实际一致');

  // ②代理链路：同一份文档，从代理取 vs 从 dev server 直接取，必须是同一份。
  const proxied = await fetchDocument(`${editorOrigin}/__glide_proxy__/notes?tab=theme`);
  const direct = await fetchDocument(`http://localhost:${DEV_PORT}/notes?tab=theme`);
  assert.ok(direct.ok, `dev server 直接取内层文档必须成功（${direct.detail}）`);
  assert.ok(proxied.ok, `通过 Glide 代理取内层文档必须成功（${proxied.detail}）`);
  assert.ok(
    proxied.body.includes('/src/main.tsx') && direct.body.includes('/src/main.tsx'),
    '代理与直连取回的都必须是样板工程的 index.html',
  );
  const hashKept = location.hash === '#section';

  // 调整编辑器内 iframe 高度后，选框应重新对准元素（读不到内部状态时如实标 MANUAL）
  const resized = await frames.editorFrame.executeJavaScript(
    `(() => {
      const iframe = document.getElementById('app-iframe');
      if (!iframe) return {ok: false};
      iframe.style.height = (iframe.getBoundingClientRect().height + 180) + 'px';
      return {ok: true, height: iframe.style.height};
    })()`,
    false,
  );
  let rectRecomputed = 'MANUAL';
  if (resized && resized.ok) {
    await frames.innerFrame.executeJavaScript(
      `(() => { window.dispatchEvent(new Event('resize')); return true; })()`,
      false,
    );
    await sleep(700);
    const compare = await frames.editorFrame.executeJavaScript(
      `(() => {
        try {
          if (typeof selectedRect === 'undefined' || !selectedRect) return {ok: false, reason: 'unreadable'};
          return {ok: true, rect: {x: selectedRect.x, y: selectedRect.y}};
        } catch (error) { return {ok: false, reason: 'unreadable'}; }
      })()`,
      false,
    );
    if (compare && compare.ok) {
      const live = await frames.innerFrame.executeJavaScript(
        `(() => { const el = document.querySelector('[data-glide-selected]'); if (!el) return null; const r = el.getBoundingClientRect(); return {x: r.left, y: r.top}; })()`,
        false,
      );
      assert.ok(live, '调整视口后选中元素仍在页面上');
      const dx = Math.abs(Number(compare.rect.x) - Number(live.x));
      const dy = Math.abs(Number(compare.rect.y) - Number(live.y));
      assert.ok(dx <= 2 && dy <= 2, `调整视口后选框必须重新对准元素（dx=${dx}, dy=${dy}）`);
      rectRecomputed = 'verified';
    }
  }
  await shoot('section4-viewport');
  return {
    location,
    proxyOrigin: String(location.origin),
    editorOrigin: String(editorOrigin),
    targetPort: Number(targetPort),
    proxiedEqualsDirect: proxied.body === direct.body,
    hashKept,
    rectRecomputed,
    resized: resized && resized.height ? resized.height : '',
  };
}

/**
 * 分区 5：宿主 / 其他 frame 伪造的消息不能改项目文件。
 *
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section5() {
  const before = await readSample('src/App.tsx');
  const posted = await host(`(() => {
    const frame = document.querySelector('.editor-frame');
    if (!frame || !frame.contentWindow) return false;
    frame.contentWindow.postMessage({
      type: 'edit', file: 'src/App.tsx', line: 1, column: 1,
      change: {type: 'text', value: 'HOST_INJECTED'}
    }, '*');
    frame.contentWindow.postMessage({type: 'glide:text-edited', source: 'x', value: 'HOST_INJECTED'}, '*');
    return true;
  })()`);
  assert.equal(posted, true, '必须能向编辑器帧投递伪造消息（否则这条断言没有意义）');
  await sleep(2500);
  const after = await readSample('src/App.tsx');
  assert.equal(after.includes('HOST_INJECTED'), false, '宿主伪造的消息不得改动项目文件');
  assert.equal(after, before, '宿主伪造的消息不得改动项目文件');
  return {forged: ['edit', 'glide:text-edited'], unchanged: true};
}

/**
 * 旧连接失效（T06-C 的 e2e 侧，放在全部分区之后跑：它会退掉编辑通道）。
 *
 * <p>真的退回浏览通道 —— 这等价于切会话 / 切工作区时走的清理路径：主进程 `detach` 旧订阅、
 * Glide 服务被停掉。然后断言三件事：旧编辑器端口**真的关了**（旧连接在 TCP 层就拒了）、
 * 旧代次事件被渲染层丢弃、过程中 `src/App.tsx` 逐字节不变。</p>
 *
 * @param {{editorOrigin: string, editorFrame: any, innerFrame: any}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function sectionStaleConnection(frames) {
  const before = await readSample('src/App.tsx');
  const oldPort = Number(new URL(frames.editorOrigin).port);
  assert.ok(oldPort > 0, '编辑器 origin 必须带端口');
  const generationBefore = await host(`window.__phase2.page.glide.generation.value`);
  const phaseBefore = await host(`window.__phase2.page.glide.phase.value`);
  assert.equal(phaseBefore, 'editing', '切连接前内层页面应已完成加载');

  // 旧代次事件直接喂进渲染层状态机（主进程 detach 之后还能收到事件的唯一途径）。
  const staleIgnored = await host(`(() => {
    const glide = window.__phase2.page.glide;
    const before = {phase: glide.phase.value, generation: glide.generation.value, url: glide.editorUrl.value};
    glide.applyEvent({
      type: 'did-fail-load', layer: 'editor', errorCode: 0, errorDescription: '',
      generation: Math.max(0, before.generation - 1), url: 'http://127.0.0.1:1/'
    });
    return {before, after: {phase: glide.phase.value, generation: glide.generation.value, url: glide.editorUrl.value}};
  })()`);
  assert.deepEqual(staleIgnored.after, staleIgnored.before, '旧代次事件不得改动当前编辑状态');

  // 真的退回浏览通道（等价于切会话 / 切工作区）。
  await host(`(() => { window.__phase2.page.switchChannel('browse'); return true; })()`);
  await waitFor(
    async () => (await host(`window.__phase2.page.channel.value`)) === 'browse',
    '退回浏览通道',
    30000,
  );
  const portClosed = await waitForPortClosed(oldPort, 20000);
  assert.equal(portClosed, true, `切会话后旧编辑器端口 ${oldPort} 必须已关闭（旧连接不得还能写）`);
  const generationAfter = await host(`window.__phase2.page.glide.generation.value`);
  assert.ok(generationAfter > generationBefore, '切会话必须换代');
  const afterSwitch = await readSample('src/App.tsx');
  assert.equal(afterSwitch, before, '切会话 / 旧连接失效的过程中项目文件不得被改动');

  await shoot('stale-connection-rejected');
  note(`driver: 旧连接已失效 port=${oldPort} closed=${portClosed} generation ${generationBefore}→${generationAfter}`);
  return {
    oldEditorPort: oldPort,
    oldPortClosed: portClosed,
    staleEventIgnored: true,
    generationBefore,
    generationAfter,
    unchanged: true,
  };
}

/**
 * 重新进入编辑通道（`sectionStaleConnection` 退掉通道后用，给分区 6 复用）。
 *
 * @returns {Promise<{editorOrigin: string, editorFrame: any, innerFrame: any}>} 两层 frame。
 */
async function reopenEditChannel() {
  await host(`(() => { window.__phase2.page.switchChannel('edit'); return true; })()`);
  await waitFor(
    async () => (await host(`window.__phase2.page.glide.editorUrl.value`)) !== '',
    '重新进入编辑通道（服务重启并给出编辑器地址）',
    120000,
  );
  const editorUrl = await host(`window.__phase2.page.glide.editorUrl.value`);
  const editorOrigin = safeOrigin(editorUrl);
  assert.ok(editorOrigin, '重进后编辑器地址必须合法');
  await waitFor(() => Boolean(frameByOrigin(editorOrigin)), '编辑器帧重新出现', 60000);
  const editorFrame = frameByOrigin(editorOrigin);
  assert.ok(editorFrame, '重进后编辑器帧必须存在');
  await waitFor(
    async () => {
      try {
        return Boolean(
          await editorFrame.executeJavaScript(
            'document.readyState === "complete" && typeof loadApp === "function"',
            false,
          ),
        );
      } catch {
        return false;
      }
    },
    '重进后编辑器页面就绪',
    60000,
  );
  await waitFor(
    async () => {
      try {
        return (await host(`window.__phase2.page.glide.prefillApplied.value`)) === true
          && Boolean(innerFrameOf(editorFrame));
      } catch {
        return false;
      }
    },
    '重进后内层项目页面 frame 出现',
    60000,
  );
  const innerFrame = innerFrameOf(editorFrame);
  assert.ok(innerFrame, '重进后内层项目页面帧必须存在');
  return {editorOrigin, editorFrame, innerFrame};
}

/**
 * 等一个端口真的停止监听。
 *
 * @param {number} port 端口。
 * @param {number} timeoutMs 超时。
 * @returns {Promise<boolean>} 关掉时 true。
 */
async function waitForPortClosed(port, timeoutMs) {
  const started = Date.now();
  while (Date.now() - started < timeoutMs) {
    if (!(await portListening(port))) {
      return true;
    }
    await sleep(200);
  }
  return false;
}

/**
 * 分区 6：两层 iframe、面板最大化、关闭后进程清理（端口释放）。
 *
 * @param {{editorOrigin: string}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function section6(frames) {
  const editorFrame = frameByOrigin(frames.editorOrigin);
  assert.ok(editorFrame, '编辑器帧必须存在');
  const innerFrame = innerFrameOf(editorFrame);
  assert.ok(innerFrame, '内层项目帧必须存在（否则谈不上两层 iframe）');
  /**
   * 帧树快照（按 origin + path 描述）。
   *
   * <p>只记 origin 不够：内层页面挂在 Glide 的**同源代理**下（`/__glide_proxy__/...`），
   * 它的 origin 就是编辑器 origin，靠 origin 区分不出两层。所以这里同时记 path/search/hash。</p>
   *
   * @param {any} frame Electron 的 WebFrameMain。
   * @returns {{origin: string, path: string, search: string, hash: string}} 描述。
   */
  const describe = (frame) => {
    try {
      const parsed = new URL(String(frame.url));
      return {origin: parsed.origin, path: parsed.pathname, search: parsed.search, hash: parsed.hash};
    } catch {
      return {origin: '', path: '', search: '', hash: ''};
    }
  };
  const depth = {
    mainChildren: childFrames().map(describe),
    editorChildren: (editorFrame.frames || []).map(describe),
  };
  assert.ok(
    depth.mainChildren.some((item) => item.origin === frames.editorOrigin),
    '第一层必须是 Glide 服务 origin',
  );
  const proxied = depth.editorChildren.find((item) => item.path.startsWith('/__glide_proxy__'));
  assert.ok(proxied, '第二层必须是 Glide 同源代理下的用户页面（跨源会重新触发 framing 拦截）');
  assert.equal(proxied.path, '/__glide_proxy__/notes', '第二层必须落在代理下的深层路径');
  assert.equal(proxied.search, '?tab=theme', '第二层必须保留 query');
  assert.equal(proxied.hash, '#section', '第二层必须保留 hash');
  // 代理那头到底是哪个端口：只有主进程知道，必须与用户 dev server 一致。
  const reportedTargetPort = Number(await host(`window.__phase2.page.glide.targetPort.value`));
  assert.equal(reportedTargetPort, DEV_PORT, '第二层代理必须指向用户 dev server 端口');

  // 内层页面不得拿到 Node / Electron 能力
  const capabilities = await innerFrame.executeJavaScript(
    `({hasRequire: typeof require !== 'undefined', hasElectron: typeof window.electronAPI !== 'undefined'})`,
    false,
  );
  assert.equal(capabilities.hasRequire, false, '内层页面不得拥有 Node 能力');
  assert.equal(capabilities.hasElectron, false, '内层页面不得拥有宿主 electronAPI');

  // 面板最大化（真实面板按钮）。Vue 的 DOM 更新在微任务里刷，点完必须等一下再读 class。
  const maximizeLabel = await host(`window.__phase2.labels.maximize`);
  const maximized = await host(`(async () => {
    const button = [...document.querySelectorAll('.topbar-actions button')]
      .find((item) => item.getAttribute('aria-label') === ${JSON.stringify(maximizeLabel)});
    if (!button) return 'no-button';
    button.click();
    await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
    return document.querySelector('.file-preview-panel').classList.contains('is-maximized');
  })()`);
  assert.equal(maximized, true, `面板最大化必须生效（读到 ${JSON.stringify(maximized)}）`);
  await shoot('section6-maximized');
  // 还原，避免影响收尾截图
  await host(`(() => {
    const button = [...document.querySelectorAll('.topbar-actions button')]
      .find((item) => item.getAttribute('aria-label') === ${JSON.stringify(maximizeLabel)});
    if (button) button.click();
    return true;
  })()`);

  const editorPort = Number(await host(`window.__phase2.page.glide.editorPort.value`));
  assert.ok(editorPort > 0, '编辑器端口必须已上报');
  evidence.editorPort = editorPort;
  assert.equal(await portListening(editorPort), true, '编辑服务运行期间编辑器端口必须在监听');

  // 关闭面板 = 明确关闭：走 exitEdit → stop → 端口释放
  const closeLabel = await host(`window.__phase2.labels.closePreview`);
  await host(`(() => {
    const button = [...document.querySelectorAll('.topbar-actions button')]
      .find((item) => item.getAttribute('aria-label') === ${JSON.stringify(closeLabel)});
    if (button) { button.click(); return true; }
    return false;
  })()`);
  await waitFor(
    async () => (await host(`window.__phase2.page.glide.editorUrl.value`)) === '',
    '关闭面板后编辑器实例被销毁',
    20000,
  );
  await waitFor(async () => !(await portListening(editorPort)), '关闭后编辑器端口被释放', 25000);
  return {depth, capabilities, editorPort, released: true, maximized};
}

/**
 * 在编辑器里装一个探针：记录发送的 WS 消息与服务端回执（排障用，不影响被测逻辑）。
 *
 * @param {any} editorFrame 编辑器帧。
 * @returns {Promise<void>} 完成。
 */
async function installEditorProbe(editorFrame) {
  try {
    await editorFrame.executeJavaScript(
      `(() => {
        if (window.__phase2Probe || typeof socket === 'undefined' || !socket) return false;
        const probe = {sent: [], inbound: []};
        window.__phase2Probe = probe;
        const original = socket.send.bind(socket);
        socket.send = (payload) => {
          probe.sent.push(String(payload).slice(0, 240));
          return original(payload);
        };
        socket.addEventListener('message', (event) => {
          try {
            const message = JSON.parse(event.data);
            if (['status', 'error', 'tree', 'scene_update'].includes(message.type)) {
              probe.inbound.push(JSON.stringify(message).slice(0, 320));
            }
          } catch (error) {
            probe.inbound.push('unparsable');
          }
        });
        return true;
      })()`,
      false,
    );
  } catch {
    /* 探针装不上时只是少一份排障信息 */
  }
}

/**
 * 读取探针记录。
 *
 * @param {any} editorFrame 编辑器帧。
 * @returns {Promise<Record<string, unknown>>} 记录。
 */
async function readEditorProbe(editorFrame) {
  try {
    return await editorFrame.executeJavaScript(
      `(() => {
        const probe = window.__phase2Probe || {sent: [], inbound: []};
        return {sent: probe.sent.slice(-6), inbound: probe.inbound.slice(-6)};
      })()`,
      false,
    );
  } catch (error) {
    return {error: error && error.message ? error.message : String(error)};
  }
}

/**
 * 把编辑器切到 Live / Instant 写入模式。
 *
 * <p>⚠️ 上游默认是 **Staged 模式**：编辑只留在内存里，必须点「Apply Changes」才落盘。
 * 设计 §6 明确首版固定 Live / Instant 路径，因此这里必须真的点一下 UI 按钮
 * （而不是改内部变量），否则「界面显示即时写入、磁盘没变化」正是我们要防的假成功。</p>
 *
 * @param {any} editorFrame 编辑器帧。
 * @returns {Promise<Record<string, unknown>>} 切换后的状态。
 */
async function ensureLiveWriteMode(editorFrame) {
  const state = await editorFrame.executeJavaScript(
    `(() => {
      const button = document.getElementById('mode-btn-live');
      if (!button) return {ok: false, reason: 'no-live-button'};
      if (!button.classList.contains('active')) button.click();
      return {
        ok: button.classList.contains('active'),
        staged: (typeof stagingModeActive === 'boolean') ? stagingModeActive : null,
        persisted: (() => { try { return localStorage.getItem('glide_writeback_mode'); } catch (e) { return 'unreadable'; } })()
      };
    })()`,
    false,
  );
  note(`driver: 写入模式 ${JSON.stringify(state)}`);
  return state;
}

/**
 * 确保内层页面里有一个被选中的元素（单独跑 3/4 时也要有素材）。
 *
 * @param {{innerFrame: any, editorFrame: any}} frames 两层 frame。
 * @returns {Promise<void>} 完成。
 */
async function ensureSelection(frames) {
  const already = await frames.innerFrame.executeJavaScript(
    `Boolean(document.querySelector('[data-glide-selected]'))`,
    false,
  );
  if (!already) {
    await selectElement(frames.innerFrame, '.primary-button');
    await sleep(400);
  }
}

/**
 * 额外步骤（T06-B）：无源码映射 → 明确拒绝 + 磁盘零差异。
 *
 * <p>跑在**不装** `glideSourceStamping()` 的 dev server 上（正常用户的 dev server 就是这样）。
 * 这条链路以前只有 QA 的一次性探针，没有进仓库：本函数把它固化成硬断言。</p>
 *
 * <p>能做到的：`data-gl-source` 计数为 0、选中元素后编辑器 banner 明确说「没有可编辑的源码映射」、
 * 尝试编辑后 `src/App.tsx` 字节与内容完全不变。
 * 做不到的：从外部**强制调用**一次上游 `applyEdit`（它不是全局符号，QA 已确认），
 * 因此那一步标 PARTIAL 并说明，绝不说「应该不会写入」。</p>
 *
 * @param {{innerFrame: any, editorFrame: any}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function sectionNoSource(frames) {
  const before = await readSample('src/App.tsx');
  assert.ok(before.length > 0, '样板工程 src/App.tsx 必须存在（否则磁盘断言没有对象）');
  const sourceCount = await frames.innerFrame.executeJavaScript(
    `document.querySelectorAll('[data-gl-source]').length`,
    false,
  );
  assert.equal(sourceCount, 0, '这条链路的前提是页面**没有** data-gl-source（检查 dev server 是否误装了插件）');
  await waitFor(
    async () => {
      try {
        return Boolean(await frames.innerFrame.executeJavaScript(`!!document.querySelector('.primary-button')`, false));
      } catch {
        return false;
      }
    },
    '无源码标记的页面也已渲染出可点击元素',
    20000,
  );

  // 真选一次（Ctrl 深选，与 section 2 同一套手势）。
  const picked = await frames.innerFrame.executeJavaScript(
    `(() => {
      const el = document.querySelector('.primary-button');
      if (!el) return {ok: false, reason: 'not-found'};
      el.scrollIntoView({block: 'center'});
      const rect = el.getBoundingClientRect();
      el.dispatchEvent(new PointerEvent('pointerdown', {
        clientX: rect.left + rect.width / 2,
        clientY: rect.top + rect.height / 2,
        bubbles: true, cancelable: true, view: window,
        pointerId: 1, pointerType: 'mouse', isPrimary: true, button: 0, buttons: 1,
        ctrlKey: true
      }));
      const selected = document.querySelector('[data-glide-selected]');
      return {
        ok: Boolean(selected),
        tag: selected ? selected.tagName.toLowerCase() : '',
        source: selected ? (selected.getAttribute('data-gl-source') || '') : ''
      };
    })()`,
    false,
  );
  note(`driver: 无源码映射页面选中结果 ${JSON.stringify(picked)}`);
  assert.equal(picked.ok, true, '元素仍然可以被选中（只是不可写）');
  assert.equal(picked.source, '', '无源码标记的页面里选中元素不得带 data-gl-source');

  // 编辑器必须明确说出拒绝原因（而不是静默不理）。
  const bannerText = await frames.editorFrame.executeJavaScript('document.body.innerText', false);
  assert.match(
    String(bannerText),
    /no editable source mapping|No verified source mapping/i,
    `编辑器必须给出明确的「无可编辑源码映射」原因，实际前 400 字=${JSON.stringify(String(bannerText).slice(0, 400))}`,
  );

  // 真的尝试一次编辑：能找到可写的属性输入框才算「驱动得动」，否则如实标 PARTIAL。
  const attempt = await frames.editorFrame.executeJavaScript(
    `(() => {
      const applyEditType = typeof applyEdit;
      const input = document.getElementById('prop-text-content');
      if (!input) return {edited: false, applyEditType: applyEditType};
      input.value = 'NOSOURCE_INJECTED';
      input.dispatchEvent(new Event('input', {bubbles: true}));
      return {edited: true, applyEditType: applyEditType, value: input.value};
    })()`,
    false,
  );
  await sleep(1800);
  const after = await readSample('src/App.tsx');
  assert.equal(after, before, '无源码映射时任何编辑尝试都不得改动源码（内容必须逐字节相同）');
  assert.equal(after.includes('NOSOURCE_INJECTED'), false, '拒绝写入时不得把注入值写进源码');
  note(`driver: 无源码映射磁盘证据 ${before.length} → ${after.length}（未变）`);

  const partial = attempt.edited
    ? ''
    : `PARTIAL: 无可写属性控件（编辑器对该元素不提供可编辑映射，applyEdit=${attempt.applyEditType}），`
      + '无法从外部强制发起一次上游写入；已用「选中无映射 + 明确拒绝文案 + 磁盘逐字节不变」三条硬断言替代';
  await shoot('nosource-refused');
  return {
    sourceCount,
    selectedTag: picked.tag,
    bannerMatched: /no editable source mapping|No verified source mapping/i.test(String(bannerText)),
    bannerExcerpt: String(bannerText).slice(0, 300),
    editAttempt: attempt,
    bytes: `${before.length} → ${after.length}`,
    diskUnchanged: after === before,
    partial,
  };
}

/**
 * 额外步骤（T06-D）：强制 prefill 失败 → fail-soft 的界面表现。
 *
 * <p>强制手段是把 `glide:prefill` 这个 IPC handler 换成固定返回 `{applied:false}` 的实现
 * （任务书允许「伪造 prefill 返回 applied:false」）。断言四件事：`.prefill-hint` 真的出现在 DOM
 * 且文案含代理路径、不进入错误态、后续交互不被阻塞。</p>
 *
 * @param {{editorFrame: any, editorOrigin: string}} frames 两层 frame。
 * @returns {Promise<Record<string, unknown>>} 证据。
 */
async function sectionPrefillFail(frames) {
  const state = await host(`({
    phase: window.__phase2.page.glide.phase.value,
    failureLayer: window.__phase2.page.glide.failureLayer.value,
    failureCode: window.__phase2.page.glide.failureCode.value,
    prefillApplied: window.__phase2.page.glide.prefillApplied.value,
    prefillHint: window.__phase2.page.glide.prefillHint.value,
    editorUrl: window.__phase2.page.glide.editorUrl.value
  })`);
  assert.equal(state.prefillApplied, false, '强制失败后 prefillApplied 必须是 false');
  // 即使预填失败，上游仍可能自行加载默认项目页并进入 editing。
  assert.ok(['editorReady', 'editing'].includes(state.phase), `预填失败不得进入错误态（实际 ${state.phase}）`);
  assert.equal(state.failureLayer, '', '预填失败不是错误态：失败归属必须为空');
  assert.equal(state.failureCode, 0, '预填失败不得写入错误码');

  const dom = await host(`(() => {
    const hint = document.querySelector('.prefill-hint');
    return {
      hasHint: !!hint,
      text: hint ? hint.textContent.trim() : '',
      hasErrorBlock: !!document.querySelector('.editor-failure'),
      hasRoleAlert: !!document.querySelector('[role="alert"]'),
      addressEnabled: (() => {
        const input = document.querySelector('.address-input');
        return input ? !input.disabled : false;
      })()
    };
  })()`);
  note(`driver: 预填失败界面 ${JSON.stringify(dom)}`);
  assert.equal(dom.hasHint, true, '.prefill-hint 必须真的出现在 DOM 里（否则用户根本不知道要手工粘贴）');
  assert.match(String(dom.text), /__glide_proxy__\/notes\?tab=theme#section/, '提示文案必须含代理路径');
  assert.equal(dom.hasErrorBlock, false, '预填失败不得渲染错误块（.editor-failure）');
  assert.equal(dom.hasRoleAlert, false, '预填失败不得渲染 role=alert');
  assert.equal(dom.addressEnabled, true, '预填失败不得把地址栏锁死（不阻塞后续交互）');

  // 后续交互不被阻塞：编辑器里的钩子照旧可用，调一次就能把页面装进去。
  const invoked = await frames.editorFrame.executeJavaScript(
    `(() => { if (typeof loadApp === 'function') { loadApp(${JSON.stringify(PROXY_PATH)}); return 'called'; } return 'no-hook'; })()`,
    false,
  );
  assert.equal(invoked, 'called', '预填失败后编辑器仍必须可用（loadApp 钩子还在）');
  await waitFor(() => Boolean(innerFrameOf(frames.editorFrame)), '预填失败后手工装载仍能出内层帧', 30000);
  await shoot('prefill-fail-soft');
  return {
    state,
    dom,
    loadAppAfterFailure: invoked,
    innerFrameLoaded: true,
  };
}

/**
 * 把 `glide:prefill` 换成一个固定返回 `{applied:false}` 的实现（T06-D 的强制手段）。
 *
 * <p>不改产品代码、不加测试接缝：真实的 handler 由 `registerGlideService` 装好，
 * 驱动先用 `removeHandler` 摘掉再装自己的，模拟「代理不可预填 / 编辑器帧找不到」那条路。</p>
 *
 * @returns {void}
 */
function installForcedPrefillFailure() {
  ipcMain.removeHandler(GLIDE_CHANNELS.prefill);
  ipcMain.handle(GLIDE_CHANNELS.prefill, async () => ({
    ok: true,
    data: {applied: false, reason: 'FORCED_PREFILL_FAILURE'},
  }));
  note('driver: 已把 glide:prefill 换成强制返回 applied=false');
}

/**
 * 主流程：搭宿主 → 逐分区执行 → 落 result.json。
 *
 * @returns {Promise<void>} 完成。
 */
async function main() {
  await fsp.mkdir(OUTPUT_DIR, {recursive: true});
  await fsp.mkdir(ARTIFACT_DIR, {recursive: true});
  await fsp.rm(path.join(OUTPUT_DIR, 'driver.log'), {force: true}).catch(() => undefined);
  note('driver: 开始构建宿主页');
  const hostIndex = await buildHostApp();
  note('driver: 宿主页构建完成');

  // 主进程能力：真实 preload + 真实 IPC 注册（与 electron/main.cjs 同一套）
  window = new BrowserWindow({
    width: 1440,
    height: 900,
    show: false,
    webPreferences: {
      preload: path.resolve(__dirname, '../electron/preload.cjs'),
      nodeIntegration: false,
      contextIsolation: true,
      backgroundThrottling: false,
      offscreen: true,
    },
  });
  window.webContents.on('console-message', (event) => {
    if (event.level === 'error') {
      note(`driver: 宿主页面错误 ${event.message}`);
    }
  });
  glideRegistration = registerGlideService({
    ipcMain,
    getWindow: () => window,
    getSession: () => window.webContents.session,
    frontendRoot: FRONTEND_ROOT,
    isPackaged: false,
    resourcesPath: '',
    userDataDir: path.join(OUTPUT_DIR, 'userData'),
    log: (message) => note(`driver: [glide] ${message}`),
  });
  closers.push(() => glideRegistration.close());
  closers.push(registerProjectPagePreview({ipcMain, getWindow: () => window}));
  closers.push(registerFilePreview({ipcMain, shell, getWindow: () => window}));
  ipcMain.handle('window:set-titlebar-theme', () => undefined);

  await window.loadFile(hostIndex);
  await waitFor(() => host('!!window.__phase2'), '宿主页挂载真实面板');
  note('driver: 宿主页已挂载');

  const wanted = new Set(SECTIONS);
  const wantsEdit = [2, 3, 4, 5, 6].some((section) => wanted.has(section)) || NO_SOURCE_STEP || PREFILL_FAIL_STEP;

  if (wanted.has(1) || wantsEdit) {
    await openBrowseChannel();
  }
  if (wanted.has(1)) {
    results[1] = {ok: true, detail: await section1()};
    note('driver: section 1 OK');
  }

  // 强制 prefill 失败必须在**进入编辑通道之前**装好，否则渲染层已经拿到真实结果了。
  if (PREFILL_FAIL_STEP) {
    installForcedPrefillFailure();
  }

  let frames = null;
  if (wantsEdit) {
    frames = await enterEditChannel({
      // 无源码映射那一段本来就没有 data-gl-source；fail-soft 那一段也不该让驱动兜底掩盖失败。
      requireSource: !NO_SOURCE_STEP,
      allowFallback: !PREFILL_FAIL_STEP,
    });
    note(`driver: 编辑通道就绪 editor=${frames.editorOrigin}`);
  }
  if (NO_SOURCE_STEP) {
    results.nosource = {ok: true, detail: await sectionNoSource(frames)};
    note('driver: 无源码映射拒绝写入 OK');
  }
  if (PREFILL_FAIL_STEP) {
    results.prefill = {ok: true, detail: await sectionPrefillFail(frames)};
    note('driver: prefill fail-soft OK');
  }
  if (wanted.has(2)) {
    results[2] = {ok: true, detail: await section2(frames)};
    note('driver: section 2 OK');
  }
  if (wanted.has(3)) {
    await ensureSelection(frames);
    results[3] = {ok: true, detail: await section3(frames)};
    note('driver: section 3 OK');
  }
  if (wanted.has(4)) {
    await ensureSelection(frames);
    results[4] = {ok: true, detail: await section4(frames)};
    note('driver: section 4 OK');
  }
  if (wanted.has(5)) {
    results[5] = {ok: true, detail: await section5()};
    note('driver: section 5 OK');
    // 旧连接失效（T06-C 的 e2e 侧）：它会退掉编辑通道，所以放在 5 之后、6 之前，跑完再重进。
    results.stale = {ok: true, detail: await sectionStaleConnection(frames)};
    note('driver: 旧连接失效 OK');
    frames = await reopenEditChannel();
    note(`driver: 重新进入编辑通道 editor=${frames.editorOrigin}`);
  }
  if (wanted.has(6)) {
    results[6] = {ok: true, detail: await section6(frames)};
    note('driver: section 6 OK');
  }

  // 无论跑哪些分区，收尾都要把服务停掉（否则端口断言与清理断言都不成立）
  if (frames) {
    await host(`(() => { window.__phase2.page.close(); return true; })()`).catch(() => undefined);
    await waitFor(
      async () => glideRegistration.manager.status().length === 0,
      '收尾时全部编辑服务实例已停止',
      20000,
    ).catch(() => undefined);
  }
}

/**
 * 收尾并落盘结论。
 *
 * @param {Error|null} error 未捕获的错误。
 * @returns {Promise<void>} 完成。
 */
async function finish(error) {
  clearTimeout(deadline);
  // 兜底停服：驱动异常退出时不能让 Glide 子进程和 glide-components.json 留在工作区里。
  if (glideRegistration) {
    await Promise.resolve(glideRegistration.stopAll()).catch(() => undefined);
  }
  const payload = {
    ok: !error,
    error: error ? error.stack || error.message || String(error) : '',
    sections: results,
    evidence,
    finishedAt: new Date().toISOString(),
  };
  await fsp
    .writeFile(path.join(OUTPUT_DIR, 'result.json'), JSON.stringify(payload, null, 2), 'utf8')
    .catch(() => undefined);
  for (const close of closers) {
    try {
      close();
    } catch {
      /* 已注销 */
    }
  }
  if (error) {
    note('driver: FAILED');
    note(error.stack || String(error));
  } else {
    note('driver: DONE');
  }
  if (window && !window.isDestroyed()) {
    window.destroy();
  }
  app.exit(error ? 1 : 0);
}

main()
  .then(() => finish(null))
  .catch((error) => finish(error));


