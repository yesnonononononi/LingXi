import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {defineComponent} from 'vue';
import {globalCommandRegistry, globalSlotRegistry} from '../../src/extensions';
import {resolvePluginProcessRenderer} from '../../src/plugins/pluginHost';
import type {ImageProcessItem} from '../../src/utils/readImageTools';

const makeToolItem = (id: string): ImageProcessItem =>
  ({
    id,
    type: 'tool',
    tool: {id, name: 'custom_tool', status: 'done', args: '{}', result: 'ok'},
  }) as unknown as ImageProcessItem;

beforeEach(() => {
  globalSlotRegistry.reset();
  globalCommandRegistry.reset();
  globalSlotRegistry.declareSlot('conversation.chat.node', {kind: 'chain'} as never);
});

test('C2-D 过程链：通过 globalSlotRegistry 贡献 conversation.chat.node 后被 resolvePluginProcessRenderer 命中', () => {
  const CustomRenderer = defineComponent({template: '<div />'});
  const dispose = globalSlotRegistry.contribute(
    'conversation.chat.node',
    {
      key: 'custom-node',
      priority: 10,
      select: owner => (owner.item.id === 'hit' ? owner.item : null),
      component: CustomRenderer,
    },
    'plugin-a',
  );

  const hit = resolvePluginProcessRenderer(makeToolItem('hit'), {isDark: true});
  assert.equal(hit?.component, CustomRenderer);

  const miss = resolvePluginProcessRenderer(makeToolItem('miss'), {isDark: true});
  assert.equal(miss, undefined);

  dispose();
  const afterDispose = resolvePluginProcessRenderer(makeToolItem('hit'), {isDark: true});
  assert.equal(afterDispose, undefined);
});

test('C2-D 过程链：select 抛出异常时不打崩过程区并回落 undefined', () => {
  globalSlotRegistry.contribute(
    'conversation.chat.node',
    {
      key: 'bad-node',
      priority: 1,
      select: () => {
        throw new Error('boom');
      },
      component: defineComponent({template: '<div />'}),
    },
    'plugin-bad',
  );

  const res = resolvePluginProcessRenderer(makeToolItem('any'), {isDark: false});
  assert.equal(res, undefined);
});

test('C2-D 斜杠命令：globalCommandRegistry 注册与注销直接驱动命令清单', () => {
  const dispose = globalCommandRegistry.register(
    {
      key: 'hello',
      name: 'hello',
      desc: '打招呼',
      run: () => {},
    },
    'plugin-cmd',
  );
  assert.equal(globalCommandRegistry.list().some(c => c.key === 'plugin-cmd/hello'), true);
  dispose();
  assert.equal(globalCommandRegistry.list().some(c => c.key === 'plugin-cmd/hello'), false);
});
