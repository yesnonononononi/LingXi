import {computed, onMounted} from 'vue';
import {useI18n} from '../../../i18n';
import {GitRuntimeAPI, type GitRuntimeVO} from '../../../services/gitRuntime';
import {useDependencyInstall} from '../../../composables/useDependencyInstall';
import {formatBytes} from '../../../types/update';

/** 下载进度轮询间隔（毫秒）。 */
const POLL_INTERVAL_MS = 1000;

/** 运行时是唯一目标，动作键固定。 */
const RUNTIME_KEY = 'runtime';

/**
 * Git 运行时套件的装卸状态机与文案。
 *
 * <p>快照读取、下载中轮询与装卸动作互斥走共享编排器 {@link useDependencyInstall}，
 * 与 Node 运行时入口同一套口径。宿主机已有达标 git 时不再提示下载。</p>
 */
export function useGitRuntime() {
  const {t} = useI18n();
  const install = useDependencyInstall<GitRuntimeVO>({
    load: () => GitRuntimeAPI.overview(),
    hasActiveDownload: data => data.status === 'DOWNLOADING',
    loadFailedMessage: () => t('settings.versionControl.runtimeLoadFailed'),
    actionFailedMessage: () => t('error.defaultUserFacing'),
    pollIntervalMs: POLL_INTERVAL_MS,
  });

  const runtime = install.snapshot;
  const busy = computed(() => install.busy(RUNTIME_KEY));
  const downloading = computed(() => runtime.value?.status === 'DOWNLOADING');
  /** 「已满足」的判据只有一条：宿主 git 达标，或下载的运行时装好。 */
  const satisfied = computed(() => {
    const value = runtime.value;
    return !!value && (value.hostAvailable || value.status === 'INSTALLED');
  });
  /** 未满足且清单给出可下载制品时才亮起下载入口；失败态给重试。 */
  const canDownload = computed(() => !!runtime.value?.downloadable && !satisfied.value);

  const summaryText = computed(() => {
    const value = runtime.value;
    if (!value) return t('settings.versionControl.runtimeMissing');
    if (value.status === 'INSTALLED') {
      return t('settings.versionControl.runtimeInstalled', {
        version: value.version ?? '',
        size: formatBytes(Math.max(0, value.diskBytes)),
      });
    }
    if (value.status === 'DOWNLOADING') {
      return t('settings.versionControl.runtimeDownloading', {
        percent: Math.max(0, Math.min(100, Math.round(value.percent))),
      });
    }
    if (value.status === 'FAILED') return t('settings.versionControl.runtimeFailed');
    if (value.hostAvailable) {
      return t('settings.versionControl.runtimeHostAvailable', {version: value.hostVersion ?? ''});
    }
    return t('settings.versionControl.runtimeMissing');
  });

  /** 提示行：优先不可用说明，其次失败原因；宿主可用时不再重复宿主探测的理由。 */
  const hintText = computed(() => {
    const value = runtime.value;
    if (!value) return install.loadError.value;
    if (value.unavailableReason) return value.unavailableReason;
    if (value.status === 'FAILED' && value.error) return value.error;
    return value.hostAvailable ? '' : (value.hostReason ?? '');
  });

  const download = () => install.perform(RUNTIME_KEY, () => GitRuntimeAPI.download());
  const cancelDownload = () => install.perform(RUNTIME_KEY, () => GitRuntimeAPI.cancelDownload());
  const uninstall = () => install.perform(RUNTIME_KEY, () => GitRuntimeAPI.uninstall());

  onMounted(() => {
    void install.reload();
  });

  return {
    runtime,
    busy,
    downloading,
    canDownload,
    summaryText,
    hintText,
    download,
    cancelDownload,
    uninstall,
  };
}
