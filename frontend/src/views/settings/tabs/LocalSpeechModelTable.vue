<script setup lang="ts">
import {Delete02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import {useI18n} from '../../../i18n';
import type {LocalSpeechModelRow} from './useCompactionTab';

/**
 * 本地语音模型列表（朗读与语音输入共用）：支持下载进度、取消、选用与删除；
 * 仅语音输入列表展示语言质量评级列。
 */
withDefaults(defineProps<{
  rows: LocalSpeechModelRow[];
  showQuality?: boolean;
  testId?: string;
}>(), {
  showQuality: true,
  testId: undefined,
});

const emit = defineEmits<{
  (e: 'download', id: string): void;
  (e: 'cancel', id: string): void;
  (e: 'use', id: string): void;
  (e: 'delete', id: string): void;
}>();

const {t} = useI18n();

const hintClass = 'text-lx-fs-sm leading-relaxed text-lx-muted';
const primaryBtnClass =
  'h-8 px-3 rounded-xl text-xs font-medium transition cursor-pointer bg-lx-accent text-lx-on-accent hover:bg-lx-accent-hover disabled:cursor-not-allowed disabled:opacity-50';
const ghostBtnClass =
  'h-8 px-3 rounded-xl border text-xs font-medium transition cursor-pointer border-lx-border text-lx-secondary hover:bg-lx-surface-hover disabled:cursor-not-allowed disabled:opacity-50';
</script>

<template>
  <div class="overflow-x-auto rounded-xl border border-lx-border-faint" :data-testid="testId">
    <table class="w-full text-left text-xs border-collapse">
      <thead>
        <tr class="border-b border-lx-border-faint bg-lx-surface-sunken text-lx-fs-sm text-lx-muted">
          <th scope="col" class="px-3 py-2 font-medium">{{ t('settings.compaction.localModelColModel') }}</th>
          <th v-if="showQuality" scope="col" class="px-2.5 py-2 font-medium whitespace-nowrap">{{ t('settings.compaction.localModelColQuality') }}</th>
          <th scope="col" class="px-2.5 py-2 font-medium whitespace-nowrap">{{ t('settings.compaction.localModelColSize') }}</th>
          <th scope="col" class="px-3 py-2 font-medium text-right whitespace-nowrap">{{ t('settings.compaction.localModelColAction') }}</th>
        </tr>
      </thead>
      <tbody>
        <tr
          v-for="row in rows"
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
          <td v-if="showQuality" class="px-2.5 py-2.5 whitespace-nowrap">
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
            <span class="block">{{ row.sizeText }}</span>
            <span v-if="row.diskText" class="block text-lx-fs-sm text-lx-muted">{{ row.diskText }}</span>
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
                  @click="emit('use', row.model.id)"
                >
                  {{ t('settings.compaction.localModelUse') }}
                </button>
                <button
                  type="button"
                  class="inline-flex h-8 w-8 items-center justify-center rounded-xl border border-lx-border text-lx-muted hover:text-lx-danger hover:bg-lx-surface-hover transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50"
                  :aria-label="`${t('settings.compaction.localModelDelete')} ${row.model.name}`"
                  :disabled="row.busy"
                  @click="emit('delete', row.model.id)"
                >
                  <HugeiconsIcon :icon="Delete02Icon as IconArray" :size="14" :stroke-width="1.8" aria-hidden="true" />
                </button>
              </template>
              <template v-else-if="row.model.status === 'DOWNLOADING'">
                <button
                  type="button"
                  :class="ghostBtnClass"
                  :disabled="row.busy"
                  @click="emit('cancel', row.model.id)"
                >
                  {{ t('settings.compaction.localModelCancel') }}
                </button>
              </template>
              <template v-else>
                <button
                  type="button"
                  :class="row.recommended ? primaryBtnClass : ghostBtnClass"
                  :disabled="row.busy || row.unsupported || !row.model.downloadable"
                  @click="emit('download', row.model.id)"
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
