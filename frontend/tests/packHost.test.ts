import assert from 'node:assert/strict';
import test from 'node:test';
import {defineComponent} from 'vue';
import {
  PACK_STORAGE_KEY,
  PACK_STYLE_ATTR,
  buildPackCss,
  resetAllPacksWithEnv,
  selectPackWithEnv,
  toPackMeta,
  usePackHost,
} from '../src/packs/packHost';
import {listOfficialPacksByCategory} from '../src/packs/packRegistry';
import type {OfficialPackCategory, OfficialPackDefinition, OfficialPackEntry} from '../src/packs/types';

function createFakeDom() {
  const styles: Array<{ attrs: Record<string, string>; textContent: string; remove: () => void }> = [];
  const head = {
    querySelectorAll(selector: string) {
      const exactMatch = selector.match(/^style\[data-lx-pack="([^"]+)"\]$/);
      if (exactMatch) {
        return styles.filter(s => s.attrs[PACK_STYLE_ATTR] === exactMatch[1]);
      }
      if (selector === `style[${PACK_STYLE_ATTR}]`) {
        return [...styles];
      }
      return [];
    },
    appendChild(el: { attrs: Record<string, string>; textContent: string; remove: () => void }) {
      styles.push(el);
    },
  };
  const doc = {
    head,
    createElement(tag: string) {
      assert.equal(tag, 'style');
      const node = {
        attrs: {} as Record<string, string>,
        textContent: '',
        setAttribute(k: string, v: string) {
          this.attrs[k] = v;
        },
        remove() {
          const idx = styles.indexOf(node);
          if (idx >= 0) styles.splice(idx, 1);
        },
      };
      return node;
    },
  };
  return { doc: doc as unknown as Document, styles };
}

function createFakeStorage() {
  const map = new Map<string, string>();
  return {
    storage: {
      getItem: (k: string) => map.get(k) ?? null,
      setItem: (k: string, v: string) => {
        map.set(k, v);
      },
      removeItem: (k: string) => {
        map.delete(k);
      },
    } as unknown as Storage,
    map,
  };
}

function makeEntry(
  id: string,
  category: OfficialPackCategory,
  load: () => Promise<OfficialPackDefinition>,
): OfficialPackEntry {
  return {
    meta: {
      id,
      category,
      name: id,
      description: id,
      version: '1.0.0',
      capabilities: [category],
    },
    load,
  };
}

test('buildPackCss 生成 @font-face、字体变量及自定义 CSS', () => {
  const def: OfficialPackDefinition = {
    id: 'demo',
    fonts: [
      { family: 'DemoSans', src: '/fonts/sans.woff2', weight: '400', target: 'sans' },
      { family: 'DemoCode', src: '/fonts/code.woff2', target: 'code' },
    ],
    cssText: ':root { --lx-accent: #ff0000; }',
  };
  const css = buildPackCss(def);
  assert.match(css, /@font-face/);
  assert.match(css, /font-family: 'DemoSans'/);
  assert.match(css, /--font-sans: 'DemoSans'/);
  assert.match(css, /--font-lx-code: 'DemoCode'/);
  assert.match(css, /--lx-accent: #ff0000;/);
});

test('selectPackWithEnv 支持跨分类叠加、单分类卸载零残留与全部重置', async () => {
  const { doc, styles } = createFakeDom();
  const { storage, map } = createFakeStorage();
  const FakeBg = defineComponent({ name: 'FakeBg', render: () => null });
  const FakeSend = defineComponent({ name: 'FakeSend', render: () => null });

  const entries: Record<string, OfficialPackEntry> = {
    themeA: makeEntry('themeA', 'theme', async () => ({
      id: 'themeA',
      cssText: ':root { --lx-accent: #111111; }',
    })),
    bgA: makeEntry('bgA', 'background', async () => ({
      id: 'bgA',
      slots: { background: { surface: FakeBg } },
    })),
    compA: makeEntry('compA', 'motion', async () => ({
      id: 'compA',
      cssText: '.codex-text-arrival { animation-duration: 500ms; }',
      slots: { chatInput: { sendButton: FakeSend } },
    })),
  };

  const host = usePackHost();
  resetAllPacksWithEnv({ doc, storage });

  // 1. 叠加激活 theme + background + component
  assert.equal(await selectPackWithEnv('theme', 'themeA', { doc, storage, lookup: id => entries[id] }), true);
  assert.equal(await selectPackWithEnv('background', 'bgA', { doc, storage, lookup: id => entries[id] }), true);
  assert.equal(await selectPackWithEnv('motion', 'compA', { doc, storage, lookup: id => entries[id] }), true);

  assert.equal(host.activePackCount.value, 3);
  assert.equal(styles.length, 2); // bgA 无 cssText，themeA 与 compA 各一条 style
  assert.equal(host.packSlots.background.surface, FakeBg);
  assert.equal(host.packSlots.chatInput.sendButton, FakeSend);
  assert.deepEqual(JSON.parse(map.get(PACK_STORAGE_KEY)!), {
    theme: 'themeA',
    background: 'bgA',
    motion: 'compA',
  });

  // 2. 单独停用 background：其他分类样式与 sendButton Slot 保持生效
  assert.equal(await selectPackWithEnv('background', null, { doc, storage, lookup: id => entries[id] }), true);
  assert.equal(host.activePackCount.value, 2);
  assert.equal(host.packSlots.background.surface, undefined);
  assert.equal(host.packSlots.chatInput.sendButton, FakeSend);
  assert.equal(styles.length, 2);

  // 3. 一键全部重置：style、slot 与持久化全部清空
  resetAllPacksWithEnv({ doc, storage });
  assert.equal(host.activePackCount.value, 0);
  assert.equal(styles.length, 0);
  assert.equal(host.packSlots.chatInput.sendButton, undefined);
  assert.equal(map.has(PACK_STORAGE_KEY), false);
});

test('selectPackWithEnv 单分类加载失败时仅回滚该分类（Fail-Closed）', async () => {
  const { doc, styles } = createFakeDom();
  const { storage } = createFakeStorage();
  const entries: Record<string, OfficialPackEntry> = {
    themeA: makeEntry('themeA', 'theme', async () => ({
      id: 'themeA',
      cssText: ':root { --lx-accent: #111111; }',
    })),
    brokenFont: makeEntry('brokenFont', 'font', async () => {
      throw new Error('font load failed');
    }),
  };

  const host = usePackHost();
  resetAllPacksWithEnv({ doc, storage });

  await selectPackWithEnv('theme', 'themeA', { doc, storage, lookup: id => entries[id] });
  const ok = await selectPackWithEnv('font', 'brokenFont', { doc, storage, lookup: id => entries[id] });

  assert.equal(ok, false);
  assert.equal(host.activePackIds.value.font, undefined);
  assert.equal(host.activePackIds.value.theme, 'themeA');
  assert.equal(styles.length, 1);
  assert.match(host.activePackError.value ?? '', /font load failed/);
});

test('selectPackWithEnv 支持 interactionCard 插槽覆盖审批卡与计划卡，停用后自动清空', async () => {
  const { doc } = createFakeDom();
  const { storage } = createFakeStorage();
  const CustomApproval = defineComponent({ name: 'CustomApprovalCard', render: () => null });
  const CustomPlan = defineComponent({ name: 'CustomPlanCard', render: () => null });
  const entries: Record<string, OfficialPackEntry> = {
    cardPack: makeEntry('cardPack', 'interactionCard', async () => ({
      id: 'cardPack',
      slots: {
        interactionCard: {
          approvalCard: CustomApproval,
          planCard: CustomPlan,
        },
      },
    })),
  };

  const host = usePackHost();
  resetAllPacksWithEnv({ doc, storage });

  await selectPackWithEnv('interactionCard', 'cardPack', { doc, storage, lookup: id => entries[id] });
  assert.equal(host.packSlots.interactionCard.approvalCard, CustomApproval);
  assert.equal(host.packSlots.interactionCard.planCard, CustomPlan);

  await selectPackWithEnv('interactionCard', null, { doc, storage, lookup: id => entries[id] });
  assert.equal(host.packSlots.interactionCard.approvalCard, undefined);
  assert.equal(host.packSlots.interactionCard.planCard, undefined);
});

test('taskProgress 与 interactionCard 两个收敛类目支持独立激活与叠加', async () => {
  const motionPacks = listOfficialPacksByCategory('motion');
  const taskProgressPacks = listOfficialPacksByCategory('taskProgress');
  const interactionPacks = listOfficialPacksByCategory('interactionCard');
  assert.equal(motionPacks.length, 3);
  assert.deepEqual(
    taskProgressPacks.map(item => item.meta.id),
    [
      'neon-hud-background-task',
      'amber-craft-background-task',
      'neon-hud-checklist',
      'amber-craft-checklist',
      'neon-hud-pending-queue',
      'amber-craft-pending-queue',
      'liquid-glass-tp-bg',
      'liquid-glass-tp-checklist',
      'liquid-glass-tp-queue',
    ],
  );
  assert.deepEqual(
    taskProgressPacks.filter(item => item.meta.taskProgressTab === 'background').map(item => item.meta.id),
    ['neon-hud-background-task', 'amber-craft-background-task', 'liquid-glass-tp-bg'],
  );
  assert.deepEqual(
    taskProgressPacks.filter(item => item.meta.taskProgressTab === 'checklist').map(item => item.meta.id),
    ['neon-hud-checklist', 'amber-craft-checklist', 'liquid-glass-tp-checklist'],
  );
  assert.deepEqual(
    taskProgressPacks.filter(item => item.meta.taskProgressTab === 'pendingQueue').map(item => item.meta.id),
    ['neon-hud-pending-queue', 'amber-craft-pending-queue', 'liquid-glass-tp-queue'],
  );
  assert.deepEqual(
    interactionPacks.map(item => item.meta.id),
    [
      'amber-guard-approval',
      'cyber-aurora-approval',
      'emerald-blueprint-plan',
      'sunset-editorial-plan',
      'rpg-quest-choice',
      'neon-pill-choice',
      'liquid-glass-ic-approval',
      'liquid-glass-ic-plan',
      'liquid-glass-ic-choice',
    ],
  );
  assert.deepEqual(
    interactionPacks.filter(item => item.meta.interactionTab === 'approval').map(item => item.meta.id),
    ['amber-guard-approval', 'cyber-aurora-approval', 'liquid-glass-ic-approval'],
  );
  assert.deepEqual(
    interactionPacks.filter(item => item.meta.interactionTab === 'plan').map(item => item.meta.id),
    ['emerald-blueprint-plan', 'sunset-editorial-plan', 'liquid-glass-ic-plan'],
  );
  assert.deepEqual(
    interactionPacks.filter(item => item.meta.interactionTab === 'choice').map(item => item.meta.id),
    ['rpg-quest-choice', 'neon-pill-choice', 'liquid-glass-ic-choice'],
  );

  const { doc } = createFakeDom();
  const { storage } = createFakeStorage();
  const host = usePackHost();
  resetAllPacksWithEnv({ doc, storage });

  const stubBg = defineComponent({ name: 'StubBackgroundPanel', render: () => null });
  const stubChecklist = defineComponent({ name: 'StubChecklistPanel', render: () => null });
  const stubPending = defineComponent({ name: 'StubPendingQueuePanel', render: () => null });
  const stubApproval = defineComponent({ name: 'StubApprovalPackCard', render: () => null });
  const stubPlan = defineComponent({ name: 'StubPlanPackCard', render: () => null });
  const stubChoice = defineComponent({ name: 'StubChoicePackCard', render: () => null });
  const lookup = (id: string): OfficialPackEntry | undefined => {
    const entry = taskProgressPacks.find(item => item.meta.id === id)
      ?? interactionPacks.find(item => item.meta.id === id);
    if (!entry) return undefined;
    return {
      meta: entry.meta,
      load: async () => ({
        id: entry.meta.id,
        slots: entry.meta.category === 'taskProgress'
          ? entry.meta.taskProgressTab === 'checklist'
            ? { taskProgress: { checklistPanel: stubChecklist } }
            : entry.meta.taskProgressTab === 'pendingQueue'
              ? { taskProgress: { pendingQueuePanel: stubPending } }
              : { taskProgress: { backgroundPanel: stubBg } }
          : entry.meta.interactionTab === 'plan'
            ? { interactionCard: { planCard: stubPlan } }
            : entry.meta.interactionTab === 'choice'
              ? { interactionCard: { choiceGroup: stubChoice } }
              : { interactionCard: { approvalCard: stubApproval } },
      }),
    };
  };

  assert.equal(await selectPackWithEnv('taskProgress', 'neon-hud-background-task', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('taskProgress', 'amber-craft-checklist', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('taskProgress', 'neon-hud-pending-queue', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('interactionCard', 'amber-guard-approval', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('interactionCard', 'emerald-blueprint-plan', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('interactionCard', 'rpg-quest-choice', { doc, storage, lookup }), true);

  assert.equal(host.packSlots.taskProgress.backgroundPanel, stubBg);
  assert.equal(host.packSlots.taskProgress.checklistPanel, stubChecklist);
  assert.equal(host.packSlots.taskProgress.pendingQueuePanel, stubPending);
  assert.equal(host.packSlots.interactionCard.approvalCard, stubApproval);
  assert.equal(host.packSlots.interactionCard.planCard, stubPlan);
  assert.equal(host.packSlots.interactionCard.choiceGroup, stubChoice);
  assert.equal(host.activePackCount.value, 6);

  // 停用 taskProgress 的 checklist 子 Tab，background 与 pendingQueue 保持生效
  assert.equal(await selectPackWithEnv('taskProgress', null, { doc, storage, lookup, taskProgressTab: 'checklist' }), true);
  assert.equal(host.packSlots.taskProgress.checklistPanel, undefined);
  assert.equal(host.packSlots.taskProgress.backgroundPanel, stubBg);
  assert.equal(host.packSlots.taskProgress.pendingQueuePanel, stubPending);
  assert.equal(host.activePackCount.value, 5);

  // 停用 plan 子 Tab，approval 与 choice 保持生效
  assert.equal(await selectPackWithEnv('interactionCard', null, { doc, storage, lookup, interactionTab: 'plan' }), true);
  assert.equal(host.packSlots.interactionCard.planCard, undefined);
  assert.equal(host.packSlots.interactionCard.approvalCard, stubApproval);
  assert.equal(host.packSlots.interactionCard.choiceGroup, stubChoice);
  assert.equal(host.activePackCount.value, 4);

  resetAllPacksWithEnv({ doc, storage });
  assert.equal(host.packSlots.taskProgress.backgroundPanel, undefined);
  assert.equal(host.packSlots.taskProgress.checklistPanel, undefined);
  assert.equal(host.packSlots.taskProgress.pendingQueuePanel, undefined);
  assert.equal(host.packSlots.interactionCard.approvalCard, undefined);
  assert.equal(host.packSlots.interactionCard.planCard, undefined);
  assert.equal(host.packSlots.interactionCard.choiceGroup, undefined);
  assert.equal(host.activePackCount.value, 0);
});

test('chatMessage 五个子 Tab 支持内置 Slot 与纯 CSS 极限包独立叠加与停用', async () => {
  const { doc } = createFakeDom();
  const { storage } = createFakeStorage();
  const host = usePackHost();
  resetAllPacksWithEnv({ doc, storage });

  const chatMessagePacks = listOfficialPacksByCategory('chatMessage');
  assert.deepEqual(
    chatMessagePacks.filter(item => item.meta.chatMessageTab === 'userMessage').map(item => item.meta.id),
    ['terminal-tui-user-message', 'cyber-wireframe-user-message', 'liquid-glass-cm-user'],
  );
  assert.deepEqual(
    chatMessagePacks.filter(item => item.meta.chatMessageTab === 'messageItem').map(item => item.meta.id),
    ['terminal-tui-message-stream', 'cyber-wireframe-message-stream', 'liquid-glass-cm-item'],
  );
  assert.deepEqual(
    chatMessagePacks.filter(item => item.meta.chatMessageTab === 'processThought').map(item => item.meta.id),
    ['terminal-tui-thought', 'cyber-wireframe-thought', 'liquid-glass-cm-thought'],
  );
  assert.deepEqual(
    chatMessagePacks.filter(item => item.meta.chatMessageTab === 'processTool').map(item => item.meta.id),
    ['terminal-tui-tool', 'cyber-wireframe-tool', 'liquid-glass-cm-tool'],
  );
  assert.deepEqual(
    chatMessagePacks.filter(item => item.meta.chatMessageTab === 'processSubAgent').map(item => item.meta.id),
    ['terminal-tui-sub-agent', 'cyber-wireframe-sub-agent', 'liquid-glass-cm-subagent'],
  );

  const stubUserBody = { name: 'StubUserBody' };
  const stubBody = { name: 'StubBody' };
  const stubActions = { name: 'StubActions' };
  const stubThought = { name: 'StubThought' };
  const stubTool = { name: 'StubTool' };
  const stubSubAgent = { name: 'StubSubAgent' };

  const lookup = (packId: string): OfficialPackEntry | undefined => {
    const entry = chatMessagePacks.find(item => item.meta.id === packId);
    if (!entry) return undefined;
    return {
      meta: entry.meta,
      load: async () => {
        if (entry.meta.id === 'terminal-tui-user-message') {
          return { id: entry.meta.id, slots: { chatMessage: { userBody: stubUserBody } } };
        }
        if (entry.meta.id === 'terminal-tui-message-stream') {
          return { id: entry.meta.id, slots: { chatMessage: { body: stubBody, actions: stubActions } } };
        }
        if (entry.meta.id === 'terminal-tui-thought') {
          return { id: entry.meta.id, slots: { chatMessage: { processThought: stubThought } } };
        }
        if (entry.meta.id === 'terminal-tui-tool') {
          return { id: entry.meta.id, slots: { chatMessage: { processTool: stubTool } } };
        }
        if (entry.meta.id === 'terminal-tui-sub-agent') {
          return { id: entry.meta.id, slots: { chatMessage: { processSubAgent: stubSubAgent } } };
        }
        return { id: entry.meta.id, cssText: `[data-slot="test-${entry.meta.id}"] { color: red; }` };
      },
    };
  };

  assert.equal(await selectPackWithEnv('chatMessage', 'terminal-tui-user-message', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('chatMessage', 'terminal-tui-message-stream', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('chatMessage', 'terminal-tui-thought', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('chatMessage', 'terminal-tui-tool', { doc, storage, lookup }), true);
  assert.equal(await selectPackWithEnv('chatMessage', 'terminal-tui-sub-agent', { doc, storage, lookup }), true);

  assert.equal(host.packSlots.chatMessage.userBody, stubUserBody);
  assert.equal(host.packSlots.chatMessage.body, stubBody);
  assert.equal(host.packSlots.chatMessage.actions, stubActions);
  assert.equal(host.packSlots.chatMessage.processThought, stubThought);
  assert.equal(host.packSlots.chatMessage.processTool, stubTool);
  assert.equal(host.packSlots.chatMessage.processSubAgent, stubSubAgent);
  assert.equal(host.activePackCount.value, 5);

  // 将 processTool 切换为纯 CSS 极限包，其它 4 个子 Tab 的 Slot 保持不变
  assert.equal(await selectPackWithEnv('chatMessage', 'cyber-wireframe-tool', { doc, storage, lookup }), true);
  assert.equal(host.packSlots.chatMessage.processTool, undefined);
  assert.equal(host.packSlots.chatMessage.userBody, stubUserBody);
  assert.equal(host.packSlots.chatMessage.processThought, stubThought);
  assert.equal(host.activePackCount.value, 5);

  resetAllPacksWithEnv({ doc, storage });
  assert.equal(host.packSlots.chatMessage.userBody, undefined);
  assert.equal(host.packSlots.chatMessage.body, undefined);
  assert.equal(host.packSlots.chatMessage.actions, undefined);
  assert.equal(host.packSlots.chatMessage.processThought, undefined);
  assert.equal(host.packSlots.chatMessage.processTool, undefined);
  assert.equal(host.packSlots.chatMessage.processSubAgent, undefined);
  assert.equal(host.activePackCount.value, 0);
});

/**
 * 外部包（本地自定义目录 / GitHub 远程）的子 Tab 归类必须过这里。
 *
 * <p>守卫的是「少搬一个字段」这类静默缺陷：主进程已经透传，若 `toPackMeta` 再漏一次，
 * 设置页会把该包挂到默认子 Tab，同类目下第二个包直接覆盖第一个，而全程没有任何报错。</p>
 */
test('toPackMeta 透传外部包的三个子 Tab 归类字段', () => {
  const meta = toPackMeta({
    id: 'my-terminal-tool',
    category: 'chatMessage',
    chatMessageTab: 'processTool',
    taskProgressTab: 'pendingQueue',
    interactionTab: 'choice',
    name: '我的终端工具行',
    description: '',
    version: '1.0.0',
  });

  assert.equal(meta.chatMessageTab, 'processTool', 'chatMessageTab 丢失：包会落到 userMessage 子 Tab');
  assert.equal(meta.taskProgressTab, 'pendingQueue', 'taskProgressTab 丢失：包会落到 background 子 Tab');
  assert.equal(meta.interactionTab, 'choice', 'interactionTab 丢失：包会落到 approval 子 Tab');
});

test('toPackMeta 缺省子 Tab 时不凭空补一个默认值', () => {
  const meta = toPackMeta({
    id: 'plain-theme',
    category: 'theme',
    name: '普通主题',
    description: '',
    version: '1.0.0',
  });

  assert.equal(meta.interactionTab, undefined);
  assert.equal(meta.taskProgressTab, undefined);
  assert.equal(meta.chatMessageTab, undefined);
});

test('主题皮肤 preset 一键覆盖 8 项且支持后续单项自由替换', async () => {
  const { doc } = createFakeDom();
  const { storage } = createFakeStorage();
  const liquidTheme = listOfficialPacksByCategory('theme').find(p => p.meta.id === 'liquid-glass');
  assert.ok(liquidTheme?.meta.preset, 'liquid-glass 必须声明全套 preset');

  const stubLookup = (id: string): OfficialPackEntry | undefined => {
    if (id === 'liquid-glass') {
      return {
        meta: liquidTheme.meta,
        load: async () => ({ id: 'liquid-glass', cssText: ':root { --lx-accent: #38bdf8; }' }),
      };
    }
    if (id === 'orbital-deck-input') {
      return makeEntry(id, 'input', async () => ({ id, cssText: '[data-slot="chat-input-card"] {}' }));
    }
    const preset = liquidTheme.meta.preset!;
    const directMap: Partial<Record<OfficialPackCategory, string>> = {
      font: preset.font,
      background: preset.background,
      sidebar: preset.sidebar,
      input: preset.input,
      motion: preset.motion,
    };
    for (const [cat, val] of Object.entries(directMap)) {
      if (val === id) return makeEntry(id, cat as OfficialPackCategory, async () => ({ id, cssText: `/* ${id} */` }));
    }
    for (const [tab, val] of Object.entries(preset.taskProgress ?? {})) {
      if (val === id) {
        return {
          meta: { id, category: 'taskProgress', taskProgressTab: tab as 'background', name: id, description: '', version: '1.0.0', capabilities: [] },
          load: async () => ({ id, cssText: `/* ${id} */` }),
        };
      }
    }
    for (const [tab, val] of Object.entries(preset.interactionCard ?? {})) {
      if (val === id) {
        return {
          meta: { id, category: 'interactionCard', interactionTab: tab as 'approval', name: id, description: '', version: '1.0.0', capabilities: [] },
          load: async () => ({ id, cssText: `/* ${id} */` }),
        };
      }
    }
    for (const [tab, val] of Object.entries(preset.chatMessage ?? {})) {
      if (val === id) {
        return {
          meta: { id, category: 'chatMessage', chatMessageTab: tab as 'userMessage', name: id, description: '', version: '1.0.0', capabilities: [] },
          load: async () => ({ id, cssText: `/* ${id} */` }),
        };
      }
    }
    return undefined;
  };

  resetAllPacksWithEnv({ doc, storage });
  const ok = await selectPackWithEnv('theme', 'liquid-glass', { doc, storage, lookup: stubLookup });
  assert.equal(ok, true);

  const host = usePackHost();
  assert.equal(host.activePackIds.value.theme, 'liquid-glass');
  assert.equal(host.activePackIds.value.font, 'modern-sans-font');
  assert.equal(host.activePackIds.value.background, 'aurora-glass');
  assert.equal(host.activePackIds.value.sidebar, 'floating-sidebar');
  assert.equal(host.activePackIds.value.input, 'glass-input');
  assert.equal(host.activePackIds.value.motion, 'soft-ink-stream');
  assert.equal(host.activeTaskProgressPackIds.value.background, 'liquid-glass-tp-bg');
  assert.equal(host.activeInteractionPackIds.value.approval, 'liquid-glass-ic-approval');
  assert.equal(host.activeChatMessagePackIds.value.userMessage, 'liquid-glass-cm-user');

  // 单项自由替换：只换 input，其余 7 项保持 liquid-glass 套件不变
  await selectPackWithEnv('input', 'orbital-deck-input', { doc, storage, lookup: stubLookup });
  assert.equal(host.activePackIds.value.input, 'orbital-deck-input');
  assert.equal(host.activePackIds.value.theme, 'liquid-glass');
  assert.equal(host.activePackIds.value.sidebar, 'floating-sidebar');

  resetAllPacksWithEnv({ doc, storage });
});
