const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');

const output = path.resolve(__dirname, '../node_modules/.tmp/command-approval-group');
app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});
let window;
const deadline = setTimeout(() => { console.error('审批分组验证超时'); app.exit(1); }, 90000);

app.whenReady().then(async () => {
  await fs.mkdir(output, { recursive: true });
  await fs.writeFile(path.join(output, 'App.vue'), `<script setup>
import { ref, provide } from 'vue';
import ChatMessageItem from '../../../src/components/chat/ChatMessageItem.vue';
import { DECIDE_TOOL_CALL_KEY } from '../../../src/types/toolDecision';
import { AgentToolName } from '../../../src/utils/toolNames';
import '../../../src/style.css';
const dark = ref(false);
const mountKey = ref(0);
const createCard = (id, pending=false) => ({id,conversationId:'42',type:'PROMISE',status:pending?'pending':'completed',version:'7',allowedActions:pending?['APPROVE','REJECT']:[],content:{kind:'COMMAND',command:'git status --short '+id,intention:'检查工作目录 '+id,workDir:'D:/Code/LingXi'},rawOutput:pending?null:{outcome:Number(id.split('-')[1])%3?'APPROVED':'CANCELLED'}});
const createPlan = (id, pending=false) => ({...createCard(id,pending),content:{kind:'PLAN',title:'实施计划 '+id,text:'## 目标\\n\\n完整计划正文 '+id}});
const message = ref({id:'answer',turnId:'43',role:'assistant',timestamp:0,content:'本轮审批记录。',isComplete:true,toolCalls:[],promptCards:[...Array.from({length:60},(_,i)=>createCard('command-'+i)),...Array.from({length:20},(_,i)=>createPlan('plan-'+i))]});
window.decisions=[];
provide(DECIDE_TOOL_CALL_KEY, async decision=>{
  window.decisions.push(decision);
  await new Promise(resolve=>{window.finishDecision=(inProgress=false)=>{const card=message.value.promptCards.find(card=>card.id===decision.toolCallId);card.status=inProgress?'in_progress':'completed';card.allowedActions=[];card.rawOutput={outcome:decision.action==='APPROVE'?'APPROVED':'REJECTED'};resolve();};});
});
window.addPending = id => message.value.promptCards.push(createCard(id,true));
window.addPendingPlan = id => message.value.promptCards.push(createPlan(id,true));
window.addChoice = () => message.value.promptCards.push({id:'choice-1',conversationId:'42',type:'PROMISE',status:'pending',version:'2',allowedActions:['ANSWER'],content:{kind:'CHOICE',question:'选择交付方式',options:['源码','安装包']}});
window.showResolvedOverview = () => { message.value={...message.value,content:'',
  toolCalls:[0,1].map(index=>({id:'choice-'+index,toolName:AgentToolName.RequireChoice,status:'success',order:index,responseId:String(200+index)})),
  promptCards:[0,1].map(index=>({id:'choice-'+index,conversationId:'42',type:'PROMISE',status:'completed',version:'3',allowedActions:[],
    content:{kind:'CHOICE',question:index===0?'功能范围确认：本轮计划清单需要哪些工具？':'计划清单需要落库还是只活在当前会话？'},
    rawOutput:{outcome:'ANSWERED',answer:index===0?'创建、更新、删除、修改计划。':'先按当前会话设计。'}})).concat([createPlan('plan-0'),createPlan('plan-1')])}; mountKey.value++; };
window.setDark = value=>{dark.value=value;document.documentElement.classList.toggle('dark',value);document.documentElement.classList.toggle('light',!value);document.body.style.background=value?'#18181b':'white';};
window.setDark(false);
</script><template><main style="max-width:720px;margin:24px auto;padding:0 12px"><ChatMessageItem :key="mountKey" :message="message" session-id="42" :is-dark="dark" /></main></template>`);
  await fs.writeFile(path.join(output, 'entry.js'), `import {createApp,nextTick} from 'vue';
localStorage.setItem('lingxi-locale','zh-CN');window.runtimeErrors=[];
window.addEventListener('error',event=>window.runtimeErrors.push(event.message));
window.addEventListener('unhandledrejection',event=>window.runtimeErrors.push(String(event.reason)));
window.flush=async()=>{await nextTick();await new Promise(resolve=>setTimeout(resolve,220));};
const {default:App}=await import('./App.vue');createApp(App).mount('#app');window.ready=true;`);
  await fs.writeFile(path.join(output, 'index.html'), '<!doctype html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({configFile:false,root:output,base:'./',plugins:[vue()],logLevel:'error',build:{target:'esnext',outDir:path.join(output,'dist'),emptyOutDir:true}});
  window = new BrowserWindow({width:860,height:660,show:false,webPreferences:{contextIsolation:true,offscreen:true,backgroundThrottling:false}});
  await window.loadFile(path.join(output, 'dist/index.html'));
  const evaluate = source => window.webContents.executeJavaScript(source);
  for(let attempt=0;attempt<100;attempt++) {if(await evaluate('window.ready===true'))break;await new Promise(resolve=>setTimeout(resolve,50));}
  await evaluate('window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-content]").getBoundingClientRect().height'),0);
  await fs.writeFile(path.join(output, 'all-cards-collapsed.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").click();window.flush()');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=command-approval-group]").length'),1);
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-group]").getBoundingClientRect().height<50'),true);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=plan-approval-group]").length'),1);
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").textContent.includes("20 条")'),true);
  await fs.writeFile(path.join(output, 'collapsed.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('document.querySelector("[data-testid=command-approval-toggle]").click();window.flush()');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=command-approval-entry-toggle]").length'),60);
  assert.equal(await evaluate('(()=>{const list=document.querySelector("[data-testid=command-approval-list]");return list.scrollHeight>list.clientHeight&&list.clientHeight<=320;})()'),true,'审批列表必须限高并在组内滚动');
  await fs.writeFile(path.join(output, 'expanded.png'), (await window.webContents.capturePage()).toPNG());
  const bounds = await evaluate(`(() => {const rect=document.querySelector('[data-testid=command-approval-group]').getBoundingClientRect();return {x:Math.floor(rect.left)-4,y:Math.floor(rect.top)-4,width:Math.ceil(rect.width)+8,height:Math.ceil(rect.height)+8};})()`);
  await fs.writeFile(path.join(output, 'group.png'), (await window.webContents.capturePage(bounds)).toPNG());
  await evaluate('document.querySelector("[data-testid=command-approval-entry-toggle]").click();window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-list]").textContent.includes("git status --short command-0")'),true);
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-list]").clientHeight<=320'),true);
  // 新待审批必须重新展开并置顶，不能藏在已决记录之后。
  await evaluate('document.querySelector("[data-testid=command-approval-toggle]").click();window.addPending("command-60");window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-toggle]").getAttribute("aria-expanded")'),'true','新待审批必须自动露出');
  assert.equal(await evaluate('document.querySelector("[data-approval-id]").dataset.approvalId'),'command-60');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-toggle]").textContent.includes("1 条待处理")'),true);
  const clickAction = async label => evaluate(`[...document.querySelectorAll('[data-approval-id="command-60"] button')].find(button=>button.textContent.includes(${JSON.stringify(label)})).click();window.flush()`);
  const lightApproveColors = await evaluate(`(() => {const btn=document.querySelector('[data-approval-id="command-60"] [data-testid="approval-approve"]');const s=getComputedStyle(btn);return {color:s.color,bg:s.backgroundColor};})()`);
  assert.notEqual(lightApproveColors.color, lightApproveColors.bg, '亮色下批准按钮文字色与背景色不能相同');
  await clickAction('批准');
  assert.deepEqual(await evaluate('window.decisions'),[{conversationId:'42',toolCallId:'command-60',action:'APPROVE',expectedVersion:'7'}]);
  await evaluate('document.querySelector("[data-testid=command-approval-toggle]").click();document.querySelector("[data-testid=command-approval-toggle]").click();window.flush()');
  assert.equal(await evaluate('[...document.querySelectorAll(\'[data-approval-id="command-60"] button\')].filter(button=>button.textContent.includes("批准")).every(button=>button.disabled)'),true);
  await evaluate('window.finishDecision(true);window.flush()');
  assert.equal(await evaluate('document.querySelector(\'[data-approval-id="command-60"]\').textContent.includes("已批准")'),true);
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-pending]")===null'),true,'已批准执行中的命令不能计入待处理');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-toggle]").textContent.includes("待处理")'),false);
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-toggle]").getAttribute("aria-expanded")'),'false');
  await fs.writeFile(path.join(output, 'approved-running.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('window.addPending("command-61");window.setDark(true);window.flush()');
  const darkApproveColors = await evaluate(`(() => {const btn=document.querySelector('[data-approval-id="command-61"] [data-testid="approval-approve"]');const s=getComputedStyle(btn);return {color:s.color,bg:s.backgroundColor};})()`);
  assert.notEqual(darkApproveColors.color, darkApproveColors.bg, '暗色下批准按钮文字色与背景色不能相同');
  await evaluate('[...document.querySelectorAll(\'[data-approval-id="command-61"] button\')].find(button=>button.textContent.includes("拒绝")).click();window.flush()');
  assert.deepEqual(await evaluate('window.decisions[1]'),{conversationId:'42',toolCallId:'command-61',action:'REJECT',expectedVersion:'7'});
  await evaluate('window.finishDecision();window.setDark(true);window.flush()');
  await fs.writeFile(path.join(output, 'dark.png'), (await window.webContents.capturePage()).toPNG());
  await window.setSize(360,660);
  await evaluate('window.flush()');
  assert.equal(await evaluate('document.documentElement.scrollWidth<=window.innerWidth'),true);
  await fs.writeFile(path.join(output, 'narrow.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('window.addChoice();window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=command-approval-list]").textContent.includes("选择交付方式")'),false);
  assert.equal(await evaluate('document.body.textContent.includes("选择交付方式")'),true);
  await evaluate('document.querySelector("[data-testid=command-approval-toggle]").click();document.querySelector("[data-testid=plan-approval-toggle]").click();window.flush()');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=plan-approval-entry-toggle]").length'),20);
  assert.equal(await evaluate('(()=>{const list=document.querySelector("[data-testid=plan-approval-list]");return list.scrollHeight>list.clientHeight&&list.clientHeight<=320;})()'),true);
  await evaluate('document.querySelector("[data-testid=plan-approval-entry-toggle]").click();window.flush()');
  // 计划卡现在是「标题 + 一行摘要 + 点开预览」：展开条目后列表里只该出现标题与摘要，
  // 正文交给预览面板承载，不再把整段 markdown 内联进列表。
  assert.deepEqual(await evaluate(`(()=>{
    const card=document.querySelector('[data-testid=plan-approval-list] [data-testid=plan-card]');
    const title=card.querySelector('.text-sm.font-semibold')?.textContent.trim();
    const excerpt=card.querySelector('p')?.textContent.trim();
    return {title, excerpt, hasInlineHeading: card.querySelector('h1,h2,h3')!==null};
  })()`), {title:'实施计划 plan-0', excerpt:'目标 完整计划正文 plan-0', hasInlineHeading:false},
  '展开计划条目必须渲染计划卡：标题 + 一行摘要，正文交给预览面板而不是内联');
  await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").click();window.addPendingPlan("plan-20");window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").getAttribute("aria-expanded")'),'true','新待决计划必须自动露出');
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-list] [data-approval-id]").dataset.approvalId'),'plan-20');
  await evaluate('document.querySelector(\'[data-approval-id="plan-20"] [data-testid=plan-execute-button]\').click();window.flush()');
  assert.deepEqual(await evaluate('window.decisions[2]'),{conversationId:'42',toolCallId:'plan-20',action:'APPROVE',text:'',expectedVersion:'7'});
  await evaluate('window.finishDecision();window.flush()');
  assert.equal(await evaluate('document.querySelector(\'[data-approval-id="plan-20"]\').textContent.includes("已批准")'),true);
  assert.equal(await evaluate('document.documentElement.scrollWidth<=window.innerWidth'),true);
  await fs.writeFile(path.join(output, 'plans-narrow.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('window.showResolvedOverview();window.setDark(false);window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").textContent.includes("4 条")'),true);
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-content]").getBoundingClientRect().height'),0);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-card-group]").length'),1);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-summary-toggle]").length'),2);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-question-group]").length'),0);
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=plan-approval-toggle]").textContent.includes("2 条")'),true);
  assert.equal(await evaluate('document.documentElement.scrollWidth<=window.innerWidth'),true);
  await fs.writeFile(path.join(output, 'resolved-overview-narrow.png'), (await window.webContents.capturePage()).toPNG());
  window.setSize(860,660);
  await evaluate('window.flush()');
  await fs.writeFile(path.join(output, 'resolved-overview-light.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('window.setDark(true);window.flush()');
  await fs.writeFile(path.join(output, 'resolved-overview-dark.png'), (await window.webContents.capturePage()).toPNG());
  await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").click();window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-card-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-card-toggle]").textContent.includes("2 条")'),true);
  await fs.writeFile(path.join(output, 'all-card-categories.png'), (await window.webContents.capturePage()).toPNG());
  assert.deepEqual(await evaluate('window.runtimeErrors'),[]);
  console.log('真实组件通过：全部卡片共用折叠入口、提问/计划/命令分别归组、待处理数量、320px 限高滚动、逐项详情、权威逐条批准/拒绝、防重复提交、深浅主题与窄屏。');
  clearTimeout(deadline);window.destroy();app.exit(0);
}).catch(error=>{console.error(error);clearTimeout(deadline);if(window)window.destroy();app.exit(1);});
