<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import type {WorkspaceRequest} from '../../types/chat';
import {extractDirName} from '../../utils/path';
import {isElectron, openDirectoryPicker} from '../../utils/platform';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';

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
    'w-full max-w-md rounded-2xl border p-6 transition-all shadow-2xl',
    isDark.value
      ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' ')
);


const pathInput = ref('');
const errorMsg = ref('');
const showManualInput = ref(false);

const detectedProjectName = computed(() => {
  const trimmed = pathInput.value.trim();
  return extractDirName(trimmed) || (trimmed ? t('chat.workspace.unnamedProject') : '');
});

const pickFolder = async () => {
  errorMsg.value = '';
  if (isElectron()) {
    const selected = await openDirectoryPicker();
    if (selected) {
      pathInput.value = selected;
    }
    return;
  }

  try {
    const dirHandle = await window.showDirectoryPicker?.();
    if (dirHandle?.name) {
      pathInput.value = dirHandle.name;
    }
  } catch {
    // 用户取消或无权限
  }
};

const handleDrop = (e: DragEvent) => {
  e.preventDefault();
  errorMsg.value = '';
  const items = e.dataTransfer?.items;
  if (items && items.length > 0) {
    const item = items[0] as DataTransferItemWithEntry;
    const entry = item.webkitGetAsEntry?.();
    if (entry && entry.isDirectory) {
      pathInput.value = entry.name;
      return;
    }
  }
  const files = e.dataTransfer?.files;
  if (files && files.length > 0) {
    const filePath = (files[0] as FileWithPath).path;
    if (filePath) {
      pathInput.value = filePath;
      return;
    }
    pathInput.value = files[0].name;
  }
};

watch(
  () => props.isOpen,
  (open) => {
    if (!open) return;
    pathInput.value = '';
    errorMsg.value = '';
    showManualInput.value = false;
  },
  { immediate: true }
);

const handleSave = () => {
  errorMsg.value = '';
  const trimmedPath = pathInput.value.trim();
  if (!trimmedPath) {
    errorMsg.value = t('chat.workspace.errNoDir');
    return;
  }
  const folderName = extractDirName(trimmedPath);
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
    :close-on-esc="false"
    @close="emit('close')"
  >
    <!-- 头部：标题与关闭按钮 -->
    <div class="flex items-center justify-between pb-3 border-b" :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <h3 class="text-base font-semibold flex items-center gap-2.5">
        <svg
          class="w-5 h-5 transition-transform"
          :class="isDark ? 'text-lx-primary drop-shadow-[0_0_8px_color-mix(in_srgb,var(--lx-text-primary)_60%,transparent)]' : 'text-lx-secondary'"
          fill="none"
          stroke="currentColor"
          viewBox="0 0 24 24"
        >
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
        </svg>
        <span :class="isDark ? 'text-lx-primary text-glow-white tracking-wide' : 'text-lx-primary'">{{ t('chat.workspace.title') }}</span>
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
      <div v-if="errorMsg" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ errorMsg }}
      </div>

      <!-- 交互主区：未选择目录时的大选择卡片 -->
      <div v-if="!pathInput">
        <button
          type="button"
          @click="pickFolder"
          @dragover.prevent
          @drop="handleDrop"
          class="w-full flex flex-col items-center justify-center p-7 rounded-2xl border border-dashed transition-all duration-200 group cursor-pointer"
          :class="isDark
            ? 'bg-lx-canvas/60 border-lx-border-subtle hover:border-lx-border-subtle hover:bg-lx-surface-hover hover:shadow-[0_0_24px_color-mix(in_srgb,var(--lx-text-primary)_8%,transparent)]'
            : 'bg-lx-canvas-subtle border-lx-border-strong hover:border-lx-border hover:bg-lx-surface-sunken'"
        >
          <div
            class="w-13 h-13 rounded-2xl flex items-center justify-center mb-3 transition-transform group-hover:scale-105"
            :class="isDark
              ? 'bg-lx-surface-hover text-lx-primary border border-lx-border-subtle shadow-[0_0_16px_color-mix(in_srgb,var(--lx-text-primary)_20%,transparent)]'
              : 'bg-lx-surface-active text-lx-primary-soft border border-lx-border-strong'"
          >
            <svg class="w-6 h-6" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
            </svg>
          </div>
          <span
            class="text-sm font-medium transition"
            :class="isDark ? 'text-lx-primary text-glow-white' : 'text-lx-primary'"
          >
            {{ t('chat.workspace.clickSelect') }}
          </span>
          <span class="mt-1 text-xs text-lx-muted">
            {{ t('chat.workspace.autoDetect') }}
          </span>
        </button>
      </div>

      <!-- 交互主区：已选择目录时的信息卡片 -->
      <div v-else>
        <div
          class="p-4 rounded-2xl border transition-all"
          :class="isDark ? 'bg-lx-canvas/80 border-lx-border-subtle shadow-[0_0_20px_color-mix(in_srgb,var(--lx-text-primary)_5%,transparent)]' : 'bg-lx-canvas-subtle border-lx-border'"
        >
          <div class="flex items-center justify-between gap-3">
            <div class="flex items-center gap-3 overflow-hidden min-w-0">
              <div
                class="w-10 h-10 rounded-xl flex items-center justify-center shrink-0 border"
                :class="isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary shadow-[0_0_12px_color-mix(in_srgb,var(--lx-text-primary)_20%,transparent)]' : 'bg-lx-surface-active border-lx-border-strong text-lx-primary-soft'"
              >
                <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
                </svg>
              </div>
              <div class="truncate min-w-0">
                <div class="text-lx-fs-sm text-lx-muted">{{ t('chat.workspace.detectedName') }}</div>
                <div class="font-semibold text-sm truncate mt-0.5" :class="isDark ? 'text-lx-primary text-glow-white' : 'text-lx-primary'">
                  {{ detectedProjectName }}
                </div>
                <div class="text-lx-fs-sm truncate font-mono text-lx-muted mt-0.5" :title="pathInput">
                  {{ pathInput }}
                </div>
              </div>
            </div>
            <button
              type="button"
              @click="pickFolder"
              class="px-2.5 py-1.5 text-xs rounded-xl border shrink-0 transition cursor-pointer"
              :class="isDark ? 'border-lx-border-subtle text-lx-tertiary hover:text-lx-primary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-sunken'"
            >
              {{ t('chat.workspace.change') }}
            </button>
          </div>
        </div>
      </div>

      <!-- 高级折叠项：手动微调或输入路径 -->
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
        <div v-if="showManualInput" class="mt-2 space-y-1">
          <input
            v-model="pathInput"
            @keyup.enter="handleSave"
            :placeholder="t('chat.workspace.pathPlaceholder')"
            :class="[
              'w-full px-3 py-2 rounded-xl border text-xs font-mono outline-none transition',
              isDark
                ? 'bg-lx-surface-hover border-lx-border-subtle focus:border-lx-border-subtle text-lx-primary placeholder:text-lx-faint'
                : 'bg-lx-canvas-subtle border-lx-border-strong focus:border-lx-border-strong text-lx-primary placeholder:text-lx-faint'
            ]"
          />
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
