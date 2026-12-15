import { randomUUID } from 'node:crypto';
import { isAllowed, parseCommand } from './access.mjs';
import { DigestCollector } from './digest.mjs';
import { PendingCards, renderCard, describeDecisionError } from './approval.mjs';

/** 去重表只保留最近这么多条 QQ 消息（断线重投基本都发生在近处）。 */
const DEDUP_LIMIT = 500;
/** 决策已作数的业务码：卡片从此不会再生效，编号要摘掉。 */
const SETTLED_CODES = new Set([4091, 4093, 4094]);
const STRANGER_REPLY = '这个机器人只接受主人的消息。';
const GROUP_READ_ONLY = '群聊只读';
const HELP = [
  '可用命令：',
  '/where 看当前会话与档位',
  '/stop 停止当前执行',
  '/new 开新会话',
  '/compact 压缩当前上下文',
  '/ok A1 批准 · /no A1 拒绝 · /ans A1 <选项> 答题',
].join('\n');

/**
 * 入站路由：QQ 消息 → LingXi 调用 → 回话。
 *
 * <p>两种绑定：私聊 `qq:<uin>` 与群聊 `group:<gid>`。群聊**固定按只读意图下发**
 * （`mode=ASK` → 后端强制收口成 READ_ONLY_REVIEW），因为群里的输出全员可见。</p>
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
    this.desks = new Map();
    this.maxSummaryChars = config.delivery.maxChunkChars * 2;
  }

  /** 重启后把已绑定的会话重新挂上事件流。 */
  resume() {
    for (const binding of Object.values(this.db.bindings)) this.#subscribe(binding);
  }

  async handle(event) {
    if (event.messageType === 'private') {
      if (!isAllowed(event, this.config.access)) {
        this.log(`拒绝非白名单 QQ ${event.userId}`);
        await this.onebot.sendPrivate(event.userId, STRANGER_REPLY);
        return;
      }
    } else if (event.messageType === 'group') {
      // 群里一律静默：回一句「你没权限」等于告诉陌生人这个号在跑什么。
      if (!isAllowed(event, this.config.access)) {
        this.log(`忽略群消息：未通过白名单/@ 判定（group=${event.groupId} user=${event.userId}）`);
        return;
      }
    } else {
      return;
    }
    if (!event.text) return;

    const command = parseCommand(event.text);
    return command ? this.#command(command, event) : this.#chat(event);
  }

  async #chat(event) {
    const key = bindingKey(event);
    const binding = this.db.bindings[key] ?? await this.#bind(key, event);

    const acceptance = await this.lingxi.acceptCommand({
      sessionId: binding.sessionId,
      input: event.text,
      commandId: this.#commandId(event.messageId),
      mode: event.messageType === 'group' ? 'ASK' : 'AUTO',
    });

    if (acceptance?.stopped) {
      await this.#reply(event, '这一轮已被停止，没有落库。');
    } else if (acceptance?.pendingId) {
      await this.#reply(event, '已排队：前面还有任务在跑。');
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
      case 'ok':
      case 'no':
      case 'ans':
        return this.#decide(command, event);
      default:
        return this.#reply(event, HELP);
    }
  }

  async #where(event) {
    const binding = this.db.bindings[bindingKey(event)];
    if (!binding) {
      return this.#reply(event, '还没有绑定会话：发任意一句话就会自动开一条。');
    }
    const [session, config] = await Promise.all([
      this.lingxi.session(binding.sessionId),
      this.lingxi.currentConfig(),
    ]);
    const scope = event.messageType === 'group' ? `${GROUP_READ_ONLY} · ` : '';
    await this.#reply(
      event,
      `${session.name}（#${session.id}）\n${scope}状态 ${session.runStatus ?? 'IDLE'} · 档位 ${config.permissionMode}`,
    );
  }

  async #stop(event) {
    const binding = this.db.bindings[bindingKey(event)];
    if (!binding) {
      return this.#reply(event, '当前没有绑定会话。');
    }
    await this.lingxi.stop(binding.sessionId);
    await this.#reply(event, '已请求停止（子会话与待发送队列一起停）。');
  }

  async #newSession(event) {
    const key = bindingKey(event);
    const current = this.db.bindings[key];
    const session = await this.lingxi.createSession(this.config.sessions.defaultWorkspaceId);

    // 草稿位被占着时（这条会话还一条消息都没发），后端会拿回同一条，如实告诉人。
    if (current && String(session.id) === String(current.sessionId)) {
      return this.#reply(event, '当前会话还没发过消息，新建会拿回同一条；要清空上下文用 /compact。');
    }

    if (current) {
      const previous = String(current.sessionId);
      this.subscriptions.get(previous)?.close();
      this.subscriptions.delete(previous);
      this.desks.delete(previous);
    }
    const binding = this.#bindingOf(session, event);
    this.db.bindings[key] = binding;
    this.#persist();
    this.#subscribe(binding);
    await this.#reply(event, `已切到新会话 #${session.id}。`);
  }

  async #compact(event) {
    const binding = this.db.bindings[bindingKey(event)];
    if (!binding) {
      return this.#reply(event, '当前没有绑定会话。');
    }
    await this.lingxi.compact(binding.sessionId);
    await this.#reply(event, '已压缩当前会话上下文。');
  }

  /**
   * /ok、/no、/ans：把 QQ 里的短编号换成一次带 expectedVersion 的决策提交。
   *
   * <p>不带编号只在「恰好一张卡挂着」时才接受 —— 多张卡时默认批最早的那张是最危险的误批。</p>
   */
  async #decide(command, event) {
    const binding = this.db.bindings[bindingKey(event)];
    if (!binding) {
      return this.#reply(event, '当前没有绑定会话。');
    }

    const action = command.name === 'ok' ? 'APPROVE' : command.name === 'no' ? 'REJECT' : 'ANSWER';
    const [rawId, ...restParts] = command.rest.split(/\s+/).filter(Boolean);
    const desk = this.#deskFor(binding.sessionId);

    let entry = rawId ? desk.resolve(rawId) : null;
    if (rawId && !entry) {
      return this.#reply(event, `没有编号 ${rawId.toUpperCase()} 的待审批卡片。`);
    }
    if (!entry) {
      if (desk.size() === 0) {
        return this.#reply(event, '现在没有待审批的卡片。');
      }
      if (desk.size() > 1) {
        return this.#reply(event, `现在有 ${desk.size()} 张待审批卡片，请指明编号：${desk.shortIds().join(' / ')}`);
      }
      entry = desk.single();
    }

    if (!entry.allowedActions.includes(action)) {
      return this.#reply(event, mismatchHint(entry));
    }

    let text;
    if (action === 'ANSWER') {
      const raw = restParts.join(' ');
      if (!raw) {
        return this.#reply(event, `用法：/ans ${entry.shortId} <选项或编号>`);
      }
      text = resolveAnswer(entry.options, raw);
    }

    try {
      await this.lingxi.decide({
        conversationId: entry.conversationId,
        toolCallId: entry.toolCallId,
        commandId: randomUUID(),
        expectedVersion: entry.version,
        action,
        text,
      });
    } catch (err) {
      const friendly = describeDecisionError(err.code);
      await this.#reply(event, friendly ?? `提交失败：${err.message}`);
      // 版本冲突：重新同步一次，把卡片版本对齐后再让人重发。
      if (err.code === 4090) await this.#syncPending(binding);
      // 已有结论 / 执行已结束 / 决策已保存但恢复失败：这张卡都不会再被采纳，摘牌。
      else if (SETTLED_CODES.has(err.code)) desk.retire(entry.toolCallId);
      return;
    }

    desk.retire(entry.toolCallId);
    const done = action === 'APPROVE' ? '已批准' : action === 'REJECT' ? '已拒绝' : '已选择';
    await this.#reply(event, `${done} ${entry.shortId}。`);
  }

  /** 把会话里全部未决卡片拉下来，新卡片公告到 QQ，已公告过的只刷新版本。 */
  async #syncPending(binding) {
    const bootstrap = await this.lingxi.bootstrap(binding.sessionId);
    const desk = this.#deskFor(binding.sessionId);
    const pending = (bootstrap?.toolCalls ?? []).filter((card) => card.pending === true);

    // 先对账：桌面端批过的、轮次已结束的卡都不在未决清单里，得立刻摘牌。
    desk.reconcile(pending.map((card) => card.id));

    let announced = 0;
    for (const card of pending) {
      const entry = desk.register(card);
      if (!entry) continue;
      await this.#send(binding, renderCard(card, entry.shortId));
      announced += 1;
    }
    return announced;
  }

  async #bind(key, event) {
    const session = await this.lingxi.createSession(this.config.sessions.defaultWorkspaceId);
    const binding = this.#bindingOf(session, event);
    this.db.bindings[key] = binding;
    this.#persist();
    this.#subscribe(binding);
    this.log(`已为 ${key} 绑定会话 ${binding.sessionId}`);
    return binding;
  }

  #bindingOf(session, event) {
    return {
      sessionId: String(session.id),
      userId: event.userId,
      groupId: event.messageType === 'group' ? event.groupId : null,
    };
  }

  #subscribe(binding) {
    const sessionId = String(binding.sessionId);
    if (this.subscriptions.has(sessionId)) return;

    const collector = new DigestCollector({ maxChars: this.maxSummaryChars });
    const subscription = this.lingxi.subscribe(sessionId, {
      onEvent: async (event, data) => {
        // READY = 刚（重新）挂上事件流：此刻拉一次未决卡片，补齐断线期间错过的东西。
        if (event === 'READY') return this.#syncPending(binding);

        if (event === 'EXECUTION_SUSPENDED') {
          const announced = await this.#syncPending(binding);
          if (announced === 0 && this.#deskFor(sessionId).size() === 0) {
            await this.#send(binding, '⏸ 执行已暂停，但没拿到待审批卡片；请到桌面端查看。');
          }
          return;
        }

        const output = collector.handle(event, data);
        if (output) await this.#send(binding, output.text);
      },
      onClose: (err) => this.log(`会话 ${sessionId} 事件流异常：${err.message}`),
    });
    this.subscriptions.set(sessionId, subscription);
  }

  #deskFor(sessionId) {
    const key = String(sessionId);
    if (!this.desks.has(key)) this.desks.set(key, new PendingCards());
    return this.desks.get(key);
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

  /** 回到消息来的那个会话：私聊回私聊，群聊回群。 */
  #reply(event, text) {
    return event.messageType === 'group'
      ? this.onebot.sendGroup(event.groupId, text)
      : this.onebot.sendPrivate(event.userId, text);
  }

  /** 按绑定的归属发（摘要、卡片、暂停提示这类不是对某条消息的即时回复）。 */
  #send(binding, text) {
    return binding.groupId != null
      ? this.onebot.sendGroup(binding.groupId, text)
      : this.onebot.sendPrivate(binding.userId, text);
  }
}

function bindingKey(event) {
  return event.messageType === 'group' ? `group:${event.groupId}` : `qq:${event.userId}`;
}

function mismatchHint(entry) {
  if (entry.allowedActions.includes('ANSWER')) {
    return `这张是选择题，请用 /ans ${entry.shortId} <选项>`;
  }
  return `这张卡不支持这个动作，可用：${entry.allowedActions.join(' / ')}`;
}

/** 选项编号（1 起）换成选项原文；不是编号就按原文提交。 */
function resolveAnswer(options, raw) {
  const index = Number(raw);
  if (Number.isInteger(index) && index >= 1 && index <= options.length) return options[index - 1];
  return raw;
}
