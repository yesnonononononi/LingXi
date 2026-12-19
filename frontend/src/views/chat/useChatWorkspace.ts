import {computed, onMounted, ref, type Ref} from 'vue';
import {chatApi} from '../../services/api';
import {toServerId} from '../../utils/ids';
import {useUserConfigStore} from '../../stores/userConfigStore';
import type {ChatSession, ModelConfig, WorkspaceRequest, WorkspaceVO} from '../../types/chat';
import {normalizeSettingsTab, type SettingsTabKey} from '../../utils/enum';
import {isElectron, openDirectoryPicker} from '../../utils/platform';
import {isLocalBackend} from '../../utils/apiConfig';
import {extractLastSegment} from '../../utils/path';
import {t} from '../../i18n';
import {useConfirm} from '../../composables/useConfirm';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {useSidebarAutoCollapse, type SidebarViewport} from '../../composables/useSidebarAutoCollapse';
import type {DraftSessionResult} from '../../composables/useDraftSession';

export interface ChatWorkspaceOptions {
  localSessions: Ref<ChatSession[]>;
  localModels: Ref<ModelConfig[]>;
  localWorkspaces: Ref<WorkspaceVO[]>;
  localActiveWorkspaceId: Ref<string | number | null>;
  /** 初始化列表（会话/工作区/模型）是否已落地：三份数据提交后置位，供状态流补行判据与侧栏骨架屏共用。 */
  initialListsSettled: Ref<boolean>;
  /** 用户主动切换工作空间（切工作区 + 切到该工作空间的草稿会话）。 */
  switchWorkspaceTo: (workspaceId: string | number | null) => Promise<DraftSessionResult>;
  /** 内部回填工作区 id：只同步显示，不建会话。 */
  syncWorkspaceId: (workspaceId: string | number | null) => void;
  /** 初始化完成后的收尾钩子（会话模块据以清空当前选中会话）。 */
  onInitialized?: () => void;
  /** 视口来源（窄窗侧栏自动让位用）：默认浏览器窗口，测试注入假视口。 */
  viewport?: SidebarViewport;
}

/**
 * 工作空间与模型/权限配置：初始化加载、设置弹窗、模型与权限档位持久化。
 *
 * <p>模型选中、访问档位、思考强度、主题的真值都在 {@link useUserConfigStore}
 * （后端 {@code user_configs}），本模块只负责「加载列表 + 触发写入」，
 * 不再各自持有配置 ref。</p>
 */
export function useChatWorkspace(options: ChatWorkspaceOptions) {
  const {
    localSessions,
    localModels,
    localWorkspaces,
    localActiveWorkspaceId,
    initialListsSettled,
    switchWorkspaceTo,
    syncWorkspaceId,
    onInitialized,
    viewport,
  } = options;

  const userConfig = useUserConfigStore();
  const { notice } = useConfirm();

  const isWorkspaceModalOpen = ref(false);
  const isSidebarCollapsed = ref(false);
  // 窄窗口自动让位：阈值与「跨阈值才判定」的语义都在 composable 里，这里只接状态。
  const {toggleCollapsed: toggleSidebarCollapsed} = useSidebarAutoCollapse(isSidebarCollapsed, viewport);
  const isSettingsOpen = ref(false);
  // 与 SettingsModal 共用同一份 tab 白名单来源，避免两处字面量联合类型各自漂移。
  // 默认落在「通用设置」：设置页最常被打开的就是改主题/语言这类外观项。
  const settingsInitialTab = ref<SettingsTabKey>('general');
  const initLoadError = ref('');

  /** 选中的模型：直接读全局配置，模型列表尚未载入时回落第一项。 */
  const selectedModelId = computed<string | number>(() => {
    const configured = userConfig.modelId;
    if (configured != null && localModels.value.some(m => String(m.id) === String(configured))) {
      return configured;
    }
    return localModels.value[0]?.id ?? '';
  });

  /** 用户切工作空间：会话必须跟着切到该目录的草稿，否则下一条消息会写到旧目录。 */
  const handleSelectWorkspace = async (ws: WorkspaceVO | null): Promise<void> => {
    const result = await switchWorkspaceTo(ws ? ws.id ?? null : null);
    if (!result.ok) void notice(result.message);
  };

  // 工作空间创建后不可变更（宿主机目录 + 镜像即容器身份），因此这里只有新增分支
  const handleSaveWorkspace = async (data: WorkspaceRequest) => {
    try {
      // 环境类型决定 workDir 推导（本地=宿主机路径 / 沙箱=容器内路径），真值在全局配置
      const created = await chatApi.createWorkspace(data, userConfig.envType);
      if (created) {
        localWorkspaces.value.push(created);
        isWorkspaceModalOpen.value = false;
        // 新建后立刻切进去：用户预期是「在新项目里继续」，会话也得是新项目的草稿。
        const result = await switchWorkspaceTo(created.id ?? null);
        if (!result.ok) void notice(result.message);
      }
    } catch (err: any) {
      void notice(resolveUserFacingMessage(err, t('chat.view.createProjectFailed')));
    }
  };

  const handleOpenNewWorkspace = async () => {
    // 桌面端 + 后端就在本机：调起系统目录框，选完即建（最快路径）。
    // 后端在另一台机器时不能弹本机目录框 —— 选出的路径它看不到，只能走服务端目录浏览。
    if (isElectron() && await isLocalBackend()) {
      try {
        const selectedPath = await openDirectoryPicker();
        if (selectedPath) {
          const folderName = extractLastSegment(selectedPath) || t('session.workspace');
          await handleSaveWorkspace({ name: folderName, hostDir: selectedPath });
        }
        return;
      } catch (err) {
        console.error('[handleOpenNewWorkspace] 调起原生目录选择器失败，回退到弹窗:', err);
      }
    }

    isWorkspaceModalOpen.value = true;
  };

  const handleDeleteWorkspace = async (id: string | number) => {
    const result = await chatApi.deleteWorkspace(id);
    if (!result.ok) {
      // 被拒（会话仍在执行 / 挂起待审批）与真失败都要说话：级联删除引入后，
      // 「点了没反应」会被用户当成按钮坏了，而不是「有会话正忙」。
      void notice(result.message);
      return;
    }
    localWorkspaces.value = localWorkspaces.value.filter(w => String(w.id) !== String(id));
    if (String(localActiveWorkspaceId.value) === String(id)) {
      // 兜底回填：只是把下拉框落到剩下的第一个项目，不替用户建草稿会话。
      syncWorkspaceId(localWorkspaces.value[0]?.id ?? null);
    }
  };

  /** 切换选中的模型：写全局配置（乐观更新，失败由 store 回滚）。 */
  const handleUpdateModel = (modelId: string | number) => {
    const id = toServerId(modelId);
    if (!id) return;
    return userConfig.patch('modelId', id, { modelId: id });
  };

  const handleOpenSettings = () => {
    // 普通入口（齿轮/菜单/快捷键）回到默认页：「上次直达过模型页」不该变成下次的默认页
    settingsInitialTab.value = 'general';
    isSettingsOpen.value = true;
  };
  const handleOpenModels = () => { settingsInitialTab.value = 'models'; isSettingsOpen.value = true; };
  const handleOpenSettingsTab = (tab: string) => {
    settingsInitialTab.value = normalizeSettingsTab(tab);
    isSettingsOpen.value = true;
  };
  const handleCloseSettings = () => { isSettingsOpen.value = false; };

  // 模型管理中更新/增删模型后，刷新本地模型列表；全局配置由 store 自行维护真值。
  const handleModelUpdated = async () => {
    const modelsRes = await chatApi.fetchModels();
    if (modelsRes.ok) localModels.value = modelsRes.data;
  };

  /**
   * 初始化数据加载（仅页面挂载时调用一次）：
   * 每个 fetch* 返回判别结构，失败时置可见失败态，**不再静默显示为空**（与「确实为空」区分）。
   *
   * <p>三份列表并行取回、到齐后**同一同步段内一次写入**，写入序列中间不许插 `await`：
   * 会话列表与工作区列表是侧栏分区的两个输入（见 `useSessionGrouping`），工作区为空时
   * 所有带 `workspaceId` 的会话都会被判成游离。先落会话再取工作区，中间那段窗口就会被
   * 渲染成「工作区全空、会话整批挤进历史对话」——挂载首页时表现为会话项闪一下再归位。</p>
   */
  const loadInitialData = async () => {
    initLoadError.value = '';
    try {
      const [sessionsRes, workspacesRes, modelsRes] = await Promise.all([
        chatApi.fetchSessions(),
        chatApi.fetchWorkspaces(),
        chatApi.fetchModels(),
      ]);
      // 原子提交：三个 ref 连续同步赋值，Vue 只渲染一次，不存在半截状态。
      if (sessionsRes.ok) localSessions.value = sessionsRes.data;
      if (workspacesRes.ok) localWorkspaces.value = workspacesRes.data;
      if (modelsRes.ok) localModels.value = modelsRes.data;
      // 列表请求已结束（成败都算）：此后「状态流里的会话找不到」才真等于「列表里没有」，
      // 侧栏也据此把骨架屏换成真实内容（含「确实没有工作区」的空态）。
      initialListsSettled.value = true;
      // 配置真值统一由 store 载入（会话/模型/工作空间列表仍属视图自有状态）。
      const configOk = await userConfig.load();

      // 工作区列表同样是分区输入：拉不到就只剩「会话全留在历史对话」这一种表现，必须如实报错。
      if (!sessionsRes.ok || !workspacesRes.ok || !modelsRes.ok || !configOk) {
        initLoadError.value = t('chat.view.sessionDataLoadFailed');
      }

      if (localWorkspaces.value.length > 0 && !localActiveWorkspaceId.value) {
        // 初始化只回填默认项目，不建草稿：用户可能只是想看看历史列表。
        syncWorkspaceId(localWorkspaces.value[0].id ?? null);
      }
      onInitialized?.();
    } catch (err) {
      console.error('初始化会话与推断默认选中模型失败:', err);
      initLoadError.value = t('chat.view.initLoadFailed');
    }
  };

  onMounted(() => {
    void loadInitialData();
  });

  return {
    isWorkspaceModalOpen,
    isSidebarCollapsed,
    toggleSidebarCollapsed,
    isSettingsOpen,
    settingsInitialTab,
    initLoadError,
    selectedModelId,
    handleSelectWorkspace,
    handleSaveWorkspace,
    handleOpenNewWorkspace,
    handleDeleteWorkspace,
    handleUpdateModel,
    handleOpenSettings,
    handleOpenModels,
    handleOpenSettingsTab,
    handleCloseSettings,
    handleModelUpdated,
    loadInitialData,
  };
}
