import {computed, type ComputedRef, ref} from 'vue';
import {AgentAPI, isAbortError} from '../../services/agent';
import type {ChatCommandReceipt, ChatSession} from '../../types/chat';
import {isPersistedSessionId} from '../../utils/ids';
import {isSessionRunning} from '../../utils/session';
import {isOk} from '../../utils/api';
import type {ChatCommand} from '../../services/dto/chat_command';
import {t} from '../../i18n';
import {toast} from '../../composables/useToast';
import {useUserConfigStore} from '../../stores/userConfigStore';

export interface ChatSendingOptions {
  /** 当前活动会话（用于停止生成时定位 sessionId）。 */
  currentActiveSession: ComputedRef<ChatSession | null | undefined>;

  /**
   * 确保该根会话已订阅且就绪（收到 READY）。
   *
   * <p>返回 false 表示没能就绪；调用方需重挂后重试，或显式报失败。
   * {@code timeoutMs} 省略时由宿主用默认（发送前硬前置的长超时）。</p>
   */
  ensureSubscribed: (sessionId: string, timeoutMs?: number) => Promise<boolean>;

  /** 显式重挂会话级流（就绪等待超时后的重试手段）。 */
  reconnectStream: () => void;

  /** 一轮结束后的历史对账：把服务端落库结果按分轮规则刷回会话实体。 */
  reconcileSessionAfterStream: (sessionId: string) => Promise<void> | void;

  /**
   * 强制滚动到底部。
   *
   * <p><b>发送链路上必须用强制版本</b>：受理回执到手意味着这一轮一定会有新内容，
   * 与「用户此刻正在别处看历史」无关。条件吸底（仅在跟随模式才滚）属于流式增量，
   * 由订阅侧的 onScrollFollow 负责，不能混进发送路径 —— 混进来就会出现
   * 「上翻历史后发消息、视图停在原处」。</p>
   */
  scrollToBottomForce: () => void;

  /** 发送失败提示文案出口。 */
  onSendFailure?: (sessionId: string, message: string) => void;
}

/**
 * 「预期入队」时给事件流就绪的等待上限。
 *
 * <p>入队不依赖事件流：回执自带 {@code pendingId}，队列渲染靠随后的 {@code GET /pending}，
 * 事件流只是「别人改了队列」的通知。所以这里只等一小会儿（连接通常已经 READY，实际 0 成本），
 * 超时也照发 —— 绝不把最长 5s×2 的空等挂在入队路径上。</p>
 */
const QUEUE_READY_TIMEOUT_MS = 300;

/** 会话级流负责正文，发送回执只区分已落库的轮次与待发送消息。 */
export function useChatSending(options: ChatSendingOptions) {
  const {
    currentActiveSession,
    ensureSubscribed,
    reconnectStream,
    reconcileSessionAfterStream,
    scrollToBottomForce,
    onSendFailure,
  } = options;

  /**
   * 受理 POST 是否在途。
   *
   * <p>它是「POST 尚未返回时禁止重复点击」的唯一依据：不能只等 EXECUTION_STARTED 才禁用发送，
   * 否则受理窗口内的连点会重复提交。</p>
   */
  const isSubmitting = ref(false);
  const currentAbortController = ref<AbortController | null>(null);

  /**
   * 本轮是否已被用户要求取消。
   *
   * <p><b>为什么取消要先变成「意图」而不是「一次请求」</b>：发送到首字之间，服务端可能
   * 还没有任何可取消对象（受理请求尚未到、或还在 prepare 阶段）。此刻发出去的那次 stop
   * 会空转，而随后到达的受理会把运行资格的 cancelled 标记清掉（`beginRoot` 的「新一轮重新开放受理」语义），
   * 于是这一次点击在系统里不留痕迹 —— 用户看到的就是「取消按钮没反应」。</p>
   *
   * <p>所以取消必须先在本地落成意图：受理尚未发出就地中止；已经发出则在受理回执到手后
   * <b>补发一次</b> —— 回执是在服务端登记（beginRoot + 执行行提交）之后才返回的，
   * 那一次 stop 必然命中已登记的执行，不会被吞。</p>
   */
  const cancelRequested = ref(false);

  /**
   * 受理请求是否已交给网络。
   *
   * <p>false = 还停在本地阶段（订阅就绪等待 / 图片预览 / 首次建会话），此时中止就是真取消：
   * 服务端零副作用，也不需要任何 stop 请求。</p>
   */
  let acceptDispatched = false;

  /**
   * 上一次发送尝试的幂等键。
   *
   * <p>为什么要有：受理成功后执行没跑起来时，界面显示的是失败，用户会重试同一条内容。
   * 服务端按 {@code commandId} 判重，重试必须带<b>同一个</b>键才会被回放成原轮次；
   * 换一个新键就等于新开一轮，历史里会出现两条一模一样的提问。</p>
   *
   * <p>为什么按「会话 + 正文」记忆：受理成功（拿到轮次或排队标识）后立刻清空，
   * 用户之后再发同样的内容是显式的新一轮，理应是新键。只有失败重试才复用。</p>
   */
  let lastAttemptKey: string | null = null;
  let lastAttemptCommandId: string | null = null;

  /** 判定本次命令是否带有任何可提交载荷（正文、图片、附件或结构化输入 Schema）。 */
  const hasCommandContent = (command: ChatCommand): boolean => Boolean(
    command.input.trim()
    || command.draftImageIds?.length
    || command.imageUrl?.length
    || command.attachmentIds?.length
    || command.inputSchemas?.length,
  );

  /**
   * 取本次发送的幂等键：同一「会话 + 完整载荷（正文/图片/附件/Schema/工作树意图）」的重试复用上次的键。
   *
   * <p>工作树意图也进载荷指纹：带意图与不带意图是两条不同的命令，
   * 用同一个键会让后一条被回放成先那条（结果就是“没建工作树”）。</p>
   *
   * <p>只在受理失败后有意义；成功后由 {@link clearAttempt} 清掉，避免把用户的显式重复发送
   * 也判成重试。</p>
   */
  const resolveCommandId = (sessionId: string, command: ChatCommand): string => {
    const key = JSON.stringify([
      sessionId,
      command.input,
      command.draftImageIds ?? [],
      command.imageUrl ?? [],
      command.attachmentIds ?? [],
      command.inputSchemas ?? [],
      command.worktree ?? null,
    ]);
    if (lastAttemptKey !== key || !lastAttemptCommandId) {
      lastAttemptKey = key;
      lastAttemptCommandId = crypto.randomUUID();
    }
    return lastAttemptCommandId;
  };

  const clearAttempt = (): void => {
    lastAttemptKey = null;
    lastAttemptCommandId = null;
  };

  const sendFailureNotice = ref<{ sessionId: string; message: string } | null>(null);
  const dismissSendFailure = (): void => { sendFailureNotice.value = null; };

  /** 会话是否处于运行中：事件与对账共同驱动 runStatus，这里只做读取。 */
  const isSessionRunningNow = computed(
    () => isSessionRunning(currentActiveSession.value?.runStatus),
  );

  /** 界面消费的唯一「生成中」判据：受理在途 或 会话运行中。 */
  const isSending = computed(() => isSubmitting.value || isSessionRunningNow.value);

  /**
   * 发一次服务端停止请求。
   *
   * <p>不外抛：停止是「尽力而为 + 补偿重放」中的一环，失败由调用方决定是否提示，
   * 但绝不能让它变成未捕获的 rejection 或吃掉后续的补偿。</p>
   */
  const requestServerStop = async (sessionId: string | number): Promise<boolean> => {
    try {
      await AgentAPI.stop(sessionId);
      return true;
    } catch (error) {
      console.error('停止会话执行失败:', error);
      return false;
    }
  };

  const notifySendFailure = (sessionId: string, message: string): void => {
    sendFailureNotice.value = { sessionId, message };
    toast(message, 'danger');
  };

  const reportStopFailure = (sessionId: string): void => {
    notifySendFailure(sessionId, t('chat.controls.stopFailed'));
  };

  /** 撤销一条刚被排进待发送队列、且用户已经取消的命令；失败只留日志（队列会自行刷新对齐）。 */
  const cancelQueuedCommand = async (sessionId: string, pendingId: string): Promise<void> => {
    try {
      await AgentAPI.cancelPendingCommand(sessionId, pendingId);
    } catch (error) {
      console.error('撤销待发送命令失败:', error);
    }
  };

  /** 待发送回执不能改变当前轮次的运行状态。 */
  const submitCommand = async (command: ChatCommand,
                               submitOptions?: {expectQueued?: boolean}): Promise<ChatCommandReceipt | null> => {
    if (!hasCommandContent(command)) return null;

    const sessionId = command.sessionId != null ? String(command.sessionId) : '';

    // 数据目录已改但本进程还没重启：本轮的库文件仍写在旧目录，重启后新目录里没有这一段。
    // 必须拦住并说明原因 —— 让消息发出去再丢失，比当场发不出去糟糕得多。
    if (useUserConfigStore().dataDirRestartRequired) {
      const message = t('chat.view.dataDirRestartRequired');
      notifySendFailure(sessionId, message);
      onSendFailure?.(sessionId, message);
      return null;
    }

    const controller = new AbortController();
    currentAbortController.value = controller;
    isSubmitting.value = true;
    cancelRequested.value = false;
    acceptDispatched = false;

    try {
      // 先确保已订阅且就绪：受理与事件投递之间没有先后保证，未就绪就提交会丢首帧。
      // 预期入队时只做一次短等待：入队回执不依赖事件流，长等待只会白耗用户在点击后的时间。
      const expectQueued = submitOptions?.expectQueued === true;
      let ready = await ensureSubscribed(
        sessionId, expectQueued ? QUEUE_READY_TIMEOUT_MS : undefined);
      if (!ready && !expectQueued) {
        reconnectStream();
        ready = await ensureSubscribed(sessionId);
        if (!ready) {
          throw new Error(t('chat.view.channelNotReady'));
        }
      }

      // 用户已在这段本地等待里取消：绝不把命令发出去。发出就有服务端副作用，
      // 再想撤就只能靠「停止」去追一条本不该存在的执行。
      if (controller.signal.aborted) return null;

      acceptDispatched = true;
      const result = await AgentAPI.acceptCommand(
        {...command, commandId: resolveCommandId(sessionId, command)},
        controller.signal,
      );
      const data = result.data;
      if (!isOk(result.code) || !data?.sessionId) {
        throw new Error(result.errMsg || t('chat.view.sendFailed'));
      }
      if ('stopped' in data && data.stopped) {
        // 服务端按停止意图拒绝了这一轮：库里什么都没有，撤掉乐观消息即可，
        // 也不能再补一次 stop（那一次只是把意图重复记在同一个水位上）。
        clearAttempt();
        return {sessionId: String(data.sessionId), stopped: true};
      }
      if ('pendingId' in data && data.pendingId) {
        const queued = {sessionId: String(data.sessionId), pendingId: data.pendingId};
        // 已受理（进了队列）：这一条的服务端事实成立，重试不再需要同一个键。
        clearAttempt();
        if (cancelRequested.value) {
          // 排队中的那条就是用户取消的那条：直接撤销，别在「待发送」里留一条幽灵消息。
          await cancelQueuedCommand(queued.sessionId, queued.pendingId);
        }
        return queued;
      }
      if (!('turnId' in data) || !data.turnId) throw new Error(t('chat.view.sendFailed'));
      // 轮次已落库：本次发送的服务端事实成立，下次同内容发送是显式的新一轮。
      clearAttempt();

      const acceptance = {
        sessionId: String(data.sessionId),
        turnId: String(data.turnId),
        cwd: data.cwd ?? null,
        userAttachments: data.userAttachments ?? undefined,
        userInputSchemas: data.userInputSchemas ?? undefined,
      };

      // ★ 补偿重放：回执到手 ⇒ 服务端已完成登记（beginRoot + 执行行提交）。
      // 用户若在这条命令「还没到服务端」时点过取消，那次 stop 在服务端是空转的
      // （无对象可取消，且随后的 beginRoot 会把停止意图清掉）。此刻补发一次，必然命中。
      if (cancelRequested.value) {
        const stopped = await requestServerStop(acceptance.sessionId);
        if (!stopped) reportStopFailure(acceptance.sessionId);
        // 不回写 RUNNING：本轮已被要求停止，界面不该闪一下「生成中」再变取消。
        scrollToBottomForce();
        return acceptance;
      }

      // 受理已落库：会话进入运行中。后续事件与终态都会继续纠正它。
      const session = currentActiveSession.value;
      if (session && String(session.id) === acceptance.sessionId) {
        session.runStatus = 'RUNNING';
      }
      scrollToBottomForce();
      return acceptance;
    } catch (error) {
      // 用户点「停止生成」导致的 abort 是预期行为，不弹提示。
      if (isAbortError(error)) return null;

      const message = error instanceof Error ? error.message : t('chat.view.sendFailed');
      notifySendFailure(sessionId, message);
      onSendFailure?.(sessionId, message);
      // 受理被拒（例如会话还有挂起执行）时，本地乐观写下的 RUNNING 必须按权威状态纠正，
      // 否则界面永远显示「生成中」，且会话级流的开关条件不再成立。
      if (isPersistedSessionId(sessionId)) {
        await reconcileSessionAfterStream(sessionId);
      }
      return null;
    } finally {
      // 只有仍是「当前这轮」时才清空，避免后到的请求覆盖新请求的控制器。
      if (currentAbortController.value === controller) {
        currentAbortController.value = null;
      }
      acceptDispatched = false;
      isSubmitting.value = false;
    }
  };

  /** 每次只提交一个请求，由后端决定立即受理还是入队。 */
  const handleSendMessage = async (command: ChatCommand,
                                   submitOptions?: {expectQueued?: boolean}): Promise<ChatCommandReceipt | null> => {
    if (isSubmitting.value) return null;
    if (!hasCommandContent(command)) return null;
    return submitCommand(command, submitOptions);
  };

  /**
   * 停止生成（唯一入口）。
   *
   * <p>取消分两种，按「受理请求有没有发出去」判定，绝不再一律 abort：</p>
   * <ol>
   *   <li><b>还没发出去</b>：中止本地请求即可，服务端从未见过这条命令，没有执行需要取消。
   *       这里若顺手发一次 stop，只会给服务端塞一个没有对象的空意图。</li>
   *   <li><b>已经发出去</b>：立刻发一次（能停住已登记的执行最好），并置取消意图 ——
   *       受理回执到达时 {@link submitCommand} 会补发一次，那一次才是有保证的那次。</li>
   * </ol>
   *
   * <p>流不关（终态不关流是本模型的规定）。</p>
   */
  const handleStopGeneration = (): void => {
    cancelRequested.value = true;

    const controller = currentAbortController.value;
    if (controller && !acceptDispatched) {
      currentAbortController.value = null;
      controller.abort();
      return;
    }

    const sessionId = currentActiveSession.value?.id;
    if (sessionId) {
      void requestServerStop(sessionId).then((stopped) => {
        if (!stopped) reportStopFailure(String(sessionId));
      });
    }
  };

  /** 中断在途受理请求（切走会话 / 组件卸载）。 */
  const abortInFlight = (): void => {
    currentAbortController.value?.abort();
    currentAbortController.value = null;
  };

  return {
    isSubmitting,
    isSending,
    currentAbortController,
    cancelRequested,
    sendFailureNotice,
    dismissSendFailure,
    handleSendMessage,
    submitCommand,
    handleStopGeneration,
    abortInFlight,
  };
}
