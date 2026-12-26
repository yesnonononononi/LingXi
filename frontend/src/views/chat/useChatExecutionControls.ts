import {computed, type ComputedRef, onScopeDispose, reactive, ref, watch} from 'vue';
import {AgentAPI} from '../../services/agent';
import type {ChatAcceptance, ChatMessage, ChatSession} from '../../types/chat';
import type {ResendAttachmentEdit} from '../../services/dto/resend_command';
import {isOk} from '../../utils/api';
import {t} from '../../i18n';
import {applyResendAcceptance} from './chatExecutionState';
import {toast} from '../../composables/useToast';

/** `/resume` 的补充请求体：`turnId` 锚定补充落到哪一轮，`requestId` 是重试幂等键。 */
interface ResumeSupplement {
  turnId: string;
  requestId: string;
  input: string;
}

interface Options {
  session: ComputedRef<ChatSession | null | undefined>;
  isSubmitting: ComputedRef<boolean>;
  /** 当前会话是否绑定了外部 ACP 智能体（不支持编辑重发与交互式暂停）。 */
  isExternalAgent?: ComputedRef<boolean>;
  ensureSubscribed: (sessionId: string) => Promise<boolean>;
  reconcile: (sessionId: string) => Promise<void>;
  onResendAccepted: (session: ChatSession, receipt: ChatAcceptance) => void;
}

export function useChatExecutionControls(options: Options) {
  const resumingSessions = reactive(new Set<string>());
  /**
   * 已请求暂停、但执行还没停到检查点的会话。
   *
   * <p>暂停是协作式的：接口毫秒级返回，执行要跑到下一个检查点才停。标记必须留到权威状态
   * 真正离开 RUNNING —— 中途清掉的话按钮立刻恢复可点，用户以为没点上会连点，而挂起一到
   * 同一圆心就变成「继续」，那一击直接把刚停下的执行又拉起来。</p>
   */
  const pauseRequests = reactive(new Set<string>());
  const resending = ref(false);
  const editTarget = ref<ChatMessage | null>(null);
  const editSessionId = ref<string | null>(null);
  const draft = ref('');
  /**
   * 每会话最近一次尚未受理的补充请求。
   *
   * <p>同一轮次、同一正文重试时沿用同一个 `requestId`：受理回执丢失后再点一次不算第二条补充。
   * 正文或轮次一变就换新身份。</p>
   */
  const lastSupplements = reactive(new Map<string, ResumeSupplement>());
  const resolveResumeTurnId = () => [...(options.session.value?.messages ?? [])].reverse()
    .find(message => message.turnId && !message.unsent)?.turnId ?? null;
  let disposed = false;
  let controller: AbortController | undefined;
  const isResuming = computed(() => resumingSessions.has(options.session.value?.id ?? ''));
  const hasUnresolved = computed(() => options.session.value?.messages.some(message =>
    message.promptCards?.some(card => card.type === 'PROMISE' && card.status !== 'completed')) ?? false);
  /** 挂起且没有未决卡片：输入区恢复动作条（继续 / 发送 / 入队）的展示判据。 */
  const paused = computed(() => options.session.value?.runStatus === 'SUSPENDED' && !hasUnresolved.value);
  const canResume = computed(() => paused.value && !isResuming.value);
  const isPausing = computed(() => pauseRequests.has(options.session.value?.id ?? ''));
  /**
   * 执行中可暂停：只有 RUNNING 才有可挂起的执行；定时任务会话的执行由调度器独占推进、
   * 后端直接拒绝交互式暂停，前端同口径地不显示入口。
   */
  const canPause = computed(() => {
    const session = options.session.value;
    return session?.runStatus === 'RUNNING' && session.source !== 'SCHEDULED' && !options.isExternalAgent?.value;
  });
  const canResend = computed(() => options.session.value?.runStatus === 'IDLE'
    && !options.isSubmitting.value && !resending.value && !options.isExternalAgent?.value);

  watch(
    () => [options.session.value?.id, options.session.value?.runStatus] as const,
    ([id, runStatus]) => {
      if (id && runStatus !== 'RUNNING') pauseRequests.delete(id);
    },
  );

  watch(() => options.session.value?.id, () => {
    editTarget.value = null;
    editSessionId.value = null;
  });
  const report = (sessionId: string, problem: unknown) => {
    if (!disposed && options.session.value?.id === sessionId) {
      toast(problem instanceof Error ? problem.message : t('chat.controls.failed'), 'danger');
    }
  };

  /** 补充请求身份：同一轮次同一正文复用上次请求，正文或轮次一变就换新的。 */
  const resolveSupplement = (sessionId: string, input: string): ResumeSupplement => {
    if (input.length > 20000) throw new Error(t('chat.controls.supplementTooLong'));
    const turnId = resolveResumeTurnId();
    if (!turnId) throw new Error(t('chat.controls.supplementStale'));
    const cached = lastSupplements.get(sessionId);
    if (cached && cached.turnId === turnId && cached.input === input) return cached;
    const request: ResumeSupplement = { turnId, requestId: crypto.randomUUID(), input };
    lastSupplements.set(sessionId, request);
    return request;
  };

  /**
   * 恢复执行（唯一入口）。
   *
   * @param input 输入框正文：非空时作为补充要求随恢复一起提交（本轮对话记一条补充消息），
   *              空值只恢复执行本身。受理失败时正文仍留在输入框里，用户改完可以再试。
   * @returns 是否已被后端受理：调用方据此决定要不要清掉已提交的输入。
   */
  const resume = async (input?: string): Promise<boolean> => {
    const session = options.session.value;
    if (!session || !canResume.value) return false;
    const text = input?.trim() ?? '';
    resumingSessions.add(session.id);
    try {
      const supplement = text ? resolveSupplement(session.id, text) : undefined;
      if (!await options.ensureSubscribed(session.id)) throw new Error(t('chat.view.channelNotReady'));
      if (disposed || options.session.value?.id !== session.id) return false;
      if (session.runStatus !== 'SUSPENDED' || hasUnresolved.value) throw new Error(t('chat.controls.supplementStale'));
      const result = await AgentAPI.resume(session.id, supplement);
      if (!isOk(result.code)) throw new Error(result.errMsg || t('chat.controls.resumeFailed'));
      lastSupplements.delete(session.id);
      return true;
    } catch (problem) { report(session.id, problem); return false; }
    finally {
      resumingSessions.delete(session.id);
      if (!disposed) await options.reconcile(session.id);
    }
  };

  /**
   * 暂停执行（唯一入口）：让运行中的执行协作式挂起，之后由挂起态的恢复动作接手。
   *
   * <p>不自己把 runStatus 改写成 SUSPENDED：暂停是异步生效的（框架到下一个检查点才停），
   * 权威状态由事件流与回查给出，乐观改写会让未真正挂起的执行凭空变成可恢复态。</p>
   */
  const pause = async (): Promise<boolean> => {
    const session = options.session.value;
    if (!session || !canPause.value || isPausing.value) return false;
    pauseRequests.add(session.id);
    try {
      await AgentAPI.suspend(session.id);
      return true;
    } catch (problem) {
      // 失败就得放行重试：把标记留着，用户会因为按钮一直不可点而失去重试入口。
      pauseRequests.delete(session.id);
      report(session.id, problem);
      return false;
    } finally {
      if (!disposed) await options.reconcile(session.id);
    }
  };

  const edit = (message: ChatMessage) => {
    if (!canResend.value || message.role !== 'user' || message.unsent || message.isResumeSupplement || !message.serverMessageId || !message.turnId) return;
    // 旧格式提问的图片内嵌在正文里、没有附件标识：编辑无从下手，服务端会拒，入口先说清楚。
    if (message.imageUrls?.length || message.imageUrl) {
      toast(t('chat.controls.legacyImagesUnsupported'), 'danger');
      return;
    }
    editTarget.value = message;
    editSessionId.value = options.session.value!.id;
    draft.value = message.content;
  };
  const cancelEdit = () => { if (!resending.value) editTarget.value = null; };

  /**
   * 提交重发。
   *
   * @param edit 附件编辑结果：保留哪些原附件、本次新选哪些文件；不给表示原附件不动。
   */
  const resend = async (edit?: ResendAttachmentEdit) => {
    const session = options.session.value;
    const target = editTarget.value;
    if (!session || !target?.serverMessageId || editSessionId.value !== session.id || !canResend.value) return;
    const kept = edit?.keepAttachmentIds ?? target.attachments?.map(item => item.id) ?? [];
    const added = edit?.attachments ?? [];
    if (!draft.value.trim() && !kept.length && !added.length) { toast(t('chat.controls.empty'), 'danger'); return; }
    resending.value = true;
    controller = new AbortController();
    try {
      if (!await options.ensureSubscribed(session.id)) throw new Error(t('chat.view.channelNotReady'));
      if (disposed || options.session.value?.id !== session.id) return;
      const result = await AgentAPI.resendCommand({
        sessionId: session.id, messageId: target.serverMessageId, input: draft.value,
        keepAttachmentIds: edit ? edit.keepAttachmentIds : undefined,
        attachments: added,
      }, controller.signal);
      if (disposed) return;
      if (!isOk(result.code) || !result.data?.turnId) throw new Error(result.errMsg || t('chat.controls.resendFailed'));
      applyResendAcceptance(session, result.data);
      options.onResendAccepted(session, result.data);
      if (!disposed && options.session.value?.id === session.id) editTarget.value = null;
      await options.reconcile(session.id);
    } catch (problem) { report(session.id, problem); }
    finally { resending.value = false; controller = undefined; }
  };

  onScopeDispose(() => { disposed = true; controller?.abort(); });
  return { isResuming, isPausing, resending, canResume, canPause, canResend, paused, hasUnresolved,
    editTarget, editSessionId, draft, resume, pause, edit, cancelEdit, resend };
}
