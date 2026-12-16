<script setup lang="ts">
import {computed, defineAsyncComponent, nextTick, onBeforeUnmount, ref, watch} from 'vue';
import type {CSSProperties} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import type {
  PreviewPanelActions,
  PreviewPanelContentOwner,
  PreviewPanelFileActionsOwner,
  PreviewPanelOverlayOwner,
  PreviewPanelTabIconOwner,
  PreviewPanelTopbarOwner,
} from '../../extensions';
import type {FilePreviewOpenRequest, FilePreviewReviewFile, FilePreviewTab} from '../../types/filePreview';
import type {ChatSession} from '../../types/chat';
import type {StreamHealthState} from '../../views/chat/sessionEventStream';
import type {BackgroundTasksState} from '../../views/chat/useBackgroundTasks';
import type {
  PlanPreviewTab,
  PreviewTabKind,
  TaskPreviewTab,
  UnifiedPreviewTab,
  WorkflowPreviewTab,
} from '../../types/previewPanel';
import type {WorkflowJudgeRecordsByRun} from '../../types/workflowEvent';
import {useCopyFeedback} from '../../composables/useCopyFeedback';
import {askAi} from '../../composables/useAskAi';
import {useSidePanelWidthGuard} from '../../composables/useSidePanelWidthGuard';
import {resolveBackendOrigin} from '../../utils/apiConfig';
import {authFetch} from '../../utils/apiToken';
import {mergeFullFileDiff, type MergedDiffLine} from '../../utils/fileDiff';
import {buildNearbyContext} from '../../utils/codeContext';
import type {FileDiffContext, FileDiffView} from '../../utils/filePreviewDiffView';
import {
  canUseDiffView,
  isLatestChangeOfCurrentRecord,
  resolveDiffEndpoint
} from '../../utils/filePreviewDiffView';
import {isMarkdownFile} from '../../utils/filePreviewMarkdown';
import {escapeCodeHtml, highlightCodeLines, resolveCodeLang} from '../../utils/codeHighlight';
import {t} from '../../i18n';
import ProjectPagePreview from './ProjectPagePreview.vue';
import PreviewTabContextMenu from './PreviewTabContextMenu.vue';
import PlanPreviewView from './PlanPreviewView.vue';
import NewPreviewTabView from './NewPreviewTabView.vue';
import BackgroundTaskOutputView from './BackgroundTaskOutputView.vue';
import WorkflowCanvasView from './WorkflowCanvasView.vue';
import WorkspaceFileTree from './WorkspaceFileTree.vue';
import MarkdownRenderer from './MarkdownRenderer.vue';
import LxSkeleton from '../common/LxSkeleton.vue';
import LxSelect from '../common/LxSelect.vue';
import type {SelectOption} from '../../types/ui';
import CodeLineMenu from './CodeLineMenu.vue';
import type {LineCommentDraft, LineCommentRange, LineReviewSessionOption} from '../../types/lineReview';
import {submitLineReview} from '../../services/lineReview';
import {toast} from '../../composables/useToast';

/**
 * 预览面板外壳：统一胶囊 Tab 栏（文件 / 页面 / 设计原型 / 实现计划 / 新标签页）、拖拽调宽、最大化。
 */
const props = withDefaults(defineProps<{
  tabs: FilePreviewTab[];
  activeId: string;
  isDark: boolean;
  /** 统一标签列表；缺省时由文件标签自动合成（兼容独立挂载测试）。 */
  unifiedTabs?: UnifiedPreviewTab[];
  /** 当前激活的统一标签键（`<kind>:<targetId>`）。 */
  activeTabKey?: string;
  /** 已打开的实现计划标签列表（支持多开）。 */
  planTabs?: PlanPreviewTab[];
  /** 已打开的后台任务输出标签列表（同一任务永远只有一张）。 */
  taskTabs?: TaskPreviewTab[];
  /** 已打开的工作流标签列表（同一模板永远只有一张）。 */
  workflowTabs?: WorkflowPreviewTab[];
  /** 运行态对账信号：工作流事件 / 断线重连时自增，画布据此重拉快照。 */
  workflowRevision?: number;
  /** 工作流只读裁判实时轨迹。 */
  workflowJudgeRecords?: WorkflowJudgeRecordsByRun;
  /** 后台任务数据源：任务输出标签直接读它（快照 + 增量），面板不再自己发请求。 */
  taskFeed?: BackgroundTasksState;
  /** 当前会话 ID，供设计画布落盘与监听工作区原型文件。 */
  sessionId?: string | number | null;
  /** 按需为设计画布创建持久化会话。 */
  ensureSession?: (titleSeed?: string) => Promise<string | null | undefined>;
  /** 按需为工作流运行取/建会话（不要求绑定工作空间，与设计画布的口径不同）。 */
  ensureWorkflowSession?: () => Promise<string | null | undefined>;
  visible?: boolean;
  /** 首次打开时是否默认完全展开（最大化）。 */
  defaultMaximized?: boolean;
  /** 右侧工作区目录树是否展开（状态由宿主持有，面板只渲染）。 */
  treeVisible?: boolean;
  /** 行评论送审可选的会话（侧栏列表投影）：默认当前会话，用户可改投别的会话。 */
  sessionOptions?: LineReviewSessionOption[];
  /** 当前活跃根会话（供工作流内联节点检查器同步子会话轨迹） */
  currentSession?: ChatSession | null;
  /** 全局事件流健康态 */
  streamHealthState?: StreamHealthState;
}>(), {
  unifiedTabs: undefined,
  activeTabKey: undefined,
  planTabs: () => [],
  taskTabs: () => [],
  workflowTabs: () => [],
  workflowRevision: 0,
  workflowJudgeRecords: undefined,
  taskFeed: undefined,
  sessionId: undefined,
  ensureSession: undefined,
  ensureWorkflowSession: undefined,
  visible: true,
  defaultMaximized: false,
  treeVisible: false,
  sessionOptions: () => [],
  currentSession: null,
  streamHealthState: undefined,
});
const emit = defineEmits<{
  (e: 'activate', id: string): void;
  (e: 'closeTab', id: string): void;
  (e: 'activateTab', key: string): void;
  (e: 'closeUnifiedTab', tab: UnifiedPreviewTab): void;
  (e: 'createNewTab'): void;
  (e: 'newTabAction', payload: { type: 'url' | 'page' | 'design' | 'files'; tabId: string; url?: string }): void;
  (e: 'toggleTree'): void;
  (e: 'close'): void;
  (e: 'refresh', tab: FilePreviewTab): void;
  /** 点同轮 review 列表的某一行：换到那个文件的本次改动，由宿主重新走一遍打开入口。 */
  (e: 'openEdit', request: FilePreviewOpenRequest): void;
  (e: 'open'): void;
  (e: 'reveal'): void;
  (e: 'sendToChat', payload: { prompt: string; files?: File[]; autoSend?: boolean }): void;
  (e: 'lineReviewAccepted', sessionId: string | number): void;
  /** 最大化遮盖（含进出过渡）状态变化：供宿主在左侧对话列被压到 0px 前锁定其画布宽度。 */
  (e: 'coverChange', covering: boolean): void;
  /** 工作流模板保存后标题变了：宿主据此刷新标签条与临时 id。 */
  (e: 'workflowTitleChange', payload: {id: string; title: string}): void;
  /** 新建的工作流模板已落库：宿主把「新建」标签换成真实模板 id。 */
  (e: 'workflowCreated', payload: {id: string; title: string}): void;
  /** 工作流模板已删除：宿主关掉这张标签。 */
  (e: 'workflowDeleted', id: string): void;
  /** 断线后请求宿主重连事件流。 */
  (e: 'reconnectStream'): void;
}>();

const effectiveTabs = computed<UnifiedPreviewTab[]>(() => {
  if (props.unifiedTabs) return props.unifiedTabs;
  return props.tabs.map(tab => ({
    key: `file:${tab.id}`,
    kind: 'file' as PreviewTabKind,
    targetId: tab.id,
    title: tab.name,
  }));
});

const effectiveActiveKey = computed<string>(() => {
  if (props.activeTabKey !== undefined && props.activeTabKey !== '') {
    return props.activeTabKey;
  }
  if (props.activeId) return `file:${props.activeId}`;
  return effectiveTabs.value[0]?.key ?? '';
});

const activeUnifiedTab = computed<UnifiedPreviewTab | undefined>(() =>
  effectiveTabs.value.find(tab => tab.key === effectiveActiveKey.value)
);
const activeKind = computed<PreviewTabKind>(() => activeUnifiedTab.value?.kind ?? 'new');
const activeTargetId = computed<string>(() => activeUnifiedTab.value?.targetId ?? '');
const isFileMode = computed<boolean>(() => activeKind.value === 'file');
const isPageMode = computed<boolean>(() => activeKind.value === 'page');
const isPlanMode = computed<boolean>(() => activeKind.value === 'plan');
const isTaskMode = computed<boolean>(() => activeKind.value === 'task');
const isWorkflowMode = computed<boolean>(() => activeKind.value === 'workflow');
const isNewMode = computed<boolean>(() => activeKind.value === 'new' || effectiveTabs.value.length === 0);
const isPluginMode = computed<boolean>(() => activeKind.value === 'plugin');

/**
 * 目录树对每个模式都可用。
 *
 * <p>页面预览的原生视图按自身元素矩形定位（`ProjectPagePreview` 对 `frameArea` 挂了
 * ResizeObserver），内容列变窄它会跟着缩，不会压在树上；设计原型与计划书本来就是 DOM。</p>
 */
const showTree = computed<boolean>(() => props.treeVisible);

const activeFileIdResolved = computed<string>(() =>
  isFileMode.value ? activeTargetId.value : props.activeId
);
const active = computed(() => props.tabs.find(tab => tab.id === activeFileIdResolved.value));
/** 文本结果：源码 / 差异 / Markdown 三档都要求它，图片标签下为 undefined。 */
const activeText = computed(() => {
  const data = active.value?.data;
  return data?.kind === 'text' ? data : undefined;
});
/** 图片结果：面板只负责把它交给 `<img>`，不参与行定位、差异与着色。 */
const activeImage = computed(() => {
  const data = active.value?.data;
  return data?.kind === 'image' ? data : undefined;
});
/** 图片解码失败（扩展名是图、内容不是图）：给一次明确说法，别留一片空白。 */
const imageUnreadable = ref(false);

/* ---------------- 图片缩放 ---------------- */

/** 图片舞台：缩放要把滚动量按视口中心回填，所以必须拿到真实元素。 */
const imageStage = ref<HTMLElement | null>(null);
/** 图片原始像素宽度：读不到时按 1 算，缩放只影响显示宽度。 */
const imageNaturalWidth = ref(0);
/** `true` 表示「适应窗口」，此时按容器约束显示；滚动、缩放都会切到像素宽模式。 */
const imageFit = ref(true);
const imageZoom = ref(1);
const IMAGE_MIN_ZOOM = 0.1;
const IMAGE_MAX_ZOOM = 8;

const resetImageZoom = (): void => {
  imageFit.value = true;
  imageZoom.value = 1;
};

/**
 * 缩放锚点：视口中心正压着图片的哪个相对位置（0~1）。
 * 从「适应窗口」进来时锚点天然是 0.5（整图居中），像素档里则按当前滚动量换算。
 */
const zoomAnchor = (): { x: number; y: number } => {
  const stage = imageStage.value;
  if (!stage || imageFit.value) return { x: 0.5, y: 0.5 };
  return {
    x: (stage.scrollLeft + stage.clientWidth / 2) / stage.scrollWidth,
    y: (stage.scrollTop + stage.clientHeight / 2) / stage.scrollHeight,
  };
};

/**
 * 缩到/放到指定倍数：越界一律夹住，别让用户滚出 0.0001 倍那种没法收拾的状态。
 * 缩放后把锚点比例还原成滚动量 —— 否则图片永远从左上角往外长，看着像「在角落放大」。
 */
const applyImageZoom = (next: number): void => {
  const anchor = zoomAnchor();
  imageZoom.value = Math.min(IMAGE_MAX_ZOOM, Math.max(IMAGE_MIN_ZOOM, next));
  imageFit.value = false;
  void nextTick(() => {
    const stage = imageStage.value;
    if (!stage) return;
    stage.scrollLeft = anchor.x * stage.scrollWidth - stage.clientWidth / 2;
    stage.scrollTop = anchor.y * stage.scrollHeight - stage.clientHeight / 2;
  });
};

const zoomImageBy = (factor: number): void => applyImageZoom(imageZoom.value * factor);

/** Ctrl/⌘ + 滚轮才缩放：普通滚轮留给滚动条，否则大图根本滚不动。 */
const handleImageWheel = (event: WheelEvent): void => {
  if (!event.ctrlKey && !event.metaKey) return;
  event.preventDefault();
  zoomImageBy(event.deltaY < 0 ? 1.15 : 1 / 1.15);
};

const imageStyle = computed<CSSProperties>(() => {
  if (imageFit.value) return {};
  return {
    width: `${Math.max(1, Math.round((imageNaturalWidth.value || 1) * imageZoom.value))}px`,
    height: 'auto',
    maxWidth: 'none',
    maxHeight: 'none',
  };
});

const imageZoomLabel = computed<string>(() =>
  imageFit.value ? t('filePreview.zoomFit') : `${Math.round(imageZoom.value * 100)}%`);

watch(activeImage, () => {
  imageUnreadable.value = false;
  imageNaturalWidth.value = 0;
  resetImageZoom();
});
const activePlanTab = computed<PlanPreviewTab | undefined>(() =>
  isPlanMode.value ? props.planTabs.find(tab => tab.id === activeTargetId.value) : undefined
);
const activeTaskTab = computed<TaskPreviewTab | undefined>(() =>
  isTaskMode.value ? props.taskTabs.find(tab => tab.id === activeTargetId.value) : undefined
);
const activeWorkflowTab = computed<WorkflowPreviewTab | undefined>(() =>
  isWorkflowMode.value ? props.workflowTabs.find(tab => tab.id === activeTargetId.value) : undefined
);

const panelTitle = computed(() => {
  if (isPlanMode.value) return t('chat.plan.implementPlanTab');
  if (isTaskMode.value) return activeTaskTab.value?.title ?? t('chat.backgroundTasks.output');
  if (isWorkflowMode.value) return activeWorkflowTab.value?.title ?? t('filePreview.workflowTabTitle');
  if (isPageMode.value) return t('projectPagePreview.title');
  if (isPluginMode.value) return activeUnifiedTab.value?.title ?? t('filePreview.title');
  return t('filePreview.title');
});

const selectUnifiedTab = (tab: UnifiedPreviewTab): void => {
  emit('activateTab', tab.key);
  if (tab.kind === 'file' && !props.unifiedTabs) {
    emit('activate', tab.targetId);
  }
};

const closeUnifiedTab = (tab: UnifiedPreviewTab): void => {
  emit('closeUnifiedTab', tab);
  if (tab.kind === 'file' && !props.unifiedTabs) {
    emit('closeTab', tab.targetId);
  }
};

const CodePreview = defineAsyncComponent(() => import('../common/CodePreview.vue'));
const maximized = ref(Boolean(props.defaultMaximized));
const panelWidth = ref(540);
const resizing = ref(false);
/** 面板自身最小宽度：拖到再窄，代码区就没法读了。 */
const MIN_PANEL_WIDTH = 320;
const { copy, isCopied } = useCopyFeedback();
let dragStart: { x: number; width: number } | undefined;

/** 面板根元素：宽度守卫要拿它的父元素（弹性行）实测宽度。 */
const shellRef = ref<HTMLElement | null>(null);
const unifiedTabsScrollRef = ref<HTMLElement | null>(null);
const { clampWidth } = useSidePanelWidthGuard(shellRef, panelWidth, MIN_PANEL_WIDTH);

const scrollActiveTabIntoView = (): void => {
  const container = unifiedTabsScrollRef.value;
  if (!container || !effectiveActiveKey.value) return;
  const tabBox = container.querySelector<HTMLElement>('.unified-tab.is-active');
  if (!tabBox) return;
  const tabRect = tabBox.getBoundingClientRect();
  const barRect = container.getBoundingClientRect();
  if (tabRect.left < barRect.left) {
    container.scrollLeft -= barRect.left - tabRect.left;
  } else if (tabRect.right > barRect.right) {
    container.scrollLeft += tabRect.right - barRect.right;
  }
};

watch([effectiveActiveKey, panelWidth, maximized], () => {
  void nextTick(scrollActiveTabIntoView);
});

const moveResize = (event: PointerEvent) => {
  if (!dragStart) return;
  panelWidth.value = clampWidth(dragStart.width + dragStart.x - event.clientX);
};
const stopResize = () => {
  dragStart = undefined;
  resizing.value = false;
  window.removeEventListener('pointermove', moveResize);
  window.removeEventListener('pointerup', stopResize);
  window.removeEventListener('pointercancel', stopResize);
};
const startResize = (event: PointerEvent) => {
  if (event.button !== 0) return;
  event.preventDefault();
  resizing.value = true;
  dragStart = { x: event.clientX, width: panelWidth.value };
  window.addEventListener('pointermove', moveResize);
  window.addEventListener('pointerup', stopResize);
  window.addEventListener('pointercancel', stopResize);
};
onBeforeUnmount(stopResize);

/* ============================ 展开 / 收起动画 ============================ */

/**
 * 宽度过渡时长：与下面 `.file-preview-panel` 的 CSS 同源，改一处必须改另一处。
 *
 * <p>为什么动画落在**外壳宽度**上：面板是聊天列的弹性兄弟，只有让布局宽度变化，
 * 左边对话区才会跟着让位；`transform` 那条路只会让面板"浮"在对话上面，右侧不会让出空间。</p>
 */
const SLIDE_MS = 240;

/** 真正喂给 CSS 的展开态：先以 0 宽度挂载、下一帧再展开，否则首次挂载没有起点可插值。 */
const slidOpen = ref(false);
/** 滑动进行中：原生网页视图浮在 DOM 之上、不参与过渡，这段时间必须停更，滑完再对位。 */
const isSliding = ref(false);
/** 最大化目标宽度（实测父容器）：px 与 % 之间不能插值，动画必须同一单位。 */
const maximizedWidth = ref(0);
/** 滑动期间锁定的画布宽度：内容只在滑完时重排一次，不在过渡的每一帧重排。 */
const canvasLock = ref(0);
let slideTimer = 0;
let hostObserver: ResizeObserver | undefined;
let coveringChat = false;

/**
 * 是否正在最大化遮盖（或进出最大化过渡）左侧对话列。
 * 置位：进入最大化（首次展开或分屏切最大化）且外壳尚未挤压对话列之前；
 * 清除：离开最大化（收起或还原）的过渡在 finishSlide 落定后，以及组件卸载时（slideTimer 兜底 320ms 必清）。
 */
const setCoveringChat = (next: boolean): void => {
  if (coveringChat === next) return;
  coveringChat = next;
  emit('coverChange', next);
};

const hostWidth = (): number => Math.round(shellRef.value?.parentElement?.getBoundingClientRect().width ?? 0);

/** 外壳目标宽度（px）：收起为 0，最大化取容器实测宽度，否则取用户拖出来的宽度。 */
const targetWidth = computed<number>(() => (slidOpen.value ? (maximized.value ? maximizedWidth.value : panelWidth.value) : 0));

/** 面板"自然宽度"：不展开时也按它排版，这样展开的起点没有额外重排。 */
const settledWidth = computed<number>(() => (maximized.value && maximizedWidth.value ? maximizedWidth.value : panelWidth.value));

/**
 * 画布宽度：内容按这个宽度排版，超出的部分由外壳 `overflow: hidden` 裁掉。
 *
 * <p>取三者的最大值：目标宽度、滑动期间锁定的宽度、自然宽度。锁定值保证最大化/还原时
 * 内容只在滑完那一刻才重排一次；自然宽度保证收起状态下画布不是 0 宽（0 宽会让代码编辑器
 * 与 iframe 反复按 0 排版，展开第一帧又要重排回来）。</p>
 */
const canvasWidth = computed<number>(() => Math.max(targetWidth.value, canvasLock.value, settledWidth.value));
const shellStyle = computed<Record<string, string>>(() => ({
  width: `${targetWidth.value}px`,
  '--lx-preview-canvas-w': `${canvasWidth.value}px`,
}));

const startSlide = (): void => {
  // 锁定宽度取「已渲染出来的那把宽度」而不是新目标：还原时外壳此刻还是最大宽度，
  // 画布若立刻缩到新目标，会先露出一整片空白再等外壳收回来。
  const rendered = shellRef.value ? Math.round(shellRef.value.getBoundingClientRect().width) : 0;
  canvasLock.value = Math.max(canvasWidth.value, rendered) || panelWidth.value;
  isSliding.value = true;
  window.clearTimeout(slideTimer);
  slideTimer = window.setTimeout(finishSlide, SLIDE_MS + 80);
};
/** 滑完：解锁画布，让内容按目标宽度重排这一次（此时尺寸已定，重排不可见）。 */
const finishSlide = (): void => {
  window.clearTimeout(slideTimer);
  canvasLock.value = 0;
  isSliding.value = false;
  setCoveringChat(slidOpen.value && maximized.value);
};
const handleSlideEnd = (event: TransitionEvent): void => {
  if (event.propertyName === 'width' && event.target === shellRef.value) finishSlide();
};

const syncHostObserver = (on: boolean): void => {
  hostObserver?.disconnect();
  hostObserver = undefined;
  const host = shellRef.value?.parentElement;
  if (on && host && typeof ResizeObserver !== 'undefined') {
    // 最大化期间窗口尺寸变化要跟着改宽度；父容器尺寸只受窗口影响，不会被面板自己改变，不会自激。
    hostObserver = new ResizeObserver(() => { maximizedWidth.value = hostWidth(); });
    hostObserver.observe(host);
  }
};

watch(() => props.visible, async (visible) => {
  if (visible) {
    await nextTick();
    if (!props.visible) return;
    const shell = shellRef.value;
    if (!shell) return;
    maximizedWidth.value = hostWidth();
    syncHostObserver(maximized.value);
    if (maximized.value) setCoveringChat(true);
    // 强制以「0 宽度」这版样式落一次布局，过渡才有起点；只等下一帧是不行的 ——
    // 窗口被遮挡/节流时 rAF 可能长时间不触发，面板就会一直停在收起态。
    shell.getBoundingClientRect();
    startSlide();
    slidOpen.value = true;
    return;
  }
  if (slidOpen.value) {
    startSlide();
  } else {
    setCoveringChat(false);
  }
  slidOpen.value = false;
}, {immediate: true});

watch(maximized, (on) => {
  maximizedWidth.value = on ? hostWidth() : 0;
  syncHostObserver(on);
  if (slidOpen.value) {
    if (on) setCoveringChat(true);
    startSlide();
  } else {
    setCoveringChat(false);
  }
});

// 拖动调宽是实时输入，画布必须跟着走，不能锁。
watch(panelWidth, () => { if (resizing.value) canvasLock.value = 0; });

onBeforeUnmount(() => {
  window.clearTimeout(slideTimer);
  hostObserver?.disconnect();
  setCoveringChat(false);
});

/* ============================ 编辑差异与撤销 ============================ */

/** 当前标签是否带着「某次编辑」的上下文（由编辑工具行或产物清单打开时才有）。 */
const editRef = computed(() => active.value?.request.edit);
const hasEdit = computed(() => !!editRef.value && isFileMode.value);

/** 单档差异的加载状态：三档各自记账，切回来不重复请求。 */
interface DiffState {
  text: string;
  truncated: boolean;
  loading: boolean;
  error: string;
  loaded: boolean;
}

const emptyDiffState = (): DiffState =>
  ({text: '', truncated: false, loading: false, error: '', loaded: false});

type MarkdownViewMode = 'preview' | 'source';

const diffView = ref<FileDiffView>('turn');
const markdownView = ref<MarkdownViewMode>('preview');
const turnDiff = ref<DiffState>(emptyDiffState());
const latestDiff = ref<DiffState>(emptyDiffState());
/** 「最新改动」是否就是当前这条记录：相同要说明，否则两档内容一样会让人以为按钮坏了。 */
const latestIsCurrent = ref(false);

/** 当前档位的差异状态：源码档不参与，取到的永远是最近选中过的差异档。 */
const currentDiff = computed<DiffState>(() =>
  diffView.value === 'latest' ? latestDiff.value : turnDiff.value);
const isDiffMode = computed<boolean>(() => diffView.value !== 'source');
/**
 * 档位说明条是否显示。
 *
 * <p>说明条是面板的标题栏，不是文件内容：它必须渲染在滚动容器之外，宽度才等于面板宽度。
 * 放进 `.diff-preview` 里时，块级宽度按包含块（可视宽度）算，宽行一横向滚动就把它整条推到左边，
 * 下边框只在首屏宽度上留一截，用户滑到长行右边看内容时既看不到「这是哪一轮的差异」，也看不到分隔线。</p>
 */
const diffNoteVisible = computed<boolean>(() => diffView.value === 'latest'
  && Boolean(active.value?.data) && !currentDiff.value.loading && !currentDiff.value.error);
const isMarkdown = computed<boolean>(() => isMarkdownFile(active.value?.name));
const showMarkdownPreview = computed<boolean>(
  () => isMarkdown.value && (!hasEdit.value || !isDiffMode.value) && markdownView.value === 'preview'
);

/** 拼地址与请求只需要这三个字段。 */
const diffContext = (): FileDiffContext => ({
  edit: active.value?.request.edit,
  sessionId: active.value?.request.sessionId,
  path: active.value?.request.path ?? ''
});
const canUseLatest = computed<boolean>(() => canUseDiffView('latest', diffContext()));

/* ---------------- 同轮文件 review 列表 ---------------- */

/**
 * 差异视图右侧的「本轮改动」列表：从对话里的改动清单点进来时才有。
 *
 * <p>没有清单就是单栏差异，面板其它行为一律不变 —— 单纯读文件、Markdown 链接进来的都不带。</p>
 */
const reviewFiles = computed<FilePreviewReviewFile[]>(() => active.value?.request.review?.files ?? []);
/** 只剩一个文件时列表没有导航价值，直接不占宽度。 */
const reviewAvailable = computed<boolean>(() =>
  isFileMode.value && hasEdit.value && isDiffMode.value && reviewFiles.value.length > 1);
/** 用户收起过就记住：面板窄的时候有人只想看差异。 */
const reviewCollapsed = ref(false);
const reviewVisible = computed<boolean>(() => reviewAvailable.value && !reviewCollapsed.value);
const reviewTotals = computed<{plusLines: number; minusLines: number}>(() =>
  reviewFiles.value.reduce(
    (total, file) => ({
      plusLines: total.plusLines + file.plusLines,
      minusLines: total.minusLines + file.minusLines
    }),
    {plusLines: 0, minusLines: 0}
  ));

/** 路径比较只抹平分隔符差异：清单与打开请求的路径本来就同源，不做大小写猜测。 */
const normalizeReviewPath = (path: string): string => path.replace(/\\/g, '/');
const activeReviewPath = computed<string>(() => normalizeReviewPath(active.value?.request.path ?? ''));
const isActiveReviewFile = (file: FilePreviewReviewFile): boolean =>
  normalizeReviewPath(file.path) === activeReviewPath.value;

/**
 * 点清单行：换到那个文件的本次改动。
 *
 * <p>清单本身要一起带过去，否则切一次列表就消失；打开动作交给宿主，
 * 面板只发意图（标签与面板展开态都归宿主持有）。</p>
 */
const openReviewFile = (file: FilePreviewReviewFile): void => {
  if (!file.edit || isActiveReviewFile(file)) return;
  emit('openEdit', {
    sessionId: active.value?.request.sessionId || props.sessionId || undefined,
    path: file.path,
    edit: file.edit,
    review: active.value?.request.review
  });
};

/** 全文与差异合并后的逐行结果；没有全文时不渲染，避免出现「只有 diff 没有文件」的错位视图。 */
const mergedLines = computed<MergedDiffLine[]>(() =>
  activeText.value ? mergeFullFileDiff(activeText.value.content, currentDiff.value.text) : []);

const codeLanguage = computed<string>(() => resolveCodeLang(active.value?.name ?? ''));

/** 差异视图的逐行 HTML：与 `mergedLines` 同下标对齐，着色不参与合并逻辑。 */
const diffLineHtml = ref<string[]>([]);
/** 只认最后一次请求的结果：切档 / 换文件 / 换主题都会让前一发算完的结果失效。 */
let diffHighlightSeq = 0;

/**
 * 重新着色整份差异视图。
 *
 * <p>入参是「整份文件」而不是单行：跨行结构（块注释、模板字符串、`.vue` 的 `<script>` 段）
 * 只有整份切片才认得出，逐行喂高亮库等于让它猜。</p>
 *
 * <p>新旧两侧各切一次：删除行在新文件里已经不存在，只能从差异还原出旧文件再着色；
 * 上下文行两侧都有，各取各那份，行号才不会串。</p>
 *
 * <p><b>两侧都从 `mergedLines` 自己拼</b>：hunk 与磁盘内容对不上时（历史轮次、文件随后又被改过），
 * 非删除行并不等于磁盘那份文本。直接喂磁盘原文再按游标回填，会把别的行硬塞给 `+` 行，
 * 新增内容消失、后续上下文行错位甚至重复。</p>
 */
const refreshDiffHighlight = async (): Promise<void> => {
  const seq = ++diffHighlightSeq;
  const lines = mergedLines.value;
  if (!lines.length) {
    diffLineHtml.value = [];
    return;
  }
  const language = codeLanguage.value;
  const isDark = props.isDark;
  // 先铺纯文本：切档时宁可短暂无色，也不要把上一份文件的着色留在屏幕上。逐行转义同样与 `mergedLines` 同下标。
  diffLineHtml.value = lines.map(line => escapeCodeHtml(line.text));
  try {
    const [newLines, oldLines] = await Promise.all([
      highlightCodeLines(lines.filter(line => line.kind !== 'del').map(line => line.text).join('\n'), language, isDark),
      highlightCodeLines(lines.filter(line => line.kind !== 'add').map(line => line.text).join('\n'), language, isDark),
    ]);
    if (seq !== diffHighlightSeq) return;
    const html: string[] = [];
    let newIndex = 0;
    let oldIndex = 0;
    for (const line of lines) {
      if (line.kind === 'add') {
        html.push(newLines[newIndex++] ?? escapeCodeHtml(line.text));
        continue;
      }
      if (line.kind === 'del') {
        html.push(oldLines[oldIndex++] ?? escapeCodeHtml(line.text));
        continue;
      }
      newIndex++;
      oldIndex++;
      html.push(newLines[newIndex - 1] ?? escapeCodeHtml(line.text));
    }
    diffLineHtml.value = html;
  } catch (error) {
    // 语法包按需分包加载：某个语言包缺失时保留纯文本，别把整块差异视图一起废掉。
    console.warn('[preview] 代码着色失败，已退回纯文本', error);
  }
};

watch([mergedLines, codeLanguage, () => props.isDark], () => void refreshDiffHighlight(), {immediate: true});

const apiBase = (): string => resolveBackendOrigin();

/**
 * 按档位拉取差异：只在需要时请求，每档一次。
 *
 * <p>差异不进入事件流（全文会击穿单帧预算），面板打开或切档时才现取。</p>
 */
const loadDiff = async (view: FileDiffView): Promise<void> => {
  const context = diffContext();
  if (!canUseDiffView(view, context)) return;
  const state = view === 'latest' ? latestDiff.value : turnDiff.value;
  if (state.loaded || state.loading) return;
  const url = resolveDiffEndpoint(view, context, apiBase());
  if (!url) return;
  state.loading = true;
  state.error = '';
  try {
    const response = await authFetch(url);
    if (!response.ok) throw new Error(String(response.status));
    const body = await response.json();
    if (!body?.data) throw new Error('empty diff');
    state.text = body.data.unifiedDiff ?? '';
    state.truncated = !!body.data.truncated;
    state.loaded = true;
    if (view === 'latest' && latestDiff.value === state) {
      latestIsCurrent.value = isLatestChangeOfCurrentRecord(context.edit, body.data);
    }
  } catch {
    state.error = t('filePreview.diffUnavailable');
  } finally {
    state.loading = false;
  }
};

/** 切档：源码档不发请求；不可用的档位直接忽略（按钮本身也会禁用）。 */
const setDiffView = (view: FileDiffView): void => {
  if (!canUseDiffView(view, diffContext())) return;
  diffView.value = view;
  if (view === 'source' && isMarkdown.value) {
    markdownView.value = 'source';
  }
  void loadDiff(view);
};

/** 切换 Markdown 预览/源码：带编辑上下文时同步切出差异模式，确保视图立即响应。 */
const selectMarkdownView = (mode: MarkdownViewMode): void => {
  markdownView.value = mode;
  if (hasEdit.value) {
    diffView.value = 'source';
  }
};

/**
 * 当前标签对应的编辑记录标识。
 *
 * <p>同一个文件在多次编辑里点开时标签是复用的（{@code useFilePreview} 原地改 {@code request.edit}），
 * 只盯标签 id 会把上一条记录的 patch 留在屏幕上，右侧却已经刷新成最新源码 —— 两边直接错位。</p>
 */
const editIdentity = computed<string>(() => {
  const edit = editRef.value;
  return edit ? `${edit.executionId}/${edit.recordId}` : '';
});

/** 清空三档差异状态：换文件、换记录都必须先清，「已加载」标记留着就不会重取。 */
const resetDiffState = (): void => {
  turnDiff.value = emptyDiffState();
  latestDiff.value = emptyDiffState();
  latestIsCurrent.value = false;
  diffView.value = 'turn';
  markdownView.value = active.value?.lineAnchor ? 'source' : 'preview';
};

/** 换文件或换编辑记录时重取差异；默认回到「本次改动」（带行定位时直接看源码）。 */
watch([activeFileIdResolved, editIdentity], () => {
  resetDiffState();
  void loadDiff('turn');
}, {immediate: true});

/** 刷新当前文件：磁盘源码交给宿主重读，处于差异视图时同步重取当前档位，避免新源码叠旧差异。 */
const refreshActive = (): void => {
  const tab = active.value;
  if (!tab) return;
  emit('refresh', tab);
  if (!hasEdit.value || !isDiffMode.value) return;
  if (diffView.value === 'latest') {
    latestDiff.value = emptyDiffState();
    latestIsCurrent.value = false;
  } else {
    turnDiff.value = emptyDiffState();
  }
  void loadDiff(diffView.value);
};

watch(() => active.value?.lineAnchor?.seq, (seq) => {
  if (!seq) return;
  markdownView.value = 'source';
  if (hasEdit.value) {
    diffView.value = 'source';
  }
});

/**
 * 槽位入参：动作袋保持稳定引用，其余按激活标签重算。
 * 内容区是 `chain` 槽位，插件每次渲染都会拿到这份 owner 做一次纯判断。
 */
const previewPanelActions: PreviewPanelActions = {
  activateTab: key => emit('activateTab', key),
  closeTab: tab => emit('closeUnifiedTab', tab),
  createNewTab: () => emit('createNewTab'),
  sendToChat: payload => emit('sendToChat', payload),
  openTab: payload => emit('newTabAction', payload),
};

const contentSlotProps = computed<PreviewPanelContentOwner>(() => ({
  kind: activeKind.value,
  isDark: props.isDark,
  sessionId: props.sessionId ?? null,
  tab: activeUnifiedTab.value ?? null,
  tabs: effectiveTabs.value,
  actions: previewPanelActions,
  ensureSession: props.ensureSession,
}));

/** 常驻层：内容区之外始终挂载，给「跨标签要保住编辑态」的插件用（自己按 activeTabKey 显隐）。 */
const overlaySlotProps = computed<PreviewPanelOverlayOwner>(() => ({
  isDark: props.isDark,
  sessionId: props.sessionId ?? null,
  activeTabKey: effectiveActiveKey.value,
  tabs: effectiveTabs.value,
  actions: previewPanelActions,
  ensureSession: props.ensureSession,
}));

const topbarSlotProps = computed<PreviewPanelTopbarOwner>(() => ({
  isDark: props.isDark,
  kind: activeKind.value,
  sessionId: props.sessionId ?? null,
  treeVisible: showTree.value,
}));

const fileActionsSlotProps = computed<PreviewPanelFileActionsOwner>(() => ({
  isDark: props.isDark,
  path: active.value?.request.path ?? '',
  name: active.value?.name ?? '',
  hasEdit: hasEdit.value,
  isMarkdown: isMarkdown.value,
  loading: !!active.value?.loading,
}));

const tabIconSlotProps = (tab: UnifiedPreviewTab): PreviewPanelTabIconOwner => ({
  kind: tab.kind,
  isDark: props.isDark,
  tab,
});

/** 标签右键菜单：坐标 + 被右键的那个标签；菜单自己管定位与关闭时机。 */
const tabMenu = ref<{x: number; y: number; tab: UnifiedPreviewTab} | null>(null);

const openTabMenu = (tab: UnifiedPreviewTab, event: MouseEvent): void => {
  tabMenu.value = {x: event.clientX, y: event.clientY, tab};
};

/** 关掉除当前标签外的全部：先快照再逐个关，闭包里的列表会在第一次 close 后变短。 */
const closeOtherTabs = (tab: UnifiedPreviewTab): void => {
  const others = effectiveTabs.value.filter(item => item.key !== tab.key);
  tabMenu.value = null;
  for (const item of others) {
    closeUnifiedTab(item);
  }
};

const closeAllTabs = (): void => {
  const all = [...effectiveTabs.value];
  tabMenu.value = null;
  for (const item of all) {
    closeUnifiedTab(item);
  }
};

/**
 * 行评论草稿：按文件路径存，切标签不丢；面板关闭即丢 —— 未发送的评论不进库，
 * 也不落本地草稿，避免「以为发过了」的幽灵状态。
 */
const lineComments = ref<Record<string, LineCommentDraft[]>>({});
/** 行右键菜单的落点、锚定行与检测到的行区间；菜单自己管定位与关闭时机。 */
const lineMenu = ref<{ line: number; range: LineCommentRange; x: number; y: number; selectionText: string } | null>(null);
/** 正在写的那条评论锚定的区间；null 表示内联输入框未打开。 */
const editingRange = ref<LineCommentRange | null>(null);
/** 送审目标会话：默认跟随当前会话。 */
const reviewSessionId = ref<string | number | null>(null);
const reviewSending = ref(false);

const activeFilePath = computed<string>(() => active.value?.request.path ?? '');
const activeLineComments = computed<LineCommentDraft[]>(() => lineComments.value[activeFilePath.value] ?? []);
/** 已评论的区间：起始行出图标，覆盖到的行点亮行号。 */
const commentedRanges = computed<LineCommentRange[]>(() =>
  activeLineComments.value.map(item => ({start: item.start, end: item.end}))
);
/** 整个文件的各行原文：供「复制该行」直接按预览文本取行。 */
const activeLines = computed<string[]>(() => (activeText.value?.content ?? '').split('\n'));

/** 每一行原文都从面板已有的预览内容里取。 */
const lineTextAt = (line: number): string => activeLines.value[line - 1] ?? '';
/** 区间在草稿里的身份：同一段再写一条就是覆盖，不新增。 */
const rangeKey = (range: LineCommentRange): string => `${range.start}-${range.end}`;
const commentAtRange = computed<string>(() => {
  const range = editingRange.value;
  if (!range) return '';
  return activeLineComments.value.find(item => rangeKey(item) === rangeKey(range))?.comment ?? '';
});
const editingComment = computed<{ range: LineCommentRange; initial: string } | null>(() => (
  editingRange.value ? {range: editingRange.value, initial: commentAtRange.value} : null
));
/** 该行是否落在某条已评论区间内（单行右键菜单据此把「评论」写成「修改评论」）。 */
const commentCovering = (line: number): LineCommentDraft | undefined =>
  activeLineComments.value.find(item => line >= item.start && line <= item.end);
const existingCommentForMenu = (menu: { line: number; range: LineCommentRange }): LineCommentDraft | undefined => (
  menu.range.start !== menu.range.end
    ? activeLineComments.value.find(item => rangeKey(item) === rangeKey(menu.range))
    : commentCovering(menu.line)
);

// 换会话就换投递目标：留在上一个会话会让人以为发错了地方，而这恰恰是最难事后发现的一类错。
watch(() => props.sessionId, (id) => {
  reviewSessionId.value = id ?? null;
}, {immediate: true});

watch(activeFilePath, () => {
  editingRange.value = null;
  lineMenu.value = null;
});

const openLineMenu = (payload: { line: number; range: LineCommentRange; x: number; y: number; selectionText: string }): void => {
  lineMenu.value = payload;
};

/** 解释一段代码离不开它周围的实现：前后各取这么多行作为语境。 */
const NEARBY_LINE_RADIUS = 12;
/** 邻近文本上限，与后端截断口径对齐，少发没用的字节。 */
const NEARBY_TEXT_LIMIT = 800;

/**
 * 取区间前后若干行拼成带行号的语境文本。
 *
 * <p>超长时优先保选区下方的行（见 {@link buildNearbyContext}）：代码的收尾、后续链式调用
 * 往往比前面几行更要紧，从头砍等于砍在最关键的位置。</p>
 *
 * @param range 命中区间
 * @returns 该区间的上下文原文，已按上限截断
 */
const nearbyLinesFor = (range: LineCommentRange): string => buildNearbyContext(activeLines.value, {
  range,
  radius: NEARBY_LINE_RADIUS,
  limit: NEARBY_TEXT_LIMIT,
});

/**
 * 行菜单「问 AI」：解释选中的那一段代码；没有选区就解释右键的那一行。
 *
 * <p>走全站同一个问 AI 浮层（`App.vue`），与聊天正文的入口共用一份状态，
 * 区别只在来源类别是 {@code code}、语境取自文件本身。</p>
 *
 * @param payload 行、区间与右键时的选区原文
 */
const askAiFromLineMenu = (payload: { line: number; range: LineCommentRange; selectionText: string }): void => {
  const menu = lineMenu.value;
  const selection = (payload.selectionText || '').trim() || lineTextAt(payload.range.start).trim();
  lineMenu.value = null;
  if (!selection) {
    return;
  }
  void askAi({
    selectionText: selection,
    nearbyText: nearbyLinesFor(payload.range),
    // 文件名进上下文：光说「这是代码」分不出 Java 还是 YAML，模型只能靠猜语法
    fileName: active.value?.name ?? null,
    sourceKind: 'code',
    sourceRole: null,
    messageId: null,
    x: menu?.x ?? 0,
    y: menu?.y ?? 0,
  });
};

/**
 * 打开某条评论：
 * - 右键命中多行选区时直接锚定该选区；
 * - 单行右键若落在已评论区间内，定位到覆盖它的那段，否则从这一行的单行区间起稿。
 */
const editLineComment = (payload: { line: number; range: LineCommentRange }): void => {
  lineMenu.value = null;
  if (payload.range.start !== payload.range.end) {
    editingRange.value = {start: payload.range.start, end: payload.range.end};
    return;
  }
  const covering = commentCovering(payload.line);
  editingRange.value = covering ? {start: covering.start, end: covering.end} : {start: payload.line, end: payload.line};
};

const editRangeComment = (range: LineCommentRange): void => {
  lineMenu.value = null;
  editingRange.value = {start: range.start, end: range.end};
};

const saveLineComment = (payload: { range: LineCommentRange; comment: string }): void => {
  const path = activeFilePath.value;
  if (!path) return;
  const key = rangeKey(payload.range);
  const others = (lineComments.value[path] ?? []).filter(item => rangeKey(item) !== key);
  lineComments.value = {
    ...lineComments.value,
    [path]: [...others, {start: payload.range.start, end: payload.range.end, comment: payload.comment}]
      .sort((left, right) => left.start - right.start || left.end - right.end),
  };
  editingRange.value = null;
};

const removeLineComment = (): void => {
  const range = editingRange.value;
  const path = activeFilePath.value;
  if (!range || !path) return;
  const key = rangeKey(range);
  lineComments.value = {
    ...lineComments.value,
    [path]: (lineComments.value[path] ?? []).filter(item => rangeKey(item) !== key),
  };
  editingRange.value = null;
};

/** 复制位置写成 `相对路径:行号`：贴进对话就是可解析的行定位，比绝对路径短得多。 */
const copyLineLocation = (line: number): void => {
  lineMenu.value = null;
  void copy(`${activeFilePath.value}:${line}`);
};

const copyLineText = (line: number): void => {
  lineMenu.value = null;
  void copy(lineTextAt(line));
};

const reviewTargetName = computed<string>(() => {
  const target = props.sessionOptions.find(option => String(option.id) === String(reviewSessionId.value));
  return target?.name || t('filePreview.lineCommentCurrentSession');
});

/** 送审目标下拉的选项投影：{@code LxSelect} 只认 label/value，面板不额外传整条会话。 */
const reviewSessionChoices = computed<SelectOption<string | number>[]>(() =>
  props.sessionOptions.map(option => ({label: option.name, value: option.id}))
);

const handleReviewSessionChange = (value: string | number): void => {
  reviewSessionId.value = value;
};

const sendLineComments = async (): Promise<void> => {
  const path = activeFilePath.value;
  const comments = [...activeLineComments.value];
  const sessionId = reviewSessionId.value;
  if (!path || !comments.length || sessionId == null || reviewSending.value) return;
  reviewSending.value = true;
  const result = await submitLineReview({sessionId, path, comments});
  reviewSending.value = false;
  if (!result.ok) {
    toast(result.message, 'danger');
    return;
  }
  // 已受理的评论从草稿里撤掉：留在面板上会让人重复发送同一批。
  const rest = {...lineComments.value};
  delete rest[path];
  lineComments.value = rest;
  toast(t('filePreview.lineCommentSent', {name: reviewTargetName.value}), 'success');
  // 投递没走输入区那条链路，会话的转正/改名/列表位置都得由宿主持有者对齐 ——
  // 面板只管「发给谁」，不碰会话列表。
  emit('lineReviewAccepted', sessionId);
};

const copyTabPath = (tab: UnifiedPreviewTab): void => {
  tabMenu.value = null;
  void copy(tab.url ?? tab.targetId);
};
</script>

<template>
  <aside
    ref="shellRef"
    class="file-preview-panel"
    :class="{ 'is-dark': isDark, 'is-maximized': maximized, 'is-resizing': resizing, 'is-closed': !slidOpen }"
    :style="shellStyle"
    :aria-label="panelTitle"
    :aria-hidden="!slidOpen"
    @transitionend="handleSlideEnd"
    @keydown.esc="!$event.defaultPrevented && (maximized ? maximized = false : emit('close'))"
  >
  <!-- 画布：宽度固定，内容按最终宽度排版；外壳宽度变化只改裁切窗口，内容不逐帧重排 -->
  <div class="panel-canvas">
    <div v-if="!maximized" class="resize-handle" role="separator" :aria-label="t('filePreview.resizeAria')" aria-orientation="vertical" tabindex="0"
      @pointerdown="startResize" @keydown.left.prevent="panelWidth = clampWidth(panelWidth + 32)" @keydown.right.prevent="panelWidth = clampWidth(panelWidth - 32)" />
    <header class="preview-topbar">
      <div ref="unifiedTabsScrollRef" class="unified-tabs-scroll" role="tablist" :aria-label="t('filePreview.modeLabel')">
        <div
          v-for="tab in effectiveTabs"
          :key="tab.key"
          :data-tab-key="tab.key"
          class="unified-tab"
          :class="{ 'is-active': tab.key === effectiveActiveKey }"
          role="presentation"
          @contextmenu.prevent.stop="openTabMenu(tab, $event)"
        >
          <button
            type="button"
            role="tab"
            class="unified-tab-btn"
            :aria-selected="tab.key === effectiveActiveKey"
            :title="tab.url || tab.title"
            @click="selectUnifiedTab(tab)"
            @auxclick.middle.prevent="closeUnifiedTab(tab)"
          >
            <!-- 图标按标签类型分派：插件可为自己的类型提供图标，未命中回落内置 -->
            <SlotOutlet name="preview.tab.icon" kind="keyed" :entry-key="tab.kind" :owner="tabIconSlotProps(tab)">
            <span v-if="tab.isLoading" class="unified-tab-spinner" aria-hidden="true"></span>
            <img
              v-else-if="tab.kind === 'page' && tab.favicon"
              :src="tab.favicon"
              alt=""
              class="unified-tab-favicon"
              referrerpolicy="no-referrer"
              @error="($event.target as HTMLImageElement).hidden = true"
            />
            <svg v-else-if="tab.kind === 'file'" class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6M8 13h8M8 17h5" />
            </svg>
            <svg v-else-if="tab.kind === 'plan'" class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" d="M9 12h6m-6 4h6m2 5H7a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5.586a1 1 0 0 1 .707.293l5.414 5.414a1 1 0 0 1 .293.707V19a2 2 0 0 1-2 2Z" />
            </svg>
            <svg v-else-if="tab.kind === 'task'" class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <rect x="3" y="4" width="18" height="16" rx="4" />
              <path stroke-linecap="round" stroke-linejoin="round" d="m7 9 3 3-3 3m5 0h4" />
            </svg>
            <svg v-else-if="tab.kind === 'workflow'" class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <rect x="3" y="4" width="7" height="6" rx="2" />
              <rect x="14" y="14" width="7" height="6" rx="2" />
              <path stroke-linecap="round" stroke-linejoin="round" d="M10 7h2.4a2.6 2.6 0 0 1 2.6 2.6V14" />
            </svg>
            <!-- 插件标签自带图标（24x24 描边 path），没给就用下面的通用地球图标 -->
            <svg v-else-if="tab.iconPath" class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" :d="tab.iconPath" />
            </svg>
            <svg v-else class="unified-tab-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
              <circle cx="12" cy="12" r="9" />
              <path d="M3 12h18M12 3c5 5 5 13 0 18-5-5-5-13 0-18" />
            </svg>
            </SlotOutlet>
            <span class="unified-tab-title">{{ tab.title }}</span>
          </button>
          <button
            type="button"
            class="unified-tab-close"
            :aria-label="t('filePreview.closeNamed', { name: tab.title })"
            @click.stop="closeUnifiedTab(tab)"
          >×</button>
        </div>
        <button
          type="button"
          class="new-tab-btn"
          data-testid="preview-new-tab-btn"
          :title="t('filePreview.newTab')"
          :aria-label="t('filePreview.newTab')"
          @click="emit('createNewTab')"
        >+</button>
      </div>
      <div class="topbar-actions">
        <!-- 插件动作排在宿主图标按钮之前，关闭按钮保持在最右 -->
        <SlotOutlet name="preview.panel.topbarActions" kind="list" :owner="topbarSlotProps" />
        <!-- 同轮改动列表的开关：和目录树开关同一位置，收起后差异区独占宽度 -->
        <button
          v-if="reviewAvailable"
          type="button"
          class="topbar-icon-btn"
          data-testid="file-preview-review-toggle"
          :title="reviewCollapsed ? t('filePreview.reviewShow') : t('filePreview.reviewHide')"
          :aria-label="reviewCollapsed ? t('filePreview.reviewShow') : t('filePreview.reviewHide')"
          :aria-pressed="!reviewCollapsed"
          @click="reviewCollapsed = !reviewCollapsed"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M4 6h16M4 12h10M4 18h7" />
          </svg>
        </button>
        <!-- 树的展开入口放在面板顶栏：页面/设计/计划模式没有文件工具栏，只有这里在任何标签下都能找到 -->
        <button
          v-if="!treeVisible"
          type="button"
          class="topbar-icon-btn"
          data-testid="file-preview-tree-toggle"
          :title="t('fileBrowser.showTree')"
          :aria-label="t('fileBrowser.showTree')"
          @click="emit('toggleTree')"
        >
          <svg width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.5 2h8A1.5 1.5 0 0 1 20 9.5v8A1.5 1.5 0 0 1 18.5 19H5a1.5 1.5 0 0 1-1.5-1.5z" />
          </svg>
        </button>
        <button
          type="button"
          class="topbar-icon-btn"
          :title="maximized ? t('filePreview.restorePanel') : t('filePreview.maximize')"
          :aria-label="maximized ? t('filePreview.restorePanel') : t('filePreview.maximize')"
          @click="maximized = !maximized"
        >
          <svg v-if="!maximized" width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M15 3h6v6M9 21H3v-6M21 3l-7 7M3 21l7-7" />
          </svg>
          <svg v-else width="14" height="14" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <path stroke-linecap="round" stroke-linejoin="round" d="M4 14h6v6M20 10h-6V4M14 10l7-7M3 21l7-7" />
          </svg>
        </button>
        <button
          type="button"
          class="topbar-icon-btn"
          :aria-label="t('filePreview.closePreview')"
          :title="t('filePreview.closePreview')"
          @click="emit('close')"
        >
          <svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
            <rect x="3" y="4" width="18" height="16" rx="3" />
            <line x1="15" y1="4" x2="15" y2="20" />
          </svg>
        </button>
      </div>
    </header>
    <!-- 内容列 + 右侧工作区目录树：树是面板级一列，不占用任何标签，开合只影响自己的列宽 -->
    <div class="panel-body">
      <div class="panel-main">
      <!-- 内容区是 chain 槽位：插件按 owner 抢占当前标签的渲染，未命中才落到下面的宿主内置视图 -->
      <SlotOutlet name="preview.panel.content" kind="chain" :owner="contentSlotProps">
    <!-- 插件标签没人认领（插件没往 preview.panel.content 抢，或被停用）时给个说法，不留纯空白 -->
    <div v-if="isPluginMode" class="preview-placeholder">{{ t('filePreview.pluginTabUnavailable') }}</div>
    <template v-if="isFileMode">
      <!-- 文件正文自身判空（不再用 v-if="active" 包住整块）：页面模式没有 active 也必须能渲染别的内容 -->
      <div v-if="active" class="preview-toolbar">
        <div class="file-heading" :title="active.data?.path ?? active.request.path">
          <strong>{{ active.name }}</strong>
          <span>{{ active.data?.path ?? active.request.path }}</span>
        </div>
        <div class="toolbar-actions">
          <!-- 差异/视图切换：普通 Markdown 文件展示「预览 / 源码」；带编辑上下文时展示差异档位（Markdown 额外带「预览」） -->
          <div v-if="hasEdit || isMarkdown" class="mode-switch" role="group" :aria-label="hasEdit ? t('filePreview.diffViews') : t('filePreview.markdownAria')">
            <button
              v-if="isMarkdown"
              type="button"
              data-testid="file-preview-markdown-btn"
              :aria-pressed="showMarkdownPreview"
              @click="selectMarkdownView('preview')"
            >{{ t('filePreview.viewMarkdownPreview') }}</button>
            <template v-if="hasEdit">
              <button type="button" :aria-pressed="diffView === 'turn'" @click="setDiffView('turn')">{{ t('filePreview.viewThisChange') }}</button>
              <button
                type="button"
                :aria-pressed="diffView === 'latest'"
                :disabled="!canUseLatest"
                :title="canUseLatest ? t('filePreview.viewLatestChangeHint') : t('filePreview.latestNeedsSession')"
                @click="setDiffView('latest')"
              >{{ t('filePreview.viewLatestChange') }}</button>
            </template>
            <button
              type="button"
              data-testid="file-preview-source-btn"
              :aria-pressed="(!hasEdit || diffView === 'source') && !showMarkdownPreview"
              @click="hasEdit ? setDiffView('source') : selectMarkdownView('source')"
            >{{ t('filePreview.viewSource') }}</button>
          </div>
          <div v-if="activeImage" class="image-zoom" role="group" :aria-label="t('filePreview.imageZoom')">
            <button type="button" data-testid="file-preview-zoom-out" :title="t('filePreview.zoomOut')" @click="zoomImageBy(1 / 1.25)">−</button>
            <button type="button" data-testid="file-preview-zoom-label" :title="t('filePreview.zoomFitHint')" @click="resetImageZoom">{{ imageZoomLabel }}</button>
            <button type="button" data-testid="file-preview-zoom-in" :title="t('filePreview.zoomIn')" @click="zoomImageBy(1.25)">+</button>
          </div>
          <button v-if="activeText" type="button" :disabled="!activeText" @click="copy(activeText.content)">{{ isCopied ? t('common.copied') : t('common.copy') }}</button>
          <button type="button" :disabled="active.loading" @click="refreshActive">{{ t('common.refresh') }}</button>
          <button type="button" :title="t('filePreview.openWithSystem')" @click="emit('open')">{{ t('common.open') }}</button>
          <button type="button" :title="t('filePreview.revealInFolder')" @click="emit('reveal')">{{ t('filePreview.reveal') }}</button>
          <SlotOutlet name="preview.panel.fileActions" kind="list" :owner="fileActionsSlotProps" />
        </div>
      </div>
      <div v-if="active?.error" class="preview-error" role="alert">
        <span>{{ active.error }}</span>
        <button type="button" :disabled="active.loading" @click="refreshActive">{{ t('common.retry') }}</button>
      </div>
      <div class="code-preview" :role="active ? 'tabpanel' : undefined" :aria-label="t('filePreview.codeAria')">
        <template v-if="active">
          <!-- 差异视图：完整文件逐行渲染，本次改动行红绿标注 -->
          <!-- 差异视图：左侧完整文件逐行渲染（本次改动行红绿标注），右侧同轮改动文件列表 -->
          <div v-if="hasEdit && isDiffMode" class="diff-workbench">
            <!-- 左列：说明条是面板的标题栏，留在滚动区之外；只有正文参与横向/纵向滚动 -->
            <div class="diff-main">
              <!-- 「最新改动」可能属于别的轮次：不说明就会出现「数字是哪一轮」的误会 -->
              <div v-if="diffNoteVisible" class="diff-note" role="status">
                {{ latestIsCurrent ? t('filePreview.latestIsCurrent') : t('filePreview.latestFromOtherTurn') }}
              </div>
              <div class="diff-preview">
                <LxSkeleton v-if="currentDiff.loading" variant="code" :rows="10" :label="t('filePreview.diffLoading')" class="px-4 py-3" />
                <div v-else-if="currentDiff.error" class="preview-placeholder">{{ currentDiff.error }}</div>
                <div v-else-if="!active.data" class="preview-placeholder">{{ t('filePreview.noContent') }}</div>
                <div v-else class="diff-lines">
                  <div v-for="(line, index) in mergedLines" :key="index" class="diff-line" :class="`is-${line.kind}`">
                    <span class="diff-no">{{ line.lineNumber ?? '' }}</span>
                    <span class="diff-sigil">{{ line.kind === 'add' ? '+' : line.kind === 'del' ? '-' : '' }}</span>
                    <span class="diff-text" v-html="diffLineHtml[index]"></span>
                  </div>
                </div>
              </div>
            </div>
            <!-- 同轮改动列表：一份清单里点进来的，就在同一份清单里横向切换，不必回对话再点一次 -->
            <aside v-if="reviewVisible" class="diff-review" data-testid="file-preview-review">
              <header class="diff-review-head">
                <span class="diff-review-title">{{ t('turnFileChanges.title') }}</span>
                <span class="diff-review-count">{{ t('turnFileChanges.fileCount', {count: String(reviewFiles.length)}) }}</span>
                <span class="diff-review-total">
                  <span class="is-add">+{{ reviewTotals.plusLines }}</span>
                  <span class="is-del">-{{ reviewTotals.minusLines }}</span>
                </span>
              </header>
              <div class="diff-review-list">
                <button
                  v-for="file in reviewFiles"
                  :key="file.path"
                  type="button"
                  class="diff-review-file"
                  :class="{'is-active': isActiveReviewFile(file)}"
                  :title="file.path"
                  data-testid="file-preview-review-row"
                  @click="openReviewFile(file)"
                >
                  <span class="diff-review-name">{{ file.name }}</span>
                  <span class="diff-review-file-stat">
                    <span class="is-add">+{{ file.plusLines }}</span>
                    <span class="is-del">-{{ file.minusLines }}</span>
                  </span>
                  <span v-if="file.dir" class="diff-review-dir">{{ file.dir }}</span>
                </button>
              </div>
            </aside>
          </div>
          <div
            v-if="activeText && showMarkdownPreview"
            class="markdown-preview"
            data-testid="file-markdown-preview"
          >
            <MarkdownRenderer
              :content="activeText.content"
              :is-dark="isDark"
              :reveal-initial="false"
            />
          </div>
          <!-- 图片标签：只渲染一张 <img>，源码/差异/行定位一律不参与；Ctrl/⌘+滚轮或双击缩放 -->
          <div
            v-if="activeImage"
            ref="imageStage"
            class="image-preview"
            :class="{ 'is-zoomed': !imageFit }"
            data-testid="file-image-preview"
            @wheel="handleImageWheel"
            @dblclick="imageFit ? applyImageZoom(1) : resetImageZoom()"
          >
            <img
              v-if="!imageUnreadable"
              :src="activeImage.objectUrl"
              :alt="active?.name ?? ''"
              :style="imageStyle"
              @load="imageNaturalWidth = ($event.target as HTMLImageElement).naturalWidth"
              @error="imageUnreadable = true"
            />
            <div v-else class="preview-placeholder">{{ t('filePreview.imageUnreadable') }}</div>
          </div>
          <CodePreview
            v-show="!!activeText && !(hasEdit && isDiffMode) && !showMarkdownPreview"
            :tabs="tabs" :activeId="activeFileIdResolved" :isDark="isDark"
            :commentedRanges="commentedRanges"
            :editingComment="editingComment"
            @line-menu="openLineMenu"
            @line-comment="editRangeComment"
            @save-comment="saveLineComment"
            @remove-comment="removeLineComment"
            @cancel-comment="editingRange = null"
          />
          <LxSkeleton v-if="active.loading && !active.data" variant="code" :rows="10" :label="t('filePreview.reading')" class="px-4 py-3" />
          <div v-else-if="!active.data" class="preview-placeholder">{{ t('filePreview.noContent') }}</div>
        </template>
        <div v-else class="preview-placeholder">{{ t('filePreview.noOpenFile') }}</div>
      </div>
      <div v-if="hasEdit && currentDiff.truncated && isDiffMode" class="preview-truncated">{{ t('filePreview.diffTruncated') }}</div>
      <!-- 行评论送审栏：只有真的要发的时候才占位，平时不挤压代码区 -->
      <div v-if="activeLineComments.length" class="line-review-bar" data-testid="line-review-bar">
        <span class="line-review-summary">{{ t('filePreview.lineCommentCount', {count: activeLineComments.length}) }}</span>
        <!-- 目标会话用全站唯一下拉外壳；面板贴底，浮层由 LxSelect 自己往上翻 -->
        <div v-if="sessionOptions.length > 1" class="line-review-target-slot">
          <LxSelect
            id="line-review-session"
            data-testid="line-review-session"
            variant="popup"
            align="right"
            triggerClass="line-review-trigger"
            :modelValue="reviewSessionId ?? ''"
            :options="reviewSessionChoices"
            :label="t('filePreview.lineCommentTarget')"
            :isDark="isDark"
            @change="handleReviewSessionChange"
          />
        </div>
        <span v-else class="line-review-target">{{ reviewTargetName }}</span>
        <button
          type="button"
          class="line-review-send"
          data-testid="line-review-send"
          :disabled="reviewSending || reviewSessionId === null"
          @click="sendLineComments"
        >{{ reviewSending ? t('filePreview.lineCommentSending') : t('filePreview.lineCommentSend') }}</button>
      </div>
      <footer v-if="active" class="preview-status">
        <span>{{ active.loading ? t('filePreview.refreshing') : active.error && active.data ? t('filePreview.showLastContent') : active.data?.watchId ? t('filePreview.autoRefresh') : t('filePreview.readOnly') }}</span>
        <!-- 图片没有字符编码，报 mime 才有意义 -->
        <span v-if="active.data">{{ (activeText?.encoding ?? activeImage?.mime) }} · {{ Math.ceil(active.data.size / 1024) }} KB</span>
      </footer>
      <div v-if="activeText?.truncated" class="preview-truncated">{{ t('filePreview.truncated') }}</div>
    </template>
    <!-- 隐藏只暂停显示，页面状态由主进程保留；拖拽时让指针事件留在主页面。滑动期间由 panel 停更原生视图。 -->
    <ProjectPagePreview
      v-show="isPageMode"
      :active="isPageMode && !resizing"
      :sliding="isSliding || resizing"
      :hideTabBar="true"
      :fileTabs="tabs"
      :planTabs="planTabs ?? []"
      :isDark="isDark"
      class="page-preview-frame"
      @openFiles="emit('newTabAction', { type: 'files', tabId: '' })"
      @activateFile="emit('activateTab', `file:${$event}`)"
      @activatePlan="emit('activateTab', `plan:${$event}`)"
    />
    <PlanPreviewView
      v-if="isPlanMode && activePlanTab"
      :key="activePlanTab.id"
      :tab="activePlanTab"
      :isDark="isDark"
      class="plan-preview-frame"
      @insertTip="emit('sendToChat', { prompt: $event })"
    />
    <BackgroundTaskOutputView
      v-if="isTaskMode && activeTaskTab && taskFeed"
      :key="activeTaskTab.id"
      :feed="taskFeed"
      :taskId="activeTaskTab.id"
      class="task-output-frame"
    />
    <WorkflowCanvasView
      v-if="isWorkflowMode && activeWorkflowTab"
      :key="activeWorkflowTab.id"
      :workflowId="activeWorkflowTab.id"
      :sessionId="props.sessionId ?? null"
      :revision="props.workflowRevision ?? 0"
      :judgeRecords="props.workflowJudgeRecords"
      :ensureSession="props.ensureWorkflowSession"
      :initialMode="activeWorkflowTab.initialMode"
      :initialRunId="activeWorkflowTab.initialRunId"
      :focusSeq="activeWorkflowTab.focusSeq"
      :currentSession="props.currentSession"
      :streamHealthState="props.streamHealthState"
      :isDark="isDark"
      class="workflow-canvas-frame"
      @titleChange="emit('workflowTitleChange', {id: activeWorkflowTab.id, title: $event})"
      @created="emit('workflowCreated', $event)"
      @deleted="emit('workflowDeleted', activeWorkflowTab.id)"
      @reconnect="emit('reconnectStream')"
    />
    <NewPreviewTabView
      v-if="isNewMode"
      :fileTabs="tabs"
      :planTabs="planTabs ?? []"
      :isDark="isDark"
      :tabId="activeTargetId"
      class="new-tab-frame"
      @openUrl="emit('newTabAction', { type: 'url', tabId: activeTargetId, url: $event })"
      @openPage="emit('newTabAction', { type: 'page', tabId: activeTargetId })"
      @openFiles="emit('newTabAction', { type: 'files', tabId: activeTargetId })"
      @activateFile="emit('activateTab', `file:${$event}`)"
      @activatePlan="emit('activateTab', `plan:${$event}`)"
    />
      </SlotOutlet>
      <!-- 常驻层：内容区只渲染当前激活标签（切走即卸载），跨标签的编辑态挂这里，插件自己 v-show -->
      <div class="panel-overlay" data-slot="preview-panel-overlay">
        <SlotOutlet name="preview.panel.overlay" kind="list" :owner="overlaySlotProps" />
      </div>
      </div>
      <SlotOutlet
        v-if="showTree"
        name="conversation.workspace.fileTree"
        kind="single"
        :owner="{ sessionId: props.sessionId, activePath: active?.request.path ?? '' }"
      >
        <WorkspaceFileTree
          :sessionId="props.sessionId"
          :activePath="active?.request.path ?? ''"
          class="panel-tree"
          @toggleTree="emit('toggleTree')"
        />
      </SlotOutlet>
    </div>
  </div>
  <!-- 菜单放在 aside 内部（Teleport 到 body）：面板根节点必须只有一个，否则父级传 class/listener 会告警 -->
  <PreviewTabContextMenu
    v-if="tabMenu"
    :key="`${tabMenu.tab.key}@${tabMenu.x},${tabMenu.y}`"
    :x="tabMenu.x"
    :y="tabMenu.y"
    :is-dark="isDark"
    :tab="tabMenu.tab"
    :tabs="effectiveTabs"
    :session-id="props.sessionId ?? null"
    @close="tabMenu = null"
    @close-tab="closeUnifiedTab($event); tabMenu = null"
    @close-others="closeOtherTabs"
    @close-all="closeAllTabs"
    @copy-path="copyTabPath"
  />
  <CodeLineMenu
    v-if="lineMenu"
    :key="`line@${lineMenu.line}:${lineMenu.range.start}-${lineMenu.range.end}@${lineMenu.x},${lineMenu.y}`"
    :x="lineMenu.x"
    :y="lineMenu.y"
    :is-dark="isDark"
    :line="lineMenu.line"
    :range="lineMenu.range"
    :has-comment="!!existingCommentForMenu(lineMenu)"
    :selection-text="lineMenu.selectionText"
    @close="lineMenu = null"
    @ask-ai="askAiFromLineMenu"
    @edit-comment="editLineComment"
    @copy-line="copyLineText"
    @copy-link="copyLineLocation"
  />
  </aside>
</template>

<style scoped>
/*
 * 预览面板配色令牌（唯一来源）：面板与两个子视图（ProjectPagePreview / PlanPreviewView）
 * 一律消费这组变量，禁止在组件里再写字面色值。
 *  - `--file-*`：面板表面 / 分隔线 / 弱化文字（中性灰阶）
 *  - `--file-ink*`：强调面（主按钮、选中胶囊），亮色是深墨，暗色反转成浅墨
 *  - `--file-focus`：键盘焦点环，取中性灰（历史上这里曾是 indigo，与面板中性色语言冲突）
 * 子视图挂在面板外时（独立挂载 / 冒烟）用 var() 的第二参数兜底亮色值。
 */
.file-preview-panel {
  /* 顶部让位：面板表面（背景 + border-left）铺到窗口顶，画布从条带下方开始（见 .panel-canvas） */
  padding-top: var(--lx-titlebar-height, 0px);
  /* 面板中性墨色的唯一映射层：取值全在 tokens.source.ts 的 preview-* 令牌里，主题包可覆盖 */
  --file-bg: var(--lx-preview-surface);
  --file-muted: var(--lx-preview-muted);
  --file-line: var(--lx-preview-line);
  --file-tab: var(--lx-preview-tab);
  --file-ink: var(--lx-preview-ink);
  --file-ink-hover: var(--lx-preview-ink-hover);
  --file-ink-contrast: var(--lx-preview-ink-contrast);
  --file-focus: var(--lx-preview-focus);
  position: relative; flex: none; height: 100%; width: 0; min-width: 0; overflow: hidden; color: var(--file-ink-hover); background: var(--file-bg); border-left: 1px solid var(--file-line); transition: width 240ms cubic-bezier(0.16, 1, 0.3, 1); }
/* 拖动调宽是实时输入，不能有过渡；滑动结束后面板也可能立刻再拖，所以过渡只在非拖动态生效。 */
.file-preview-panel.is-resizing { transition: none; }
/* 收起时总宽度为 0：边框宽度也得归零，否则左侧会留一条 1px 的布局占位。 */
.file-preview-panel.is-closed { border-left-width: 0; }
/* 画布固定宽度：内容的排版宽度与"外壳当前宽度"解耦，宽度动画只推进裁切窗口。 */
.panel-canvas { position: absolute; top: var(--lx-titlebar-height, 0px); right: 0; bottom: 0; width: var(--lx-preview-canvas-w, 540px); display: flex; flex-direction: column; height: auto; overflow: hidden; }
/* 明暗不再在这里切一套字面色：preview-* 令牌随文档主题翻转，is-dark 只留给插件/冒烟当锚点。 */
/* 最大化不再切 position: absolute —— 绝对定位没法参与宽度过渡（会瞬间跳位），只保留层级与描边。 */
.file-preview-panel.is-maximized { z-index: 40; }
.resize-handle { position: absolute; top: 0; bottom: 0; left: 0; width: 8px; cursor: col-resize; z-index: 5; touch-action: none; }
.resize-handle:hover, .resize-handle:focus-visible { background: var(--file-line); }
.preview-topbar { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 7px 10px; border-bottom: 1px solid var(--file-line); min-height: 44px; box-sizing: border-box; }
/* 允许换行：目录树展开后内容列变窄，标题与一排按钮挤一行会把文件名压成省略号 */
.preview-toolbar { flex-wrap: wrap; row-gap: 8px; }
.preview-toolbar, .preview-status { display: flex; align-items: center; justify-content: space-between; gap: 12px; padding: 12px 16px; }
/* 行评论送审栏：与状态栏同一层留白语言，但有评论时自己是一整行 */
.line-review-bar { display: flex; align-items: center; gap: 8px; padding: 8px 16px; border-top: 1px solid var(--file-line); font-size: var(--lx-font-size-sm, 12.5px); }
.line-review-summary { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--file-ink); }
.line-review-target { flex: none; max-width: 40%; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: var(--file-muted); }
.line-review-target-slot { flex: 0 1 auto; min-width: 0; max-width: 42%; }
/* LxSelect 的触发器尺寸由面板收口：条形高度比默认 h-8 更紧，标题超长必须省略而不是撑破 */
.line-review-target-slot :deep(.line-review-trigger) {
  height: 26px;
  max-width: 100%;
  padding: 0 8px;
  border-radius: 8px;
  font-size: var(--lx-font-size-sm, 12.5px);
}
.line-review-target-slot :deep(.line-review-trigger > span) { min-width: 0; }
.line-review-send { flex: none; padding: 5px 12px; border-radius: 8px; background: var(--file-ink); color: var(--file-ink-contrast); font-size: var(--lx-font-size-sm, 12.5px); }
.line-review-send:disabled { opacity: .5; cursor: default; }
/* 内容列 + 右侧目录树：树只改自己的列宽，不动面板宽度，也不参与收起动画 */
.panel-body { display: flex; flex: 1 1 0%; min-height: 0; min-width: 0; }
.panel-main { display: flex; flex-direction: column; flex: 1 1 0%; min-height: 0; min-width: 0; position: relative; }
/* 常驻层：绝对定位盖住内容列，本身不吃指针事件；插件根元素自己开回 pointer-events: auto */
.panel-overlay { position: absolute; inset: 0; z-index: 1; pointer-events: none; }
.panel-tree { flex: none; }
.mode-switch { display: flex; gap: 2px; padding: 2px; margin-right: 4px; border: 1px solid var(--file-line); border-radius: 8px; }
.mode-switch button[aria-pressed='true'] { background: var(--file-tab); font-weight: 600; }
.unified-tabs-scroll { display: flex; align-items: center; gap: 6px; flex: 1 1 0%; min-width: 0; overflow-x: auto; scrollbar-width: none; }
.unified-tabs-scroll::-webkit-scrollbar { display: none; }
.unified-tab { display: inline-flex; align-items: center; gap: 2px; max-width: 170px; flex-shrink: 0; border-radius: 9999px; padding: 2px 4px 2px 6px; color: var(--file-muted); border: 1px solid transparent; transition: background-color 150ms ease, color 150ms ease, border-color 150ms ease; }
.unified-tab:hover { background: var(--file-tab); color: inherit; }
.unified-tab.is-active { background: var(--file-tab); color: inherit; border-color: var(--file-line); font-weight: 500; }
.unified-tab-btn { display: flex; align-items: center; gap: 6px; min-width: 0; padding: 3px 4px; border-radius: 9999px; font-size: var(--lx-font-size-sm, 12.5px); }
.unified-tab-btn:hover { background: transparent; }
.unified-tab-icon, .unified-tab-favicon { width: 14px; height: 14px; flex-shrink: 0; }
.unified-tab-favicon { border-radius: 3px; object-fit: contain; }
.unified-tab-spinner { width: 13px; height: 13px; flex-shrink: 0; border-radius: 9999px; border: 1.5px solid var(--file-line); border-top-color: var(--file-ink); animation: lx-tab-spin 0.8s linear infinite; }
@keyframes lx-tab-spin { to { transform: rotate(360deg); } }
.unified-tab-title { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.unified-tab-close { display: grid; place-items: center; width: 18px; height: 18px; padding: 0; border-radius: 9999px; font-size: var(--lx-font-size-md, 13px); line-height: 1; color: var(--file-muted); flex-shrink: 0; }
.unified-tab-close:hover { background: var(--file-line); color: inherit; }
.new-tab-btn { display: grid; place-items: center; width: 26px; height: 26px; padding: 0; border-radius: 9999px; font-size: var(--lx-font-size-2xl, 16px); line-height: 1; color: var(--file-muted); flex-shrink: 0; }
.new-tab-btn:hover { background: var(--file-tab); color: inherit; }
.topbar-icon-btn { display: grid; place-items: center; width: 28px; height: 28px; padding: 0; border-radius: 8px; color: var(--file-muted); }
.topbar-icon-btn:hover { background: var(--file-tab); color: inherit; }
/* 页面/设计/计划/新标签页正文根元素：占满面板剩余高度 */
.page-preview-frame, .plan-preview-frame, .task-output-frame, .workflow-canvas-frame, .new-tab-frame, .file-browser-frame { flex: 1 1 0%; min-height: 0; min-width: 0; }
.topbar-actions, .toolbar-actions { display: flex; align-items: center; gap: 4px; flex-shrink: 0; }
button { cursor: pointer; color: inherit; background: transparent; border: 0; border-radius: 6px; padding: 5px 7px; font-size: var(--lx-font-size-md); }
button:hover { background: var(--file-tab); }
button:focus-visible { outline: 2px solid var(--file-focus); outline-offset: -2px; }
button:disabled { opacity: .4; cursor: default; }
.preview-toolbar { align-items: flex-start; flex-wrap: wrap; padding-bottom: 14px; }
.file-heading { display: flex; flex-direction: column; gap: 5px; min-width: 0; flex: 1 1 140px; }
.file-heading strong { font-size: var(--lx-font-size-xl); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.file-heading > span { font-size: var(--lx-font-size-sm); color: var(--file-muted); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.code-preview { flex: 1; min-height: 0; overflow: hidden; }
/*
 * 图片视图：默认「适应窗口」。
 * 用 flex 而不是 grid —— 百分比 max-height 要相对**有确定高度**的容器解析，grid 的自动轨道
 * 会让它退化成 none，图直接被裁掉一半（2026-11-29 实际踩到）。
 */
.image-preview {
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: hidden;
  padding: 12px;
  box-sizing: border-box;
  background-color: color-mix(in srgb, var(--file-line) 20%, transparent);
}
.image-preview img {
  display: block;
  /*
   * 必须是 flex:none。img 是 flex item，默认 `flex-shrink:1` 且 `min-width:auto` 按固有宽度解析：
   * 内联 width 一旦大于容器就被压回容器宽、小于原图又被固有宽度顶住 —— 放大/缩小两端都被吞掉，
   * 只剩标签上的百分比在变（2026-12 用户实际踩到）。
   */
  flex: none;
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
}
/*
 * 放大档：容器可滚动，但**不能用 align-items/justify-content 居中** —— 内容超出容器时
 * 居中对齐会把左上角推到滚动区之外，永远滚不到。所以交给 img 的 `margin:auto`：
 * 小于容器时自动外边距吸收剩余空间（居中），大于容器时 auto 归零，从左上起排且能滚到四角。
 */
.image-preview.is-zoomed {
  overflow: auto;
  align-items: flex-start;
  justify-content: flex-start;
}
.image-preview.is-zoomed img {
  margin: auto;
}
.image-zoom {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}
.image-zoom button {
  min-width: 26px;
  padding: 2px 6px;
  line-height: 1.2;
}
.image-zoom button[data-testid='file-preview-zoom-label'] {
  min-width: 52px;
  font-variant-numeric: tabular-nums;
}
.markdown-preview { height: 100%; overflow: auto; padding: 16px 20px; box-sizing: border-box; }
.preview-placeholder { height: 100%; display: grid; place-items: center; font-size: var(--lx-font-size-lg); color: var(--file-muted); }
.preview-error { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 10px 16px; font-size: var(--lx-font-size-md); color: #dc2626; background: #ef444410; }
.preview-status { font-size: var(--lx-font-size-sm); color: var(--file-muted); padding: 9px 14px; border-top: 1px solid var(--file-line); }
.preview-truncated { padding: 6px 14px; font-size: var(--lx-font-size-sm); color: #b45309; background: #f59e0b10; }
/* 档位说明条：只解释「这份差异属于哪一轮」，不承载交互。 */
.diff-note { padding: 6px 14px; font-size: var(--lx-font-size-sm); color: var(--file-muted); border-bottom: 1px solid var(--file-line); }
/* 差异视图：行号列定宽右对齐并带分隔线，增删行区分淡色背景与指示符，正文走规范代码字体与语法高亮。 */
.diff-preview {
  overflow: auto;
  font-family: var(--font-lx-code, 'JetBrains Mono', 'Cascadia Mono', 'Fira Code', 'SF Mono', Consolas, Menlo, Monaco, 'Courier New', monospace);
  font-size: 13px;
  line-height: 1.6;
  tab-size: 4;
  -moz-tab-size: 4;
}/*
 * 差异工作台：左列差异正文，右列同轮改动文件列表。
 * 两列各自滚动 —— 差异区可横向滚，列表只纵向滚，谁都别拖着对方动。
 */
.diff-workbench { display: flex; height: 100%; min-height: 0; }
/*
 * 左列纵向分两段：说明条按内容高度，正文吃掉剩余高度。
 * 说明条必须在这一层而不是滚动区里：块级元素宽度按包含块（面板宽度）算，
 * 放进 `.diff-preview` 后宽行一横向滚动就把它整条推到左边，下边框只在首屏宽度上留一截。
 */
.diff-main { flex: 1 1 auto; min-width: 0; min-height: 0; display: flex; flex-direction: column; }
.diff-main > .diff-note { flex: none; }
.diff-main > .diff-preview { flex: 1 1 auto; min-height: 0; }
/* 右列按比例给宽：面板拉到最宽时不浪费，缩到最小还留得住文件名 */
.diff-review {
  flex: none;
  width: clamp(180px, 32%, 260px);
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-left: 1px solid var(--file-line);
  font-family: inherit;
  font-size: var(--lx-font-size-sm, 12.5px);
}
.diff-review-head {
  flex: none;
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 8px 12px 6px;
  border-bottom: 1px solid var(--file-line);
  color: var(--file-muted);
}
.diff-review-title { font-weight: 600; color: var(--file-ink-hover); }
.diff-review-count { flex: 1 1 auto; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.diff-review-total, .diff-review-file-stat { flex: none; display: inline-flex; gap: 6px; font-variant-numeric: tabular-nums; }
.diff-review .is-add { color: var(--lx-diff-add-ink, #22c55e); }
.diff-review .is-del { color: var(--lx-diff-del-ink, #ef4444); }
.diff-review-list { flex: 1 1 auto; min-height: 0; overflow-y: auto; padding: 6px 8px 10px; }
/*
 * 一行一个文件：上行「文件名 …… 增删」，下行目录。
 * 目录常常比文件名长得多，独占一行才不会把文件名挤成省略号。
 */
.diff-review-file {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  grid-template-areas: 'name stat' 'dir dir';
  gap: 0 8px;
  width: 100%;
  padding: 5px 8px;
  border-radius: 6px;
  text-align: left;
  color: var(--file-ink);
}
.diff-review-file:hover { background: var(--file-tab); }
.diff-review-file.is-active { background: var(--file-line); color: var(--file-ink-hover); font-weight: 600; }
.diff-review-name { grid-area: name; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.diff-review-file-stat { grid-area: stat; font-size: var(--lx-font-size-xs, 11.5px); }
.diff-review-dir {
  grid-area: dir;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--lx-font-size-xs, 11.5px);
  color: var(--file-muted);
}
.diff-lines { min-width: max-content; }
/*
 * 行高必须有下限：行号为空的失配行、正文为空的行都撑不出行高，整行会塌成 0 高直接消失，
 * 行号列的分隔竖线也跟着断缺口。`lh` 就是一行行高，与 .diff-preview 的 line-height 一致。
 */
.diff-line { display: flex; align-items: stretch; min-height: 1lh; white-space: pre; }
.diff-line:hover { background-color: rgba(128, 128, 128, 0.05); }
.diff-line.is-add { background: var(--lx-diff-add-bg, rgba(34, 197, 94, 0.12)); }
.diff-line.is-del { background: var(--lx-diff-del-bg, rgba(239, 68, 68, 0.12)); }
.diff-no {
  flex: none;
  width: 50px;
  padding-right: 10px;
  text-align: right;
  font-variant-numeric: tabular-nums;
  opacity: .45;
  user-select: none;
  border-right: 1px solid var(--file-line);
  margin-right: 8px;
}
.diff-sigil {
  flex: none;
  width: 16px;
  text-align: center;
  user-select: none;
  font-weight: 600;
  color: var(--file-muted);
}
.diff-text { flex: 1 1 auto; padding-right: 16px; min-width: 0; }

/*
 * 语法高亮配色不在这里：差异视图的每一行由 `utils/codeHighlight.ts` 整份切片后内联下发颜色，
 * 与源码视图（Monaco 主题）同源。CSS 只管版式，明暗两套不必各写一遍选择器。
 */
/*
 * 窄窗口（<=900px）没有专属布局：面板恒为弹性兄弟，宽度交给 `clampWidth` 夹到
 * 「行宽 - 对话列最小宽」，800 宽时自然收到 400 上下，对话列照样可用。
 *
 * 曾经这里写 `position:absolute; inset:0; width:100% !important` 并用 `display:none` 藏掉
 * resize-handle：`!important` 会连收起态的内联 `width:0` 一起压掉，而面板是「常驻挂载 + 
 * width 动画」——于是窄窗里点关闭什么都不变，面板永远盖着对话列，拖拽手柄又没了，
 * 两个退路全断。窄屏想要整行看预览请用最大化（`default-maximized` 已默认开启），
 * 那条路有状态、可以还原，也不会和收起动画争宽度。
 */
</style>
