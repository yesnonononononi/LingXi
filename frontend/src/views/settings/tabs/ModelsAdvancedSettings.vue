<script setup lang="ts">
import {t} from '../../../i18n';
import {useModelAdvancedSettings} from './useModelAdvancedSettings';

/**
 * 模型页底部的高级设置区：流式输出与重试策略。
 *
 * <p>两个开关都不常用，却都影响「所有对话」的表现，所以不占列表主位的视觉权重 ——
 * 默认折叠，展开后才是可配置项。</p>
 */
const {
  store,
  retriesDraft,
  delayDraft,
  error,
  saved,
  saving,
  streamChatDisabled,
  toggleStreamChat,
  saveRetries,
} = useModelAdvancedSettings();

const fieldClass =
  'w-full h-9 px-3 rounded-xl text-xs border border-lx-border bg-lx-surface-sunken text-lx-primary placeholder:text-lx-faint outline-none focus:border-lx-border-strong focus:ring-2 focus:ring-lx-surface-active transition disabled:opacity-50';
const labelClass = 'block text-xs font-medium text-lx-primary-soft mb-1.5';
const saveBtnClass =
  'inline-flex items-center justify-center h-8 px-3.5 rounded-xl text-xs font-medium bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent transition cursor-pointer shrink-0 active:scale-[0.98] disabled:cursor-not-allowed disabled:opacity-60';
</script>

<template>
  <details
    class="models-advanced group/models-advanced rounded-2xl border border-lx-border-subtle overflow-hidden transition-colors"
    data-testid="models-advanced-settings"
  >
    <summary
      class="flex cursor-pointer list-none items-center gap-3 px-4 py-3 text-xs hover:bg-lx-surface-hover transition-colors"
    >
      <span class="font-medium text-lx-primary-soft">{{ t('settings.models.advancedTitle') }}</span>
      <span class="ml-auto text-lx-muted">{{ t('settings.models.advancedSummary') }}</span>
      <svg
        class="h-3.5 w-3.5 shrink-0 text-lx-muted transition-transform group-open/models-advanced:rotate-180"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true"
      >
        <path d="m6 9 6 6 6-6" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </summary>

    <div class="border-t border-lx-border-faint px-4 py-3.5 space-y-4">
      <!-- 流式输出：全局开关，控制主对话/子 Agent 请求是否逐字流式返回 -->
      <div class="flex items-center justify-between gap-4">
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary-soft">
            {{ t('settings.models.streamChatTitle') }}
          </h5>
          <p class="text-lx-fs-sm leading-relaxed mt-0.5 text-lx-muted">
            {{ t('settings.models.streamChatDesc') }}
          </p>
        </div>
        <button
          type="button"
          role="switch"
          data-testid="stream-chat-switch"
          :aria-checked="store.streamChat"
          :aria-label="t('settings.models.streamChatToggleLabel')"
          :disabled="streamChatDisabled"
          :class="[
            'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
            store.streamChat ? 'bg-lx-accent' : 'bg-lx-surface-active',
          ]"
          @click="toggleStreamChat(!store.streamChat)"
        >
          <span
            :class="[
              'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
              store.streamChat ? 'translate-x-4' : 'translate-x-1',
            ]"
          />
        </button>
      </div>

      <!-- 重试策略：对所有对话与子 Agent 生效，次数 0 即不重试 -->
      <div class="space-y-2">
        <h5 class="text-xs font-medium text-lx-primary-soft">
          {{ t('settings.models.retryTitle') }}
        </h5>
        <p class="text-lx-fs-sm leading-relaxed text-lx-muted">
          {{ t('settings.models.retryDesc') }}
        </p>
        <div class="grid grid-cols-2 gap-3">
          <div>
            <label for="model-retry-count" :class="labelClass">
              {{ t('settings.models.retryCountLabel') }}
            </label>
            <input
              id="model-retry-count"
              v-model="retriesDraft"
              data-testid="model-retry-count"
              type="number"
              min="0"
              max="10"
              step="1"
              :disabled="saving"
              :class="fieldClass"
            />
            <p class="mt-1 text-lx-fs-sm text-lx-faint">{{ t('settings.models.retryCountHelp') }}</p>
          </div>
          <div>
            <label for="model-retry-delay" :class="labelClass">
              {{ t('settings.models.retryDelayLabel') }}
            </label>
            <input
              id="model-retry-delay"
              v-model="delayDraft"
              data-testid="model-retry-delay-seconds"
              type="number"
              min="1"
              max="60"
              step="1"
              :disabled="saving"
              :class="fieldClass"
            />
            <p class="mt-1 text-lx-fs-sm text-lx-faint">{{ t('settings.models.retryDelayHelp') }}</p>
          </div>
        </div>
        <div class="flex items-center justify-between gap-3">
          <p v-if="error" class="text-xs text-lx-danger">{{ error }}</p>
          <p v-else-if="saved" class="text-xs text-lx-success">{{ saved }}</p>
          <span v-else />
          <button
            type="button"
            data-testid="model-retry-save"
            :disabled="saving"
            :class="saveBtnClass"
            @click="saveRetries()"
          >
            {{ saving ? t('common.saving') : t('settings.models.retrySave') }}
          </button>
        </div>
      </div>
    </div>
  </details>
</template>

<style scoped>
.models-advanced > summary::-webkit-details-marker { display: none; }
</style>
