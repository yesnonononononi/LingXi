import {computed, ref} from 'vue';
import {SessionAPI} from '../services/session';
import {classifyResult, resolveUserFacingMessage} from '../services/interceptor';
import {useConfirm} from './useConfirm';
import {useUserConfigStore} from '../stores/userConfigStore';
import {toServerId} from '../utils/ids';
import {t} from '../i18n';

/**
 * 输入区协作身份的宿主参数：主会话与侧栏对话面板各给一份自己的状态，落库实现只有这一份。
 */
export interface ChatCollaborationOptions {
  /** 换绑要落到的会话 id；返回 null 表示还没有落库会话（选中先留本地，建会话时随 create 带上）。 */
  sessionId: () => string | number | null;
  /**
   * 本轮执行未结束的判据（受理在途 / 运行中 / 挂起待审批 / 重发在途）：为真即锁定团队切换。
   *
   * <p>与后端同口径（{@code SessionExecutionGuard#requireNoUnfinishedExecution}：{@code CREATED} /
   * {@code RUNNING} / {@code SUSPENDED} 全拦），这里只是把注定被拒的请求挡在 UI 层，少一次往返。
   * 挂起也算 —— 恢复不重建系统提示词，换绑后主理人恢复出来不认识之前的队员。</p>
   */
  isLocked: () => boolean;
}

/**
 * 输入区的协作身份：协作团队（会话级，落 {@code session.team_id}）、单 Agent（实例级，落
 * {@code user_configs.agent_id}）与新建团队弹窗的开合。
 *
 * <p>两项为什么收在一处：输入区把「选团队」与「选单 Agent」当作互斥的一对身份，徽标读的是同一份选中态；
 * 主会话与侧栏对话面板都要这一整块，拆成两半必然会长出两份实现（侧栏曾经整块缺失）。</p>
 *
 * <p>团队换绑的失败语义：后端会拒绝「执行中换绑」（本轮编排身份已在执行快照里固化），业务拒绝走
 * HTTP 200 + {@code Result} 非成功码，必须经 {@code classifyResult} 显式判定 —— 只看 try/catch 会把
 * 拒绝当成成功。选中态只在换绑成功后落，失败时保持原值 —— 否则就是界面说 A 队、实际仍按 B 队跑。</p>
 */
export function useChatCollaboration(options: ChatCollaborationOptions) {
  const userConfig = useUserConfigStore();
  const {notice} = useConfirm();

  /** 会话绑定的团队：输入区徽标与「协作」分组的读取源，唯一真源是库里的 {@code session.team_id}。 */
  const selectedTeamId = ref<string | number | null>(null);
  /** 单 Agent：全局配置 {@code user_configs.agent_id}（跨会话）。 */
  const selectedAgentId = computed(() => userConfig.agentId);
  const teamSwitchLocked = computed(() => options.isLocked());
  const isTeamModalOpen = ref(false);

  const handleUpdateTeam = async (teamId: string | number | null): Promise<void> => {
    const sessionId = options.sessionId();
    if (sessionId === null) {
      // 还没有落库会话：选中先留在本地，建会话时随 create 带上（草稿态无可换绑的行）。
      selectedTeamId.value = teamId;
      return;
    }
    try {
      const result = await SessionAPI.bindTeam(sessionId, teamId);
      const refusal = classifyResult(result);
      if (refusal) throw refusal;
      selectedTeamId.value = teamId;
    } catch (err) {
      void notice(resolveUserFacingMessage(err, t('chat.team.errSwitchTeam')));
    }
  };

  /** 切换选中的 Agent：写全局配置（user_configs.agent_id 是「本实例选中的 Agent」）。 */
  const handleUpdateAgent = (agentId: string | number | null): void => {
    const id = toServerId(agentId);
    if (!id) {
      // 解绑必须显式带 agentId: null —— 后端靠「这个键有没有出现」区分「解绑」与「没传」，
      // 发空对象会被当成没传，服务端保留旧值，于是每次进页面旧 Agent 又被灌回来。
      void userConfig.patch('agentId', null, {agentId: null});
      return;
    }
    void userConfig.patch('agentId', id, {agentId: id});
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
   * <p>不走 bindTeam 就是徽标亮了、库里没绑（本轮实际仍按原团队跑）。</p>
   */
  const handleTeamCreated = async (newTeamId?: number | string): Promise<void> => {
    isTeamModalOpen.value = false;
    if (newTeamId === undefined) return;
    await handleUpdateTeam(newTeamId);
  };

  return {
    selectedTeamId,
    selectedAgentId,
    teamSwitchLocked,
    handleUpdateTeam,
    handleUpdateAgent,
    isTeamModalOpen,
    openTeamModal,
    closeTeamModal,
    handleTeamCreated,
  };
}
