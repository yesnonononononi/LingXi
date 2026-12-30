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
    agentIds: [] as (number | string)[],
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
      agentIds: [],
    };
    isEditingOrAddingTeam.value = true;
  };

  const startEditTeam = (team: TeamVO) => {
    editingTeamId.value = team.id;
    const memberIds = team.agents?.map(a => a.id) || [];
    const allIds = Array.from(new Set([...memberIds, ...(team.commanderAgentId ? [team.commanderAgentId] : [])]));
    teamForm.value = {
      name: team.name || '',
      description: team.description || '',
      rules: team.rules || '',
      avatar: team.avatar || '',
      commanderAgentId: team.commanderAgentId ?? (allIds[0] ?? ''),
      agentIds: allIds,
    };
    isEditingOrAddingTeam.value = true;
  };

  const cancelTeamForm = () => {
    isEditingOrAddingTeam.value = false;
    editingTeamId.value = null;
  };

  const toggleTeamMember = (agentId: number | string) => {
    const index = teamForm.value.agentIds.indexOf(agentId);
    if (index >= 0) {
      teamForm.value.agentIds.splice(index, 1);
      if (teamForm.value.commanderAgentId === agentId) {
        teamForm.value.commanderAgentId = teamForm.value.agentIds[0] || '';
      }
    } else {
      teamForm.value.agentIds.push(agentId);
      if (!teamForm.value.commanderAgentId) {
        teamForm.value.commanderAgentId = agentId;
      }
    }
  };

  const selectedTeamAgents = computed(() => {
    return agentsList.value.filter(a => teamForm.value.agentIds.includes(a.id));
  });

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
    if (teamForm.value.agentIds.length === 0) {
      toast(t('settings.teams.errMembersRequired'), 'danger');
      return;
    }
    if (teamForm.value.agentIds.length > maxMemberSize.value) {
      toast(t('settings.teams.errTooManyMembers', { max: maxMemberSize.value }), 'danger');
      return;
    }
    if (!teamForm.value.commanderAgentId) {
      toast(t('settings.teams.errCommanderRequired'), 'danger');
      return;
    }
    if (!teamForm.value.agentIds.includes(teamForm.value.commanderAgentId)) {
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
          agentIds: [...teamForm.value.agentIds],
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
          agentIds: [...teamForm.value.agentIds],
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
    toggleTeamMember,
    selectedTeamAgents,
    handleSaveTeam,
    handleDeleteTeam,
  };
}
