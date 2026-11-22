<script setup lang="ts">
/**
 * 设置 → 关于/更新。
 *
 * ⚠️ 本组件不解析任何版本声明、不构造任何 URL。它拿到什么显示什么：
 *    「不可跳过」的判据 `mandatory` 来自主进程（已验签的 forceupdate 或
 *    当前版本低于 minSupportedVersion），这里只负责渲染成不可跳过的交互形态。
 */
import {computed} from 'vue';
import {useAppUpdater} from '../../../composables/useAppUpdater';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import {formatBytes} from '../../../types/update';
import {renderUpdateNotes} from '../../../utils/updateNotes';

defineProps<{
  isDark?: boolean;
}>();

const { t } = useI18n();
const { isDark } = useTheme();

const {
  supported,
  state,
  currentVersion,
  availableVersion,
  releaseNotes,
  mandatory,
  installable,
  rejectReason,
  percent,
  bytesPerSecond,
  statusText,
  busy,
  check,
  download,
  install,
  openLog,
} = useAppUpdater();

/**
 * 主按钮的形态：由状态机推导，避免多处置 truthy 判断导致口径不一致。
 *
 * ⚠️ 判「不可跳过」用 mandatory 而不是 forceupdate：
 *    mandatory 还覆盖「当前版本低于 minSupportedVersion」的情形。
 * ⚠️ 强制更新且尚未下载时按钮必须是「下载」而不是「安装」——
 *    安装入口有下载完成前置，直接指过去会点了没反应。
 */
const primary = computed(() => {
  switch (state.value) {
    case 'checking':
      return { label: t('settings.about.labelChecking'), action: 'none' as const };
    case 'available':
      return { label: mandatory.value ? t('settings.about.labelForceUpdate') : t('settings.about.labelDownload'), action: 'download' as const };
    case 'downloading':
      return { label: t('settings.about.labelDownloading', { percent: percent.value }), action: 'none' as const };
    case 'downloaded':
      return { label: t('settings.about.labelInstallRestart'), action: 'install' as const };
    case 'installing':
      return { label: t('settings.about.labelInstalling'), action: 'none' as const };
    default:
      return { label: t('settings.about.labelCheck'), action: 'check' as const };
  }
});

async function onPrimary() {
  switch (primary.value.action) {
    case 'check':
      await check();
      break;
    case 'download':
      await download();
      break;
    case 'install':
      await install();
      break;
    default:
      break;
  }
}

const hasUpdate = computed(
  () => !!availableVersion.value && (state.value === 'available' || state.value === 'downloading' || state.value === 'downloaded')
);
const renderedNotes = computed(() => renderUpdateNotes(releaseNotes.value));
</script>

<template>
  <div class="space-y-5">
    <!-- 当前版本 -->
    <div>
            <div class="text-xs font-semibold text-lx-primary-soft dark:text-glow-subtle mb-2.5 tracking-wide">
        {{ t('settings.about.versionInfo') }}
      </div>
      <div
        :class="[
          'rounded-2xl border p-4 space-y-3',
          isDark ? 'bg-lx-surface-hover border-lx-border-faint' : 'bg-lx-canvas-subtle border-lx-border-faint',
        ]"
      >
        <div class="flex items-center justify-between">
          <span class="text-xs text-lx-muted">{{ t('settings.about.currentVersion') }}</span>
          <span :class="['text-xs font-mono font-semibold', isDark ? 'text-lx-primary-soft' : 'text-lx-primary']">
            {{ currentVersion || '—' }}
          </span>
        </div>

        <div v-if="hasUpdate" class="flex items-center justify-between">
          <span class="text-xs text-lx-muted">{{ t('settings.about.availableVersion') }}</span>
          <span class="flex items-center gap-1.5">
            <span
              v-if="mandatory"
              class="px-1.5 py-0.5 rounded text-lx-fs-xs font-semibold bg-lx-danger/15 text-lx-danger dark:text-lx-danger"
                        >
              {{ t('settings.about.mandatory') }}
            </span>
            <span class="text-xs font-mono font-semibold text-lx-accent dark:text-lx-accent">
              {{ availableVersion }}
            </span>
          </span>
        </div>

        <!-- 状态行 -->
        <div class="flex items-center justify-between pt-1">
          <span
            :class="[
              'text-xs',
              state === 'error' || (!installable && !!rejectReason)
                ? 'text-lx-danger dark:text-lx-danger'
                : isDark
                  ? 'text-lx-muted'
                  : 'text-lx-faint',
            ]"
          >
            {{ statusText }}
          </span>
        </div>

        <!-- 下载进度（仅下载中显示；不定态进度条不用百分比文案以免误导） -->
        <div v-if="state === 'downloading'" class="space-y-1.5">
          <div :class="['h-1.5 rounded-full overflow-hidden', isDark ? 'bg-lx-surface-hover' : 'bg-lx-surface-active']">
            <div
              class="h-full rounded-full bg-gradient-to-r from-lx-accent to-lx-accent transition-[width] duration-300"
              :style="{ width: `${Math.max(percent, 2)}%` }"
            />
          </div>
          <div class="flex items-center justify-between">
            <span :class="['text-lx-fs-xs font-mono', 'text-lx-faint']">
              {{ percent }}%
            </span>
            <span v-if="bytesPerSecond > 0" :class="['text-lx-fs-xs font-mono', 'text-lx-faint']">
              {{ formatBytes(bytesPerSecond) }}/s
            </span>
          </div>
        </div>

        <!-- 操作区 -->
        <div class="flex items-center gap-2 pt-1">
          <button
            type="button"
            :disabled="busy || !supported"
            @click="onPrimary"
            :class="[
              'px-4 py-2 rounded-xl text-xs font-semibold transition',
              busy || !supported
                ? isDark
                  ? 'bg-lx-surface-hover text-lx-faint cursor-not-allowed'
                  : 'bg-lx-surface-sunken text-lx-faint cursor-not-allowed'
                : mandatory
                  ? 'bg-lx-danger text-lx-on-accent hover:bg-lx-danger-hover shadow-sm cursor-pointer'
                  : 'bg-lx-accent text-lx-on-accent hover:bg-lx-accent-hover shadow-sm cursor-pointer',
            ]"
          >
            {{ primary.label }}
          </button>

          <button
            v-if="!supported"
            type="button"
            disabled
            class="px-3 py-2 rounded-xl text-xs font-medium bg-transparent cursor-not-allowed"
            :class="isDark ? 'text-lx-faint' : 'text-lx-muted'"
          >
                        {{ t('settings.about.desktopOnly') }}
          </button>
        </div>
      </div>
    </div>

    <!-- 更新说明 -->
    <div v-if="renderedNotes">
            <div class="text-xs font-semibold text-lx-primary-soft dark:text-glow-subtle mb-2.5 tracking-wide">
        {{ t('settings.about.updateContent') }}
      </div>
      <div
        :class="[
          'update-notes rounded-2xl border p-4 text-xs leading-relaxed max-h-64 overflow-y-auto scrollbar-thin',
          isDark ? 'bg-lx-surface-hover border-lx-border-faint text-lx-tertiary' : 'bg-lx-canvas-subtle border-lx-border-faint text-lx-secondary',
        ]"
        v-html="renderedNotes"
      />
    </div>

    <!-- 排障入口：用户报「更新失败」时，让 TA 直接把这个日志发过来 -->
    <div v-if="supported">
      <button
        type="button"
        @click="openLog"
        :class="[
          'text-lx-fs-sm underline-offset-2 hover:underline transition cursor-pointer',
          'text-lx-faint hover:text-lx-tertiary',
        ]"
      >
                {{ t('settings.about.viewLog') }}
      </button>
    </div>
  </div>
</template>

<style scoped>
.update-notes {
  overflow-wrap: anywhere;
}
.update-notes :deep(p + p),
.update-notes :deep(ul),
.update-notes :deep(ol),
.update-notes :deep(pre),
.update-notes :deep(blockquote) {
  margin-top: 0.75rem;
}
.update-notes :deep(h1),
.update-notes :deep(h2),
.update-notes :deep(h3),
.update-notes :deep(h4) {
  margin: 1rem 0 0.5rem;
  font-size: 1em;
  font-weight: 600;
}
.update-notes :deep(:first-child) {
  margin-top: 0;
}
.update-notes :deep(ul),
.update-notes :deep(ol) {
  padding-left: 1.25rem;
  list-style: disc;
}
.update-notes :deep(ol) {
  list-style: decimal;
}
.update-notes :deep(li + li) {
  margin-top: 0.35rem;
}
.update-notes :deep(a) {
  color: var(--lx-accent);
  text-decoration: underline;
  text-underline-offset: 2px;
}
.update-notes :deep(pre) {
  white-space: pre-wrap;
}
.update-notes :deep(code) {
  font-size: 0.95em;
}
.update-notes :deep(blockquote) {
  padding-left: 0.75rem;
  border-left: 2px solid var(--lx-border-strong);
}
</style>
