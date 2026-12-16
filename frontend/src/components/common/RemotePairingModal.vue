<script setup lang="ts">
/**
 * 重新接入弹窗：401 自愈失败后，就地拿当前后端地址要接入码，不必让用户去设置页翻。
 *
 * <p>接入码满 6 位自动提交；失败按 error 动画清空重输；成功后放完成功动画再重载页面。
 * 全局只挂一份（App.vue），由 {@code services/interceptor} 与 {@code utils/apiToken}
 * 在 401 自愈失败时统一唤起。</p>
 */
import {computed, ref} from 'vue';
import LxModal from './LxModal.vue';
import CodeSlots from './CodeSlots.vue';
import {t} from '../../i18n';
import {
  PAIRING_CODE_LENGTH,
  closeRemotePairing,
  finishRemotePairing,
  removeStaleBackend,
  submitRemotePairing,
  useRemotePairing
} from '../../composables/useRemotePairing';

const {state} = useRemotePairing();

/** 输入槽状态：idle 正常输入，error 触发清空动画，success 锁住并显示对勾。 */
const codeStatus = ref<'idle' | 'error' | 'success'>('idle');
const identityChanged = computed(() => state.reason === 'IDENTITY_CHANGED');

async function handleComplete(code: string): Promise<void> {
  if (state.submitting) return;
  const accepted = await submitRemotePairing(code);
  if (!accepted) {
    codeStatus.value = 'error';
    return;
  }
  codeStatus.value = 'success';
  // 留出成功动画的时间，再重载页面把数据重新拉一遍
  window.setTimeout(() => {
    void finishRemotePairing();
  }, 700);
}

const panelClass = 'w-full max-w-[380px] bg-lx-surface dark:bg-lx-panel-surface rounded-2xl shadow-lx-2 border border-lx-border-faint dark:border-lx-border-subtle p-5 flex flex-col gap-4';
const secondaryBtn = 'rounded-full border border-lx-border-strong px-3 py-1 text-xs text-lx-secondary transition hover:bg-lx-surface-hover cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
</script>

<template>
  <LxModal
    :open="state.open"
    :close-on-backdrop="!state.submitting"
    :close-on-esc="state.submitting ? false : true"
    overlay-class="z-[99999] bg-lx-surface-hover backdrop-blur-sm transition-all duration-200 select-none"
    :panel-class="panelClass"
    :aria-label="t('settings.remote.reconnectTitle')"
    transition-name="lx-modal"
    @close="closeRemotePairing"
  >
    <div class="flex items-start justify-between gap-3">
      <div class="min-w-0">
        <h3 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">
          {{ t('settings.remote.reconnectTitle') }}
        </h3>
        <p class="mt-1 truncate font-mono text-xs text-lx-tertiary" :title="state.baseUrl">{{ state.baseUrl }}</p>
      </div>
      <button
        type="button"
        class="p-1 rounded-md text-lx-muted transition-colors hover:text-lx-secondary cursor-pointer"
        :aria-label="t('common.close')"
        :disabled="state.submitting"
        @click="closeRemotePairing"
      >
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2"><path d="M18 6 6 18M6 6l12 12" /></svg>
      </button>
    </div>

    <p class="text-xs sm:text-sm text-lx-muted leading-relaxed">{{ t('settings.remote.reconnectHint') }}</p>

    <div v-if="identityChanged" class="rounded-xl border border-lx-warning/40 bg-lx-warning-soft p-3 text-xs text-lx-warning leading-relaxed">
      <p>{{ t('settings.remote.reconnectIdentityChanged') }}</p>
      <button
        v-if="state.staleInstanceId"
        type="button"
        :disabled="state.submitting"
        :class="secondaryBtn"
        class="mt-2"
        @click="removeStaleBackend"
      >{{ t('settings.remote.reconnectRemoveStale') }}</button>
    </div>

    <div class="flex justify-center">
      <CodeSlots
        :length="PAIRING_CODE_LENGTH"
        :status="codeStatus"
        :disabled="state.submitting"
        auto-focus
        :aria-label="t('settings.remote.reconnectCodeAria')"
        :success-text="t('settings.remote.reconnectCodeSuccess')"
        :progress-text="t('settings.remote.reconnectCodeProgress')"
        @complete="handleComplete"
        @change="codeStatus = 'idle'"
      />
    </div>

    <p v-if="state.error" role="alert" class="text-xs sm:text-sm text-lx-danger leading-relaxed break-words">{{ state.error }}</p>
    <p v-else-if="state.submitting" class="text-xs sm:text-sm text-lx-muted">{{ t('settings.remote.reconnectSubmitting') }}</p>

    <div class="flex justify-end">
      <button
        type="button"
        :disabled="state.submitting"
        :class="secondaryBtn"
        @click="closeRemotePairing"
      >{{ t('common.cancel') }}</button>
    </div>
  </LxModal>
</template>
