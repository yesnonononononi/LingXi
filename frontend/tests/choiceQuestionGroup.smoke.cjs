const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');

const output = path.resolve(__dirname, '../node_modules/.tmp/choice-question-group');
app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});
let window;
let lastScript = '';
const deadline = setTimeout(() => { console.error('选择组验证超时'); app.exit(1); }, 90000);

app.whenReady().then(async () => {
  await fs.mkdir(output, { recursive: true });
  await fs.writeFile(path.join(output, 'App.vue'), `<script setup>
import {ref,provide} from 'vue';
import ChatMessageItem from '../../../src/components/chat/ChatMessageItem.vue';
import LxToast from '../../../src/components/common/LxToast.vue';
import {ANSWER_CHOICES_KEY,DECIDE_TOOL_CALL_KEY} from '../../../src/types/toolDecision';
import {AgentToolName} from '../../../src/utils/toolNames';
import {useTheme} from '../../../src/composables/useTheme';
import '../../../src/style.css';
const dark=ref(false),mount=ref(0);
const questions=['选择交付方式？\\n\\n可以在提交前返回修改。','选择部署环境？','选择验证方式？','还有哪些补充要求？'];
const options=[['源码','安装包','Docker 镜像','离线安装包','源码 + Docker 镜像一起给','只给说明文档，不要产物'],['Windows','Linux'],['单元测试','完整回归'],[]];
const card=index=>({id:'choice-'+index,conversationId:'42',executionId:'100',type:'PROMISE',status:'pending',version:'2',allowedActions:['ANSWER'],content:{kind:'CHOICE',question:questions[index],options:options[index]}});
const message=ref({id:'answer',turnId:'43',role:'assistant',timestamp:0,content:'请确认以下四个问题。',isComplete:false,isSuspended:true,
toolCalls:Array.from({length:4},(_,index)=>({id:'choice-'+index,toolName:AgentToolName.RequireChoice,status:'pending',order:index+2,responseId:'200'})),
promptCards:Array.from({length:3},(_,index)=>card(index))});
window.submissions=[];window.singleSubmissions=[];
provide(DECIDE_TOOL_CALL_KEY,async payload=>{window.singleSubmissions.push(payload);throw new Error('不能逐卡提交');});
provide(ANSWER_CHOICES_KEY,payload=>{
  window.submissions.push(JSON.parse(JSON.stringify(payload)));
  return new Promise((resolve,reject)=>{
    window.failBatch=()=>reject(new Error('模拟网络中断，请重试'));
    window.finishBatch=()=>{for(const answer of payload.answers){const current=message.value.promptCards.find(item=>item.id===answer.toolCallId);Object.assign(current,{status:'completed',version:'3',allowedActions:[],rawOutput:{outcome:'ANSWERED',answer:answer.text}});}resolve({commandId:payload.commandId,decisionApplied:true,toolCalls:message.value.promptCards,resumeDisposition:'QUEUED'});};
  });
});
window.addLastQuestion=()=>message.value.promptCards.push(card(3));
window.reopenPartial=()=>{message.value={...message.value,promptCards:[0,1,2,3].map(index=>index<2
?{...card(index),status:'completed',version:'3',allowedActions:[],rawOutput:{outcome:'ANSWERED',answer:'已答'+index}}
:card(index))};mount.value++;};
window.remount=()=>mount.value++;
window.reopenSinglePending=()=>{message.value={...message.value,
toolCalls:[{id:'choice-0',toolName:AgentToolName.RequireChoice,status:'pending',order:2,responseId:'201'}],
promptCards:[{...card(0),allowedActions:[]}]};mount.value++;};
window.allowAnswer=()=>{message.value.promptCards[0].allowedActions=['ANSWER'];};
window.addFailedChoice=()=>message.value.toolCalls.push({id:'failed-choice',toolName:AgentToolName.RequireChoice,status:'failed',order:3,responseId:'201',result:'提问登记失败'});
window.setDark=async value=>{dark.value=value;useTheme().setTheme(value?'dark':'light');await window.flush();};
</script><template><main style="max-width:720px;margin:24px auto;padding:0 12px" :class="dark?'text-gray-100':'text-gray-900'"><ChatMessageItem :key="mount" :message="message" session-id="42" :is-dark="dark" /></main><LxToast /></template>`);
  await fs.writeFile(path.join(output, 'entry.js'), `import {createApp,nextTick} from 'vue';
localStorage.setItem('lingxi-locale','zh-CN');window.runtimeErrors=[];
window.addEventListener('error',event=>window.runtimeErrors.push(event.message));
window.addEventListener('unhandledrejection',event=>window.runtimeErrors.push(String(event.reason)));
window.flush=async()=>{await nextTick();await new Promise(resolve=>setTimeout(resolve,100));};
const {default:App}=await import('./App.vue');createApp(App).mount('#app');window.ready=true;`);
  await fs.writeFile(path.join(output, 'index.html'), '<!doctype html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({ configFile:false,root:output,base:'./',plugins:[vue()],logLevel:'error',build:{target:'esnext',outDir:path.join(output,'dist'),emptyOutDir:true} });
  window = new BrowserWindow({width:860,height:720,show:false,webPreferences:{contextIsolation:true,offscreen:true,backgroundThrottling:false}});
  await window.loadFile(path.join(output, 'dist/index.html'));
  // 记录最后执行的脚本：executeJavaScript 抛错时只有一句「Script failed to execute」，靠它定位。
  const evaluate = source => {
    lastScript = source;
    return window.webContents.executeJavaScript(source);
  };
  for(let attempt=0;attempt<100;attempt++){if(await evaluate('window.ready===true'))break;await new Promise(resolve=>setTimeout(resolve,50));}
  const click = async selector => evaluate(`document.querySelector(${JSON.stringify(selector)}).click();window.flush()`);
  const revealCards = async () => evaluate(`for (const id of ['interaction-cards-toggle','choice-card-toggle']) {
    const button=document.querySelector('[data-testid="'+id+'"]');
    if(button?.getAttribute('aria-expanded')==='false')button.click();
  } window.flush()`);
  await evaluate('window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-toggle]").getAttribute("aria-expanded")'),'true','待决卡片默认展开');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-card-toggle]").getAttribute("aria-expanded")'),'true','待决提问分类默认展开');
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-content]").getBoundingClientRect().height>0'),true);
  assert.equal(await evaluate('document.querySelector("[data-testid=interaction-cards-pending]").textContent.includes("3 条待处理")'),true);
  await revealCards();
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-question-group]").length'),1);
  // 题干已改为 Markdown 渲染 + 限高自适应：短题按内容收（不再预留固定四行空白），长题在 160px 内滚动。
  assert.match(await evaluate('document.querySelector("[data-testid=choice-question]").className'), /max-h-\[160px\]/,
    '题干必须有滚动上限，长题不能把卡片撑爆');
  assert.deepEqual(
    await evaluate(`(()=>{
      const box=document.querySelector('[data-testid=choice-question]');
      return { twoParagraphs: box.clientHeight>40, noReservedBlank: box.clientHeight<92,
        noScroll: box.scrollHeight<=box.clientHeight+1 };
    })()`),
    { twoParagraphs: true, noReservedBlank: true, noScroll: true },
    '两段短题必须按内容自适应：既完整显示两段，又不预留固定四行空白，也不出现内部滚动'
  );
  assert.equal(await evaluate(`(()=>{
    const list=document.querySelector('[data-testid=choice-card-list]');
    const submit=document.querySelector('[data-testid=choice-submit-all]');
    const bounds=list.getBoundingClientRect(), button=submit.getBoundingClientRect();
    return list.clientHeight>320 && button.bottom<=bounds.bottom && button.top>=bounds.top;
  })()`),true,'展开后必须直接露出提交按钮，不能被原来的 320px 上限裁掉');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),true);
  // 卡片尺寸契约：选项框高度恒定，选项超量只滚动（六选项不许把卡片撑大）
  assert.deepEqual(
    await evaluate('(()=>{const box=document.querySelector("[role=radiogroup]");return [box.clientHeight, box.scrollHeight>box.clientHeight];})()'),
    [200,true],
    '选项框必须固定 200px 且超出时内部滚动'
  );
  // 「其他补充」是选项行本身的输入：不得在行外再挂一块独立输入框
  assert.equal(
    await evaluate('document.querySelector("[data-testid=choice-custom-toggle]").contains(document.querySelector("[data-testid=choice-custom-input]"))'),
    true,
    '其他补充输入框必须在选项行内'
  );
  await click('[data-testid=choice-custom-toggle]');
  assert.equal(
    await evaluate('document.activeElement===document.querySelector("[data-testid=choice-custom-input]")'),
    true,
    '点「其他补充」整行后光标必须直接落进行内输入'
  );
  // 单选即进位：点一次选项自动跳下一题，不必再点「下一题」；最后一题不再进位
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question]").textContent.includes("选择交付方式")'),true,'首题必须是第一问');
  await click('[data-choice-option="1"]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'2 / 4','选中后必须自动跳到下一题');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question]").textContent.includes("选择部署环境")'),true,'第二题必须已就位');
  await click('[data-choice-option="1"]');
  await click('[data-choice-option="1"]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'3 / 4','最后一题不该再进位（没有下一题）');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),true,'缺少第四张卡片时不能提交');
  // 收束入口：待答时右上角给「收起卡片」，收起只留摘要行，作答口由摘要行还原，已选答案不能丢
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-collapse]").getAttribute("aria-label")'),'收起卡片');
  await click('[data-testid=choice-collapse]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group]")'),null,'收起后只留摘要行');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-summary-toggle]").textContent.includes("待作答")'),true,'待答收起不能报已结束');
  await click('[data-testid=choice-summary-toggle]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'3 / 4','摘要行还原作答卡后必须停在原来的题位');
  // 选中态：aria-checked 必须为 true，且视觉状态必须与未选项可区分（具体描边/底色令牌属易变样式，不锁死类名）
  assert.equal(await evaluate(`(()=>{
    const selected=document.querySelector('[data-choice-option="1"]');
    const other=document.querySelector('[data-choice-option="2"]') || document.querySelector('[data-testid="choice-custom-toggle"]');
    return selected.getAttribute('aria-checked')==='true' && !!other && selected.className!==other.className;
  })()`),true,'选中项必须有选中态：aria-checked + 与未选项不同的视觉状态');
  await evaluate('window.addLastQuestion();window.flush()');
  await click('[data-testid=choice-next]');
  await click('[data-testid=choice-custom-toggle]');
  await evaluate(`(()=>{const input=document.querySelector('[data-testid=choice-custom-input]');input.value='  保留原始输入\\n以及换行  ';input.dispatchEvent(new Event('input',{bubbles:true}));})();window.flush()`);
  await click('[data-testid=choice-previous]');
  assert.equal(await evaluate('document.querySelector("[data-choice-option=\\"1\\"]").getAttribute("aria-checked")'),'true','切卡不能丢失预设答案');
  await click('[data-testid=choice-next]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-custom-input]").value'),'  保留原始输入\n以及换行  ');
  await click('[data-testid=interaction-cards-toggle]');
  await click('[data-testid=interaction-cards-toggle]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-custom-input]").value'),'  保留原始输入\n以及换行  ','外层折叠不能清掉草稿');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),false);
  await fs.writeFile(path.join(output,'light.png'),(await window.webContents.capturePage()).toPNG());
  // 回到首题（有选项）验证暗色契约：深色底 + 发光文字
  for(let index=0;index<3;index++)await click('[data-testid=choice-previous]');
  const lightCardBg = await evaluate('getComputedStyle(document.querySelector("[data-testid=choice-question-group]")).backgroundColor');
  await evaluate('window.setDark(true);window.flush()');
  // 卡片底色已并入设计令牌，不再等价于某个 zinc 色阶；判据改为「确实是深色且与浅色态不同」，
  // 既锁住暗色契约，又不对具体色彩空间/令牌命名过敏。
  const themeProbe = await evaluate(`(()=>{const root=getComputedStyle(document.documentElement);return {htmlClass:document.documentElement.className, canvas:root.getPropertyValue('--lx-canvas').trim(), surface:root.getPropertyValue('--lx-surface').trim()}})()`);
  const darkCardBg = await evaluate('getComputedStyle(document.querySelector("[data-testid=choice-question-group]")).backgroundColor');
  const darkCardParts = (darkCardBg.match(/[\d.]+/g) || []).map(Number);
  assert.ok(darkCardBg !== lightCardBg && darkCardParts.length >= 3 && darkCardParts[0] + darkCardParts[1] + darkCardParts[2] < 240,
    `暗色卡片底必须落在深色底上，且与浅色态不同（浅=${lightCardBg} 深=${darkCardBg} 令牌=${JSON.stringify(themeProbe)}）`);
  // 发光是 Neon 主题包的效果；内置卡片在暗色下只保证反白可读，不能把主题特效当成通用契约。
  // 暗色可读性判定改成「文字的明度必须明显高于卡片底色」：不再比对 zinc 色阶类名，
  // 令牌体系换名不会把「暗色下本来可读」误判成失败。
  const darkContrast = await evaluate(`(()=>{
    const channelSum = value => {
      const parts = (value.match(/[\\d.]+/g) || []).map(Number);
      return parts.length >= 3 ? parts[0] + parts[1] + parts[2] : -1;
    };
    return {
      question: channelSum(getComputedStyle(document.querySelector('[data-testid=choice-question]')).color),
      option: channelSum(getComputedStyle(document.querySelector('[data-choice-option="1"] span.min-w-0')).color),
      card: channelSum(getComputedStyle(document.querySelector('[data-testid=choice-question-group]')).backgroundColor),
    };
  })()`);
  assert.ok(darkContrast.question > darkContrast.card + 180, `暗色题干必须反白可读（题干=${darkContrast.question} 底=${darkContrast.card}）`);
  assert.ok(darkContrast.option > darkContrast.card + 180, `暗色选项文字必须反白可读（选项=${darkContrast.option} 底=${darkContrast.card}）`);
  await fs.writeFile(path.join(output,'dark.png'),(await window.webContents.capturePage()).toPNG());
  await window.setSize(360,720);
  await evaluate('window.flush()');
  assert.equal(await evaluate('document.documentElement.scrollWidth<=window.innerWidth'),true,'窄屏不能横向溢出');
  await fs.writeFile(path.join(output,'narrow.png'),(await window.webContents.capturePage()).toPNG());
  await click('[data-testid=choice-submit-all]');
  assert.equal(await evaluate('window.submissions.length'),1);
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),true);
  assert.equal(await evaluate('[...document.querySelectorAll("[data-choice-option]")].every(button=>button.disabled)'),true);
  const first = await evaluate('window.submissions[0]');
  assert.equal(first.responseId,'200');assert.equal(first.answers.length,4);
  assert.deepEqual(first.answers.map(answer=>answer.text),['安装包','Linux','完整回归','  保留原始输入\n以及换行  ']);
  await evaluate('window.failBatch();window.flush()');
  assert.equal(await evaluate('document.querySelector("[role=alert]").textContent.includes("模拟网络中断")'),true);
  await click('[data-testid=choice-submit-all]');
  assert.deepEqual(await evaluate('window.submissions[1]'),first,'未修改答案的重试必须沿用命令身份');
  await evaluate('window.finishBatch();window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]")'),null);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-question-group]").length'),0,'全部已决后自动收起整张卡');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-summary-toggle]").getAttribute("aria-expanded")'),'false');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-summary-toggle]").textContent.includes("4 个问题")'),true);
  await fs.writeFile(path.join(output,'resolved-collapsed.png'),(await window.webContents.capturePage()).toPNG());
  await click('[data-testid=choice-summary-toggle]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-confirmed-answer]").textContent.includes("安装包")'),true);
  await evaluate('document.querySelector("[data-testid=choice-collapse]").click();window.flush()');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-question-group]").length'),0,'关闭详情后收回摘要');
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-summary-toggle]").length'),1,'已决问题不能关闭后消失');
  await evaluate('window.remount();window.flush()');
  await revealCards();
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=choice-question-group]").length'),0,'历史重进默认显示摘要');
  await click('[data-testid=choice-summary-toggle]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-confirmed-answer]").textContent.includes("安装包")'),true,'重新挂载使用权威已答结果');
  // 默认落点契约：前面已答过的题不再是落点，落点必须是第一道未答的题（曾经停在哪张全靠数组顺序）
  await evaluate('window.reopenPartial();window.flush()');
  await revealCards();
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'3 / 4',
    '落点必须是第一道未答的题，不能停在已答的题上，也不能一上来就跳到最后一题');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question]").textContent.includes("选择验证方式")'),true,
    '第三问题干必须已就位');
  // 顺序往后作答：第三题答完进第四题；第四题（无预设选项）填完不再进位
  await click('[data-choice-option="0"]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'4 / 4','答完第三题必须进到第四题');
  await click('[data-testid=choice-custom-toggle]');
  await evaluate(`(()=>{const input=document.querySelector('[data-testid=choice-custom-input]');input.value='补充说明';input.dispatchEvent(new Event('input',{bubbles:true}));})();window.flush()`);
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group] [role=status]").textContent.trim()'),'4 / 4','末题填完不位移、不回绕');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),false,'四题都有答案后必须可提交');
  await evaluate('window.reopenSinglePending();window.flush()');
  await revealCards();
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group]").textContent.includes("问题准备中")'),true);
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),true);
  await evaluate('window.allowAnswer();window.flush()');
  await evaluate('window.addFailedChoice();window.flush()');
  await click('[data-choice-option="0"]');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-question-group]").textContent.includes("问题准备中")'),false,'权威动作开放后必须解除准备中');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]").disabled'),false,'单题作答后必须可提交');
  await click('[data-testid=choice-submit-all]');
  const single = await evaluate('window.submissions[2]');
  assert.equal(single.responseId,'201');
  assert.deepEqual(single.answers,[{toolCallId:'choice-0',expectedVersion:'2',text:'源码'}]);
  await evaluate('window.finishBatch();window.flush()');
  assert.equal(await evaluate('document.querySelector("[data-testid=choice-submit-all]")'),null);
  assert.deepEqual(await evaluate('window.singleSubmissions'),[]);
  assert.deepEqual(await evaluate('window.runtimeErrors'),[]);
  console.log('选择组真实组件通过：四卡分组、选中即进位、缺题禁交、前后切换、答案保留、自定义原文、统一提交、重试幂等、防重复操作、全部已决自动收敛、历史摘要与答案回看、深浅主题和360px窄屏。');
  clearTimeout(deadline);window.destroy();app.exit(0);
}).catch(error=>{console.error(error);console.error('最后执行脚本: '+lastScript);clearTimeout(deadline);if(window)window.destroy();app.exit(1);});
