<script setup lang="ts">
/**
 * 更新通知卡片：进入应用后的主动检查、后台下载、下载完成再提醒，都在这张卡上收口。
 *
 * <p>三个阶段串成一条链：发现新版本 → 用户点「更新」后主进程在后台下载 → 下载完成后再提醒一次，
 * 由用户选「重启并安装」或「稍后」。「稍后」只收起本次通知；已下载的安装包由主进程落盘保留，
 * 重进应用会再次提醒，也可在「设置 → 更新」里自行安装。</p>
 *
 * <p>⚠️ 强制更新（mandatory）不给「稍后」与关闭：那是主进程验签得出的「不可跳过」结论，
 * 这里只照着渲染，不在渲染层重新判定。</p>
 *
 * <p>⚠️ 与 AboutTab 同一口径：本组件不解析版本声明、不构造 URL，只发下载/安装两种意图。</p>
 *
 * <p>远端后端版本落后时复用同一张卡片提示并支持升级；桌面应用本身有可安装更新时优先展示应用更新。</p>
 */
import {computed, ref, toRef} from 'vue';
import {useAppUpdater} from '../../composables/useAppUpdater';
import {useRemoteBackendUpdater} from '../../composables/useRemoteBackendUpdater';
import {useI18n} from '../../i18n';
import {formatBytes} from '../../types/update';

type AppNoticeStage = 'available' | 'downloading' | 'downloaded' | 'error';
type NoticeKind = 'app' | 'remote';
type NoticeStage = AppNoticeStage | 'upgrading';

const props = withDefaults(defineProps<{
  readonly backendReady?: boolean;
}>(), {
  backendReady: true,
});

const {t} = useI18n();
const {
  supported,
  state,
  currentVersion,
  availableVersion,
  mandatory,
  installable,
  percent,
  bytesPerSecond,
  errorMessage,
  download,
  install,
} = useAppUpdater();

const remote = useRemoteBackendUpdater({
  localVersion: currentVersion,
  backendReady: toRef(props, 'backendReady'),
});

/** 已收起的通知标识：阶段推进（available → downloaded）或换版本后要重新弹出。 */
const dismissedKey = ref('');

/**
 * 只在「有可安装更新」的四档出现：检查中 / 已是最新 / 被拒（installable=false）都不打扰用户 ——
 * 拒绝原因在设置页「更新」里看。
 */
const appStage = computed<AppNoticeStage | null>(() => {
  if (!supported || !availableVersion.value || !installable.value) return null;
  switch (state.value) {
    case 'available':
    case 'downloading':
    case 'downloaded':
    case 'error':
      return state.value;
    default:
      return null;
  }
});

const remoteStage = computed<Exclude<NoticeStage, 'downloading' | 'downloaded'> | null>(() =>
  remote.stage.value === 'idle' ? null : remote.stage.value,
);

const activeKind = computed<NoticeKind | null>(() => {
  if (appStage.value) return 'app';
  if (remoteStage.value) return 'remote';
  return null;
});

const stage = computed<NoticeStage | null>(() =>
  activeKind.value === 'app' ? appStage.value : remoteStage.value,
);

const noticeKey = computed(() => {
  if (activeKind.value === 'app' && appStage.value) {
    return `${appStage.value}:${availableVersion.value}`;
  }
  if (activeKind.value === 'remote' && remoteStage.value) {
    return `remote:${remoteStage.value}:${remote.instanceId.value}:${remote.remoteVersion.value}->${currentVersion.value}`;
  }
  return '';
});

const visible = computed(() => !!noticeKey.value && dismissedKey.value !== noticeKey.value);
const showMandatoryBadge = computed(() => activeKind.value === 'app' && mandatory.value);
const canDismiss = computed(() =>
  activeKind.value === 'app' ? !mandatory.value : remoteStage.value !== 'upgrading',
);

const clampedPercent = computed(() => Math.max(0, Math.min(100, percent.value || 0)));

const title = computed(() => {
  if (activeKind.value === 'remote') {
    switch (remoteStage.value) {
      case 'available':
        return t('updateNotice.remoteAvailableTitle', {version: currentVersion.value});
      case 'upgrading':
        return t('updateNotice.remoteUpgradingTitle', {version: currentVersion.value});
      case 'error':
        return t('updateNotice.remoteErrorTitle');
      default:
        return '';
    }
  }
  switch (appStage.value) {
    case 'available':
      return t('updateNotice.availableTitle', {version: availableVersion.value});
    case 'downloading':
      return t('updateNotice.downloadingTitle', {percent: clampedPercent.value});
    case 'downloaded':
      return t('updateNotice.downloadedTitle', {version: availableVersion.value});
    case 'error':
      return t('updateNotice.errorTitle');
    default:
      return '';
  }
});

const description = computed(() => {
  if (activeKind.value === 'remote') {
    switch (remoteStage.value) {
      case 'available':
        return remote.canDirectUpgrade.value
          ? t('updateNotice.remoteAvailableBody', {
              host: remote.hostLabel.value,
              remoteVersion: remote.remoteVersion.value,
            })
          : t('updateNotice.remoteAvailableManualBody', {
              host: remote.hostLabel.value,
              remoteVersion: remote.remoteVersion.value,
            });
      case 'upgrading':
        return t('updateNotice.remoteUpgradingBody', {host: remote.hostLabel.value});
      case 'error':
        return remote.errorMessage.value || t('updateNotice.errorBody');
      default:
        return '';
    }
  }
  switch (appStage.value) {
    case 'available':
      return t('updateNotice.availableBody');
    case 'downloading':
      return t('updateNotice.downloadingBody');
    case 'downloaded':
      return t('updateNotice.downloadedBody');
    case 'error':
      return errorMessage.value || t('updateNotice.errorBody');
    default:
      return '';
  }
});

/**
 * 主按钮：由阶段推导动作与文案，避免多处置 truthy 判断。
 *
 * ⚠️ 安装入口有「下载完成」前置：待下载档只能下载，指到安装会点了没反应。
 */
const primary = computed<{label: string; action: 'download' | 'install' | 'remote-upgrade'} | null>(() => {
  if (activeKind.value === 'remote') {
    if (remoteStage.value === 'available') {
      return {
        label: remote.canDirectUpgrade.value
          ? t('updateNotice.remoteUpgrade')
          : t('updateNotice.remoteSwitchLocal'),
        action: 'remote-upgrade',
      };
    }
    if (remoteStage.value === 'error') {
      return {label: t('updateNotice.retry'), action: 'remote-upgrade'};
    }
    return null;
  }
  switch (appStage.value) {
    case 'available':
      return {
        label: mandatory.value ? t('updateNotice.updateMandatory') : t('updateNotice.update'),
        action: 'download',
      };
    case 'downloaded':
      return {label: t('updateNotice.installRestart'), action: 'install'};
    case 'error':
      return {label: t('updateNotice.retry'), action: 'download'};
    default:
      return null;
  }
});

/** 只有「待下载 / 待安装 / 待升级 / 出错」给「稍后」：进行中的进度本身就是反馈。 */
const canDefer = computed(() => canDismiss.value && !!primary.value);

const primaryTone = computed(() => {
  if (showMandatoryBadge.value) return 'bg-lx-danger text-lx-on-accent hover:bg-lx-danger-hover';
  if (stage.value === 'error') {
    return 'border border-lx-border bg-lx-canvas text-lx-primary hover:bg-lx-surface-hover';
  }
  return 'bg-lx-accent text-lx-on-accent hover:bg-lx-accent-hover';
});

async function onPrimary() {
  if (!primary.value) return;
  if (primary.value.action === 'remote-upgrade') {
    await remote.upgrade();
    return;
  }
  // 后台执行：进度与结果由主进程经 updater:state 推送，失败会落到 error 档再提示。
  if (primary.value.action === 'install') {
    await install();
  } else {
    await download();
  }
}

function dismiss() {
  dismissedKey.value = noticeKey.value;
}
</script>

<template>
  <Transition name="update-notice">
    <aside
      v-if="visible"
      class="update-notice lx-material-popover fixed bottom-5 right-5 z-40 w-[336px] max-w-[calc(100vw-2.5rem)] rounded-2xl border border-lx-border-subtle p-3.5"
      role="status"
      aria-live="polite"
      data-testid="update-notice"
      :data-kind="activeKind"
      :data-stage="stage"
    >
      <div class="flex items-start gap-2.5">
        <span
          class="mt-0.5 inline-flex h-7 w-7 shrink-0 items-center justify-center rounded-lg"
          :class="stage === 'error' ? 'bg-lx-danger-soft text-lx-danger' : 'bg-lx-accent-soft text-lx-accent'"
          aria-hidden="true"
        >
          <svg
            v-if="stage === 'downloaded'"
            class="h-4 w-4"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M5 12.5l4.5 4.5L19 7.5" />
          </svg>
          <svg
            v-else-if="stage === 'error'"
            class="h-4 w-4"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
          >
            <path d="M12 7v6" />
            <circle cx="12" cy="17" r="1.1" fill="currentColor" stroke="none" />
          </svg>
          <svg
            v-else
            class="h-4 w-4"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
            stroke-linejoin="round"
          >
            <path d="M12 4v10" />
            <path d="M8 10.5l4 4 4-4" />
            <path d="M5 19h14" />
          </svg>
        </span>

        <div class="min-w-0 flex-1">
          <div class="flex items-center gap-1.5">
            <h3 class="truncate text-sm font-semibold text-lx-primary">{{ title }}</h3>
            <span
              v-if="showMandatoryBadge"
              class="shrink-0 rounded px-1.5 py-0.5 text-lx-fs-xs font-semibold bg-lx-danger/15 text-lx-danger"
            >
              {{ t('updateNotice.mandatoryBadge') }}
            </span>
          </div>
          <p class="mt-1 text-xs leading-relaxed text-lx-muted [overflow-wrap:anywhere]">{{ description }}</p>
        </div>

        <button
          v-if="canDismiss"
          type="button"
          class="inline-flex h-6 w-6 shrink-0 cursor-pointer items-center justify-center rounded-lg text-lx-faint transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
          :aria-label="t('updateNotice.close')"
          :title="t('updateNotice.close')"
          data-testid="update-notice-close"
          @click="dismiss"
        >
          <svg
            class="h-3.5 w-3.5"
            viewBox="0 0 24 24"
            fill="none"
            stroke="currentColor"
            stroke-width="2.2"
            stroke-linecap="round"
            aria-hidden="true"
          >
            <path d="M6 6l12 12M18 6L6 18" />
          </svg>
        </button>
      </div>

      <!-- 下载进度：进度条 + 百分比 + 实时速度 -->
      <div v-if="stage === 'downloading'" class="mt-3">
        <div
          class="h-1.5 overflow-hidden rounded-full bg-lx-surface-hover"
          role="progressbar"
          :aria-valuenow="clampedPercent"
          aria-valuemin="0"
          aria-valuemax="100"
          :aria-label="t('updateNotice.downloadingTitle', {percent: clampedPercent})"
        >
          <div
            class="h-full rounded-full bg-lx-accent transition-[width] duration-200"
            :style="{width: `${clampedPercent}%`}"
          />
        </div>
        <div
          class="mt-1.5 flex items-center justify-between font-mono text-lx-fs-xs tabular-nums text-lx-faint"
        >
          <span>{{ clampedPercent }}%</span>
          <span v-if="bytesPerSecond > 0">{{ formatBytes(bytesPerSecond) }}/s</span>
        </div>
      </div>

      <!-- 远端升级进度：阶段时长取决于远端拉包与启动，复用同一进度槽位展示不定进度条 -->
      <div v-else-if="stage === 'upgrading'" class="mt-3">
        <div
          class="relative h-1.5 overflow-hidden rounded-full bg-lx-surface-hover"
          role="progressbar"
          :aria-label="title"
        >
          <div class="update-notice-indeterminate h-full w-1/3 rounded-full bg-lx-accent" />
        </div>
      </div>

      <!-- 操作 -->
      <div v-if="primary" class="mt-3 flex items-center justify-end gap-2">
        <button
          v-if="canDefer"
          type="button"
          class="inline-flex h-8 cursor-pointer items-center rounded-xl px-2.5 text-xs font-medium text-lx-secondary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
          data-testid="update-notice-later"
          @click="dismiss"
        >
          {{ t('updateNotice.later') }}
        </button>
        <button
          type="button"
          class="inline-flex h-8 cursor-pointer items-center rounded-xl px-3.5 text-xs font-medium shadow-sm transition-colors"
          :class="primaryTone"
          data-testid="update-notice-primary"
          @click="onPrimary"
        >
          {{ primary.label }}
        </button>
      </div>
    </aside>
  </Transition>
</template>

<style scoped>
/* 进出场只动透明度与位移：通知是打断性元素，弹跳会抢走正文注意力 */
.update-notice-enter-active,
.update-notice-leave-active {
  transition: opacity 200ms ease, transform 200ms ease;
}

.update-notice-enter-from,
.update-notice-leave-to {
  opacity: 0;
  transform: translateY(8px);
}

.update-notice-indeterminate {
  animation: update-notice-slide 1.2s ease-in-out infinite;
}

@keyframes update-notice-slide {
  0% {
    transform: translateX(-100%);
  }
  100% {
    transform: translateX(300%);
  }
}

@media (prefers-reduced-motion: reduce) {
  .update-notice-enter-active,
  .update-notice-leave-active {
    transition: none;
  }

  .update-notice-indeterminate {
    animation: none;
    width: 100%;
    opacity: 0.65;
  }
}
</style>
