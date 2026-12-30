<script setup lang="ts">
import {onMounted, ref} from 'vue';
import {t} from '../../../i18n';
import {UserConfigAPI} from '../../../services/userConfig';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';
import {pickDirectory} from '../../../composables/useDirectoryPicker';
import {useGitRuntime} from './useGitRuntime';

defineProps<{
  isDark?: boolean;
}>();

const {
  runtime,
  busy,
  downloading,
  canDownload,
  summaryText,
  hintText,
  download,
  cancelDownload,
  uninstall,
} = useGitRuntime();

const worktreePath = ref('');
const worktreeBusy = ref(false);
const worktreeError = ref('');

/** 读生效值：后端已把「设置行 / yaml 缺省」归一成一个非空路径。 */
const reloadWorktree = async (): Promise<void> => {
  try {
    const result = await UserConfigAPI.current();
    if (isOk(result.code) && result.data) {
      worktreePath.value = result.data.gitWorktreePath ?? '';
      worktreeError.value = '';
      return;
    }
    worktreeError.value = result.errMsg || t('settings.versionControl.worktreeLoadFailed');
  } catch (error) {
    worktreeError.value = resolveUserFacingMessage(error, t('settings.versionControl.worktreeLoadFailed'));
  }
};

/** 选目录即落库：取消选目录则不动设置行。 */
const changeWorktree = async (): Promise<void> => {
  if (worktreeBusy.value) return;
  worktreeBusy.value = true;
  worktreeError.value = '';
  try {
    const picked = await pickDirectory();
    if (!picked) return;
    const result = await UserConfigAPI.updateCurrent({gitWorktreePath: picked});
    if (!isOk(result.code)) {
      worktreeError.value = result.errMsg || t('settings.versionControl.worktreeSaveFailed');
      return;
    }
    await reloadWorktree();
  } catch (error) {
    worktreeError.value = resolveUserFacingMessage(error, t('settings.versionControl.worktreeSaveFailed'));
  } finally {
    worktreeBusy.value = false;
  }
};

onMounted(() => {
  void reloadWorktree();
});
</script>

<template>
  <div class="space-y-4">
    <section
      class="rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas p-4"
      :aria-label="t('settings.versionControl.runtimeTitle')"
    >
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary">{{ t('settings.versionControl.runtimeTitle') }}</h5>
          <p class="mt-1 text-xs leading-relaxed text-lx-muted">
            {{ t('settings.versionControl.runtimeDesc') }}
          </p>
          <p class="mt-2 text-xs font-medium text-lx-primary-soft" role="status" aria-live="polite">
            {{ summaryText }}
          </p>
          <p v-if="hintText" class="mt-0.5 text-xs leading-relaxed text-lx-muted">{{ hintText }}</p>
          <progress
            v-if="downloading"
            class="vc-progress mt-2 h-1.5 w-56 max-w-full"
            :value="runtime?.percent ?? 0"
            max="100"
            :aria-label="t('settings.versionControl.runtimeProgressAria')"
          />
        </div>
        <div class="flex items-center gap-2 shrink-0">
          <button
            v-if="downloading"
            type="button"
            :disabled="busy"
            class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
            @click="cancelDownload"
          >
            {{ t('settings.versionControl.runtimeCancel') }}
          </button>
          <button
            v-else-if="runtime?.status === 'INSTALLED'"
            type="button"
            :disabled="busy"
            class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
            @click="uninstall"
          >
            {{ t('settings.versionControl.runtimeUninstall') }}
          </button>
          <button
            v-else-if="canDownload"
            type="button"
            :disabled="busy"
            class="inline-flex items-center h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
            @click="download"
          >
            {{ runtime?.status === 'FAILED'
              ? t('settings.versionControl.runtimeRetry')
              : t('settings.versionControl.runtimeDownload') }}
          </button>
        </div>
      </div>
    </section>

    <section
      class="rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas p-4"
      :aria-label="t('settings.versionControl.worktreeTitle')"
    >
      <div class="flex items-start justify-between gap-4">
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary">{{ t('settings.versionControl.worktreeTitle') }}</h5>
          <p class="mt-1 text-xs leading-relaxed text-lx-muted">
            {{ t('settings.versionControl.worktreeDesc') }}
          </p>
          <p class="mt-2 text-xs font-medium text-lx-primary-soft break-all" :title="worktreePath">
            {{ worktreePath || '—' }}
          </p>
          <p v-if="worktreeError" class="mt-1 text-xs text-lx-danger" role="alert">{{ worktreeError }}</p>
        </div>
        <div class="flex items-center gap-2 shrink-0">
          <button
            type="button"
            :disabled="worktreeBusy"
            class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
            @click="changeWorktree"
          >
            {{ t('settings.versionControl.worktreeChange') }}
          </button>
        </div>
      </div>
    </section>
  </div>
</template>

<style scoped>
/* 原生 <progress> 自定义轨道与填充（WebKit/Firefox 分规则编写，遵循主题令牌） */
.vc-progress {
  appearance: none;
  border: 0 solid;
  border-radius: 9999px;
  overflow: clip;
  background: var(--lx-surface-active);
}

.vc-progress::-webkit-progress-bar {
  background: transparent;
}

.vc-progress::-webkit-progress-value {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}

.vc-progress::-moz-progress-bar {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}
</style>
