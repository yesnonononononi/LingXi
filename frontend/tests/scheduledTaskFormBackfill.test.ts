import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {nextTick} from 'vue';
import {cleanupMutantTemp, type MutationTable, readMutantSource, readMutationFlag} from './support/mutantSource';
import {t} from '../src/i18n';

/**
 * 定时任务「编辑」表单回填的回归用例。
 *
 * <p><b>缺陷现场</b>：宿主先把表单面板置开、再调面板的命令式入口 `openEdit(task)` 回填。
 * 面板由 `v-if` 挂载，置开的同一个 tick 里 `formRef` 还是 null，回填被可选链静默吞掉 ——
 * 用户点「编辑」看到的是一整套默认值（间隔 600 秒、只读、使用默认配置）。
 * 现在初值由 `initialTask` 一条数据传入，面板挂载时自行折算，时序问题不复存在。</p>
 *
 * <p>断言面选「点保存后提交的命令」而不是逐个控件文案：提交载荷是用户真正会落到库里的结果，
 * 字段少回填一个就在那里露馅（下拉的显示值本身由 LxSelect 的 `modelValue` 契约保证，
 * 另有用例覆盖，这里不重复盯）。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface MemoryNode {
  tag: string;
  text: string;
  props: Record<string, unknown>;
  children: MemoryNode[];
}

interface Harness {
  componentFromSrc: (relative: string, options?: Record<string, unknown>) => unknown;
  mountComponent: (t: unknown, component: unknown, props: Record<string, unknown>) => MemoryNode;
  find: (node: MemoryNode, predicate: (node: MemoryNode) => boolean) => MemoryNode | undefined;
  readSource: (relativeFromTests: string) => string;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

/** 相对前端根目录（读源码 / 变异用）。 */
const PANEL = 'src/components/chat/scheduled/ScheduledTaskFormPanel.vue';
/** 相对 `src/`（harness 的加载入口用）。 */
const PANEL_FROM_SRC = 'components/chat/scheduled/ScheduledTaskFormPanel.vue';
const HOST = 'src/components/chat/ScheduledTasksModal.vue';

const text = (node: MemoryNode): string => node.text + node.children.map(text).join('');

const MUTATIONS: MutationTable = {
  // 注回原缺陷：面板无视传入的任务，永远铺默认值
  'panel-ignores-initial-task': source => {
    const form = 'const form = reactive<FormState>(props.initialTask ? formFromTask(props.initialTask) : defaultForm());';
    const editing = 'const editingId = ref<string | null>(props.initialTask?.id ?? null);';
    assert.ok(source.includes(form), '补丁锚点失效：找不到表单初值');
    assert.ok(source.includes(editing), '补丁锚点失效：找不到 editingId 初值');
    return source
      .replace(form, 'const form = reactive<FormState>(defaultForm());')
      .replace(editing, 'const editingId = ref<string | null>(null);');
  },
  // 注回「漏一个字段」：模型回填被删，编辑时静默回落成「使用默认配置」
  'panel-drops-model-backfill': source => {
    // 整行（含缩进与行尾）一起吃掉，避免 CRLF 下只删内容留下空白行造成源码形态漂移。
    const anchor = /\n[ \t]*modelId: task\.modelId \?\? '',/;
    assert.match(source, anchor, '补丁锚点失效：找不到 modelId 回填');
    return source.replace(anchor, '');
  },
  // 注回原缺陷：提交仍发旧字段 workspaceId，而服务端命令对象只认 cwd。
  'panel-sends-legacy-workspace-id': source => {
    const anchor = /[ \t]*cwd: form\.cwd \|\| null,/;
    assert.match(source, anchor, '补丁锚点失效：找不到 cwd 提交行');
    return source.replace(anchor, '\n    workspaceId: form.cwd || null,');
  },
};

const PANEL_MUTATIONS: MutationTable = {
  'panel-ignores-initial-task': MUTATIONS['panel-ignores-initial-task']!,
  'panel-drops-model-backfill': MUTATIONS['panel-drops-model-backfill']!,
  'panel-sends-legacy-workspace-id': MUTATIONS['panel-sends-legacy-workspace-id']!,
};

/** 宿主侧变异：编辑态点「新建」时面板不重挂载（回落到上一条任务的配置）。 */
const HOST_MUTATIONS: MutationTable = {
  'host-no-remount-key': source => {
    const anchor = /[ \t]*:key="editingTask\?\.id \?\? 'new'"\r?\n/;
    assert.match(source, anchor, '补丁锚点失效：找不到面板的 key');
    return source.replace(anchor, '');
  },
};

const mutation = readMutationFlag();

test.after(() => {
  cleanupMutantTemp();
});

test('变异名必须在变异表内（防止变异静默失效）', () => {
  if (!mutation) return;
  assert.ok(MUTATIONS[mutation] ?? HOST_MUTATIONS[mutation], `未知变异: ${mutation}`);
});

const MODELS = [
  {id: '88', name: 'gpt-4o', modelName: 'gpt-4o', providerName: 'OpenAI'},
  {id: '89', name: 'claude', modelName: 'claude', providerName: 'Anthropic'},
];
const AGENTS = [{id: '99', name: '调研员'}];
const WORKSPACES = [{id: '5', name: '夜间仓库', hostDir: '/repo/night'}];

/** 一条「每个字段都和默认值不同」的任务快照：字段漏回填必然看得见。 */
const TASK = {
  id: '7',
  title: '夜间回归',
  inputText: '跑一遍全量回归并汇总失败项',
  intervalMs: 900_000,
  scheduleType: 'FIXED_INTERVAL' as const,
  cronExpression: null,
  retryIntervalPercent: 25,
  targetSuccessCount: 3,
  successCount: 0,
  maxConsecutiveRetries: 2,
  consecutiveRetryCount: 0,
  permissionMode: 'FULL_ACCESS' as const,
  modelId: '88',
  agentId: '99',
  cwd: '/repo/night',
  status: 'ACTIVE' as const,
  running: false,
  createdAt: '2026-01-01T00:00:00Z',
};

interface Mounted {
  root: MemoryNode;
  submitted: Array<Record<string, unknown>>;
  invalid: string[];
}

/**
 * 挂载真实表单面板。
 *
 * <p>只管住 `LxInput`（真正承载输入与 `v-model`）；`LxSelect` 走测试外壳的空壳桩 ——
 * 本用例的断言面是提交载荷，下拉的选中展示不是这里的目标，真拉进 LxSelect 还得替它铺
 * `document` / `window`，代价大于收益。</p>
 */
function mountPanel(t: unknown, initialTask: typeof TASK | null): Mounted {
  const submitted: Array<Record<string, unknown>> = [];
  const invalid: string[] = [];
  const component = harness.componentFromSrc(PANEL_FROM_SRC, {
    compileId: 'scheduled-task-form-panel',
    realLoadDirs: ['components/common'],
    extraStubs: [/LxSelect\.vue$/],
    sourceOverrides: [{test: /ScheduledTaskFormPanel\.vue$/, source: readMutantSource(PANEL, mutation, PANEL_MUTATIONS)}],
  });
  const root = harness.mountComponent(t, component, {
    models: MODELS,
    workspaces: WORKSPACES,
    agents: AGENTS,
    saving: false,
    initialTask,
    onSubmit: (command: Record<string, unknown>, _files: unknown[], editingId: string | null) => {
      submitted.push({...command, editingId});
    },
    onInvalid: (message: string) => {
      invalid.push(message);
    },
    onCancel: () => {},
  });
  return {root, submitted, invalid};
}

const value = (node: MemoryNode): string => String(node.props.value ?? '');

/** 按原生属性定位输入框：四格数字框都没有 placeholder，只能靠 min/max/placeholder 区分。 */
function field(root: MemoryNode, predicate: (node: MemoryNode) => boolean): MemoryNode {
  const node = harness.find(root, candidate => (candidate.tag === 'input' || candidate.tag === 'textarea')
    && predicate(candidate));
  assert.ok(node, '找不到目标输入框（面板结构或 LxInput 属性转发变了）');
  return node;
}

const titleField = (root: MemoryNode): MemoryNode =>
  field(root, node => node.props.placeholder === t('chat.scheduledTasks.fields.titlePlaceholder'));
const promptField = (root: MemoryNode): MemoryNode => field(root, node => node.tag === 'textarea');
const intervalField = (root: MemoryNode): MemoryNode => field(root, node => node.props.min === '10');
const retryField = (root: MemoryNode): MemoryNode => field(root, node => node.props.max === '100');
const maxRetriesField = (root: MemoryNode): MemoryNode => field(root, node => node.props.min === '0');
const targetField = (root: MemoryNode): MemoryNode =>
  field(root, node => node.props.placeholder === t('chat.scheduledTasks.fields.unlimited'));

/** 模拟用户输入：LxInput 的 `v-model` 落在原生 `onInput` 上。 */
function type(node: MemoryNode, next: string): void {
  (node.props.onInput as (event: {target: {value: string}}) => void)({target: {value: next}});
}

async function save(root: MemoryNode): Promise<void> {
  const button = harness.find(root, node => node.tag === 'button' && text(node).trim() === t('common.save'));
  assert.ok(button, '找不到保存按钮');
  (button!.props.onClick as () => void)();
  await nextTick();
}

test('编辑任务：控件显示的是任务自己的配置，不是默认值', async context => {
  const {root} = mountPanel(context, TASK);
  assert.equal(value(titleField(root)), '夜间回归', '任务名称未回填');
  assert.equal(value(promptField(root)), '跑一遍全量回归并汇总失败项', '执行指令未回填');
  // 间隔按秒编辑（900000ms → 900 秒），其余三格原样回填。
  assert.equal(value(intervalField(root)), '900', '执行间隔未按秒回填');
  assert.equal(value(retryField(root)), '25', '重试间隔未回填');
  assert.equal(value(maxRetriesField(root)), '2', '最大连续重试次数未回填');
  assert.equal(value(targetField(root)), '3', '目标成功次数未回填');
});

test('编辑任务：保存提交的是原任务配置 + 原任务 id（不是再建一条）', async context => {
  const {root, submitted, invalid} = mountPanel(context, TASK);
  await save(root);
  assert.deepEqual(invalid, [], '回填齐全时不该触发校验失败');
  assert.equal(submitted.length, 1, '保存必须提交一次');
  const command = submitted[0];
  assert.equal(command.editingId, '7', '编辑态保存必须带原任务 id，否则会再建一条新任务');
  assert.equal(command.title, '夜间回归');
  assert.equal(command.inputText, '跑一遍全量回归并汇总失败项');
  assert.equal(command.intervalMs, 900_000);
  assert.equal(command.permissionMode, 'FULL_ACCESS');
  assert.equal(command.retryIntervalPercent, 25);
  assert.equal(command.maxConsecutiveRetries, 2);
  assert.equal(command.targetSuccessCount, 3);
  // 三个「指定」下拉漏回填时这里会变成 null（界面表现为「使用默认配置」）。
  assert.equal(command.modelId, '88', '指定模型未回填');
  assert.equal(command.agentId, '99', '指定 Agent 未回填');
  assert.equal(command.workspaceId, undefined, '提交载荷不再带已下线的 workspaceId');
  assert.equal(command.cwd, '/repo/night', '工作目录未回填');
});

test('cron 任务：调度方式与表达式回填，间隔输入让位且提交不带 intervalMs', async context => {
  const {root, submitted} = mountPanel(context, {...TASK, scheduleType: 'CRON', intervalMs: null, cronExpression: '0 9 * * *'});
  const hourInput = harness.find(root, node => node.props?.['data-testid'] === 'cron-hour-input');
  const minuteInput = harness.find(root, node => node.props?.['data-testid'] === 'cron-minute-input');
  assert.equal(value(hourInput!), '9', 'cron 小时未回填');
  assert.equal(value(minuteInput!), '00', 'cron 分钟未回填');
  assert.equal(harness.find(root, node => node.props?.min === '10'), undefined, 'cron 任务不该显示固定间隔输入');
  await save(root);
  assert.equal(submitted[0].scheduleType, 'CRON');
  assert.equal(submitted[0].cronExpression, '0 9 * * *');
  assert.equal(submitted[0].intervalMs, null, 'cron 提交不得带间隔毫秒');
});

test('新建任务：不传任务时仍是默认值，保存不带 editingId', async context => {
  const {root, submitted} = mountPanel(context, null);
  assert.equal(value(titleField(root)), '', '新建应为空任务名');
  assert.equal(value(intervalField(root)), '600', '新建应落到 600 秒默认间隔');
  assert.equal(value(retryField(root)), '10', '新建应落到 10% 默认重试间隔');
  assert.equal(value(maxRetriesField(root)), '0', '新建应落到 0 次默认重试');
  assert.equal(value(targetField(root)), '', '新建目标成功次数应留空（不限）');
  // 默认表单的指令为空，因此这才是「保持默认值」的正面证据：先补指令才能提交。
  type(promptField(root), '每天汇总一次未读邮件');
  await save(root);
  assert.equal(submitted.length, 1);
  assert.equal(submitted[0].editingId, null, '新建保存不得带 editingId');
  assert.equal(submitted[0].permissionMode, 'READ_ONLY_REVIEW', '新建默认只读档位');
  assert.equal(submitted[0].modelId, null, '新建默认使用模型默认配置');
});

test('宿主接线：任务必须以数据传给面板，且编辑态能重挂载、不再走命令式回填', () => {
  const host = readMutantSource(HOST, mutation, HOST_MUTATIONS);
  assert.match(host, /:initial-task="editingTask"/, '宿主必须以 initial-task 传入待编辑任务');
  // 面板靠 v-if 挂载，初值只在 mount 时读一次：编辑态点「新建定时任务」必须换 key 重挂载，
  // 否则表单还挂着上一条任务的配置。
  assert.match(host, /:key="editingTask\?\.id \?\? 'new'"/, '面板必须按编辑目标重挂载');
  assert.match(host,
    /function openEditForm\(task: ScheduledTaskVO\): void \{[\s\S]*?editingTask\.value = task;[\s\S]*?formOpen\.value = true;/,
    '打开编辑必须先把任务落到 editingTask，再置开面板');
  assert.doesNotMatch(host, /formRef\.value\?\.(openEdit|openCreate)/,
    '面板挂载前调用命令式回填会被可选链静默吞掉（就是本次缺陷的成因）');
});
