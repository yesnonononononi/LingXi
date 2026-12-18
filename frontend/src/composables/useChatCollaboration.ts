import {computed, ref} from 'vue';
import {useSessionExecutionBinding} from './useSessionExecutionBinding';
import {toServerId} from '../utils/ids';
import type {ChatSession, SessionVO} from '../types/chat';

/**
 * 输入区协作身份的宿主参数：主会话与侧栏对话面板各给一份自己的状态，落库实现只有这一份。
 */
export interface ChatCollaborationOptions {
  /** 换绑要落到的会话 id；返回 null 表示还没有落库会话（此时没有可写的行）。 */
  sessionId: () => string | number | null;
  /** 当前会话实体：团队与单 Agent 的展示值从它派生（唯一真源）。 */
  session: () => ChatSession | undefined;
  /**
   * 执行绑定的锁定判据（{@code useExecutionBindingLock} 的 {@code bindingLocked}）。
   *
   * <p>与后端同口径（{@code SessionExecutionGuard#requireNoUnfinishedExecution}：{@code CREATED} /
   * {@code RUNNING} / {@code SUSPENDED} 全拦），前端只是把注定被拒的请求挡在 UI 层，少一次往返。</p>
   */
  bindingLocked: () => boolean;
  /** 写接口返回的权威会话视图落回本地实体。 */
  apply: (vo: SessionVO) => void;
}

/**
 * 输入区的协作身份：协作团队（会话级 {@code session.team_id}）、单 Agent（同一个 PK
 * 的 {@code executor_agent_id}）与新建团队弹窗的开合。
 *
 * <p><b>展示值全部派生，没有本地副本</b>：团队与单 Agent 都是当前会话行上的字段，改值是写接口
 * （{@code PUT /session/{id}/execution-binding}）—— 「选中的态」只在请求成功后由会话值体现，
 * 失败只提示，界面不会出现「说 A 队、实际按 B 队跑」。两项收在一处是因为输入区把它们当作互斥的
 * 一对身份：选团队即退出单 Agent、选单 Agent 即退出团队，两处各写一份必然长出两份互斥实现。</p>
 *
 * <p>主会话与侧栏对话面板共用这一份（侧栏曾经整块缺失）。</p>
 */
export function useChatCollaboration(options: ChatCollaborationOptions) {
  /** 执行绑定的在途槽与写入口：发送意图（{@code submit_mode}）共用同一份，故一并暴露给宿主。 */
  const binding = useSessionExecutionBinding({session: options.session, apply: options.apply});

  /** 会话绑定的团队：输入区徽标的读取源，唯一真源是库里的 {@code session.team_id}。 */
  const selectedTeamId = computed<string | number | null>(() => binding.display('teamId'));
  /** 本会话的单 Agent 执行体（同一个写接口的第二个维度）。 */
  const selectedAgentId = computed<string | number | null>(() => binding.display('executorAgentId'));
  /** 单一锁定判据：团队、单 Agent 与三种模式的控件全部读它（审批档位是全局设置，不上锁）。 */
  const bindingLocked = computed<boolean>(() => options.bindingLocked());
  const isTeamModalOpen = ref(false);

  /**
   * 切换协作团队（null 即退出团队）。
   *
   * <p>选团队即退出单 Agent：两者互斥，落在同一笔整写里，不会出现「团队 + 单 Agent 并存」的中间态。</p>
   */
  const handleUpdateTeam = async (teamId: string | number | null): Promise<boolean> => {
    if (options.sessionId() === null) return false;
    const id = toServerId(teamId);
    if (!id) return binding.saveBinding({teamId: null});
    return binding.saveBinding({teamId: id, executorAgentId: null});
  };

  /**
   * 切换单 Agent（null 即清空执行体 → 该会话变成裸模型会话）。
   *
   * <p>选单 Agent 即退出团队：同上，一笔整写。</p>
   */
  const handleUpdateAgent = async (agentId: string | number | null): Promise<boolean> => {
    if (options.sessionId() === null) return false;
    const id = toServerId(agentId);
    if (!id) return binding.saveBinding({executorAgentId: null});
    return binding.saveBinding({executorAgentId: id, teamId: null});
  };

  const openTeamModal = () => {
    isTeamModalOpen.value = true;
  };

  const closeTeamModal = () => {
    isTeamModalOpen.value = false;
  };

  /**
   * 新建团队即「选中的协作团队」：与选已有团队走同一条落库路径。
   *
   * <p>不走同一条路径就是徽标亮了、库里没绑（本轮实际仍按原团队跑）。</p>
   */
  const handleTeamCreated = async (newTeamId?: number | string): Promise<void> => {
    isTeamModalOpen.value = false;
    if (newTeamId === undefined) return;
    await handleUpdateTeam(newTeamId);
  };

  return {
    binding,
    selectedTeamId,
    selectedAgentId,
    bindingLocked,
    handleUpdateTeam,
    handleUpdateAgent,
    isTeamModalOpen,
    openTeamModal,
    closeTeamModal,
    handleTeamCreated,
  };
}
