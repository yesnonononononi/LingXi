/**
 * 无状态 ACP v1 stdio 桥接器：
 * - stdout 严格只输出合法 JSON-RPC 帧
 * - 所有日志与错误输出一律走 stderr
 * - 业务状态与审批乐观锁全部留在 Spring Boot 后端 `/sessions`
 */
import { createInterface } from 'node:readline';
import type { LingXiClient, StreamEnvelope } from './client.js';

interface JsonRpcRequest {
  jsonrpc: '2.0';
  id?: string | number | null;
  method: string;
  params?: Record<string, unknown>;
}

function writeJsonRpc(message: Record<string, unknown>): void {
  process.stdout.write(`${JSON.stringify(message)}\n`);
}

function sendResult(id: string | number | null | undefined, result: unknown): void {
  if (id === undefined) return;
  writeJsonRpc({ jsonrpc: '2.0', id, result });
}

function sendError(id: string | number | null | undefined, code: number, message: string): void {
  if (id === undefined) return;
  writeJsonRpc({ jsonrpc: '2.0', id, error: { code, message } });
}

function sendNotification(method: string, params: Record<string, unknown>): void {
  writeJsonRpc({ jsonrpc: '2.0', method, params });
}

export async function runAcpBridge(client: LingXiClient): Promise<void> {
  const streams = new Map<string, AbortController>();
  const pendingTurns = new Map<string, (stopReason: string) => void>();

  const ensureSubscribed = (sessionId: string): void => {
    if (streams.has(sessionId)) return;
    const controller = new AbortController();
    streams.set(sessionId, controller);
    void client
      .subscribeEvents(sessionId, (envelope) => forwardEnvelope(sessionId, envelope), controller.signal)
      .catch((err) => {
        if (!controller.signal.aborted) {
          process.stderr.write(`[lx-acp] SSE closed for ${sessionId}: ${String(err)}\n`);
        }
      })
      .finally(() => {
        if (streams.get(sessionId) === controller) {
          streams.delete(sessionId);
        }
      });
  };

  const forwardEnvelope = (sessionId: string, envelope: StreamEnvelope): void => {
    const evt = envelope.event;
    if (evt.type === 'lx.extension') {
      // Orca 原生桥接默认忽略 LingXi 专属扩展事件。
      return;
    }
    if (evt.type === 'turn_completed') {
      const resolve = pendingTurns.get(sessionId);
      if (resolve) {
        pendingTurns.delete(sessionId);
        resolve(evt.stopReason || 'end_turn');
      }
      return;
    }
    sendNotification('session/update', {
      sessionId,
      seq: envelope.seq,
      turnId: envelope.turnId,
      update: evt,
    });
  };

  const handleRequest = async (req: JsonRpcRequest): Promise<void> => {
    const params = req.params ?? {};
    try {
      switch (req.method) {
        case 'initialize':
          sendResult(req.id, {
            protocolVersion: 1,
            agentCapabilities: { loadSession: true },
            agentInfo: { name: 'LingXi', version: '0.1.0' },
          });
          return;
        case 'session/new': {
          const snapshot = await client.createSession({
            cwd: typeof params.cwd === 'string' ? params.cwd : null,
            mode: typeof params.mode === 'string' ? params.mode : null,
            modelId: typeof params.modelId === 'string' ? params.modelId : null,
          });
          ensureSubscribed(snapshot.sessionId);
          sendResult(req.id, snapshot);
          return;
        }
        case 'session/list': {
          const cwd = typeof params.cwd === 'string' ? params.cwd : undefined;
          const sessions = await client.listSessions({ cwd });
          sendResult(req.id, { sessions });
          return;
        }
        case 'session/load': {
          const sessionId = String(params.sessionId ?? '');
          const snapshot = await client.loadSession(sessionId);
          ensureSubscribed(sessionId);
          sendResult(req.id, snapshot);
          return;
        }
        case 'session/set_config_option':
        case 'session/set_mode': {
          const sessionId = String(params.sessionId ?? '');
          const snapshot = await client.patchConfig(sessionId, {
            mode: typeof params.mode === 'string' ? params.mode : undefined,
            modelId: typeof params.modelId === 'string' ? params.modelId : undefined,
            permissionMode: typeof params.permissionMode === 'string' ? params.permissionMode : undefined,
          });
          sendResult(req.id, snapshot);
          return;
        }
        case 'session/prompt': {
          const sessionId = String(params.sessionId ?? '');
          ensureSubscribed(sessionId);
          const prompt = Array.isArray(params.prompt) ? params.prompt : [];
          const done = new Promise<string>((resolve) => pendingTurns.set(sessionId, resolve));
          await client.sendPrompt(sessionId, {
            prompt: prompt as Array<{ type: 'text'; text: string }>,
            commandId: typeof params.commandId === 'string' ? params.commandId : undefined,
            mode: typeof params.mode === 'string' ? params.mode : undefined,
          });
          const stopReason = await done;
          sendResult(req.id, { stopReason });
          return;
        }
        case 'session/cancel': {
          const sessionId = String(params.sessionId ?? '');
          await client.cancelTurn(sessionId);
          sendResult(req.id, {});
          return;
        }
        case 'session/interaction_response': {
          const sessionId = String(params.sessionId ?? '');
          const interactionId = String(params.interactionId ?? '');
          const action = String(params.action ?? 'APPROVE').toUpperCase() as 'APPROVE' | 'REJECT' | 'ANSWER';
          const receipt = await client.respondInteraction(sessionId, interactionId, {
            action,
            commandId: typeof params.commandId === 'string' ? params.commandId : undefined,
            expectedVersion: typeof params.expectedVersion === 'number' ? params.expectedVersion : undefined,
            text: typeof params.text === 'string' ? params.text : undefined,
          });
          sendResult(req.id, receipt);
          return;
        }
        default:
          sendError(req.id, -32601, `Method not found: ${req.method}`);
      }
    } catch (err) {
      process.stderr.write(`[lx-acp] ${req.method} failed: ${String(err)}\n`);
      sendError(req.id, -32000, err instanceof Error ? err.message : String(err));
    }
  };

  const rl = createInterface({ input: process.stdin, crlfDelay: Infinity });
  process.stderr.write(`[lx-acp] bridge started -> ${client.baseUrl}\n`);
  for await (const line of rl) {
    const trimmed = line.trim();
    if (!trimmed) continue;
    try {
      const req = JSON.parse(trimmed) as JsonRpcRequest;
      void handleRequest(req);
    } catch (err) {
      process.stderr.write(`[lx-acp] invalid JSON-RPC input: ${String(err)}\n`);
    }
  }

  for (const controller of streams.values()) {
    controller.abort();
  }
}
