import {openAuthenticatedWebSocket} from '../services/wsClient';
import {resolveApiUrl} from '../utils/apiConfig';
import {authFetch} from '../utils/apiToken';
import type {
  Disposable,
  PluginTerminalApi,
  TerminalConnection,
  TerminalConnectOptions,
  TerminalErrorInfo,
  TerminalExitInfo,
  TerminalShellInfo,
} from './types';

const PROTOCOL_VERSION = 1;
const DEFAULT_ACK_BATCH_BYTES = 32 * 1024;
const OPEN_TIMEOUT_MS = 12_000;
const encoder = new TextEncoder();

interface ShellListEnvelope {
  readonly code?: number;
  readonly errMsg?: string;
  readonly data?: {
    readonly shells?: TerminalShellInfo[];
  };
}

interface ControlFrame {
  readonly type?: string;
  readonly sessionId?: string;
  readonly shell?: string;
  readonly shellLabel?: string;
  readonly shellPath?: string;
  readonly pid?: number;
  readonly flowWindow?: number;
  readonly exitCode?: number | null;
  readonly signal?: string | null;
  readonly code?: string;
  readonly message?: string;
  readonly ts?: number;
}

export interface PluginTerminalBridge extends PluginTerminalApi {
  readonly dispose: () => void;
}

export interface PluginTerminalDependencies {
  readonly fetchShells?: () => Promise<readonly TerminalShellInfo[]>;
  readonly openSocket?: () => Promise<WebSocket>;
}

async function defaultFetchShells(): Promise<readonly TerminalShellInfo[]> {
  const response = await authFetch(resolveApiUrl('/terminal/shells'));
  if (!response.ok) {
    throw new Error(`查询可用 Shell 失败（HTTP ${response.status}）`);
  }
  const envelope = (await response.json()) as ShellListEnvelope;
  return Array.isArray(envelope?.data?.shells) ? envelope.data.shells : [];
}

function defaultOpenSocket(): Promise<WebSocket> {
  return openAuthenticatedWebSocket({path: '/ws/terminal', scope: 'terminal'});
}

function safeParseControl(raw: string): ControlFrame | null {
  try {
    const parsed = JSON.parse(raw) as unknown;
    return parsed && typeof parsed === 'object' ? (parsed as ControlFrame) : null;
  } catch {
    return null;
  }
}

/** 心跳回执：服务端仅用它判链路可达，发送失败不改变会话状态。 */
function answerPing(socket: WebSocket, frame: ControlFrame): void {
  try {
    socket.send(JSON.stringify({type: 'pong', ts: frame.ts ?? Date.now()}));
  } catch {
    // 忽略心跳发送失败
  }
}

/**
 * 构建插件侧受控的后端终端桥。
 *
 * <p>仅装配给受信且声明 `terminal` 权限的插件。插件接触不到 JWT、票据与后端地址；
 * 停用插件或页面卸载时自动关闭所有活跃连接，后端随即释放对应 PTY 进程树。</p>
 */
export function buildPluginTerminalApi(
  track?: (fn: Disposable) => Disposable,
  deps: PluginTerminalDependencies = {},
): PluginTerminalBridge {
  const fetchShells = deps.fetchShells ?? defaultFetchShells;
  const openSocket = deps.openSocket ?? defaultOpenSocket;
  const activeConnections = new Set<TerminalConnection>();
  let disposed = false;

  const closeAll = (): void => {
    for (const connection of [...activeConnections]) {
      connection.close();
    }
    activeConnections.clear();
  };

  const onPageHide = (): void => {
    closeAll();
  };
  // Node 测试或非 DOM 宿主的 window 可能没有事件接口，两头都要挡住。
  if (typeof window !== 'undefined' && typeof window.addEventListener === 'function') {
    window.addEventListener('pagehide', onPageHide);
  }

  const rawDispose: Disposable = () => {
    if (disposed) return;
    disposed = true;
    if (typeof window !== 'undefined' && typeof window.removeEventListener === 'function') {
      window.removeEventListener('pagehide', onPageHide);
    }
    closeAll();
  };
  const dispose = track ? track(rawDispose) : rawDispose;

  return {
    listShells: () => fetchShells(),

    async connect(options: TerminalConnectOptions): Promise<TerminalConnection> {
      if (disposed) {
        throw new Error('终端插件已停用，无法建立新连接');
      }
      const ws = await openSocket();
      if (disposed) {
        try {
          ws.close();
        } catch {
          // 忽略关闭异常
        }
        throw new Error('终端插件已停用，连接已取消');
      }

      const opened = await new Promise<Required<Pick<ControlFrame, 'sessionId' | 'shell' | 'shellLabel' | 'shellPath' | 'pid' | 'flowWindow'>>>(
        (resolve, reject) => {
          let settled = false;
          const timer = setTimeout(() => {
            if (settled) return;
            settled = true;
            cleanup();
            try {
              ws.close();
            } catch {
              // 忽略关闭异常
            }
            reject(new Error('等待终端 open 握手回执超时'));
          }, OPEN_TIMEOUT_MS);

          const cleanup = (): void => {
            clearTimeout(timer);
            ws.removeEventListener('message', onHandshakeMessage);
            ws.removeEventListener('close', onHandshakeClose);
            ws.removeEventListener('error', onHandshakeError);
          };

          const onHandshakeMessage = (event: MessageEvent): void => {
            if (typeof event.data !== 'string') return;
            const frame = safeParseControl(event.data);
            if (!frame) return;
            if (frame.type === 'ping') {
              answerPing(ws, frame);
              return;
            }
            if (frame.type === 'opened') {
              settled = true;
              cleanup();
              resolve({
                sessionId: String(frame.sessionId ?? ''),
                shell: String(frame.shell ?? ''),
                shellLabel: String(frame.shellLabel ?? ''),
                shellPath: String(frame.shellPath ?? ''),
                pid: Number(frame.pid ?? 0),
                flowWindow: Number(frame.flowWindow ?? 131_072),
              });
              return;
            }
            if (frame.type === 'error') {
              settled = true;
              cleanup();
              try {
                ws.close();
              } catch {
                // 忽略关闭异常
              }
              reject(new Error(frame.message || frame.code || '终端启动失败'));
            }
          };

          const onHandshakeClose = (event: CloseEvent): void => {
            if (settled) return;
            settled = true;
            cleanup();
            reject(new Error(`终端连接已关闭（code=${event.code}）`));
          };

          const onHandshakeError = (): void => {
            if (settled) return;
            settled = true;
            cleanup();
            reject(new Error('终端连接发生网络错误'));
          };

          ws.addEventListener('message', onHandshakeMessage);
          ws.addEventListener('close', onHandshakeClose);
          ws.addEventListener('error', onHandshakeError);

          ws.send(
            JSON.stringify({
              type: 'open',
              v: PROTOCOL_VERSION,
              shell: options.shell ?? '',
              cols: options.cols,
              rows: options.rows,
              ...(options.cwd ? {cwd: options.cwd} : {}),
            }),
          );
        },
      );

      const dataListeners = new Set<(chunk: Uint8Array) => void>();
      const exitListeners = new Set<(info: TerminalExitInfo) => void>();
      const errorListeners = new Set<(error: TerminalErrorInfo) => void>();
      const ackThreshold = Math.max(4096, Math.min(DEFAULT_ACK_BATCH_BYTES, Math.floor(opened.flowWindow / 4)));
      let pendingAckBytes = 0;
      let closed = false;
      let exitEmitted = false;

      const sendJson = (payload: Record<string, unknown>): void => {
        if (closed || ws.readyState !== WebSocket.OPEN) return;
        ws.send(JSON.stringify(payload));
      };

      const flushAck = (force = false): void => {
        if (pendingAckBytes <= 0) return;
        if (!force && pendingAckBytes < ackThreshold) return;
        const bytes = pendingAckBytes;
        pendingAckBytes = 0;
        sendJson({type: 'ack', bytes});
      };

      const emitExit = (info: TerminalExitInfo): void => {
        if (exitEmitted) return;
        exitEmitted = true;
        for (const listener of [...exitListeners]) {
          try {
            listener(info);
          } catch (err) {
            console.error('[pluginTerminal] exit listener error:', err);
          }
        }
      };

      const onMessage = (event: MessageEvent): void => {
        if (event.data instanceof ArrayBuffer) {
          const chunk = new Uint8Array(event.data);
          for (const listener of [...dataListeners]) {
            try {
              listener(chunk);
            } catch (err) {
              console.error('[pluginTerminal] data listener error:', err);
            }
          }
          return;
        }
        if (typeof event.data !== 'string') return;
        const frame = safeParseControl(event.data);
        if (!frame) return;
        switch (frame.type) {
          case 'ping':
            answerPing(ws, frame);
            break;
          case 'exit':
            emitExit({exitCode: frame.exitCode ?? null, signal: frame.signal ?? null});
            break;
          case 'error':
            for (const listener of [...errorListeners]) {
              try {
                listener({code: String(frame.code ?? 'INTERNAL_ERROR'), message: String(frame.message ?? '')});
              } catch (err) {
                console.error('[pluginTerminal] error listener error:', err);
              }
            }
            break;
          default:
            break;
        }
      };

      const onClose = (event: CloseEvent): void => {
        cleanupConnection();
        emitExit({exitCode: event.code === 1000 ? 0 : event.code, signal: null});
      };

      const onError = (): void => {
        for (const listener of [...errorListeners]) {
          try {
            listener({code: 'NETWORK_ERROR', message: '终端 WebSocket 连接异常'});
          } catch (err) {
            console.error('[pluginTerminal] error listener error:', err);
          }
        }
      };

      const cleanupConnection = (): void => {
        if (closed) return;
        closed = true;
        activeConnections.delete(connection);
        ws.removeEventListener('message', onMessage);
        ws.removeEventListener('close', onClose);
        ws.removeEventListener('error', onError);
      };

      const connection: TerminalConnection = {
        sessionId: opened.sessionId,
        shell: opened.shell,
        shellLabel: opened.shellLabel,
        shellPath: opened.shellPath,
        pid: opened.pid,
        write(data) {
          if (closed || ws.readyState !== WebSocket.OPEN) return;
          const bytes = typeof data === 'string' ? encoder.encode(data) : data;
          if (bytes.byteLength > 0) {
            ws.send(bytes);
          }
        },
        resize(cols, rows) {
          if (cols > 0 && rows > 0) {
            sendJson({type: 'resize', cols: Math.floor(cols), rows: Math.floor(rows)});
          }
        },
        ack(bytes) {
          if (bytes <= 0 || closed) return;
          pendingAckBytes += bytes;
          flushAck(false);
        },
        close() {
          if (closed) return;
          flushAck(true);
          sendJson({type: 'close'});
          cleanupConnection();
          try {
            ws.close(1000, 'client close');
          } catch {
            // 忽略关闭异常
          }
        },
        onData(listener) {
          dataListeners.add(listener);
          return () => dataListeners.delete(listener);
        },
        onExit(listener) {
          exitListeners.add(listener);
          return () => exitListeners.delete(listener);
        },
        onError(listener) {
          errorListeners.add(listener);
          return () => errorListeners.delete(listener);
        },
      };

      ws.addEventListener('message', onMessage);
      ws.addEventListener('close', onClose);
      ws.addEventListener('error', onError);
      activeConnections.add(connection);
      return connection;
    },

    dispose,
  };
}
