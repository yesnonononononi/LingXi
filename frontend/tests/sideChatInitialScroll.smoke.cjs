/**
 * 侧栏对话初始落点的真渲染回归。
 *
 * <p>缺陷复盘：侧栏 {@code loadSession} 载入完成后没有任何初始落点，全靠
 * {@code ResizeObserver} 碰巧跟随。首次挂载时它能蒙对，但**切换侧栏会话**时
 * 容器已存在、跟随模式又可能已被一次 scroll 关掉，观察者只更新距离不再贴底 ——
 * 表现就是「切过去停在顶部，要自己往下拖」。</p>
 *
 * <p>本用例钉的是语义而不是实现：会话载入完成后，视口必须停在底部
 * （游标分页先给最新一页，往上才是历史）。撤掉初始落点即复现停在顶部。</p>
 *
 * 运行：`cd frontend && npx electron tests/sideChatInitialScroll.smoke.cjs`
 */
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const {app, BrowserWindow} = require('electron');

const frontendRoot = path.resolve(__dirname, '..');
const output = path.resolve(frontendRoot, 'node_modules/.tmp/side-chat-initial-scroll');

app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});

const deadline = setTimeout(() => {
  console.error('侧栏初始落点验证超时');
  app.exit(1);
}, 180000);

/** 生成相对 output 目录的 import 说明符（正斜杠，vite 可解析）。 */
function specifierFor(absolutePath) {
  const relative = path.relative(output, absolutePath).split(path.sep).join('/');
  return relative.startsWith('.') ? relative : './' + relative;
}

async function writeHarness() {
  await fs.mkdir(output, {recursive: true});
  await fs.writeFile(path.join(output, 'App.vue'), `<script setup>
import {nextTick, ref} from 'vue';
import SideChatPanel from '${specifierFor(path.resolve(frontendRoot, 'src/components/chat/SideChatPanel.vue'))}';
import {chatApi} from '${specifierFor(path.resolve(frontendRoot, 'src/services/chat'))}';
import {SessionAPI} from '${specifierFor(path.resolve(frontendRoot, 'src/services/session'))}';
import {setPreference} from '${specifierFor(path.resolve(frontendRoot, 'src/i18n'))}';
import '${specifierFor(path.resolve(frontendRoot, 'src/style.css'))}';
setPreference('zh-CN');

/* 两条侧栏会话：切换它们才走得到 loadSession 那条真实路径。 */
const FIRST = '9001';
const SECOND = '9002';
const LONG_TEXT = '历史正文撑高消息列表。\\n\\n'.repeat(40);

const buildTurns = (sessionId, indices, long) => {
  const messages = indices.map((index) => {
    const turnId = String(500 + index);
    const body = long ? '第 ' + turnId + ' 轮回答\\n\\n' + LONG_TEXT : '第 ' + turnId + ' 轮短回答';
    return [
      {id: sessionId + '-u' + turnId, role: 'user', content: '第 ' + turnId + ' 轮提问', timestamp: 1700000000000 + index * 1000, turnId},
      {id: sessionId + '-a' + turnId, role: 'assistant', content: body, timestamp: 1700000000500 + index * 1000, turnId},
    ];
  }).flat();
  const turnViews = Object.fromEntries(indices.map((index) => {
    const turnId = String(500 + index);
    const body = long ? '第 ' + turnId + ' 轮回答\\n\\n' + LONG_TEXT : '第 ' + turnId + ' 轮短回答';
    return [turnId, {
      sessionId: String(sessionId), turnId, status: 'COMPLETED', viewVersion: '1',
      userMessage: '第 ' + turnId + ' 轮提问',
      blocks: [{blockId: 'text:' + turnId, responseId: turnId, type: 'TEXT', order: 1,
        status: 'COMPLETE', isBody: true, text: body}],
    }];
  }));
  return {messages, turnViews};
};

chatApi.fetchModels = async () => ({ok: true, data: [{id: 'm1', name: 'GPT-Test', modelName: 'gpt-test', providerName: 'OpenAI'}]});
chatApi.fetchAgents = async () => ({ok: true, data: []});
chatApi.fetchSessionTree = async (id) => ({ok: true, data: {
  rootSessionId: String(id),
  root: {id: String(id), name: '侧栏会话', runStatus: 'IDLE', lastOutcome: 'COMPLETED',
    createTime: '2026-01-01T00:00:00Z', updateTime: '2026-01-01T00:00:00Z'},
  subSessions: [],
}});
chatApi.fetchSessionMessages = async (id, cursor) => {
  const sid = String(id);
  // 首条侧栏会话：首屏只给最新 1 轮短消息（初始高度 < 视口，scrollTop=0），
  // 更早页经 120ms 异步回查返回，模拟 reconcileSessionAfterStream 在初始落底后补齐历史撑高容器。
  if (sid === FIRST) {
    if (cursor === null) {
      const page = buildTurns(sid, [11], false);
      return {ok: true, data: {records: [], turns: {}, ...page, hasMore: true, nextCursor: 'older'}};
    }
    await new Promise(resolve => setTimeout(resolve, 120));
    const page = buildTurns(sid, Array.from({length: 11}, (_, index) => index), true);
    return {ok: true, data: {records: [], turns: {}, ...page, hasMore: false, nextCursor: null}};
  }
  const page = cursor === null ? buildTurns(sid, Array.from({length: 12}, (_, index) => index), true) : {messages: [], turnViews: {}};
  return {ok: true, data: {
    records: [], turns: {},
    messages: page.messages,
    turnViews: page.turnViews,
    hasMore: cursor === null,
    nextCursor: cursor === null ? 'older' : null,
  }};
};
SessionAPI.listSideChats = async () => ({code: 1, data: [
  {id: FIRST, name: '侧栏会话', runStatus: 'IDLE'},
  {id: SECOND, name: '另一条侧栏', runStatus: 'IDLE'},
]});

/* 事件流：给一条永不发事件的流，避免打真实后端。 */
window.fetch = async () => new Response(new ReadableStream({start() {}}));

const ready = ref(false);
window.__errors = [];
window.addEventListener('error', event => window.__errors.push(event.message));

/** 滚动容器：第一个内容高度大于视口高度的元素。 */
const scroller = () => {
  const root = document.querySelector('[data-testid=side-chat-messages]');
  if (!root) return null;
  return [root, ...root.querySelectorAll('div')].find(node => node.scrollHeight > node.clientHeight + 1) ?? null;
};

window.__metrics = () => {
  const el = scroller();
  if (!el) return null;
  return {
    scrollTop: Math.round(el.scrollTop),
    scrollHeight: Math.round(el.scrollHeight),
    clientHeight: Math.round(el.clientHeight),
    distanceToBottom: Math.round(el.scrollHeight - el.scrollTop - el.clientHeight),
  };
};

window.__mount = async () => {
  ready.value = true;
  await nextTick();
  await new Promise(resolve => setTimeout(resolve, 1200));
  return !!scroller();
};

/** 把视口推到顶部并关掉跟随模式：模拟顶部加载条/自适应引起的那次 scroll。 */
window.__pushToTop = async () => {
  const el = scroller();
  if (!el) return null;
  el.scrollTop = 0;
  el.dispatchEvent(new Event('scroll'));
  await new Promise(resolve => setTimeout(resolve, 250));
  return window.__metrics();
};

/** 切到另一条侧栏会话：这是 loadSession 的真实用户路径。 */
window.__switchSession = async () => {
  const switcher = document.querySelector('[data-testid=side-chat-switcher]');
  if (!switcher) return {ok: false, reason: 'no switcher'};
  (switcher.querySelector('button') || switcher).click();
  await new Promise(resolve => setTimeout(resolve, 150));
  const option = [...document.querySelectorAll('[role=option], li, button')]
    .reverse()
    .find(node => (node.textContent || '').includes('另一条侧栏'));
  if (!option) return {ok: false, reason: 'no option'};
  option.click();
  await new Promise(resolve => setTimeout(resolve, 1000));
  return {ok: true};
};
</script>

<template>
  <div style="height:700px;display:flex;justify-content:flex-end">
    <SideChatPanel
      v-if="ready"
      :source-session-id="'7'"
      source-title="来源会话"
      :is-dark="false"
      :style="{width: '520px'}"
    />
  </div>
</template>
`);

  await fs.writeFile(path.join(output, 'entry.js'), `import {createApp} from 'vue';
import {createPinia} from 'pinia';
import App from './App.vue';
window.runtimeErrors = [];
window.addEventListener('error', event => window.runtimeErrors.push(event.message));
createApp(App).use(createPinia()).mount('#app');
window.ready = true;
`);
  await fs.writeFile(path.join(output, 'index.html'),
    '<!doctype html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
}

app.whenReady().then(async () => {
  try {
    await writeHarness();
    const {build} = await import('vite');
    const {default: vue} = await import('@vitejs/plugin-vue');
    await build({
      configFile: false, root: output, base: './', plugins: [vue()], logLevel: 'error',
      resolve: {dedupe: ['vue']},
      build: {target: 'esnext', outDir: path.join(output, 'dist'), emptyOutDir: true},
    });

    const window = new BrowserWindow({
      width: 1200, height: 760, show: false,
      webPreferences: {contextIsolation: true, offscreen: true, backgroundThrottling: false},
    });
    await window.loadFile(path.join(output, 'dist/index.html'));
    const evaluate = source => window.webContents.executeJavaScript(source);

    assert.equal(await evaluate('window.ready'), true);
    assert.equal(await evaluate('window.__mount()'), true, '侧栏面板必须渲染出可滚动的消息容器');

    // 首次挂载：必须已停在底部（游标分页先给最新一页）。
    const initial = await evaluate('window.__metrics()');
    assert.ok(initial.scrollHeight > initial.clientHeight, '夹具必须真的撑出滚动，否则断言无意义');
    assert.equal(initial.distanceToBottom, 0, `进入侧栏必须从底部开始，实际距底 ${initial.distanceToBottom}px`);

    // 关键回归：把视口推到顶部后切换会话，载入完成必须重新落到底。
    const atTop = await evaluate('window.__pushToTop()');
    assert.ok(atTop.distanceToBottom > 0, '前置条件：视口必须已在顶部');

    const switched = await evaluate('window.__switchSession()');
    assert.equal(switched.ok, true, '必须能切到另一条侧栏会话：' + JSON.stringify(switched));

    const after = await evaluate('window.__metrics()');
    assert.equal(after.distanceToBottom, 0,
      `切换侧栏会话后必须从底部开始，实际距底 ${after.distanceToBottom}px`);

    const errors = await evaluate('window.runtimeErrors');
    assert.deepEqual(errors, [], '渲染期间不允许出现运行时错误');

    console.log('侧栏初始落点验证通过：首次挂载与切换会话都停在底部');
    clearTimeout(deadline);
    app.exit(0);
  } catch (error) {
    console.error(error);
    clearTimeout(deadline);
    app.exit(1);
  }
});
