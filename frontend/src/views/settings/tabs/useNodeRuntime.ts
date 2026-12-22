import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {toast} from '../../../composables/useToast';
import {CliNodeRuntimeAPI, type NodeRuntimeVO} from '../../../services/cliNodeRuntime';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {formatBytes} from '../../../types/update';
import {isOk} from '../../../utils/api';

/** 下载进度轮询间隔（秒级反馈足够，避免把探测子进程刷爆）。 */
const POLL_INTERVAL_MS = 1000;
const NODE_REQUIREMENT = 'Node.js v20 及以上';

/**
 * lx CLI 前置 Node 依赖：宿主 node 探测结果与按需下载运行时的状态机，附装卸动作。
 *
 * <p>「已满足」的判据只有一条：宿主 node 达标，或下载的运行时装好 —— 与 {@code lx.cmd} 的解析顺序一致。</p>
 */
export function useNodeRuntime() {
  const runtime = ref<NodeRuntimeVO | null>(null);
  const busy = ref(false);
  const loadError = ref('');
  let pollTimer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;

  const downloading = computed(() => runtime.value?.status === 'DOWNLOADING');
  const satisfied = computed(() => {
    const value = runtime.value;
    return !!value && (value.hostAvailable || value.status === 'INSTALLED');
  });
  /** 缺失时才亮起下载入口；清单缺元数据时禁用。 */
  const canDownload = computed(() => !!runtime.value?.downloadable && !satisfied.value);

  const summaryText = computed(() => {
    const value = runtime.value;
    if (!value) return `缺少 ${NODE_REQUIREMENT}，lx 命令无法使用`;
    if (value.status === 'INSTALLED') {
      return `已下载 Node ${value.version ?? ''}（占用 ${formatBytes(Math.max(0, value.diskBytes))}）`;
    }
    if (value.status === 'DOWNLOADING') {
      return `正在下载 Node 运行时 ${value.percent}%`;
    }
    if (value.hostAvailable) {
      return `宿主 node ${value.hostVersion ?? ''} 可用`;
    }
    return `缺少 ${NODE_REQUIREMENT}，lx 命令无法使用`;
  });

  const hintText = computed(() => {
    const value = runtime.value;
    if (!value) return loadError.value;
    if (value.unavailableReason) return value.unavailableReason;
    if (value.status === 'FAILED' && value.error) return value.error;
    return value.hostAvailable ? '' : (value.hostReason ?? '');
  });

  const stopPolling = (): void => {
    if (pollTimer != null) {
      clearTimeout(pollTimer);
      pollTimer = null;
    }
  };

  const schedulePolling = (): void => {
    stopPolling();
    if (disposed || !downloading.value) return;
    pollTimer = setTimeout(() => {
      pollTimer = null;
      void reload();
    }, POLL_INTERVAL_MS);
  };

  const apply = (next: NodeRuntimeVO): void => {
    runtime.value = next;
    loadError.value = '';
    schedulePolling();
  };

  async function reload(): Promise<void> {
    try {
      const result = await CliNodeRuntimeAPI.overview();
      if (isOk(result.code) && result.data) {
        apply(result.data);
        return;
      }
      loadError.value = result.errMsg || '读取 lx CLI 前置依赖状态失败';
    } catch (error) {
      loadError.value = resolveUserFacingMessage(error, '读取 lx CLI 前置依赖状态失败');
    }
  }

  const runAction = async (action: () => Promise<{code: number; data?: NodeRuntimeVO | null; errMsg?: string}>)
    : Promise<void> => {
    if (busy.value) return;
    busy.value = true;
    try {
      const result = await action();
      if (!isOk(result.code) || !result.data) {
        toast(result.errMsg || '操作失败，请稍后重试', 'danger');
        return;
      }
      apply(result.data);
    } catch (error) {
      toast(resolveUserFacingMessage(error, '操作失败，请稍后重试'), 'danger');
    } finally {
      busy.value = false;
    }
  };

  const download = () => runAction(() => CliNodeRuntimeAPI.download());
  const cancelDownload = () => runAction(() => CliNodeRuntimeAPI.cancelDownload());
  const uninstall = () => runAction(() => CliNodeRuntimeAPI.uninstall());

  onMounted(() => {
    void reload();
  });

  onBeforeUnmount(() => {
    disposed = true;
    stopPolling();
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
