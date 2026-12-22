<script setup lang="ts">
/**
 * 首屏启动画面：后端未就绪时占据内容区，就绪后由 App 换成业务页面。
 *
 * <p>失败态给三条出路：重试（让宿主重新拉起）、打开日志目录、仍然进入（降级到既有错误提示）。</p>
 */
import {computed} from 'vue';
import {t} from '../../i18n';

const props = defineProps<{ phase: 'starting' | 'failed'; failure: string | null }>();
const emit = defineEmits<{(e: 'retry'): void; (e: 'open-log'): void; (e: 'enter'): void}>();

/** 宿主只回机器码，这里按白名单映射文案：认不出的码一律落回通用失败原因。 */
const REASON_KEYS: Record<string, string> = {
  portBusy: 'backendBoot.reason.portBusy',
  artifactMissing: 'backendBoot.reason.artifactMissing',
  spawnFailed: 'backendBoot.reason.spawnFailed',
  exited: 'backendBoot.reason.exited',
  timeout: 'backendBoot.reason.timeout',
};

const reasonText = computed(() => t(REASON_KEYS[props.failure ?? ''] ?? 'backendBoot.reason.unknown'));

const actionClass =
  'cursor-pointer rounded-lx-sm border border-lx-border px-3 py-1.5 text-lx-fs-sm text-lx-primary transition-colors hover:bg-lx-surface-hover';
</script>

<template>
  <div class="h-dvh flex flex-col items-center justify-center gap-3 px-6 text-center">
    <template v-if="phase === 'failed'">
      <p class="text-lx-fs-md font-medium text-lx-primary">{{ t('backendBoot.failedTitle') }}</p>
      <p class="max-w-xl text-lx-fs-sm text-lx-muted">{{ reasonText }}</p>
      <div class="flex items-center gap-2">
        <button type="button" :class="actionClass" @click="emit('retry')">{{ t('common.retry') }}</button>
        <button type="button" :class="actionClass" @click="emit('open-log')">{{ t('backendBoot.openLog') }}</button>
        <button type="button" :class="actionClass" @click="emit('enter')">{{ t('backendBoot.enterAnyway') }}</button>
      </div>
    </template>
    <span v-else class="lx-sweep-text text-lx-fs-sm text-lx-muted">{{ t('backendBoot.starting') }}</span>
  </div>
</template>
