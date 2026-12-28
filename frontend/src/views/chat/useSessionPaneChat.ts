import {onBeforeUnmount, ref, type Ref} from 'vue';
import {chatApi} from '../../services/chat';
import type {ChatSession, SessionVO} from '../../types/chat';
import type {ChatCommand} from '../../services/dto/chat_command';
import {cloneInputSchemas, type ChatInputSchema} from '../../types/chatInputSchema';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl} from '../../services/draft';
import type {ChatInputCommands} from '../../types/chatInputCommands';
import {isSessionRunning} from '../../utils/session';
import {toServerId, toServerSessionId} from '../../utils/ids';
import {adoptAcceptedAttachments, toOptimisticMessageAttachment} from '../../utils/messageAttachment';
import {toast} from '../../composables/useToast';
import {useSessionCore} from './useSessionCore';
import {t} from '../../i18n';

export interface SessionPaneChatOptions {
  /** 消息容器引用（滚动跟随与分页补偿都要它）。 */
  messagesContainerRef: Ref<any>;
  /** 输入区命令面（草稿的正文与附件只经它读写，不另存第二份）。 */
  inputCommands: () => ChatInputCommands | null;
  /** 当前面板会话是否绑定了外部 ACP 智能体。 */
  isExternalAgent?: Ref<boolean>;
}

/**
 * 面板级的单会话外壳：**一条会话** + 内核（{@link useSessionCore}）。
 *
 * <p>与内核的分工：内核出全部规则（事件流、历史对账、发送零件、草稿、滚动、卡片决策），
 * 本函数只做「面板自己那条会话从哪来、怎么装卸」以及**面板版**的发送编排 ——
 * 面板不渲染待发送队列、没有草稿会话与列表转正，所以发送比主视图薄一截。</p>
 *
 * <p><b>为什么面板单独放一条会话在 {@code localSessions}</b>：{@link useChatHistory} 的入参契约是
 * 「会话数组 + 当前会话」，回查按 id 找目标、找不到才新建。只放当前这一条，历史分页、
 * 轮次视图 upsert、失败轮补气泡这些规则就与主视图完全同一份实现。</p>
 */
export function useSessionPaneChat(options: SessionPaneChatOptions) {
  const {messagesContainerRef, inputCommands} = options;
  const localSessions = ref<ChatSession[]>([]);
  const activeId = ref<string | null>(null);
  const core = useSessionCore({
    sessions: localSessions,
    activeId,
    messagesContainerRef,
    inputCommands,
    isExternalAgent: options.isExternalAgent,
  });
  const {
    current,
    draft,
    streamRouter,
    sending,
    executionControls,
    reconcileSessionAfterStream,
    scrollToBottomForce,
    scrollToInitialAnchor,
    dropOptimisticMessage,
    setOptimisticSend,
  } = core;

  /** 会话详情的载入态：面板据此区分「还没到」与「确实没有消息」。 */
  const loading = ref(false);
  const loadError = ref('');

  /** 载入请求序号：切换面板会话时，迟到的响应不得覆写新会话。 */
  let loadVersion = 0;

  // ---------- 装载 / 卸下 ----------
  /** 载入一条会话（详情含消息首屏、轮次摘要与块视图，全部来自既有会话接口）。 */
  const loadSession = async (id: string): Promise<void> => {
    const version = ++loadVersion;
    loading.value = true;
    loadError.value = '';
    try {
      const result = await chatApi.fetchSessionDetail(id);
      if (version !== loadVersion) return;
      if (!result.ok) {
        loadError.value = result.error;
        return;
      }
      const index = localSessions.value.findIndex(session => session.id === result.data.id);
      if (index >= 0) localSessions.value.splice(index, 1, result.data);
      else localSessions.value = [result.data];
      activeId.value = result.data.id;
    } catch (error) {
      if (version !== loadVersion) return;
      loadError.value = error instanceof Error ? error.message : t('chat.view.sessionLoadFailed');
    } finally {
      if (version === loadVersion) {
        loading.value = false;
        // 载入完成即确立初始落点：与主会话同一个入口，从底部开始看最新一轮。
        scrollToInitialAnchor();
      }
    }
  };

  /** 卸下当前会话（面板清空 / 被删后由宿主调用）：本地实体跟着清掉，订阅由内核按连接键释放。 */
  const clearSession = (): void => {
    // 在途的载入回执作废：否则清空后迟到的那份会把会话又装回来。
    loadVersion += 1;
    loading.value = false;
    localSessions.value = [];
    activeId.value = null;
  };

  // 面板卸载后在途的详情响应作废（它已无处可写）。
  onBeforeUnmount(() => { loadVersion += 1; });

  /**
   * 发送一条消息（面板版）。
   *
   * <p>与主视图的差别只有两处：面板不渲染待发送队列，入队时不保留乐观气泡、交给回查把权威状态
   * 拉回来；重发弹窗开着时不允许再发新消息，与大视图同口径。</p>
   */
  const handleSendMessage = async (
    text: string,
    plan: boolean,
    images: DraftImageRef[] = [],
    attachments: SessionAttachmentRef[] = [],
    inputSchemas: ChatInputSchema[] = [],
  ): Promise<boolean> => {
    const session = current.value;
    if (!session || sending.isSubmitting.value
      || executionControls.resending.value || executionControls.editTarget.value) return false;
    const imageUrls = images.map(image => draftImageUrl(session.id, image.id));
    const optimisticAttachments = attachments.map(toOptimisticMessageAttachment);
    const submittedSchemas = cloneInputSchemas(inputSchemas);
    const optimistic = isSessionRunning(session.runStatus)
      ? undefined
      : streamRouter.pushUserMessage(text, imageUrls, optimisticAttachments, submittedSchemas);
    setOptimisticSend(!!optimistic);
    if (optimistic) scrollToBottomForce();
    try {
      const command: ChatCommand = {
        input: text,
        sessionId: toServerSessionId(session.id),
        workDir: '',
        workspaceId: toServerId(session.workspaceId),
        plan,
        draftImageIds: images.map(image => image.id),
        attachmentIds: attachments.map(item => item.id),
        inputSchemas: submittedSchemas.length ? submittedSchemas : undefined,
      };
      const acceptance = await sending.handleSendMessage(command);
      if (!acceptance || 'stopped' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        return false;
      }
      if ('pendingId' in acceptance) {
        if (optimistic) dropOptimisticMessage(session, optimistic);
        // 面板不渲染待发送队列：这一条进了队列，界面上什么都不会出现，
        // 必须给一句提示；草稿同样要清（否则下次进这会话又被灌回输入框）。
        draft.clearAfterSend();
        toast(t('chat.pending.queued'));
        void reconcileSessionAfterStream(String(session.id));
        return false;
      }
      if (optimistic) {
        // 从响应式数组里取回对象再改：push 返回的是原始对象，直接改它不会触发重渲染。
        const displayed = session.messages.find(message => message.id === optimistic.id) ?? optimistic;
        displayed.turnId = acceptance.turnId;
        adoptAcceptedAttachments(displayed, acceptance.userAttachments);
        if (acceptance.userInputSchemas?.length) {
          displayed.inputSchemas = cloneInputSchemas(acceptance.userInputSchemas);
        }
      }
      // 受理成功＝这条草稿已经交出去：清空服务端草稿的正文与图片引用，
      // 否则下次进这个会话会把刚发出去的内容又灌回输入框。
      draft.clearAfterSend();
      return true;
    } finally {
      setOptimisticSend(false);
    }
  };

  /**
   * 重发一条「未发送」的提问（受理被拒的幽灵气泡）。
   *
   * <p>先移除那条气泡，再走完整发送链路：新气泡由发送链路自己 push，不复用旧气泡 ——
   * 复用会让「未发送」标记跟着进历史，与后端事实冲突。与主视图同一口径。</p>
   */
  const handleResendUnsent = async (messageId: string): Promise<void> => {
    const target = current.value?.messages?.find(message => message.id === messageId);
    if (!target || target.unsent !== true) return;
    streamRouter.removeUnsentUserMessage(messageId);
    await handleSendMessage(target.content, false);
  };

  /**
   * 写接口返回的权威会话视图落回本面板持有的那一条会话。
   *
   * <p>执行绑定（团队 / 单 Agent）就是会话行上的字段，写成功后以服务端回值为准，
   * 否则界面就与库里分岔。</p>
   */
  const applyExecutionBinding = (vo: SessionVO): void => {
    const target = localSessions.value.find(item => item.id === String(vo.id));
    if (!target) return;
    target.teamId = vo.teamId ?? null;
    target.executorAgentId = vo.executorAgentId ?? null;
    target.executorAgentName = vo.executorAgentName ?? null;
    target.externalPeerKey = vo.externalPeerKey ?? null;
  };

  return {
    ...core,
    // 面板自己的会话归属与装卸
    sessions: localSessions,
    activeId,
    loading,
    loadError,
    loadSession,
    clearSession,
    handleSendMessage,
    handleResendUnsent,
    applyExecutionBinding,
  };
}
