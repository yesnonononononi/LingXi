<script setup lang="ts">
/**
 * 设置 → 通用 → 更新。
 *
 * ⚠️ 本组件不解析任何版本声明、不构造任何 URL。它拿到什么显示什么：
 *    「不可跳过」的判据 `mandatory` 来自主进程（已验签的 forceupdate 或
 *    当前版本低于 minSupportedVersion），这里只负责渲染成不可跳过的交互形态。
 */
import {computed, ref} from 'vue';
import {useAppUpdater} from '../../../composables/useAppUpdater';
import {useTheme} from '../../../composables/useTheme';
import {useI18n} from '../../../i18n';
import {formatBytes} from '../../../types/update';
import {renderStaticMarkdown} from '../../../utils/staticMarkdown';
import logoUrl from '../../../assets/lingxi-agent-logo.png';

defineProps<{
  isDark?: boolean;
}>();

const {t} = useI18n();
const {isDark} = useTheme();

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
      return {label: t('settings.about.labelChecking'), action: 'none' as const};
    case 'available':
      return {
        label: mandatory.value ? t('settings.about.labelForceUpdate') : t('settings.about.labelDownload'),
        action: 'download' as const,
      };
    case 'downloading':
      return {label: t('settings.about.labelDownloading', {percent: percent.value}), action: 'none' as const};
    case 'downloaded':
      return {label: t('settings.about.labelInstallRestart'), action: 'install' as const};
    case 'installing':
      return {label: t('settings.about.labelInstalling'), action: 'none' as const};
    default:
      return {label: t('settings.about.labelCheck'), action: 'check' as const};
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
  () => !!availableVersion.value && (state.value === 'available' || state.value === 'downloading' || state.value === 'downloaded'),
);
const renderedNotes = computed(() => renderStaticMarkdown(releaseNotes.value, {breaks: true}));
/** 更新说明默认收起，由主按钮右侧的「展开说明」控制 */
const notesExpanded = ref(false);

/** 下载进度小圆环参数（24×24，r=9） */
const RING_RADIUS = 9;
const RING_CIRCUMFERENCE = 2 * Math.PI * RING_RADIUS;
const clampedPercent = computed(() => Math.max(0, Math.min(100, percent.value || 0)));
const ringDashOffset = computed(() => RING_CIRCUMFERENCE * (1 - clampedPercent.value / 100));

const isErrorState = computed(() => state.value === 'error' || (!installable.value && !!rejectReason.value));
</script>

<template>
  <section class="space-y-2.5" data-testid="update-settings">
    <div class="flex items-center justify-between gap-2">
      <div class="text-xs font-semibold text-lx-primary-soft dark:text-lx-primary tracking-wide">
        {{ t('settings.about.sectionTitle') }}
      </div>
      <button
        v-if="supported"
        type="button"
        @click="openLog"
        class="text-lx-fs-xs text-lx-faint hover:text-lx-secondary underline-offset-2 hover:underline transition cursor-pointer"
      >
        {{ t('settings.about.viewLog') }}
      </button>
    </div>

    <div class="rounded-2xl border border-lx-border-subtle bg-lx-surface/60 dark:bg-lx-surface-hover/50 divide-y divide-lx-border-faint">
      <!-- 主版本行：Logo + 版本/状态 + 右侧按钮或小圆环进度 -->
      <div class="flex items-center justify-between gap-4 px-4 py-3.5">
        <div class="flex items-center gap-3 min-w-0">
          <img
            :src="logoUrl"
            alt="LingXi"
            class="w-8 h-8 rounded-lg shrink-0 object-contain bg-white border border-lx-border-faint"
          />
          <div class="min-w-0">
            <div class="flex items-center gap-2 flex-wrap">
              <span class="text-sm font-semibold text-lx-primary">
                LingXi {{ currentVersion || '—' }}
              </span>
              <span
                v-if="hasUpdate"
                class="inline-flex items-center gap-1 text-lx-fs-xs font-mono font-medium text-lx-accent"
              >
                → {{ availableVersion }}
              </span>
              <span
                v-if="hasUpdate && mandatory"
                class="px-1.5 py-0.5 rounded text-lx-fs-xs font-semibold bg-lx-danger/15 text-lx-danger"
              >
                {{ t('settings.about.mandatory') }}
              </span>
            </div>
            <div class="flex items-center gap-2 mt-0.5 flex-wrap">
              <span
                :class="[
                  'text-xs',
                  isErrorState ? 'text-lx-danger' : 'text-lx-muted',
                ]"
              >
                {{ supported ? statusText : t('settings.about.desktopOnly') }}
              </span>
              <span
                v-if="state === 'downloading' && bytesPerSecond > 0"
                class="text-lx-fs-xs font-mono text-lx-faint tabular-nums"
              >
                {{ formatBytes(bytesPerSecond) }}/s
              </span>
            </div>
          </div>
        </div>

        <!-- 右侧：下载中显示小圆环进度，其余状态显示操作按钮 -->
        <div class="shrink-0 flex items-center gap-2">
          <div
            v-if="state === 'downloading'"
            class="inline-flex items-center gap-2 px-2.5 py-1 rounded-xl border border-lx-border-subtle bg-lx-canvas"
            role="progressbar"
            :aria-valuenow="clampedPercent"
            aria-valuemin="0"
            aria-valuemax="100"
            :aria-label="t('settings.about.labelDownloading', { percent: clampedPercent })"
            data-testid="update-progress-ring"
          >
            <svg class="w-5 h-5 -rotate-90 shrink-0" viewBox="0 0 24 24" aria-hidden="true">
              <circle
                cx="12"
                cy="12"
                :r="RING_RADIUS"
                fill="none"
                stroke="currentColor"
                stroke-width="2.5"
                class="text-lx-surface-active"
              />
              <circle
                cx="12"
                cy="12"
                :r="RING_RADIUS"
                fill="none"
                stroke="currentColor"
                stroke-width="2.5"
                stroke-linecap="round"
                :stroke-dasharray="RING_CIRCUMFERENCE"
                :stroke-dashoffset="ringDashOffset"
                class="text-lx-accent transition-[stroke-dashoffset] duration-300"
              />
            </svg>
            <span class="text-xs font-mono font-medium text-lx-primary tabular-nums">
              {{ clampedPercent }}%
            </span>
          </div>

          <button
            v-else
            type="button"
            :disabled="busy || !supported"
            @click="onPrimary"
            :class="[
              'inline-flex items-center gap-1.5 h-8 px-3.5 rounded-xl text-xs font-medium transition',
              busy || !supported
                ? isDark
                  ? 'border border-lx-border-faint bg-lx-surface-hover text-lx-faint cursor-not-allowed'
                  : 'border border-lx-border-faint bg-lx-field-bg text-lx-faint cursor-not-allowed'
                : mandatory
                  ? 'bg-lx-danger text-lx-on-accent hover:bg-lx-danger-hover shadow-sm cursor-pointer'
                  : state === 'available' || state === 'downloaded'
                    ? 'bg-lx-accent text-lx-on-accent hover:bg-lx-accent-hover shadow-sm cursor-pointer'
                    : 'border border-lx-border bg-lx-canvas text-lx-primary hover:bg-lx-surface-hover cursor-pointer',
            ]"
          >
            <svg
              v-if="state === 'checking' || state === 'installing'"
              class="w-3.5 h-3.5 animate-spin shrink-0"
              viewBox="0 0 24 24"
              fill="none"
              aria-hidden="true"
            >
              <circle cx="12" cy="12" r="9" stroke="currentColor" stroke-width="2.5" class="opacity-25" />
              <path d="M21 12a9 9 0 00-9-9" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" />
            </svg>
            <span>{{ primary.label }}</span>
          </button>

          <button
            v-if="renderedNotes"
            type="button"
            @click="notesExpanded = !notesExpanded"
            :aria-expanded="notesExpanded"
            class="inline-flex items-center gap-1 h-8 px-3 rounded-xl text-xs font-medium border border-lx-border-faint text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover transition cursor-pointer"
            data-testid="update-notes-toggle"
          >
            <span>{{ notesExpanded ? t('settings.about.collapseNotes') : t('settings.about.expandNotes') }}</span>
            <svg
              class="w-3.5 h-3.5 shrink-0 transition-transform"
              :class="notesExpanded ? 'rotate-180' : ''"
              viewBox="0 0 24 24"
              fill="none"
              aria-hidden="true"
            >
              <path d="M6 9l6 6 6-6" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" />
            </svg>
          </button>
        </div>
      </div>

      <!-- 更新说明（有新版说明时由「展开说明」展开在同一卡片内） -->
      <div v-if="renderedNotes && notesExpanded" class="px-4 py-3">
        <div class="text-lx-fs-xs font-medium text-lx-muted mb-1.5">
          {{ t('settings.about.updateContent') }}
        </div>
        <div
          class="update-notes text-xs leading-relaxed max-h-56 overflow-y-auto scrollbar-thin text-lx-secondary"
          v-html="renderedNotes"
        />
      </div>
    </div>
  </section>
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
</style>
