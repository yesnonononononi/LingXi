import type {ComputedRef, InjectionKey, Ref} from 'vue';

export type PreviewPanelMode = 'file' | 'page';
export type ProjectPageRejectReason = 'empty' | 'malformed' | 'protocol' | 'credentials';
export type ProjectPageUrlResult = {ok: true; url: string; origin: string} | {ok: false; reason: ProjectPageRejectReason};
export type ProjectPageLoadState = 'idle' | 'loading' | 'loaded' | 'timeout' | 'failed' | 'stopped';

/** 标签身份与浏览状态来自主进程，不能由前端构造替代实例。 */
export interface ProjectPageTab {
  id: string;
  url: string;
  title: string;
  favicon: string;
  loadState: ProjectPageLoadState;
  isLoading: boolean;
  errorCode: number;
  errorDescription: string;
  canGoBack: boolean;
  canGoForward: boolean;
  agentGlowActive?: boolean;
  agentBusy?: boolean;
  agentPaused?: boolean;
  agentWaitingUser?: boolean;
}

/** 版本号保证事件与操作回执乱序到达时不会回退状态。 */
export interface ProjectPageState {
  generation: number;
  revision: number;
  activeTabId: string;
  tabs: ProjectPageTab[];
}

export type ProjectPageAction = 'sync' | 'create' | 'activate' | 'close-tab' | 'navigate' | 'back' | 'forward' | 'reload' | 'stop' | 'close' | 'show-with-agent' | 'dismiss-agent-glow' | 'pause-agent' | 'resume-agent' | 'open-bookmarks' | 'close-bookmarks';

export interface ProjectPageBookmarkItem {
  url: string;
  title: string;
  favicon?: string;
}

export interface ProjectPageBookmarksLabels {
  title: string;
  emptyText: string;
  removeLabel: string;
}

export interface ProjectPageBookmarksAnchor {
  right: number;
  top: number;
}

export interface ProjectPageBookmarksActionEvent {
  type: 'bookmarks-action';
  generation: number;
  action: 'open' | 'remove' | 'close';
  url?: string;
}

export interface ProjectPageHudOverlayChoiceQuestion {
  toolCallId: string;
  version?: string | null;
  question: string;
  options: string[];
  canAnswer?: boolean;
}

export type ProjectPageHudOverlayPayload =
  | {
      kind: 'BROWSER_WAIT_USER';
      toolCallId: string;
      conversationId: string;
      version?: string | null;
      title: string;
      canApprove?: boolean;
      canReject?: boolean;
    }
  | {
      kind: 'CHOICE';
      conversationId: string;
      responseId?: string;
      batch?: boolean;
      questions: ProjectPageHudOverlayChoiceQuestion[];
    }
  | {
      kind: 'BROWSER';
      toolCallId: string;
      conversationId: string;
      version?: string | null;
      title: string;
      target?: string;
      canApprove?: boolean;
      canReject?: boolean;
    };

export type ProjectPageHudActionPayload =
  | {
      kind: 'BROWSER_WAIT_USER';
      action: 'APPROVE' | 'REJECT';
      toolCallId: string;
      conversationId: string;
      version?: string | null;
      text?: string;
    }
  | {
      kind: 'CHOICE';
      action: 'ANSWER';
      toolCallId: string;
      conversationId: string;
      version?: string | null;
      text: string;
    }
  | {
      kind: 'CHOICE_BATCH';
      conversationId: string;
      responseId: string;
      answers: Array<{toolCallId: string; expectedVersion?: string | number | null; text: string}>;
    }
  | {
      kind: 'BROWSER';
      action: 'APPROVE' | 'REJECT';
      toolCallId: string;
      conversationId: string;
      version?: string | null;
    };

export interface ProjectPageHudActionEvent {
  type: 'hud-action';
  generation: number;
  tabId: string;
  payload: ProjectPageHudActionPayload;
}
/** 原生右键菜单文案。原生 Menu 没有 i18n 运行时，只能由渲染层按当前语言推送。 */
export interface ProjectPageMenuLabels {
  showWithAgent: string;
  showWithAgentWithSelection: string;
  back: string;
  forward: string;
  reload: string;
}

export interface ProjectPageCommandRequest {
  generation: number;
  action: ProjectPageAction;
  tabId?: string;
  url?: string;
  selectionText?: string;
  anchor?: ProjectPageBookmarksAnchor;
  bookmarks?: ProjectPageBookmarkItem[];
  labels?: ProjectPageBookmarksLabels;
  isDark?: boolean;
}

export interface ShowWithAgentPayload {
  tabId: string;
  url: string;
  title?: string;
  selectionText?: string;
  /** 主进程回传的 PNG 字节；必须是 ArrayBuffer 支撑（Blob 构造要求），不是 SharedArrayBuffer。 */
  imageBuffer: Uint8Array<ArrayBuffer>;
  /** 主进程提取的页面实时 DOM HTML（可能为空字符串）。 */
  html?: string;
}

/** 坐标使用主页面 CSS 像素，主进程负责按缩放比例转换。 */
export interface ProjectPageLayout {
  visible: boolean;
  bounds: {x: number; y: number; width: number; height: number};
}
export interface ProjectPageLayoutRequest extends ProjectPageLayout { generation: number; }
export interface ProjectPageAgentHudRequest {
  tabId?: string;
  active?: boolean;
  x?: number;
  y?: number;
  phase?: string;
  label?: string;
  pulse?: boolean;
  instant?: boolean;
  /** 结束本轮浏览器操控生命周期：关闭指针、光晕、锁栏并唤醒挂起态。 */
  releaseControl?: boolean;
  /** 浏览器内可拖动悬浮互动卡载荷；传 null 清空浮卡，缺省不改动。 */
  overlay?: ProjectPageHudOverlayPayload | null;
  /** 同步宿主明暗主题给悬浮互动卡。 */
  isDark?: boolean;
  /** 宿主提交决策失败时复位悬浮卡提交中状态，恢复按钮可点击。 */
  resetSubmitting?: boolean;
}
export type ProjectPageIpcResult<T> = {ok: true; data: T} | {ok: false; error: string};

/** ChatView 持有唯一实例，面板只渲染主进程状态与本地地址草稿。 */
export interface ProjectPagePreviewApi {
  readonly open: Ref<boolean>;
  readonly tabs: Ref<ProjectPageTab[]>;
  readonly activeTabId: Ref<string>;
  readonly activeTab: ComputedRef<ProjectPageTab | undefined>;
  readonly addressInput: ComputedRef<string>;
  readonly committedUrl: ComputedRef<string>;
  readonly loadState: ComputedRef<ProjectPageLoadState>;
  readonly generation: Ref<number>;
  readonly addressError: Ref<string>;
  readonly statusText: ComputedRef<string>;
  readonly diagnoseText: ComputedRef<string>;
    /**
   * 打开地址。`options.reuseTab=false` 表示「打开一个网页」（书签）：不就地覆盖当前标签，
   * 由主进程判定复用空白/同址标签还是新开；缺省为就地导航（地址栏回车）。
   */
  openAddress: (address?: string, options?: {reuseTab?: boolean}) => void;
  updateAddress: (value: string) => void;
  createTab: () => void;
  activateTab: (id: string) => void;
  closeTab: (id: string) => void;
  goBack: () => void;
  goForward: () => void;
  reload: () => void;
  stop: () => void;
  showWithAgent: (tabId?: string, selectionText?: string) => void;
  dismissAgentGlow: (tabId?: string) => void;
  pauseAgent: (tabId?: string) => void;
  resumeAgent: (tabId?: string) => void;
  openBookmarksOverlay?: (payload: {
    anchor: ProjectPageBookmarksAnchor;
    bookmarks: ProjectPageBookmarkItem[];
    labels: ProjectPageBookmarksLabels;
    isDark: boolean;
  }) => Promise<boolean>;
  closeBookmarksOverlay?: () => void;
  onBookmarksAction?: (handler: (event: ProjectPageBookmarksActionEvent) => void) => () => void;
  onHudAction?: (handler: (event: ProjectPageHudActionEvent) => void) => () => void;
  /**
   * 收起面板：只让原生视图让位，主进程里的标签、登录态与表单仍在，重开即恢复。
   *
   * <p>与文件标签的收起语义对齐（`useFilePreview.fileTabs` 收起后也不清空）。</p>
   */
  hide: () => void;
  /**
   * 销毁会话：标签实例与主进程状态一起释放，代次前进一代。
   *
   * <p>只用于隔离边界（切换会话 / 工作区）与宿主卸载；用户点面板 ✕ 属于收起，必须走 {@link hide}，
   * 否则「收起再打开」会丢掉正在浏览的网页。</p>
   */
  close: () => void;
  updateLayout: (layout: ProjectPageLayout) => void;
  applyState: (state: ProjectPageState) => void;
}
export const PROJECT_PAGE_PREVIEW_KEY: InjectionKey<ProjectPagePreviewApi> = Symbol('project-page-preview');
