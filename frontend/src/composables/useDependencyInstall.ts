import {computed, onBeforeUnmount, ref, type Ref} from 'vue';
import {toast} from './useToast';
import {isOk} from '../utils/api';
import {resolveUserFacingMessage} from '../services/interceptor';
import type {Result} from '../services/types';

/** 依赖安装状态机的前端编排参数。 */
export interface DependencyInstallOptions<TData> {
  /** 拉取安装状态快照（overview）。 */
  load: () => Promise<Result<TData>>;
  /** 快照里是否仍有进行中的下载：有则按间隔轮询。 */
  hasActiveDownload: (data: TData) => boolean;
  /** 快照落地后的领域侧处理（通知、联动配置等），previous 为上一份快照。 */
  onApply?: (next: TData, previous: TData | null) => void;
  /** 读取快照失败时的兜底文案（延迟求值，切换语言后仍取到当前译文）。 */
  loadFailedMessage: () => string;
  /** 装卸动作失败时的兜底文案（延迟求值）。 */
  actionFailedMessage: () => string;
  /** 轮询间隔（毫秒），默认 1000。 */
  pollIntervalMs?: number;
}

/**
 * 可下载依赖（运行时、本地模型等）的前端编排入口：快照读取、下载中轮询、按目标互斥的装卸动作与 toast。
 *
 * <p>后端 `ArtifactInstallManager` 的前端对位层 —— 领域侧只管给出接口与文案，状态机只此一份。
 * 卸载/取消的临时产物清理在后端工作线程完成，这里只消费返回的新快照。</p>
 */
export function useDependencyInstall<TData>(options: DependencyInstallOptions<TData>) {
  const snapshot = ref<TData | null>(null) as Ref<TData | null>;
  const loadError = ref('');
  /** 在途动作键：模型 id 或运行时固定键；同一键上的动作互斥。 */
  const busyKeys = ref<Set<string>>(new Set());
  const intervalMs = options.pollIntervalMs ?? 1000;
  let pollTimer: ReturnType<typeof setTimeout> | null = null;
  let disposed = false;

  const hasActiveDownload = computed(() => {
    const data = snapshot.value;
    return data != null && options.hasActiveDownload(data);
  });

  const stopPolling = (): void => {
    if (pollTimer != null) {
      clearTimeout(pollTimer);
      pollTimer = null;
    }
  };

  const schedulePolling = (): void => {
    stopPolling();
    if (disposed || !hasActiveDownload.value) return;
    pollTimer = setTimeout(() => {
      pollTimer = null;
      void reload();
    }, intervalMs);
  };

  /** 落地一份新快照：清错误、交给领域侧联动、按下载态续轮询。 */
  const applySnapshot = (next: TData): void => {
    const previous = snapshot.value;
    snapshot.value = next;
    loadError.value = '';
    options.onApply?.(next, previous);
    schedulePolling();
  };

  /** 标记读取失败：停轮询并展示文案；`clearSnapshot` 为真时同时丢弃旧快照。 */
  const markLoadFailed = (message: string, clearSnapshot = false): void => {
    stopPolling();
    if (clearSnapshot) {
      snapshot.value = null;
    }
    loadError.value = message;
  };

  async function reload(): Promise<TData | null> {
    try {
      const result = await options.load();
      if (isOk(result.code) && result.data != null) {
        applySnapshot(result.data);
        return result.data;
      }
      markLoadFailed(result.errMsg || options.loadFailedMessage());
      return null;
    } catch (error) {
      markLoadFailed(resolveUserFacingMessage(error, options.loadFailedMessage()));
      return null;
    }
  }

  /** 该动作键上是否有在途请求。 */
  const busy = (key: string): boolean => busyKeys.value.has(key);

  /**
   * 执行一次装卸动作：同键互斥，成功则应用返回的快照，失败给 toast 并返回 null。
   */
  async function perform(key: string, action: () => Promise<Result<TData>>): Promise<TData | null> {
    if (busyKeys.value.has(key)) return null;
    const started = new Set(busyKeys.value);
    started.add(key);
    busyKeys.value = started;
    try {
      const result = await action();
      if (!isOk(result.code) || result.data == null) {
        toast(result.errMsg || options.actionFailedMessage(), 'danger');
        return null;
      }
      applySnapshot(result.data);
      return result.data;
    } catch (error) {
      toast(resolveUserFacingMessage(error, options.actionFailedMessage()), 'danger');
      return null;
    } finally {
      const done = new Set(busyKeys.value);
      done.delete(key);
      busyKeys.value = done;
    }
  }

  onBeforeUnmount(() => {
    disposed = true;
    stopPolling();
  });

  return {snapshot, loadError, hasActiveDownload, busy, reload, perform, applySnapshot, markLoadFailed};
}
