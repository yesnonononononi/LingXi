/** 主进程管理标签与加载，前端只保存每个标签尚未提交的地址草稿。 */
import {computed, getCurrentInstance, onBeforeUnmount, reactive, ref, watch} from 'vue';
import {t, useI18n} from '../i18n';
import type {DesktopProjectPageAPI} from '../utils/platform';
import {useUserConfigStore} from '../stores/userConfigStore';
import {buildSearchEngineUrl, type BrowserSearchEngine} from '../types/browserSettings';
import type {
    ProjectPageBookmarkItem,
    ProjectPageBookmarksActionEvent,
    ProjectPageBookmarksAnchor,
    ProjectPageBookmarksLabels,
    ProjectPageCommandRequest,
    ProjectPageHudActionEvent,
    ProjectPageLayout,
    ProjectPageLoadState,
    ProjectPagePreviewApi,
    ProjectPageRejectReason,
    ProjectPageState,
    ProjectPageTab,
    ProjectPageUrlResult
} from '../types/projectPagePreview';

const REJECT_KEYS: Record<ProjectPageRejectReason, string> = {
  empty: 'projectPagePreview.rejectEmpty', malformed: 'projectPagePreview.rejectMalformed',
  protocol: 'projectPagePreview.rejectProtocol', credentials: 'projectPagePreview.rejectCredentials',
};
const STATE_KEYS: Record<ProjectPageLoadState, string> = {
  idle: 'projectPagePreview.statusIdle', loading: 'projectPagePreview.statusLoading', loaded: 'projectPagePreview.statusLoaded',
  timeout: 'projectPagePreview.statusTimeout', failed: 'projectPagePreview.statusFailed', stopped: 'projectPagePreview.statusStopped',
};
const FAILURE_HINT_KEYS: Record<number, string> = {
  [-27]: 'projectPagePreview.failureBlockedByResponse', [-102]: 'projectPagePreview.failureConnectionRefused',
  [-118]: 'projectPagePreview.failureConnectionTimeout', [-101]: 'projectPagePreview.failureConnectionReset',
  [-105]: 'projectPagePreview.failureNameNotResolved', [-202]: 'projectPagePreview.failureCertificate', [-200]: 'projectPagePreview.failureCertificate',
};

const SCHEME_RE = /^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//;
const LOCAL_HOST_RE = /^(localhost|127\.\d+\.\d+\.\d+|\d{1,3}(?:\.\d{1,3}){3}|\[[0-9a-fA-F:]+\])(?::\d+)?(?:[/?#].*)?$/i;
const DOMAIN_LIKE_RE = /^[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+(?::\d+)?(?:[/?#].*)?$/;

export function resolveProjectPageInput(
  input: string,
  searchConfig?: {searchEngine: BrowserSearchEngine; customSearchUrl?: string},
): ProjectPageUrlResult {
  const raw = typeof input === 'string' ? input.trim() : '';
  if (!raw) {
    return {ok: false, reason: 'empty'};
  }
  if (SCHEME_RE.test(raw)) {
    return validateProjectPageUrl(raw);
  }
  if (!/\s/.test(raw)) {
    if (LOCAL_HOST_RE.test(raw)) {
      return validateProjectPageUrl(`${['http', '://'].join('')}${raw}`);
    }
    if (DOMAIN_LIKE_RE.test(raw)) {
      return validateProjectPageUrl(`${['https', '://'].join('')}${raw}`);
    }
  }
  const searchUrl = buildSearchEngineUrl(
    raw,
    searchConfig?.searchEngine ?? 'bing',
    searchConfig?.customSearchUrl,
  );
  return validateProjectPageUrl(searchUrl);
}

export function validateProjectPageUrl(input: string): ProjectPageUrlResult {
  const raw = typeof input === 'string' ? input.trim() : '';
  if (!raw) {
    return {ok: false, reason: 'empty'};
  }
  let parsed: URL;
  try {
    parsed = new URL(raw);
  } catch {
    return {ok: false, reason: 'malformed'};
  }
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return {ok: false, reason: 'protocol'};
  }
  if (parsed.username || parsed.password) {
    return {ok: false, reason: 'credentials'};
  }
  return {ok: true, url: parsed.toString(), origin: parsed.origin};
}

function getBridge(): DesktopProjectPageAPI | undefined {
  return typeof window === 'undefined' ? undefined : window.desktopAPI?.projectPage;
}

export function useProjectPagePreview(): ProjectPagePreviewApi {
  const open = ref(false);
  const tabs = ref<ProjectPageTab[]>([]);
  const activeTabId = ref('');
  const generation = ref(0);
  const addressError = ref('');
  const drafts = reactive<Record<string, string>>({});
  const initialDraft = ref('');
  const activeTab = computed(() => tabs.value.find(tab => tab.id === activeTabId.value));
  const committedUrl = computed(() => activeTab.value?.url ?? '');
  const addressInput = computed(() => activeTabId.value ? drafts[activeTabId.value] ?? committedUrl.value : initialDraft.value);
  const loadState = computed(() => activeTab.value?.loadState ?? 'idle');
  let revision = 0;
  let unsubscribe: (() => void) | undefined;
  let unsubscribeEnsureOpen: (() => void) | undefined;
  const bookmarksActionHandlers = new Set<(event: ProjectPageBookmarksActionEvent) => void>();
  const hudActionHandlers = new Set<(event: ProjectPageHudActionEvent) => void>();
  /**
   * 主进程是否仍持有当前代次的会话。
   *
   * <p>收起（{@link hide}）不改变它，只有 {@link close} 才置 false。
   * 这条标志是「收起不换代」的唯一判据：旧实现每次 open 都让 generation 前进，
   * 主进程见代次前进就销毁全部标签，于是点 ✕ 收起再打开必丢正在浏览的网页。</p>
   */
  let sessionAlive = false;
  let layout: ProjectPageLayout = {visible: false, bounds: {x: 0, y: 0, width: 0, height: 0}};
  const {locale} = useI18n();

  /**
   * 把当前语言的右键菜单文案推给主进程。
   *
   * <p>内嵌网页的 context-menu 只能在主进程弹原生 Menu，那里没有 i18n 运行时；
   * 所以文案真源仍留在 i18n 字典，这里只负责按语言同步过去，切换语言立即重推。</p>
   */
  const syncMenuLabels = (): void => {
    const setLabels = getBridge()?.setLabels;
    if (!setLabels) return;
    void setLabels({
      showWithAgent: t('projectPagePreview.showWithAgent'),
      showWithAgentWithSelection: t('projectPagePreview.menuShowWithAgentSelection'),
      back: t('projectPagePreview.back'),
      forward: t('projectPagePreview.forward'),
      reload: t('projectPagePreview.reload'),
    }).catch(() => undefined);
  };
  watch(locale, syncMenuLabels, {immediate: true});
  // 主进程只在「浏览器这一代还没露过面」时才推这条：用户收起面板后 agent 在后台跑，
  // 这里不会被叫醒。别在这里补「总是展开」之类的逻辑，那是视觉打扰；
  // 单轮首次调用内置浏览器工具的自动展开由 browserAgentHud 的 onFirstBrowserTool 单独负责。
  unsubscribeEnsureOpen = getBridge()?.onEnsureOpen?.(() => {
    if (!open.value) open.value = true;
  });

  const applyState = (state: ProjectPageState): void => {
    if (!sessionAlive || state.generation !== generation.value || state.revision <= revision) return;
    for (const tab of state.tabs) {
      const previous = tabs.value.find(item => item.id === tab.id);
      // 导航只更新未编辑的输入，后台标签也各自保留草稿。
      if (drafts[tab.id] === undefined || drafts[tab.id] === previous?.url) {
        drafts[tab.id] = !activeTabId.value && tab.id === state.activeTabId && !tab.url ? initialDraft.value : tab.url;
      }
    }
    for (const id of Object.keys(drafts)) if (!state.tabs.some(tab => tab.id === id)) delete drafts[id];
    revision = state.revision;
    tabs.value = state.tabs;
    activeTabId.value = state.activeTabId;
  };
  const reportError = (attempt: number, error: unknown): void => {
    if (open.value && generation.value === attempt) addressError.value = error instanceof Error ? error.message : String(error);
  };
  const updateLayout = (value: ProjectPageLayout): void => {
    // 可见性请求只对打开着的会话有效；**隐藏**指令必须透传，否则收起后原生视图会留在屏幕上盖住界面。
    const applicable = open.value || !value.visible;
    // 隐藏通知常带 0 尺寸（卸载 / 收起 / 弹窗遮挡），不能让它覆盖最后一次真实位置：
    // 重开时若只能靠下一帧 ResizeObserver 重新量尺寸，窗口被隐藏或 rAF 被节流时就恢复不出来。
    const keepSentBounds = value.visible || (value.bounds.width > 0 && value.bounds.height > 0);
    if (applicable) layout = keepSentBounds ? value : {...layout, visible: value.visible};
    const bridge = getBridge();
    if (!bridge || !applicable) return;
    const attempt = generation.value;
    void bridge.layout({...layout, generation: attempt}).then(result => {
      if (!result.ok) reportError(attempt, result.error);
    }).catch(error => reportError(attempt, error));
  };
  const handleEvent = (payload: unknown): void => {
    if (payload && typeof payload === 'object' && (payload as ProjectPageBookmarksActionEvent).type === 'bookmarks-action') {
      const event = payload as ProjectPageBookmarksActionEvent;
      if (event.generation === generation.value) {
        for (const handler of bookmarksActionHandlers) handler(event);
      }
      return;
    }
    if (payload && typeof payload === 'object' && (payload as ProjectPageHudActionEvent).type === 'hud-action') {
      const event = payload as ProjectPageHudActionEvent;
      if (event.generation === generation.value) {
        for (const handler of hudActionHandlers) handler(event);
      }
      return;
    }
    applyState(payload as ProjectPageState);
  };
  const execute = (request: Omit<ProjectPageCommandRequest, 'generation'>): void => {
    const bridge = getBridge();
    if (!bridge || !open.value) return;
    const attempt = generation.value;
    addressError.value = '';
    try {
      unsubscribe ??= bridge.onEvent(handleEvent);
      void bridge.command({...request, generation: attempt}).then(result => {
        if (!result.ok) reportError(attempt, result.error);
        else {
          applyState(result.data);
          if (open.value && generation.value === attempt) updateLayout(layout);
        }
      }).catch(error => reportError(attempt, error));
    } catch (error) { reportError(attempt, error); }
  };
  watch(open, value => {
    if (!value) return;
    // 只有真正销毁过（close）才开新的一代；收起再打开沿用同一代，主进程据此保留全部标签。
    if (!sessionAlive) {
      generation.value += 1;
      sessionAlive = true;
    }
    revision = 0;
    // 重开时先按上次量到的位置亮出来，随后的 ResizeObserver 观测再校正。
    layout = {...layout, visible: true};
    execute({action: 'sync'});
  }, {flush: 'sync'});

  /**
   * 打开一个地址。
   *
   * @param address 目标地址
   * @param options.reuseTab 是否就地导航当前标签（地址栏回车、预览面板指名的标签）；
   *        传 false 表示「打开一个网页」（书签），由主进程判定复用空白/同址标签还是新开
   */
  const openAddress = (address?: string, options?: {reuseTab?: boolean}): void => {
    open.value = true;
    if (address === undefined) return;
    addressError.value = '';
    let searchConfig: {searchEngine: BrowserSearchEngine; customSearchUrl?: string} | undefined;
    try {
      const userConfig = useUserConfigStore();
      searchConfig = userConfig.browserSettings;
    } catch {
      // 非 Pinia 上下文（如单测）下回落默认引擎
    }
    const result = resolveProjectPageInput(address, searchConfig);
    if (!result.ok) { addressError.value = t(REJECT_KEYS[result.reason]); return; }
    const reuseTab = options?.reuseTab !== false;
    // 草稿只属于「就地导航的那个标签」：书签可能落到别的标签，写进当前标签会让地址栏
    // 停在别人的网址上且再也回不来（applyState 只覆盖未编辑的草稿）。
    if (reuseTab) updateAddress(result.url);
    execute({
      action: 'navigate',
      tabId: reuseTab ? (activeTabId.value || undefined) : undefined,
      url: result.url,
    });
  };
  const updateAddress = (value: string): void => {
    if (activeTabId.value) drafts[activeTabId.value] = value;
    else initialDraft.value = value;
    addressError.value = '';
  };
  const createTab = (): void => {
    if (!open.value) { open.value = true; return; }
    execute({action: 'create'});
  };
  const activateTab = (id: string): void => execute({action: 'activate', tabId: id});
  const closeTab = (id: string): void => execute({action: 'close-tab', tabId: id});
  const control = (action: 'back' | 'forward' | 'reload' | 'stop'): void => {
    if (activeTabId.value) execute({action, tabId: activeTabId.value});
  };
  const showWithAgent = (tabId?: string, selectionText?: string): void => {
    const targetId = tabId || activeTabId.value;
    if (targetId) execute({action: 'show-with-agent', tabId: targetId, selectionText});
  };
  const dismissAgentGlow = (tabId?: string): void => {
    const targetId = tabId || activeTabId.value;
    if (targetId) execute({action: 'dismiss-agent-glow', tabId: targetId});
  };
  const pauseAgent = (tabId?: string): void => {
    const targetId = tabId || activeTabId.value;
    if (targetId) execute({action: 'pause-agent', tabId: targetId});
  };
  const resumeAgent = (tabId?: string): void => {
    const targetId = tabId || activeTabId.value;
    if (targetId) execute({action: 'resume-agent', tabId: targetId});
  };
  const openBookmarksOverlay = async (payload: {
    anchor: ProjectPageBookmarksAnchor;
    bookmarks: ProjectPageBookmarkItem[];
    labels: ProjectPageBookmarksLabels;
    isDark: boolean;
  }): Promise<boolean> => {
    const bridge = getBridge();
    if (!bridge || !open.value) return false;
    unsubscribe ??= bridge.onEvent(handleEvent);
    const attempt = generation.value;
    try {
      const result = await bridge.command({
        action: 'open-bookmarks',
        generation: attempt,
        anchor: payload.anchor,
        bookmarks: payload.bookmarks,
        labels: payload.labels,
        isDark: payload.isDark,
      });
      if (!result.ok) {
        console.error('[projectPagePreview] 打开书签浮层失败:', result.error);
        return false;
      }
      return true;
    } catch (error) {
      console.error('[projectPagePreview] 打开书签浮层异常:', error);
      return false;
    }
  };
  const closeBookmarksOverlay = (): void => {
    const bridge = getBridge();
    if (!bridge || !generation.value) return;
    void bridge.command({action: 'close-bookmarks', generation: generation.value}).catch(() => undefined);
  };
  const onBookmarksAction = (handler: (event: ProjectPageBookmarksActionEvent) => void): () => void => {
    bookmarksActionHandlers.add(handler);
    return () => bookmarksActionHandlers.delete(handler);
  };
  const onHudAction = (handler: (event: ProjectPageHudActionEvent) => void): () => void => {
    hudActionHandlers.add(handler);
    return () => hudActionHandlers.delete(handler);
  };
  /**
   * 收起面板：只让原生视图让位，标签、登录态与表单留在主进程，重开按 sync 快照原样恢复。
   *
   * <p>与 {@link close} 的区别是「不改代次、不发 close 指令、不清前端快照」。
   * 用户点面板 ✕、选中子 Agent 会话等「收起」场景必须走这里。</p>
   */
  const hide = (): void => {
    if (!open.value) return;
    open.value = false;
    const bridge = getBridge();
    if (!bridge || !generation.value) return;
    // 隐藏指令必须发出去：原生视图浮在 DOM 之上，不发就会盖住界面。
    void bridge.layout({visible: false, bounds: layout.bounds, generation: generation.value}).catch(() => undefined);
  };
  const close = (): void => {
    unsubscribe?.(); unsubscribe = undefined;
    bookmarksActionHandlers.clear();
    hudActionHandlers.clear();
    sessionAlive = false;
    generation.value += 1;
    const bridge = getBridge();
    if (bridge) void bridge.command({action: 'close', generation: generation.value}).catch(() => undefined);
    open.value = false;
    tabs.value = [];
    activeTabId.value = '';
    for (const id of Object.keys(drafts)) delete drafts[id];
    initialDraft.value = '';
    addressError.value = '';
    revision = 0;
  };
  const statusText = computed(() => t(STATE_KEYS[loadState.value]));
  const diagnoseText = computed(() => {
    if (loadState.value === 'timeout') return t('projectPagePreview.hintTimeout');
    if (loadState.value !== 'failed') return '';
    const tab = activeTab.value;
    const hint = t(FAILURE_HINT_KEYS[tab?.errorCode ?? 0] ?? 'projectPagePreview.failureGeneric');
    return tab?.errorDescription ? `${hint}（${tab.errorDescription}）` : hint;
  });
  if (getCurrentInstance()) {
    onBeforeUnmount(() => {
      unsubscribeEnsureOpen?.();
      unsubscribeEnsureOpen = undefined;
      close();
    });
  }
  return {open, tabs, activeTabId, activeTab, addressInput, committedUrl, loadState, generation, addressError, statusText, diagnoseText,
    openAddress, updateAddress, createTab, activateTab, closeTab, goBack: () => control('back'), goForward: () => control('forward'),
    reload: () => control('reload'), stop: () => control('stop'), showWithAgent, dismissAgentGlow, pauseAgent, resumeAgent, openBookmarksOverlay, closeBookmarksOverlay, onBookmarksAction, onHudAction, hide, close, updateLayout, applyState};
}
