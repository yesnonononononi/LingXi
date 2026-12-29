import {computed, onMounted} from 'vue';
import {useI18n} from '../../../i18n';
import {CliNodeRuntimeAPI, type NodeRuntimeVO} from '../../../services/cliNodeRuntime';
import {useDependencyInstall} from '../../../composables/useDependencyInstall';
import {formatBytes} from '../../../types/update';

/** 下载进度轮询间隔（秒级反馈足够，避免把探测子进程刷爆）。 */
const POLL_INTERVAL_MS = 1000;

/** 运行时是唯一目标，动作键固定。 */
const RUNTIME_KEY = 'runtime';

/**
 * lx CLI 前置 Node 依赖：宿主 node 探测结果与按需下载的运行时状态机，附装卸动作。
 *
 * <p>「已满足」的判据只有一条：宿主 node 达标，或下载的运行时装好 —— 与 {@code lx.cmd} 的解析顺序一致。
 * 快照读取、下载中轮询与装卸动作互斥走共享编排器 {@link useDependencyInstall}。</p>
 */
export function useNodeRuntime() {
  const {t} = useI18n();
  const install = useDependencyInstall<NodeRuntimeVO>({
    load: () => CliNodeRuntimeAPI.overview(),
    hasActiveDownload: data => data.status === 'DOWNLOADING',
    loadFailedMessage: () => t('settings.externalConnections.nodeLoadFailed'),
    actionFailedMessage: () => t('error.defaultUserFacing'),
    pollIntervalMs: POLL_INTERVAL_MS,
  });

  const runtime = install.snapshot;
  const busy = computed(() => install.busy(RUNTIME_KEY));

  const downloading = computed(() => runtime.value?.status === 'DOWNLOADING');
  const satisfied = computed(() => {
    const value = runtime.value;
    return !!value && (value.hostAvailable || value.status === 'INSTALLED');
  });
  /** 缺失时才亮起下载入口；清单缺元数据时禁用。 */
  const canDownload = computed(() => !!runtime.value?.downloadable && !satisfied.value);

  const summaryText = computed(() => {
    const value = runtime.value;
    if (!value) return t('settings.externalConnections.nodeMissing');
    if (value.status === 'INSTALLED') {
      return t('settings.externalConnections.nodeInstalled', {
        version: value.version ?? '',
        size: formatBytes(Math.max(0, value.diskBytes)),
      });
    }
    if (value.status === 'DOWNLOADING') {
      return t('settings.externalConnections.nodeDownloading', {percent: value.percent});
    }
    if (value.hostAvailable) {
      return t('settings.externalConnections.nodeHostAvailable', {version: value.hostVersion ?? ''});
    }
    return t('settings.externalConnections.nodeMissing');
  });

  const hintText = computed(() => {
    const value = runtime.value;
    if (!value) return install.loadError.value;
    if (value.unavailableReason) return value.unavailableReason;
    if (value.status === 'FAILED' && value.error) return value.error;
    return value.hostAvailable ? '' : (value.hostReason ?? '');
  });

  const reload = () => install.reload();
  const download = () => install.perform(RUNTIME_KEY, () => CliNodeRuntimeAPI.download());
  const cancelDownload = () => install.perform(RUNTIME_KEY, () => CliNodeRuntimeAPI.cancelDownload());
  const uninstall = () => install.perform(RUNTIME_KEY, () => CliNodeRuntimeAPI.uninstall());

  onMounted(() => {
    void reload();
  });

  return {
    runtime,
    busy,
    downloading,
    canDownload,
    summaryText,
    hintText,
    reload,
    download,
    cancelDownload,
    uninstall,
  };
}
