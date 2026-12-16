<script setup lang="ts">
/**
 * 工作流画布：一张画布的两个模式（编辑态 / 运行态）。
 *
 * <p><b>编辑态</b>绑定模板本身（拖拽定位、增删节点、改节点字段），写入走整图提交
 * （`POST /workflows` / `PUT /workflows/{id}`），拓扑合法性由后端判定，这里只把失败原因原样展示。</p>
 *
 * <p><b>运行态</b>绑定某条运行实例的冻结节点（`GET /workflow-runs/{runId}/nodes`）：拓扑只读，
 * 节点按运行状态呈现，详情侧栏看状态、执行次数、耗时与 token、输出或错误。
 * 事件只充当「该回查了」的信号（父级把 {@link props.revision} 加一），数据真源永远是 HTTP 快照。</p>
 */
import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import type {CSSProperties} from 'vue';
import LxInput from '../common/LxInput.vue';
import LxSelect from '../common/LxSelect.vue';
import {AgentAPI} from '../../services/agent';
import {WorkflowAPI, workflowFailureMessage} from '../../services/workflow';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import {toast} from '../../composables/useToast';
import {useConfirm} from '../../composables/useConfirm';
import type {AgentVO} from '../../types/chat';
import type {SelectOption} from '../../types/ui';
import type {
  WorkflowCommand,
  WorkflowDraftNode,
  WorkflowGraphNode,
  WorkflowId,
  WorkflowJudgeDecision,
  WorkflowNodeRunVO,
  WorkflowRunVO,
  WorkflowVO,
} from '../../types/workflow';
import type {WorkflowJudgeRecordsByRun, WorkflowNodeJudgeRecord} from '../../types/workflowEvent';
import {
  NEW_WORKFLOW_TAB_ID,
  WORKFLOW_NODE_STATUS_KEYS,
  compareWorkflowRunsDesc,
  toRunGraphNode,
  toTemplateGraphNode,
  toWorkflowDraftNode,
  workflowAwaitingDecision,
  workflowRunSettled,
} from '../../types/workflow';
import {
  FAIL_PORT_RATIO,
  INPUT_PORT_RATIO,
  SUCCESS_PORT_RATIO,
  WORKFLOW_NODE_HEIGHT,
  WORKFLOW_NODE_WIDTH,
  buildWorkflowEdges,
  measureWorkflowGraph,
  placeWorkflowNode,
  type WorkflowEdgeBranch,
} from './workflow/workflowGraphLayout';
import {formatWorkflowDuration, formatWorkflowTokens} from './workflow/workflowFormat';

const props = withDefaults(defineProps<{
  /** 模板 id；`new` 表示还没落库的新模板 */
  workflowId: string;
  /** 面板当前会话：触发运行与运行列表都挂它 */
  sessionId?: string | number | null;
  /**
   * 缺会话时向宿主要一个（幂等取/建草稿会话）。
   *
   * <p>运行实例必须归属一个会话，而草稿会话不进侧栏列表：
   * 「界面上没选中」不等于「没有会话」，这里不拿选中态当闸门。</p>
   */
  ensureSession?: () => Promise<string | null | undefined>;
  /** 运行态对账信号（工作流事件 / 断线重连）：自增即重拉快照 */
  revision?: number;
  /** 外部打开时的初始模式 */
  initialMode?: 'edit' | 'run';
  /** 切入运行态时优先选中的运行实例 id */
  initialRunId?: WorkflowId;
  /** 外部重新聚焦递增信号：即使模板标签已打开，也能跳转到指定运行 */
  focusSeq?: number;
  /** 按 `runId -> nodeRunId` 归档的工作流只读裁判实时轨迹 */
  judgeRecords?: WorkflowJudgeRecordsByRun;
}>(), {
  sessionId: null,
  ensureSession: undefined,
  revision: 0,
  initialMode: 'edit',
  initialRunId: undefined,
  focusSeq: 0,
  judgeRecords: undefined,
});

const emit = defineEmits<{
  /** 模板标题变了（保存后刷新标签条） */
  (e: 'titleChange', title: string): void;
  /** 新模板已落库：宿主把「新模板」标签换成真实 id */
  (e: 'created', payload: {id: WorkflowId; title: string}): void;
  /** 模板已删除：宿主关掉这张标签 */
  (e: 'deleted'): void;
  /** 打开运行态/终态节点的子会话执行过程 */
  (e: 'openNodeProcess', subSessionId: WorkflowId): void;
}>();

const isNew = computed<boolean>(() => props.workflowId === NEW_WORKFLOW_TAB_ID);

/* ---------------- 模板（编辑态） ---------------- */

const loading = ref(false);
const loadError = ref('');
const saving = ref(false);
const draftTitle = ref('');
/** 后端 `WorkflowCommand.description`：本期界面不编辑它，但保存时必须原样回传，否则会被抹掉 */
const draftDescription = ref('');
const draftNodes = ref<WorkflowDraftNode[]>([]);
const entryNodeId = ref<WorkflowId | null>(null);
const selectedNodeId = ref<WorkflowId>('');
const agents = ref<AgentVO[]>([]);

/* ---------------- 运行（运行态） ---------------- */

const mode = ref<'edit' | 'run'>('edit');
const running = ref(false);
const stopping = ref(false);
const deciding = ref(false);
const runError = ref('');
const runs = ref<WorkflowRunVO[]>([]);
const activeRunId = ref<WorkflowId>('');
const preferredRunId = ref<WorkflowId>(props.initialRunId ?? '');
const nodeRuns = ref<WorkflowNodeRunVO[]>([]);
const selectedNodeRunId = ref<WorkflowId>('');
const canvasEl = ref<HTMLElement | null>(null);

const {confirm} = useConfirm();

/** 详情侧栏开合：540px 面板里它和画布抢宽度，必须能收起来。 */
const detailOpen = ref(true);

const statusLabel = (status: string): string => {
  const key = WORKFLOW_NODE_STATUS_KEYS[status];
  return key ? t(key) : t('filePreview.workflowStatusUnknown');
};

/** 新节点的本地 id：后端主键是 `Long`（十进制字符串），保存时原样提交、服务端沿用 */
let localNodeSeq = 0;
const createLocalNodeId = (): WorkflowId => `${Date.now()}${String(++localNodeSeq).padStart(3, '0')}`;

const applyTemplate = (template: WorkflowVO): void => {
  draftTitle.value = template.title;
  draftDescription.value = template.description ?? '';
  draftNodes.value = template.nodes.map(toWorkflowDraftNode);
  entryNodeId.value = template.entryNodeId;
  if (!draftNodes.value.some(node => node.id === selectedNodeId.value)) {
    selectedNodeId.value = draftNodes.value[0]?.id ?? '';
  }
};

const resetDraft = (): void => {
  draftTitle.value = '';
  draftDescription.value = '';
  draftNodes.value = [];
  entryNodeId.value = null;
  selectedNodeId.value = '';
};

const loadTemplate = async (): Promise<void> => {
  if (isNew.value) {
    resetDraft();
    return;
  }
  const targetId = props.workflowId;
  loading.value = true;
  loadError.value = '';
  try {
    const res = await WorkflowAPI.detail(targetId);
    // 等待期间切换了工作流标签：旧响应不得覆盖新画布
    if (disposed || props.workflowId !== targetId) return;
    if (!isOk(res.code) || !res.data) {
      loadError.value = workflowFailureMessage(res, t('filePreview.workflowLoadFailed'));
      return;
    }
    applyTemplate(res.data);
  } catch (err) {
    if (disposed || props.workflowId !== targetId) return;
    loadError.value = resolveUserFacingMessage(err, t('filePreview.workflowLoadFailed'));
  } finally {
    if (!disposed && props.workflowId === targetId) loading.value = false;
  }
};

const loadAgents = async (): Promise<void> => {
  try {
    const res = await AgentAPI.list(1, 200);
    if (isOk(res.code) && res.data) agents.value = res.data.records ?? [];
  } catch (err) {
    console.warn('[WorkflowCanvasView] 读取 Agent 列表失败:', err);
  }
};

/* ---------------- 画布投影 ---------------- */

const editGraphNodes = computed<WorkflowGraphNode[]>(() =>
  draftNodes.value.map(node => toTemplateGraphNode(node, entryNodeId.value))
);

const activeRun = computed<WorkflowRunVO | null>(() =>
  runs.value.find(run => run.id === activeRunId.value) ?? null
);

const runGraphNodes = computed<WorkflowGraphNode[]>(() =>
  nodeRuns.value.map(nodeRun => toRunGraphNode(nodeRun, activeRun.value?.entryNodeId ?? null))
);

const graphNodes = computed<WorkflowGraphNode[]>(() => (mode.value === 'edit' ? editGraphNodes.value : runGraphNodes.value));
const graphEdges = computed(() => buildWorkflowEdges(graphNodes.value));
const graphSize = computed(() => measureWorkflowGraph(graphNodes.value, graphEdges.value));

const isRunActive = computed<boolean>(() =>
  activeRun.value !== null && !workflowRunSettled(activeRun.value.status)
);

/** 按画布顺序为每个模板节点分配 01/02... 等宽序号，供卡片与路由摘要展示。 */
const nodeCodeMap = computed<Map<WorkflowId, string>>(() => {
  const map = new Map<WorkflowId, string>();
  graphNodes.value.forEach((node, index) => {
    map.set(node.templateNodeId, String(index + 1).padStart(2, '0'));
  });
  return map;
});

const nodeCode = (templateNodeId: WorkflowId): string =>
  nodeCodeMap.value.get(templateNodeId) ?? '--';

const targetCodeLabel = (targetId: WorkflowId | null, branch: WorkflowEdgeBranch): string => {
  if (!targetId) {
    return t(branch === 'success' ? 'filePreview.workflowTargetEnd' : 'filePreview.workflowTargetHalt');
  }
  return nodeCodeMap.value.get(targetId) ?? '--';
};

const canvasStyle = computed<CSSProperties>(() => ({
  width: `${graphSize.value.width}px`,
  height: `${graphSize.value.height}px`,
}));

const cardStyle = (node: WorkflowGraphNode): CSSProperties => ({
  left: `${node.posX}px`,
  top: `${node.posY}px`,
  width: `${WORKFLOW_NODE_WIDTH}px`,
  height: `${WORKFLOW_NODE_HEIGHT}px`,
});

const cardClass = (node: WorkflowGraphNode): (string | Record<string, boolean>)[] => [
  node.status ? `is-${node.status.toLowerCase()}` : 'is-edit',
  {
    'is-selected': isSelected(node.key),
    'is-entry': node.isEntry,
    'is-judging': mode.value === 'run' && isNodeJudging(node.key, node.status),
    'is-drop-target': connectState.value?.hoverTargetId === node.templateNodeId,
  },
];

const isSelected = (key: string): boolean =>
  mode.value === 'edit' ? key === selectedNodeId.value : key === selectedNodeRunId.value;

const selectNode = (key: string): void => {
  if (mode.value === 'edit') selectedNodeId.value = key;
  else selectedNodeRunId.value = key;
};

/* ---------------- 拖拽定位（仅编辑态） ---------------- */

/** 拖拽起点：位移直接加到世界坐标上（画布不做缩放，指针位移即世界位移）。 */
interface DragState {
  nodeId: WorkflowId;
  startX: number;
  startY: number;
  originX: number;
  originY: number;
}

const dragState = ref<DragState | null>(null);

const startDrag = (event: PointerEvent, key: string): void => {
  if (mode.value !== 'edit' || event.button !== 0) return;
  const node = draftNodes.value.find(item => item.id === key);
  if (!node) return;
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
  dragState.value = {
    nodeId: node.id,
    startX: event.clientX,
    startY: event.clientY,
    originX: node.posX,
    originY: node.posY,
  };
  selectedNodeId.value = node.id;
  event.preventDefault();
};

const moveDrag = (event: PointerEvent): void => {
  const state = dragState.value;
  if (!state) return;
  const node = draftNodes.value.find(item => item.id === state.nodeId);
  if (!node) return;
  node.posX = Math.max(0, Math.round(state.originX + event.clientX - state.startX));
  node.posY = Math.max(0, Math.round(state.originY + event.clientY - state.startY));
};

const endDrag = (event: PointerEvent): void => {
  if (!dragState.value) return;
  const target = event.currentTarget as HTMLElement;
  if (target.hasPointerCapture(event.pointerId)) target.releasePointerCapture(event.pointerId);
  dragState.value = null;
};

/* ---------------- 端口拖拽连线（仅编辑态） ---------------- */

interface ConnectState {
  sourceNodeId: WorkflowId;
  branch: WorkflowEdgeBranch;
  startX: number;
  startY: number;
  currentX: number;
  currentY: number;
  hoverTargetId: WorkflowId | null;
}

const connectState = ref<ConnectState | null>(null);

const clientToCanvas = (clientX: number, clientY: number): {x: number; y: number} => {
  const rect = canvasEl.value?.getBoundingClientRect();
  if (!rect) return {x: clientX, y: clientY};
  return {x: clientX - rect.left, y: clientY - rect.top};
};

const hitTestDraftNode = (x: number, y: number, excludeId: WorkflowId): WorkflowId | null => {
  for (const node of draftNodes.value) {
    if (node.id === excludeId) continue;
    if (x >= node.posX - 12 && x <= node.posX + WORKFLOW_NODE_WIDTH + 12
      && y >= node.posY - 12 && y <= node.posY + WORKFLOW_NODE_HEIGHT + 12) {
      return node.id;
    }
  }
  return null;
};

const startConnect = (event: PointerEvent, sourceNodeId: WorkflowId, branch: WorkflowEdgeBranch): void => {
  if (mode.value !== 'edit' || event.button !== 0) return;
  const source = draftNodes.value.find(node => node.id === sourceNodeId);
  if (!source) return;
  const startX = source.posX + WORKFLOW_NODE_WIDTH;
  const startY = source.posY + WORKFLOW_NODE_HEIGHT * (branch === 'success' ? SUCCESS_PORT_RATIO : FAIL_PORT_RATIO);
  const pointer = clientToCanvas(event.clientX, event.clientY);
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
  connectState.value = {
    sourceNodeId,
    branch,
    startX,
    startY,
    currentX: pointer.x,
    currentY: pointer.y,
    hoverTargetId: null,
  };
  event.preventDefault();
};

const moveConnect = (event: PointerEvent): void => {
  const state = connectState.value;
  if (!state) return;
  const pointer = clientToCanvas(event.clientX, event.clientY);
  state.currentX = pointer.x;
  state.currentY = pointer.y;
  state.hoverTargetId = hitTestDraftNode(pointer.x, pointer.y, state.sourceNodeId);
};

const endConnect = (event: PointerEvent): void => {
  const state = connectState.value;
  if (!state) return;
  const target = event.currentTarget as HTMLElement;
  if (target.hasPointerCapture(event.pointerId)) target.releasePointerCapture(event.pointerId);
  if (state.hoverTargetId) {
    const source = draftNodes.value.find(node => node.id === state.sourceNodeId);
    if (source) {
      if (state.branch === 'success') source.nextIdIfSuccess = state.hoverTargetId;
      else source.nextIdIfFail = state.hoverTargetId;
      selectedNodeId.value = source.id;
    }
  }
  connectState.value = null;
};

const draftEdgePath = computed<string | null>(() => {
  const state = connectState.value;
  if (!state) return null;
  let endX = state.currentX;
  let endY = state.currentY;
  if (state.hoverTargetId) {
    const hover = draftNodes.value.find(node => node.id === state.hoverTargetId);
    if (hover) {
      endX = hover.posX;
      endY = hover.posY + WORKFLOW_NODE_HEIGHT * INPUT_PORT_RATIO;
    }
  }
  const bend = Math.max(36, Math.abs(endX - state.startX) * 0.45);
  return `M ${state.startX} ${state.startY} C ${state.startX + bend} ${state.startY}, ${endX - bend} ${endY}, ${endX} ${endY}`;
});

/* ---------------- 编辑操作 ---------------- */

const selectedDraftNode = computed<WorkflowDraftNode | null>(() =>
  draftNodes.value.find(node => node.id === selectedNodeId.value) ?? null
);

const patchSelectedNode = (patch: Partial<WorkflowDraftNode>): void => {
  const node = selectedDraftNode.value;
  if (node) Object.assign(node, patch);
};

const selectedTitle = computed<string>({
  get: () => selectedDraftNode.value?.title ?? '',
  set: (value) => patchSelectedNode({title: value}),
});

const selectedTask = computed<string>({
  get: () => selectedDraftNode.value?.task ?? '',
  set: (value) => patchSelectedNode({task: value}),
});

const agentOptions = computed<SelectOption<string>[]>(() => [
  {label: t('filePreview.workflowAgentUnset'), value: ''},
  ...agents.value.map(agent => ({label: agent.name, value: String(agent.id)})),
]);

const selectedAgentValue = computed<string>({
  get: () => selectedDraftNode.value?.agentId ?? '',
  set: (value) => {
    const agent = agents.value.find(item => String(item.id) === value);
    patchSelectedNode({agentId: value === '' ? null : value, agentName: agent?.name ?? ''});
  },
});

/** 后继候选：其余节点 + 「无」（自环被后端禁止，这里不列自己） */
const successorOptions = computed<SelectOption<string>[]>(() => [
  {label: t('filePreview.workflowSuccessorNone'), value: ''},
  ...draftNodes.value
    .filter(node => node.id !== selectedNodeId.value)
    .map(node => ({label: node.title || node.id, value: node.id})),
]);

const selectedSuccessorSuccess = computed<string>({
  get: () => selectedDraftNode.value?.nextIdIfSuccess ?? '',
  set: (value) => patchSelectedNode({nextIdIfSuccess: value === '' ? null : value}),
});

const selectedSuccessorFail = computed<string>({
  get: () => selectedDraftNode.value?.nextIdIfFail ?? '',
  set: (value) => patchSelectedNode({nextIdIfFail: value === '' ? null : value}),
});

const addNode = (): void => {
  const index = draftNodes.value.length;
  const position = placeWorkflowNode(index);
  const node: WorkflowDraftNode = {
    id: createLocalNodeId(),
    agentId: null,
    agentName: '',
    title: t('filePreview.workflowNewNodeTitle', {index: index + 1}),
    task: '',
    nextIdIfSuccess: null,
    nextIdIfFail: null,
    sortOrder: index,
    posX: position.posX,
    posY: position.posY,
  };
  draftNodes.value = [...draftNodes.value, node];
  // 第一个节点自动成为入口：否则每次新建都要多一步才能跑起来。
  if (entryNodeId.value === null) entryNodeId.value = node.id;
  selectedNodeId.value = node.id;
};

/**
 * 删除节点：同时掐断指向它的后继指针。
 *
 * <p>只清理「这张图里必然悬空」的指针，成环 / 自环等拓扑判定仍归后端。</p>
 */
const removeNode = (nodeId: WorkflowId): void => {
  draftNodes.value = draftNodes.value
    .filter(node => node.id !== nodeId)
    .map(node => ({
      ...node,
      nextIdIfSuccess: node.nextIdIfSuccess === nodeId ? null : node.nextIdIfSuccess,
      nextIdIfFail: node.nextIdIfFail === nodeId ? null : node.nextIdIfFail,
    }));
  if (entryNodeId.value === nodeId) entryNodeId.value = null;
  if (selectedNodeId.value === nodeId) selectedNodeId.value = draftNodes.value[0]?.id ?? '';
};

const setEntry = (nodeId: WorkflowId): void => {
  entryNodeId.value = nodeId;
};

const buildCommand = (): WorkflowCommand => ({
  title: draftTitle.value.trim(),
  description: draftDescription.value,
  entryNodeId: entryNodeId.value,
  nodes: draftNodes.value.map(node => ({...node})),
});

const save = async (): Promise<void> => {
  if (saving.value) return;
  if (draftTitle.value.trim() === '') {
    toast(t('filePreview.workflowTitleRequired'), 'info');
    return;
  }
  if (draftNodes.value.length === 0) {
    toast(t('filePreview.workflowNodesRequired'), 'info');
    return;
  }
  if (entryNodeId.value === null) {
    toast(t('filePreview.workflowEntryRequired'), 'info');
    return;
  }
  saving.value = true;
  try {
    const command = buildCommand();
    const res = isNew.value
      ? await WorkflowAPI.create(command)
      : await WorkflowAPI.update(props.workflowId, command);
    if (!isOk(res.code) || !res.data) {
      toast(workflowFailureMessage(res, t('filePreview.workflowSaveFailed')), 'danger');
      return;
    }
    const saved = res.data;
    applyTemplate(saved);
    emit('titleChange', saved.title);
    if (isNew.value) emit('created', {id: saved.id, title: saved.title});
    toast(t('filePreview.workflowSaved'), 'success');
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowSaveFailed')), 'danger');
  } finally {
    saving.value = false;
  }
};

const removeTemplate = async (): Promise<void> => {
  if (isNew.value) return;
  const accepted = await confirm({
    title: t('filePreview.workflowDeleteTitle'),
    content: t('filePreview.workflowDeleteConfirm', {title: draftTitle.value || props.workflowId}),
    type: 'danger',
    confirmText: t('filePreview.workflowDelete'),
    cancelText: t('common.cancel'),
  });
  if (!accepted) return;
  try {
    const res = await WorkflowAPI.remove(props.workflowId);
    if (!isOk(res.code)) {
      toast(workflowFailureMessage(res, t('filePreview.workflowDeleteFailed')), 'danger');
      return;
    }
    emit('deleted');
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowDeleteFailed')), 'danger');
  }
};

/* ---------------- 运行态对账 ---------------- */

let disposed = false;
let refreshing = false;
let refreshQueued = false;

/** 本模板自己的运行实例，按「新 → 旧」排列。 */
const ownRuns = computed<WorkflowRunVO[]>(() =>
  runs.value
    .filter(run => run.workflowId === props.workflowId)
    .sort(compareWorkflowRunsDesc)
);

const runSelectOptions = computed<SelectOption<string>[]>(() =>
  ownRuns.value.map((run, index) => ({
    label: `#${ownRuns.value.length - index} · ${statusLabel(run.status)} · ${formatWorkflowDuration(run.durationMs)}`,
    value: run.id,
  }))
);

const selectedRunValue = computed<string>({
  get: () => activeRunId.value,
  set: (value) => {
    if (!value || value === activeRunId.value) return;
    preferredRunId.value = value;
    activeRunId.value = value;
    selectedNodeRunId.value = '';
    void loadNodeRuns(value);
  },
});

const loadNodeRuns = async (runId: WorkflowId): Promise<void> => {
  if (runId === '') {
    nodeRuns.value = [];
    return;
  }
  const res = await WorkflowAPI.nodeRuns(runId);
  // 等待期间切到了别的运行：旧响应不得覆盖当前视图
  if (activeRunId.value !== runId) return;
  if (!isOk(res.code)) {
    runError.value = workflowFailureMessage(res, t('filePreview.workflowRunListFailed'));
    return;
  }
  runError.value = '';
  nodeRuns.value = res.data ?? [];
  if (!nodeRuns.value.some(node => node.id === selectedNodeRunId.value)) {
    selectedNodeRunId.value =
      nodeRuns.value.find(node => node.status === 'AWAITING_JUDGE_DECISION')?.id
      ?? nodeRuns.value.find(node => node.status === 'SUSPENDED')?.id
      ?? nodeRuns.value.find(node => node.status === 'RUNNING')?.id
      ?? '';
  }
};

const reloadRuns = async (): Promise<void> => {
  const sessionId = props.sessionId;
  if (sessionId === null || sessionId === undefined || sessionId === '') {
    runs.value = [];
    activeRunId.value = '';
    nodeRuns.value = [];
    return;
  }
  const targetWorkflowId = props.workflowId;
  const res = await WorkflowAPI.listRuns(sessionId);
  // 等待期间切换了会话或模板：旧响应不得覆写当前运行列表
  if (disposed || props.sessionId !== sessionId || props.workflowId !== targetWorkflowId) return;
  if (!isOk(res.code)) {
    runError.value = workflowFailureMessage(res, t('filePreview.workflowRunListFailed'));
    return;
  }
  runError.value = '';
  runs.value = res.data ?? [];
  const matching = runs.value
    .filter(run => run.workflowId === targetWorkflowId)
    .sort(compareWorkflowRunsDesc);
  const preferred = preferredRunId.value
    ? matching.find(run => run.id === preferredRunId.value)
    : undefined;
  const retained = !preferred && activeRunId.value
    ? matching.find(run => run.id === activeRunId.value)
    : undefined;
  activeRunId.value = preferred?.id ?? retained?.id ?? matching[0]?.id ?? '';
  await loadNodeRuns(activeRunId.value);
};

/**
 * 一次运行态对账。
 *
 * <p>把进行中的请求合并成一轮：一次节点推进连着发好几条事件，逐条发请求只是白烧接口。</p>
 */
const refreshRuns = async (): Promise<void> => {
  if (disposed) return;
  if (refreshing) {
    refreshQueued = true;
    return;
  }
  refreshing = true;
  try {
    await reloadRuns();
  } catch (err) {
    runError.value = resolveUserFacingMessage(err, t('filePreview.workflowRunListFailed'));
  } finally {
    refreshing = false;
    if (refreshQueued && !disposed) {
      refreshQueued = false;
      void refreshRuns();
    }
  }
};

const enterRunMode = (): void => {
  mode.value = 'run';
  void refreshRuns();
};

const backToEdit = (): void => {
  mode.value = 'edit';
  selectedNodeRunId.value = '';
};

/**
 * 本次运行归属的会话：已有就用它，缺了向宿主要一个（草稿会话幂等取/建）。
 *
 * <p>返回 null 表示拿不到会话，原因已提示给用户。</p>
 */
const resolveRunSessionId = async (): Promise<string | null> => {
  const current = props.sessionId;
  if (current !== null && current !== undefined && current !== '') return String(current);
  try {
    const ensured = await props.ensureSession?.();
    if (ensured !== null && ensured !== undefined && ensured !== '') return String(ensured);
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowRunFailed')), 'danger');
    return null;
  }
  toast(t('filePreview.workflowNeedsSession'), 'info');
  return null;
};

const triggerRun = async (): Promise<void> => {
  if (running.value) return;
  if (isNew.value) {
    toast(t('filePreview.workflowSaveFirst'), 'info');
    return;
  }
  const sessionId = await resolveRunSessionId();
  if (sessionId === null) return;
  running.value = true;
  try {
    const res = await WorkflowAPI.startRun(props.workflowId, sessionId, null);
    if (!isOk(res.code)) {
      toast(workflowFailureMessage(res, t('filePreview.workflowRunFailed')), 'danger');
      return;
    }
    if (res.data) {
      preferredRunId.value = res.data.id;
      activeRunId.value = res.data.id;
    }
    toast(t('filePreview.workflowRunStarted'), 'success');
    await refreshRuns();
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowRunFailed')), 'danger');
  } finally {
    running.value = false;
  }
};

const selectedNodeRun = computed<WorkflowNodeRunVO | null>(() =>
  nodeRuns.value.find(node => node.id === selectedNodeRunId.value) ?? null
);

/** 当前运行实例收到的实时裁判轨迹，按 `nodeRunId` 索引。 */
const activeRunJudgeMap = computed<Record<string, WorkflowNodeJudgeRecord[]>>(() =>
  (activeRunId.value && props.judgeRecords?.[activeRunId.value]) || {}
);

/** 双重门禁：仅当节点仍在 RUNNING 且有未闭合 `JUDGING` 帧时才渲染「审查中」，避免断线漏帧卡死。 */
const isNodeJudging = (nodeRunId: WorkflowId, status: string): boolean =>
  status === 'RUNNING' && (activeRunJudgeMap.value[nodeRunId]?.some(item => item.state === 'JUDGING') ?? false);

const selectedNodeJudgeRecords = computed<WorkflowNodeJudgeRecord[]>(() =>
  selectedNodeRun.value ? activeRunJudgeMap.value[selectedNodeRun.value.id] ?? [] : []
);

const judgeOutcomeLabel = (item: WorkflowNodeJudgeRecord): string => {
  if (item.state === 'JUDGING') return t('filePreview.workflowJudgeOutcomeRunning');
  if (item.outcome === 'PASSED') return t('filePreview.workflowJudgeOutcomePassed');
  if (item.outcome === 'FAILED') return t('filePreview.workflowJudgeOutcomeFailed');
  return t('filePreview.workflowJudgeOutcomeFault');
};

const judgeOutcomeClass = (item: WorkflowNodeJudgeRecord): string =>
  item.state === 'JUDGING' ? 'is-judging' : `is-${(item.outcome ?? 'FAULT').toLowerCase()}`;

/** 停止入口只对未落定的运行有意义：已终态的运行点停止是空动作。 */
const canStopRun = computed<boolean>(() =>
  activeRun.value !== null && !workflowRunSettled(activeRun.value.status)
);

const stopRun = async (): Promise<void> => {
  const run = activeRun.value;
  if (!run || stopping.value) return;
  stopping.value = true;
  try {
    const res = await WorkflowAPI.cancelRun(run.id);
    if (!isOk(res.code)) {
      toast(workflowFailureMessage(res, t('filePreview.workflowStopFailed')), 'danger');
      return;
    }
    // 收口由调度线程落库：多拉一次快照，不把「点了停止」当成已停止。
    await refreshRuns();
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowStopFailed')), 'danger');
  } finally {
    stopping.value = false;
  }
};

/** 等用户对裁判故障拍板的节点：没有它就没有可拍的板。 */
const awaitingDecision = computed<WorkflowNodeRunVO | null>(() =>
  mode.value === 'run' ? workflowAwaitingDecision(nodeRuns.value) : null
);

const decideJudgeFault = async (decision: WorkflowJudgeDecision): Promise<void> => {
  const run = activeRun.value;
  if (!run || deciding.value) return;
  deciding.value = true;
  try {
    const res = await WorkflowAPI.decideJudgeFault(run.id, decision);
    if (!isOk(res.code)) {
      toast(workflowFailureMessage(res, t('filePreview.workflowJudgeDecideFailed')), 'danger');
      return;
    }
    // 去向由调度线程接着推进：多拉一次快照，不把「点了按钮」当成已生效。
    await refreshRuns();
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowJudgeDecideFailed')), 'danger');
  } finally {
    deciding.value = false;
  }
};

/* ---------------- 生命周期与订阅 ---------------- */

const applyExternalNavigation = (): void => {
  if (props.initialMode !== 'run' || isNew.value) return;
  if (props.initialRunId) {
    preferredRunId.value = props.initialRunId;
    activeRunId.value = props.initialRunId;
  }
  mode.value = 'run';
  void refreshRuns();
};

onMounted(() => {
  void loadTemplate();
  void loadAgents();
  applyExternalNavigation();
});

onBeforeUnmount(() => {
  disposed = true;
});

watch(() => props.workflowId, () => {
  preferredRunId.value = props.initialRunId ?? '';
  activeRunId.value = props.initialRunId ?? '';
  mode.value = props.initialMode === 'run' && !isNew.value ? 'run' : 'edit';
  selectedNodeRunId.value = '';
  runError.value = '';
  void loadTemplate();
  if (mode.value === 'run') void refreshRuns();
});

watch([() => props.focusSeq, () => props.initialRunId, () => props.initialMode], () => {
  applyExternalNavigation();
});

// 事件 / 断线重连 / 会话切换：只重拉权威快照，画布不因为后台变化自行改变面板开合
watch(() => props.revision, () => {
  if (mode.value === 'run') void refreshRuns();
});

watch(() => props.sessionId, () => {
  if (mode.value === 'run') void refreshRuns();
});
</script>

<template>
  <section class="workflow-view">
    <header class="workflow-toolbar">
      <div v-if="mode === 'edit'" class="workflow-title-field">
        <LxInput
          v-model="draftTitle"
          size="sm"
          :placeholder="t('filePreview.workflowTitlePlaceholder')"
          :label="t('filePreview.workflowTitleLabel')"
        />
      </div>
      <div v-else class="workflow-run-summary">
        <span class="workflow-run-name">{{ draftTitle || activeRun?.workflowTitle || '' }}</span>
        <template v-if="activeRun">
          <span class="workflow-run-status" :class="`is-${activeRun.status.toLowerCase()}`">
            {{ statusLabel(activeRun.status) }}
          </span>
          <span class="workflow-run-metric">
            {{ t('filePreview.workflowNodeDuration') }} {{ formatWorkflowDuration(activeRun.durationMs) }}
          </span>
          <span class="workflow-run-metric">
            {{ t('filePreview.workflowNodeInputTokens') }} {{ formatWorkflowTokens(activeRun.inputTokens) }}
          </span>
          <span class="workflow-run-metric">
            {{ t('filePreview.workflowNodeOutputTokens') }} {{ formatWorkflowTokens(activeRun.outputTokens) }}
          </span>
        </template>
        <div v-if="runSelectOptions.length > 1" class="workflow-run-picker">
          <LxSelect
            v-model="selectedRunValue"
            variant="popup"
            size="sm"
            :options="runSelectOptions"
            :label="t('filePreview.workflowRunSelectPlaceholder')"
            :placeholder="t('filePreview.workflowRunSelectPlaceholder')"
          />
        </div>
      </div>
      <div class="workflow-actions">
        <template v-if="mode === 'edit'">
          <button type="button" class="workflow-action" @click="addNode">{{ t('filePreview.workflowAddNode') }}</button>
          <button type="button" class="workflow-action is-primary" :disabled="saving" @click="save">{{ t('filePreview.workflowSave') }}</button>
          <button v-if="!isNew" type="button" class="workflow-action is-danger" :disabled="saving" @click="removeTemplate">{{ t('filePreview.workflowDelete') }}</button>
          <button type="button" class="workflow-action" @click="enterRunMode">{{ t('filePreview.workflowEnterRun') }}</button>
        </template>
        <template v-else>
          <button type="button" class="workflow-action is-primary" :disabled="running" @click="triggerRun">{{ t('filePreview.workflowTriggerRun') }}</button>
          <button v-if="canStopRun" type="button" class="workflow-action is-danger" :disabled="stopping" @click="stopRun">{{ t('filePreview.workflowStopRun') }}</button>
          <button type="button" class="workflow-action" @click="backToEdit">{{ t('filePreview.workflowBackToEdit') }}</button>
        </template>
        <button type="button" class="workflow-action" :aria-pressed="detailOpen" @click="detailOpen = !detailOpen">{{ t('filePreview.workflowDetailToggle') }}</button>
      </div>
    </header>

    <p v-if="loadError || runError" class="workflow-error">{{ loadError || runError }}</p>

    <div v-if="mode === 'run' && awaitingDecision" class="workflow-judge" role="status">
      <p class="workflow-judge-hint">
        {{ t('filePreview.workflowJudgeHint', {title: awaitingDecision.title}) }}
      </p>
      <div class="workflow-judge-actions">
        <button
          type="button"
          class="workflow-action is-primary"
          :disabled="deciding"
          @click="decideJudgeFault('CONTINUE_SUCCESS')"
        >{{ t('filePreview.workflowJudgeContinueSuccess') }}</button>
        <button
          type="button"
          class="workflow-action"
          :disabled="deciding"
          @click="decideJudgeFault('ROUTE_FAIL')"
        >{{ t('filePreview.workflowJudgeRouteFail') }}</button>
        <button
          type="button"
          class="workflow-action"
          :disabled="deciding"
          @click="decideJudgeFault('RETRY_JUDGE')"
        >{{ t('filePreview.workflowJudgeRetry') }}</button>
        <button
          type="button"
          class="workflow-action is-danger"
          :disabled="deciding"
          @click="decideJudgeFault('TERMINATE')"
        >{{ t('filePreview.workflowJudgeTerminate') }}</button>
      </div>
    </div>

    <div class="workflow-body">
      <div class="workflow-canvas-wrap">
        <p v-if="loading" class="workflow-placeholder">{{ t('filePreview.workflowLoading') }}</p>
        <p v-else-if="mode === 'run' && !activeRun" class="workflow-placeholder">
          {{ t('filePreview.workflowNoRuns') }}
        </p>
        <p v-else-if="graphNodes.length === 0" class="workflow-placeholder">{{ t('filePreview.workflowEmptyHint') }}</p>
        <div v-else ref="canvasEl" class="workflow-canvas" :style="canvasStyle" role="group" :aria-label="t('filePreview.workflowCanvasAria')">
          <svg class="workflow-edges" :width="graphSize.width" :height="graphSize.height" aria-hidden="true">
            <defs>
              <marker id="wf-arrow-success" markerWidth="8" markerHeight="6" refX="7" refY="3" orient="auto">
                <polygon points="0 0, 8 3, 0 6" class="workflow-arrow-success" />
              </marker>
              <marker id="wf-arrow-fail" markerWidth="8" markerHeight="6" refX="7" refY="3" orient="auto">
                <polygon points="0 0, 8 3, 0 6" class="workflow-arrow-fail" />
              </marker>
            </defs>
            <g
              v-for="edge in graphEdges"
              :key="edge.key"
              class="workflow-edge-group"
              :class="{'is-active': edge.active, 'is-dimmed': mode === 'run' && isRunActive && !edge.active}"
            >
              <path
                class="workflow-edge"
                :class="[`is-${edge.branch}`, {'is-active': edge.active}]"
                :d="edge.d"
                :marker-end="edge.branch === 'success' ? 'url(#wf-arrow-success)' : 'url(#wf-arrow-fail)'"
              />
              <rect
                class="workflow-edge-badge-bg"
                :class="`is-${edge.branch}`"
                :x="edge.labelX - 18"
                :y="edge.labelY - 9"
                width="36"
                height="18"
                rx="4"
              />
              <text
                class="workflow-edge-badge-text"
                :class="`is-${edge.branch}`"
                :x="edge.labelX"
                :y="edge.labelY"
              >{{ edge.branch === 'success' ? t('filePreview.workflowBranchSuccessShort') : t('filePreview.workflowBranchFailShort') }}</text>
              <circle
                v-if="edge.active"
                class="workflow-edge-packet"
                :class="`is-${edge.branch}`"
                r="4"
              >
                <animateMotion dur="0.8s" repeatCount="indefinite" :path="edge.d" />
              </circle>
            </g>
            <path
              v-if="draftEdgePath"
              class="workflow-edge-draft"
              :class="`is-${connectState?.branch === 'fail' ? 'fail' : 'success'}`"
              :d="draftEdgePath"
            />
          </svg>
          <div
            v-for="node in graphNodes"
            :key="node.key"
            role="button"
            tabindex="0"
            class="workflow-node"
            :class="cardClass(node)"
            :style="cardStyle(node)"
            :aria-pressed="isSelected(node.key)"
            @click="selectNode(node.key)"
            @keydown.enter.self="selectNode(node.key)"
            @pointerdown="startDrag($event, node.key)"
            @pointermove="moveDrag"
            @pointerup="endDrag"
            @pointercancel="endDrag"
          >
            <div v-if="node.status === 'RUNNING'" class="workflow-node-sweep" aria-hidden="true" />
            <span
              class="workflow-port workflow-port-in"
              :title="t('filePreview.workflowPortInTitle')"
              aria-hidden="true"
            />
            <span
              class="workflow-port workflow-port-out workflow-port-success"
              :class="{'is-connectable': mode === 'edit'}"
              :title="t('filePreview.workflowPortSuccessTitle')"
              aria-hidden="true"
              @pointerdown.stop="startConnect($event, node.templateNodeId, 'success')"
              @pointermove="moveConnect"
              @pointerup="endConnect"
              @pointercancel="endConnect"
            />
            <span
              class="workflow-port workflow-port-out workflow-port-failure"
              :class="{'is-connectable': mode === 'edit'}"
              :title="t('filePreview.workflowPortFailTitle')"
              aria-hidden="true"
              @pointerdown.stop="startConnect($event, node.templateNodeId, 'fail')"
              @pointermove="moveConnect"
              @pointerup="endConnect"
              @pointercancel="endConnect"
            />
            <span class="workflow-node-head">
              <span class="workflow-node-head-left">
                <span class="workflow-node-code">{{ nodeCode(node.templateNodeId) }}</span>
                <span v-if="node.isEntry" class="workflow-node-entry">{{ t('filePreview.workflowEntryBadge') }}</span>
                <span v-if="node.status" class="workflow-node-dot" aria-hidden="true" />
              </span>
              <span class="workflow-node-agent">{{ node.agentName || t('filePreview.workflowAgentUnset') }}</span>
            </span>
            <span class="workflow-node-body">
              <span class="workflow-node-title">{{ node.title }}</span>
              <span class="workflow-node-task">{{ node.task || t('filePreview.workflowNodeTaskPlaceholder') }}</span>
            </span>
            <span class="workflow-node-foot">
              <template v-if="!node.status">
                <span class="workflow-route-tag is-success">
                  {{ t('filePreview.workflowBranchSuccessShort') }} → {{ targetCodeLabel(node.nextIdIfSuccess, 'success') }}
                </span>
                <span class="workflow-route-tag is-fail">
                  {{ t('filePreview.workflowBranchFailShort') }} → {{ targetCodeLabel(node.nextIdIfFail, 'fail') }}
                </span>
              </template>
              <template v-else>
                <span
                  class="workflow-node-state"
                  :class="[`is-${node.status.toLowerCase()}`, {'is-judging': isNodeJudging(node.key, node.status)}]"
                >
                  {{ isNodeJudging(node.key, node.status) ? t('filePreview.workflowStatusJudging') : statusLabel(node.status) }} · {{ node.execCount }}
                </span>
                <button
                  v-if="node.subSessionId"
                  type="button"
                  class="workflow-node-process-btn"
                  @pointerdown.stop
                  @click.stop="emit('openNodeProcess', node.subSessionId)"
                >{{ t('filePreview.workflowNodeProcessShort') }} →</button>
              </template>
            </span>
          </div>
        </div>
      </div>

      <aside v-if="detailOpen" class="workflow-detail">
        <template v-if="mode === 'edit'">
          <template v-if="selectedDraftNode">
            <p class="workflow-detail-heading">{{ t('filePreview.workflowNodeDetail') }}</p>
            <div class="workflow-field">
              <span>{{ t('filePreview.workflowNodeName') }}</span>
              <LxInput v-model="selectedTitle" size="sm" :placeholder="t('filePreview.workflowNodeName')" />
            </div>
            <div class="workflow-field">
              <span>{{ t('filePreview.workflowAgent') }}</span>
              <LxSelect
                v-model="selectedAgentValue"
                variant="popup"
                size="sm"
                :options="agentOptions"
                :label="t('filePreview.workflowAgent')"
                :placeholder="t('filePreview.workflowAgentUnset')"
              />
            </div>
            <div class="workflow-field">
              <span>{{ t('filePreview.workflowNodeTask') }}</span>
              <LxInput
                v-model="selectedTask"
                multiline
                rows="3"
                size="sm"
                :placeholder="t('filePreview.workflowNodeTaskPlaceholder')"
              />
            </div>
            <div class="workflow-field">
              <span>{{ t('filePreview.workflowSuccessorSuccess') }}</span>
              <LxSelect
                v-model="selectedSuccessorSuccess"
                variant="popup"
                size="sm"
                :options="successorOptions"
                :label="t('filePreview.workflowSuccessorSuccess')"
                :placeholder="t('filePreview.workflowSuccessorNone')"
              />
            </div>
            <div class="workflow-field">
              <span>{{ t('filePreview.workflowSuccessorFail') }}</span>
              <LxSelect
                v-model="selectedSuccessorFail"
                variant="popup"
                size="sm"
                :options="successorOptions"
                :label="t('filePreview.workflowSuccessorFail')"
                :placeholder="t('filePreview.workflowSuccessorNone')"
              />
            </div>
            <div class="workflow-detail-actions">
              <button
                type="button"
                class="workflow-action"
                :disabled="entryNodeId === selectedDraftNode.id"
                @click="setEntry(selectedDraftNode.id)"
              >{{ t('filePreview.workflowSetEntry') }}</button>
              <button type="button" class="workflow-action is-danger" @click="removeNode(selectedDraftNode.id)">
                {{ t('filePreview.workflowDeleteNode') }}
              </button>
            </div>
          </template>
          <p v-else class="workflow-placeholder">{{ t('filePreview.workflowDetailEmpty') }}</p>
        </template>

        <template v-else>
          <template v-if="selectedNodeRun">
            <p class="workflow-detail-heading">{{ selectedNodeRun.title }}</p>
            <button
              v-if="selectedNodeRun.subSessionId"
              type="button"
              class="workflow-process-cta"
              :class="{'is-live': selectedNodeRun.status === 'RUNNING' || selectedNodeRun.status === 'SUSPENDED'}"
              @click="emit('openNodeProcess', selectedNodeRun.subSessionId)"
            >
              <span class="workflow-process-dot" aria-hidden="true" />
              <span>{{ t(selectedNodeRun.status === 'RUNNING' || selectedNodeRun.status === 'SUSPENDED' ? 'filePreview.workflowNodeOpenLiveProcess' : 'filePreview.workflowNodeOpenProcess') }}</span>
              <span class="workflow-process-arrow" aria-hidden="true">→</span>
            </button>
            <dl class="workflow-facts">
              <dt>{{ t('filePreview.workflowNodeStatus') }}</dt>
              <dd :class="[`is-${selectedNodeRun.status.toLowerCase()}`, {'is-judging': isNodeJudging(selectedNodeRun.id, selectedNodeRun.status)}]">
                {{ isNodeJudging(selectedNodeRun.id, selectedNodeRun.status) ? t('filePreview.workflowStatusJudging') : statusLabel(selectedNodeRun.status) }}
              </dd>
              <dt>{{ t('filePreview.workflowNodeExecCount') }}</dt>
              <dd>{{ selectedNodeRun.execCount }}</dd>
              <dt>{{ t('filePreview.workflowNodeDuration') }}</dt>
              <dd>{{ formatWorkflowDuration(selectedNodeRun.durationMs) }}</dd>
              <dt>{{ t('filePreview.workflowNodeInputTokens') }}</dt>
              <dd>{{ formatWorkflowTokens(selectedNodeRun.inputTokens) }}</dd>
              <dt>{{ t('filePreview.workflowNodeOutputTokens') }}</dt>
              <dd>{{ formatWorkflowTokens(selectedNodeRun.outputTokens) }}</dd>
            </dl>
            <div v-if="selectedNodeJudgeRecords.length > 0" class="workflow-field">
              <span>{{ t('filePreview.workflowJudgeTrace') }}</span>
              <ul class="workflow-judge-trace">
                <li
                  v-for="item in selectedNodeJudgeRecords"
                  :key="`${item.execCount}-${item.attempt}`"
                  class="workflow-judge-trace-item"
                >
                  <div class="workflow-judge-trace-head">
                    <span class="workflow-judge-trace-attempt">
                      {{ t('filePreview.workflowJudgeAttemptLabel', {exec: item.execCount, attempt: item.attempt}) }}
                    </span>
                    <span class="workflow-judge-trace-outcome" :class="judgeOutcomeClass(item)">
                      {{ judgeOutcomeLabel(item) }}
                    </span>
                  </div>
                  <div v-if="item.durationMs !== null || item.reason" class="workflow-judge-trace-body">
                    <span v-if="item.durationMs !== null" class="workflow-judge-trace-duration">
                      {{ formatWorkflowDuration(item.durationMs) }}
                    </span>
                    <p v-if="item.reason" class="workflow-judge-trace-reason">{{ item.reason }}</p>
                  </div>
                </li>
              </ul>
            </div>
            <div v-if="selectedNodeRun.errMsg" class="workflow-field">
              <span>{{ t('filePreview.workflowNodeError') }}</span>
              <pre class="workflow-output is-error">{{ selectedNodeRun.errMsg }}</pre>
            </div>
            <div v-if="selectedNodeRun.output" class="workflow-field">
              <span>{{ t('filePreview.workflowNodeOutput') }}</span>
              <pre class="workflow-output">{{ selectedNodeRun.output }}</pre>
            </div>
          </template>
          <p v-else class="workflow-placeholder">{{ t('filePreview.workflowDetailEmpty') }}</p>
        </template>
      </aside>
    </div>
  </section>
</template>

<style scoped>
/* 配色只用面板令牌（见 FilePreviewPanel 顶部注释）：`--file-*` 为中性墨阶，语义色取 `--lx-*`。 */
.workflow-view {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  min-width: 0;
  background: var(--file-bg, var(--lx-surface));
  font-size: var(--lx-font-size-sm, 12px);
}

.workflow-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.workflow-title-field {
  flex: 1 1 140px;
  min-width: 0;
}

.workflow-run-summary {
  display: flex;
  flex: 1 1 140px;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.workflow-run-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-run-metric {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-run-picker {
  min-width: 152px;
  max-width: 220px;
}

.workflow-actions {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.workflow-action {
  padding: 4px 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: transparent;
  color: inherit;
  font-size: var(--lx-font-size-sm, 12px);
  cursor: pointer;
}

.workflow-action:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-action:disabled {
  opacity: 0.45;
  cursor: default;
}

.workflow-action.is-primary {
  border-color: transparent;
  background: var(--file-ink, var(--lx-accent));
  color: var(--file-ink-contrast, var(--lx-text-on-accent));
}

.workflow-action.is-primary:hover:not(:disabled) {
  background: var(--file-ink-hover, var(--lx-accent-hover));
}

.workflow-action.is-danger {
  color: var(--lx-danger);
  border-color: color-mix(in srgb, var(--lx-danger) 40%, transparent);
}

.workflow-error {
  margin: 0;
  padding: 6px 12px;
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--lx-danger);
  background: color-mix(in srgb, var(--lx-danger) 8%, transparent);
}

.workflow-body {
  display: flex;
  flex: 1 1 0%;
  min-height: 0;
  min-width: 0;
}

.workflow-canvas-wrap {
  flex: 1 1 0%;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  padding: 16px;
  background-color: var(--file-bg, var(--lx-surface));
  background-image:
    linear-gradient(to right, color-mix(in srgb, var(--file-line, var(--lx-border-subtle)) 75%, transparent) 1px, transparent 1px),
    linear-gradient(to bottom, color-mix(in srgb, var(--file-line, var(--lx-border-subtle)) 75%, transparent) 1px, transparent 1px),
    linear-gradient(to right, color-mix(in srgb, var(--file-line, var(--lx-border-subtle)) 36%, transparent) 1px, transparent 1px),
    linear-gradient(to bottom, color-mix(in srgb, var(--file-line, var(--lx-border-subtle)) 36%, transparent) 1px, transparent 1px);
  background-size: 100px 100px, 100px 100px, 20px 20px, 20px 20px;
}

.workflow-canvas {
  position: relative;
}

.workflow-edges {
  position: absolute;
  top: 0;
  left: 0;
  overflow: visible;
  pointer-events: none;
}

.workflow-arrow-success {
  fill: var(--lx-success);
}

.workflow-arrow-fail {
  fill: var(--lx-danger);
}

.workflow-edge-group.is-dimmed {
  opacity: 0.42;
}

.workflow-edge {
  fill: none;
  stroke-width: 1.6;
  stroke-linejoin: round;
  transition: opacity 160ms ease, stroke-width 160ms ease;
}

.workflow-edge.is-success {
  stroke: color-mix(in srgb, var(--lx-success) 78%, transparent);
}

.workflow-edge.is-fail {
  stroke: color-mix(in srgb, var(--lx-danger) 76%, transparent);
  stroke-dasharray: 5 4;
}

.workflow-edge.is-active {
  stroke-width: 2.2;
}

.workflow-edge.is-success.is-active {
  stroke: var(--lx-success);
  stroke-dasharray: 7 5;
  animation: workflow-edge-march 0.65s linear infinite;
}

.workflow-edge.is-fail.is-active {
  stroke: var(--lx-danger);
  stroke-dasharray: 7 5;
  animation: workflow-edge-march 0.65s linear infinite;
}

@keyframes workflow-edge-march {
  from { stroke-dashoffset: 24; }
  to { stroke-dashoffset: 0; }
}

.workflow-edge-badge-bg {
  fill: var(--file-bg, var(--lx-surface));
  stroke: var(--file-line, var(--lx-border-subtle));
  stroke-width: 1;
}

.workflow-edge-badge-bg.is-success {
  stroke: color-mix(in srgb, var(--lx-success) 48%, var(--file-line, var(--lx-border-subtle)));
}

.workflow-edge-badge-bg.is-fail {
  stroke: color-mix(in srgb, var(--lx-danger) 50%, var(--file-line, var(--lx-border-subtle)));
}

.workflow-edge-badge-text {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 9.5px;
  font-weight: 600;
  text-anchor: middle;
  dominant-baseline: central;
}

.workflow-edge-badge-text.is-success {
  fill: var(--lx-success);
}

.workflow-edge-badge-text.is-fail {
  fill: var(--lx-danger);
}

.workflow-edge-packet.is-success {
  fill: var(--lx-success);
}

.workflow-edge-packet.is-fail {
  fill: var(--lx-danger);
}

.workflow-edge-draft {
  fill: none;
  stroke-width: 2;
  stroke-dasharray: 5 4;
}

.workflow-edge-draft.is-success {
  stroke: var(--lx-success);
}

.workflow-edge-draft.is-fail {
  stroke: var(--lx-danger);
}

.workflow-node {
  position: absolute;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  border: 1px solid color-mix(in srgb, var(--lx-accent) 26%, var(--file-line, var(--lx-border-subtle)));
  border-radius: 4px;
  background: var(--file-bg, var(--lx-surface));
  color: inherit;
  cursor: pointer;
  user-select: none;
  box-shadow: 0 2px 8px color-mix(in srgb, var(--file-ink, #000) 5%, transparent);
  transition: border-color 140ms ease, box-shadow 140ms ease;
}

.workflow-node::before,
.workflow-node::after {
  content: '+';
  position: absolute;
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 10px;
  line-height: 1;
  color: color-mix(in srgb, var(--lx-accent) 68%, var(--file-muted, var(--lx-text-muted)));
  opacity: 0.72;
  pointer-events: none;
}

.workflow-node::before {
  top: -5px;
  left: -4px;
}

.workflow-node::after {
  bottom: -5px;
  right: -4px;
}

.workflow-node.is-edit {
  cursor: grab;
  touch-action: none;
}

.workflow-node:hover {
  border-color: color-mix(in srgb, var(--lx-accent) 52%, var(--file-line, var(--lx-border-subtle)));
}

/* 待启动：还没跑过，按中性虚线框区分于「在跑」。 */
.workflow-node.is-prepared {
  border-style: dashed;
}

.workflow-node.is-selected {
  border-color: var(--file-ink, var(--lx-accent));
  box-shadow: 0 0 0 2px color-mix(in srgb, var(--file-ink, var(--lx-accent)) 18%, transparent);
  z-index: 6;
}

.workflow-node.is-drop-target {
  border-color: var(--lx-success);
  box-shadow: 0 0 0 3px color-mix(in srgb, var(--lx-success) 24%, transparent);
  z-index: 7;
}

.workflow-node.is-running {
  border-color: var(--lx-accent);
  animation: workflow-node-pulse 1.4s ease-in-out infinite;
  z-index: 6;
}

.workflow-node.is-judging {
  border-color: var(--lx-warning);
}

.workflow-node-sweep {
  position: absolute;
  inset: 0;
  border-radius: inherit;
  overflow: hidden;
  pointer-events: none;
}

.workflow-node-sweep::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(105deg, transparent 32%, color-mix(in srgb, var(--lx-accent) 16%, transparent) 50%, transparent 68%);
  transform: translateX(-100%);
  animation: workflow-card-sweep 1.25s linear infinite;
}

@keyframes workflow-card-sweep {
  from { transform: translateX(-100%); }
  to { transform: translateX(100%); }
}

/* 端口：左入 + 右上成功 / 右下失败 */
.workflow-port {
  position: absolute;
  width: 10px;
  height: 10px;
  border-radius: 9999px;
  background: var(--file-bg, var(--lx-surface));
  border: 2px solid var(--file-muted, var(--lx-text-muted));
  transform: translate(-50%, -50%);
  pointer-events: none;
  transition: transform 120ms ease, background-color 120ms ease;
  z-index: 4;
}

.workflow-port-in {
  left: 0;
  top: 50%;
}

.workflow-port-out {
  left: 100%;
}

.workflow-port-success {
  top: 36%;
  border-color: var(--lx-success);
}

.workflow-port-failure {
  top: 72%;
  border-color: var(--lx-danger);
}

.workflow-port.is-connectable {
  pointer-events: auto;
  cursor: crosshair;
}

.workflow-port.is-connectable:hover {
  transform: translate(-50%, -50%) scale(1.3);
}

.workflow-port-success.is-connectable:hover {
  background: var(--lx-success);
}

.workflow-port-failure.is-connectable:hover {
  background: var(--lx-danger);
}

/* 裁判故障抉择条：裁判自己没判成时节点停在这里等人拍板。 */
.workflow-judge {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 6px 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  color: var(--lx-warning);
  font-size: var(--lx-font-size-xs, 11px);
}

.workflow-judge-hint {
  flex: 1 1 180px;
  min-width: 0;
  margin: 0;
}

.workflow-judge-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.workflow-node.is-succeeded {
  border-color: var(--lx-success);
}

.workflow-node.is-failed {
  border-color: var(--lx-danger);
}

.workflow-node.is-suspended {
  border-color: var(--lx-warning);
}

/* 等用户拍板的裁判故障：与等审批的实线挂起区分开。 */
.workflow-node.is-awaiting_judge_decision {
  border-color: var(--lx-warning);
  border-style: dashed;
}

.workflow-node.is-interrupted {
  border-color: var(--lx-danger);
}

/* 已取消：人主动收掉的，与失败的红色区分开。 */
.workflow-node.is-cancelled {
  border-color: var(--file-muted, var(--lx-text-muted));
  border-style: dashed;
}

@keyframes workflow-node-pulse {
  0%,
  100% {
    box-shadow: 0 0 0 0 color-mix(in srgb, var(--lx-accent) 22%, transparent);
  }
  50% {
    box-shadow: 0 0 0 4px color-mix(in srgb, var(--lx-accent) 6%, transparent);
  }
}

.workflow-node-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 6px 10px 5px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  min-width: 0;
}

.workflow-node-head-left {
  display: flex;
  align-items: center;
  gap: 5px;
  flex: none;
}

.workflow-node-code {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 10px;
  font-weight: 600;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-node-entry {
  padding: 0 4px;
  border-radius: 3px;
  font-size: 10px;
  font-weight: 500;
  color: var(--file-ink, var(--lx-text-primary));
  background: var(--file-tab, var(--lx-surface-sunken));
  border: 1px solid var(--file-line, var(--lx-border-subtle));
}

.workflow-node-agent {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  text-align: right;
  font-size: var(--lx-font-size-xs, 11px);
  font-weight: 500;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-node-body {
  flex: 1 1 0%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 3px;
  padding: 7px 10px 6px;
  overflow: hidden;
}

.workflow-node-title {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-node-task {
  font-size: var(--lx-font-size-xs, 11px);
  line-height: 1.38;
  color: var(--file-muted, var(--lx-text-muted));
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}

.workflow-node-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding: 5px 10px 6px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: 10px;
}

.workflow-route-tag.is-success {
  color: var(--lx-success);
}

.workflow-route-tag.is-fail {
  color: var(--lx-danger);
}

.workflow-node-state {
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-node-state.is-succeeded {
  color: var(--lx-success);
}

.workflow-node-state.is-failed,
.workflow-node-state.is-interrupted {
  color: var(--lx-danger);
}

.workflow-node-state.is-running {
  color: var(--lx-accent);
  font-weight: 600;
}

.workflow-node-state.is-suspended,
.workflow-node-state.is-awaiting_judge_decision,
.workflow-node-state.is-judging {
  color: var(--lx-warning);
  font-weight: 600;
}

.workflow-node-process-btn {
  padding: 1px 6px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 4px;
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
  font-family: inherit;
  font-size: 10px;
  font-weight: 500;
  cursor: pointer;
}

.workflow-node-process-btn:hover {
  border-color: var(--file-ink, var(--lx-accent));
  background: var(--file-ink, var(--lx-accent));
  color: var(--file-ink-contrast, var(--lx-text-on-accent));
}

.workflow-node-dot {
  flex: none;
  width: 7px;
  height: 7px;
  border-radius: 9999px;
  background: var(--file-muted, var(--lx-text-muted));
}

.workflow-node.is-running .workflow-node-dot {
  background: var(--lx-accent);
  animation: workflow-dot-pulse 1s ease-in-out infinite;
}

.workflow-node.is-judging .workflow-node-dot {
  background: var(--lx-warning);
}

.workflow-node.is-succeeded .workflow-node-dot {
  background: var(--lx-success);
}

.workflow-node.is-failed .workflow-node-dot {
  background: var(--lx-danger);
}

.workflow-node.is-suspended .workflow-node-dot {
  background: var(--lx-warning);
}

.workflow-node.is-awaiting_judge_decision .workflow-node-dot {
  background: var(--lx-warning);
}

.workflow-node.is-interrupted .workflow-node-dot {
  background: var(--lx-danger);
}

.workflow-node.is-prepared .workflow-node-dot {
  background: var(--file-line, var(--lx-border-subtle));
}

.workflow-node.is-cancelled .workflow-node-dot {
  background: var(--file-muted, var(--lx-text-muted));
}

@keyframes workflow-dot-pulse {
  0%,
  100% {
    opacity: 0.35;
  }
  50% {
    opacity: 1;
  }
}

.workflow-placeholder {
  margin: 0;
  padding: 16px 4px;
  font-size: var(--lx-font-size-sm, 12px);
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-detail {
  display: flex;
  flex: none;
  flex-direction: column;
  gap: 10px;
  width: 248px;
  max-width: 45%;
  min-width: 0;
  padding: 10px 12px;
  overflow: auto;
  border-left: 1px solid var(--file-line, var(--lx-border-subtle));
}

.workflow-process-cta {
  display: flex;
  align-items: center;
  gap: 7px;
  width: 100%;
  padding: 6px 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-sm, 12px);
  font-weight: 500;
  cursor: pointer;
}

.workflow-process-cta:hover {
  border-color: var(--file-ink, var(--lx-accent));
  background: var(--file-ink, var(--lx-accent));
  color: var(--file-ink-contrast, var(--lx-text-on-accent));
}

.workflow-process-dot {
  width: 7px;
  height: 7px;
  border-radius: 9999px;
  background: var(--lx-success);
  flex: none;
}

.workflow-process-cta.is-live .workflow-process-dot {
  background: var(--lx-accent);
  animation: workflow-dot-pulse 1s ease-in-out infinite;
}

.workflow-process-arrow {
  margin-left: auto;
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
}

.workflow-detail-heading {
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.workflow-field > span {
  font-size: var(--lx-font-size-xs, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-detail-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.workflow-facts {
  display: grid;
  grid-template-columns: auto 1fr;
  gap: 4px 10px;
  margin: 0;
  font-size: var(--lx-font-size-sm, 12px);
}

.workflow-facts dt {
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-facts dd {
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workflow-facts dd.is-succeeded,
.workflow-run-status.is-succeeded {
  color: var(--lx-success);
}

.workflow-facts dd.is-failed,
.workflow-run-status.is-failed {
  color: var(--lx-danger);
}

.workflow-facts dd.is-suspended,
.workflow-run-status.is-suspended {
  color: var(--lx-warning);
}

.workflow-facts dd.is-interrupted,
.workflow-run-status.is-interrupted {
  color: var(--lx-danger);
}

.workflow-facts dd.is-running,
.workflow-run-status.is-running {
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-facts dd.is-judging {
  color: var(--lx-warning);
  font-weight: 600;
}

.workflow-judge-trace {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.workflow-judge-trace-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 7px 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: var(--lx-radius-sm, 8px);
  background: var(--file-tab, var(--lx-surface-sunken));
  font-size: var(--lx-font-size-xs, 11px);
}

.workflow-judge-trace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}

.workflow-judge-trace-attempt {
  color: var(--file-muted, var(--lx-text-muted));
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
}

.workflow-judge-trace-outcome {
  font-weight: 600;
}

.workflow-judge-trace-outcome.is-judging,
.workflow-judge-trace-outcome.is-fault {
  color: var(--lx-warning);
}

.workflow-judge-trace-outcome.is-passed {
  color: var(--lx-success);
}

.workflow-judge-trace-outcome.is-failed {
  color: var(--lx-danger);
}

.workflow-judge-trace-body {
  display: flex;
  flex-direction: column;
  gap: 3px;
}

.workflow-judge-trace-duration {
  color: var(--file-muted, var(--lx-text-muted));
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
}

.workflow-judge-trace-reason {
  margin: 0;
  color: var(--file-ink, var(--lx-text-primary));
  line-height: 1.4;
  white-space: pre-wrap;
  word-break: break-word;
}

.workflow-output {
  margin: 0;
  max-height: 220px;
  padding: 8px;
  overflow: auto;
  border-radius: var(--lx-radius-sm, 8px);
  background: var(--file-tab, var(--lx-surface-sunken));
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-xs, 11px);
  white-space: pre-wrap;
  word-break: break-word;
}

.workflow-output.is-error {
  color: var(--lx-danger);
}

@media (prefers-reduced-motion: reduce) {
  .workflow-edge.is-active,
  .workflow-node.is-running,
  .workflow-node-sweep::after,
  .workflow-node-dot,
  .workflow-process-dot {
    animation: none;
  }
}
</style>
