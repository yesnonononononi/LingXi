import http from './interceptor';
import type {Result} from './types';

/** Git 运行时套件的安装状态（对应后端 {@code InstallState.Status}）。 */
export type GitRuntimeStatus = 'NOT_INSTALLED' | 'DOWNLOADING' | 'INSTALLED' | 'FAILED';

/** Git 运行时套件视图（对应后端 {@code GitRuntimeVO}）。 */
export interface GitRuntimeVO {
  version?: string | null;
  platform: string;
  /** 宿主机自带的 git 是否可直接承担版本控制。 */
  hostAvailable: boolean;
  hostVersion?: string | null;
  hostReason?: string | null;
  status: GitRuntimeStatus;
  percent: number;
  downloadedBytes: number;
  totalBytes: number;
  diskBytes: number;
  expectedSizeBytes?: number | null;
  downloadable: boolean;
  unavailableReason?: string | null;
  error?: string | null;
}

/** Git 运行时套件 API（对应后端 {@code GitRuntimeController}）：套件按需下载到数据目录，不随安装包分发。 */
export class GitRuntimeAPI {
  static async overview(): Promise<Result<GitRuntimeVO>> {
    return http.get<any, Result<GitRuntimeVO>>('/git/runtime');
  }

  static async download(): Promise<Result<GitRuntimeVO>> {
    return http.post<any, Result<GitRuntimeVO>>('/git/runtime/download');
  }

  static async cancelDownload(): Promise<Result<GitRuntimeVO>> {
    return http.delete<any, Result<GitRuntimeVO>>('/git/runtime/download');
  }

  static async uninstall(): Promise<Result<GitRuntimeVO>> {
    return http.delete<any, Result<GitRuntimeVO>>('/git/runtime');
  }
}
