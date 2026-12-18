import {computed, shallowRef, watch, type Ref} from 'vue';
import {SessionAPI} from '../services/session';
import {classifyResult, resolveUserFacingMessage} from '../services/interceptor';
import {useConfirm} from './useConfirm';
import {t} from '../i18n';
import {toChatMode, toSubmitMode} from '../utils/chatCommand';
import type {AgentPermissionMode, ChatMode, ChatSession, SessionVO, SubmitMode} from '../types/chat';

/** 执行绑定的三个维度（同受后端执行锁约束）。 */
export type ExecutionBindingField = 'teamId' | 'executorAgentId' | 'permissionMode';

/** 会话当前的执行绑定（读侧展示值）。 */
export interface SessionExecutionBindingView {
  teamId: string | null;
  executorAgentId: string | null;
  permissionMode: AgentPermissionMode;
}

/** 一次写入要覆盖的维度（其余维度沿用会话当前值，「整笔覆盖」由调用方显式给齐）。 */
export type ExecutionBindingPatch = Partial<{
  teamId: string | null;
  executorAgentId: string | null;
  permissionMode: AgentPermissionMode;
}>;

/** 执行绑定写接口的宿主注入。 */
export interface SessionExecutionBindingOptions {
  /** 当前会话：绑定值的唯一来源（切会话由它自动派生，不需要复位）。 */
  session: () => ChatSession | undefined;
  /** 写接口返回的权威会话视图落回本地实体（否则成功一次也要等下次拉取才看得到）。 */
  apply: (vo: SessionVO) => void;
}

/** 唯一的乐观态槽位：同一时刻只记一次在途写入（覆盖的是哪几个维、覆盖成什么）。 */
interface PendingWrite {
  sessionId: string;
  changes: Record<string, string | null>;
}

/**
 * 会话级执行绑定的读派生与写入口。
 *
 * <p><b>为什么没有本地镜像</b>：展示值恒由 {@code computed} 从当前会话行派生，组件与组合式都不
 * 持有可写副本 —— 不存在「先改自己、再发请求」的窗口，也就不存在「失败要回滚」；创建/切换会话
 * 时也无需任何复位动作。</p>
 *
 * <p><b>单一在途槽</b>：请求在途期间界面先点亮新值（{@link display} 等），成功由响应落地；失败清槽，
 * 显示自动回到会话当前值并给一次提示。新写入覆盖旧槽，旧响应凭「槽对象是否还是我那个」判定，
 * 既不回滚新槽，也不覆盖新值。</p>
 *
 * <p><b>失败为什么必须判 {@code classifyResult}</b>：本轮执行未结束时后端用 HTTP 200 + 非成功码
 * 拒绝，只看 {@code try/catch} 会把拒绝当成成功，界面就会说 A 队、实际按 B 队跑。</p>
 */
export function useSessionExecutionBinding(options: SessionExecutionBindingOptions) {
  const {notice} = useConfirm();
  /**
   * 在途槽：{@code shallowRef} 而不 {@code ref} —— 层对象被深代理后，{@code pending.value === slot}
   * 恒为假，响应回来时清不掉槽，界面会永远停在那个没落库的值上。
   */
  const pending: Ref<PendingWrite | null> = shallowRef(null);
  /** 在途写入的代际号：只有最新一次写入的响应才允许落回本地会话。 */
  let generation = 0;

  const session = computed<ChatSession | undefined>(() => options.session());

  /** 会话当前的三维绑定；会话尚未落地时取「无团队 / 无 Agent / 默认档」。 */
  const bindings = computed<SessionExecutionBindingView>(() => {
    const current = session.value;
    return {
      teamId: current?.teamId ?? null,
      executorAgentId: current?.executorAgentId ?? null,
      permissionMode: (current?.permissionMode as AgentPermissionMode) || 'APPROVAL_REQUIRED',
    };
  });

  /** 切会话即作废在途槽：否则上一个会话的等待响应会点亮在另一个会话上。 */
  watch(() => session.value?.id ?? null, () => {
    pending.value = null;
  });

  /** 在途槽在本会话上覆盖的某一维；不属于本会话或本维时返回 undefined。 */
  const pendingValueOf = (field: string): string | null | undefined => {
    const slot = pending.value;
    if (!slot || slot.sessionId !== (session.value?.id ?? null)) return undefined;
    return Object.prototype.hasOwnProperty.call(slot.changes, field) ? slot.changes[field] : undefined;
  };

  /** 某维的展示值：在途写入优先于会话当前值，其余情况读会话。 */
  const display = (field: ExecutionBindingField): string | null => {
    const optimistic = pendingValueOf(field);
    return optimistic === undefined ? bindings.value[field] : optimistic;
  };

  /** 权限档位的展示值（未知档位归一为会话当前档，不把脏值写进界面）。 */
  const displayPermissionMode = computed<AgentPermissionMode>(() => {
    const raw = display('permissionMode');
    return raw === 'DELEGATED_APPROVAL' || raw === 'FULL_ACCESS' || raw === 'APPROVAL_REQUIRED'
      ? raw
      : bindings.value.permissionMode;
  });

  /**
   * 写入执行绑定：入参给的是要覆盖的维度，未给的维度沿用会话当前值（整笔覆盖）。
   *
   * @returns 是否写入成功；失败已提示且槽位已清
   */
  const saveBinding = async (patch: ExecutionBindingPatch): Promise<boolean> => {
    const current = session.value;
    if (!current || !current.id) return false;
    const next: SessionExecutionBindingView = {...bindings.value, ...patch};
    if (next.teamId === bindings.value.teamId
      && next.executorAgentId === bindings.value.executorAgentId
      && next.permissionMode === bindings.value.permissionMode) {
      // 同值短路：与后端一致，不惊动执行锁（运行中选回当前值不该报错）。
      return true;
    }
    const slot: PendingWrite = {
      sessionId: current.id,
      changes: {
        ...(patch.teamId !== undefined ? {teamId: next.teamId} : {}),
        ...(patch.executorAgentId !== undefined ? {executorAgentId: next.executorAgentId} : {}),
        ...(patch.permissionMode !== undefined ? {permissionMode: next.permissionMode} : {}),
      },
    };
    pending.value = slot;
    const mine = ++generation;
    try {
      const result = await SessionAPI.updateExecutionBinding(current.id, next);
      const refusal = classifyResult(result);
      if (refusal) throw refusal;
      if (pending.value === slot) pending.value = null;
      if (mine === generation && result.data) options.apply(result.data);
      return true;
    } catch (error) {
      if (pending.value === slot) pending.value = null;
      void notice(resolveUserFacingMessage(error, t('chat.input.bindingSaveFailed')));
      return false;
    }
  };

  /**
   * 改本会话的发送意图（AUTO / PLAN / ASK）。
   *
   * <p>与执行绑定相反，它<b>不上锁</b>：改的是下一轮的默认意图与当前徽标，正在跑的那一轮已固化。
   * 共用同一个在途槽与同一套失败语义。</p>
   */
  const saveSubmitMode = async (mode: ChatMode): Promise<boolean> => {
    const current = session.value;
    if (!current || !current.id) return false;
    const target: SubmitMode = toSubmitMode(mode);
    if ((current.submitMode ?? 'AUTO') === target) return true;
    const slot: PendingWrite = {sessionId: current.id, changes: {submitMode: target}};
    pending.value = slot;
    const mine = ++generation;
    try {
      const result = await SessionAPI.updateSubmitMode(current.id, target);
      const refusal = classifyResult(result);
      if (refusal) throw refusal;
      if (pending.value === slot) pending.value = null;
      if (mine === generation && result.data) options.apply(result.data);
      return true;
    } catch (error) {
      if (pending.value === slot) pending.value = null;
      void notice(resolveUserFacingMessage(error, t('chat.input.bindingSaveFailed')));
      return false;
    }
  };

  /** 本会话的发送意图（界面模式字面量）：在途写入优先，否则读会话 {@code submit_mode}。 */
  const displayChatMode = computed<ChatMode>(() => {
    const optimistic = pendingValueOf('submitMode');
    if (optimistic !== undefined && optimistic !== null) return toChatMode(optimistic);
    return toChatMode(session.value?.submitMode ?? 'AUTO');
  });

  return {
    bindings,
    display,
    displayPermissionMode,
    displayChatMode,
    saveBinding,
    saveSubmitMode,
    pending,
  };
}
