import {computed, onMounted, ref} from 'vue';
import {AgentAPI, TeamAPI} from '../../../services/api';
import type {AgentVO, TeamVO} from '../../../types/chat';
import {isOk} from '../../../utils/api';
import {useConfirm} from '../../../composables/useConfirm';
import {toast} from '../../../composables/useToast';
import {useI18n} from '../../../i18n';
import {useUserConfigStore} from '../../../stores/userConfigStore';

/** 团队描述上限，与后端 `Team.MAX_DESCRIPTION_LENGTH` 一致；这一列只作展示，不进提示词。 */
const TEAM_DESCRIPTION_MAX_LENGTH = 1000;

/** 团队规则上限，与后端 `Team.MAX_RULES_LENGTH` 一致；这一列整段注入全员提示词。 */
const TEAM_RULES_MAX_LENGTH = 2000;

/**
 * 团队规模上限的兜底值。真源是设置页的 {@code teamSize}（后端已解析 yaml 缺省），
 * 这里只在配置尚未载入时兜住 —— 与后端 `UserConfig.DEFAULT_TEAM_SIZE` 保持一致。
 */
export const TEAM_MEMBER_SIZE_FALLBACK = 10;

/** 团队规模上限的合法区间，与后端 `UserConfig.MIN_TEAM_SIZE / MAX_TEAM_SIZE` 一致。 */
export const TEAM_SIZE_MIN = 1;
export const TEAM_SIZE_MAX = 50;

/** 头像长度上限，与后端 `Team.MAX_AVATAR_LENGTH` 一致 */
const TEAM_AVATAR_MAX_LENGTH = 255;

/** 成员责任分工上限，与后端 `Team.MAX_RESPONSIBILITY_LENGTH` 一致 */
export const TEAM_RESPONSIBILITY_MAX_LENGTH = 100;

/** 团队成员关联记录的表单形态：成员身份 + 责任分工（输入框绑定的空串即未填） */
export interface TeamMemberForm {
  agentId: number | string;
  responsibility: string;
}

export function useTeamsTab(emit: (e: 'modelUpdated') => void) {
  const { t } = useI18n();
  const userConfig = useUserConfigStore();
  const teamsList = ref<TeamVO[]>([]);
  const isTeamsLoading = ref(false);
  const teamsErrorMsg = ref('');
  const isEditingOrAddingTeam = ref(false);
  const editingTeamId = ref<number | string | null>(null);
  const teamForm = ref({
    name: '',
    description: '',
    rules: '',
    avatar: '',
    commanderAgentId: '' as number | string,
    teamAgents: [] as TeamMemberForm[],
  });
  const isSubmittingTeam = ref(false);

  const agentsList = ref<AgentVO[]>([]);

  /** 规模上限的唯一来源：store（后端权威值）。界面与本地拦截都用它，不再各写一个 10。 */
  const maxMemberSize = computed(() => userConfig.teamSize ?? TEAM_MEMBER_SIZE_FALLBACK);


  const loadTeams = async () => {
    isTeamsLoading.value = true;
    teamsErrorMsg.value = '';
    try {
      const res = await TeamAPI.list(1, 100);
      if (isOk(res.code)) {
        teamsList.value = res.data?.records ?? [];
            } else {
        teamsErrorMsg.value = t('settings.teams.errLoadList');
      }
    } catch {
      teamsErrorMsg.value = t('settings.teams.errLoadList');
    } finally {
      isTeamsLoading.value = false;
    }
  };

  const loadAgents = async () => {
    try {
      const res = await AgentAPI.list(1, 100);
      if (isOk(res.code)) {
        agentsList.value = res.data?.records ?? [];
      }
    } catch (e) {
      console.error('加载 Agent 列表失败:', e);
    }
  };

    const getAgentName = (agentId?: number | string) => {
    if (!agentId) return '';
    const found = agentsList.value.find(a => String(a.id) === String(agentId));
    return found?.name || t('settings.teams.agentFallback', { id: agentId });
  };

  const startAddTeam = () => {
    editingTeamId.value = null;
    teamForm.value = {
      name: '',
      description: '',
      rules: '',
      avatar: '',
      commanderAgentId: '',
      teamAgents: [],
    };
    isEditingOrAddingTeam.value = true;
  };

  const startEditTeam = (team: TeamVO) => {
    editingTeamId.value = team.id;
    const members = (team.teamAgents ?? []).map(member => ({
      agentId: member.agentId,
      responsibility: member.responsibility ?? '',
    }));
    // 指挥者只在「成员里有它」或「它确实还在 Agent 列表里」时成立：已删指挥者与空团队都不得补进一条
    // 幽灵成员 —— 它会因按 Agent 列表过滤而在界面上看不见，提交时又被后端判为 Agent 不存在。
    const commanderExists = !!team.commanderAgentId
      && agentsList.value.some(agent => String(agent.id) === String(team.commanderAgentId));
    const commanderAgentId = commanderExists ? team.commanderAgentId! : members[0]?.agentId ?? '';
    const teamAgents = members.some(member => String(member.agentId) === String(commanderAgentId))
      ? members
      : commanderExists
        ? [{agentId: commanderAgentId, responsibility: ''}, ...members]
        : members;
    teamForm.value = {
      name: team.name || '',
      description: team.description || '',
      rules: team.rules || '',
      avatar: team.avatar || '',
      commanderAgentId,
      teamAgents,
    };
    isEditingOrAddingTeam.value = true;
  };

  const cancelTeamForm = () => {
    isEditingOrAddingTeam.value = false;
    editingTeamId.value = null;
  };

  /** 成员是否已在团队里：按字符串比，穿越接口的雪花 id 不被当成数字。 */
  const isTeamMember = (agentId: number | string) =>
    teamForm.value.teamAgents.some(member => String(member.agentId) === String(agentId));

  const toggleTeamMember = (agentId: number | string) => {
    const index = teamForm.value.teamAgents.findIndex(member => String(member.agentId) === String(agentId));
    if (index >= 0) {
      teamForm.value.teamAgents.splice(index, 1);
      if (String(teamForm.value.commanderAgentId) === String(agentId)) {
        teamForm.value.commanderAgentId = teamForm.value.teamAgents[0]?.agentId || '';
      }
    } else {
      teamForm.value.teamAgents.push({agentId, responsibility: ''});
      if (!teamForm.value.commanderAgentId) {
        teamForm.value.commanderAgentId = agentId;
      }
    }
  };

  /** 按表单提交新增成员：校验上限、去重与责任长度，可选同步设为管理者。 */
  const addTeamMember = (
    agentId: number | string,
    responsibility: string,
    asCommander = false,
  ): boolean => {
    if (isTeamMember(agentId)) return false;
    if (teamForm.value.teamAgents.length >= maxMemberSize.value) {
      toast(t('settings.teams.errTooManyMembers', { max: maxMemberSize.value }), 'danger');
      return false;
    }
    const trimmedResponsibility = responsibility.trim();
    if (trimmedResponsibility.length > TEAM_RESPONSIBILITY_MAX_LENGTH) {
      toast(t('settings.teams.errResponsibilityTooLong', { max: TEAM_RESPONSIBILITY_MAX_LENGTH }), 'danger');
      return false;
    }
    teamForm.value.teamAgents.push({ agentId, responsibility: trimmedResponsibility });
    if (asCommander || !teamForm.value.commanderAgentId) {
      teamForm.value.commanderAgentId = agentId;
    }
    return true;
  };

  /** 写回某个成员的责任分工（成员被移除后写不进去，由行内输入框自己消失）。 */
  const setTeamMemberResponsibility = (agentId: number | string, responsibility: string) => {
    const member = teamForm.value.teamAgents
      .find(item => String(item.agentId) === String(agentId));
    if (member) member.responsibility = responsibility;
  };

  /** 已选成员行：Agent 本体 + 它在本团队的责任分工 */
  const selectedTeamAgents = computed(() => {
    return teamForm.value.teamAgents
      .map(member => ({
        agent: agentsList.value.find(a => String(a.id) === String(member.agentId)),
        agentId: member.agentId,
        responsibility: member.responsibility,
      }))
      .filter((row): row is {agent: AgentVO; agentId: number | string; responsibility: string} => !!row.agent);
  });

  /** 提交用的关联记录：责任分工去空白，空串即未填。 */
  const submittedTeamAgents = () => teamForm.value.teamAgents.map(member => ({
    agentId: member.agentId,
    responsibility: member.responsibility.trim(),
  }));

  const handleSaveTeam = async () => {
    const trimmedName = teamForm.value.name.trim();
    if (!trimmedName) {
      toast(t('settings.teams.errNameRequired'), 'danger');
      return;
    }
    if (trimmedName.length > 100) {
      toast(t('settings.teams.errNameTooLong'), 'danger');
      return;
    }
    if (teamForm.value.description
      && teamForm.value.description.trim().length > TEAM_DESCRIPTION_MAX_LENGTH) {
      toast(t('settings.teams.errDescTooLong', { max: TEAM_DESCRIPTION_MAX_LENGTH }), 'danger');
      return;
    }
    if (teamForm.value.rules
      && teamForm.value.rules.trim().length > TEAM_RULES_MAX_LENGTH) {
      toast(t('settings.teams.errRulesTooLong', { max: TEAM_RULES_MAX_LENGTH }), 'danger');
      return;
    }
    // 与后端 Team.MAX_AVATAR_LENGTH 一致（init.sql 列宽同为 255）
    if (teamForm.value.avatar.trim().length > TEAM_AVATAR_MAX_LENGTH) {
      toast(t('settings.teams.errAvatarTooLong', { max: TEAM_AVATAR_MAX_LENGTH }), 'danger');
      return;
    }
    if (teamForm.value.teamAgents.length === 0) {
      toast(t('settings.teams.errMembersRequired'), 'danger');
      return;
    }
    if (teamForm.value.teamAgents.length > maxMemberSize.value) {
      toast(t('settings.teams.errTooManyMembers', { max: maxMemberSize.value }), 'danger');
      return;
    }
    if (teamForm.value.teamAgents
      .some(member => member.responsibility.trim().length > TEAM_RESPONSIBILITY_MAX_LENGTH)) {
      toast(t('settings.teams.errResponsibilityTooLong', { max: TEAM_RESPONSIBILITY_MAX_LENGTH }), 'danger');
      return;
    }
    if (!teamForm.value.commanderAgentId) {
      toast(t('settings.teams.errCommanderRequired'), 'danger');
      return;
    }
    if (!isTeamMember(teamForm.value.commanderAgentId)) {
      toast(t('settings.teams.errCommanderNotMember'), 'danger');
      return;
    }

    isSubmittingTeam.value = true;
    try {
      if (editingTeamId.value) {
        const res = await TeamAPI.update({
          id: editingTeamId.value,
          name: trimmedName,
          description: teamForm.value.description.trim(),
          // 更新时始终传字符串：空串 = 清空规则
          rules: teamForm.value.rules.trim(),
          // 更新时始终传字符串：空串 = 清除头像；不传 = 不修改
          avatar: teamForm.value.avatar.trim(),
          commanderAgentId: teamForm.value.commanderAgentId,
          teamAgents: submittedTeamAgents(),
        });
                if (isOk(res.code)) {
          toast(t('settings.teams.toastUpdated'), 'success');
          isEditingOrAddingTeam.value = false;
          await loadTeams();
          emit('modelUpdated');
        } else {
          toast(res.errMsg || t('settings.teams.errUpdate'), 'danger');
        }
      } else {
        const res = await TeamAPI.add({
          name: trimmedName,
          description: teamForm.value.description.trim() || undefined,
          rules: teamForm.value.rules.trim() || undefined,
          avatar: teamForm.value.avatar.trim() || undefined,
          commanderAgentId: teamForm.value.commanderAgentId,
          teamAgents: submittedTeamAgents(),
        });
                if (isOk(res.code)) {
          toast(t('settings.teams.toastCreated'), 'success');
          isEditingOrAddingTeam.value = false;
          await loadTeams();
          emit('modelUpdated');
        } else {
          toast(res.errMsg || t('settings.teams.errCreate'), 'danger');
        }
      }
    } catch (e: any) {
      toast(e?.message || t('settings.teams.errSave'), 'danger');
    } finally {
      isSubmittingTeam.value = false;
    }
  };

  const { confirm } = useConfirm();

  const handleDeleteTeam = async (team: TeamVO) => {
        const confirmed = await confirm({
      title: t('settings.teams.confirmDeleteTitle'),
      content: t('settings.teams.confirmDeleteContent', { name: team.name }),
      type: 'danger',
      confirmText: t('common.confirmDelete'),
      cancelText: t('common.cancel'),
    });
    if (!confirmed) return;

    try {
      const res = await TeamAPI.delById(team.id);
      if (isOk(res.code)) {
        toast(t('settings.teams.toastDeleted'), 'success');
        await loadTeams();
        emit('modelUpdated');
      } else {
        toast(res.errMsg || t('settings.teams.errDelete'), 'danger');
      }
    } catch {
      toast(t('settings.teams.errDeleteException'), 'danger');
    }
  };

  onMounted(() => {
    // 规模上限的真值在 store 里（后端 user_configs.team_size），未载入时先用兜底值渲染；
    // 输入框本身归 TeamsAdvancedSettings 所有，这里只负责把 store 载入起来。
    userConfig.load();
    loadTeams();
    loadAgents();
  });

  return {
    teamsList,
    isTeamsLoading,
    teamsErrorMsg,
    isEditingOrAddingTeam,
    editingTeamId,
    teamForm,
    isSubmittingTeam,
    agentsList,
    maxMemberSize,
    getAgentName,
    loadTeams,
    startAddTeam,
    startEditTeam,
    cancelTeamForm,
    addTeamMember,
    toggleTeamMember,
    isTeamMember,
    setTeamMemberResponsibility,
    selectedTeamAgents,
    handleSaveTeam,
    handleDeleteTeam,
  };
}
