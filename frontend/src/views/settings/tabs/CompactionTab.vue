<script setup lang="ts">
import {computed, useId} from 'vue';
import {useI18n} from '../../../i18n';
import {useCompactionTab} from './useCompactionTab';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import ModelSelectTrigger from '../../../components/model/ModelSelectTrigger.vue';
import LxInput from '../../../components/common/LxInput.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';

/**
 * 其它模型配置页：文本旁路模型一处配置（压缩 / 指令预测 / 会话命名 / 记忆沉淀），生图模型独立成卡，
 * 语音模型（朗读 / 语音输入两路）再一张卡，末尾保留压缩参数只读视图。配色与间距对齐 GeneralTab 的 lx-* 令牌规范。
 */
defineProps<{
  isDark?: boolean;
}>();

const emit = defineEmits<{
  (e: 'back'): void;
  (e: 'openModels'): void;
}>();

const { t } = useI18n();
const id = useId();
const {
  bypassSelectedId,
  bypassOptions,
  bypassDisabled,
  bypassUnavailable,
  bypassMissingKey,
  bypassSaveError,
  chooseBypass,
  bypassSwitches,
  bypassNotConfigured,
  switchError,
  readyModelsEmpty,
  imageSelectedId,
  imageOptions,
  imageUnavailable,
  imageDisabled,
  imageSaveError,
  imageLimitDraft,
  chooseImage,
  saveImageLimit,
  speechSelectedId,
  speechOptions,
  speechDisabled,
  speechUnavailable,
  speechSaveError,
  chooseSpeech,
  transcriptionSelectedId,
  transcriptionOptions,
  transcriptionDisabled,
  transcriptionUnavailable,
  transcriptionSaveError,
  chooseTranscription,
  audioModelsMissing,
  params,
  loading,
  loadError,
  paramsError,
  load,
} = useCompactionTab();

const cardClass = 'rounded-2xl border border-lx-border-subtle';
const titleClass = 'text-xs font-semibold text-lx-primary-soft dark:text-lx-primary';
const hintClass = 'text-lx-fs-sm leading-relaxed text-lx-muted';
const ghostBtnClass =
  'h-8 px-3 rounded-xl border text-xs font-medium transition cursor-pointer border-lx-border text-lx-secondary hover:bg-lx-surface-hover';
const trackClass = 'h-1.5 w-full rounded-full overflow-hidden bg-lx-surface-active';
const fillClass = 'h-full rounded-full bg-lx-accent';

/** 参数展示值：缺失时显示 —，不要伪造一个看起来正常的数字。 */
const ratioText = computed(() => (params.value?.modelThreshold == null ? '—' : params.value.modelThreshold.toFixed(2)));
const attemptsText = computed(() => (params.value == null ? '—' : String(params.value.maxSummaryAttempts ?? 1)));
const maxTokensText = computed(() => (params.value?.compactMaxTokens == null ? '—' : String(params.value.compactMaxTokens)));

/** 阈值滑块填充比：0.5~1.0 映射到 0~100%，越界夹住。 */
const ratioFill = computed(() => {
  const value = params.value?.modelThreshold;
  if (value == null) return 0;
  return Math.max(0, Math.min(1, (value - 0.5) / 0.5)) * 100;
});
const attemptsFill = computed(() => {
  const value = params.value?.maxSummaryAttempts ?? 1;
  return Math.max(0, Math.min(1, (value - 1) / 4)) * 100;
});
const maxTokensFill = computed(() => {
  const value = params.value?.compactMaxTokens;
  if (value == null) return 0;
  return Math.max(0, Math.min(1, value / 65536)) * 100;
});
</script>

<template>
  <div class="space-y-4" data-testid="compaction-settings">
    <div class="flex items-center gap-2.5 min-w-0 pb-1">
      <button
        type="button"
        data-testid="compaction-back"
        :title="t('settings.compaction.back')"
        class="p-1.5 rounded-xl transition cursor-pointer text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover shrink-0"
        @click="emit('back')"
      >
        <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M15 19l-7-7 7-7" />
        </svg>
      </button>
      <div class="min-w-0">
        <h4 class="text-sm font-bold tracking-tight text-lx-primary">{{ t('settings.compaction.title') }}</h4>
        <p :class="hintClass">{{ t('settings.compaction.subtitle') }}</p>
      </div>
    </div>

    <div v-if="loadError" class="py-6 text-center text-xs border border-dashed rounded-2xl border-lx-border-subtle">
      <div class="text-lx-danger">{{ loadError }}</div>
      <button type="button" class="mt-2 underline cursor-pointer text-lx-muted" @click="load">
        {{ t('settings.compaction.retry') }}
      </button>
    </div>

    <!-- 首次与重试加载：整页骨架占位，避免把「模型目录还没到」误画成「一个可用模型都没有」 -->
    <div v-else-if="loading" data-testid="compaction-skeleton">
      <LxSkeleton variant="form" :rows="2" :label="t('settings.compaction.loading')" />
    </div>

    <template v-else>
      <!-- 旁路模型：文本旁路用途共用一个模型，下方开关决定各功能是否执行 -->
      <section :class="cardClass" data-testid="bypass-model-card">
        <div class="px-4 py-3.5 space-y-2.5">
          <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div class="min-w-0 flex-1">
              <h5 class="text-xs font-medium text-lx-primary-soft truncate">{{ t('settings.compaction.bypassTitle') }}</h5>
              <p :class="[hintClass, 'mt-0.5']">{{ t('settings.compaction.bypassHelp') }}</p>
            </div>
            <div v-if="bypassOptions.length" class="w-full sm:w-52 shrink-0">
              <SettingsSelect
                :id="`${id}-bypass-model`"
                :label="t('settings.compaction.bypassChoose')"
                :model-value="bypassSelectedId"
                :options="bypassOptions"
                :disabled="bypassDisabled"
                data-testid="bypass-model-select"
                @update:model-value="chooseBypass"
              >
                <!-- 触发器：提供商图标 + 「提供商 / 模型」，与聊天区模型选择器同一口径 -->
                <template #trigger="{ selected, isOpen: menuOpen }">
                  <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="t('settings.compaction.bypassChoose')" />
                </template>
              </SettingsSelect>
            </div>
          </div>

          <p v-if="bypassNotConfigured" class="text-lx-fs-sm text-lx-warning" data-testid="bypass-missing-model-warning">
            {{ t('settings.compaction.bypassNotConfigured') }}
          </p>
          <p v-if="bypassUnavailable" class="text-lx-fs-sm text-lx-warning">{{ t('settings.compaction.bypassUnavailable') }}</p>
          <p v-if="bypassMissingKey" class="text-lx-fs-sm text-lx-warning">{{ t('settings.compaction.bypassMissingKey') }}</p>
          <p v-if="bypassSaveError || switchError" class="text-lx-fs-sm text-lx-danger" role="alert">
            {{ bypassSaveError || switchError }}
          </p>
          <div v-if="readyModelsEmpty">
            <div class="text-xs text-lx-secondary">{{ t('settings.compaction.empty') }}</div>
            <p :class="[hintClass, 'mt-1']">{{ t('settings.compaction.emptyHelp') }}</p>
            <button type="button" :class="[ghostBtnClass, 'mt-2']" @click="emit('openModels')">
              {{ t('settings.compaction.addModel') }}
            </button>
          </div>

          <!-- 功能开关：开关只表示「要不要跑」，模型配置另算，未配好时上方的警告说明后果 -->
          <div class="pt-2 border-t border-lx-border-faint">
            <div
              v-for="(item, index) in bypassSwitches"
              :key="item.key"
              :class="['flex items-center justify-between gap-4 py-2', index > 0 ? 'border-t border-lx-border-faint' : '']"
              :data-testid="`${item.testId}-row`"
            >
              <div class="min-w-0">
                <h5 class="text-xs font-medium text-lx-primary-soft">{{ item.title }}</h5>
                <p :class="[hintClass, 'mt-0.5']">{{ item.description }}</p>
              </div>
              <button
                type="button"
                role="switch"
                :data-testid="item.testId"
                :aria-checked="item.enabled"
                :aria-label="item.title"
                :disabled="item.disabled"
                :class="[
                  'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                  item.enabled ? 'bg-lx-accent' : 'bg-lx-surface-active',
                ]"
                @click="item.onToggle(!item.enabled)"
              >
                <span :class="['absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition', item.enabled ? 'translate-x-4' : 'translate-x-1']" />
              </button>
            </div>
          </div>
        </div>
      </section>

      <!-- 生图模型：图片能力与文本模型互斥，独立成卡，模型非空即启用 -->
      <section :class="cardClass" data-testid="image-model-card">
        <div class="px-4 py-3.5 space-y-2.5">
          <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <div class="min-w-0 flex-1">
              <h5 class="text-xs font-medium text-lx-primary-soft truncate">{{ t('settings.compaction.imageTitle') }}</h5>
              <p :class="[hintClass, 'mt-0.5']">{{ t('settings.compaction.imageHelp') }}</p>
            </div>
            <div v-if="imageOptions.length" class="w-full sm:w-52 shrink-0">
              <SettingsSelect
                :id="`${id}-image-model`"
                :label="t('settings.compaction.imageChoose')"
                :model-value="imageSelectedId"
                :options="imageOptions"
                :disabled="imageDisabled"
                data-testid="image-model-select"
                @update:model-value="chooseImage"
              >
                <template #trigger="{ selected, isOpen: menuOpen }">
                  <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="t('settings.compaction.imageChoose')" />
                </template>
              </SettingsSelect>
            </div>
          </div>

          <div class="flex items-center justify-between gap-4 rounded-xl border border-lx-border-faint bg-lx-field-bg dark:bg-lx-surface-sunken px-3.5 py-2.5">
            <div class="min-w-0">
              <label :for="`${id}-image-limit`" class="block text-xs font-medium text-lx-secondary">{{ t('settings.compaction.imageLimit') }}</label>
              <p :class="[hintClass, 'mt-0.5']">{{ t('settings.compaction.imageLimitHelp') }}</p>
            </div>
            <LxInput
              :id="`${id}-image-limit`"
              v-model="imageLimitDraft"
              type="number"
              min="0"
              max="20"
              step="1"
              :disabled="imageDisabled"
              data-testid="image-generation-limit"
              align="right"
              class="h-9 w-24 shrink-0 tabular-nums"
              @change="saveImageLimit"
            />
          </div>

          <p v-if="imageUnavailable" class="text-lx-fs-sm text-lx-warning">{{ t('settings.compaction.imageUnavailable') }}</p>
          <p v-if="imageSaveError" class="text-lx-fs-sm text-lx-danger" role="alert">{{ imageSaveError }}</p>
          <div v-if="imageOptions.length === 1">
            <button type="button" :class="ghostBtnClass" @click="emit('openModels')">{{ t('settings.compaction.addModel') }}</button>
          </div>
        </div>
      </section>

      <!-- 语音模型：朗读（合成）与语音输入（转写）现实里不是同一个模型，同卡两路各选一个 -->
      <section :class="cardClass" data-testid="speech-model-card">
        <div class="px-4 py-3.5 space-y-2.5">
          <div class="min-w-0">
            <h5 class="text-xs font-medium text-lx-primary-soft truncate">{{ t('settings.compaction.speechTitle') }}</h5>
            <p :class="[hintClass, 'mt-0.5']">{{ t('settings.compaction.speechHelp') }}</p>
          </div>

          <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <label :for="`${id}-speech-model`" class="min-w-0 text-xs font-medium text-lx-secondary">{{ t('settings.compaction.speechChoose') }}</label>
            <div class="w-full sm:w-52 shrink-0">
              <SettingsSelect
                :id="`${id}-speech-model`"
                :label="t('settings.compaction.speechChoose')"
                :model-value="speechSelectedId"
                :options="speechOptions"
                :disabled="speechDisabled"
                data-testid="speech-model-select"
                @update:model-value="chooseSpeech"
              >
                <template #trigger="{ selected, isOpen: menuOpen }">
                  <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="t('settings.compaction.speechChoose')" />
                </template>
              </SettingsSelect>
            </div>
          </div>

          <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
            <label :for="`${id}-transcription-model`" class="min-w-0 text-xs font-medium text-lx-secondary">{{ t('settings.compaction.transcriptionChoose') }}</label>
            <div class="w-full sm:w-52 shrink-0">
              <SettingsSelect
                :id="`${id}-transcription-model`"
                :label="t('settings.compaction.transcriptionChoose')"
                :model-value="transcriptionSelectedId"
                :options="transcriptionOptions"
                :disabled="transcriptionDisabled"
                data-testid="transcription-model-select"
                @update:model-value="chooseTranscription"
              >
                <template #trigger="{ selected, isOpen: menuOpen }">
                  <ModelSelectTrigger :selected="selected" :is-open="menuOpen" :placeholder="t('settings.compaction.transcriptionChoose')" />
                </template>
              </SettingsSelect>
            </div>
          </div>

          <p v-if="speechUnavailable || transcriptionUnavailable" class="text-lx-fs-sm text-lx-warning">
            {{ t('settings.compaction.speechUnavailable') }}
          </p>
          <p v-if="speechSaveError || transcriptionSaveError" class="text-lx-fs-sm text-lx-danger" role="alert">
            {{ speechSaveError || transcriptionSaveError }}
          </p>
          <div v-if="audioModelsMissing">
            <div class="text-xs text-lx-secondary">{{ t('settings.compaction.speechEmpty') }}</div>
            <p :class="[hintClass, 'mt-1']">{{ t('settings.compaction.speechEmptyHelp') }}</p>
            <button type="button" :class="[ghostBtnClass, 'mt-2']" @click="emit('openModels')">{{ t('settings.compaction.addModel') }}</button>
          </div>
        </div>
      </section>

      <!-- 高级设置：真值只读，滑块只是把数字可视化 -->
      <section :class="[cardClass, 'p-4 space-y-3']" data-testid="compaction-advanced-card">
        <div class="min-w-0">
          <h5 :class="titleClass">{{ t('settings.compaction.sectionAdvanced') }}</h5>
          <p :class="[hintClass, 'mt-0.5']">{{ t('settings.compaction.sectionAdvancedDesc') }}</p>
        </div>

        <div class="space-y-3 pt-1 border-t border-lx-border-faint">
          <div v-if="paramsError" class="text-xs text-lx-danger pt-2" role="alert">
            {{ paramsError }}
            <button type="button" class="ml-1 underline cursor-pointer text-lx-muted" @click="load">
              {{ t('settings.compaction.retry') }}
            </button>
          </div>
          <template v-else>
            <div class="space-y-1.5 pt-2">
              <div class="flex items-baseline justify-between gap-2">
                <span class="text-xs font-medium text-lx-secondary">{{ t('settings.compaction.threshold') }}</span>
                <span class="text-xs font-mono text-lx-primary tabular-nums">{{ ratioText }}</span>
              </div>
              <div :class="trackClass" role="img" :aria-label="`${t('settings.compaction.threshold')} ${ratioText}`">
                <div :class="fillClass" :style="{ width: `${ratioFill}%` }" />
              </div>
              <p :class="hintClass">{{ t('settings.compaction.thresholdHelp') }}</p>
            </div>

            <div class="space-y-1.5">
              <div class="flex items-baseline justify-between gap-2">
                <span class="text-xs font-medium text-lx-secondary">{{ t('settings.compaction.attempts') }}</span>
                <span class="text-xs font-mono text-lx-primary tabular-nums">{{ attemptsText }} {{ t('settings.compaction.unitTimes') }}</span>
              </div>
              <div :class="trackClass" role="img" :aria-label="`${t('settings.compaction.attempts')} ${attemptsText}`">
                <div :class="fillClass" :style="{ width: `${attemptsFill}%` }" />
              </div>
              <p :class="hintClass">{{ t('settings.compaction.attemptsHelp') }}</p>
            </div>

            <div class="space-y-1.5">
              <div class="flex items-baseline justify-between gap-2">
                <span class="text-xs font-medium text-lx-secondary">{{ t('settings.compaction.maxTokens') }}</span>
                <span class="text-xs font-mono text-lx-primary tabular-nums">{{ maxTokensText }} {{ t('settings.compaction.unitTokens') }}</span>
              </div>
              <div :class="trackClass" role="img" :aria-label="`${t('settings.compaction.maxTokens')} ${maxTokensText}`">
                <div :class="fillClass" :style="{ width: `${maxTokensFill}%` }" />
              </div>
              <p :class="hintClass">{{ t('settings.compaction.maxTokensHelp') }}</p>
            </div>
          </template>
        </div>
      </section>
    </template>
  </div>
</template>
