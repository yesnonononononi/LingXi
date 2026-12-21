import {computed, onBeforeUnmount, ref} from 'vue';
import {StorageUsageAPI, type StorageUsageReport} from '../../../services/storageUsage';
import {formatBytes} from '../../../types/update';
import {extractErrorMessage} from '../../../utils/error';
import {isOk} from '../../../utils/api';
import {useStorageUsageCopy} from './storageUsageCopy';
import {toast} from '../../../composables/useToast';

function isCount(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value) && value >= 0;
}

function isEntry(value: unknown): value is { key: string; bytes: number; fileCount: number } {
  if (!value || typeof value !== 'object') return false;
  const entry = value as Record<string, unknown>;
  return typeof entry.key === 'string' && isCount(entry.bytes) && isCount(entry.fileCount);
}

/** 一条可渲染的占用：数值已格式化，宽度是占合计的百分比。 */
export interface StorageUsageRow {
  key: string;
  label: string;
  size: string;
  percent: string;
  /** 条形宽度百分比（0–100）。 */
  width: number;
}

/**
 * 占用构成的取数状态：与 {@link useExecutionCleanup} 并列，各自独立
 * —— 两个接口判据与口径不同，合在一个 composable 里只会让 busy/失败状态互相牵连。
 *
 * <p><b>不自己挂 onMounted</b>：一次统计要逐目录遍历几百毫秒，只该在用户打开「数据清理」分栏时做，
 * 由所在分栏触发，别让看「存储目录」的人白等。</p>
 */
export function useStorageUsage() {
  const copy = useStorageUsageCopy();
  const report = ref<StorageUsageReport | null>(null);
  const busy = ref(false);
  let disposed = false;

  const rows = computed<StorageUsageRow[]>(() => {
    const data = report.value;
    if (!data) return [];
    const labels = copy.value.labels;
    const total = data.totalBytes;
    return data.entries.map((entry) => {
      const ratio = total > 0 ? entry.bytes / total : 0;
      const pct = ratio * 100;
      return {
        key: entry.key,
        label: labels[entry.key] ?? entry.key,
        size: formatBytes(entry.bytes),
        percent: pct > 0 && pct < 0.1 ? '<0.1%' : `${pct.toFixed(1)}%`,
        width: Math.min(100, pct),
      };
    });
  });

  const totalText = computed(() => (report.value ? formatBytes(report.value.totalBytes) : ''));

  async function refresh() {
    const result = await StorageUsageAPI.usage();
    if (!isOk(result.code)) throw new Error(result.errMsg || copy.value.loadError);
    const data = result.data;
    if (!data || !Array.isArray(data.entries) || !isCount(data.totalBytes)
      || typeof data.partial !== 'boolean' || !data.entries.every(isEntry)) {
      throw new Error(copy.value.contractError);
    }
    report.value = data;
  }

  async function load() {
    if (busy.value || disposed) return;
    busy.value = true;
    try {
      await refresh();
    } catch (cause) {
      if (!disposed) {
        report.value = null;
        toast(extractErrorMessage(cause), 'danger');
      }
    } finally {
      if (!disposed) busy.value = false;
    }
  }

  onBeforeUnmount(() => { disposed = true; });
  return { copy, report, rows, totalText, busy, load };
}
