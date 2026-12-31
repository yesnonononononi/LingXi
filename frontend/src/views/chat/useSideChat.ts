import {computed, ref, watch, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import {SessionAPI} from '../../services/session';
import type {ModelConfig} from '../../types/chat';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import {isOk} from '../../utils/api';
import {isSessionRunning} from '../../utils/session';
import {useConfirm} from '../../composables/useConfirm';
import {useApplicationSessionStore} from '../../stores/applicationSessionStore';
import {useSessionPaneChat} from './useSessionPaneChat';
import {t} from '../../i18n';

/** 侧栏会话切换器条目：只承载「能选出来」所需的最小事实。 */
export interface SideChatSummary {
  id: string;
  title: string;
  runStatus?: string;
}

export interface SideChatOptions {
  /**
   * 来源会话 id（根或子）。
   *
   * <p>它只作内容来源：侧栏会话自己的 {@code root_session_id} 恒为 0，与来源会话没有父子语义。</p>
   */
  sourceSessionId: Ref<string | null>;
  /** 消息容器引用（滚动跟随与分页补偿都要它）。 */
  messagesContainerRef: Ref<any>;
  /** 输入区命令面（草稿的正文与附件只经它读写，不另存第二份）。 */
  inputCommands: () => ChatInputCommands | null;
}

/**
 * 侧栏聊天的会话面板（单个面板一份完整作用域）。
 *
 * <p><b>为什么不复用 {@code useChatView}</b>：那是一整页（会话列表、工作空间、草稿、设置、子会话抽屉…）
 * 的编排层，复用它会把 `fetchSessions()` 的全量列表、草稿会话和主视图的单根流一起拖进来。
 * 侧栏需要的只是「一条会话 + 一条自己的事件流 + 一个输入区」——那部分已抽成
 * {@link useSessionPaneChat}，与分屏面板（{@code ChatSplitPane}）共用。</p>
 *
 * <p>本函数只负责侧栏独有的部分：旁路会话的建 / 查 / 删 / 切换，以及来源会话的继承轮次。</p>
 */
export function useSideChat(options: SideChatOptions) {
  const {sourceSessionId, messagesContainerRef, inputCommands} = options;
  const {confirm, notice, busy} = useConfirm();
  const core = useSessionPaneChat({messagesContainerRef, inputCommands});
  const {current, activeId, loadError, loadSession, clearSession} = core;
  /**
   * 侧栏面板的载入态（「正在找回/新建旁路会话」或「正在拉会话详情」任一都算）。
   *
   * <p>不直接写内核那个 loading：两边各自 finally 清它会让先结束的一方把另一方的转圈关掉，
   * 这里只叠加自己那一份，内核的仍归内核。</p>
   */
  const opening = ref(false);
  const loading = computed(() => opening.value || core.loading.value);

  const summaries = ref<SideChatSummary[]>([]);
  const creating = ref(false);
  const deleting = ref(false);
  const models = ref<ModelConfig[]>([]);
  /** 创建时继承自来源会话「进行中第几轮」，按侧栏会话 id 记账；重开面板后自然为空。 */
  const inheritRounds = ref<Record<string, number>>({});
  const inheritRound = computed(() => {
    const id = current.value?.id;
    return id ? inheritRounds.value[id] ?? null : null;
  });

  // ---------- 侧栏会话的建 / 查 / 切换 ----------
  /** 刷新切换器条目（来源会话名下全部侧栏会话，最新在前）。 */
  const refreshSummaries = async (source: string): Promise<SideChatSummary[]> => {
    const result = await SessionAPI.listSideChats(source);
    if (!isOk(result.code)) {
      loadError.value = result.errMsg || t('chat.sideChat.loadFailed');
      return summaries.value;
    }
    summaries.value = (result.data ?? []).map(vo => ({
      id: String(vo.id),
      title: vo.name || t('chat.sideChat.untitled'),
      runStatus: vo.runStatus,
    }));
    return summaries.value;
  };

  /** 建侧栏会话的请求单飞：连点只落一条会话行（后端不做同源唯一约束，防连点在前端）。 */
  let creatingPromise: Promise<string | null> | null = null;

  const createSession = async (source: string): Promise<string | null> => {
    if (creatingPromise) return creatingPromise;
    creating.value = true;
    const task = (async (): Promise<string | null> => {
      try {
        const result = await SessionAPI.createSideChat(source);
        const created = result.data?.session;
        if (!isOk(result.code) || created?.id == null) {
          loadError.value = result.errMsg || t('chat.sideChat.createFailed');
          return null;
        }
        // 继承轮次只在创建这一刻成立：来源会话当时正在跑，继承的是内存里最新的轮末上下文。
        // 不落库、不做二次查询 —— 其余入口（切换、重开面板）本来就没有这个事实可讲。
        if (result.data?.inheritRound != null) inheritRounds.value[String(created.id)] = result.data.inheritRound;
        await refreshSummaries(source);
        return String(created.id);
      } catch (error) {
        loadError.value = error instanceof Error ? error.message : t('chat.sideChat.createFailed');
        return null;
      } finally {
        creating.value = false;
      }
    })();
    creatingPromise = task;
    try {
      return await task;
    } finally {
      if (creatingPromise === task) creatingPromise = null;
    }
  };

  /** 打开面板：优先找回最新一条既有侧栏会话，没有才新建（C2 的找回语义）。 */
  const open = async (): Promise<void> => {
    const source = sourceSessionId.value;
    if (!source) return;
    opening.value = true;
    loadError.value = '';
    try {
      const existing = await refreshSummaries(source);
      const target = existing[0]?.id ?? await createSession(source);
      if (target) await loadSession(target);
    } finally {
      opening.value = false;
    }
  };

  /** 新建一条侧栏会话并切过去（每次「新侧栏」＝一条新会话行）。 */
  const startNewSession = async (): Promise<void> => {
    const source = sourceSessionId.value;
    if (!source) return;
    const created = await createSession(source);
    if (created) await loadSession(created);
  };

  /** 切换到另一条既有侧栏会话。 */
  const switchTo = async (id: string): Promise<void> => {
    if (!id || id === activeId.value) return;
    await loadSession(id);
  };

  /** 重新加载当前侧栏会话（失败态的重试入口）。 */
  const retryLoad = async (): Promise<void> => {
    if (activeId.value) await loadSession(activeId.value);
    else await open();
  };

  /**
   * 删除当前侧栏会话。
   *
   * <p>走与主列表同一个删除接口（整树删除，侧栏自己的树就是它一条）：执行中的会话由后端拒绝，
   * 前端先用 runStatus 挡一次，省掉一个注定被拒的往返。删掉后若还有别的侧栏会话就切到最新那条，
   * 一条都不剩时把面板留在「还没有侧栏会话」态 —— 不自动新建，那等于删了又立刻塞一条回去。</p>
   */
  const deleteCurrent = async (): Promise<void> => {
    const session = current.value;
    if (!session) return;
    if (isSessionRunning(session.runStatus)) {
      void notice(t('chat.sidebar.deleteSessionActiveBlocked'));
      return;
    }
    const ok = await confirm({
      title: t('chat.sidebar.deleteSession'),
      content: t('chat.sidebar.deleteSessionConfirm', {name: session.title || t('chat.sideChat.untitled')}),
      type: 'danger',
      confirmText: t('common.remove'),
    });
    if (!ok) return;

    deleting.value = true;
    const closeBusy = busy({content: t('chat.view.deletingSession')});
    try {
      const result = await chatApi.deleteSession(session.id);
      if (!result.ok) {
        void notice(result.message);
        return;
      }
      useApplicationSessionStore().forget(session.id);
      const source = sourceSessionId.value;
      const remaining = source ? await refreshSummaries(source) : [];
      clearSession();
      const next = remaining.find(item => item.id !== session.id);
      if (next) await loadSession(next.id);
    } finally {
      closeBusy();
      deleting.value = false;
    }
  };

  const loadModels = async (): Promise<void> => {
    const result = await chatApi.fetchModels();
    if (result.ok) models.value = result.data;
  };

  // 面板挂载即打开：来源会话为空时什么都不做（面板本身也不该被挂出来）。
  watch(sourceSessionId, () => { void open(); }, {immediate: true});
  void loadModels();

  return {
    // 内核：会话 / 事件流 / 发送 / 卡片决策 / 历史 / 滚动 / 草稿
    ...core,
    loading,
    // 侧栏独有：切换器条目与旁路会话的建 / 查 / 删 / 切换
    summaries,
    creating,
    deleting,
    models,
    inheritRound,
    open,
    startNewSession,
    switchTo,
    retryLoad,
    deleteCurrent,
  };
}
