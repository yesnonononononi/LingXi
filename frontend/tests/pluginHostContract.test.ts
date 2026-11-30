import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import {beforeEach, test} from 'node:test';
import {defineComponent, h} from 'vue';
import {globalThemeService} from '../src/extensions';
import {THEME_TOKEN_SOURCE} from '../src/extensions/theme/tokens.source';
import {renderTokensCss} from '../src/extensions/theme/tokensCss';
import {freezeHostComponents, registerHostComponent, resetHostComponents} from '../src/plugins/hostComponents';
import {registerPlugin, resetPluginHost} from '../src/plugins/pluginHost';

const read = (relativePath: string): string =>
  readFileSync(resolve(process.cwd(), relativePath), 'utf8').replace(/\r\n/g, '\n');

/** 生成器写盘用的就是这份算法：运行期给插件的文本必须与磁盘上的 tokens.css 逐字节一致。 */
const tokensCssOnDisk = (): string => read('src/theme/tokens.css');

beforeEach(() => {
  resetPluginHost();
  resetHostComponents();
});

test('令牌 CSS：运行期渲染与 tokens.css 磁盘内容逐字节一致（生成器与插件 API 共用一份算法）', () => {
  const rendered = renderTokensCss(THEME_TOKEN_SOURCE);
  assert.equal(rendered, tokensCssOnDisk(), '渲染算法与生成产物跑偏了：插件注入的令牌会和界面不一致');
  assert.equal(globalThemeService.getTokensCss(), rendered, '主题服务必须直接暴露这份文本');
  // 两种选择器都要在，否则插件注入的令牌在亮色下不生效
  assert.match(rendered, /html\.light,\nhtml\[data-theme="light"\] \{/);
});

test('插件上下文：ctx.theme.getTokensCss() 拿到的就是同一份令牌文本', async () => {
  let received = '';
  await registerPlugin(
    {
      id: 'demo.tokens',
      name: 'Demo Tokens',
      version: '1.0.0',
      activate(ctx) {
        received = ctx.theme.getTokensCss();
      },
    },
    {autoActivate: true},
  );

  assert.equal(received, tokensCssOnDisk(), '插件拿到的令牌文本与宿主令牌表必须同源');
  assert.match(received, /--lx-surface: #080808;/);
});

test('宿主组件白名单：插件拿到的是只读快照，事后登记不会溜进旧快照', () => {
  const Select = defineComponent({render: () => h('div')});
  registerHostComponent('FirstSelect', Select);
  const snapshot = freezeHostComponents();

  registerHostComponent('LateSelect', Select);
  assert.equal(Object.keys(snapshot).length, 1, '快照必须冻结在当时，不能跟着注册表长');
  assert.equal((snapshot as Record<string, unknown>).LateSelect, undefined);
  assert.deepEqual(Object.keys(freezeHostComponents()), ['FirstSelect', 'LateSelect']);
  assert.throws(() => {
    (snapshot as Record<string, unknown>).Injected = Select;
  }, '快照必须只读：插件不许往宿主白名单里塞东西');
});

test('宿主 i18n 桥：插件拿得到宿主的 t()，文案不复制一份', () => {
  const installed = read('src/plugins/installedPlugins.ts');
  assert.match(installed, /import \{t\} from '\.\.\/i18n';/, 'i18n 必须来自宿主字典，插件不自带字典');
  assert.match(installed, /i18n: \{t\}/, 'LingXi.i18n 要暴露 t，供搬进插件的旧功能复用宿主文案');
});

test('宿主接线：main.ts 在加载插件之前登记 LxSelect 与 LxInput，installedPlugins 交冻结快照', () => {
  const main = read('src/main.ts');
  const registerIdx = main.indexOf("registerHostComponent('LxSelect', LxSelect)");
  const inputIdx = main.indexOf("registerHostComponent('LxInput', LxInput)");
  const initIdx = main.indexOf('initInstalledPlugins()');
  assert.ok(registerIdx > 0, 'main.ts 必须在启动装配阶段登记 LxSelect');
  assert.ok(inputIdx > 0, 'main.ts 必须在启动装配阶段登记 LxInput');
  assert.ok(initIdx > registerIdx && initIdx > inputIdx, '登记必须在 initInstalledPlugins() 之前，否则插件拿到的快照是空的');

  const installed = read('src/plugins/installedPlugins.ts');
  assert.match(installed, /const components = freezeHostComponents\(\);/, 'LingXi.components 必须来自冻结快照');
  assert.match(installed, /LingXi: Object\.freeze\(\{[^}]*components/, 'components 必须挂进 globalThis.LingXi');
});
