import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {h, nextTick} from 'vue';

/**
 * 输入行「意图徽标」的守护用例（真实组件挂载）。
 *
 * <p>需求现场（2026-11-13）：协作模式选中团队后，输入框左侧只有一个橙色 `/plan` 徽标，
 * 用户看不到本轮到底跑在哪个团队里。这里盯住三件事：</p>
 * <ol>
 *   <li>选中团队 → 输入行出现团队徽标，文案是团队名；</li>
 *   <li>团队徽标与 `/plan` **同一种纯文本形态**（蓝字、无背景、无边框、无 × 按钮）：</li>
 *   <li>点徽标 → `updateTeam(null)`，只退协作、不动模式。</li>
 * </ol>
 *
 * <p>为什么用组件挂载而不是源码字符串匹配：徽标的可见条件是「有 selectedTeamId 且能解析出团队名」，
 * 只匹配 class 串的话，把 `v-if` 写错也照样绿。等价变异（改颜色但漏改一个徽标）同样只有渲染结果能抓。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
  __vm?: Record<string, (...args: never[]) => unknown>;
  __setProps?: (patch: Record<string, unknown>) => void;
}

interface HarnessOptions {
  compileId?: string;
  extraStubs?: RegExp[];
  moduleStubs?: Array<{test: RegExp; exports: Record<string, unknown>}>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as {
  componentFromSrc: (relative: string, options?: HarnessOptions) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
  findAll: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode[];
};

const text = (node: MemoryNode): string => node.text + node.children.map(text).join('');
const classOf = (node: MemoryNode): string => String(node.props.class ?? '');

type DomStubScope = {
  document?: unknown;
  URL?: unknown;
  localStorage?: unknown;
  Document?: unknown;
  ShadowRoot?: unknown;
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
});

const TEAM = {id: 7, name: '阿尔法小队', agents: []};

/** 默认技能清单：选中技能的用例共用，需要 browser-control 时单独传入。 */
const SKILLS = [{name: 'algorithmic-art', description: '生成算法艺术'}];

/** 外部 ACP 技能口径：本地/外部两个执行体并列，切选中项就切驱动。 */
const AGENTS = [
  {id: 5, name: '本地智能体', kind: 'SYSTEM'},
  {id: 9, name: 'OpenAI Codex', kind: 'EXTERNAL', externalPeerKey: 'codex'}
];

/** 挂载真实 ChatInputArea：子组件与服务层全部走桩，本用例只看徽标。 */
function mountInputArea(
  t: unknown,
  props: Record<string, unknown> = {},
  skills: Array<{name: string; description: string}> = SKILLS
): MemoryNode {
  const component = harness.componentFromSrc('components/chat/ChatInputArea.vue', {
    compileId: 'chat-input-mode-badges',
    extraStubs: [/ChatInputModelSelector\.vue$/, /ChatInputContextUsage\.vue$/],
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
          SkillAPI: {list: async () => ({code: 1, data: skills})},
        },
      },
      {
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
  });
  return harness.mountComponent(t, component, {isDark: false, hasActiveSession: true, teams: [TEAM], ...props});
}

const byTestId = (root: MemoryNode, id: string): MemoryNode | undefined =>
  harness.find(root, node => node.props['data-testid'] === id);

/** 点击带 `.stop` 修饰符的元素：事件对象要能 stopPropagation。 */
function click(node: MemoryNode): void {
  const handler = node.props.onClick as ((event: unknown) => void) | undefined;
  assert.ok(typeof handler === 'function', '节点上没有点击处理器（徽标交互被拆掉了？）');
  handler.call(node, {stopPropagation() {}, preventDefault() {}});
}

test('选中团队：输入行出现团队徽标，文案是团队名', async t => {
  const root = mountInputArea(t, {selectedTeamId: 7});
  await nextTick();
  const badge = byTestId(root, 'chat-input-team-badge');
  assert.ok(badge, '选中团队后必须出现协作徽标');
  assert.ok(text(badge!).includes(TEAM.name), `协作徽标必须显示团队名，实际「${text(badge!)}」`);
});

test('未选团队：不渲染协作徽标（不靠占位文案撑场面）', async t => {
  const root = mountInputArea(t, {selectedTeamId: null});
  await nextTick();
  assert.equal(byTestId(root, 'chat-input-team-badge'), undefined, '没选团队就不该有协作徽标');
});

test('协作徽标与 /agent、Skill 同一种纯文本形态：蓝字、无背景、无边框、无 × 按钮', async t => {
  const root = mountInputArea(t, {
    selectedTeamId: 7,
    selectedAgentId: 9,
    agents: [{id: 9, name: '架构师'}],
  });
  await nextTick();

  const agentBadge = byTestId(root, 'chat-input-agent-badge');
  assert.ok(agentBadge, '选中 Agent 必须有 /agent 徽标');
  const teamBadge = byTestId(root, 'chat-input-team-badge');
  assert.ok(teamBadge, '协作模式必须有团队徽标');

  for (const [name, node] of [['/agent', agentBadge!], ['团队', teamBadge!]] as const) {
    const cls = classOf(node);
    assert.ok(cls.includes('text-lx-accent'), `${name} 必须为蓝色字体，实际「${cls}」`);
    assert.ok(!cls.includes('bg-'), `${name} 不得有背景色，实际「${cls}」`);
    assert.ok(!cls.includes('border'), `${name} 不得有边框，实际「${cls}」`);
  }
  assert.ok(!text(teamBadge!).includes('×'), '团队徽标不应再渲染 × 按钮，点标签本身即退出');
});

/** 改写根组件 props：父级改绑定就是这条路径，用来驱动「选中项变化」后的行为。 */
const setProps = (root: MemoryNode, patch: Record<string, unknown>): void => {
  const setter = root.__setProps;
  assert.ok(setter, 'harness 未暴露 setProps');
  setter!(patch);
};

/** 在输入框敲一个 `/` 唤起快捷指令菜单：技能候选随菜单唤起一同加载，于是只在这一步之后才在。 */
async function openCommandMenu(root: MemoryNode): Promise<MemoryNode> {
  const textarea = harness.find(root, node => node.tag === 'textarea');
  assert.ok(textarea, '找不到 textarea');
  (textarea!.props['onUpdate:modelValue'] as (v: string) => void)('/');
  await nextTick();
  (textarea!.props.onInput as (e: unknown) => void)({
    inputType: 'insertText',
    data: '/',
    isComposing: false,
    target: {value: '/', selectionStart: 1},
  });
  await new Promise(resolve => setTimeout(resolve, 0));
  await nextTick();
  const menu = byTestId(root, 'chat-command-menu');
  assert.ok(menu, '输入 / 必须弹出快捷指令菜单');
  return menu!;
}

/** 命令菜单里按「名称完全相等」定位一行：描述里提到另一个命令名时，包含匹配会选错行。 */
const commandRow = (menu: MemoryNode, name: string): MemoryNode | undefined =>
  harness.find(menu, node => node.tag === 'button'
    && node.children.some(child => child.tag === 'span' && text(child).trim() === name));

/** 从斜杠菜单里选中一个技能（技能唯一的手选入口）。 */
async function pickSkillFromCommandMenu(root: MemoryNode, skillName: string): Promise<void> {
  const menu = await openCommandMenu(root);
  const skillRow = commandRow(menu, skillName);
  assert.ok(skillRow, `快捷指令菜单里找不到技能 ${skillName}`);
  click(skillRow!);
  await nextTick();
}

test('选中 Skill 后展示技能名称占位标签（蓝色字体、无背景和框），发送时以技能 Schema 携带并清空标签', async t => {
  const sent: Array<{text: string; plan: boolean; schemas: Array<{type: string; name?: string}>}> = [];
  const root = mountInputArea(t, {
    onSendMessage: (msg: string, plan: boolean, _team: unknown, _agent: unknown, _images: unknown, _attachments: unknown, schemas: Array<{type: string; name?: string}>) => {
      sent.push({text: msg, plan, schemas: schemas ?? []});
    },
  });
  await nextTick();

  await pickSkillFromCommandMenu(root, 'algorithmic-art');

  const skillBadge = byTestId(root, 'chat-input-skill-badge');
  assert.ok(skillBadge, '选中 Skill 后必须出现占位标签');
  assert.ok(text(skillBadge!).includes('algorithmic-art'), `标签必须显示 skill 名称，实际「${text(skillBadge!)}」`);
  const skillCls = classOf(skillBadge!);
  assert.ok(skillCls.includes('text-lx-accent'), `Skill 标签必须为蓝色字体，实际「${skillCls}」`);
  assert.ok(!skillCls.includes('bg-'), `Skill 标签不得有背景色，实际「${skillCls}」`);
  assert.ok(!skillCls.includes('border'), `Skill 标签不得有边框，实际「${skillCls}」`);

  const textarea = harness.find(root, node => node.tag === 'textarea');
  assert.ok(textarea, '找不到 textarea');
  assert.equal(String(textarea!.props.value ?? ''), '', '选中 Skill 不得往输入框填入提示词模板文本');

  // 输入正文并按 Enter 发送
  (textarea!.props['onUpdate:modelValue'] as (v: string) => void)('画一个分形树');
  await nextTick();
  (textarea!.props.onKeydown as (e: unknown) => void)({
    key: 'Enter',
    isComposing: false,
    shiftKey: false,
    ctrlKey: false,
    metaKey: false,
    altKey: false,
    preventDefault() {},
  });
  await nextTick();

  assert.equal(sent.length, 1, '应该发送一条消息');
  assert.equal(sent[0]!.text.trim(), '画一个分形树',
    `技能不再拼进正文（正文由后端解析注入），实际「${sent[0]!.text}」`);
  assert.deepEqual(sent[0]!.schemas, [{type: 'skill', name: 'algorithmic-art'}],
    '技能必须以结构化 Schema 提交，不能在正文里拼一句提示词');
  assert.equal(byTestId(root, 'chat-input-skill-badge'), undefined, '发送后应清空 Skill 标签');
});

test('只选 Skill 不写正文也可提交：正文为空，载荷带技能 Schema', async t => {
  const sent: Array<{text: string; schemas: Array<{type: string; name?: string}>}> = [];
  const root = mountInputArea(t, {
    onSendMessage: (msg: string, _plan: boolean, _team: unknown, _agent: unknown, _images: unknown, _attachments: unknown, schemas: Array<{type: string; name?: string}>) => {
      sent.push({text: msg, schemas: schemas ?? []});
    },
  });
  await nextTick();

  await pickSkillFromCommandMenu(root, 'algorithmic-art');

  const textarea = harness.find(root, node => node.tag === 'textarea');
  assert.ok(textarea, '找不到 textarea');
  (textarea!.props.onKeydown as (e: unknown) => void)({
    key: 'Enter',
    isComposing: false,
    shiftKey: false,
    ctrlKey: false,
    metaKey: false,
    altKey: false,
    preventDefault() {},
  });
  await nextTick();

  assert.equal(sent.length, 1, '只选 Skill 也必须能发出这一轮');
  assert.equal(sent[0]!.text.trim(), '', '技能不污染正文');
  assert.deepEqual(sent[0]!.schemas, [{type: 'skill', name: 'algorithmic-art'}]);
});

test('点击 Skill 标签本身可清除已选 Skill（无 × 按钮）', async t => {
  const root = mountInputArea(t);
  await nextTick();

  await pickSkillFromCommandMenu(root, 'algorithmic-art');

  const skillBadge = byTestId(root, 'chat-input-skill-badge');
  assert.ok(skillBadge, 'Skill 标签没渲染出来');
  assert.ok(!text(skillBadge!).includes('×'), 'Skill 标签不应再渲染 × 按钮');

  click(skillBadge!);
  await nextTick();
  assert.equal(byTestId(root, 'chat-input-skill-badge'), undefined, '点击标签后必须清除 Skill 标签');
});

test('切到外部 ACP 智能体：清掉已选的 browser-control，普通技能继续带着', async t => {
  const root = mountInputArea(t, {agents: AGENTS, selectedAgentId: 5}, [
    ...SKILLS,
    {name: 'browser-control', description: '内置浏览器'}
  ]);
  await nextTick();

  await pickSkillFromCommandMenu(root, 'browser-control');
  assert.ok(byTestId(root, 'chat-input-skill-badge'), '本地驱动下应能选中 browser-control');

  setProps(root, {selectedAgentId: 9});
  await nextTick();
  assert.equal(byTestId(root, 'chat-input-skill-badge'), undefined,
    '切到外部 ACP 后必须清掉 browser-control：本地 lingxi-browser MCP 不在外部进程手上，这一轮注定被拒');

  setProps(root, {selectedAgentId: 5});
  await nextTick();
  await pickSkillFromCommandMenu(root, 'algorithmic-art');
  setProps(root, {selectedAgentId: 9});
  await nextTick();
  const kept = byTestId(root, 'chat-input-skill-badge');
  assert.ok(kept, '切到外部 ACP 不得丢掉普通技能（本轮手选技能向外部开放）');
  assert.ok(text(kept!).includes('algorithmic-art'), `普通技能应继续带着，实际「${text(kept!)}」`);
});

test('/技能名 正文 直接提交：本轮携带该技能，技能名从正文里剔掉', async t => {
  const sent: Array<{text: string; schemas: Array<{type: string; name?: string}>}> = [];
  const root = mountInputArea(t, {
    onSendMessage: (msg: string, _plan: boolean, _team: unknown, _agent: unknown, _images: unknown, _attachments: unknown, schemas: Array<{type: string; name?: string}>) => {
      sent.push({text: msg, schemas: schemas ?? []});
    },
  });
  await nextTick();

  // 敲 `/` 才去取技能清单：没有清单时 `/algorithmic-art` 只是一段普通文本
  await openCommandMenu(root);
  const textarea = harness.find(root, node => node.tag === 'textarea');
  assert.ok(textarea, '找不到 textarea');
  (textarea!.props['onUpdate:modelValue'] as (v: string) => void)('/algorithmic-art 画一个分形树');
  await nextTick();
  (textarea!.props.onKeydown as (e: unknown) => void)({
    key: 'Enter',
    isComposing: false,
    shiftKey: false,
    ctrlKey: false,
    metaKey: false,
    altKey: false,
    preventDefault() {},
  });
  await nextTick();

  assert.equal(sent.length, 1, '应该发送一条消息');
  assert.equal(sent[0]!.text.trim(), '画一个分形树', '技能名不进正文');
  assert.deepEqual(sent[0]!.schemas, [{type: 'skill', name: 'algorithmic-art'}]);
});

test('挂载时已选中外部 ACP：斜杠菜单里的 browser-control 置灰，普通技能照旧可选', async t => {
  // 挂载即带外部智能体：外部 ACP 那两个立即 watch 会在 setup 里就跑，
  // 一旦它们读到后面才声明的 ref 就是暂时性死区报错（挂载直接抛）。
  const root = mountInputArea(t, {agents: AGENTS, selectedAgentId: 9}, [
    ...SKILLS,
    {name: 'browser-control', description: '内置浏览器'}
  ]);
  await nextTick();

  const menu = await openCommandMenu(root);
  const browserRow = commandRow(menu, 'browser-control');
  const generalRow = commandRow(menu, 'algorithmic-art');
  assert.ok(browserRow && generalRow, '斜杠菜单应列出技能候选');
  assert.equal(browserRow!.props.disabled, true, 'browser-control 强依赖本地 lingxi-browser MCP，外部 ACP 下必须禁用');
  assert.equal(generalRow!.props.disabled, false, '普通技能向外部 ACP 开放');
});

test('会话目标徽标：有 activeGoal 才出现，与 /plan 同款样式，点击派发 clearGoal', async t => {
  const cleared: number[] = [];
  const root = mountInputArea(t, {
    activeGoal: '把测试补到全绿',
    onClearGoal: () => {
      cleared.push(1);
    },
  });
  await nextTick();

  const goalBadge = byTestId(root, 'chat-input-goal-badge');
  assert.ok(goalBadge, '有目标时必须出现目标徽标');
  assert.ok(text(goalBadge!).includes('把测试补到全绿'), `徽标必须显示目标正文，实际「${text(goalBadge!)}」`);
  const goalCls = classOf(goalBadge!);
  assert.ok(goalCls.includes('text-lx-accent'), `目标徽标必须为蓝色字体，实际「${goalCls}」`);
  assert.ok(!goalCls.includes('bg-'), `目标徽标不得有背景色，实际「${goalCls}」`);

  click(goalBadge!);
  await nextTick();
  assert.deepEqual(cleared, [1], '点击目标徽标必须派发 clearGoal（清除由宿主调接口，组件不自己改状态）');

  // 没有目标时不得渲染：徽标是事实投影，不能靠占位撑场面。
  const bare = mountInputArea(t, {activeGoal: null});
  await nextTick();
  assert.equal(byTestId(bare, 'chat-input-goal-badge'), undefined, '没有目标时不该出现目标徽标');
});

test('浏览器填入页面上下文后展示页面标题占位标签（蓝色字体、无背景和框），发送拼接页面信息并点击可清除', async t => {
  const sent: string[] = [];
  const root = mountInputArea(t, {
    onSendMessage: (msg: string) => {
      sent.push(msg);
    },
  });
  await nextTick();

  const vm = root.__vm as {setPageContext?: (ctx: {title: string; url: string} | null) => void} | undefined;
  assert.ok(vm && typeof vm.setPageContext === 'function', 'ChatInputArea 必须暴露 setPageContext');
  vm.setPageContext({
    title: '抖音精选电脑版 - 抖音旗下优质视频平台',
    url: 'https://www.douyin.com/jingxuan',
  });
  await nextTick();

  const pageBadge = byTestId(root, 'chat-input-page-badge');
  assert.ok(pageBadge, '设置页面上下文后必须出现占位标签');
  assert.ok(text(pageBadge!).includes('抖音精选电脑版'), `标签必须显示页面标题，实际「${text(pageBadge!)}」`);
  assert.ok(!text(pageBadge!).includes('×'), '页面标签不应渲染 × 按钮');
  const pageCls = classOf(pageBadge!);
  assert.ok(pageCls.includes('text-lx-accent'), `页面标签必须为蓝色字体，实际「${pageCls}」`);
  assert.ok(!pageCls.includes('bg-'), `页面标签不得有背景色，实际「${pageCls}」`);
  assert.ok(!pageCls.includes('border'), `页面标签不得有边框，实际「${pageCls}」`);

  // 点击标签本身清除
  click(pageBadge!);
  await nextTick();
  assert.equal(byTestId(root, 'chat-input-page-badge'), undefined, '点击页面标签后必须清除');

  // 重新设置并直接按 Enter 发送
  vm.setPageContext({
    title: '抖音精选电脑版',
    url: 'https://www.douyin.com/jingxuan',
  });
  await nextTick();
  const textarea = harness.find(root, node => node.tag === 'textarea');
  assert.ok(textarea, '找不到 textarea');
  (textarea!.props.onKeydown as (e: unknown) => void)({
    key: 'Enter',
    isComposing: false,
    shiftKey: false,
    ctrlKey: false,
    metaKey: false,
    altKey: false,
    preventDefault() {},
  });
  await nextTick();

  assert.equal(sent.length, 1, '应该发送一条消息');
  assert.ok(sent[0]!.includes('针对页面【抖音精选电脑版】(https://www.douyin.com/jingxuan)'), `发送内容应包含页面上下文，实际「${sent[0]!}」`);
  assert.equal(byTestId(root, 'chat-input-page-badge'), undefined, '发送后应清空页面标签');
});

test('点协作徽标只退协作：updateTeam(null)，锁定态点击不派发', async t => {
  const updates: unknown[] = [];
  const root = mountInputArea(t, {
    selectedTeamId: 7,
    onUpdateTeam: (value: unknown) => { updates.push(value); },
  });
  await nextTick();

  const badge = byTestId(root, 'chat-input-team-badge');
  assert.ok(badge, '协作徽标没渲染出来');

  click(badge!);
  await nextTick();
  assert.deepEqual(updates, [null], `点徽标必须派发 updateTeam(null)，实际 ${JSON.stringify(updates)}`);

  // 运行中锁定：徽标仍要显示（它是事实投影），但点击只是白跑一次必定被拒的往返。
  const locked = mountInputArea(t, {
    selectedTeamId: 7,
    bindingLocked: true,
    onUpdateTeam: (value: unknown) => { updates.push(value); },
  });
  await nextTick();
  const lockedBadge = byTestId(locked, 'chat-input-team-badge');
  assert.ok(lockedBadge, '锁定态也要显示协作徽标');
  assert.equal(lockedBadge!.props['aria-disabled'], 'true', '锁定态必须标出不可点');
  click(lockedBadge!);
  await nextTick();
  assert.deepEqual(updates, [null], '锁定态点击不得再派发 updateTeam');
});
