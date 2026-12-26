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

/** 外部标准 ACP Agent（stdio）登记册 API（对应后端 AcpPeerController）。 */
export class AcpPeerAPI {
  static async list(): Promise<Result<AcpPeerView[]>> {
    return http.get<any, Result<AcpPeerView[]>>('/acp/peers');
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

  static async probe(id: number): Promise<Result<AcpPeerView>> {
    return http.post<any, Result<AcpPeerView>>(`/acp/peers/${id}/probe`);
  }
}
