import {onScopeDispose, ref, type Ref, watch} from 'vue';
import {PromptOptimizationAPI} from '../services/promptOptimization';
import {useConfirm} from './useConfirm';
import {isOk} from '../utils/api';
import {t} from '../i18n';
import {toast} from './useToast';

export const OPTIMIZE_PROMPT_COMMAND = '/optimize-prompt';

export function isPromptOptimizationCommand(text: string): boolean {
  return /^\/optimize-prompt(?:\s|$)/.test(text);
}

export function usePromptOptimization(input: Ref<string>, focusInput: () => void,
  replaceInput: (text: string) => void = text => { input.value = text; },
  resolveSessionId?: () => string | number | null | undefined) {
  const isOptimizing = ref(false);
  const { confirm, state, handleCancel } = useConfirm();
  let revision = 0;
  let disposed = false;
  let controller: AbortController | undefined;
  let ownedConfirmation: typeof state.value.resolve = null;
  watch(input, () => { revision += 1; }, { flush: 'sync' });

  const optimize = async () => {
    if (isOptimizing.value || disposed) return;
    if (isPromptOptimizationCommand(input.value)) {
      // 剥前缀必须走 replaceInput：组件传入的是「程序写入通道」（writeInputText）。
      // 直接写 ref 会绕过那条通道，剩余文本以 / 开头时会被当成用户打字而弹出快捷指令菜单。
      replaceInput(input.value.slice(OPTIMIZE_PROMPT_COMMAND.length).replace(/^\s+/, ''));
    }
    const original = input.value;
    if (!original.trim()) {
      toast(t('chat.optimizePrompt.empty'), 'danger');
      focusInput();
      return;
    }
    if (original.length > 20_000) {
      toast(t('chat.optimizePrompt.tooLong'), 'danger');
      return;
    }
    const originalRevision = revision;
    isOptimizing.value = true;
    controller = new AbortController();
    try {
      const rawSessionId = resolveSessionId?.();
      const sessionId = rawSessionId != null && String(rawSessionId).trim() ? String(rawSessionId).trim() : null;
      const result = await PromptOptimizationAPI.optimize(original, controller.signal, sessionId);
      if (disposed) return;
      if (revision !== originalRevision) {
        toast(t('chat.optimizePrompt.changed'), 'danger');
        return;
      }
      if (!isOk(result.code) || typeof result.data !== 'string' || !result.data.trim()) {
        toast(t('chat.optimizePrompt.failed'), 'danger');
        return;
      }
      // 其他确认框仍在等待时不抢占，避免它的调用方永久悬挂。
      if (state.value.isOpen) {
        toast(t('chat.optimizePrompt.confirmBusy'), 'danger');
        return;
      }
      const confirmation = confirm({
        title: t('chat.optimizePrompt.title'),
        content: t('chat.optimizePrompt.description'),
        preview: result.data,
        confirmText: t('chat.optimizePrompt.replace'),
        cancelText: t('chat.optimizePrompt.keep'),
      });
      ownedConfirmation = state.value.resolve;
      const accepted = await confirmation;
      if (disposed) return;
      if (revision !== originalRevision) {
        toast(t('chat.optimizePrompt.changed'), 'danger');
        return;
      }
      if (accepted) replaceInput(result.data);
    } catch {
      if (!disposed) toast(t('chat.optimizePrompt.failed'), 'danger');
    } finally {
      isOptimizing.value = false;
      ownedConfirmation = null;
      controller = undefined;
      if (!disposed) focusInput();
    }
  };

  onScopeDispose(() => {
    disposed = true;
    controller?.abort();
    if (ownedConfirmation) {
      if (state.value.resolve === ownedConfirmation) handleCancel();
      else ownedConfirmation(false);
    }
  });
  return { optimize, isOptimizing };
}
