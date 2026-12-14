const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { app, BrowserWindow, clipboard, ClipboardItem } = require('electron');

const output = path.resolve(__dirname, '../node_modules/.tmp/chat-images');
app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});
let window;
// 死线只防「卡住不返回」，不是性能预算：整链含 vite 构建 + 真渲染 + 截图，本机约 100s，
// 卡在 90s 会让用例因机器快慢忽红忽绿。真要抓挂死，180s 照样抓得住。
const deadline = setTimeout(() => { console.error('多图组件验证超时'); app.exit(1); }, 180000);

app.whenReady().then(async () => {
  await fs.mkdir(output, { recursive: true });
  await fs.writeFile(path.join(output, 'App.vue'), `<script setup>
import { ref } from 'vue';
import ChatInputArea from '../../../src/components/chat/ChatInputArea.vue';
import ChatMessageItem from '../../../src/components/chat/ChatMessageItem.vue';
import LxToast from '../../../src/components/common/LxToast.vue';
import { draftImageUrl } from '../../../src/services/draft';
import { AgentAPI } from '../../../src/services/agent';
import { upsertTurnViewIntoMessages } from '../../../src/views/chat/blockProjection';
import '../../../src/style.css';
const input = ref(null);
const messages = ref([]);
window.uploaded = [];
// 图片在选中时就上传到会话草稿，之后界面与发送都只引用草稿图片 id。
const uploadDraftImage = async file => { window.uploaded.push(file.name); return { id: 'img-' + file.name, name: file.name }; };
window.reloadImages = urls => { messages.value = []; upsertTurnViewIntoMessages(messages.value,
  { sessionId:'42', turnId:'43', status:'COMPLETED', viewVersion:1, userMessage:'历史提问', userImageUrls:urls, blocks:[] }, new Map()); };
window.setText = text => input.value.setInputText(text);
async function send(text, plan, team, agent, images) {
  const refs = images || [];
  window.sent = { text, plan, ids: refs.map(image => image.id) };
  messages.value = [{id:'42', role:'user', content:text, timestamp:0,
    imageUrls: refs.map(image => draftImageUrl('42', image.id))}];
  await AgentAPI.acceptCommand({ input:text, sessionId:'42', modelId:1, workspaceId:1, agentId:1, workDir:'', mode: plan ? 'PLAN' : 'AUTO',
    draftImageIds: refs.map(image => image.id) });
}
</script><template><main style="max-width:720px;margin:auto;padding:24px">
<ChatMessageItem v-for="message in messages.filter(m => m.role === 'user')" :key="message.id" :message="message" :is-dark="false" />
<ChatInputArea ref="input" :is-dark="false" :upload-draft-image="uploadDraftImage" @send-message="send" />
</main><LxToast /></template>`);
  await fs.writeFile(path.join(output, 'entry.js'), `import { createApp, nextTick } from 'vue';
import http from '../../../src/services/interceptor';
window.limitsFail = true; window.limit = 3; window.revoked = []; window.runtimeErrors=[];
window.addEventListener('error', event => window.runtimeErrors.push(event.error?.stack || event.message));
window.addEventListener('unhandledrejection', event => window.runtimeErrors.push(event.reason?.stack || String(event.reason)));
const revoke = URL.revokeObjectURL.bind(URL);
URL.revokeObjectURL = url => { window.revoked.push(url); revoke(url); };
http.defaults.adapter = async config => {
  const data = config.url.includes('/limits') ? (window.limitsFail ? {code:0, errMsg:'限制读取失败'} : {code:1, data:{maxImages:window.limit}})
    : {code:1, data:{records:[],total:0,current:1,size:50}};
  return {config, status:200, statusText:'OK', headers:{}, data};
};
window.fetch = async () => Response.json({code:1, data:{sessionId:'42',turnId:'43'}});
const {default:App} = await import('./App.vue');
let mounted = createApp(App); mounted.mount('#app');
window.unmount = () => mounted.unmount();
window.flush = async () => { await nextTick(); await new Promise(resolve => setTimeout(resolve,30)); };
window.selectImages = async (names, paste=false) => {
  const transfer = new DataTransfer(); names.forEach((name,index) => {
    const canvas=document.createElement('canvas'); canvas.width=160; canvas.height=120;
    const context=canvas.getContext('2d'); context.fillStyle=index % 2 ? '#3b82f6' : '#10b981'; context.fillRect(0,0,160,120);
    context.fillStyle='white'; context.font='16px sans-serif'; context.fillText(name,12,64);
    const bytes=Uint8Array.from(atob(canvas.toDataURL('image/png').split(',')[1]),char=>char.charCodeAt(0));
    transfer.items.add(new File([bytes],name,{type:'image/png'}));
  });
  if(paste) document.querySelector('textarea').dispatchEvent(new ClipboardEvent('paste',{clipboardData:transfer,bubbles:true,cancelable:true}));
  else { const input = document.querySelector('input[type=file]'); input.files=transfer.files; input.dispatchEvent(new Event('change',{bubbles:true})); }
  await window.flush();
};
await window.flush(); window.ready = true;`);
  await fs.writeFile(path.join(output, 'index.html'), '<!doctype html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({ configFile: false, root: output, base: './', plugins: [vue()], logLevel: 'error', build: { target: 'esnext', outDir: path.join(output, 'dist'), emptyOutDir: true } });
  window = new BrowserWindow({ width: 860, height: 780, show: false, webPreferences: { contextIsolation: true, offscreen: true, backgroundThrottling: false } });
  window.webContents.on('console-message', event => { if (event.message?.includes('Error')) console.error(event.message); });
  await window.loadFile(path.join(output, 'dist/index.html'));
  const evaluate = source => window.webContents.executeJavaScript(source);
  for (let attempt = 0; attempt < 100; attempt++) {
    if (await evaluate('window.ready === true')) break;
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  assert.equal(await evaluate('window.ready'), true);
  const rawText = '# 标题\n**粗体** 与 `code`\n- 列表\n\n<div>原样文本</div>';
  await evaluate(`window.setText(${JSON.stringify(rawText)}); window.flush()`);
  assert.equal(await evaluate('document.querySelector("textarea").value'), rawText);
  assert.equal(await evaluate('document.querySelector("textarea").placeholder.length > 0'), true);
  await evaluate('window.setText(""); window.flush(); document.querySelector("textarea").focus()');
  // 系统剪贴板里可能躺着无法重建的条目（例如没有任何 MIME 类型的历史内容），
  // 那种条目构造 ClipboardItem 会直接抛错；备份只保可还原的部分，不能因此让用例变红。
  const previousClipboard = await Promise.all((await clipboard.read())
    .filter(item => item.types.length > 0)
    .map(async item => new ClipboardItem(Object.fromEntries(
      await Promise.all(item.types.map(async type => [type, await item.getType(type)]))))));
  try {
    await clipboard.write([new ClipboardItem({ 'text/plain': rawText, 'text/html': '<h1>标题</h1><p><strong>粗体</strong></p>' })]);
    window.webContents.paste();
    await evaluate('window.flush()');
    assert.equal(await evaluate('document.querySelector("textarea").value'), rawText);
  } finally {
    if (previousClipboard.length > 0) await clipboard.write(previousClipboard);
  }
  await evaluate('window.setText(Array(30).fill("长文本").join("\\n")); window.flush()');
  assert.equal(await evaluate('document.querySelector("textarea").style.height'), '120px');

  // 直接输入也必须原样发送，不能经 Markdown 或 HTML 转换。
  await evaluate(`(() => { const input = document.querySelector('textarea'); input.value = ${JSON.stringify(rawText)}; input.dispatchEvent(new Event('input', { bubbles:true })); })(); window.flush()`);
  await evaluate('document.querySelector("textarea").dispatchEvent(new KeyboardEvent("keydown", { key:"Enter", bubbles:true, cancelable:true })); window.flush()');
  assert.equal(await evaluate('window.sent.text'), rawText);
  assert.equal(await evaluate('document.querySelector("textarea").value'), '');
  assert.equal(await evaluate('document.querySelector("textarea").style.height'), '22px');
  await evaluate('window.setText("**仍在编辑**"); window.flush()');
  assert.equal(await evaluate('document.querySelector("textarea").dispatchEvent(new KeyboardEvent("keydown", { key:"Enter", shiftKey:true, bubbles:true, cancelable:true }))'), true);
  assert.equal(await evaluate('document.querySelector("textarea").dispatchEvent(new KeyboardEvent("keydown", { key:"Enter", isComposing:true, bubbles:true, cancelable:true }))'), true);
  assert.equal(await evaluate('document.querySelector("textarea").value'), '**仍在编辑**');
  // 程序回填不改写文本：命令副作用只允许发生在「显式选中菜单项」与 submit 两个时机
  //（见 utils/chatCommand.ts）。回填的 "/plan" 必须原样躺在框里，被剥掉就是把历史消息吞了。
  await evaluate('window.setText("/plan **计划正文**"); window.flush()');
  assert.equal(await evaluate('document.querySelector("textarea").value'), '/plan **计划正文**',
    '程序回填绝不能被当成用户敲命令：命令 token 与正文都要原样保留');
  // 剥离发生在 submit：发给模型的正文不带命令 token，plan 语义单独传达。
  await evaluate('document.querySelector("textarea").dispatchEvent(new KeyboardEvent("keydown", { key:"Enter", bubbles:true, cancelable:true })); window.flush()');
  assert.equal(await evaluate('window.sent.text'), '**计划正文**', '/plan 前缀不得当成正文发给模型');
  assert.equal(await evaluate('window.sent.plan'), true, '/plan 提交必须带 plan 语义');
  await evaluate('window.setText(""); window.flush(); document.querySelector("textarea").dispatchEvent(new KeyboardEvent("keydown", { key:"Backspace", bubbles:true, cancelable:true })); window.flush()');

  assert.equal(await evaluate('document.querySelector("input[type=file]").multiple'), true);
  // 上限没读到时，用户必须看得到原因与重试入口；「不得自行猜数字」由 tests/chatImages.test.ts
  // 的 canAttach 单测守着，这里守的是输入区真正渲染出来的信号（读取中的入口已收进 + 菜单）。
  assert.match(await evaluate('document.querySelector("[aria-live=polite]").textContent'), /限制读取失败/);
  assert.equal(await evaluate('document.querySelector("[aria-live=polite] button").textContent.trim()'), '重试');
  await evaluate('window.limitsFail=false; [...document.querySelectorAll("button")].find(button => button.textContent.trim() === "重试").click(); window.flush()');
  await evaluate('window.selectImages(["first.png", "second.png"])');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=image-attachments] img").length'), 2);
  await evaluate('window.selectImages(["third.png"],true)');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=image-attachments] img").length'), 3);
  await evaluate('window.selectImages(["fourth.png"])');
  assert.match(await evaluate('document.querySelector("[role=alert]").textContent'), /最多上传 3 张/);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=image-attachments] img").length'), 3);
  await evaluate('document.querySelector("button[aria-label=\\"移除 second.png\\"]").click(); window.flush()');
  assert.equal(await evaluate('window.revoked.length'), 1);
  await evaluate('window.setText("比较这些图片"); window.flush()');
  await evaluate('document.querySelector("button[aria-label=发送]").click(); window.flush()');
  assert.deepEqual(await evaluate('window.sent.ids'), ['img-first.png', 'img-third.png'],
    '发出去的是草稿图片 id，顺序与选择一致');
  assert.deepEqual(await evaluate('window.uploaded'), ['first.png', 'third.png']);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=image-attachments] img").length'), 0);
  assert.equal(await evaluate('window.revoked.length'), 3);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=user-images] img").length'), 2);
  assert.equal(await evaluate('[...document.querySelectorAll("[data-testid=user-images] img")]'
    + '.every(img => img.src.includes("/session/42/draft/images/img-"))'), true,
  '乐观气泡的预览必须用服务端草稿地址：本地 objectURL 会被 revoke，气泡随即裂图');
  await new Promise(resolve => setTimeout(resolve, 200));
  // 依赖真实后端才能拿到字节，这里只守「气泡引用的地址稳定存在」，不判断图片是否解码成功。
  assert.equal(await evaluate('[...document.querySelectorAll("[data-testid=user-images] img")]'
    + '.every(img => img.getAttribute("src").length > 0)'), true);
  await fs.writeFile(path.join(output, 'sent.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('window.reloadImages([...document.querySelectorAll("[data-testid=user-images] img")].map(img => img.src)); window.flush()');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=user-images] img").length'), 2);
  await evaluate('window.selectImages(["only.png"])');
  await evaluate('document.querySelector("button[aria-label=发送]").click(); window.flush()');
  assert.deepEqual(await evaluate('window.uploaded'), ['first.png', 'third.png', 'only.png'],
    '上传记录是累加的：每张图选中即上传一次');
  assert.match(await evaluate('window.sent.text'), /请分析并描述/);
  await evaluate('window.selectImages(["unmount.png"]); window.unmount()');
  assert.equal(await evaluate('window.revoked.length'), 5);
  await evaluate('window.flush()');
  assert.deepEqual(await evaluate('window.runtimeErrors'), []);
  console.log('实际输入与消息组件：Markdown 原文输入/粘贴/回填/发送、输入高度、快捷键、计划命令及多图回归通过。');
  clearTimeout(deadline);
  window.destroy();
  app.exit(0);
}).catch(error => { console.error(error); clearTimeout(deadline); if(window) window.destroy(); app.exit(1); });
