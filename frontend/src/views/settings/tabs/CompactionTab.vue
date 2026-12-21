<script setup lang="ts">
import {computed, useId} from 'vue';
import {Delete02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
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
  chooseBypass,
  bypassSwitches,
  bypassNotConfigured,
  readyModelsEmpty,
  imageSelectedId,
  imageOptions,
  imageUnavailable,
  imageDisabled,
  imageLimitDraft,
  chooseImage,
  saveImageLimit,
  speechSelectedId,
  speechOptions,
  speechDisabled,
  speechUnavailable,
  chooseSpeech,
  transcriptionSelectedId,
  transcriptionOptions,
  transcriptionDisabled,
  transcriptionUnavailable,
  chooseTranscription,
  transcriptionMode,
  transcriptionModeDisabled,
  chooseTranscriptionMode,
  transcriptionLanguage,
  transcriptionLanguageOptions,
  transcriptionLanguageDisabled,
  chooseTranscriptionLanguage,
  localOverview,
  localModelRows,
  localModelsError,
  localRuntimeBusy,
  localStatusAnnouncement,
  reloadLocalModels,
  downloadLocalModel,
  cancelLocalModelDownload,
  chooseLocalTranscriptionModel,
  deleteLocalModel,
  installLocalRuntime,
  cancelLocalRuntimeDownload,
  uninstallLocalRuntime,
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
const primaryBtnClass =
  'h-8 px-3 rounded-xl text-xs font-medium transition cursor-pointer bg-lx-accent text-lx-on-accent hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50';
const ghostBtnClass =
  'h-8 px-3 rounded-xl border text-xs font-medium transition cursor-pointer border-lx-border text-lx-secondary hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-50';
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
/** 摘要尝试次数填充比：1~9 映射到 0~100%，越界夹住。 */
const attemptsFill = computed(() => {
  const value = params.value?.maxSummaryAttempts ?? 1;
  return Math.max(0, Math.min(1, (value - 1) / 8)) * 100;
});
const maxTokensFill = computed(() => {
  const value = params.value?.compactMaxTokens;
  if (value == null) return 0;
  return Math.max(0, Math.min(1, value / 65536)) * 100;
});
</script>

<template>
  <div class="space-y-4" data-testid="compaction-settings">
    <p :class="hintClass">{{ t('settings.compaction.subtitle') }}</p>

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

          <div class="pt-2 border-t border-lx-border-faint space-y-2.5">
            <!-- 语音输入方式：[这台电脑 | 云端] 分段开关 -->
            <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <span :id="`${id}-transcription-mode-label`" class="min-w-0 text-xs font-medium text-lx-secondary">
                {{ t('settings.compaction.transcriptionMode') }}
              </span>
              <div
                role="radiogroup"
                :aria-labelledby="`${id}-transcription-mode-label`"
                data-testid="transcription-mode-switch"
                class="inline-flex shrink-0 rounded-xl border border-lx-border-subtle bg-lx-surface-sunken p-0.5"
              >
                <button
                  type="button"
                  role="radio"
                  :aria-checked="transcriptionMode === 'LOCAL'"
                  :disabled="transcriptionModeDisabled"
                  data-testid="transcription-mode-local"
                  :class="[
                    'h-7 px-3 rounded-lg text-xs font-medium transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                    transcriptionMode === 'LOCAL'
                      ? 'bg-lx-accent text-lx-on-accent shadow-sm'
                      : 'text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover',
                  ]"
                  @click="chooseTranscriptionMode('LOCAL')"
                >
                  {{ t('settings.compaction.transcriptionModeLocal') }}
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="transcriptionMode === 'CLOUD'"
                  :disabled="transcriptionModeDisabled"
                  data-testid="transcription-mode-cloud"
                  :class="[
                    'h-7 px-3 rounded-lg text-xs font-medium transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
                    transcriptionMode === 'CLOUD'
                      ? 'bg-lx-accent text-lx-on-accent shadow-sm'
                      : 'text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover',
                  ]"
                  @click="chooseTranscriptionMode('CLOUD')"
                >
                  {{ t('settings.compaction.transcriptionModeCloud') }}
                </button>
              </div>
            </div>

            <!-- 识别语言（云端与本地共用） -->
            <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
              <label :for="`${id}-transcription-language`" class="min-w-0 text-xs font-medium text-lx-secondary">
                {{ t('settings.compaction.transcriptionLanguage') }}
              </label>
              <div class="w-full sm:w-52 shrink-0">
                <SettingsSelect
                  :id="`${id}-transcription-language`"
                  :label="t('settings.compaction.transcriptionLanguage')"
                  :model-value="transcriptionLanguage"
                  :options="transcriptionLanguageOptions"
                  :disabled="transcriptionLanguageDisabled"
                  data-testid="transcription-language-select"
                  @update:model-value="chooseTranscriptionLanguage"
                />
              </div>
            </div>

            <!-- 云端模式：保留原有模型选择器 -->
            <template v-if="transcriptionMode === 'CLOUD'">
              <div class="flex flex-col sm:flex-row sm:items-center justify-between gap-3">
                <label :for="`${id}-transcription-model`" class="min-w-0 text-xs font-medium text-lx-secondary">
                  {{ t('settings.compaction.transcriptionChoose') }}
                </label>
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
            </template>

            <!-- 本地模式：推理运行时状态与模型清单 -->
            <div v-else class="space-y-2" data-testid="local-speech-models-panel">
              <div role="status" aria-live="polite" class="sr-only">{{ localStatusAnnouncement }}</div>

              <div v-if="localModelsError" class="rounded-xl border border-dashed border-lx-border-subtle px-3 py-2.5 text-xs text-lx-danger">
                {{ localModelsError }}
                <button type="button" class="ml-1.5 underline cursor-pointer text-lx-muted" @click="reloadLocalModels">
                  {{ t('settings.compaction.retry') }}
                </button>
              </div>

              <template v-else-if="localOverview">
                <div class="flex flex-wrap items-center justify-between gap-2 text-lx-fs-sm text-lx-muted">
                  <span>
                    {{ t('settings.compaction.localRuntimeStatus') }} · {{ localOverview.runtime.platform }}
                    <span v-if="localOverview.runtime.version"> ({{ localOverview.runtime.version }})</span>
                  </span>
                  <div class="inline-flex items-center gap-1.5">
                    <span v-if="localOverview.runtime.status === 'INSTALLED'" class="text-lx-success">
                      {{ t('settings.compaction.localRuntimeInstalled') }}
                    </span>
                    <span v-else-if="localOverview.runtime.status === 'DOWNLOADING'" class="tabular-nums text-lx-primary-soft">
                      {{ t('settings.compaction.localRuntimeDownloading') }} {{ localOverview.runtime.percent }}%
                    </span>
                    <span v-else-if="localOverview.runtime.status === 'FAILED'" class="text-lx-danger">
                      {{ localOverview.runtime.error || localOverview.runtime.unavailableReason }}
                    </span>
                    <span v-else>
                      {{ localOverview.runtime.downloadable
                        ? t('settings.compaction.localRuntimeMissing')
                        : localOverview.runtime.unavailableReason }}
                    </span>
                    <button
                      v-if="localOverview.runtime.status === 'INSTALLED'"
                      type="button"
                      :class="ghostBtnClass"
                      :disabled="localRuntimeBusy"
                      data-testid="local-runtime-uninstall"
                      @click="uninstallLocalRuntime"
                    >
                      {{ t('settings.compaction.localRuntimeUninstall') }}
                    </button>
                    <button
                      v-else-if="localOverview.runtime.status === 'DOWNLOADING'"
                      type="button"
                      :class="ghostBtnClass"
                      :disabled="localRuntimeBusy"
                      data-testid="local-runtime-cancel"
                      @click="cancelLocalRuntimeDownload"
                    >
                      {{ t('settings.compaction.localModelCancel') }}
                    </button>
                    <button
                      v-else
                      type="button"
                      :class="ghostBtnClass"
                      :disabled="localRuntimeBusy || !localOverview.runtime.downloadable"
                      data-testid="local-runtime-install"
                      @click="installLocalRuntime"
                    >
                      {{ localOverview.runtime.status === 'FAILED'
                        ? t('settings.compaction.localModelRetry')
                        : t('settings.compaction.localRuntimeInstall') }}
                    </button>
                  </div>
                </div>

                <div class="overflow-x-auto rounded-xl border border-lx-border-faint">
                  <table class="w-full text-left text-xs border-collapse">
                    <thead>
                      <tr class="border-b border-lx-border-faint bg-lx-surface-sunken text-lx-fs-sm text-lx-muted">
                        <th scope="col" class="px-3 py-2 font-medium">{{ t('settings.compaction.localModelColModel') }}</th>
                        <th scope="col" class="px-2.5 py-2 font-medium whitespace-nowrap">{{ t('settings.compaction.localModelColQuality') }}</th>
                        <th scope="col" class="px-2.5 py-2 font-medium whitespace-nowrap">{{ t('settings.compaction.localModelColSize') }}</th>
                        <th scope="col" class="px-3 py-2 font-medium text-right whitespace-nowrap">{{ t('settings.compaction.localModelColAction') }}</th>
                      </tr>
                    </thead>
                    <tbody>
                      <tr
                        v-for="row in localModelRows"
                        :key="row.model.id"
                        :data-testid="`local-model-row-${row.model.id}`"
                        :class="[
                          'border-t border-lx-border-faint first:border-t-0 align-middle',
                          row.unsupported ? 'opacity-50' : '',
                        ]"
                      >
                        <td class="px-3 py-2.5 min-w-0">
                          <div class="flex flex-wrap items-center gap-1.5">
                            <span class="font-medium text-lx-primary-soft">{{ row.model.name }}</span>
                            <span
                              v-if="row.recommended"
                              class="rounded-md bg-lx-accent-soft px-1.5 py-0.5 text-lx-fs-xs font-medium text-lx-accent"
                            >
                              {{ t('settings.compaction.localModelRecommended') }}
                            </span>
                          </div>
                          <p :class="[hintClass, 'mt-0.5']">{{ row.model.description }}</p>
                          <p v-if="!row.model.downloadable && row.model.unavailableReason" class="mt-0.5 text-lx-fs-sm text-lx-warning">
                            {{ row.model.unavailableReason }}
                          </p>
                          <p v-else-if="row.model.status === 'FAILED' && row.model.error" class="mt-0.5 text-lx-fs-sm text-lx-danger">
                            {{ row.model.error }}
                          </p>
                          <div v-if="row.model.status === 'DOWNLOADING'" class="mt-1.5 flex items-center gap-2">
                            <progress
                              class="local-speech-progress h-1.5 flex-1"
                              :value="row.model.percent"
                              max="100"
                              :aria-label="`${row.model.name} ${t('settings.compaction.localModelDownloading')}`"
                            />
                            <span class="text-lx-fs-sm text-lx-muted tabular-nums whitespace-nowrap">
                              {{ row.model.percent }}%
                            </span>
                          </div>
                        </td>
                        <td class="px-2.5 py-2.5 whitespace-nowrap">
                          <span
                            :class="[
                              'text-lx-fs-sm font-medium',
                              row.qualityKey === 'good' ? 'text-lx-success'
                                : row.qualityKey === 'poor' ? 'text-lx-warning'
                                : row.unsupported ? 'text-lx-danger'
                                : 'text-lx-secondary',
                            ]"
                          >
                            {{ row.qualityLabel }}
                          </span>
                        </td>
                        <td class="px-2.5 py-2.5 whitespace-nowrap text-lx-fs-sm text-lx-muted tabular-nums">
                          {{ row.sizeText }}
                        </td>
                        <td class="px-3 py-2.5 text-right whitespace-nowrap">
                          <div class="inline-flex items-center justify-end gap-1.5">
                            <template v-if="row.model.status === 'INSTALLED'">
                              <span
                                v-if="row.active"
                                class="inline-flex h-8 items-center rounded-xl bg-lx-accent-soft px-2.5 text-xs font-medium text-lx-accent"
                              >
                                {{ t('settings.compaction.localModelInUse') }}
                              </span>
                              <button
                                v-else
                                type="button"
                                :class="ghostBtnClass"
                                :disabled="row.busy"
                                @click="chooseLocalTranscriptionModel(row.model.id)"
                              >
                                {{ t('settings.compaction.localModelUse') }}
                              </button>
                              <button
                                type="button"
                                class="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-lx-border text-lx-muted hover:text-lx-danger hover:bg-lx-surface-hover transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
                                :aria-label="`${t('settings.compaction.localModelDelete')} ${row.model.name}`"
                                :disabled="row.busy"
                                @click="deleteLocalModel(row.model.id)"
                              >
                                <HugeiconsIcon :icon="Delete02Icon as IconArray" :size="14" :stroke-width="1.8" aria-hidden="true" />
                              </button>
                            </template>
                            <template v-else-if="row.model.status === 'DOWNLOADING'">
                              <button
                                type="button"
                                :class="ghostBtnClass"
                                :disabled="row.busy"
                                @click="cancelLocalModelDownload(row.model.id)"
                              >
                                {{ t('settings.compaction.localModelCancel') }}
                              </button>
                            </template>
                            <template v-else>
                              <button
                                type="button"
                                :class="row.recommended ? primaryBtnClass : ghostBtnClass"
                                :disabled="row.busy || row.unsupported || !row.model.downloadable"
                                @click="downloadLocalModel(row.model.id)"
                              >
                                {{ row.model.status === 'FAILED'
                                  ? t('settings.compaction.localModelRetry')
                                  : t('settings.compaction.localModelDownload') }}
                              </button>
                            </template>
                          </div>
                        </td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </template>
            </div>
          </div>

          <p v-if="speechUnavailable || (transcriptionMode === 'CLOUD' && transcriptionUnavailable)" class="text-lx-fs-sm text-lx-warning">
            {{ t('settings.compaction.speechUnavailable') }}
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

<style scoped>
/* 原生 <progress> 自定义轨道与填充（WebKit/Firefox 伪元素分规则编写，遵循主题令牌） */
.local-speech-progress {
  appearance: none;
  border: 0 solid;
  border-radius: 9999px;
  overflow: clip;
  background: var(--lx-surface-active);
}

.local-speech-progress::-webkit-progress-bar {
  background: transparent;
}

.local-speech-progress::-webkit-progress-value {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}

.local-speech-progress::-moz-progress-bar {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}
</style>
