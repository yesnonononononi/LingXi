import {computed, markRaw, ref, shallowRef, watch, type Ref} from 'vue';
import type {ChatSession} from '../types/chat';
import {FILE_PREVIEW_REVIEW_TAB_ID, type FilePreviewOpenRequest, type FilePreviewTab} from '../types/filePreview';
import type {ProjectPagePreviewApi} from '../types/projectPagePreview';
import type {
  FilesPreviewTab,
  NewPreviewTab,
  PlanPreviewTab,
  ReviewPreviewTab,
  TaskPreviewTab,
  UnifiedPreviewTab,
} from '../types/previewPanel';
import {resolveLivePlanTab} from '../utils/toolCallCard';
import {resolvePreviewPath} from '../utils/filePreviewPath';
import {globalEventBus} from '../extensions/events/defineEvent';
import {closePluginTab, pluginPanelTabs, pluginTabReveal} from '../plugins/pluginPreviewTabs';

export interface UseUnifiedPreviewTabsOptions {
  fileTabs: Ref<FilePreviewTab[]>;
  activeFileId: Ref<string>;
  filePreviewOpen: Ref<boolean>;
  openFilePreview: (request: FilePreviewOpenRequest) => void;
  closeFileTab: (id: string) => void;
  pagePreview: ProjectPagePreviewApi;
  sessions?: () => readonly ChatSession[];
  t: (key: string, params?: Record<string, string | number>) => string;
}

export function useUnifiedPreviewTabs(options: UseUnifiedPreviewTabsOptions) {
  const {
    fileTabs,
    activeFileId,
    filePreviewOpen,
    openFilePreview,
    closeFileTab,
    pagePreview,
    sessions,
    t,
  } = options;

  const tabOrder = ref<string[]>([]);
  const activeTabKey = ref<string>('');
  const planTabs = ref<PlanPreviewTab[]>([]);
  const taskTabs = shallowRef<TaskPreviewTab[]>([]);
  const reviewTabs = ref<ReviewPreviewTab[]>([]);
  const filesTabs = ref<FilesPreviewTab[]>([]);
  const newTabs = ref<NewPreviewTab[]>([]);

  const livePlanTabs = computed<PlanPreviewTab[]>(() =>
    sessions ? planTabs.value.map(tab => resolveLivePlanTab(tab, sessions())) : planTabs.value
  );

  const previewPanelOpen = ref(false);
  const panelMounted = ref(false);

  const showPreviewPanel = (): void => {
    panelMounted.value = true;
    previewPanelOpen.value = true;
  };

  let newTabSeq = 0;
  let pendingReplaceNewKey = '';
  let pendingPageUrl = '';

  const ensureInOrder = (key: string, replaceKey?: string): void => {
    if (replaceKey) {
      const idx = tabOrder.value.indexOf(replaceKey);
      if (idx !== -1) {
        if (!tabOrder.value.includes(key)) {
          tabOrder.value.splice(idx, 1, key);
        } else {
          tabOrder.value.splice(idx, 1);
        }
        return;
      }
    }
    if (!tabOrder.value.includes(key)) {
      tabOrder.value.push(key);
    }
  };

  const removeFromOrder = (key: string): string => {
    const idx = tabOrder.value.indexOf(key);
    if (idx === -1) return activeTabKey.value;
    tabOrder.value.splice(idx, 1);
    if (activeTabKey.value !== key) return activeTabKey.value;
    const next = tabOrder.value[idx] ?? tabOrder.value[idx - 1] ?? '';
    return next;
  };

  /**
   * 空白页判定：插件的入口卡片要把「当前这一页」顶掉，前提是它还没承载任何内容。
   *
   * <p>`new:` 是宿主的空白新标签页；`page:` 只有在 URL 还没输时才算空白 —— 本项目「新建标签页」
   * 走的是主进程建页（`createNewTab` → `openPageFromNewTab('')`），卡片点下去时当前页几乎总是后者。
   * 已导航的页面不算空白，不能因为插件要开标签就吞掉用户正在看的页面。</p>
   */
  const isBlankTabKey = (key: string): boolean => {
    if (key.startsWith('new:')) return true;
    if (!key.startsWith('page:')) return false;
    const tab = pagePreview.tabs.value.find(item => item.id === key.slice(5));
    return tab?.url.trim() === '';
  };

  // 同步文件标签增删
  watch(
    () => fileTabs.value.map(tab => tab.id),
    (ids) => {
      const idSet = new Set(ids);
      for (const id of ids) {
        ensureInOrder(`file:${id}`);
      }
      tabOrder.value = tabOrder.value.filter(key => !key.startsWith('file:') || idSet.has(key.slice(5)));
    },
    {immediate: true}
  );

  // 同步浏览页面标签增删（来自桌面宿主状态）
  watch(
    () => pagePreview.tabs.value.map(tab => tab.id),
    (ids, prevIds) => {
      const isInitialSync = prevIds === undefined;
      const idSet = new Set(ids);
      const prevSet = new Set(prevIds ?? []);
      const added = ids.filter(id => !prevSet.has(id));

      for (const id of added) {
        const key = `page:${id}`;
        const replaceKey = pendingReplaceNewKey;
        pendingReplaceNewKey = '';
        if (replaceKey) {
          const newId = replaceKey.slice(4);
          newTabs.value = newTabs.value.filter(tab => tab.id !== newId);
        }
        ensureInOrder(key, replaceKey);
        activeTabKey.value = key;
        if (pendingPageUrl) {
          const urlToOpen = pendingPageUrl;
          pendingPageUrl = '';
          pagePreview.activateTab(id);
          pagePreview.openAddress(urlToOpen);
        }
      }

      tabOrder.value = tabOrder.value.filter(key => !key.startsWith('page:') || idSet.has(key.slice(5)));
      if (activeTabKey.value.startsWith('page:') && !idSet.has(activeTabKey.value.slice(5))) {
        activeTabKey.value = tabOrder.value[0] ?? '';
      }

      if (isInitialSync && ids.length > 0) {
        const activeId = pagePreview.activeTabId.value;
        if (activeId && idSet.has(activeId)) {
          activeTabKey.value = `page:${activeId}`;
        }
        if (pagePreview.open.value) {
          showPreviewPanel();
        }
      }
    },
    {immediate: true}
  );

  watch(
    () => pagePreview.open.value,
    (isOpen) => {
      if (!isOpen) return;
      showPreviewPanel();
      if (!activeTabKey.value.startsWith('page:') && pagePreview.activeTabId.value) {
        const key = `page:${pagePreview.activeTabId.value}`;
        ensureInOrder(key);
        activeTabKey.value = key;
      }
    }
  );

  watch(
    () => pagePreview.activeTabId.value,
    (id) => {
      if (!id) return;
      const key = `page:${id}`;
      if (activeTabKey.value.startsWith('page:') || pendingReplaceNewKey) {
        ensureInOrder(key);
        activeTabKey.value = key;
      }
    }
  );

  // 插件标签由 pluginPreviewTabs 持有：这里只把键合进标签序，插件停用后那一侧删掉了就同步移除
  watch(
    () => pluginPanelTabs.map(tab => tab.key),
    (keys) => {
      const keySet = new Set(keys);
      for (const key of keys) {
        ensureInOrder(key);
      }
      tabOrder.value = tabOrder.value.filter(key => !key.startsWith('plugin:') || keySet.has(key));
    },
    {immediate: true}
  );

  const resolvePageTitle = (url: string, title: string): string => {
    if (title?.trim()) return title.trim();
    if (url) {
      try {
        return new URL(url).host || url;
      } catch {
        return url;
      }
    }
    return t('projectPagePreview.newTabTitle');
  };

  const unifiedTabs = computed<UnifiedPreviewTab[]>(() => {
    const fileMap = new Map(fileTabs.value.map(tab => [`file:${tab.id}`, tab]));
    const pageMap = new Map(pagePreview.tabs.value.map(tab => [`page:${tab.id}`, tab]));
    const planMap = new Map(livePlanTabs.value.map(tab => [`plan:${tab.id}`, tab]));
    const taskMap = new Map(taskTabs.value.map(tab => [`task:${tab.id}`, tab]));
    const reviewMap = new Map(reviewTabs.value.map(tab => [`review:${tab.id}`, tab]));
    const filesMap = new Map(filesTabs.value.map(tab => [`files:${tab.id}`, tab]));
    const newMap = new Map(newTabs.value.map(tab => [`new:${tab.id}`, tab]));
    const pluginMap = new Map(pluginPanelTabs.map(tab => [tab.key, tab]));

    const result: UnifiedPreviewTab[] = [];
    for (const key of tabOrder.value) {
      if (key.startsWith('file:')) {
        const tab = fileMap.get(key);
        if (tab) {
          const isReview = tab.id === FILE_PREVIEW_REVIEW_TAB_ID;
          result.push({
            key,
            kind: 'file',
            targetId: tab.id,
            title: isReview ? t('filePreview.reviewTabTitle') : tab.name,
            address: tab.request.path,
            ...(isReview ? { isReview: true } : {}),
          });
        }
      } else if (key.startsWith('page:')) {
        const tab = pageMap.get(key);
        if (tab) {
          result.push({
            key,
            kind: 'page',
            targetId: tab.id,
            title: resolvePageTitle(tab.url, tab.title),
            url: tab.url,
            address: tab.url,
            favicon: tab.favicon,
            isLoading: tab.isLoading,
          });
        }
      } else if (key.startsWith('plan:')) {
        const tab = planMap.get(key);
        if (tab) result.push({ key, kind: 'plan', targetId: tab.id, title: tab.title });
      } else if (key.startsWith('task:')) {
        const tab = taskMap.get(key);
        if (tab) result.push({ key, kind: 'task', targetId: tab.id, title: tab.title });
      } else if (key.startsWith('review:')) {
        const tab = reviewMap.get(key);
        if (tab) result.push({ key, kind: 'review', targetId: tab.id, title: tab.title });
      } else if (key.startsWith('files:')) {
        const tab = filesMap.get(key);
        if (tab) result.push({ key, kind: 'files', targetId: tab.id, title: tab.title });
      } else if (key.startsWith('new:')) {
        const tab = newMap.get(key);
        if (tab) result.push({ key, kind: 'new', targetId: tab.id, title: tab.title });
      } else if (key.startsWith('plugin:')) {
        const tab = pluginMap.get(key);
        if (tab) {
          result.push({
            key,
            kind: 'plugin',
            targetId: tab.id,
            title: tab.title,
            pluginId: tab.pluginId,
            iconPath: tab.iconPath,
            data: tab.data,
          });
        }
      }
    }
    return result;
  });

  const createNewTab = (): void => {
    if (typeof window !== 'undefined' && typeof window.desktopAPI?.projectPage?.command === 'function') {
      openPageFromNewTab('');
      return;
    }
    const id = `new-${++newTabSeq}`;
    newTabs.value.push({ id, title: t('filePreview.newTab') });
    const key = `new:${id}`;
    ensureInOrder(key);
    activeTabKey.value = key;
    showPreviewPanel();
  };

  const activateTab = (key: string): void => {
    if (!key) return;
    activeTabKey.value = key;
    if (key.startsWith('file:')) {
      activeFileId.value = key.slice(5);
      filePreviewOpen.value = true;
    } else if (key.startsWith('page:')) {
      pagePreview.open.value = true;
      pagePreview.activateTab(key.slice(5));
    }
    showPreviewPanel();
  };

  /**
   * 标签地址的锚点：打开它的那个会话的工作目录。
   *
   * <p>与主进程解析相对路径的锚点同源（会话 cwd），但只在打开的这一刻用过一次 ——
   * 标签一旦开了，它的地址就与「当前会话的工作目录」无关。</p>
   */
  const anchorDirOf = (request: FilePreviewOpenRequest): string | null => {
    const id = String(request.sessionId ?? '');
    if (!id) return null;
    return sessions?.().find(session => String(session.id) === id)?.cwd ?? null;
  };

  const openFilePreviewInPanel = (request: FilePreviewOpenRequest): void => {
    // 相对地址在这里就落成绝对地址：否则用户切到另一个工作区后，同一个标签会按新会话的
    // 工作目录去读盘、去送行评论 —— 读错文件、评论落到错的目录里。
    const anchored = resolvePreviewPath(request.path, anchorDirOf(request));
    openFilePreview(anchored === request.path ? request : {...request, path: anchored});
    if (activeFileId.value) {
      const key = `file:${activeFileId.value}`;
      ensureInOrder(key);
      activeTabKey.value = key;
    }
    showPreviewPanel();
  };

  // 插件 `previewTabs.open` 的落点：登记表已经加好了，这里只负责替换/激活 + 把面板亮出来
  watch(pluginTabReveal, ({key, replaceKey}) => {
    if (!key || !pluginPanelTabs.some(tab => tab.key === key)) return;
    // 插件没显式点名要顶掉谁时，当前若停在一张空白页就顶掉它：
    // 用户看到的是「这一页变身成插件页」，而不是「又开一张、那张空页还赖在标签条上」。
    const target = replaceKey || (isBlankTabKey(activeTabKey.value) ? activeTabKey.value : '');
    if (target.startsWith('new:')) {
      // 顶掉的宿主新标签页要连实体一起删：只换键会留下一个不可达的空标签
      const replacedId = target.slice(4);
      newTabs.value = newTabs.value.filter(tab => tab.id !== replacedId);
    } else if (target.startsWith('page:')) {
      pagePreview.closeTab(target.slice(5));
    }
    ensureInOrder(key, target || undefined);
    activateTab(key);
  });

  const openPlanPreview = (planTab: PlanPreviewTab): void => {
    const existing = planTabs.value.find(item => item.id === planTab.id);
    if (existing) {
      existing.title = planTab.title;
      existing.promptCard = planTab.promptCard;
      existing.sessionId = planTab.sessionId;
    } else {
      planTabs.value.push({ ...planTab });
    }
    const key = `plan:${planTab.id}`;
    ensureInOrder(key);
    activeTabKey.value = key;
    showPreviewPanel();
  };

  /**
   * 在右侧面板打开（或复用）一条后台任务的输出标签。
   *
   * <p>同一个任务永远只有一张标签：重复点同一行只是把它激活，而不是无限开新页。</p>
   *
   * @param taskTab 任务标识与标签标题（标题通常取任务用途，缺省回落到命令）
   */
  const openTaskPreview = (taskTab: TaskPreviewTab): void => {
    const normalized: TaskPreviewTab = {
      id: taskTab.id,
      title: taskTab.title,
      ...(taskTab.sessionId !== undefined ? { sessionId: taskTab.sessionId } : {}),
      ...(taskTab.feed ? { feed: markRaw(taskTab.feed) } : {}),
    };
    const existingIndex = taskTabs.value.findIndex(item => item.id === normalized.id);
    if (existingIndex !== -1) {
      const existing = taskTabs.value[existingIndex]!;
      const updated: TaskPreviewTab = {
        ...existing,
        title: normalized.title,
        ...(normalized.sessionId !== undefined ? { sessionId: normalized.sessionId } : {}),
        ...(normalized.feed ? { feed: normalized.feed } : {}),
      };
      const next = [...taskTabs.value];
      next.splice(existingIndex, 1, updated);
      taskTabs.value = next;
    } else {
      taskTabs.value = [...taskTabs.value, normalized];
    }
    const key = `task:${normalized.id}`;
    ensureInOrder(key);
    activeTabKey.value = key;
    showPreviewPanel();
  };

  /** 打开（或复用）工作区 Diff 审查标签；从空白页进入时原地替换该空白页。 */
  const openReviewPreview = (replaceTabId?: string): void => {
    const id = 'workspace';
    const title = t('filePreview.reviewTabTitle');
    const existing = reviewTabs.value.find(item => item.id === id);
    if (existing) existing.title = title;
    else reviewTabs.value.push({ id, title });

    const key = `review:${id}`;
    const explicitReplace = replaceTabId ? `new:${replaceTabId}` : '';
    const target = explicitReplace || (isBlankTabKey(activeTabKey.value) ? activeTabKey.value : '');
    if (target.startsWith('new:')) {
      const replacedId = target.slice(4);
      newTabs.value = newTabs.value.filter(tab => tab.id !== replacedId);
    } else if (target.startsWith('page:')) {
      pagePreview.closeTab(target.slice(5));
    }
    ensureInOrder(key, target || undefined);
    activateTab(key);
  };

  /** 打开（或复用）工作区文件预览标签；从空白页进入时原地替换该空白页。 */
  const openFilesPreview = (replaceTabId?: string): void => {
    const id = 'workspace';
    const title = t('filePreview.filesTabTitle');
    const existing = filesTabs.value.find(item => item.id === id);
    if (existing) existing.title = title;
    else filesTabs.value.push({ id, title });

    const key = `files:${id}`;
    const explicitReplace = replaceTabId ? `new:${replaceTabId}` : '';
    const target = explicitReplace || (isBlankTabKey(activeTabKey.value) ? activeTabKey.value : '');
    if (target.startsWith('new:')) {
      const replacedId = target.slice(4);
      newTabs.value = newTabs.value.filter(tab => tab.id !== replacedId);
    } else if (target.startsWith('page:')) {
      pagePreview.closeTab(target.slice(5));
    }
    ensureInOrder(key, target || undefined);
    activateTab(key);
  };

  const openPageFromNewTab = (replaceNewTabId: string, url?: string): void => {
    pendingReplaceNewKey = replaceNewTabId ? `new:${replaceNewTabId}` : '';
    pendingPageUrl = url ?? '';
    if (!pagePreview.open.value) {
      const hadTabs = pagePreview.tabs.value.length > 0;
      pagePreview.open.value = true;
      if (hadTabs) {
        if (url) {
          pendingPageUrl = '';
          pagePreview.openAddress(url);
        } else {
          pagePreview.createTab();
        }
      }
    } else {
      pagePreview.createTab();
    }
    showPreviewPanel();
  };

  const handleNewTabAction = (payload: { type: 'url' | 'page' | 'files' | 'review'; tabId: string; url?: string }): void => {
    // 宿主先把卡片点击转成事件，允许插件接管打开逻辑（含 replaceKey 顶掉空白页）。
    if (globalEventBus.bail('preview/new-tab', payload)) return;
    if (payload.type === 'files') {
      openFilesPreview(payload.tabId);
      return;
    }
    if (payload.type === 'review') {
      openReviewPreview(payload.tabId);
      return;
    }
    openPageFromNewTab(payload.tabId, payload.type === 'url' ? payload.url : undefined);
  };

  const closeUnifiedTab = (tab: UnifiedPreviewTab): void => {
    const nextKey = removeFromOrder(tab.key);
    if (tab.kind === 'file') {
      closeFileTab(tab.targetId);
    } else if (tab.kind === 'page') {
      pagePreview.closeTab(tab.targetId);
    } else if (tab.kind === 'plan') {
      planTabs.value = planTabs.value.filter(item => item.id !== tab.targetId);
    } else if (tab.kind === 'task') {
      taskTabs.value = taskTabs.value.filter(item => item.id !== tab.targetId);
    } else if (tab.kind === 'review') {
      reviewTabs.value = reviewTabs.value.filter(item => item.id !== tab.targetId);
    } else if (tab.kind === 'files') {
      filesTabs.value = filesTabs.value.filter(item => item.id !== tab.targetId);
    } else if (tab.kind === 'new') {
      newTabs.value = newTabs.value.filter(item => item.id !== tab.targetId);
    } else if (tab.kind === 'plugin') {
      closePluginTab(tab.pluginId ?? '', tab.targetId);
    }

    if (nextKey) {
      activateTab(nextKey);
      return;
    }
    activeTabKey.value = '';
    // 关掉最后一张标签就是「没东西可看了」：收起面板，不再补建空白新标签页
    if (tabOrder.value.length === 0) closePreviewPanel();
  };

  const closePreviewPanel = (): void => {
    previewPanelOpen.value = false;
    filePreviewOpen.value = false;
    pagePreview.hide();
  };

  const togglePreviewPanel = (): void => {
    if (previewPanelOpen.value) {
      closePreviewPanel();
      return;
    }
    if (tabOrder.value.length === 0) {
      createNewTab();
      return;
    }
    if (!activeTabKey.value || !tabOrder.value.includes(activeTabKey.value)) {
      activeTabKey.value = tabOrder.value[0]!;
    }
    if (activeTabKey.value.startsWith('page:')) {
      pagePreview.open.value = true;
    }
    showPreviewPanel();
  };

  const resetSessionPages = (): void => {
    pagePreview.close();
    tabOrder.value = tabOrder.value.filter(key => !key.startsWith('page:'));
    if (activeTabKey.value.startsWith('page:')) {
      activeTabKey.value = tabOrder.value[0] ?? '';
    }
    if (tabOrder.value.length === 0) {
      previewPanelOpen.value = false;
    }
  };

  return {
    previewPanelOpen,
    panelMounted,
    unifiedTabs,
    activeTabKey,
    planTabs: livePlanTabs,
    taskTabs,
    openTaskPreview,
    openReviewPreview,
    openFilesPreview,
    showPreviewPanel,
    togglePreviewPanel,
    closePreviewPanel,
    createNewTab,
    activateTab,
    closeUnifiedTab,
    openFilePreviewInPanel,
    openPlanPreview,
    handleNewTabAction,
    resetSessionPages,
  };
}
