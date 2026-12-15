import { randomUUID } from 'node:crypto';
import { isAllowed, parseCommand } from './access.mjs';
import { DigestCollector } from './digest.mjs';

/** 去重表只保留最近这么多条 QQ 消息（断线重投基本都发生在近处）。 */
const DEDUP_LIMIT = 500;
const STRANGER_REPLY = '这个机器人只接受主人的消息。';
const HELP = '可用命令：\n/where 看当前会话与档位\n/stop 停止当前执行\n/new 开新会话\n/compact 压缩当前上下文';

/**
 * 入站路由：QQ 消息 → LingXi 调用 → 回话。
 *
 * <p>P1 只做私聊：群消息直接不处理（群聊要等 P3，且必须钉死只读意图）。</p>
 */
export class Router {
  constructor({ lingxi, onebot, config, state, log = () => {} }) {
    this.lingxi = lingxi;
    this.onebot = onebot;
    this.config = config;
    this.state = state;
    this.log = log;

    this.db = state.loadBindings();
    this.subscriptions = new Map();
    this.maxSummaryChars = config.delivery.maxChunkChars * 2;
  }

  /** 重启后把已绑定的会话重新挂上事件流。 */
  resume() {
    for (const binding of Object.values(this.db.bindings)) this.#subscribe(binding);
  }

  async handle(event) {
    if (event.messageType !== 'private') return;

    if (!isAllowed(event, this.config.access)) {
      this.log(`拒绝非白名单 QQ ${event.userId}`);
      await this.onebot.sendPrivate(event.userId, STRANGER_REPLY);
      return;
    }
    if (!event.text) return;

    const command = parseCommand(event.text);
    return command ? this.#command(command, event) : this.#chat(event);
  }

  async #chat(event) {
    const key = bindingKey(event.userId);
    const binding = this.db.bindings[key] ?? await this.#bind(key, event.userId);

    const acceptance = await this.lingxi.acceptCommand({
      sessionId: binding.sessionId,
      input: event.text,
      commandId: this.#commandId(event.messageId),
      mode: 'AUTO',
    });

    if (acceptance?.stopped) {
      await this.onebot.sendPrivate(event.userId, '这一轮已被停止，没有落库。');
    } else if (acceptance?.pendingId) {
      await this.onebot.sendPrivate(event.userId, '已排队：前面还有任务在跑。');
    }
  }

  async #command(command, event) {
    switch (command.name) {
      case 'where':
        return this.#where(event);
      case 'stop':
        return this.#stop(event);
      case 'new':
        return this.#newSession(event);
      case 'compact':
        return this.#compact(event);
      default:
        return this.onebot.sendPrivate(event.userId, HELP);
    }
  }

  async #where(event) {
    const binding = this.db.bindings[bindingKey(event.userId)];
    if (!binding) {
      return this.onebot.sendPrivate(event.userId, '还没有绑定会话：发任意一句话就会自动开一条。');
    }
    const [session, config] = await Promise.all([
      this.lingxi.session(binding.sessionId),
      this.lingxi.currentConfig(),
    ]);
    await this.onebot.sendPrivate(
      event.userId,
      `${session.name}（#${session.id}）\n状态 ${session.runStatus ?? 'IDLE'} · 档位 ${config.permissionMode}`,
    );
  }

  async #stop(event) {
    const binding = this.db.bindings[bindingKey(event.userId)];
    if (!binding) {
      return this.onebot.sendPrivate(event.userId, '当前没有绑定会话。');
    }
    await this.lingxi.stop(binding.sessionId);
    await this.onebot.sendPrivate(event.userId, '已请求停止（子会话与待发送队列一起停）。');
  }

  async #newSession(event) {
    const key = bindingKey(event.userId);
    const current = this.db.bindings[key];
    const session = await this.lingxi.createSession(this.config.sessions.defaultWorkspaceId);

    // 草稿位被占着时（这条会话还一条消息都没发），后端会拿回同一条，如实告诉人。
    if (current && String(session.id) === String(current.sessionId)) {
      return this.onebot.sendPrivate(
        event.userId,
        '当前会话还没发过消息，新建会拿回同一条；要清空上下文用 /compact。',
      );
    }

    if (current) {
      const previous = String(current.sessionId);
      this.subscriptions.get(previous)?.close();
      this.subscriptions.delete(previous);
    }
    const binding = { sessionId: String(session.id), userId: event.userId };
    this.db.bindings[key] = binding;
    this.#persist();
    this.#subscribe(binding);
    await this.onebot.sendPrivate(event.userId, `已切到新会话 #${session.id}。`);
  }

  async #compact(event) {
    const binding = this.db.bindings[bindingKey(event.userId)];
    if (!binding) {
      return this.onebot.sendPrivate(event.userId, '当前没有绑定会话。');
    }
    await this.lingxi.compact(binding.sessionId);
    await this.onebot.sendPrivate(event.userId, '已压缩当前会话上下文。');
  }

  async #bind(key, userId) {
    const session = await this.lingxi.createSession(this.config.sessions.defaultWorkspaceId);
    const binding = { sessionId: String(session.id), userId };
    this.db.bindings[key] = binding;
    this.#persist();
    this.#subscribe(binding);
    this.log(`已为 ${key} 绑定会话 ${binding.sessionId}`);
    return binding;
  }

  #subscribe(binding) {
    const sessionId = String(binding.sessionId);
    if (this.subscriptions.has(sessionId)) return;

    const collector = new DigestCollector({ maxChars: this.maxSummaryChars });
    const subscription = this.lingxi.subscribe(sessionId, {
      onEvent: async (event, data) => {
        const output = collector.handle(event, data);
        if (output) await this.onebot.sendPrivate(binding.userId, output.text);
      },
      onClose: (err) => this.log(`会话 ${sessionId} 事件流断开：${err.message}`),
    });
    this.subscriptions.set(sessionId, subscription);
  }

  /** 同一条 QQ 消息重投时必须复用同一个 commandId，否则后端会当成两条指令跑两遍。 */
  #commandId(messageId) {
    const key = String(messageId);
    if (this.db.dedup[key]) return this.db.dedup[key];

    const commandId = randomUUID();
    this.db.dedup[key] = commandId;
    const keys = Object.keys(this.db.dedup);
    for (const stale of keys.slice(0, Math.max(0, keys.length - DEDUP_LIMIT))) {
      delete this.db.dedup[stale];
    }
    this.#persist();
    return commandId;
  }

  #persist() {
    this.state.saveBindings(this.db);
  }
}

function bindingKey(userId) {
  return `qq:${userId}`;
}
