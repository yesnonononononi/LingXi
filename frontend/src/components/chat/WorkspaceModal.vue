<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import type {WorkspaceBrowseVO, WorkspaceRequest} from '../../types/chat';
import {extractLastSegment} from '../../utils/path';
import {isElectron, openDirectoryPicker} from '../../utils/platform';
import {isLocalBackend} from '../../utils/apiConfig';
import {isOk} from '../../utils/api';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {WorkspaceAPI} from '../../services/workspace';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';
import LxInput from '../common/LxInput.vue';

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
/**
 * 云端模式：后端不在本机，本机选择的目录它看不到，目录改由后端接口提供。
 *
 * <p>判据是两端机器标识相等（`isLocalBackend`），不是地址回环。</p>
 */
const remoteMode = ref(false);
const browse = ref<WorkspaceBrowseVO | null>(null);
const browseLoading = ref(false);
const browseError = ref('');

/** 浏览列表：起点列后端主目录与文件系统根，进入目录后列子目录。 */
const remoteItems = computed(() => {
  const view = browse.value;
  if (!view) return [];
  if (!view.path) {
    return [
      ...(view.home ? [{name: t('chat.workspace.backendHome'), path: view.home, hint: view.home}] : []),
      ...(view.roots ?? []).map(root => ({name: root, path: root, hint: ''})),
    ];
  }
  return (view.entries ?? []).map(entry => ({name: entry.name, path: entry.path, hint: ''}));
});

const detectedProjectName = computed(() => {
  const trimmed = pathInput.value.trim();
  return extractLastSegment(trimmed) || (trimmed ? t('chat.workspace.unnamedProject') : '');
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
    browse.value = null;
    browseError.value = '';
    void initMode();
  },
  { immediate: true }
);

/** 打开时判定一次本机/云端：本机走原生目录框，云端走后端目录浏览。 */
async function initMode(): Promise<void> {
  remoteMode.value = !(await isLocalBackend());
  if (remoteMode.value) {
    await browseTo(null);
  }
}

/**
 * 浏览后端目录。
 *
 * @param path 目标目录；null 表示回到起点
 */
async function browseTo(path?: string | null): Promise<void> {
  browseLoading.value = true;
  browseError.value = '';
  try {
    const result = await WorkspaceAPI.browse(path ?? null);
    if (!isOk(result.code) || !result.data) {
      browseError.value = result.errMsg || t('chat.workspace.browseFailed');
      return;
    }
    browse.value = result.data;
    pathInput.value = result.data.path || '';
  } catch (err) {
    browseError.value = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    browseLoading.value = false;
  }
}

/** 下一页：本目录可能超过单页条数，翻页后与本页合并。 */
async function loadMore(): Promise<void> {
  const view = browse.value;
  if (!view?.path || browseLoading.value) return;
  browseLoading.value = true;
  try {
    const result = await WorkspaceAPI.browse(view.path, view.entries.length);
    if (isOk(result.code) && result.data) {
      browse.value = {...result.data, entries: [...view.entries, ...result.data.entries]};
    }
  } catch (err) {
    browseError.value = resolveUserFacingMessage(err, t('chat.workspace.browseFailed'));
  } finally {
    browseLoading.value = false;
  }
}

const handleSave = () => {
  errorMsg.value = '';
  const trimmedPath = pathInput.value.trim();
  if (!trimmedPath) {
    errorMsg.value = t('chat.workspace.errNoDir');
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
      <div v-if="errorMsg" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ errorMsg }}
      </div>

      <!-- 云端模式：本机目录框在这里没用，目录必须从后端那台机器上取 -->
      <div v-if="remoteMode" class="space-y-2">
        <p class="text-xs leading-relaxed" :class="isDark ? 'text-lx-muted' : 'text-lx-tertiary'">
          {{ t('chat.workspace.remoteHint') }}
        </p>
        <div
          class="rounded-2xl border overflow-hidden"
          :class="isDark ? 'bg-lx-canvas/60 border-lx-border-subtle' : 'bg-lx-canvas-subtle border-lx-border'"
        >
          <div
            class="flex items-center gap-2 px-3 py-2 border-b text-xs"
            :class="isDark ? 'border-lx-border-subtle' : 'border-lx-border'"
          >
            <button
              type="button"
              class="px-2 py-1 rounded-lg border transition cursor-pointer disabled:opacity-30 disabled:pointer-events-none"
              :class="isDark
                ? 'border-lx-border-subtle text-lx-tertiary hover:text-lx-primary'
                : 'border-lx-border-strong text-lx-secondary hover:text-lx-primary'"
              :disabled="!browse?.path"
              @click="browseTo(browse?.parent)"
            >
              {{ t('chat.workspace.upOneLevel') }}
            </button>
            <span class="truncate font-mono" :title="browse?.path || ''">
              {{ browse?.path || t('chat.workspace.backendRoots') }}
            </span>
          </div>
          <div class="max-h-56 overflow-auto">
            <div v-if="browseLoading" class="px-3 py-4 text-xs text-lx-muted">
              {{ t('chat.workspace.browseLoading') }}
            </div>
            <div v-else-if="browseError" class="px-3 py-4 text-xs text-lx-danger">{{ browseError }}</div>
            <template v-else>
              <button
                v-for="item in remoteItems"
                :key="item.path"
                type="button"
                class="w-full flex items-center gap-2 px-3 py-1.5 text-left text-xs transition cursor-pointer hover:bg-lx-surface-hover"
                @click="browseTo(item.path)"
              >
                <svg class="w-3.5 h-3.5 shrink-0 text-lx-faint" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                  <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M3 7v10a2 2 0 002 2h14a2 2 0 002-2V9a2 2 0 00-2-2h-6l-2-2H5a2 2 0 00-2 2z" />
                </svg>
                <span class="truncate" :class="isDark ? 'text-lx-primary-soft' : 'text-lx-secondary'">{{ item.name }}</span>
                <span v-if="item.hint" class="ml-auto truncate font-mono text-lx-faint">{{ item.hint }}</span>
              </button>
              <button
                v-if="browse?.hasMore"
                type="button"
                class="w-full px-3 py-1.5 text-xs text-lx-tertiary hover:text-lx-primary transition cursor-pointer"
                @click="loadMore"
              >
                {{ t('chat.workspace.loadMore') }}
              </button>
            </template>
          </div>
        </div>
        <p v-if="pathInput" class="text-xs font-mono truncate text-lx-tertiary" :title="pathInput">
          {{ t('chat.workspace.currentSelection') }}: {{ pathInput }}
        </p>
      </div>

      <!-- 交互主区：未选择目录时的大选择卡片 -->
      <div v-else-if="!pathInput">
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
            :class="isDark ? 'text-lx-primary' : 'text-lx-primary'"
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
                <div class="font-semibold text-sm truncate mt-0.5" :class="isDark ? 'text-lx-primary' : 'text-lx-primary'">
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
          <LxInput
            v-model="pathInput"
            @keyup.enter="handleSave"
            :placeholder="t('chat.workspace.pathPlaceholder')"
            class="w-full font-mono"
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
