import http from './interceptor';
import type {Result} from './types';

export type AcpProbeStatus = 'UNKNOWN' | 'READY' | 'ERROR';
export type AcpPermissionPolicy = 'ASK_USER' | 'AUTO_APPROVE' | 'REJECT_ALL';

export interface AcpModelOption {
  value: string;
  name: string;
  description?: string | null;
}

export interface AcpPeerView {
  id: number;
  peerKey: string;
  name: string;
  command: string;
  args: string[];
  env: Record<string, string>;
  description: string;
  defaultModel: string | null;
  permissionPolicy: AcpPermissionPolicy | string;
  enabled: boolean;
  probeStatus: AcpProbeStatus;
  lastProbedAt: string | null;
  protocolVersion: number | null;
  agentName: string | null;
  agentVersion: string | null;
  currentModel: string | null;
  availableModels: AcpModelOption[];
  supportsImage?: boolean | null;
  supportsMcpHttp?: boolean | null;
  supportsLoadSession?: boolean | null;
  supportsResumeSession?: boolean | null;
  supportsForkSession?: boolean | null;
  lastError: string | null;
}

export interface AcpPeerPayload {
  peerKey?: string;
  name: string;
  command: string;
  args?: string[];
  env?: Record<string, string>;
  description?: string;
  defaultModel?: string;
  permissionPolicy?: AcpPermissionPolicy;
  enabled?: boolean;
}

export interface AcpDiscoveredPeer {
  peerKey: string;
  name: string;
  command: string;
  args: string[];
  detected: boolean;
  alreadyAdded: boolean;
  /** `command` 实际解析到的可执行文件路径；未解析到为 null */
  commandPath: string | null;
  /** 适配器模式依赖的宿主 CLI 路径；非适配器或未安装为 null */
  hostCliPath: string | null;
  /** 缺失的前置运行时命令名（如 npx）；无缺失为 null */
  missingPrerequisite: string | null;
}

/**
 * 握手探测的等待预算（毫秒）。
 *
 * 探测要拉子进程并完成 ACP 握手，而 `npx -y <适配器包>` 在 npm 冷缓存下首次还要下载整包，
 * 通用请求默认的 10s 预算必然先判超时，把本来能起来的 Agent 静默判成失败。
 */
const PROBE_TIMEOUT_MS = 120_000;

/** 外部标准 ACP Agent（stdio）登记册 API（对应后端 AcpPeerController）。 */
export class AcpPeerAPI {
  static async list(): Promise<Result<AcpPeerView[]>> {
    return http.get<any, Result<AcpPeerView[]>>('/acp/peers');
  }

  static async discover(): Promise<Result<AcpDiscoveredPeer[]>> {
    return http.get<any, Result<AcpDiscoveredPeer[]>>('/acp/peers/discover');
  }

  static async create(payload: AcpPeerPayload): Promise<Result<AcpPeerView>> {
    return http.post<any, Result<AcpPeerView>>('/acp/peers', payload);
  }

  static async update(id: number, payload: AcpPeerPayload): Promise<Result<AcpPeerView>> {
    return http.put<any, Result<AcpPeerView>>(`/acp/peers/${id}`, payload);
  }

  static async toggleEnabled(id: number, enabled: boolean): Promise<Result<AcpPeerView>> {
    return http.patch<any, Result<AcpPeerView>>(`/acp/peers/${id}/enabled`, {enabled});
  }

  static async delete(id: number): Promise<Result<void>> {
    return http.delete<any, Result<void>>(`/acp/peers/${id}`);
  }

  /** 握手探测：列表探测、批量添加后的后台探测、表单内探测模型共用这一预算。 */
  static async probe(id: number): Promise<Result<AcpPeerView>> {
    return http.post<any, Result<AcpPeerView>>(`/acp/peers/${id}/probe`, undefined, {timeout: PROBE_TIMEOUT_MS});
  }
}
