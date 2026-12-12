const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const { app, BrowserWindow } = require('electron');

const root = path.resolve(__dirname, '..');
const output = path.join(root, '.run/compaction-settings');
const source = file => path.relative(output, path.join(root, file)).split(path.sep).join('/');
app.setPath('userData', path.join(output, 'profile'));
app.on('window-all-closed', () => {});
const deadline = setTimeout(() => { console.error('压缩设置验证超时'); app.exit(1); }, 90000);

app.whenReady().then(async () => {
  await fs.mkdir(output, { recursive: true });
  await fs.writeFile(path.join(output, 'App.vue'), `<script setup>
import { ref, nextTick } from 'vue';
import CompactionTab from '${source('src/views/settings/tabs/CompactionTab.vue')}';
import { UserConfigAPI } from '${source('src/services/userConfig.ts')}';
import { ModelAPI } from '${source('src/services/model.ts')}';
import { CompactionSettingsAPI } from '${source('src/services/compaction.ts')}';
import { setPreference } from '${source('src/i18n/index.ts')}';
import { useTheme } from '${source('src/composables/useTheme.ts')}';
import '${source('src/style.css')}';
setPreference('zh-CN');
const theme = useTheme();
window.setDark = value => theme.setTheme(value ? 'dark' : 'light');
const key = ref(0);
let scenario = 'deleted';
let selected = '9';
let imageSelected = null;
let imageLimit = 3;
window.writes = [];
UserConfigAPI.current = async () => ({ code: 1, data: { bypassModelId: selected, bypassCompaction: true, imageModelId:imageSelected, imageGenerationMaxCalls:imageLimit } });
UserConfigAPI.updateCurrent = async payload => {
  window.writes.push(payload);
  if ('bypassModelId' in payload) selected = payload.bypassModelId;
  if ('imageModelId' in payload) imageSelected = payload.imageModelId;
  if ('imageGenerationMaxCalls' in payload) imageLimit = payload.imageGenerationMaxCalls;
  return { code: 1 };
};
ModelAPI.catalog = async () => ({ code: 1, data: scenario === 'deleted' ? [] : [{ providerName: '测试提供商', models: [
  { id: '9', modelName: 'summary', baseUrl: 'https://compact.invalid/v1', credentialConfigured: scenario !== 'no-key' },
  { id: '21', modelName: 'image-model', provider:'default-image-model', credentialConfigured:true },
  { id: '31', modelName: 'tts', provider:'default-audio-model', credentialConfigured:true }
] }] });
CompactionSettingsAPI.params = async () => {
  if (scenario === 'params-error') throw new Error('HTTP 500');
  return { code: 1, data: { modelThreshold: 0.85, maxSummaryAttempts: 2, compactMaxTokens: 4096 } };
};
window.flush = async () => { await nextTick(); await new Promise(resolve => setTimeout(resolve, 100)); };
window.showScenario = async value => { scenario = value; selected = '9'; window.writes = []; key.value++; await window.flush(); };
</script><template><main style="max-width:600px;margin:20px auto;padding:16px"><CompactionTab :key="key" /></main></template>`);
  await fs.writeFile(path.join(output, 'entry.js'), `import {createApp} from 'vue';import {createPinia} from 'pinia';
import App from './App.vue';window.runtimeErrors=[];
window.addEventListener('error',event=>window.runtimeErrors.push(event.message));
window.addEventListener('unhandledrejection',event=>window.runtimeErrors.push(String(event.reason)));
document.body.style.background = 'var(--lx-surface)';
createApp(App).use(createPinia()).mount('#app');`);
  await fs.writeFile(path.join(output, 'index.html'), '<!doctype html><html><head><meta charset="utf-8"></head><body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>');
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  const { default: tailwind } = await import('@tailwindcss/postcss');
  await build({ configFile: false, root: output, base: './', plugins: [vue()], logLevel: 'error',
    resolve: { dedupe: ['vue', 'pinia'] }, css: { postcss: { plugins: [tailwind()] } },
    build: { target: 'esnext', outDir: path.join(output, 'dist'), emptyOutDir: true } });
  const window = new BrowserWindow({ width: 760, height: 760, show: false,
    webPreferences: { contextIsolation: true, offscreen: true, backgroundThrottling: false } });
  await window.loadFile(path.join(output, 'dist/index.html'));
  const evaluate = code => window.webContents.executeJavaScript(code);
  await evaluate('window.flush()');
  const switchSelector = '[data-testid=bypass-compaction-switch]';
  // 模型目录为空：开关仍可切换（是否执行与有没有模型解耦），下拉只剩「不使用」并由引导卡片提示去添加。
  await evaluate("window.showScenario('deleted')");
  assert.equal(await evaluate(`document.querySelector('${switchSelector}').disabled`), false,
    '开关不依赖模型可用性');
  await evaluate(`document.querySelector('${switchSelector}').click(); window.flush()`);
  assert.deepEqual(await evaluate('window.writes'), [{bypassCompaction: false}]);
  assert.equal(await evaluate(`document.querySelector('${switchSelector}').getAttribute('aria-checked')`), 'false');
  assert.match(await evaluate('document.querySelector("[data-testid=bypass-model-card]").textContent'), /没有可用模型|添加模型/);

  await evaluate("window.showScenario('params-error')");
  assert.match(await evaluate('document.querySelector("[data-testid=compaction-advanced-card]").textContent'), /压缩参数读取失败/);

  await evaluate("window.showScenario('ready')");
  assert.match(await evaluate('document.querySelector("[data-testid=compaction-advanced-card]").textContent'), /4096/);
  assert.equal(await evaluate('document.querySelectorAll("[data-testid=bypass-model-card]").length'), 1);
  // 触发器保留「提供商 / 模型」口径：分组把提供商提到组标题上，但不该把它从触发器里丢掉
  assert.match(await evaluate('(document.querySelector("[data-testid=bypass-model-select]")?.textContent || "")'),
    /测试提供商 \/ summary/, '旁路模型触发器应显示「提供商 / 模型」');
  await evaluate('document.querySelector("[data-testid=bypass-model-select]").click();window.flush()');
  // 模型下拉按提供商分组：组标题带数量徽标，选项里不再重复提供商前缀
  assert.match(await evaluate('(document.querySelector("[role=listbox]")?.textContent || "")'), /测试提供商.*1/,
    '旁路模型下拉必须按提供商分组');
  await evaluate('document.querySelector(\'[role=option][data-value=""]\').click();window.flush()');
  assert.deepEqual(await evaluate('window.writes'), [{bypassModelId: null}], '旁路模型保存走 bypassModelId');
  await evaluate('window.writes = []');
  await evaluate('document.querySelector("[data-testid=image-model-select]").click();window.flush()');
  // 分组默认折叠：先展开提供商组，再点组内模型
  await evaluate('document.querySelector("[role=listbox] button[aria-expanded]").click();window.flush()');
  await evaluate('document.querySelector(\'[role=option][data-value="21"]\').click();window.flush()');
  assert.deepEqual(await evaluate('window.writes'),[{imageModelId:'21'}]);
  await evaluate('(async()=>{const input=document.querySelector("[data-testid=image-generation-limit]");input.value="2";input.dispatchEvent(new Event("input",{bubbles:true}));input.dispatchEvent(new Event("change",{bubbles:true}));await window.flush()})()');
  assert.deepEqual(await evaluate('window.writes[1]'),{imageGenerationMaxCalls:2});
  await evaluate('(async()=>{const input=document.querySelector("[data-testid=image-generation-limit]");input.value="21";input.dispatchEvent(new Event("input",{bubbles:true}));input.dispatchEvent(new Event("change",{bubbles:true}));await window.flush()})()');
  assert.equal(await evaluate('window.writes.length'),2);
  assert.match(await evaluate('document.querySelector("[data-testid=image-model-card]").textContent'),/0~20/);
  await evaluate('(async()=>{const input=document.querySelector("[data-testid=image-generation-limit]");input.value="2";input.dispatchEvent(new Event("input",{bubbles:true}));input.dispatchEvent(new Event("change",{bubbles:true}));await window.flush()})()');
  // 语音模型两路：朗读与语音输入各自落自己的字段，互不覆盖
  await evaluate('window.writes = []');
  await evaluate('document.querySelector("[data-testid=speech-model-select]").click();window.flush()');
  await evaluate('(document.querySelector(\'[role=listbox] button[aria-expanded="false"]\')||{click(){}}).click();window.flush()');
  await evaluate('document.querySelector(\'[role=option][data-value="31"]\').click();window.flush()');
  assert.deepEqual(await evaluate('window.writes'),[{speechModelId:'31'}],'朗读模型保存走 speechModelId');
  assert.match(await evaluate('(document.querySelector("[data-testid=speech-model-select]")?.textContent || "")'),
    /测试提供商 \/ tts/, '朗读模型触发器应是「提供商 / 模型」');
  await evaluate('document.querySelector("[data-testid=transcription-model-select]").click();window.flush()');
  await evaluate('(document.querySelector(\'[role=listbox] button[aria-expanded="false"]\')||{click(){}}).click();window.flush()');
  await evaluate('document.querySelector(\'[role=option][data-value="31"]\').click();window.flush()');
  assert.deepEqual(await evaluate('window.writes[1]'),{transcriptionModelId:'31'},'语音输入模型保存走 transcriptionModelId');
  for (const dark of [false, true]) {
    await evaluate(`window.setDark(${dark}); window.flush()`);
    assert.equal(await evaluate('document.documentElement.dataset.theme'), dark ? 'dark' : 'light');
    await fs.writeFile(path.join(output, `fixture-${dark ? 'dark' : 'light'}.png`),
      (await window.webContents.capturePage()).toPNG());
  }
  assert.deepEqual(await evaluate('window.runtimeErrors'), []);
  clearTimeout(deadline);
  console.log('PASS 其它模型配置：压缩设置、生图模型选择、调用限额保存与校验、浅深主题');
  app.exit(0);
}).catch(error => { console.error(error); clearTimeout(deadline); app.exit(1); });
