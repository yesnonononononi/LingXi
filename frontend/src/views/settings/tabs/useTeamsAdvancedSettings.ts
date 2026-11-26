import {computed, ref, watch} from 'vue';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {t} from '../../../i18n';
import {TEAM_MEMBER_SIZE_FALLBACK, TEAM_SIZE_MAX, TEAM_SIZE_MIN} from './useTeamsTab';

/**
 * 团队页「高级设置」区的交互状态：团队规模上限 + 通用子代理委派模式。
 *
 * <p>两项都不常用，却都属于全局配置：规模上限约束所有团队的成员数，委派开关决定
 * 非团队会话能否派发子代理。所以归在页尾折叠区，而不是占据团队列表的主位。</p>
 */
export function useTeamsAdvancedSettings() {
  const store = useUserConfigStore();

  /** 规模上限草稿；`<input type="number">` 清空时是空串，所以按 string | number 收。 */
  const teamSizeDraft = ref<string | number>(TEAM_MEMBER_SIZE_FALLBACK);
  const error = ref('');
  const saved = ref('');

  const savingTeamSize = computed(() => store.savingKeys.has('teamSize'));
  const subAgentModeDisabled = computed(
    () => !store.loaded || store.savingKeys.has('subAgentMode'),
  );

  /** 保存中不刷新草稿，否则会把用户正在输入的数字打回去；其余情况跟随后端真值。 */
  const syncDrafts = (): void => {
    teamSizeDraft.value = store.teamSize ?? TEAM_MEMBER_SIZE_FALLBACK;
  };
  watch(() => store.teamSize, () => {
    if (!savingTeamSize.value) syncDrafts();
  });
  syncDrafts();

  /** 保存规模上限：越界就地拦住并回填真值，不留一个没生效的数字在输入框里。 */
  const saveTeamSize = async (): Promise<boolean> => {
    const next = Math.floor(Number(teamSizeDraft.value));
    if (!Number.isFinite(next) || next < TEAM_SIZE_MIN || next > TEAM_SIZE_MAX) {
      saved.value = '';
      error.value = t('settings.teams.errMaxMemberSizeRange', {min: TEAM_SIZE_MIN, max: TEAM_SIZE_MAX});
      syncDrafts();
      return false;
    }
    if (next === (store.teamSize ?? TEAM_MEMBER_SIZE_FALLBACK)) return true;
    error.value = '';
    const ok = await store.patch('teamSize', next, {teamSize: next});
    if (ok) {
      saved.value = t('settings.teams.maxMemberSizeSaved');
    } else {
      saved.value = '';
      error.value = t('settings.teams.errMaxMemberSizeSave');
    }
    syncDrafts();
    return ok;
  };

  /** 切换委派开关：patch 内部已做乐观更新与失败回滚，这里只补一条失败提示。 */
  const toggleSubAgentMode = async (next: boolean): Promise<void> => {
    saved.value = '';
    error.value = '';
    const ok = await store.patch('subAgentMode', next, {subAgentMode: next});
    if (!ok) error.value = t('settings.teams.errSubAgentModeSave');
  };

  return {
    store,
    teamSizeDraft,
    error,
    saved,
    savingTeamSize,
    subAgentModeDisabled,
    saveTeamSize,
    toggleSubAgentMode,
  };
}
