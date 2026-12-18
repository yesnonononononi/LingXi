const MAX_FIELD_CHARS = 300;
const SHORT_ID_LIMIT = 50;

/**
 * 待审批卡片的编号台：把后端的长 toolCallId 换成 QQ 里好敲的 A1 / A2，
 * 同时记住每张卡的 version —— 决策必须带 expectedVersion，带错后端回 4090。
 */
export class PendingCards {
  #byToolCall = new Map();
  #byShortId = new Map();
  #next = 1;

  /**
   * 登记一张待审批卡片。
   *
   * <p>同一个 toolCallId 再次登记只刷新 version 并返回 null（不重复公告）——
   * 版本冲突（4090）后重新同步时，正好靠这一步把版本对齐。</p>
   */
  register(card) {
    const existing = this.#byToolCall.get(card.id);
    if (existing) {
      existing.version = card.version;
      return null;
    }

    const content = card.content ?? {};
    const shortId = `A${this.#next++}`;
    const entry = {
      shortId,
      toolCallId: card.id,
      conversationId: card.conversationId,
      version: card.version,
      kind: content.kind ?? null,
      options: Array.isArray(content.options) ? content.options : [],
      allowedActions: card.allowedActions ?? [],
    };
    this.#byToolCall.set(card.id, entry);
    this.#byShortId.set(shortId, entry);
    this.#prune();
    return entry;
  }

  resolve(shortId) {
    return this.#byShortId.get(String(shortId).toUpperCase()) ?? null;
  }

  /**
   * 摘牌：这张卡已经不可能再被采纳（本端提交成功、或后端说它已决/已结束）。
   *
   * <p>不摘牌的后果不是「显示难看」——死卡会一直占着编号台，让 {@code size()} 虚高，
   * 「只剩一张待批时裸 /ok 可以直接批」那条路就永远走不通了。</p>
   */
  retire(toolCallId) {
    const entry = this.#byToolCall.get(toolCallId);
    if (!entry) return;
    this.#byToolCall.delete(toolCallId);
    this.#byShortId.delete(entry.shortId);
  }

  /**
   * 用最新一次同步到的未决清单对账：不在清单里的卡一律摘牌。
   *
   * <p>桌面端把卡点掉、或者那条执行已经跑完时，本端收不到任何回调，
   * 只能靠对账把死卡清出去 —— 后端 bootstrap 的 {@code toolCalls} 只含未决卡。</p>
   */
  reconcile(pendingToolCallIds) {
    const alive = new Set(pendingToolCallIds);
    for (const toolCallId of [...this.#byToolCall.keys()]) {
      if (!alive.has(toolCallId)) this.retire(toolCallId);
    }
  }

  size() {
    return this.#byShortId.size;
  }

  shortIds() {
    return [...this.#byShortId.keys()];
  }

  single() {
    return this.size() === 1 ? this.#byShortId.values().next().value : null;
  }

  #prune() {
    while (this.#byShortId.size > SHORT_ID_LIMIT) {
      const oldest = this.#byShortId.keys().next().value;
      const entry = this.#byShortId.get(oldest);
      this.#byShortId.delete(oldest);
      this.#byToolCall.delete(entry.toolCallId);
    }
  }
}

/** 把一张 ToolCallVO 渲染成 QQ 里能看懂、能照着回的卡片。 */
export function renderCard(card, shortId) {
  const content = card.content ?? {};

  if (content.kind === 'CHOICE') {
    const lines = [`❓ 选择 ${shortId}`, clip(content.question)];
    (content.options ?? []).forEach((option, index) => {
      lines.push(`${index + 1}. ${clip(option)}`);
    });
    lines.push(`回复 /ans ${shortId} <选项或编号>`);
    return lines.join('\n');
  }

  const headline = {
    COMMAND: `⚠️ 待审批 ${shortId} · 执行命令`,
    FILE_WRITE: `⚠️ 待审批 ${shortId} · 写文件`,
    PLAN: `⚠️ 待审批 ${shortId} · 计划`,
  }[content.kind] ?? `⚠️ 待审批 ${shortId} · ${card.toolName ?? '工具调用'}`;

  const lines = [headline];
  if (content.kind === 'COMMAND') lines.push(clip(content.command));
  else if (content.kind === 'FILE_WRITE') lines.push(clip(content.path));
  else if (content.kind === 'PLAN') {
    if (content.title) lines.push(clip(content.title));
    if (content.text) lines.push(clip(content.text));
  } else if (card.title) lines.push(clip(card.title));
  if (content.intention) lines.push(`（意图：${clip(content.intention)}）`);

  lines.push(`回复 /ok ${shortId} 批准，/no ${shortId} 拒绝`);
  return lines.join('\n');
}

const DECISION_ERRORS = {
  4090: '这张卡已被别处更新，我已同步最新状态，请再发一次。',
  4091: '这张卡已经有结论了，不用再批。',
  4092: '执行还没停稳，稍等一秒再发一次。',
  4093: '这条执行已经结束，这次决策不会生效。',
  4094: '决策已保存，但恢复执行失败；请到桌面端重试恢复。',
  4095: '同一条决策命令对应了不同内容，请重发一次。',
};

/** 决策业务码（HTTP 200 + code 4090~4095）翻译成人话；不是这几码返回 null。 */
export function describeDecisionError(code) {
  return DECISION_ERRORS[code] ?? null;
}

function clip(text) {
  const value = String(text ?? '');
  return value.length <= MAX_FIELD_CHARS ? value : `${value.slice(0, MAX_FIELD_CHARS)}…`;
}
