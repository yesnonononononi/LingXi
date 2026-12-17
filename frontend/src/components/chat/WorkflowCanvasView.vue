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
import {computed, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import type {CSSProperties} from 'vue';
import {
  ArrowDown01Icon,
  FitToScreenIcon,
  LayoutGridIcon,
  PanelRightCloseIcon,
  PanelRightOpenIcon,
  PlayIcon,
  StopIcon,
  WorkflowIcon,
  ZoomInAreaIcon,
  ZoomOutAreaIcon,
} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import LxInput from '../common/LxInput.vue';
import LxSelect from '../common/LxSelect.vue';
import WorkflowAgentAvatar from './workflow/WorkflowAgentAvatar.vue';
import WorkflowNodeInspector from './workflow/WorkflowNodeInspector.vue';
import WorkflowRequirementDialog from './workflow/WorkflowRequirementDialog.vue';
import {AgentAPI} from '../../services/agent';
import {WorkflowAPI, workflowFailureMessage} from '../../services/workflow';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import {toast} from '../../composables/useToast';
import {useConfirm} from '../../composables/useConfirm';
import {useWorkflowNodeProcess} from '../../composables/workflow/useWorkflowNodeProcess';
import {
  clearRequirementDraft,
  emptyRequirementDraft,
  readRequirementDraft,
  toStartCommand,
  type WorkflowRequirementDraft,
} from '../../composables/workflow/workflowRequirementDraft';
import type {ChildSessionTranscriptSource} from '../../views/chat/useChildSessionTranscript';
import type {WorkflowRunStreamState} from '../../views/workflow/useWorkflowRunStream';
import type {AgentVO, WorkspaceVO} from '../../types/chat';
import type {SelectOption} from '../../types/ui';
import type {
  WorkflowCommand,
  WorkflowDraftNode,
  WorkflowGraphNode,
  WorkflowId,
  WorkflowJudgeDecision,
  WorkflowNodeRunVO,
  WorkflowRequirement,
  WorkflowRunStartCommand,
  WorkflowRunVO,
  WorkflowVO,
} from '../../types/workflow';
import type {WorkflowNodeJudgeRecord} from '../../types/workflowEvent';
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
  FAIL_PORT_Y,
  INPUT_PORT_Y,
  SUCCESS_PORT_Y,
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
  /** 目标工作区（节点执行的工作目录）；null 表示无工作区运行 */
  workspaceId?: string | number | null;
  /** 目标工作区候选（工具栏选择器）；切模板不重置用户的选中 */
  workspaces?: WorkspaceVO[];
  /** 当前运行的独立事件流：提供对账信号、裁判轨迹与节点轨迹容器 */
  stream?: WorkflowRunStreamState;
  /** 外部打开时的初始模式 */
  initialMode?: 'edit' | 'run';
  /** 切入运行态时优先选中的运行实例 id */
  initialRunId?: WorkflowId;
  /** 外部重新聚焦递增信号：即使模板标签已打开，也能跳转到指定运行 */
  focusSeq?: number;
  /** 当前主题 */
  isDark?: boolean;
}>(), {
  workspaceId: null,
  workspaces: () => [],
  stream: undefined,
  initialMode: 'edit',
  initialRunId: undefined,
  focusSeq: 0,
  isDark: false,
});

const emit = defineEmits<{
  /** 模板标题变了（保存后刷新目录） */
  (e: 'titleChange', title: string): void;
  /** 新模板已落库：目录把「新模板」换成真实 id */
  (e: 'created', payload: {id: WorkflowId; title: string}): void;
  /** 模板已删除：目录关掉这张选中项 */
  (e: 'deleted'): void;
  /** 当前选中的运行实例变了（宿主据此切换运行事件流） */
  (e: 'activeRunChange', runId: WorkflowId): void;
}>();

const isNew = computed<boolean>(() => props.workflowId === NEW_WORKFLOW_TAB_ID);

/* ---------------- 模板（编辑态） ---------------- */

const loading = ref(false);
const loadError = ref('');
const templateLoaded = ref(false);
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
const workflowViewEl = ref<HTMLElement | null>(null);

const {confirm} = useConfirm();

/** 详情侧栏开合：窄面板里它和画布抢宽度，必须能收起来。 */
const detailOpen = ref(true);
/** 运行态检查器画布内全宽专注态（只在运行态生效，切模板/切回编辑态/收起时重置）。 */
const inspectorFocused = ref(false);
const DEFAULT_INSPECTOR_WIDTH = 380;
const MIN_INSPECTOR_WIDTH = 320;
const inspectorWidth = ref(DEFAULT_INSPECTOR_WIDTH);
const inspectorResizing = ref(false);
let resizeStartX = 0;
let resizeStartWidth = DEFAULT_INSPECTOR_WIDTH;

const clampInspectorWidth = (raw: number): number => {
  const containerWidth = workflowViewEl.value?.clientWidth ?? 0;
  const maxAllowed = containerWidth > 0
    ? Math.max(MIN_INSPECTOR_WIDTH, Math.floor(containerWidth * 0.62))
    : 720;
  return Math.min(maxAllowed, Math.max(MIN_INSPECTOR_WIDTH, Math.round(raw)));
};

const onInspectorResizeMove = (event: MouseEvent): void => {
  if (!inspectorResizing.value) return;
  inspectorWidth.value = clampInspectorWidth(resizeStartWidth + (resizeStartX - event.clientX));
};

const stopInspectorResize = (): void => {
  if (!inspectorResizing.value) return;
  inspectorResizing.value = false;
  document.body.style.cursor = '';
  document.body.style.userSelect = '';
  window.removeEventListener('mousemove', onInspectorResizeMove);
  window.removeEventListener('mouseup', stopInspectorResize);
};

const startInspectorResize = (event: MouseEvent): void => {
  if (inspectorFocused.value) return;
  event.preventDefault();
  inspectorResizing.value = true;
  resizeStartX = event.clientX;
  resizeStartWidth = inspectorWidth.value;
  document.body.style.cursor = 'col-resize';
  document.body.style.userSelect = 'none';
  window.addEventListener('mousemove', onInspectorResizeMove);
  window.addEventListener('mouseup', stopInspectorResize);
};

const resetInspectorWidth = (): void => {
  inspectorWidth.value = DEFAULT_INSPECTOR_WIDTH;
};

const inspectorStyle = computed<CSSProperties>(() => (
  mode.value === 'run' && !inspectorFocused.value
    ? { '--wf-inspector-width': `${inspectorWidth.value}px` }
    : {}
));

const toggleDetailOpen = (): void => {
  detailOpen.value = !detailOpen.value;
  if (!detailOpen.value) inspectorFocused.value = false;
};

const detailLabel = computed<string>(() => (
  detailOpen.value ? t('filePreview.workflowDetailCollapse') : t('filePreview.workflowDetailExpand')
));

/** 新节点的本地 id：后端主键是 `Long`（十进制字符串），保存时原样提交、服务端沿用 */
let localNodeSeq = 0;
const createLocalNodeId = (): WorkflowId => `${Date.now()}${String(++localNodeSeq).padStart(3, '0')}`;

const applyTemplate = (template: WorkflowVO): void => {
  templateLoaded.value = true;
  draftTitle.value = template.title;
  draftDescription.value = template.description ?? '';
  draftNodes.value = template.nodes.map(toWorkflowDraftNode);
  entryNodeId.value = template.entryNodeId;
  if (!draftNodes.value.some(node => node.id === selectedNodeId.value)) {
    selectedNodeId.value = draftNodes.value[0]?.id ?? '';
  }
};

const resetDraft = (): void => {
  templateLoaded.value = false;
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
  templateLoaded.value = false;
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
const graphBounds = computed(() => measureWorkflowGraph(graphNodes.value, graphEdges.value));

/* ---------------- 画布视口（无限平移 / 缩放 / 自动整理） ---------------- */

const ZOOM_MIN = 0.5;
const ZOOM_MAX = 2;
const ZOOM_STEP = 0.1;
/** Ctrl + 滚轮的缩放灵敏度：按像素转换，单次最多走一格 |ZOOM_STEP|。 */
const ZOOM_WHEEL_RATE = 0.002;
/** 点阵网格的世界间距（px）：跟着画布一起缩放，读作画布平面而不是壁纸。 */
const GRID_SIZE = 20;

const zoom = ref(1);
/** 画布世界原点在视口里的偏移：平移与缩放都改它，没有滚动条也不设边界。 */
const panX = ref(0);
const panY = ref(0);
const viewportEl = ref<HTMLElement | null>(null);
/** 用户自己动过视口（平移 / 缩放 / 拖节点）后不再抢镜头回中。 */
let viewPinned = false;

const zoomLabel = computed<string>(() => `${Math.round(zoom.value * 100)}%`);

const applyZoom = (value: number): void => {
  const clamped = Math.min(ZOOM_MAX, Math.max(ZOOM_MIN, value));
  zoom.value = Math.round(clamped * 100) / 100;
};

/** 以视口内某点为锚点缩放：缩放前在该点下的画布点，缩放后仍在该点下。 */
const zoomAt = (value: number, offsetX: number, offsetY: number): void => {
  const previous = zoom.value;
  applyZoom(value);
  if (zoom.value === previous) return;
  const ratio = zoom.value / previous;
  panX.value = offsetX - (offsetX - panX.value) * ratio;
  panY.value = offsetY - (offsetY - panY.value) * ratio;
};

/** 按钮缩放以视口中心为锚点，画布不会一边缩一边往边上跑。 */
const zoomAtCenter = (value: number): void => {
  const viewport = viewportEl.value;
  if (!viewport) return;
  zoomAt(value, viewport.clientWidth / 2, viewport.clientHeight / 2);
};

const zoomIn = (): void => {
  viewPinned = true;
  zoomAtCenter(zoom.value + ZOOM_STEP);
};

const zoomOut = (): void => {
  viewPinned = true;
  zoomAtCenter(zoom.value - ZOOM_STEP);
};

/** 把整张图挪回视口正中：首次出现、切模板 / 切模式与「适应画布」共用这一条。 */
const centerCanvas = (): void => {
  const viewport = viewportEl.value;
  const {minX, minY, width, height} = graphBounds.value;
  if (!viewport || width <= 0 || height <= 0) return;
  panX.value = Math.round((viewport.clientWidth - width * zoom.value) / 2 - minX * zoom.value);
  panY.value = Math.round((viewport.clientHeight - height * zoom.value) / 2 - minY * zoom.value);
};

const fitCanvas = (): void => {
  const viewport = viewportEl.value;
  const {width, height} = graphBounds.value;
  if (!viewport || width <= 0 || height <= 0) return;
  viewPinned = true;
  applyZoom(Math.min((viewport.clientWidth - 32) / width, (viewport.clientHeight - 32) / height, 1));
  centerCanvas();
};

/** 滚轮平移、Ctrl + 滚轮缩放：画布不分内外，往哪个方向搜都能接着走。 */
const onCanvasWheel = (event: WheelEvent): void => {
  event.preventDefault();
  viewPinned = true;
  if (!event.ctrlKey) {
    panX.value -= event.deltaX;
    panY.value -= event.deltaY;
    return;
  }
  const viewport = viewportEl.value;
  if (!viewport) return;
  const rect = viewport.getBoundingClientRect();
  const delta = Math.max(-ZOOM_STEP, Math.min(ZOOM_STEP, -event.deltaY * ZOOM_WHEEL_RATE));
  zoomAt(zoom.value + delta, event.clientX - rect.left, event.clientY - rect.top);
};

interface PanDrag {
  startX: number;
  startY: number;
  originX: number;
  originY: number;
}

let panDrag: PanDrag | null = null;

/** 空白处按住即可平移；节点自己的拖拽与端口连线不参与。 */
const startPan = (event: PointerEvent): void => {
  if ((event.target as HTMLElement).closest('.workflow-node')) return;
  if (event.button !== 0 && event.button !== 1) return;
  (event.currentTarget as HTMLElement).setPointerCapture(event.pointerId);
  panDrag = {
    startX: event.clientX,
    startY: event.clientY,
    originX: panX.value,
    originY: panY.value,
  };
  viewPinned = true;
  event.preventDefault();
};

const movePan = (event: PointerEvent): void => {
  if (!panDrag) return;
  panX.value = panDrag.originX + (event.clientX - panDrag.startX);
  panY.value = panDrag.originY + (event.clientY - panDrag.startY);
};

const endPan = (event: PointerEvent): void => {
  if (!panDrag) return;
  panDrag = null;
  const target = event.currentTarget as HTMLElement;
  if (target.hasPointerCapture(event.pointerId)) target.releasePointerCapture(event.pointerId);
};

/** 按节点顺序铺回三列网格（仅编辑态：运行态的坐标是冻结快照，不重排）。 */
const autoLayout = (): void => {
  if (mode.value !== 'edit') return;
  draftNodes.value.forEach((node, index) => {
    const position = placeWorkflowNode(index);
    node.posX = position.posX;
    node.posY = position.posY;
  });
};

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

/** 视口：点阵网格的画布平面，网格跟着平移与缩放走，边界外也能继续拉。 */
const viewportStyle = computed<CSSProperties>(() => ({
  backgroundSize: `${GRID_SIZE * zoom.value}px ${GRID_SIZE * zoom.value}px`,
  backgroundPosition: `${Math.round(panX.value)}px ${Math.round(panY.value)}px`,
  '--wf-dot': `${(1.1 * zoom.value).toFixed(2)}px`,
}));

const canvasStyle = computed<CSSProperties>(() => ({
  width: `${graphBounds.value.width}px`,
  height: `${graphBounds.value.height}px`,
  transform: `translate(${panX.value}px, ${panY.value}px) scale(${zoom.value})`,
}));

/** 端口纵坐标跟路由几何同源：布局常量变了端口不会跑偏，CSS 只负责读这两个变量。 */
const cardStyle = (node: WorkflowGraphNode): CSSProperties => ({
  left: `${node.posX}px`,
  top: `${node.posY}px`,
  width: `${WORKFLOW_NODE_WIDTH}px`,
  height: `${WORKFLOW_NODE_HEIGHT}px`,
  '--wf-port-in': `${INPUT_PORT_Y}px`,
  '--wf-port-success': `${SUCCESS_PORT_Y}px`,
  '--wf-port-fail': `${FAIL_PORT_Y}px`,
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
  viewPinned = true;
  selectedNodeId.value = node.id;
  event.preventDefault();
};

const moveDrag = (event: PointerEvent): void => {
  const state = dragState.value;
  if (!state) return;
  const node = draftNodes.value.find(item => item.id === state.nodeId);
  if (!node) return;
  node.posX = Math.round(state.originX + (event.clientX - state.startX) / zoom.value);
  node.posY = Math.round(state.originY + (event.clientY - state.startY) / zoom.value);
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
  return {x: (clientX - rect.left) / zoom.value, y: (clientY - rect.top) / zoom.value};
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
  const startY = source.posY + (branch === 'success' ? SUCCESS_PORT_Y : FAIL_PORT_Y);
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
  viewPinned = true;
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
      endY = hover.posY + INPUT_PORT_Y;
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

/** 自定义验收标准：只交给只读审查裁判，执行该节点的 Agent 看不到它 */
const selectedAcceptanceCriteria = computed<string>({
  get: () => selectedDraftNode.value?.acceptanceCriteria ?? '',
  set: (value) => patchSelectedNode({acceptanceCriteria: value}),
});

const agentOptions = computed<SelectOption<string>[]>(() => [
  {label: t('filePreview.workflowAgentUnset'), value: ''},
  ...agents.value.map(agent => ({label: agent.name, value: String(agent.id), avatar: agent.avatar})),
]);

const selectedAgentValue = computed<string>({
  get: () => selectedDraftNode.value?.agentId ?? '',
  set: (value) => {
    const agent = agents.value.find(item => String(item.id) === value);
    patchSelectedNode({agentId: value === '' ? null : value, agentName: agent?.name ?? ''});
  },
});

/** 详情侧栏「执行 Agent」选择器的当前 Agent（触发器里的头像用） */
const selectedAgent = computed<AgentVO | null>(() =>
  agents.value.find(agent => String(agent.id) === selectedAgentValue.value) ?? null
);

/** 画布节点只带 Agent 名称：按名称回查头像，查不到就退回首字圆标 */
const agentAvatarByName = computed<Map<string, string>>(() =>
  new Map(agents.value.map(agent => [agent.name, agent.avatar ?? '']))
);
const agentAvatarOf = (agentName: string): string => agentAvatarByName.value.get(agentName) ?? '';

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
    acceptanceCriteria: null,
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

/** 目标工作区候选：首项「无工作区」对应不指定任何工作区运行。 */
const workspaceSelectOptions = computed<SelectOption<string>[]>(() => [
  {label: t('filePreview.workflowNoWorkspace'), value: ''},
  ...(props.workspaces ?? []).map(ws => ({
    label: ws.name || ws.workDir || t('chat.sidebar.workspace'),
    value: String(ws.id),
  })),
]);

/** 目标工作区选中值：空串 = 无工作区。 */
const selectedWorkspaceValue = ref<string>(props.workspaceId == null ? '' : String(props.workspaceId));

watch(() => props.workspaceId, next => {
  selectedWorkspaceValue.value = next == null ? '' : String(next);
});

/** 提交触发时用的目标工作区：空串归一为 null（无工作区运行）。 */
const targetWorkspaceId = (): string | null => selectedWorkspaceValue.value || null;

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
  const targetWorkflowId = props.workflowId;
  if (isNew.value) {
    runs.value = [];
    activeRunId.value = '';
    nodeRuns.value = [];
    return;
  }
  const res = await WorkflowAPI.listRuns({workflowId: targetWorkflowId});
  // 等待期间切换了模板：旧响应不得覆写当前运行列表
  if (disposed || props.workflowId !== targetWorkflowId) return;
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

const statusLabel = (status: string): string => {
  const key = WORKFLOW_NODE_STATUS_KEYS[status];
  return key ? t(key) : t('filePreview.workflowStatusUnknown');
};

const enterRunMode = (): void => {
  mode.value = 'run';
  void refreshRuns();
};

const backToEdit = (): void => {
  mode.value = 'edit';
  inspectorFocused.value = false;
  selectedNodeRunId.value = '';
};

const requirementDialogOpen = ref(false);
const requirementDraft = ref<WorkflowRequirementDraft>(emptyRequirementDraft());

/** 工具栏播放键：先把上次填的需求草稿带进弹窗，改完提交才真正启动运行。 */
const requestRun = (): void => {
  if (running.value) return;
  if (isNew.value) {
    toast(t('filePreview.workflowSaveFirst'), 'info');
    return;
  }
  requirementDraft.value = readRequirementDraft(props.workflowId);
  requirementDialogOpen.value = true;
};

const closeRequirementDialog = (): void => {
  if (running.value) return;
  requirementDialogOpen.value = false;
};

/**
 * 触发一次运行：需求随请求冻结在运行实例上，目标工作区由工具栏选定，可为空。
 *
 * @param command 目标工作区与本次需求描述
 * @returns 是否已受理；失败原因已提示给用户
 */
const triggerRun = async (command: WorkflowRunStartCommand): Promise<boolean> => {
  if (running.value) return false;
  running.value = true;
  try {
    const res = await WorkflowAPI.startRun(props.workflowId, command);
    if (!isOk(res.code)) {
      toast(workflowFailureMessage(res, t('filePreview.workflowRunFailed')), 'danger');
      return false;
    }
    if (res.data) {
      preferredRunId.value = res.data.id;
      activeRunId.value = res.data.id;
    }
    toast(t('filePreview.workflowRunStarted'), 'success');
    await refreshRuns();
    return true;
  } catch (err) {
    toast(resolveUserFacingMessage(err, t('filePreview.workflowRunFailed')), 'danger');
    return false;
  } finally {
    running.value = false;
  }
};

/**
 * 提交需求弹窗：发出启动请求后切进运行视图，需求此后只读。
 *
 * <p>启动受理即视为这份草稿已被运行消费：本机草稿随之清掉，下次再点「运行」是一张空表。
 * 启动失败时保留草稿，让用户改完直接重试，不必重敲。</p>
 */
const submitRequirement = async (draft: WorkflowRequirementDraft): Promise<void> => {
  if (running.value) return;
  requirementDialogOpen.value = false;
  if (!await triggerRun(toStartCommand(targetWorkspaceId(), draft))) return;
  requirementDraft.value = emptyRequirementDraft();
  clearRequirementDraft(props.workflowId);
  mode.value = 'run';
};

/** 当前运行的冻结需求：只在运行视图展示，启动后不再提供修改入口。 */
const runRequirement = computed<WorkflowRequirement | null>(() =>
  mode.value === 'run' ? activeRun.value?.requirement ?? null : null
);

/** 只读展示的补充项：空选填项与空附件清单不出行，免得摆一排空标签。 */
const runRequirementDetails = computed<Array<{labelKey: string; value: string}>>(() => {
  const requirement = runRequirement.value;
  if (!requirement) return [];
  const items: Array<{labelKey: string; value: string}> = [];
  if (requirement.scope) {
    items.push({labelKey: 'filePreview.workflowRequirementScope', value: requirement.scope});
  }
  if (requirement.deliverables) {
    items.push({labelKey: 'filePreview.workflowRequirementDeliverables', value: requirement.deliverables});
  }
  if (requirement.constraints) {
    items.push({labelKey: 'filePreview.workflowRequirementConstraints', value: requirement.constraints});
  }
  if (requirement.attachments.length > 0) {
    items.push({
      labelKey: 'filePreview.workflowRequirementAttachments',
      value: requirement.attachments.join('\n'),
    });
  }
  return items;
});

const selectedNodeRun = computed<WorkflowNodeRunVO | null>(() =>
  nodeRuns.value.find(node => node.id === selectedNodeRunId.value) ?? null
);

/** 当前运行实例收到的实时裁判轨迹，按 `nodeRunId` 索引（来自运行独立事件流）。 */
const activeRunJudgeMap = computed<Record<string, WorkflowNodeJudgeRecord[]>>(() =>
  props.stream ? props.stream.judgeRecords.value : {}
);

/** 双重门禁：仅当节点仍在 RUNNING 且有未闭合 `JUDGING` 帧时才渲染「审查中」，避免断线漏帧卡死。 */
const isNodeJudging = (nodeRunId: WorkflowId, status: string): boolean =>
  status === 'RUNNING' && (activeRunJudgeMap.value[nodeRunId]?.some(item => item.state === 'JUDGING') ?? false);

const selectedNodeJudgeRecords = computed<WorkflowNodeJudgeRecord[]>(() =>
  selectedNodeRun.value ? activeRunJudgeMap.value[selectedNodeRun.value.id] ?? [] : []
);

/** 运行事件流对账信号（无流时为 0）。 */
const streamRevision = computed<number>(() => props.stream?.revision.value ?? 0);

/** 节点轨迹数据源：直接委派给运行事件流，不经过任何聊天会话。 */
const traceSource: ChildSessionTranscriptSource = {
  ownerId: computed(() => props.stream?.runId.value ?? null),
  revisionKey: computed(() => '1'),
  findSubSession: subId => props.stream?.findSubSession(subId) ?? null,
  ensureSubSession: subId => (props.stream ? props.stream.ensureSubSession(subId) : Promise.resolve(null)),
};

const nodeProcess = useWorkflowNodeProcess({
  source: traceSource,
  selectedNodeRun,
  revision: streamRevision,
});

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

/** 运行控制按钮：触发运行与停止运行在同一位互斥呈现，一次只露出一个动作。 */
const runControlLabel = computed<string>(() =>
  canStopRun.value ? t('filePreview.workflowStopRun') : t('filePreview.workflowTriggerRun')
);

const runControlDisabled = computed<boolean>(() =>
  canStopRun.value
    ? stopping.value
    : running.value || (!isNew.value && !templateLoaded.value && loadError.value !== '')
);

const onRunControlClick = (): void => {
  if (canStopRun.value) void stopRun();
  else requestRun();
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
  stopInspectorResize();
});

watch(() => props.workflowId, () => {
  preferredRunId.value = props.initialRunId ?? '';
  activeRunId.value = props.initialRunId ?? '';
  mode.value = props.initialMode === 'run' && !isNew.value ? 'run' : 'edit';
  inspectorFocused.value = false;
  selectedNodeRunId.value = '';
  runError.value = '';
  void loadTemplate();
  if (mode.value === 'run') void refreshRuns();
});

watch([() => props.focusSeq, () => props.initialRunId, () => props.initialMode], () => {
  applyExternalNavigation();
});

// 事件 / 断线重连 / 会话切换：只重拉权威快照，画布不因为后台变化自行改变面板开合
watch(streamRevision, () => {
  if (mode.value === 'run') void refreshRuns();
});

// 运行实例换选：通知宿主切换事件流（同一 id 重复上报由宿主忽略）
watch(activeRunId, id => {
  emit('activeRunChange', id);
});

// 换模板 / 切模式：视口归位，随新图重新回中
watch([() => props.workflowId, mode], () => {
  viewPinned = false;
  void nextTick(centerCanvas);
});

// 图尺寸变化（首次加载、新增节点、自动整理）：用户没自己动过视口就重新回中
watch(
  () => `${graphBounds.value.width}x${graphBounds.value.height}`,
  () => {
    if (viewPinned) return;
    void nextTick(centerCanvas);
  },
);
</script>

<template>
  <section
    ref="workflowViewEl"
    class="workflow-view"
    :class="{ 'is-inspector-focused': mode === 'run' && detailOpen && inspectorFocused }"
  >
    <header class="workflow-toolbar">
      <div class="workflow-toolbar-left">
        <div v-if="mode === 'edit'" class="workflow-tab-pill">
          <HugeiconsIcon :icon="(WorkflowIcon as IconArray)" :size="16" :stroke-width="1.8" class="workflow-tab-icon" aria-hidden="true" />
          <LxInput
            v-model="draftTitle"
            variant="plain"
            :placeholder="t('filePreview.workflowTitlePlaceholder')"
            :label="t('filePreview.workflowTitleLabel')"
            class="workflow-title-input"
          />
        </div>
        <div v-else class="workflow-run-summary">
          <span class="workflow-tab-pill">
            <HugeiconsIcon :icon="(WorkflowIcon as IconArray)" :size="16" :stroke-width="1.8" class="workflow-tab-icon" aria-hidden="true" />
            <span class="workflow-run-name">{{ draftTitle || activeRun?.workflowTitle || '' }}</span>
            <span v-if="activeRun" class="workflow-run-status" :class="`is-${activeRun.status.toLowerCase()}`">
              {{ statusLabel(activeRun.status) }}
            </span>
          </span>
          <template v-if="activeRun">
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
      </div>

      <div class="workflow-actions">
        <div class="workflow-workspace-picker">
          <LxSelect
            v-model="selectedWorkspaceValue"
            variant="popup"
            size="sm"
            :options="workspaceSelectOptions"
            :label="t('filePreview.workflowTargetWorkspace')"
            :placeholder="t('filePreview.workflowTargetWorkspace')"
          />
        </div>
        <button
          type="button"
          class="workflow-action is-icon is-tile"
          :class="{'is-danger': canStopRun}"
          :title="runControlLabel"
          :aria-label="runControlLabel"
          :disabled="runControlDisabled"
          @click="onRunControlClick"
        >
          <HugeiconsIcon :icon="((canStopRun ? StopIcon : PlayIcon) as IconArray)" :size="14" :stroke-width="2" fill="currentColor" aria-hidden="true" />
        </button>
        <template v-if="mode === 'edit'">
          <button type="button" class="workflow-action" @click="addNode">{{ t('filePreview.workflowAddNode') }}</button>
          <button type="button" class="workflow-action" @click="enterRunMode">{{ t('filePreview.workflowEnterRun') }}</button>
        </template>
        <template v-else>
          <button v-if="templateLoaded || isNew" type="button" class="workflow-action" @click="backToEdit">{{ t('filePreview.workflowBackToEdit') }}</button>
        </template>
        <template v-if="mode === 'edit'">
          <span class="workflow-toolbar-divider" aria-hidden="true" />
          <button type="button" class="workflow-action is-primary" :disabled="saving" @click="save">{{ t('filePreview.workflowSave') }}</button>
          <button v-if="!isNew" type="button" class="workflow-action is-danger" :disabled="saving" @click="removeTemplate">{{ t('filePreview.workflowDelete') }}</button>
        </template>
        <button
          type="button"
          class="workflow-action is-icon"
          :aria-pressed="detailOpen"
          :title="detailLabel"
          :aria-label="detailLabel"
          @click="toggleDetailOpen"
        >
          <HugeiconsIcon
            :icon="((detailOpen ? PanelRightCloseIcon : PanelRightOpenIcon) as IconArray)"
            :size="18"
            :stroke-width="1.8"
            aria-hidden="true"
          />
        </button>
      </div>
    </header>

    <p v-if="(mode === 'edit' && loadError) || runError" class="workflow-error">{{ mode === 'edit' ? (loadError || runError) : runError }}</p>

    <div
      v-if="mode === 'run' && awaitingDecision && (!detailOpen || selectedNodeRun?.id !== awaitingDecision.id)"
      class="workflow-judge"
      role="status"
    >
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

    <section v-if="runRequirement" class="workflow-requirement" :aria-label="t('filePreview.workflowRequirementTitle')">
      <span class="workflow-requirement-title">{{ t('filePreview.workflowRequirementTitle') }}</span>
      <p class="workflow-requirement-goal">{{ runRequirement.goal }}</p>
      <dl v-if="runRequirementDetails.length > 0" class="workflow-requirement-details">
        <div v-for="item in runRequirementDetails" :key="item.labelKey" class="workflow-requirement-item">
          <dt>{{ t(item.labelKey) }}</dt>
          <dd>{{ item.value }}</dd>
        </div>
      </dl>
    </section>

    <div class="workflow-body">
      <section class="workflow-canvas-wrap" :aria-label="t('filePreview.workflowCanvasAria')">
        <p v-if="loading" class="workflow-placeholder">{{ t('filePreview.workflowLoading') }}</p>
        <p v-else-if="mode === 'run' && !activeRun" class="workflow-placeholder">
          {{ t('filePreview.workflowNoRuns') }}
        </p>
        <p v-else-if="graphNodes.length === 0" class="workflow-placeholder">{{ t('filePreview.workflowEmptyHint') }}</p>
        <template v-else>
          <div
            ref="viewportEl"
            class="workflow-canvas-viewport"
            :style="viewportStyle"
            @wheel="onCanvasWheel"
            @pointerdown="startPan"
            @pointermove="movePan"
            @pointerup="endPan"
            @pointercancel="endPan"
          >
            <div ref="canvasEl" class="workflow-canvas" :style="canvasStyle">
              <svg class="workflow-edges" :width="graphBounds.width" :height="graphBounds.height" aria-hidden="true">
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
                  :class="{'is-dimmed': mode === 'run' && isRunActive && !edge.active}"
                >
                  <path
                    class="workflow-edge"
                    :class="[`is-${edge.branch}`, {'is-active': edge.active}]"
                    :d="edge.d"
                    :marker-end="edge.branch === 'success' ? 'url(#wf-arrow-success)' : 'url(#wf-arrow-fail)'"
                  />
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
              <article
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
                <span v-if="node.status === 'RUNNING'" class="workflow-node-sweep" aria-hidden="true" />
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
                <header class="workflow-node-head">
                  <span class="workflow-node-head-left">
                    <span class="workflow-node-code">{{ nodeCode(node.templateNodeId) }}</span>
                    <span v-if="node.isEntry" class="workflow-node-entry">{{ t('filePreview.workflowEntryBadge') }}</span>
                    <span
                      v-if="isNodeJudging(node.key, node.status)"
                      class="workflow-node-judging"
                      role="status"
                      :title="t('filePreview.workflowStatusJudging')"
                    >
                      <span class="workflow-dot-matrix" aria-hidden="true">
                        <span /><span /><span /><span />
                      </span>
                      <span class="workflow-node-judging-label">{{ t('filePreview.workflowStatusJudging') }}</span>
                    </span>
                    <span v-else-if="node.status" class="workflow-node-dot" aria-hidden="true" />
                  </span>
                  <span class="workflow-node-agent">
                    <WorkflowAgentAvatar
                      v-if="node.agentName"
                      :name="node.agentName"
                      :avatar="agentAvatarOf(node.agentName)"
                    />
                    <span class="workflow-agent-name">{{ node.agentName || t('filePreview.workflowAgentUnset') }}</span>
                  </span>
                </header>
                <div class="workflow-node-body">
                  <p class="workflow-node-title">{{ node.title }}</p>
                  <p class="workflow-node-task">{{ node.task || t('filePreview.workflowNodeTaskPlaceholder') }}</p>
                </div>
              </article>
            </div>
          </div>

          <div class="workflow-canvas-controls">
            <button
              type="button"
              class="workflow-canvas-control"
              :aria-label="t('filePreview.workflowZoomOut')"
              :title="t('filePreview.workflowZoomOut')"
              @click="zoomOut"
            >
              <HugeiconsIcon :icon="(ZoomOutAreaIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
            </button>
            <span class="workflow-canvas-zoom">{{ zoomLabel }}</span>
            <button
              type="button"
              class="workflow-canvas-control"
              :aria-label="t('filePreview.workflowZoomIn')"
              :title="t('filePreview.workflowZoomIn')"
              @click="zoomIn"
            >
              <HugeiconsIcon :icon="(ZoomInAreaIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
            </button>
            <span class="workflow-canvas-control-divider" aria-hidden="true" />
            <button
              type="button"
              class="workflow-canvas-control"
              :aria-label="t('filePreview.workflowFitCanvas')"
              :title="t('filePreview.workflowFitCanvas')"
              @click="fitCanvas"
            >
              <HugeiconsIcon :icon="(FitToScreenIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
            </button>
            <button
              v-if="mode === 'edit'"
              type="button"
              class="workflow-canvas-control"
              :aria-label="t('filePreview.workflowAutoLayout')"
              :title="t('filePreview.workflowAutoLayout')"
              @click="autoLayout"
            >
              <HugeiconsIcon :icon="(LayoutGridIcon as IconArray)" :size="16" :stroke-width="1.8" aria-hidden="true" />
            </button>
          </div>
        </template>
      </section>

      <aside
        v-if="detailOpen"
        class="workflow-detail"
        :class="{
          'is-run-inspector': mode === 'run',
          'is-focused': mode === 'run' && inspectorFocused,
          'is-resizing': inspectorResizing,
        }"
        :style="inspectorStyle"
        :aria-label="t('filePreview.workflowNodeDetail')"
      >
        <div
          v-if="mode === 'run' && !inspectorFocused"
          class="workflow-inspector-resizer"
          role="separator"
          aria-orientation="vertical"
          :aria-label="t('filePreview.workflowInspectorResizeAria')"
          @mousedown="startInspectorResize"
          @dblclick="resetInspectorWidth"
        />
        <template v-if="mode === 'edit'">
          <header class="workflow-detail-head">
            <h2 class="workflow-detail-heading">{{ t('filePreview.workflowNodeDetail') }}</h2>
          </header>

          <div class="workflow-detail-body">
            <template v-if="selectedDraftNode" :key="selectedDraftNode.id">
              <div class="workflow-field">
                <span>{{ t('filePreview.workflowNodeName') }}</span>
                <LxInput v-model="selectedTitle" :placeholder="t('filePreview.workflowNodeName')" />
              </div>
              <div class="workflow-field">
                <span>{{ t('filePreview.workflowAgent') }}</span>
                <LxSelect
                  v-model="selectedAgentValue"
                  variant="popup"
                  :options="agentOptions"
                  :label="t('filePreview.workflowAgent')"
                  :placeholder="t('filePreview.workflowAgentUnset')"
                  trigger-class="workflow-select-trigger"
                >
                  <template #trigger="{ label }">
                    <WorkflowAgentAvatar v-if="selectedAgent" :name="selectedAgent.name" :avatar="selectedAgent.avatar" />
                    <span class="workflow-agent-trigger-label">{{ label }}</span>
                    <HugeiconsIcon :icon="(ArrowDown01Icon as IconArray)" :size="12" :stroke-width="2.2" class="workflow-agent-trigger-caret" aria-hidden="true" />
                  </template>
                </LxSelect>
              </div>
              <div class="workflow-field">
                <span>{{ t('filePreview.workflowNodeTask') }}</span>
                <LxInput
                  v-model="selectedTask"
                  multiline
                  rows="4"
                  class="resize-y"
                  :placeholder="t('filePreview.workflowNodeTaskPlaceholder')"
                />
              </div>
              <div class="workflow-field">
                <span>{{ t('filePreview.workflowNodeAcceptanceCriteria') }}</span>
                <LxInput
                  v-model="selectedAcceptanceCriteria"
                  multiline
                  rows="2"
                  class="resize-y"
                  :placeholder="t('filePreview.workflowNodeAcceptanceCriteriaPlaceholder')"
                />
              </div>
              <div class="workflow-branch-fields">
                <label class="workflow-field">
                  <span class="is-strong">{{ t('filePreview.workflowSuccessorSuccess') }}</span>
                  <LxSelect
                    v-model="selectedSuccessorSuccess"
                    variant="popup"
                    :options="successorOptions"
                    :label="t('filePreview.workflowSuccessorSuccess')"
                    :placeholder="t('filePreview.workflowSuccessorNone')"
                    trigger-class="workflow-select-trigger"
                  />
                </label>
                <label class="workflow-field">
                  <span class="is-strong">{{ t('filePreview.workflowSuccessorFail') }}</span>
                  <LxSelect
                    v-model="selectedSuccessorFail"
                    variant="popup"
                    :options="successorOptions"
                    :label="t('filePreview.workflowSuccessorFail')"
                    :placeholder="t('filePreview.workflowSuccessorNone')"
                    trigger-class="workflow-select-trigger"
                  />
                </label>
              </div>
            </template>
            <p v-else class="workflow-placeholder">{{ t('filePreview.workflowDetailEmpty') }}</p>
          </div>

          <footer v-if="selectedDraftNode" class="workflow-detail-foot">
            <button
              type="button"
              class="workflow-action"
              :disabled="entryNodeId === selectedDraftNode.id"
              @click="setEntry(selectedDraftNode.id)"
            >{{ t('filePreview.workflowSetEntry') }}</button>
            <button type="button" class="workflow-action is-danger" @click="removeNode(selectedDraftNode.id)">
              {{ t('filePreview.workflowDeleteNode') }}
            </button>
          </footer>
        </template>

        <WorkflowNodeInspector
          v-else
          :nodeRun="selectedNodeRun"
          :nodeCode="selectedNodeRun ? nodeCode(selectedNodeRun.templateNodeId) : ''"
          :judgeRecords="selectedNodeJudgeRecords"
          :isJudging="selectedNodeRun ? isNodeJudging(selectedNodeRun.id, selectedNodeRun.status) : false"
          :awaitingDecision="Boolean(selectedNodeRun && awaitingDecision && selectedNodeRun.id === awaitingDecision.id)"
          :deciding="deciding"
          :transcript="nodeProcess"
          :streamHealthState="props.stream?.healthState.value"
          :isDark="isDark"
          :focused="inspectorFocused"
          @collapse="toggleDetailOpen"
          @toggleFocus="inspectorFocused = !inspectorFocused"
          @decide="decideJudgeFault"
          @reconnect="props.stream?.reconnect()"
        />
      </aside>
    </div>

    <WorkflowRequirementDialog
      :open="requirementDialogOpen"
      :workflowId="props.workflowId"
      :draft="requirementDraft"
      :busy="running"
      @submit="submitRequirement"
      @close="closeRequirementDialog"
    />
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
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-md, 12px);
  /* 详情侧栏在窄面板里改为下置：按组件自身宽度判断，不跟窗口宽度走 */
  container-name: workflow-view;
  container-type: inline-size;
}

.workflow-toolbar {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
}

.workflow-toolbar-left {
  display: flex;
  flex: 1 1 180px;
  align-items: center;
  min-width: 0;
}

.workflow-tab-pill {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  max-width: 100%;
  min-width: 0;
  padding: 4px 12px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-tab-icon {
  flex: none;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-title-input {
  flex: 1 1 auto;
  min-width: 110px;
  max-width: 220px;
  padding: 0;
  font-size: var(--lx-font-size-xl, 14px);
  font-weight: 600;
  line-height: 20px;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-run-summary {
  display: flex;
  flex: 1 1 180px;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.workflow-run-name {
  max-width: 200px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-xl, 14px);
  font-weight: 600;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-run-status {
  display: inline-flex;
  flex: none;
  align-items: center;
  padding: 1px 6px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-bg, var(--lx-surface));
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 600;
  line-height: 14px;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-run-metric {
  font-size: var(--lx-font-size-sm, 11px);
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
  gap: 8px;
}

.workflow-toolbar-divider {
  width: 1px;
  height: 20px;
  margin: 0 4px;
  background: var(--file-line, var(--lx-border-subtle));
}

.workflow-action {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 4px 12px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 8px;
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
  font-family: inherit;
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
  line-height: 18px;
  cursor: pointer;
  transition: background-color 100ms ease-out, border-color 100ms ease-out, color 100ms ease-out;
}

.workflow-action:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-action:focus-visible {
  outline: 2px solid var(--file-focus, var(--lx-border-focus));
  outline-offset: 1px;
}

.workflow-action:disabled {
  opacity: 0.45;
  cursor: default;
}

.workflow-action[aria-pressed='true'] {
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-action.is-icon {
  width: 28px;
  height: 28px;
  padding: 0;
  border-color: transparent;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-action.is-icon:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-action.is-tile {
  width: 32px;
  height: 32px;
  border-color: var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-action.is-tile:hover:not(:disabled) {
  background: var(--file-tab, var(--lx-surface-sunken));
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
  border-color: var(--lx-danger-border, color-mix(in srgb, var(--lx-danger) 40%, transparent));
}

.workflow-action.is-danger:hover:not(:disabled) {
  background: var(--lx-danger-soft);
  color: var(--lx-danger-hover);
}

.workflow-error {
  flex: none;
  margin: 0;
  padding: 6px 16px;
  font-size: var(--lx-font-size-sm, 11px);
  color: var(--lx-danger);
  background: var(--lx-danger-soft);
}

.workflow-body {
  display: flex;
  flex: 1 1 0%;
  min-height: 0;
  min-width: 0;
}

.workflow-canvas-wrap {
  position: relative;
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  min-width: 0;
  min-height: 0;
  overflow: hidden;
  background: var(--lx-canvas-subtle, var(--file-bg));
}

.workflow-canvas-viewport {
  position: relative;
  flex: 1 1 0%;
  min-height: 0;
  overflow: hidden;
  touch-action: none;
  cursor: grab;
  background-image: radial-gradient(var(--lx-border-strong, var(--file-line)) var(--wf-dot, 1.1px), transparent var(--wf-dot, 1.1px));
  background-repeat: repeat;
}

.workflow-canvas-viewport:active {
  cursor: grabbing;
}

.workflow-canvas {
  position: absolute;
  top: 0;
  left: 0;
  transform-origin: 0 0;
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
  stroke-width: 2;
  stroke-linejoin: round;
  transition: opacity 160ms ease, stroke-width 160ms ease;
}

.workflow-edge.is-success {
  stroke: var(--lx-success);
}

.workflow-edge.is-fail {
  stroke: var(--lx-danger);
  stroke-dasharray: 5 4;
}

.workflow-edge.is-active {
  stroke-width: 2.4;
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

.workflow-canvas-controls {
  position: absolute;
  bottom: 16px;
  left: 16px;
  z-index: 8;
  display: flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: var(--lx-radius-md, 12px);
  background: var(--file-bg, var(--lx-surface));
  box-shadow: var(--lx-shadow-1);
}

.workflow-canvas-control {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--file-muted, var(--lx-text-muted));
  cursor: pointer;
  transition: background-color 100ms ease-out, color 100ms ease-out;
}

.workflow-canvas-control:hover {
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-canvas-control:focus-visible {
  outline: 2px solid var(--file-focus, var(--lx-border-focus));
  outline-offset: -2px;
}

.workflow-canvas-zoom {
  min-width: 40px;
  padding: 0 4px;
  text-align: center;
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-sm, 11px);
  font-weight: 500;
  font-variant-numeric: tabular-nums;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-canvas-control-divider {
  width: 1px;
  height: 16px;
  margin: 0 2px;
  background: var(--file-line, var(--lx-border-subtle));
}

.workflow-node {
  position: absolute;
  display: flex;
  flex-direction: column;
  box-sizing: border-box;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: var(--lx-radius-md, 12px);
  background: var(--file-bg, var(--lx-surface));
  color: inherit;
  cursor: pointer;
  user-select: none;
  box-shadow: var(--lx-shadow-1);
  transition: border-color 140ms ease, box-shadow 140ms ease;
}

.workflow-node.is-edit {
  cursor: grab;
  touch-action: none;
}

.workflow-node:hover {
  border-color: color-mix(in srgb, var(--file-ink, var(--lx-text-primary)) 55%, var(--file-line, var(--lx-border-subtle)));
}

/* 待启动：还没跑过，按中性虚线框区分于「在跑」。 */
.workflow-node.is-prepared {
  border-style: dashed;
}

.workflow-node.is-selected {
  border-color: var(--file-ink, var(--lx-accent));
  box-shadow: 0 0 0 1px var(--file-ink, var(--lx-accent)), var(--lx-shadow-2);
  z-index: 6;
}

.workflow-node.is-drop-target {
  border-color: var(--lx-success);
  box-shadow: 0 0 0 3px var(--lx-success-soft);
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

/* 端口：左入，右出分成功 / 失败两条；纵坐标跟着 workflowGraphLayout 的像素常量走。 */
.workflow-port {
  position: absolute;
  box-sizing: border-box;
  width: 10px;
  height: 10px;
  border: 2px solid var(--file-muted, var(--lx-text-muted));
  border-radius: var(--lx-radius-full);
  background: var(--file-bg, var(--lx-surface));
  transform: translate(-50%, -50%);
  pointer-events: none;
  transition: transform 120ms ease, background-color 120ms ease;
  z-index: 4;
}

.workflow-port-in {
  left: 0;
  top: var(--wf-port-in, 60px);
}

.workflow-port-out {
  left: 100%;
}

.workflow-port-success {
  top: var(--wf-port-success, 48px);
  border-color: var(--lx-success);
}

.workflow-port-failure {
  top: var(--wf-port-fail, 88px);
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

/* 本次运行冻结的需求：只读展示，启动后没有修改入口。 */
.workflow-requirement {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 10px;
  padding: 8px 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  font-size: var(--lx-font-size-xs, 11px);
}

.workflow-requirement-title {
  flex: none;
  padding: 1px 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 999px;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-requirement-goal {
  flex: 1 1 200px;
  min-width: 0;
  margin: 0;
  color: var(--file-ink, var(--lx-text-primary));
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.workflow-requirement-details {
  display: flex;
  flex: 1 1 100%;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin: 0;
}

.workflow-requirement-item {
  display: flex;
  gap: 4px;
  min-width: 0;
}

.workflow-requirement-item dt {
  flex: none;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-requirement-item dd {
  margin: 0;
  color: var(--file-ink, var(--lx-text-primary));
  white-space: pre-line;
  overflow-wrap: anywhere;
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
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
  padding: 6px 12px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: calc(var(--lx-radius-md, 12px) - 1px) calc(var(--lx-radius-md, 12px) - 1px) 0 0;
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-node-head-left {
  display: flex;
  flex: none;
  align-items: center;
  gap: 5px;
}

.workflow-node-code {
  font-family: var(--font-lx-code, ui-monospace, SFMono-Regular, Menlo, monospace);
  font-size: var(--lx-font-size-xs, 10px);
  font-weight: 500;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-node-entry {
  padding: 1px 6px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-bg, var(--lx-surface));
  font-size: var(--lx-font-size-xs, 10px);
  line-height: 14px;
  color: var(--file-ink, var(--lx-text-primary));
}

/* 模型裁定中的 2×2 点阵：四个点错拍跳动，表示节点在等裁判下一跳。 */
.workflow-node-judging {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}

.workflow-dot-matrix {
  display: grid;
  flex: none;
  grid-template-columns: repeat(2, 3px);
  gap: 3px;
}

.workflow-dot-matrix > span {
  width: 3px;
  height: 3px;
  border-radius: var(--lx-radius-full);
  background: var(--file-ink, var(--lx-text-primary));
  animation: workflow-dot-matrix 1.2s ease-in-out infinite both;
}

.workflow-dot-matrix > span:nth-child(1) {
  animation-delay: 0s;
}

.workflow-dot-matrix > span:nth-child(2) {
  animation-delay: 0.3s;
}

.workflow-dot-matrix > span:nth-child(4) {
  animation-delay: 0.6s;
}

.workflow-dot-matrix > span:nth-child(3) {
  animation-delay: 0.9s;
}

@keyframes workflow-dot-matrix {
  0%,
  22% {
    opacity: 1;
    transform: scale(1.1);
  }
  32%,
  100% {
    opacity: 0.2;
    transform: scale(0.9);
  }
}

.workflow-node-judging-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-sm, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-node-agent {
  display: flex;
  flex: 1 1 auto;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  min-width: 0;
  font-size: var(--lx-font-size-sm, 11px);
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-agent-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.workflow-node-body {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  gap: 6px;
  min-height: 0;
  padding: 8px 12px;
  overflow: hidden;
}

.workflow-node-title {
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-lg, 13px);
  font-weight: 600;
  line-height: 20px;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-node-task {
  margin: 0;
  padding: 3px 8px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: 6px;
  background: var(--file-tab, var(--lx-surface-sunken));
  font-size: var(--lx-font-size-md, 12px);
  line-height: 15px;
  color: var(--file-muted, var(--lx-text-muted));
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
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
  position: relative;
  display: flex;
  flex: none;
  flex-direction: column;
  width: 320px;
  max-width: 55%;
  min-width: 0;
  min-height: 0;
  border-left: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-bg, var(--lx-surface));
  transition: width 180ms cubic-bezier(0.16, 1, 0.3, 1);
}

.workflow-detail.is-run-inspector {
  width: var(--wf-inspector-width, 380px);
  max-width: 62%;
}

.workflow-detail.is-resizing {
  transition: none;
}

.workflow-detail.is-focused {
  width: 100%;
  max-width: none;
  border-left: 0;
}

.workflow-view.is-inspector-focused .workflow-canvas-wrap {
  display: none;
}

.workflow-inspector-resizer {
  position: absolute;
  top: 0;
  bottom: 0;
  left: -4px;
  z-index: 6;
  width: 8px;
  cursor: col-resize;
}

.workflow-inspector-resizer::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: 3px;
  width: 2px;
  background: transparent;
  transition: background-color 140ms ease;
}

.workflow-inspector-resizer:hover::after,
.workflow-detail.is-resizing .workflow-inspector-resizer::after {
  background: var(--file-focus, var(--lx-border-focus));
}

.workflow-detail-head {
  display: flex;
  flex: none;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 8px 10px 16px;
  border-bottom: 1px solid var(--file-line, var(--lx-border-subtle));
}

.workflow-detail-body {
  display: flex;
  flex: 1 1 0%;
  flex-direction: column;
  gap: 16px;
  min-height: 0;
  padding: 16px;
  overflow: auto;
}

.workflow-detail-foot {
  display: flex;
  flex: none;
  gap: 8px;
  padding: 16px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-detail-foot > .workflow-action {
  flex: 1 1 0%;
  padding: 8px 12px;
}

/* 编辑态侧栏表单 */

.workflow-detail-heading {
  margin: 0;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-2xl, 16px);
  font-weight: 700;
  line-height: 22px;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.workflow-field > span {
  font-size: var(--lx-font-size-sm, 11px);
  line-height: 14px;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-field > span.is-strong {
  font-weight: 600;
  color: var(--file-ink, var(--lx-text-primary));
}

.workflow-branch-fields {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--file-line, var(--lx-border-subtle));
}

/* 下拉触发按钮由 LxSelect 自己渲染，这里只能穿透 scoped 边界改外观 */
.workflow-detail-body :deep(.workflow-select-trigger) {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--file-line, var(--lx-border-subtle));
  border-radius: var(--lx-radius-sm, 8px);
  background: var(--file-tab, var(--lx-surface-sunken));
  color: var(--file-ink, var(--lx-text-primary));
  font-size: var(--lx-font-size-md, 12px);
  text-align: left;
}

.workflow-detail-body :deep(.workflow-select-trigger:hover),
.workflow-detail-body :deep(.workflow-select-trigger[aria-expanded='true']) {
  border-color: var(--file-focus, var(--lx-border-focus));
  background: var(--file-tab, var(--lx-surface-sunken));
}

.workflow-agent-trigger-label {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  text-align: left;
}

.workflow-agent-trigger-caret {
  flex: none;
  color: var(--file-muted, var(--lx-text-muted));
}

.workflow-run-status.is-succeeded {
  color: var(--lx-success);
}

.workflow-run-status.is-failed {
  color: var(--lx-danger);
}

.workflow-run-status.is-suspended {
  color: var(--lx-warning);
}

.workflow-run-status.is-interrupted {
  color: var(--lx-danger);
}

.workflow-run-status.is-running {
  color: var(--file-ink, var(--lx-text-primary));
}

@media (prefers-reduced-motion: reduce) {
  .workflow-edge.is-active,
  .workflow-node.is-running,
  .workflow-node-sweep::after,
  .workflow-node-dot,
  .workflow-dot-matrix > span {
    animation: none;
  }

  .workflow-detail {
    transition: none;
  }
}

/*
 * 基于容器自身宽度的三档自适应：
 * - >= 860px：左右分栏（运行态可拖宽至 62%）
 * - 560px–859px：340px 侧栏 + 可切全宽专注
 * - < 560px：上下分栏（专注态检查器占满 100%）
 */
@container workflow-view (max-width: 859px) and (min-width: 560px) {
  .workflow-detail.is-run-inspector:not(.is-focused) {
    width: 340px;
  }
}

@container workflow-view (max-width: 559px) {
  .workflow-body {
    flex-direction: column;
  }

  .workflow-detail {
    width: 100%;
    max-width: none;
    max-height: 46%;
    border-left: 0;
    border-top: 1px solid var(--file-line, var(--lx-border-subtle));
  }

  .workflow-detail.is-run-inspector {
    width: 100%;
    max-width: none;
    height: 58%;
    max-height: 58%;
  }

  .workflow-detail.is-run-inspector.is-focused {
    height: 100%;
    max-height: none;
    border-top: 0;
  }

  .workflow-inspector-resizer {
    display: none;
  }
}
</style>
