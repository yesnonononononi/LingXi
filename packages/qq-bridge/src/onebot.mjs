/** OneBot v11 消息事件归一化；非消息事件（心跳、通知等）返回 null。 */
export function normalizeMessageEvent(raw, selfId) {
  if (raw?.post_type !== 'message') return null;
  const segments = Array.isArray(raw.message) ? raw.message : [];
  const text = segments
    .filter((segment) => segment.type === 'text')
    .map((segment) => segment.data?.text ?? '')
    .join('')
    .trim();

  return {
    messageType: raw.message_type,
    userId: Number(raw.user_id),
    groupId: raw.group_id == null ? null : Number(raw.group_id),
    messageId: raw.message_id,
    text,
    atSelf: segments.some((segment) => segment.type === 'at' && String(segment.data?.qq) === String(selfId)),
  };
}

/** 长文本切段：一口气发几千字必被风控，按段发并让段与段之间隔着限速。 */
export function splitMessage(text, maxChars) {
  if (text.length <= maxChars) return [text];
  const chunks = [];
  for (let offset = 0; offset < text.length; offset += maxChars) {
    chunks.push(text.slice(offset, offset + maxChars));
  }
  return chunks;
}

/**
 * OneBot v11 正向 WebSocket 客户端（桥主动连协议端）。
 *
 * <p>凭证走 access_token 查询参数：Node 的 WebSocket 不支持自定义请求头。</p>
 */
export class OneBotClient {
  #ws = null;
  #stopped = false;
  #sentAt = [];
  #pending = new Map();
  #echo = 0;

  constructor({ wsUrl, accessToken = '', selfId, maxChunkChars = 800,
                rateLimitPerMinute = 20, onMessage, log = () => {} }) {
    this.wsUrl = wsUrl;
    this.accessToken = accessToken;
    this.selfId = selfId;
    this.maxChunkChars = maxChunkChars;
    this.rateLimitPerMinute = rateLimitPerMinute;
    this.onMessage = onMessage;
    this.log = log;
  }

  start() {
    this.#stopped = false;
    this.#connect();
  }

  stop() {
    this.#stopped = true;
    this.#ws?.close();
  }

  async sendPrivate(userId, text) {
    await this.#sendText('send_private_msg', { user_id: userId }, text);
  }

  async sendGroup(groupId, text) {
    await this.#sendText('send_group_msg', { group_id: groupId }, text);
  }

  async #sendText(action, target, text) {
    for (const chunk of splitMessage(text, this.maxChunkChars)) {
      await this.#throttle();
      await this.#call(action, { ...target, message: chunk });
    }
  }

  #connect() {
    if (this.#stopped) return;
    const url = this.accessToken
      ? `${this.wsUrl}${this.wsUrl.includes('?') ? '&' : '?'}access_token=${encodeURIComponent(this.accessToken)}`
      : this.wsUrl;

    const ws = new WebSocket(url);
    this.#ws = ws;

    ws.addEventListener('open', () => this.log('OneBot 已连接'));
    ws.addEventListener('message', (event) => this.#onFrame(event.data));
    ws.addEventListener('close', () => {
      if (this.#stopped) return;
      this.log('OneBot 连接关闭，3 秒后重连');
      setTimeout(() => this.#connect(), 3000);
    });
    // error 后 close 必跟着来，重连交给 close，这里不重复挂重连，避免双倍重连风暴。
    ws.addEventListener('error', () => {});
  }

  #onFrame(raw) {
    let payload;
    try {
      payload = JSON.parse(raw);
    } catch {
      return;
    }

    if (payload.echo != null && this.#pending.has(String(payload.echo))) {
      const resolve = this.#pending.get(String(payload.echo));
      this.#pending.delete(String(payload.echo));
      resolve(payload);
      return;
    }

    const message = normalizeMessageEvent(payload, this.selfId);
    if (message) this.onMessage?.(message);
  }

  #call(action, params) {
    if (!this.#ws || this.#ws.readyState !== 1) {
      return Promise.reject(new Error(`OneBot 未连接，无法执行 ${action}`));
    }
    const echo = String(++this.#echo);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.#pending.delete(echo);
        reject(new Error(`OneBot 调用超时：${action}`));
      }, 10_000);
      this.#pending.set(echo, (payload) => {
        clearTimeout(timer);
        resolve(payload);
      });
      this.#ws.send(JSON.stringify({ action, params, echo }));
    });
  }

  async #throttle() {
    const now = Date.now();
    this.#sentAt = this.#sentAt.filter((at) => now - at < 60_000);
    if (this.#sentAt.length >= this.rateLimitPerMinute) {
      const wait = 60_000 - (now - this.#sentAt[0]);
      await new Promise((resolve) => setTimeout(resolve, wait));
    }
    this.#sentAt.push(Date.now());
  }
}
