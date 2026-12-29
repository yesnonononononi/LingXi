<script setup lang="ts">
/**
 * 宿主统一目录选择弹窗（{@link pickDirectory} 的远端分支）：后端不在这台机器时用它挑后端目录。
 *
 * <p>树复用「新建项目」的 {@link RemoteDirectoryBrowser}；本弹窗只有选择，不创建任何业务对象。
 * 全站只挂一份（App 根），没有表单输入，Esc 与点遮罩都按取消处理。</p>
 */
import {computed, ref, watch} from 'vue';
import LxModal from './LxModal.vue';
import {t} from '../../i18n';
import {useTheme} from '../../composables/useTheme';
import {useDirectoryPicker} from '../../composables/useDirectoryPicker';
import RemoteDirectoryBrowser from '../chat/RemoteDirectoryBrowser.vue';

const {isDark: themeIsDark} = useTheme();
const {state, settle} = useDirectoryPicker();

const isOpen = computed(() => state.value.open);
const panelClass = computed(() =>
  [
    'w-full max-w-2xl rounded-2xl border p-6 transition-all shadow-2xl',
    themeIsDark.value
      ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3 backdrop-blur-2xl'
      : 'bg-lx-surface border-lx-border text-lx-primary-soft',
  ].join(' ')
);

const selectedPath = ref('');

/** 每次打开都从空白开始：树的挂载会回填后端主目录，这里只清掉上一轮的残留。 */
watch(isOpen, open => {
  if (open) selectedPath.value = '';
});

const confirm = (): void => {
  const picked = selectedPath.value.trim();
  if (picked) settle(picked);
};
</script>

<template>
  <LxModal
    :open="isOpen"
    overlay-class="z-50 bg-lx-surface-hover backdrop-blur-md animate-in fade-in duration-150"
    :panel-class="panelClass"
    :aria-label="t('common.selectDirectory')"
    @close="settle(null)"
  >
    <div class="flex items-center justify-between pb-3 border-b" :class="themeIsDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <h3 class="text-base font-semibold text-lx-primary">{{ t('common.selectDirectory') }}</h3>
      <button
        type="button"
        :aria-label="t('common.close')"
        @click="settle(null)"
        class="p-1 rounded-lg text-lx-faint hover:text-lx-primary hover:bg-lx-surface-hover transition-colors cursor-pointer"
      >
        <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
        </svg>
      </button>
    </div>

    <div class="mt-4 space-y-2.5 text-sm">
      <p class="text-xs leading-relaxed" :class="themeIsDark ? 'text-lx-muted' : 'text-lx-tertiary'">
        {{ t('chat.workspace.remoteHint') }}
      </p>
      <RemoteDirectoryBrowser v-model="selectedPath" :is-dark="themeIsDark" />
    </div>

    <div class="mt-6 flex items-center justify-end gap-2 pt-3 border-t" :class="themeIsDark ? 'border-lx-border-subtle' : 'border-lx-border/80'">
      <button
        type="button"
        @click="settle(null)"
        :class="[
          'px-4 py-1.5 text-xs rounded-xl border transition cursor-pointer',
          themeIsDark ? 'border-lx-border-subtle text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-sunken'
        ]"
      >
        {{ t('common.cancel') }}
      </button>
      <button
        type="button"
        :disabled="!selectedPath.trim()"
        @click="confirm"
        :class="[
          'px-4 py-1.5 text-xs rounded-xl font-medium transition cursor-pointer disabled:opacity-40 disabled:pointer-events-none',
          themeIsDark
            ? 'bg-lx-surface text-lx-primary hover:bg-lx-surface-active'
            : 'bg-lx-surface text-lx-primary hover:bg-lx-surface-elevated'
        ]"
      >
        {{ t('common.confirm') }}
      </button>
    </div>
  </LxModal>
</template>
