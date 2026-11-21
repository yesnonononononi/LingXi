import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {defineComponent} from 'vue';
import {
  registerPlugin,
  resetPluginHost,
  resolvePluginProcessRenderer,
  togglePlugin,
  usePluginHost,
} from '../src/plugins/pluginHost';
import {BUILTIN_PLUGINS} from '../src/plugins/builtinPlugins';
import type {ImageProcessItem} from '../src/utils/readImageTools';

const DummyComp = defineComponent({ template: '<div />' });
const HighPriorityComp = defineComponent({ template: '<span />' });

beforeEach(() => {
  resetPluginHost();
});

test('插件注册、停用与热重载自动回收命令和过程渲染器', async () => {
  const host = usePluginHost();

  await registerPlugin({
    id: 'test.alpha',
    name: 'Alpha',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({
        id: 'test.alpha.cmd',
        name: 'alpha',
        desc: 'alpha cmd',
        run() {},
      });
      ctx.registerProcessRenderer({
        id: 'test.alpha.renderer',
        priority: 200,
        match: item => item.tool?.toolName === 'alpha_tool',
        component: DummyComp,
      });
    },
  });

  assert.equal(host.commands.length, 1);
  assert.equal(host.processRenderers.length, 1);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(host.plugins.value[0]?.commandCount, 1);
  assert.equal(host.plugins.value[0]?.rendererCount, 1);

  const toolItem = {
    type: 'tool',
    tool: { toolName: 'alpha_tool', status: 'DONE' },
  } as unknown as ImageProcessItem;

  const matched = resolvePluginProcessRenderer(toolItem, { isDark: true });
  assert.equal(matched?.component, DummyComp);

  // 停用后应彻底释放全部贡献点，resolvePluginProcessRenderer 不再命中
  await togglePlugin('test.alpha');
  assert.equal(host.commands.length, 0);
  assert.equal(host.processRenderers.length, 0);
  assert.equal(host.plugins.value[0]?.active, false);
  const fallback = resolvePluginProcessRenderer(toolItem, { isDark: true });
  assert.equal(fallback, undefined);

  // 再次启用应恢复全部贡献点
  await togglePlugin('test.alpha');
  assert.equal(host.commands.length, 1);
  assert.equal(host.processRenderers.length, 1);
  assert.equal(host.plugins.value[0]?.active, true);

  // 高优先级插件渲染器应覆盖低优先级匹配
  await registerPlugin({
    id: 'test.beta',
    name: 'Beta',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerProcessRenderer({
        id: 'test.beta.renderer',
        priority: 300,
        match: item => item.tool?.toolName === 'alpha_tool',
        component: HighPriorityComp,
      });
    },
  });
  assert.equal(resolvePluginProcessRenderer(toolItem, { isDark: true })?.component, HighPriorityComp);
});

test('插件激活抛错时自动回滚部分注册并记录错误', async () => {
  const host = usePluginHost();

  await registerPlugin({
    id: 'test.broken',
    name: 'Broken',
    version: '1.0.0',
    activate(ctx) {
      ctx.registerCommand({
        id: 'test.broken.cmd',
        name: 'broken',
        desc: 'should rollback',
        run() {},
      });
      throw new Error('boom');
    },
  });

  assert.equal(host.commands.length, 0);
  assert.equal(host.plugins.value[0]?.active, false);
  assert.equal(host.plugins.value[0]?.error, 'boom');
  assert.equal(host.plugins.value[0]?.commandCount, 0);
});

test('内置插件 /now 与 /plugins 可正常激活并交互', async () => {
  const host = usePluginHost();
  for (const plugin of BUILTIN_PLUGINS) {
    await registerPlugin(plugin);
  }

  const names = host.commands.map(c => c.name);
  assert.deepEqual(names, ['now', 'plugins']);

  let buffer = '';
  const nowCmd = host.commands.find(c => c.name === 'now');
  assert.ok(nowCmd);
  await nowCmd.run({
    getText: () => buffer,
    setText: text => { buffer = text; },
    appendText: text => { buffer += text; },
    focusInput: () => {},
  });
  assert.match(buffer, /^\[\d{4}-\d{2}-\d{2} \d{2}:\d{2}\] $/);

  const pluginsCmd = host.commands.find(c => c.name === 'plugins');
  assert.ok(pluginsCmd);
  assert.equal(host.isInspectorOpen.value, false);
  await pluginsCmd.run({
    getText: () => '',
    setText: () => {},
    appendText: () => {},
    focusInput: () => {},
  });
  assert.equal(host.isInspectorOpen.value, true);
});

test('互斥组 exclusiveGroup 自动停用同组旧插件并回收样式与槽位', async () => {
  const host = usePluginHost();
  const SlotCompA = defineComponent({ template: '<div />' });
  const SlotCompB = defineComponent({ template: '<span />' });

  await registerPlugin({
    id: 'pack:input-a',
    name: 'Input A',
    version: '1.0.0',
    exclusiveGroup: 'pack:input',
    activate(ctx) {
      ctx.registerStyle('input', '.a {}');
      ctx.registerSlot('chatInput', { sendButton: SlotCompA }, 5);
    },
  });

  assert.equal(host.pluginSlots.chatInput.sendButton, SlotCompA);
  assert.equal(host.plugins.value[0]?.active, true);
  assert.equal(host.plugins.value[0]?.styleCount, 1);
  assert.equal(host.plugins.value[0]?.slotCount, 1);

  await registerPlugin({
    id: 'pack:input-b',
    name: 'Input B',
    version: '1.0.0',
    exclusiveGroup: 'pack:input',
    activate(ctx) {
      ctx.registerStyle('input', '.b {}');
      ctx.registerSlot('chatInput', { sendButton: SlotCompB }, 5);
    },
  });

  const pluginA = host.plugins.value.find(p => p.id === 'pack:input-a');
  const pluginB = host.plugins.value.find(p => p.id === 'pack:input-b');
  assert.equal(pluginA?.active, false);
  assert.equal(pluginA?.slotCount, 0);
  assert.equal(pluginB?.active, true);
  assert.equal(host.pluginSlots.chatInput.sendButton, SlotCompB);
});
