import {resolveApiUrl, resolveBackendOrigin} from '../utils/apiConfig';
import {authFetch} from '../utils/apiToken';

/** 全站共享 WebSocket 票据作用域。 */
export type WsTicketScope = 'terminal' | 'agent';

/**
 * 基于当前后端真实 origin 构造 WebSocket 地址。
 *
 * <p>开发态 `getApiBaseUrl()` 为空串（HTTP 走 Vite 代理），若直接按 `window.location.origin`
 * 拼接可能会误连开发服务器；统一从 `resolveBackendOrigin()` 推导 `ws://` 或 `wss://`。</p>
 */
export function resolveWsUrl(path: string, params: Record<string, string> = {}): string {
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  const origin = resolveBackendOrigin().replace(/\/+$/, '');
  const wsBase = origin.replace(/^http:\/\//i, 'ws://').replace(/^https:\/\//i, 'wss://');
  const query = new URLSearchParams(params).toString();
  return query ? `${wsBase}${normalizedPath}?${query}` : `${wsBase}${normalizedPath}`;
}

interface TicketEnvelope {
  readonly code?: number;
  readonly errMsg?: string;
  readonly data?: {
    readonly ticket?: string;
    readonly expiresInSeconds?: number;
  };
}

/**
 * 通过带 Bearer 鉴权的 REST 接口换取一次性短命 WebSocket 票据。
 *
 * <p>底层复用 `authFetch`，因此 401 时会自动触发私钥重握手或弹出重新接入弹窗。</p>
 */
export async function requestWsTicket(scope: WsTicketScope): Promise<string> {
  const response = await authFetch(resolveApiUrl('/remote/ws-ticket'), {
    method: 'POST',
    headers: {'Content-Type': 'application/json'},
    body: JSON.stringify({scope}),
  });
  if (!response.ok) {
    throw new Error(`获取 WebSocket 票据失败（HTTP ${response.status}）`);
  }
  const envelope = (await response.json()) as TicketEnvelope;
  const ticket = envelope?.data?.ticket;
  if (typeof ticket !== 'string' || !ticket.trim()) {
    throw new Error(envelope?.errMsg || '获取 WebSocket 票据失败：响应缺少票据');
  }
  return ticket.trim();
}

export interface OpenWsOptions {
  readonly path: string;
  readonly scope: WsTicketScope;
  readonly params?: Record<string, string>;
}

/**
 * 先换取一次性票据，再建立二进制友好的原生 WebSocket 连接。
 */
export async function openAuthenticatedWebSocket(options: OpenWsOptions): Promise<WebSocket> {
  const ticket = await requestWsTicket(options.scope);
  const url = resolveWsUrl(options.path, {...(options.params ?? {}), ws_ticket: ticket});
  return new Promise<WebSocket>((resolve, reject) => {
    const ws = new WebSocket(url);
    ws.binaryType = 'arraybuffer';
    let settled = false;
    const onOpen = (): void => {
      if (settled) return;
      settled = true;
      cleanup();
      resolve(ws);
    };
    const onError = (): void => {
      if (settled) return;
      settled = true;
      cleanup();
      reject(new Error('WebSocket 连接失败'));
    };
    const onClose = (event: CloseEvent): void => {
      if (settled) return;
      settled = true;
      cleanup();
      reject(new Error(`WebSocket 握手关闭（code=${event.code}）`));
    };
    const cleanup = (): void => {
      ws.removeEventListener('open', onOpen);
      ws.removeEventListener('error', onError);
      ws.removeEventListener('close', onClose);
    };
    ws.addEventListener('open', onOpen);
    ws.addEventListener('error', onError);
    ws.addEventListener('close', onClose);
  });
}
