const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const http = require('node:http');
const { app, BrowserWindow, ipcMain, nativeImage, shell } = require('electron');
const { registerFilePreview } = require('../electron/file-preview.cjs');
const { localHostId } = require('../electron/host-identity.cjs');

const output = path.resolve(__dirname, '../node_modules/.tmp/file-preview-smoke');
app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});
let window;
let server;
let stop;
const deadline = setTimeout(() => { console.error('文件预览界面验证超时'); app.exit(1); }, 120000);

async function waitFor(expression) {
  for (let attempt = 0; attempt < 80; attempt++) {
    if (await window.webContents.executeJavaScript(expression)) return;
    await new Promise(resolve => setTimeout(resolve, 100));
  }
  throw new Error('界面未达到预期状态: ' + expression);
}

/** 期望值取 --lx-preview-surface 的解析结果：写死 RGB 在主题调色时会假红。 */
async function resolvePanelSurface(window) {
  return window.webContents.executeJavaScript(`(() => {
    const panel = document.querySelector(".file-preview-panel");
    const token = getComputedStyle(panel).getPropertyValue("--lx-preview-surface").trim();
    const probe = document.createElement("span");
    probe.style.color = token || "#000";
    document.body.append(probe);
    const resolved = getComputedStyle(probe).color;
    probe.remove();
    return resolved;
  })()`);
}

app.whenReady().then(async () => {
  await fs.mkdir(output, { recursive: true });
  const workspace = path.join(output, 'workspace');
  await fs.mkdir(workspace, { recursive: true });
  const content = await fs.readFile(path.resolve(__dirname, '../../src/main/java/com/summit/dp/shared/config/MybatisPlusConfig.java'), 'utf8');
  await fs.writeFile(path.join(workspace, 'MybatisPlusConfig.java'), content);
  await fs.writeFile(path.join(workspace, 'docker-compose.yml'), 'services:\n  app:\n    image: lingxi:latest\n');
  await fs.writeFile(path.join(workspace, 'README.md'), '# LingXi 预览\n\n这是 **Markdown** 文档。\n\n| 列A | 列B |\n| --- | --- |\n| 1 | 2 |\n');
  // 行定位验证需要「一屏放不下」的文件，否则滚不滚都看不出差别。
  const longFile = path.join(workspace, 'long-file.ts');
  await fs.writeFile(longFile, Array.from({ length: 200 }, (_, index) => `const line${index + 1} = ${index + 1};`).join('\n') + '\n');
  // 模型在正文里给本机绝对路径链接：前导斜杠那种写法（`/D:/...`）必须能被还原。
  const longFileHref = '/' + longFile.replace(/\\/g, '/');
  const linkContent = `代码在 [预览长文件](${longFileHref}:150)，也已经提过 [改到第 150 行](${longFileHref}:150)，`
    + `外链 [示例站点](https://example.com/demo)。`;
  // 正文里的本地图片：语序与提示词里给模型的示例一致（`![说明](/绝对路径)`）。
  // 尺寸必须**大于预览面板内容区**：原图小于容器时，放大档只会在容器内变大，
  // flex 布局把 width 压回容器宽的老坑（放大被吞掉）就测不出来。
  const shotFile = path.join(workspace, 'shot.png');
  const shotSeed = nativeImage.createFromBuffer(Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
    'base64'));
  await fs.writeFile(shotFile, shotSeed.resize({width: 1600, height: 1000}).toPNG());
  const shotHref = '/' + shotFile.replace(/\\/g, '/');
  const imageContent = `截图如下 ![首页截图](${shotHref}) 仅此一张。`;
  // 假后端要能证明自己就在本机：文件预览靠两端机器标识相等判定同机，不看地址回环。
  const identity = {instanceId: 'smoke-instance', fingerprint: 'smoke-fingerprint', hostId: await localHostId()};
  server = http.createServer((request, response) => {
    const data = request.url === '/remote/identity' ? identity
      : request.url === '/config/current' ? { type: 'LOCAL' }
        : request.url.startsWith('/session/') ? { workspaceId: '100' }
          : { hostDir: workspace };
    response.writeHead(200, { 'Content-Type': 'application/json' });
    response.end(JSON.stringify({ code: 1, data }));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = 'http://127.0.0.1:' + server.address().port;
  const source = `<script setup>
import { provide } from 'vue';

import FilePreviewPanel from '../../../src/components/chat/FilePreviewPanel.vue';
import AskAiPopover from '../../../src/components/chat/AskAiPopover.vue';
import ChatMessageItem from '../../../src/components/chat/ChatMessageItem.vue';
import { useFilePreview } from '../../../src/composables/useFilePreview';
import { useTheme } from '../../../src/composables/useTheme';
import { FILE_PREVIEW_KEY } from '../../../src/types/filePreview';
import { AgentToolName } from '../../../src/utils/toolNames';
import '../../../src/style.css';
localStorage.setItem('lingxi_api_base_url', ${JSON.stringify(base)});
// 面板配色已改为消费 --lx-preview-* 令牌，令牌随文档主题翻转：夹具必须走真实主题通道
// （useTheme 会同时写 <html> 的 class / data-theme 与主题服务），只给 <main> 挂 .dark 时
// 令牌永远停在暗色默认，亮色断言等于没测。
const { isDark: dark, setTheme } = useTheme();
const state = useFilePreview();
const { fileTabs, activeFileId, filePreviewOpen, closeFileTab, refreshFile, runFileAction } = state;
provide(FILE_PREVIEW_KEY, state.openFilePreview);
window.previewDemo = { ...state, setDark: value => setTheme(value ? 'dark' : 'light') };
// 源码视图改成 shiki + DOM 渲染后没有编辑器实例了，探针直接读 DOM。
window.previewProbe = () => {
  const container = document.querySelector('.code-text');
  const lines = [...document.querySelectorAll('.code-text .code-line')];
  return {
    text: lines.map(line => line.querySelector('.code-cell').textContent).join('\\n'),
    scrollTop: container ? container.scrollTop : 0,
    height: container ? container.clientHeight : 0,
    lineCount: lines.length,
    colored: document.querySelectorAll('.code-text .code-cell span[style*="color"]').length,
    flash: !!document.querySelector('.code-line.is-flash'),
  };
};
window.previewSetScrollTop = value => { const container = document.querySelector('.code-text'); if (container) container.scrollTop = value; };
const message = { id: 'demo-message', role: 'assistant', content: '', timestamp: Date.now(), isComplete: false, toolCalls: [{ id: 'demo-tool', toolName: AgentToolName.ReadFile, args: { path: 'MybatisPlusConfig.java' }, status: 'success', timestamp: Date.now() }] };
const linkMessage = { id: 'link-message', role: 'assistant', content: ${JSON.stringify(linkContent)}, timestamp: Date.now(), isComplete: true, toolCalls: [] };
const imageMessage = { id: 'image-message', role: 'assistant', content: ${JSON.stringify(imageContent)}, timestamp: Date.now(), isComplete: true, toolCalls: [] };
</script>
<template>
  <main :class="{ dark }" style="display:flex;height:100vh;background:#f7f7f9">
    <section style="flex:1;min-width:0;padding:48px 32px">
      <h1 style="font-size:22px;margin-bottom:28px;color:#6366f1">LX · 文件预览</h1>
      <ChatMessageItem :message="message" sessionId="101" :isDark="dark" />
      <ChatMessageItem :message="linkMessage" sessionId="101" :isDark="dark" />
      <ChatMessageItem :message="imageMessage" sessionId="101" :isDark="dark" />
    </section>
    <!-- 挂载方式必须跟生产一致（ChatView：常驻挂载 + :visible 驱动滑动）。全局 v-show 会把
         “关不掉”这类回归一起藏住：display:none 下宽度总是 0，看不出收起动画被 CSS 压掉。 -->
    <FilePreviewPanel v-if="fileTabs.length" :visible="filePreviewOpen" :tabs="fileTabs" :activeId="activeFileId" :isDark="dark"
      :sessionId="'101'"
      :sessionOptions="[{id: '101', name: '当前对话'}, {id: '102', name: '另一个对话'}]"
      @activate="activeFileId = $event" @closeTab="closeFileTab" @close="filePreviewOpen = false"
      @refresh="refreshFile" @open="runFileAction('open')" @reveal="runFileAction('reveal')" />
    <!-- 全站唯一的问 AI 浮层：真实 App 里挂在 App.vue，夹具照抄这条挂载关系 -->
    <AskAiPopover />
  </main>
</template>`;
  await fs.writeFile(path.join(output, 'App.vue'), source);
  await fs.writeFile(path.join(output, 'entry.js'), `import { createApp } from 'vue';
import App from './App.vue';
import { AskAiAPI } from '../../../src/services/askAi';
// 问 AI 的后端替身：记录请求并回一句话，证明带出去的是选中的那段代码（成功码是 1）
window.askAiRequests = [];
AskAiAPI.ask = query => { window.askAiRequests.push(query); return Promise.resolve({ code: 1, data: { conversationId: 'c-smoke', answer: '这段是分页插件' } }); };
createApp(App).mount('#app');`);
  // 语言偏好必须在模块求值前落到 localStorage：i18n 在 import 期就读它，写在 App.vue 里已经太晚。
  // 不钉住的话断言用的中文 title 取决于这台机器的 navigator.language，测试会随机器红绿。
  await fs.writeFile(path.join(output, 'index.html'), '<!doctype html><html><head><meta charset="utf-8"><script>localStorage.setItem("lingxi-locale","zh-CN");localStorage.setItem("lingxi-theme","light");</script></head><body style="margin:0"><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({ configFile: false, root: output, base: './', plugins: [vue()], logLevel: 'error', build: { outDir: path.join(output, 'dist'), emptyOutDir: true } });
  window = new BrowserWindow({ width: 1400, height: 900, show: false, webPreferences: { preload: path.resolve(__dirname, '../electron/preload.cjs'), nodeIntegration: false, contextIsolation: true, backgroundThrottling: false, offscreen: true } });
  window.webContents.on('console-message', event => { if (event.level === 'error') console.error('预览页面:', event.message); });
  const remoteRequests = [];
  window.webContents.session.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => {
    const remote = !details.url.startsWith(base + '/');
    if (remote) remoteRequests.push(details.url);
    callback({ cancel: remote });
  });
  stop = registerFilePreview({ ipcMain, shell, getWindow: () => window });
  ipcMain.handle('window:set-titlebar-theme', () => {});
  await window.loadFile(path.join(output, 'dist/index.html'));
  // 打开面板走状态层直调：工具行的「预览文件」按钮已改名，而本测试验的是面板行为
  // （滑动、配色、行评论、窄窗收起），不是那个入口按钮的文案。
  await window.webContents.executeJavaScript('window.previewDemo.openFilePreview({ sessionId: "101", path: "MybatisPlusConfig.java" })');
  await waitFor('window.previewProbe().text.includes("MybatisPlusConfig")');
  await waitFor('window.previewProbe().lineCount > 10');
  const initial = await window.webContents.executeJavaScript('({ tabs: document.querySelectorAll("[role=tab]").length, code: window.previewProbe().text, gutter: !!document.querySelector(".code-text .code-no"), colored: window.previewProbe().colored, selectable: getComputedStyle(document.querySelector(".code-text")).userSelect })');
  assert.equal(initial.tabs, 1);
  assert.match(initial.code, /MybatisPlusConfig/);
  assert.equal(initial.gutter, true);
  // Java 关键字必须拿到颜色：整屏纯黑就是着色没生效。
  assert.ok(initial.colored > 0);
  assert.equal(initial.selectable, 'text');
  await window.webContents.executeJavaScript('window.previewDemo.openFilePreview({ sessionId: "101", path: "MybatisPlusConfig.java" })');
  assert.equal(await window.webContents.executeJavaScript('document.querySelectorAll("[role=tab]").length'), 1);
  await window.webContents.executeJavaScript('window.previewDemo.openFilePreview({ sessionId: "101", path: "docker-compose.yml" })');
  await waitFor('window.previewProbe().text.includes("services:")');
  assert.equal(await window.webContents.executeJavaScript('document.querySelectorAll("[role=tab]").length'), 2);
  await fs.writeFile(path.join(workspace, 'docker-compose.yml'), 'services:\n  refreshed:\n    image: lingxi:updated\n');
  await waitFor('window.previewProbe().text.includes("lingxi:updated")');
  await window.webContents.executeJavaScript('document.querySelector("[role=tab]").click()');
  await waitFor('window.previewProbe().text.includes("MybatisPlusConfig")');
  await new Promise(resolve => setTimeout(resolve, 200));
  assert.equal(await window.webContents.executeJavaScript('window.previewProbe().height > 300'), true);
  assert.equal(await window.webContents.executeJavaScript('getComputedStyle(document.querySelector(".file-preview-panel")).backgroundColor'), await resolvePanelSurface(window));
  await fs.writeFile(path.join(output, 'light.png'), (await window.webContents.capturePage()).toPNG());
  await window.webContents.executeJavaScript('window.previewDemo.setDark(true)');
  await waitFor('!!document.querySelector(".file-preview-panel.is-dark")');
  await waitFor('window.previewProbe().colored > 0');
  assert.equal(await window.webContents.executeJavaScript('getComputedStyle(document.querySelector(".file-preview-panel")).backgroundColor'), await resolvePanelSurface(window));
  await new Promise(resolve => setTimeout(resolve, 200));
  await fs.writeFile(path.join(output, 'dark.png'), (await window.webContents.capturePage()).toPNG());

  /* ---------------- 行评论：行首 + 触发内联框 + Esc 取消 + 划选区间自动检测 + 气泡回看 + 送审栏 ---------------- */
  const inlineAddCheck = await window.webContents.executeJavaScript(`(async () => {
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    const lines = [...document.querySelectorAll('.code-line')];
    const addBtn = lines[0]?.querySelector('[data-testid=code-line-add]');
    addBtn?.click();
    await wait(150);
    const editor = document.querySelector('[data-testid=inline-line-comment]');
    const afterLine1 = lines[0]?.nextElementSibling === editor;
    const hasOldRangeInputs = Boolean(
      document.querySelector('[data-testid=line-comment-start]') ||
      document.querySelector('[data-testid=line-comment-end]')
    );
    const saveText = document.querySelector('[data-testid=line-comment-save]')?.textContent.trim() ?? '';
    const cancelText = document.querySelector('[data-testid=line-comment-cancel]')?.textContent.trim() ?? '';
    const input = document.querySelector('[data-testid=line-comment-input]');
    input?.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true, cancelable: true}));
    await wait(120);
    return {
      opened: Boolean(editor),
      afterLine1,
      hasOldRangeInputs,
      saveText,
      cancelText,
      closedOnEsc: !document.querySelector('[data-testid=inline-line-comment]'),
      panelStillOpen: !document.querySelector('.file-preview-panel')?.classList.contains('is-closed'),
    };
  })()`);
  assert.equal(inlineAddCheck.opened, true, '点击行首 + 必须打开内联评论框');
  assert.equal(inlineAddCheck.afterLine1, true, '内联评论框必须直接嵌在目标行正下方');
  assert.equal(inlineAddCheck.hasOldRangeInputs, false, '旧的起始行/结束行输入框必须已移除');
  assert.equal(inlineAddCheck.saveText, '添加');
  assert.equal(inlineAddCheck.cancelText, '取消');
  assert.equal(inlineAddCheck.closedOnEsc, true, 'Esc 必须关闭内联评论框');
  assert.equal(inlineAddCheck.panelStillOpen, true, '内联评论框内按 Esc 不得误关预览面板');

  const lineComment = await window.webContents.executeJavaScript(`(async () => {
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    const lines = [...document.querySelectorAll('.code-line')];

    // 1) 无选区单行右键：菜单文案改为「评论」
    lines[2].dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true, clientX: 120, clientY: 120}));
    await wait(100);
    const singleMenuItems = [...document.querySelectorAll('.code-line-menu-item')].map(node => node.textContent.trim());
    window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true, cancelable: true}));
    await wait(100);

    // 2) 划选第 3 到第 5 行（故意把选区 end 放到第 6 行 .code-cell offset 0，验证尾行 0 字符边界修正）
    const startCell = lines[2].querySelector('.code-cell');
    const boundaryNextCell = lines[5].querySelector('.code-cell');
    const sel = window.getSelection();
    sel.removeAllRanges();
    const domRange = document.createRange();
    domRange.setStart(startCell, 0);
    domRange.setEnd(boundaryNextCell, 0);
    sel.addRange(domRange);

    // 2a) 选区外右键第 1 行：必须回落单行，不带 (3-5)
    lines[0].dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true, clientX: 120, clientY: 120}));
    await wait(100);
    const outsideMenuItems = [...document.querySelectorAll('.code-line-menu-item')].map(node => node.textContent.trim());
    window.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true, cancelable: true}));
    await wait(100);

    // 2b) 选区内右键第 4 行：自动检测出 3-5 区间
    lines[3].dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true, clientX: 120, clientY: 160}));
    await wait(100);
    const rangeMenuItems = [...document.querySelectorAll('.code-line-menu-item')].map(node => node.textContent.trim());
    document.querySelector('.code-line-menu-item').click();
    await wait(150);

    const editingCount = document.querySelectorAll('.code-line.is-editing').length;
    const editor = document.querySelector('[data-testid=inline-line-comment]');
    const afterLine5 = lines[4]?.nextElementSibling === editor;
    const input = document.querySelector('[data-testid=line-comment-input]');
    input.value = '这三行整块删掉';
    input.dispatchEvent(new Event('input', {bubbles: true}));
    await wait(80);
    return {
      singleMenuItems,
      outsideMenuItems,
      rangeMenuItems,
      editingCount,
      afterLine5,
    };
  })()`);
  assert.deepEqual(lineComment.singleMenuItems, ['评论', '复制该行', '复制位置', '询问']);
  assert.deepEqual(lineComment.outsideMenuItems, ['评论', '复制该行', '复制位置', '询问']);
  assert.deepEqual(lineComment.rangeMenuItems, ['评论 (3-5)', '复制该行', '复制位置', '询问']);
  assert.equal(lineComment.editingCount, 3, '3-5 区间内正在编辑的每一行都要高亮');
  assert.equal(lineComment.afterLine5, true, '多行评论的内联框必须嵌在区间末行（第 5 行）正下方');
  await fs.writeFile(path.join(output, 'inline-comment-editor.png'), (await window.webContents.capturePage()).toPNG());

  const lineCommentResult = await window.webContents.executeJavaScript(`(async () => {
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    window.getSelection()?.removeAllRanges();
    document.querySelector('[data-testid=line-comment-save]').click();
    await wait(150);
    // 已评论的区间在第一行长出图标：点它必须回到那条评论（内容回显且有删除按钮）
    const marks = document.querySelectorAll('[data-testid=code-comment-mark]');
    marks[0]?.click();
    await wait(150);
    const reopened = document.querySelector('[data-testid=line-comment-input]')?.value ?? '';
    const hasRemove = Boolean(document.querySelector('[data-testid=line-comment-remove]'));
    const editSaveText = document.querySelector('[data-testid=line-comment-save]')?.textContent.trim() ?? '';
    document.querySelector('[data-testid=line-comment-save]').click();
    await wait(150);
    return {
      bar: document.querySelector('[data-testid=line-review-bar]')?.textContent ?? '',
      commented: document.querySelectorAll('.code-line.is-commented').length,
      markCount: marks.length,
      reopened,
      hasRemove,
      editSaveText,
    };
  })()`);
  assert.equal(lineCommentResult.commented, 3, '区间内每一行都要点亮');
  assert.equal(lineCommentResult.markCount, 1, '图标只长在区间第一行');
  assert.equal(lineCommentResult.reopened, '这三行整块删掉');
  assert.equal(lineCommentResult.hasRemove, true, '编辑已有评论时必须提供删除按钮');
  assert.equal(lineCommentResult.editSaveText, '保存');
  assert.ok(lineCommentResult.bar.includes('1 条行评论'));
  /* 行菜单「问 AI」：选中一段代码再右键，浮层必须解释选中的那段，并带上文件内上下文 */
  const lineAskAi = await window.webContents.executeJavaScript(`(async () => {
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    window.getSelection()?.removeAllRanges();
    const lines = [...document.querySelectorAll('.code-line')];
    const cell = lines[9].querySelector('.code-cell');
    const text = cell.firstChild;
    const range = document.createRange();
    range.setStart(text, 0);
    range.setEnd(text, Math.min(20, text.textContent.length));
    const sel = window.getSelection();
    sel.removeAllRanges();
    sel.addRange(range);
    const selected = sel.toString().trim();
    lines[9].dispatchEvent(new MouseEvent('contextmenu', {bubbles: true, cancelable: true, clientX: 200, clientY: 240}));
    await wait(100);
    const askItem = document.querySelector('[data-testid=line-menu-ask-ai]');
    const hasItem = Boolean(askItem);
    askItem?.click();
    await wait(200);
    return {
      selected,
      hasItem,
      menuClosed: document.querySelectorAll('.code-line-menu').length === 0,
      request: window.askAiRequests[0] ?? null,
      title: document.querySelector('[data-testid=ask-ai-selection]')?.getAttribute('title') ?? null,
      body: document.querySelector('[data-testid=ask-ai-body]')?.textContent ?? '',
      error: document.querySelector('[data-testid=ask-ai-error]')?.textContent ?? '',
    };
  })()`);
  assert.equal(lineAskAi.hasItem, true, '行菜单必须有「问 AI」入口');
  assert.equal(lineAskAi.menuClosed, true, '点「问 AI」后行菜单必须收起');
  assert.equal(lineAskAi.request?.selection, lineAskAi.selected, '问 AI 请求必须是选中的那段代码: ' + JSON.stringify(lineAskAi.request));
  assert.equal(lineAskAi.request?.sourceKind, 'code', '来源必须是 code，后端据此调整措辞');
  assert.equal(lineAskAi.request?.fileName, 'MybatisPlusConfig.java', '必须带上文件名，模型才能判断语言与用途');
  assert.ok((lineAskAi.request?.nearbyText ?? '').includes('PaginationInnerInterceptor'), '必须带文件内邻近行作语境');
  assert.ok(/\n?> \d+ \|/.test(lineAskAi.request?.nearbyText ?? ''), '邻近行要带行号并标出选区: ' + JSON.stringify(lineAskAi.request?.nearbyText));
  assert.equal(lineAskAi.title, lineAskAi.selected, '浮层标题必须是被选中的原文');
  assert.ok(lineAskAi.body.includes('分页插件'), '浮层必须显示模型回复，实际: ' + JSON.stringify(lineAskAi.body) + ' error=' + JSON.stringify(lineAskAi.error));
  await window.webContents.executeJavaScript(`document.querySelector('[data-testid=ask-ai-close]')?.click()`);

  /* 送审目标下拉：换成全站下拉外壳后，浮层必须是 listbox 且能选中另一条会话 */
  const sessionPicker = await window.webContents.executeJavaScript(`(async () => {
    const wait = ms => new Promise(resolve => setTimeout(resolve, ms));
    const trigger = document.querySelector('[data-testid=line-review-session]');
    const role = trigger?.getAttribute('role') ?? '';
    const before = trigger?.textContent.trim() ?? '';
    trigger.click();
    await wait(200);
    const options = [...document.querySelectorAll('[role=listbox] [role=option]')].map(node => node.textContent.trim());
    document.querySelector('[role=listbox] [role=option][data-value="102"]')?.click();
    await wait(200);
    return {role, before, options, after: trigger.textContent.trim()};
  })()`);
  assert.equal(sessionPicker.role, 'combobox');
  assert.equal(sessionPicker.before, '当前对话');
  assert.deepEqual(sessionPicker.options, ['当前对话', '另一个对话']);
  assert.equal(sessionPicker.after, '另一个对话');
  // 截图留档：送审栏与弹出的目标会话浮层长什么样，肉眼看一眼就知道有没有回退成系统下拉
  await window.webContents.executeJavaScript(`(async () => {
    document.querySelector('[data-testid=line-review-session]').click();
    await new Promise(resolve => setTimeout(resolve, 250));
  })()`);
  await fs.writeFile(path.join(output, 'line-comment.png'), (await window.webContents.capturePage()).toPNG());
  await window.webContents.executeJavaScript(`document.querySelector('[data-testid=line-review-session]').click()`);
  console.log('行评论验证通过: 行右键菜单、行原文回显、行图标回看评论、送审栏与目标会话下拉');
  await window.webContents.executeJavaScript('document.querySelector(\'button[aria-label="最大化预览"]\').click()');
  await waitFor('!!document.querySelector(".file-preview-panel.is-maximized")');
  await window.webContents.executeJavaScript('document.querySelector(\'button[aria-label="关闭 MybatisPlusConfig.java"]\').click()');
  await waitFor('document.querySelectorAll("[role=tab]").length === 1');
  await fs.unlink(path.join(workspace, 'docker-compose.yml'));
  await waitFor('document.querySelector("[role=alert]")?.textContent.includes("文件不存在")');
  await window.webContents.executeJavaScript('document.querySelector(\'button[aria-label="关闭 docker-compose.yml"]\').click()');
  assert.deepEqual(remoteRequests, []);
  console.log('源码视图验证通过: 离线加载、行号、可选中、shiki 着色、多标签、自动刷新、主题');

  /* ---------------- 正文里的本地文件链接：样式、点击、行定位 ---------------- */
  await waitFor('!!document.querySelector(".lx-local-file")');
  const localLink = await window.webContents.executeJavaScript(`(() => {
    const links = [...document.querySelectorAll('.lx-local-file')];
    const link = links[0];
    const mentioned = links[1];
    const external = [...document.querySelectorAll('.markdown-body a')].find(node => node.textContent.includes('示例站点'));
    return {
      href: link.getAttribute('href'),
      target: link.getAttribute('target'),
      text: link.textContent.trim(),
      title: link.getAttribute('title'),
      path: link.getAttribute('data-local-file-path'),
      line: link.getAttribute('data-local-file-line'),
      icon: !!link.querySelector('.lx-local-file-icon'),
      decoration: getComputedStyle(link).textDecorationLine,
      badge: getComputedStyle(link, '::after').content,
      mentionedBadge: mentioned.getAttribute('data-local-file-line-badge'),
      mentionedAfter: getComputedStyle(mentioned, '::after').content,
      externalHref: external?.getAttribute('href') ?? null,
    };
  })()`);
  // 本地文件链接不能带 href/target：带了中键与 Ctrl+点击就会另开一个 Electron 窗口。
  assert.equal(localLink.href, null);
  assert.equal(localLink.target, null);
  assert.equal(localLink.text, '预览长文件');
  assert.equal(localLink.icon, true);
  assert.equal(localLink.decoration, 'none');
  assert.equal(localLink.path, longFile.replace(/\\/g, '/'));
  assert.equal(localLink.line, '150');
  assert.equal(localLink.title, longFile.replace(/\\/g, '/') + ':150');
  // 链接文本没写行号 → 界面补徽标；已经写了 → 不重复显示（文案随语言，只断言含行号数字）。
  assert.match(localLink.badge, /150/);
  assert.equal(localLink.mentionedBadge, null);
  assert.equal(localLink.mentionedAfter, 'none');
  // 非本地链接保持原样：外链仍然可跳转。
  assert.equal(localLink.externalHref, 'https://example.com/demo');

  assert.equal(await window.webContents.executeJavaScript('window.previewDemo.filePreviewOpen.value'), false);
  await window.webContents.executeJavaScript('document.querySelector(".lx-local-file").click()');
  // 同一个文件只应有一个标签：链接被点击多次不能越开越多。
  assert.equal(await window.webContents.executeJavaScript('document.querySelectorAll("[role=tab]").length'), 1);
  await waitFor('document.querySelector(".code-line.is-flash .code-no")?.textContent === "150"');
  // 定位必须真的把视图滚过去，而不是只标一行：150 行在首屏之外。
  assert.equal(await window.webContents.executeJavaScript('window.previewProbe().scrollTop > 0'), true);

  // 再点一次同一个链接：滚动位置先归零，仍要能回到那一行（行定位请求必须可重入）。
  await window.webContents.executeJavaScript('window.previewSetScrollTop(0)');
  await waitFor('window.previewProbe().scrollTop === 0');
  await window.webContents.executeJavaScript('document.querySelector(".lx-local-file").click()');
  await waitFor('window.previewProbe().scrollTop > 0');

  // 键盘：链接自身可聚焦，Enter 走同一条通路。
  await window.webContents.executeJavaScript(`(() => {
    window.previewSetScrollTop(0);
    const link = document.querySelector('.lx-local-file');
    link.focus();
    link.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }));
  })()`);
  await waitFor('window.previewProbe().scrollTop > 0');
  assert.deepEqual(remoteRequests, []);
  console.log('本地文件链接验证通过: 文件图标、无 href/下划线、tooltip 全路径、点击与键盘唤起预览并定位 150 行、重复点击可重定位');

  /* ---------------- 正文里的本地图片：渲染成可点击图框，点击开预览面板 ---------------- */
  await waitFor('!!document.querySelector(".lx-local-image-frame")');
  // 图片字节要过主进程读盘后回填 src：等 blob 出现在 DOM 上，才说明 hydration 真的跑通了
  await waitFor('!!document.querySelector(".lx-local-image-frame img[src^=\\"blob:\\"]")');
  const localImage = await window.webContents.executeJavaScript(`(() => {
    const frame = document.querySelector('.lx-local-image-frame');
    const image = frame.querySelector('img');
    return {
      role: frame.getAttribute('role'),
      tabindex: frame.getAttribute('tabindex'),
      path: frame.getAttribute('data-local-file-path'),
      menuTarget: frame.hasAttribute('data-lx-image-menu'),
      menuName: frame.getAttribute('data-lx-image-name'),
      caption: frame.querySelector('.lx-local-image-caption')?.textContent?.trim(),
      src: image.getAttribute('src'),
      naturalWidth: image.naturalWidth,
    };
  })()`);
  assert.equal(localImage.role, 'link', '图片框要能被键盘选中，和无 href 的本地文件链接同一套语义');
  assert.equal(localImage.tabindex, '0');
  assert.equal(localImage.path, shotFile.replace(/\\/g, '/'));
  assert.equal(localImage.menuTarget, true, '右键菜单靠这个属性认出「落在可操作的图片上」');
  assert.equal(localImage.menuName, 'shot.png');
  assert.equal(localImage.caption, 'shot.png');
  assert.match(localImage.src, /^blob:/);
  assert.equal(localImage.naturalWidth, 1600, 'src 必须是真图片字节，不是占位');

  // 点击 → 右侧预览面板打开同一张图（与本地文件链接同一个入口）
  await window.webContents.executeJavaScript('document.querySelector(".lx-local-image-frame").click()');
  await waitFor('!!document.querySelector(\'[data-testid="file-image-preview"] img[src^="blob:"]\')');
  const imageTab = await window.webContents.executeJavaScript(`(() => ({
    tabs: document.querySelectorAll('[role=tab]').length,
    footer: document.querySelector('.preview-status')?.textContent ?? '',
    bodyHasSourceButton: !!document.querySelector('[data-testid="file-preview-source-btn"]'),
  }))()`);
  assert.equal(imageTab.tabs, 2, '图片标签与先前打开的文件标签并存，不会互相顶掉');
  assert.match(imageTab.footer, /image\/png/, '图片标签的状态栏应当报 mime 而不是字符编码');
  assert.equal(imageTab.bodyHasSourceButton, false, '图片不能出现源码/差异档位开关');

  // 默认「适应窗口」：整张图必须落在内容区里，不许被裁掉半边（grid + 百分比 max-height 的老坑）
  const fitState = await window.webContents.executeJavaScript(`(() => {
    const box = document.querySelector('[data-testid="file-image-preview"]').getBoundingClientRect();
    const image = document.querySelector('[data-testid="file-image-preview"] img').getBoundingClientRect();
    return {
      label: document.querySelector('[data-testid="file-preview-zoom-label"]').textContent.trim(),
      zoomed: document.querySelector('[data-testid="file-image-preview"]').classList.contains('is-zoomed'),
      fitsHeight: image.height <= box.height + 1,
      fitsWidth: image.width <= box.width + 1,
      width: Math.round(image.width),
    };
  })()`);
  assert.equal(fitState.label, '适应窗口');
  assert.equal(fitState.zoomed, false);
  assert.equal(fitState.fitsHeight, true, '适应窗口下图片高度不得超过内容区');
  assert.equal(fitState.fitsWidth, true);

  // 放大：切到像素档、宽度变大并真的溢出容器，标签变成百分比；点标签回到适应窗口
  await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-zoom-in"]\').click()');
  await waitFor('document.querySelector(\'[data-testid="file-image-preview"]\').classList.contains("is-zoomed")');
  await new Promise(resolve => setTimeout(resolve, 120));
  const zoomedState = await window.webContents.executeJavaScript(`(() => {
    const container = document.querySelector('[data-testid="file-image-preview"]');
    const box = container.getBoundingClientRect();
    const image = container.querySelector('img').getBoundingClientRect();
    return {
      label: document.querySelector('[data-testid="file-preview-zoom-label"]').textContent.trim(),
      width: Math.round(image.width),
      boxWidth: Math.round(box.width),
      scrollWidth: Math.round(container.scrollWidth),
      centerX: Math.round((image.left + image.width / 2) - (box.left + container.clientWidth / 2)),
      centerY: Math.round((image.top + image.height / 2) - (box.top + container.clientHeight / 2)),
    };
  })()`);
  assert.match(zoomedState.label, /%$/, '放大后标签要显示当前百分比');
  assert.ok(zoomedState.width > fitState.width, '放大必须真的变宽');
  assert.ok(zoomedState.width > zoomedState.boxWidth, '放大超过容器时图片必须真的溢出（flex-shrink 会把它压回容器宽）');
  assert.ok(zoomedState.scrollWidth > zoomedState.boxWidth, '溢出后容器要能横向滚到边角');
  // 放大后视口中心必须仍压在图片中心：否则图从左上角长出来，越放越偏
  assert.ok(Math.abs(zoomedState.centerX) <= 2, `放大要以视口中心为锚点：横向偏心 ${zoomedState.centerX}px`);
  assert.ok(Math.abs(zoomedState.centerY) <= 2, `放大要以视口中心为锚点：纵向偏心 ${zoomedState.centerY}px`);

  // 缩小到远小于容器：必须围绕中心等比缩小（居中），不是贴在左上角
  await window.webContents.executeJavaScript(`(() => {
    const out = document.querySelector('[data-testid="file-preview-zoom-out"]');
    for (let i = 0; i < 8; i++) out.click();
  })()`);
  const shrunkState = await window.webContents.executeJavaScript(`(() => {
    const box = document.querySelector('[data-testid="file-image-preview"]').getBoundingClientRect();
    const image = document.querySelector('[data-testid="file-image-preview"] img').getBoundingClientRect();
    return {
      label: document.querySelector('[data-testid="file-preview-zoom-label"]').textContent.trim(),
      leftGap: Math.round(image.left - box.left),
      rightGap: Math.round(box.right - image.right),
      topGap: Math.round(image.top - box.top),
      bottomGap: Math.round(box.bottom - image.bottom),
      width: Math.round(image.width),
    };
  })()`);
  assert.ok(shrunkState.width < fitState.width, '缩到最后必须比适应窗口更小');
  assert.ok(Math.abs(shrunkState.leftGap - shrunkState.rightGap) <= 2,
    `水平方向要居中：左 ${shrunkState.leftGap} / 右 ${shrunkState.rightGap}`);
  assert.ok(Math.abs(shrunkState.topGap - shrunkState.bottomGap) <= 2,
    `垂直方向要居中：上 ${shrunkState.topGap} / 下 ${shrunkState.bottomGap}`);

  await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-zoom-label"]\').click()');
  await waitFor('!document.querySelector(\'[data-testid="file-image-preview"]\').classList.contains("is-zoomed")');
  assert.equal(
    await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-zoom-label"]\').textContent.trim()'),
    '适应窗口'
  );
  console.log('本地图片验证通过: 图框、blob 回填、点击打开预览面板图片标签、适应窗口与缩放');
  assert.deepEqual(remoteRequests, []);

  /* ---------------- Markdown 文件：默认渲染预览，支持与源码互相切换 ---------------- */
  await window.webContents.executeJavaScript('window.previewDemo.openFilePreview({ sessionId: "101", path: "README.md" })');
  await waitFor('!!document.querySelector(\'[data-testid="file-markdown-preview"] h1\')');
  const mdState = await window.webContents.executeJavaScript(`(() => ({
    heading: document.querySelector('[data-testid="file-markdown-preview"] h1')?.textContent?.trim(),
    strong: document.querySelector('[data-testid="file-markdown-preview"] strong')?.textContent?.trim(),
    hasTable: !!document.querySelector('[data-testid="file-markdown-preview"] table'),
    previewPressed: document.querySelector('[data-testid="file-preview-markdown-btn"]')?.getAttribute('aria-pressed'),
    sourcePressed: document.querySelector('[data-testid="file-preview-source-btn"]')?.getAttribute('aria-pressed'),
  }))()`);
  assert.equal(mdState.heading, 'LingXi 预览');
  assert.equal(mdState.strong, 'Markdown');
  assert.equal(mdState.hasTable, true);
  assert.equal(mdState.previewPressed, 'true');
  assert.equal(mdState.sourcePressed, 'false');

  await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-source-btn"]\').click()');
  await waitFor('!document.querySelector(\'[data-testid="file-markdown-preview"]\')');
  await waitFor('window.previewProbe().text.includes("# LingXi 预览")');
  assert.equal(
    await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-source-btn"]\')?.getAttribute("aria-pressed")'),
    'true'
  );
  await window.webContents.executeJavaScript('document.querySelector(\'[data-testid="file-preview-markdown-btn"]\').click()');
  await waitFor('!!document.querySelector(\'[data-testid="file-markdown-preview"] h1\')');
  console.log('Markdown 文件预览验证通过: 默认渲染标题/加粗/表格，可与源码视图互切');

  /* ---------------- 窄窗口（800）：面板必须关得掉 ---------------- */
  // 面板关不掉曾是真实回归：媒体查询里用 `width:100% !important` 铺满窄屏，
  // 把收起态的内联 `width:0` 一起压掉，DOM 常驻的面板于是永远盖着对话列。
  // 窄屏铺满由 maximized（默认开启）负责，那条 CSS 不能再拦着收起动画。
  window.setSize(800, 680);
  await window.webContents.executeJavaScript('window.previewDemo.openFilePreview({ sessionId: "101", path: "README.md" })');
  await new Promise(resolve => setTimeout(resolve, 600));
  const narrowOpen = await window.webContents.executeJavaScript(`(() => {
    const panel = document.querySelector('.file-preview-panel');
    return { width: Math.round(panel.getBoundingClientRect().width), hidden: panel.getAttribute('aria-hidden') };
  })()`);
  assert.ok(narrowOpen.width > 0, '窄窗口展开后预览面板应有宽度');
  assert.equal(narrowOpen.hidden, 'false');
  await window.webContents.executeJavaScript(`(() => {
    const buttons = [...document.querySelectorAll('.preview-topbar button.topbar-icon-btn')];
    buttons[buttons.length - 1].click();
  })()`);
  await new Promise(resolve => setTimeout(resolve, 600));
  const narrowClosed = await window.webContents.executeJavaScript(`(() => {
    const panel = document.querySelector('.file-preview-panel');
    return { width: Math.round(panel.getBoundingClientRect().width), hidden: panel.getAttribute('aria-hidden') };
  })()`);
  assert.equal(narrowClosed.hidden, 'true', '窄窗口点关闭后 aria-hidden 应变 true');
  assert.equal(narrowClosed.width, 0, '窄窗口点关闭后面板宽度必须归零，否则面板会一直盖着对话列');
  console.log('窄窗口预览验证通过: 800 宽下展开有宽、点关闭后宽度归零');

  console.log('预览截图: ' + output);
}).then(() => {
  clearTimeout(deadline);
  stop?.();
  server?.close();
  window?.destroy();
  app.exit(0);
}).catch(async error => {
  console.error(error);
  if (window && !window.isDestroyed()) console.log(await window.webContents.executeJavaScript('document.body.innerText.slice(0, 1500)'));
  stop?.();
  server?.close();
  app.exit(1);
});
