import { RemoteAccess } from './remote.mjs';
import { createSseParser } from './sse.mjs';

/** 后端 Result.success 的成功码。 */
const SUCCESS_CODE = 1;

/** 事件流断了之后的重连间隔；事件流不回放，缺口要靠回查补（P1 暂只保证摘要）。 */
const STREAM_RETRY_MS = 5000;

/**
 * LingXi 现有 HTTP/SSE 接口的客户端。桥只用公开接口，不新增、不绕过鉴权。
 */
export class LingxiClient {
  constructor({ baseUrl, state, deviceName, pairingCode, fetchImpl = fetch, log = () => {} }) {
    this.baseUrl = baseUrl;
    this.fetchImpl = fetchImpl;
    this.log = log;
    this.access = new RemoteAccess({ baseUrl, state, deviceName, pairingCode, fetchImpl });
  }

  /** 下发一轮（受理版，立刻回执）。 */
  async acceptCommand({ sessionId, input, commandId, mode = 'AUTO', workspaceId }) {
    const form = new FormData();
    if (sessionId != null) form.set('sessionId', String(sessionId));
    form.set('input', input);
    form.set('commandId', commandId);
    form.set('mode', mode);
    if (workspaceId != null) form.set('workspaceId', String(workspaceId));
    return this.#request('POST', '/a/completion/commands', { form });
  }

  /** 取回（或预建）本工作空间的草稿会话，返回 SessionVO。 */
  async createSession(workspaceId) {
    return this.#request('POST', '/session/create', { json: { workspaceId } });
  }

  async stop(sessionId) {
    await this.#request('POST', `/a/completion/${sessionId}/stop`);
  }

  async compact(sessionId) {
    return this.#request('POST', `/a/completion/${sessionId}/compact`);
  }

  async session(sessionId) {
    return this.#request('GET', `/session/${sessionId}`);
  }

  async currentConfig() {
    return this.#request('GET', '/config/current');
  }

  /** 重连/暂停后的显式同步信封：一次拿齐未决卡片（toolCalls）与进行中的轮次。 */
  async bootstrap(rootSessionId) {
    return this.#request('GET', `/session/${rootSessionId}/bootstrap`);
  }

  /** 提交工具审批决策（v2：JSON 回执 + 版本化；不是返回 SSE 的 v1）。 */
  async decide({ conversationId, toolCallId, commandId, expectedVersion, action, text }) {
    return this.#request('POST', '/tool-call/decisions', {
      json: { conversationId, toolCallId, commandId, expectedVersion, action, text },
    });
  }

  /**
   * 订阅会话事件流（GET /a/completion/{sessionId}/events）。
   *
   * <p>只投递挂上之后的事件，所以调用方必须先订阅、再下发。断线自动重连。</p>
   */
  subscribe(sessionId, { onEvent, onClose } = {}) {
    const controller = new AbortController();

    const loop = async () => {
      while (!controller.signal.aborted) {
        try {
          const token = await this.access.token();
          const res = await this.fetchImpl(`${this.baseUrl}/a/completion/${sessionId}/events`, {
            headers: { Authorization: `Bearer ${token}`, Accept: 'text/event-stream' },
            signal: controller.signal,
          });
          if (res.status === 401) {
            this.access.invalidate();
            throw new Error('事件流 401：令牌已失效，换一张后重连');
          }
          if (!res.ok || !res.body) throw new Error(`事件流连接失败（HTTP ${res.status}）`);

          this.log(`已订阅会话 ${sessionId} 的事件流`);
          const parse = createSseParser((frame) => {
            const data = safeJson(frame.data);
            Promise.resolve(onEvent?.(frame.event, data)).catch((err) => onClose?.(err));
          });

          const reader = res.body.getReader();
          const decoder = new TextDecoder();
          while (!controller.signal.aborted) {
            const { value, done } = await reader.read();
            if (done) break;
            parse(decoder.decode(value, { stream: true }));
          }
        } catch (err) {
          if (controller.signal.aborted) return;
          onClose?.(err);
        }
        if (controller.signal.aborted) return;
        await new Promise((resolve) => setTimeout(resolve, STREAM_RETRY_MS));
      }
    };

    loop();
    return { close: () => controller.abort() };
  }

  async #request(method, path, { json, form } = {}, retried = false) {
    const token = await this.access.token();
    const headers = { Authorization: `Bearer ${token}` };
    let body;
    if (json !== undefined) {
      headers['Content-Type'] = 'application/json';
      body = JSON.stringify(json);
    } else if (form) {
      body = form;
    }

    const res = await this.fetchImpl(`${this.baseUrl}${path}`, { method, headers, body });
    if (res.status === 401 && !retried) {
      this.access.invalidate();
      return this.#request(method, path, { json, form }, true);
    }

    const payload = await res.json().catch(() => null);
    if (!payload) throw new Error(`${method} ${path} 响应不是 JSON（HTTP ${res.status}）`);
    if (payload.code !== SUCCESS_CODE) {
      const error = new Error(`${method} ${path} 被拒绝：${payload.errMsg ?? payload.code}`);
      error.code = payload.code;
      throw error;
    }
    return payload.data;
  }
}

function safeJson(text) {
  try {
    return JSON.parse(text);
  } catch {
    return null;
  }
}
