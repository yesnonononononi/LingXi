<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import type {WorkspaceRequest} from '../../types/chat';
import {extractLastSegment} from '../../utils/path';
import {useTheme} from '../../composables/useTheme';
import {toast} from '../../composables/useToast';
import {t} from '../../i18n';
import LxInput from '../common/LxInput.vue';
import RemoteDirectoryBrowser from './RemoteDirectoryBrowser.vue';

const props = defineProps<{
  isOpen: boolean;
  isDark?: boolean;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'save', data: WorkspaceRequest): void;
}>();

/** 面板样式；关闭策略交给 LxModal：本弹窗没有 Esc 关闭（沿用既有行为） */
const panelClass = computed(() =>
  [
    'w-full max-w-2xl rounded-2xl border p-6 transition-all shadow-2xl',
    isDark.value
      ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' ')
);

/** 选中路径：目录树写入、手输框读写，二选一都是同一个值。 */
const pathInput = ref('');
const showManualInput = ref(false);

/** 每次打开都从空白开始：上一轮选中的路径与折叠状态不带进新一次新建。 */
watch(
  () => props.isOpen,
  (open) => {
    if (!open) return;
    pathInput.value = '';
    showManualInput.value = false;
  },
  { immediate: true }
);

const handleSave = () => {
  const trimmedPath = pathInput.value.trim();
  if (!trimmedPath) {
    toast(t('chat.workspace.errNoDir'), 'danger');
    return;
  }
  const folderName = extractLastSegment(trimmedPath);
  const finalName = folderName || t('session.workspace');

  emit('save', {
    name: finalName,
    hostDir: trimmedPath
  });
  emit('close');
};
</script>

<template>
  <LxModal
    :open="isOpen"
    overlay-class="z-50 bg-lx-surface-hover backdrop-blur-md animate-in fade-in duration-150"
    :panel-class="panelClass"
    :aria-label="t('chat.workspace.title')"
    :close-on-backdrop="false"
    :close-on-esc="false"
    @close="emit('close')"
  >
    <!-- 头部：标题与关闭按钮 -->
    <div class="flex items-center justify-between pb-3 border-b" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <h3 class="text-base font-semibold flex items-center gap-2.5">
        <svg
          class="w-5 h-5 transition-transform"
          :class="isDark ? 'text-lx-primary' : 'text-lx-secondary'"
          fill="none"
          stroke="currentColor"
          viewBox="0 0 24 24"
        >
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
        </svg>
        <span :class="isDark ? 'text-lx-primary tracking-wide' : 'text-lx-primary'">{{ t('chat.workspace.title') }}</span>
      </h3>
      <button
        @click="emit('close')"
        class="p-1 rounded-lg text-lx-faint hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
      >
        <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
        </svg>
      </button>
    </div>

    <!-- 内容区 -->
    <div class="mt-4 space-y-4 text-sm">
      <!-- 后端目录树选择器（本机桌面端直接使用系统原生目录框，不进本弹窗） -->
      <div class="space-y-2.5">
        <p class="text-xs leading-relaxed" :class="isDark ? 'text-lx-muted' : 'text-lx-tertiary'">
          {{ t('chat.workspace.remoteHint') }}
        </p>

        <RemoteDirectoryBrowser v-model="pathInput" :is-dark="isDark" />
      </div>

      <!-- 高级折叠项：手动微调或输入路径（CSS Grid 渐入展开） -->
      <div class="pt-1">
        <button
          type="button"
          @click="showManualInput = !showManualInput"
          class="text-xs text-lx-muted hover:text-lx-secondary inline-flex items-center gap-1 transition cursor-pointer"
        >
          <span>{{ showManualInput ? t('chat.workspace.collapsePath') : t('chat.workspace.adjustPath') }}</span>
          <svg
            class="w-3.5 h-3.5 transition-transform duration-200"
            :class="showManualInput ? 'rotate-180' : ''"
            viewBox="0 0 20 20"
            fill="currentColor"
          >
            <path fill-rule="evenodd" d="M5.293 7.293a1 1 0 011.414 0L10 10.586l3.293-3.293a1 1 0 111.414 1.414l-4 4a1 1 0 01-1.414 0l-4-4a1 1 0 010-1.414z" clip-rule="evenodd" />
          </svg>
        </button>
        <div class="ws-manual-collapse" :class="{ 'is-open': showManualInput }">
          <div class="ws-manual-inner">
            <LxInput
              v-model="pathInput"
              @keyup.enter="handleSave"
              :placeholder="t('chat.workspace.pathPlaceholder')"
              class="w-full font-mono"
            />
          </div>
        </div>
      </div>
    </div>

    <!-- 底部操作按钮 -->
    <div class="mt-6 flex items-center justify-end pt-3 border-t" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <div class="flex items-center gap-2">
        <button
          type="button"
          @click="emit('close')"
          :class="[
            'px-4 py-1.5 text-xs rounded-xl border transition cursor-pointer',
            isDark ? 'border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-sunken'
          ]"
        >
          {{ t('common.cancel') }}
        </button>
        <button
          type="button"
          @click="handleSave"
          :disabled="!pathInput.trim()"
          class="px-4 py-1.5 text-xs rounded-xl font-medium transition cursor-pointer"
          :class="[
            isDark
              ? 'bg-lx-surface text-lx-primary hover:bg-lx-surface-active shadow-[0_0_20px_color-mix(in_srgb,var(--lx-text-primary)_30%,transparent)] disabled:opacity-30 disabled:pointer-events-none disabled:shadow-none'
              : 'bg-lx-surface text-lx-primary hover:bg-lx-surface-elevated disabled:opacity-40 disabled:pointer-events-none'
          ]"
        >
          {{ t('chat.workspace.createProject') }}
        </button>
      </div>
    </div>
  </LxModal>
</template>

<style scoped>
.ws-manual-collapse {
  display: grid;
  grid-template-rows: 0fr;
  opacity: 0;
  margin-top: 0;
  transition: grid-template-rows 0.22s ease, opacity 0.2s ease, margin-top 0.22s ease;
}

.ws-manual-collapse.is-open {
  grid-template-rows: 1fr;
  opacity: 1;
  margin-top: 0.5rem;
}

.ws-manual-inner {
  overflow: hidden;
}
</style>
