/**
 * turn digest：一轮执行会产生几十上百条事件，逐条发 QQ 必然刷屏、撞限速、招风控。
 *
 * <p>所以中间事件只累计，只有「必须立刻发」的与「终态摘要」会往外吐：
 * 暂停/失败/停止立刻发（否则人干等），完成时发一条摘要。</p>
 */
export class DigestCollector {
  #startedAt = 0;
  #toolCalls = 0;
  #finalText = '';

  constructor({ maxChars = 1200, now = () => Date.now() } = {}) {
    this.maxChars = maxChars;
    this.now = now;
  }

  /** @returns {null | {kind: 'notice' | 'summary', text: string}} */
  handle(event, data) {
    switch (event) {
      case 'EXECUTION_STARTED':
        this.#startedAt = this.now();
        this.#toolCalls = 0;
        this.#finalText = '';
        return null;

      case 'AI_MESSAGE':
        this.#finalText = data?.text ?? this.#finalText;
        return null;

      case 'TOOL_COMPLETED':
        this.#toolCalls += 1;
        return null;

      case 'EXECUTION_SUSPENDED':
        return { kind: 'notice', text: '⏸ 执行已暂停（等待审批 / 选择），请到桌面端处理。' };

      case 'EXECUTION_FAILED':
        return { kind: 'notice', text: `❌ 执行失败：${data?.errMsg ?? '未知错误'}` };

      case 'EXECUTION_CANCELLED':
        return { kind: 'notice', text: '⏹ 已停止。' };

      case 'EXECUTION_COMPLETED':
        return { kind: 'summary', text: this.#summary() };

      default:
        return null;
    }
  }

  #summary() {
    const elapsed = this.#startedAt === 0 ? 0 : Math.max(0, this.now() - this.#startedAt);
    const head = `✅ 完成 · ${formatDuration(elapsed)}`;
    const tools = this.#toolCalls > 0 ? ` · 工具调用 ${this.#toolCalls} 次` : '';
    const lines = [head + tools];
    if (this.#finalText) lines.push('', truncate(this.#finalText, this.maxChars));
    return lines.join('\n');
  }
}

export function formatDuration(ms) {
  const seconds = Math.round(ms / 1000);
  if (seconds < 60) return `${seconds}s`;
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return `${minutes}m${seconds % 60}s`;
  return `${Math.floor(minutes / 60)}h${minutes % 60}m`;
}

export function truncate(text, max) {
  if (text.length <= max) return text;
  return `${text.slice(0, max)}…（内容过长，完整输出请看桌面端）`;
}
