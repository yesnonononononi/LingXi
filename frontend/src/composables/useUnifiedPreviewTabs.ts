import {computed, ref, watch, type Ref} from 'vue';
import type {ChatSession} from '../types/chat';
import type {FilePreviewOpenRequest, FilePreviewTab} from '../types/filePreview';
import type {ProjectPagePreviewApi} from '../types/projectPagePreview';
import type {
  NewPreviewTab,
  PlanPreviewTab,
  TaskPreviewTab,
  UnifiedPreviewTab,
  WorkflowPreviewTab,
} from '../types/previewPanel';
import {resolveLivePlanTab} from '../utils/toolCallCard';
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
  const taskTabs = ref<TaskPreviewTab[]>([]);
  const workflowTabs = ref<WorkflowPreviewTab[]>([]);
  const newTabs = ref<NewPreviewTab[]>([]);
  /** 右侧工作区目录树的展开态：面板级状态，不占标签位。 */
  const fileTreeOpen = ref(false);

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

  // 同步浏览页面标签增删（来自 Electron 主进程状态）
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
    const workflowMap = new Map(workflowTabs.value.map(tab => [`workflow:${tab.id}`, tab]));
    const newMap = new Map(newTabs.value.map(tab => [`new:${tab.id}`, tab]));
    const pluginMap = new Map(pluginPanelTabs.map(tab => [tab.key, tab]));

    const result: UnifiedPreviewTab[] = [];
    for (const key of tabOrder.value) {
      if (key.startsWith('file:')) {
        const tab = fileMap.get(key);
        if (tab) result.push({ key, kind: 'file', targetId: tab.id, title: tab.name });
      } else if (key.startsWith('page:')) {
        const tab = pageMap.get(key);
        if (tab) {
          result.push({
            key,
            kind: 'page',
            targetId: tab.id,
            title: resolvePageTitle(tab.url, tab.title),
            url: tab.url,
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
      } else if (key.startsWith('workflow:')) {
        const tab = workflowMap.get(key);
        if (tab) result.push({ key, kind: 'workflow', targetId: tab.id, title: tab.title });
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
    if (typeof window !== 'undefined' && typeof window.electronAPI?.projectPage?.command === 'function') {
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

  const openFilePreviewInPanel = (request: FilePreviewOpenRequest): void => {
    openFilePreview(request);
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
    const existing = taskTabs.value.find(item => item.id === taskTab.id);
    if (existing) existing.title = taskTab.title;
    else taskTabs.value.push({ ...taskTab });
    const key = `task:${taskTab.id}`;
    ensureInOrder(key);
    activeTabKey.value = key;
    showPreviewPanel();
  };

  /**
   * 在右侧面板打开（或复用）一张工作流标签。
   *
   * <p>只有用户主动触发（`/workflow` 指令、点击摘要卡片）才能走这里：后台事件与断线对账只刷内容，
   * 不得把用户收起的面板重新弹开。同一模板永远只有一张标签。</p>
   *
   * @param workflowTab 模板标识、标签标题，以及这次打开要落的视图与运行实例（缺省即不跳转）
   */
  const openWorkflowPreview = (workflowTab: WorkflowPreviewTab): void => {
    const existing = workflowTabs.value.find(item => item.id === workflowTab.id);
    if (existing) {
      existing.title = workflowTab.title;
      // 落点字段按本次打开整体覆盖：不传就是「不跳转」，不能让上次的 runId 留在标签上
      // 把后续打开（如 /workflow 模板标题）又拉回旧运行。
      existing.initialMode = workflowTab.initialMode;
      existing.initialRunId = workflowTab.initialRunId;
      existing.focusSeq = (existing.focusSeq ?? 0) + 1;
    } else {
      workflowTabs.value.push({ ...workflowTab, focusSeq: workflowTab.focusSeq ?? 1 });
    }
    const key = `workflow:${workflowTab.id}`;
    ensureInOrder(key);
    activeTabKey.value = key;
    showPreviewPanel();
  };

  /**
   * 新建模板落库后把「新模板」标签换成它的真实 id。
   *
   * <p>不搬键就会留一张指向不存在模板的标签，且再点同一模板会开出第二张。</p>
   */
  const replaceWorkflowTab = (fromId: string, toId: string, title: string): void => {
    const target = workflowTabs.value.find(item => item.id === fromId);
    if (!target) return;
    target.id = toId;
    target.title = title;
    const fromKey = `workflow:${fromId}`;
    const toKey = `workflow:${toId}`;
    const index = tabOrder.value.indexOf(fromKey);
    if (index === -1) ensureInOrder(toKey);
    else tabOrder.value.splice(index, 1, toKey);
    if (activeTabKey.value === fromKey) activeTabKey.value = toKey;
  };

  /** 标签标题跟随模板标题（保存后刷新标签条，不必等重开）。 */
  const updateWorkflowTabTitle = (id: string, title: string): void => {
    const target = workflowTabs.value.find(item => item.id === id);
    if (target) target.title = title;
  };

  /** 展开右侧目录树并确保面板可见（新标签页的「文件」卡片走的也是这里）。 */
  const openFileTree = (): void => {
    fileTreeOpen.value = true;
    showPreviewPanel();
    if (tabOrder.value.length === 0) createNewTab();
  };

  const toggleFileTree = (): void => {
    if (fileTreeOpen.value) {
      fileTreeOpen.value = false;
      return;
    }
    openFileTree();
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

  const handleNewTabAction = (payload: { type: 'url' | 'page' | 'design' | 'files'; tabId: string; url?: string }): void => {
    // `design` 这类能力已整块搬进插件：谁开标签由插件决定（含 replaceKey 顶掉空白页），
    // 宿主只把卡片点击转成事件；没有插件接管时这里什么都不做，也不会留一个假画布。
    if (globalEventBus.bail('preview/new-tab', payload)) return;
    if (payload.type === 'files') {
      openFileTree();
      return;
    }
    if (payload.type === 'design') return;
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
    } else if (tab.kind === 'workflow') {
      workflowTabs.value = workflowTabs.value.filter(item => item.id !== tab.targetId);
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
    workflowTabs,
    openTaskPreview,
    openWorkflowPreview,
    replaceWorkflowTab,
    updateWorkflowTabTitle,
    showPreviewPanel,
    togglePreviewPanel,
    closePreviewPanel,
    createNewTab,
    activateTab,
    closeUnifiedTab,
    openFilePreviewInPanel,
    openPlanPreview,
    fileTreeOpen,
    openFileTree,
    toggleFileTree,
    handleNewTabAction,
    resetSessionPages,
  };
}
