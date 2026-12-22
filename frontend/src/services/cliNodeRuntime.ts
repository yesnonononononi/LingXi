import http from './interceptor';
import type {Result} from './types';

/** 前置依赖的安装状态（对应后端 NodeRuntimeManifest.InstallStatus）。 */
export type NodeRuntimeStatus = 'NOT_INSTALLED' | 'DOWNLOADING' | 'INSTALLED' | 'FAILED';

/** lx CLI 前置 Node 依赖视图（对应后端 NodeRuntimeVO）。 */
export interface NodeRuntimeVO {
  version?: string | null;
  platform: string;
  hostAvailable: boolean;
  hostVersion?: string | null;
  hostReason?: string | null;
  status: NodeRuntimeStatus;
  percent: number;
  downloadedBytes: number;
  totalBytes: number;
  diskBytes: number;
  expectedSizeBytes?: number | null;
  downloadable: boolean;
  unavailableReason?: string | null;
  error?: string | null;
}

/** lx CLI 前置 Node 依赖 API（对应后端 NodeRuntimeController）：运行时按需下载，不随安装包分发。 */
export class CliNodeRuntimeAPI {
  static async overview(): Promise<Result<NodeRuntimeVO>> {
    return http.get<any, Result<NodeRuntimeVO>>('/cli/node-runtime');
  }

  static async download(): Promise<Result<NodeRuntimeVO>> {
    return http.post<any, Result<NodeRuntimeVO>>('/cli/node-runtime/download');
  }

  static async cancelDownload(): Promise<Result<NodeRuntimeVO>> {
    return http.delete<any, Result<NodeRuntimeVO>>('/cli/node-runtime/download');
  }

  static async uninstall(): Promise<Result<NodeRuntimeVO>> {
    return http.delete<any, Result<NodeRuntimeVO>>('/cli/node-runtime');
  }
}
