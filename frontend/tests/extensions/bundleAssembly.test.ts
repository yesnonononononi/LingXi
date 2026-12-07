import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {defineComponent, h} from 'vue';
import {
    assembleExtensions,
    BUILTIN_BUNDLE,
    globalSlotRegistry,
    resolveSingleEntry,
    STRUCTURE_SLOT_NAMES,
} from '../../src/extensions';

beforeEach(() => {
  globalSlotRegistry.reset();
});

test('assembleExtensions 按内置 bundle -> 权威选择 -> 开发态 patch 顺序装配并可完整回收', () => {
  const DummyA = defineComponent({render: () => h('div', 'A')});
  const DummyB = defineComponent({render: () => h('div', 'B')});

  const dispose = assembleExtensions({
    singleSelections: {'conversation.input.shell': 'theme-a/shell'},
    patch: {
      singleSelections: {'conversation.input.shell': 'theme-b/shell'},
    },
  });

  // 内置结构点已声明
  for (const name of STRUCTURE_SLOT_NAMES) {
    assert.ok(globalSlotRegistry.readDeclaration(name), `缺少声明: ${name}`);
  }

  // patch 覆写了 singleSelections
  globalSlotRegistry.contribute('conversation.input.shell', {key: 'shell', component: DummyA}, 'theme-a');
  globalSlotRegistry.contribute('conversation.input.shell', {key: 'shell', component: DummyB}, 'theme-b');
  const resolved = resolveSingleEntry(
    globalSlotRegistry.listEntries('conversation.input.shell'),
    globalSlotRegistry.readSingleSelection('conversation.input.shell'),
  );
  assert.equal(resolved.status, 'selected');
  if (resolved.status === 'selected') {
    assert.equal(resolved.entry.key, 'theme-b/shell');
  }

  // 停用 patch disabled 项：跳过 host/structure-slots
  dispose();
  assert.equal(globalSlotRegistry.readDeclaration('conversation.input.shell'), undefined);

  const disposeDisabled = assembleExtensions({
    bundle: BUILTIN_BUNDLE,
    patch: {disabled: ['host/structure-slots']},
  });
  assert.equal(globalSlotRegistry.readDeclaration('conversation.input.shell'), undefined);
  disposeDisabled();
});
