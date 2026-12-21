import http from './interceptor';
import type {Result} from './types';

/** 一类数据的磁盘占用；`key` 是后端 DataDirectoryRoot 枚举名或 `DATABASE`。 */
export interface StorageUsageEntry {
  key: string;
  /** 字节数：后端 long 显式按 JSON 数字下发（否则全局 Long→String 会把统计量变成字符串）。 */
  bytes: number;
  fileCount: number;
}

export interface StorageUsageReport {
  entries: StorageUsageEntry[];
  totalBytes: number;
  /** 扫描是否到时限被截断：截断后的数字不能当完整合计展示。 */
  partial: boolean;
}

export class StorageUsageAPI {
  static usage(): Promise<Result<StorageUsageReport>> {
    return http.get<any, Result<StorageUsageReport>>('/storage/usage');
  }
}
