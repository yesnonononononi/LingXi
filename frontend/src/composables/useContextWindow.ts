import {computed} from 'vue';
import {useUserConfigStore} from '../stores/userConfigStore';
import {t} from '../i18n';
import {toast} from './useToast';
import type {ContextWindowPreset} from '../utils/enum';

/**
 * 上下文窗口档位表（由小到大）。
 *
 * <p>标签就是界面展示的档位名，取值与后端 {@code user_configs.context_window} 一致；
 * 选择器按它渲染菜单，预算换算走 {@code utils/enum} 的 `CONTEXT_WINDOW_TOKENS`。</p>
 */
export const contextWindowOptions = [
  { label: '256K', value: '256k' },
  { label: '300K', value: '300k' },
  { label: '512K', value: '512k' },
  { label: '1M', value: '1m' },
] as const;

/** 单个档位选项（模型选择器插槽按它下发整张档位表）。 */
export type ContextWindowOption = (typeof contextWindowOptions)[number];

/**
 * 上下文窗口档位的组件侧出口。
 *
 * <p>真值在 {@link useUserConfigStore}（后端 {@code user_configs.context_window}），
 * 本函数只把 store 的 ref 透给视图，并在保存失败时用全局 toast 提示。</p>
 */
export function useContextWindow() {
  const userConfig = useUserConfigStore();

  const contextWindow = computed(() => userConfig.contextWindow);
  const contextWindowPending = computed(() => userConfig.contextWindowPending);

  const handleUpdateContextWindow = async (value: ContextWindowPreset): Promise<void> => {
    const ok = await userConfig.patch('contextWindow', value, { contextWindow: value });
    if (!ok) toast(t('contextWindow.saveFailed'), 'danger');
  };

  return {
    contextWindow,
    contextWindowPending,
    handleUpdateContextWindow,
  };
}
