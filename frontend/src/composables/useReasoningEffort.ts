import {computed} from 'vue';
import {useUserConfigStore} from '../stores/userConfigStore';
import {t} from '../i18n';
import type {ReasoningEffort} from '../types/chat';
import {toast} from './useToast';

export const reasoningEffortOptions = [
  { label: 'None', value: 'none' },
  { label: 'Low', value: 'low' },
  { label: 'Medium', value: 'medium' },
  { label: 'High', value: 'high' },
  { label: 'Extra', value: 'xhigh' },
  { label: 'Max', value: 'max' },
] as const;

/** 单个档位的类型（思考强度槽位契约按它下发整张档位表）。 */
export type ReasoningEffortOption = (typeof reasoningEffortOptions)[number];

/**
 * 思考强度的组件侧出口。
 *
 * <p>真值在 {@link useUserConfigStore}（后端 {@code user_configs.reasoning_effort}），
 * 本函数只做两件事：把 store 的 ref 透给视图、保存失败时通过全局 toast 提示。
 * 连续调整的串行合并由 store 的 {@link useUserConfigStore.setReasoningEffort} 负责。</p>
 */
export function useReasoningEffort() {
  const userConfig = useUserConfigStore();

  const reasoningEffort = computed(() => userConfig.reasoningEffort);
  const reasoningEffortPending = computed(() => userConfig.reasoningEffortPending);

  const handleUpdateReasoningEffort = async (value: ReasoningEffort): Promise<void> => {
    const ok = await userConfig.setReasoningEffort(value);
    if (!ok) toast(t('reasoning.saveFailed'), 'danger');
  };

  return {
    reasoningEffort,
    reasoningEffortPending,
    handleUpdateReasoningEffort,
  };
}
