import http from './interceptor';
import type {Result} from './types';

export type AcpPeerStatus = 'ONLINE' | 'DEGRADED' | 'OFFLINE' | 'UNKNOWN';

export interface AcpPeerView {
  id: number;
  peerKey: string;
  name: string;
  baseUrl: string;
  description: string;
  hasAuthToken: boolean;
  enabled: boolean;
  source: 'MANUAL' | 'SELF_REGISTERED' | string;
  status: AcpPeerStatus;
  lastSeenAt: string | null;
  consecutiveFailures: number;
  nextProbeAt: string | null;
  lastError: string | null;
  activeStreams: number;
}

export interface AcpPeerPayload {
  peerKey?: string;
  name: string;
  baseUrl: string;
  description?: string;
  authToken?: string;
  enabled?: boolean;
}

/** 外部 ACP Agent 登记册 API（对应后端 AcpPeerController）。 */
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
