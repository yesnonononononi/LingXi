/**
 * 右键菜单的**行为**冒烟测试（offscreen Electron + 真实 DOM 事件）。
 *
 * 为什么不是只跑单测：单测只证明「算出来的菜单项」对，证明不了「右键真的弹出菜单」——
 * 监听器没挂、Teleport 没渲染、文案没走 i18n、点了菜单项没派发命令，这些全都只在真 DOM 里暴露。
 *
 * 覆盖：右键输入框只弹可用命令（不出现灰项）、正文选区只有复制、空白处不弹、点菜单项派发命令并关闭、
 * Esc / 方向键 + 回车、中英文文案切换、只读输入框只出全选、控制台无错误。
 */
const fs = require('node:fs/promises');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');

const fixture = path.resolve(__dirname, '../node_modules/.tmp/context-menu');
app.setPath('userData', path.join(fixture, 'profile'));
app.on('window-all-closed', () => {});
let window;
const deadline = setTimeout(() => { console.error('超时退出'); app.exit(1); }, 120000);

const fail = message => { throw new Error(message); };

app.whenReady().then(async () => {
  await fs.mkdir(fixture, { recursive: true });
  await fs.writeFile(path.join(fixture, 'App.vue'), `<script setup>
import ContextMenu from '../../../src/components/common/ContextMenu.vue';
import AskAiPopover from '../../../src/components/chat/AskAiPopover.vue';
import { useI18n } from '../../../src/i18n/index';
window.setLocale = value => useI18n().setPreference(value);
// 输入框自己的 keydown 记录：用来证明菜单打开时 Enter 不会漏到输入框（不会误发送）
window.typed = [];
const onKeydown = event => { window.typed.push(event.key); };
window.streamScrollCount = 0;
const onStreamScroll = () => { window.streamScrollCount += 1; };
</script>
<template>
  <div>
    <textarea id="editor" @keydown="onKeydown">hello world</textarea>
    <input id="reader" readonly value="readonly text">
    <p id="prose">可选中正文</p>
    <a id="file-link" class="lx-local-file" role="link" tabindex="0"
       data-local-file-path="D:/repo/ToolCatalog.java" data-local-file-line="145">ToolCatalog.java</a>
    <div id="blank" style="height:80px">空白区域</div>
    <div id="stream-box" style="height:60px;overflow:auto" @scroll="onStreamScroll">
      <div id="stream-content" style="height:240px">流式输出</div>
    </div>
    <ContextMenu />
    <AskAiPopover />
  </div>
</template>`);

  await fs.writeFile(path.join(fixture, 'entry.js'), `import { createApp, nextTick } from 'vue';
import App from './App.vue';
import { AskAiAPI } from '../../../src/services/askAi';
// 问 AI 的后端替身：记录请求原文并回一句话，证明选中内容确实发出去了（成功码是 1）
window.askAiRequests = [];
window.askAiQueries = [];
AskAiAPI.ask = query => { window.askAiRequests.push(query.selection); window.askAiQueries.push({ conversationId: query.conversationId, question: query.question }); return Promise.resolve({ code: 1, data: { conversationId: 'c-smoke', answer: '这是解释' } }); };
AskAiAPI.clear = () => Promise.resolve({ code: 1, data: null });
// 主进程桥接的替身：只记录派发了哪条命令，不碰真实剪贴板
window.commands = [];
window.reveals = [];
window.electronAPI = {
  edit: command => { window.commands.push(command); return Promise.resolve(true); },
  // 「在文件管理器中打开」：只记录请求里的路径，不真的弹系统窗口
  revealFile: request => { window.reveals.push(request.path); return Promise.resolve({ ok: true }); },
};
createApp(App).mount('#app');
window.flush = async () => { await nextTick(); await new Promise(r => setTimeout(r, 60)); };
window.rightClick = selector => {
  const el = document.querySelector(selector);
  if (!el) throw new Error('元素缺失: ' + selector);
  const rect = el.getBoundingClientRect();
  el.dispatchEvent(new MouseEvent('contextmenu', {
    bubbles: true, cancelable: true, clientX: rect.left + 4, clientY: rect.top + 4,
  }));
};
window.selectText = (selector, start, end) => {
  const el = document.querySelector(selector);
  el.focus();
  el.setSelectionRange(start, end);
};
window.menuOpen = () => !!document.querySelector('[role="menu"]');
// 只读正文的选区：真实文档选区，跟输入框的 setSelectionRange 不是一回事
window.selectProse = (start, end) => {
  const node = document.querySelector('#prose').firstChild;
  const range = document.createRange();
  range.setStart(node, start);
  range.setEnd(node, end);
  const selection = window.getSelection();
  selection.removeAllRanges();
  selection.addRange(range);
};
window.askAiText = () => document.querySelector('[data-testid="ask-ai-selection"]')?.getAttribute('title') ?? null;
window.closeAskAi = () => document.querySelector('[data-testid="ask-ai-close"]')?.click();
window.askDisabled = () => document.querySelector('[data-testid="ask-ai-ask"]')?.disabled === true;
window.typeQuestion = text => {
  const el = document.querySelector('[data-testid="ask-ai-question"]');
  if (!el) throw new Error('追问输入框缺失');
  el.value = text;
  el.dispatchEvent(new Event('input', { bubbles: true }));
};
window.clickAsk = () => document.querySelector('[data-testid="ask-ai-ask"]')?.click();
window.turnCount = () => document.querySelectorAll('[data-testid="ask-ai-turn"]').length;
window.clickClear = () => document.querySelector('[data-testid="ask-ai-clear"]')?.click();
window.menuItems = () => Array.from(document.querySelectorAll('[role="menuitem"]'))
  .map(button => ({ command: button.dataset.command, text: button.textContent.trim() }));
window.clickItem = command => {
  const el = document.querySelector('[role="menuitem"][data-command="' + command + '"]');
  if (!el) throw new Error('菜单项缺失: ' + command);
  el.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true }));
};
window.pressKey = key => document.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
window.pressKeyIn = (selector, key) => {
  const el = document.querySelector(selector);
  if (!el) throw new Error('元素缺失: ' + selector);
  el.dispatchEvent(new KeyboardEvent('keydown', { key, bubbles: true, cancelable: true }));
};
window.simulateStreamScroll = () => {
  const box = document.querySelector('#stream-box');
  const content = document.querySelector('#stream-content');
  if (!box || !content) throw new Error('流式滚动容器缺失');
  content.style.height = (parseInt(content.style.height, 10) + 120) + 'px';
  box.scrollTop = box.scrollHeight;
};
window.wheelOn = selector => {
  const el = document.querySelector(selector);
  if (!el) throw new Error('元素缺失: ' + selector);
  el.dispatchEvent(new WheelEvent('wheel', { deltaY: 40, bubbles: true, cancelable: true }));
};
window.ready = true;`);

  await fs.writeFile(path.join(fixture, 'index.html'),
    '<html><head><meta charset="utf-8"></head><body style="margin:0"><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');

  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({
    configFile: false, root: fixture, base: './', plugins: [vue()], logLevel: 'error',
    build: { target: 'esnext', outDir: path.join(fixture, 'dist'), emptyOutDir: true },
  });

  window = new BrowserWindow({
    width: 640, height: 480, show: false,
    webPreferences: { contextIsolation: true, offscreen: true, backgroundThrottling: false },
  });
  const consoleErrors = [];
  window.webContents.on('console-message', event => {
    if (event.level === 'error') consoleErrors.push(event.message);
  });
  await window.loadFile(path.join(fixture, 'dist/index.html'));

  const evaluate = async source => {
    try { return await window.webContents.executeJavaScript(source); }
    catch (error) { throw new Error('渲染进程求值失败: ' + source, { cause: error }); }
  };
  const run = async source => { await evaluate(source); await evaluate('window.flush()'); };
  const assert = (condition, message) => { if (!condition) fail(message); };

  for (let i = 0; i < 200 && !(await evaluate('window.ready === true')); i += 1) {
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  await run(`window.setLocale('zh-CN')`);

  const items = () => evaluate('window.menuItems()');

  // 0. 右键输入框（无选区）：只出粘贴/全选，剪切与复制干脆不出现
  await run(`window.rightClick('#editor')`);
  assert(await evaluate('window.menuOpen()'), '右键输入框后菜单未渲染');
  let menu = await items();
  assert(menu.map(item => item.command).join(',') === 'paste,selectAll', '无选区时菜单项不对: ' + menu.map(item => item.command));
  const pasteItem = menu.find(item => item.command === 'paste');
  assert(pasteItem && pasteItem.text === '粘贴', '文案未走中文 i18n: ' + JSON.stringify(menu));

  // 1. 单选区内右键：四项全出（剪切/复制不再灰，直接出现）
  // 输入框选区不属于文档选区，「问 AI」在这里不出：解释草稿不是它的用途
  await run(`window.rightClick('#editor'); window.selectText('#editor', 0, 5); window.rightClick('#editor')`);
  menu = await items();
  assert(menu.map(item => item.command).join(',') === 'cut,copy,paste,selectAll', '选中文本后菜单项不对: ' + menu.map(item => item.command));

  // 1b. 只读正文里选中一段话：末尾多一项「问 AI」，点了真的把这段字送出去并弹出浮层
  await run(`window.selectProse(0, 3); window.rightClick('#prose')`);
  menu = await items();
  assert(menu.map(item => item.command).join(',') === 'copy,askAi', '正文选区菜单项不对: ' + menu.map(item => item.command));
  assert(menu[1].text === '询问', '「询问」文案未走中文 i18n: ' + menu[1].text);
  await run(`window.clickItem('askAi')`);
  assert(await evaluate('window.askAiRequests.join(",") === "可选中"'), '「问 AI」未把选中原文交给后端: ' + await evaluate('window.askAiRequests.join(",")'));
  assert(await evaluate('window.askAiText() === "可选中"'), '浮层标题不是被选中的原文: ' + await evaluate('window.askAiText()'));

  // 1b-1 连续追问：空输入时「询问」置灰，填上后把追问与对话标识一起发给后端，清除按钮清空对话流
  assert(await evaluate('window.askDisabled()'), '追问框为空时「询问」必须置灰');
  await run(`window.typeQuestion('举个例')`);
  await run(`window.clickAsk()`);
  assert(await evaluate('window.askAiQueries.length === 2'), '追问没有发出去: ' + await evaluate('window.askAiQueries.length'));
  assert(await evaluate('window.askAiQueries[1].conversationId === "c-smoke"'), '续聊必须带上后端发放的对话标识: ' + await evaluate('JSON.stringify(window.askAiQueries[1])'));
  assert(await evaluate('window.askAiQueries[1].question === "举个例"'), '续聊必须带上本轮追问: ' + await evaluate('JSON.stringify(window.askAiQueries[1])'));
  assert(await evaluate('window.turnCount() === 2'), '追问后对话流应展示两轮问答: ' + await evaluate('window.turnCount()'));
  await run(`window.clickClear()`);
  assert(await evaluate('window.turnCount() === 0'), '清除后对话流必须清空: ' + await evaluate('window.turnCount()'));

  await run('window.closeAskAi()');
  assert(await evaluate('window.askAiText()') === null, '点 X 后浮层未关闭');

  // 1c. 选区留在别处、右键落在空白处：不许冒出菜单（否则解释的是上一处的字）
  await run(`window.selectProse(0, 3); window.rightClick('#blank')`);
  assert(await evaluate('window.menuOpen()') === false, '旧选区不该让空白处弹出菜单');

  // 2. 点菜单项：派发命令 + 菜单关闭（先重新打开带选区的输入框菜单）
  await run(`window.selectProse(0, 0); window.rightClick('#editor'); window.selectText('#editor', 0, 5); window.rightClick('#editor')`);
  await run(`window.clickItem('copy')`);
  assert(await evaluate('window.commands.join(",") === "copy"'), '点复制未派发 copy 命令: ' + await evaluate('window.commands.join(",")'));
  assert(await evaluate('window.menuOpen()') === false, '点菜单项后菜单未关闭');

  // 3. 只读输入框（无选区）：只剩全选，剪切/粘贴/复制都不出现
  await run(`window.rightClick('#reader')`);
  menu = await items();
  assert(menu.map(item => item.command).join(',') === 'selectAll', '只读输入框里应只剩全选: ' + menu.map(item => item.command));

  // 4. Esc 关闭
  await run(`window.pressKey('Escape')`);
  assert(await evaluate('window.menuOpen()') === false, 'Esc 未关闭菜单');

  // 5. 方向键 + 回车：先把选区清空，菜单只剩粘贴/全选，首项高亮是粘贴，下移一格到全选
  await run(`window.selectText('#editor', 0, 0); window.rightClick('#editor')`);
  await run(`window.pressKey('ArrowDown')`);
  await run(`window.pressKey('Enter')`);
  assert(await evaluate('window.commands.join(",") === "copy,selectAll"'), '键盘操作未派发 selectAll: ' + await evaluate('window.commands.join(",")'));
  assert(await evaluate('window.menuOpen()') === false, '回车上屏后菜单未关闭');

  // 5b. 菜单打开时的按键不得漏进输入框（Enter 会触发发送），关闭后必须能正常到达
  await run('window.typed.length = 0');
  await run(`window.rightClick('#editor'); window.pressKeyIn('#editor', 'ArrowDown'); window.pressKeyIn('#editor', 'Enter')`);
  assert(await evaluate('window.typed.length') === 0, '菜单打开时按键漏进了输入框: ' + await evaluate('window.typed.join(",")'));
  await run(`window.pressKeyIn('#editor', 'Enter')`);
  assert(await evaluate('window.typed.join(",") === "Enter"'), '菜单关闭后按键未到达输入框（拦截失效）: ' + await evaluate('window.typed.join(",")'));

  // 6. 空白处右键：一条可用命令都没有，不弹菜单
  await run(`window.rightClick('#blank')`);
  assert(await evaluate('window.menuOpen()') === false, '空白处不该弹出全禁用的空壳菜单');

  // 6b. 本地文件链接：只弹「在文件管理器中打开」一项，点了真的把路径交给主进程
  await run(`window.rightClick('#file-link')`);
  assert(await evaluate('window.menuOpen()'), '右键本地文件链接后菜单未渲染');
  menu = await items();
  assert(menu.length === 1, '文件链接菜单必须只有一项，实际 ' + menu.length);
  assert(menu[0].command === 'revealLocalFile', '文件链接菜单项命令不对: ' + menu[0].command);
  assert(menu[0].text === '在文件管理器中打开', '文案未走中文 i18n: ' + menu[0].text);
  await run(`window.clickItem('revealLocalFile')`);
  assert(
    await evaluate('window.reveals.join(",")') === 'D:/repo/ToolCatalog.java',
    '「在文件管理器中打开」未把链接路径交给主进程: ' + await evaluate('window.reveals.join(",")')
  );
  assert(await evaluate('window.menuOpen()') === false, '点文件菜单项后菜单未关闭');

  // 7. 切英文：文案跟着变（先选区让四项全出，一次核完四条文案）
  await run(`window.setLocale('en-US')`);
  await run(`window.rightClick('#editor'); window.selectText('#editor', 0, 5); window.rightClick('#editor')`);
  menu = await items();
  assert(
    menu.map(item => item.text).join('|') === 'Cut|Copy|Paste|Select all',
    '英文文案未生效: ' + JSON.stringify(menu)
  );
  await run(`window.pressKey('Escape')`);

  // 8. 布局变化引发的局部容器 scroll 不得关闭菜单；用户主动滚轮才关闭
  await run(`window.rightClick('#editor')`);
  assert(await evaluate('window.menuOpen()'), '打开菜单失败');
  await run(`window.streamScrollCount = 0; window.simulateStreamScroll()`);
  assert(await evaluate('window.streamScrollCount > 0'), '模拟流式输出未触发 scroll 事件');
  assert(await evaluate('window.menuOpen()'), '布局变化触发的 scroll 不应关闭右键菜单');
  await run(`window.wheelOn('#stream-box')`);
  assert(await evaluate('window.menuOpen()') === false, '用户主动滚轮应关闭右键菜单');

  const realErrors = consoleErrors.filter(message => !message.startsWith('[Vue warn]'));
  assert(realErrors.length === 0, '渲染进程存在控制台错误: ' + realErrors.join(' | '));

  console.log('右键菜单冒烟测试全部通过');
  clearTimeout(deadline);
  app.exit(0);
}).catch(error => {
  console.error(error && error.message ? error.message : error);
  clearTimeout(deadline);
  app.exit(1);
});
