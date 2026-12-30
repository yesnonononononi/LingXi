import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {h, nextTick} from 'vue';
import {
  cleanupMutantTemp,
  type MutationTable,
  readMutantSource,
  readMutationFlag,
} from './support/mutantSource';

/**
 * 模型徽标「供应商口径」的守护用例（真实组件挂载）。
 *
 * <p>后端 `RequestPreparer#requireAgentPresetModel`：Agent / 指挥者的 `model_id` 留空<b>就是跟随
 * 默认模型</b>（取 `user_configs.model_id`），连默认模型都没有才真跑不起来。徽标原先把「预设留空」
 * 一律画成「未绑定模型」警示，等于把出厂内置 Agent（`modelId = null`）的正常状态报成了故障。</p>
 *
 * <p>这里盯三态：预设留空 + 有默认模型 → 常规色显示「跟随默认模型 · 默认模型名」；预设留空 +
 * 无可用默认模型（或默认模型已不在列表里）→ 才告警；预设绑定 → 照旧显示「模型名 · 来源」。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

interface HarnessOptions {
  compileId?: string;
  extraStubs?: RegExp[];
  moduleStubs?: Array<{test: RegExp; exports: Record<string, unknown>}>;
  sourceOverrides?: Array<{test: RegExp; source: string}>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: HarnessOptions) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
};

const text = (node: MemoryNode): string => node.text + node.children.map(text).join('');
const classOf = (node: MemoryNode): string => String(node.props.class ?? '');

const INPUT_AREA = 'src/components/chat/ChatInputArea.vue';

const MUTATIONS: MutationTable = {
  // 注回原缺陷：预设留空一律判「未绑定模型」，不再回落到默认模型
  'preset-empty-is-warning': source => {
    const anchor = 'const defaultModel = defaultModelName();';
    assert.ok(source.includes(anchor), '补丁锚点失效：找不到默认模型回落判定');
    return source.replace(anchor, "const defaultModel = '';");
  },
};
const mutation = readMutationFlag();

test('变异名必须在变异表内（防止变异静默失效）', () => {
  if (!mutation) return;
  assert.ok(MUTATIONS[mutation], `未知变异: ${mutation}`);
});

type DomStubScope = {
  document?: unknown; URL?: unknown; localStorage?: unknown; Document?: unknown; ShadowRoot?: unknown;
};
const domStubScope = globalThis as unknown as DomStubScope;
const previousDomStubs: DomStubScope = {
  document: domStubScope.document,
  URL: domStubScope.URL,
  localStorage: domStubScope.localStorage,
  Document: domStubScope.Document,
  ShadowRoot: domStubScope.ShadowRoot,
};
domStubScope.document = {addEventListener() {}, removeEventListener() {}};
domStubScope.URL = {createObjectURL: () => 'blob:stub', revokeObjectURL() {}};
domStubScope.localStorage = {getItem: () => null, setItem() {}, removeItem() {}};
// Vue 3.5 的 v-model 指令会做 `rootNode instanceof Document`，Node 里没有这两个构造器。
domStubScope.Document = class DocumentStub {};
domStubScope.ShadowRoot = class ShadowRootStub {};

test.after(() => {
  for (const key of Object.keys(previousDomStubs) as Array<keyof DomStubScope>) {
    if (previousDomStubs[key] === undefined) delete domStubScope[key];
    else domStubScope[key] = previousDomStubs[key];
  }
  cleanupMutantTemp();
});

const DEFAULT_MODEL = {id: '9007199254740993', name: 'deepseek-v3'};
/** 出厂内置 Agent：`modelId = null`（跟随默认模型）。 */
const BUILTIN_AGENT = {id: '2133756539641675777', name: '浏览器操控', modelId: null};
const TEAM = {
  id: '7',
  name: '小队',
  commanderAgentId: BUILTIN_AGENT.id,
  teamAgents: [{agentId: BUILTIN_AGENT.id, responsibility: null, agent: BUILTIN_AGENT}],
};

/** 挂载真实 ChatInputArea：服务层走桩，只读模型徽标。 */
function mountInputArea(t: unknown, props: Record<string, unknown> = {}): MemoryNode {
  const component = harness.componentFromSrc('components/chat/ChatInputArea.vue', {
    compileId: 'driven-model-badge',
    extraStubs: [/ChatInputContextUsage\.vue$/],
    moduleStubs: [
      {
        test: /ChatInputSendButton\.vue$/,
        exports: {
          __esModule: true,
          default: {
            props: ['isSending', 'armed', 'isDark', 'colors', 'onSend'],
            setup: () => () => h('button', {type: 'button', 'data-testid': 'chat-send-button'}),
          },
        },
      },
      {
        test: /services[/\\](interceptor|team|agent|skill)$/,
        exports: {
          default: {get: async () => ({code: 0, errMsg: 'stub'}), post: async () => ({code: 0, errMsg: 'stub'})},
          TeamAPI: {list: async () => ({code: 0, errMsg: 'stub'})},
          AgentAPI: {list: async () => ({code: 0, errMsg: 'stub'}), chatLimits: async () => ({code: 0, errMsg: 'stub'})},
          SkillAPI: {list: async () => ({code: 0, errMsg: 'stub'})},
        },
      },
      {
        // 星光粒子层：模板 ref 会调用 `ping()`，桩必须提供同名方法。
        test: /SparkTrail\.vue$/,
        exports: {
          __esModule: true,
          default: {setup: (_props: unknown, context: {expose: (api: object) => void}) => {
            context.expose({ping() {}});
            return () => null;
          }},
        },
      },
    ],
    sourceOverrides: [{test: /ChatInputArea\.vue$/, source: readMutantSource(INPUT_AREA, mutation, MUTATIONS)}],
  });
  return harness.mountComponent(t, component, {isDark: false, hasActiveSession: true, models: [DEFAULT_MODEL], ...props});
}

/** 模型徽标节点（drivenModel 驱动态的按钮）。 */
function badge(root: MemoryNode): MemoryNode {
  const node = harness.find(root, item => item.props['data-slot'] === 'model-selector');
  assert.ok(node, '未渲染模型徽标：drivenModel 为 null 或徽标被拆掉了');
  return node;
}

test('Agent 未绑定基座模型时沿用默认模型：徽标显示「跟随默认模型 · 模型名」且不告警', async t => {
  const root = mountInputArea(t, {
    agents: [BUILTIN_AGENT], selectedAgentId: BUILTIN_AGENT.id, defaultModelId: DEFAULT_MODEL.id,
  });
  await nextTick();
  const node = badge(root);
  assert.equal(text(node).trim(), '跟随默认模型 · deepseek-v3',
    `预设留空表示跟随默认模型，实际「${text(node)}」`);
  assert.ok(!classOf(node).includes('lx-warning'), `正常态不得用警示色，实际「${classOf(node)}」`);
});

test('Agent 绑定了基座模型：照旧显示「模型名 · Agent 预设」', async t => {
  const bound = {...BUILTIN_AGENT, modelId: DEFAULT_MODEL.id};
  const root = mountInputArea(t, {
    agents: [bound], selectedAgentId: bound.id, defaultModelId: DEFAULT_MODEL.id,
  });
  await nextTick();
  const node = badge(root);
  assert.equal(text(node).trim(), 'deepseek-v3 · Agent 预设', `预设绑定时以预设为准，实际「${text(node)}」`);
  assert.ok(!classOf(node).includes('lx-warning'), '预设已绑定不是故障');
});

test('Agent 未绑基座模型且没有默认模型：才告警，并且文案点明两处都缺', async t => {
  const root = mountInputArea(t, {
    agents: [BUILTIN_AGENT], selectedAgentId: BUILTIN_AGENT.id, defaultModelId: null,
  });
  await nextTick();
  const node = badge(root);
  const shown = text(node);
  assert.ok(shown.includes('浏览器操控') && shown.includes('未绑定模型，且无默认模型'), `警示文案实际「${shown}」`);
  assert.ok(classOf(node).includes('lx-warning'), `这一态必须用警示色，实际「${classOf(node)}」`);
});

test('默认模型指向已删除的模型：与没有默认模型同属告警', async t => {
  const root = mountInputArea(t, {
    agents: [BUILTIN_AGENT], selectedAgentId: BUILTIN_AGENT.id, defaultModelId: '404',
  });
  await nextTick();
  const node = badge(root);
  assert.ok(text(node).includes('未绑定模型，且无默认模型'), `取不到默认模型时不得冒充跟随，实际「${text(node)}」`);
  assert.ok(classOf(node).includes('lx-warning'), '取不到默认模型必须告警');
});

test('团队指挥者同口径：预设留空沿用默认模型', async t => {
  const root = mountInputArea(t, {
    teams: [TEAM], selectedTeamId: TEAM.id, defaultModelId: DEFAULT_MODEL.id,
  });
  await nextTick();
  const node = badge(root);
  assert.equal(text(node).trim(), '跟随默认模型 · deepseek-v3', `指挥者预设留空同样跟随默认模型，实际「${text(node)}」`);
  assert.ok(!classOf(node).includes('lx-warning'), '指挥者跟随默认模型也不是故障');
});
