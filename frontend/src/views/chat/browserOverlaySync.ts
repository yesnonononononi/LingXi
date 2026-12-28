/**
 * 内置浏览器悬浮互动卡的纯选卡、文案装配与动作派发辅助模块。
 *
 * <p>单一职责：把聊天区同一份权威未决 PROMISE 卡片投影成浏览器内可拖动悬浮卡载荷，
 * 并在用户于悬浮卡点击完成/提交/批准后，回流到现有 {@code decideToolCall / answerChoices}
 * 唯一提交入口，保证左右两侧天然双向同步、绝不维护第二套状态机。</p>
 */
import type {PromptCardEntry} from '../../utils/promptCardGroups';
import {groupChoiceQuestions, isPendingCardEntry} from '../../utils/promptCardGroups';
import {canDecideCard} from '../../utils/toolCallCard';
import type {ChoiceAnswersHandler, ToolDecisionHandler} from '../../types/toolDecision';
import type {
  ProjectPageHudActionPayload,
  ProjectPageHudOverlayPayload,
  ProjectPageTab,
} from '../../types/projectPagePreview';

export interface BrowserWaitUserTextOptions {
  approved: boolean;
  note?: string;
  tabId?: string;
  url?: string;
  title?: string;
}

/** 恢复文本里页面地址的长度上限，与 Rust 侧 `RESULT_URL_MAX_CHARS` 同一口径。 */
const DECISION_URL_MAX_CHARS = 200;

/** 长链接（带 JWT 的验证地址）一次就几 KB，不截断就等于把它接回上下文。 */
function clipDecisionUrl(raw: string): string {
  return raw.length > DECISION_URL_MAX_CHARS ? `${raw.slice(0, DECISION_URL_MAX_CHARS)}...` : raw;
}

/** 构造 `BROWSER_WAIT_USER` 恢复执行时回传给 Agent 的结构化可读正文（含备注、tabId 与最新页面地址/标题）。 */
export function formatBrowserWaitUserDecisionText(opts: BrowserWaitUserTextOptions): string {
  const note = (opts.note ?? '').trim();
  const tabId = (opts.tabId ?? '').trim();
  const url = clipDecisionUrl((opts.url ?? '').trim());
  const title = (opts.title ?? '').trim();
  const parts: string[] = [];

  if (opts.approved) {
    parts.push('用户已完成浏览器页面操作。');
    if (note) parts.push(`补充说明：${note}`);
  } else {
    parts.push(note ? `用户暂不继续：${note}` : '用户暂不继续当前浏览器步骤。');
  }

  if (url && url !== 'about:blank') {
    const pageDesc = title ? `${title} (${url})` : url;
    parts.push(`当前页面：${pageDesc}`);
  }
  if (tabId) {
    parts.push(`当前标签页：${tabId}`);
  }
  return parts.join('\n');
}

export interface SelectBrowserOverlayInput {
  entries: readonly PromptCardEntry[];
  sessionId?: string | number;
  browserSessionActive: boolean;
}

/**
 * 从当前待决 PROMISE 卡片中选出需要镜像到内置浏览器悬浮层的唯一主卡。
 *
 * <p>优先级：{@code BROWSER_WAIT_USER} > {@code BROWSER} > 浏览器操控期间的 {@code CHOICE}。</p>
 */
export function selectBrowserOverlayPayload(
  input: SelectBrowserOverlayInput,
): ProjectPageHudOverlayPayload | null {
  const pending = input.entries.filter(isPendingCardEntry);
  if (pending.length === 0) return null;

  const fallbackConvId = input.sessionId != null && input.sessionId !== '' ? String(input.sessionId) : '';

  const waitUser = pending.find((e) => e.card.kind === 'BROWSER_WAIT_USER');
  if (waitUser) {
    return {
      kind: 'BROWSER_WAIT_USER',
      toolCallId: waitUser.card.toolCallId,
      conversationId: waitUser.card.conversationId || fallbackConvId,
      version: waitUser.card.version ?? null,
      title: waitUser.card.content || waitUser.card.title || '请完成当前页面操作',
      canApprove: canDecideCard(waitUser.card, 'APPROVE'),
      canReject: canDecideCard(waitUser.card, 'REJECT'),
    };
  }

  const approval = pending.find((e) => e.card.kind === 'BROWSER');
  if (approval) {
    return {
      kind: 'BROWSER',
      toolCallId: approval.card.toolCallId,
      conversationId: approval.card.conversationId || fallbackConvId,
      version: approval.card.version ?? null,
      title: approval.card.content || approval.card.title || '浏览器敏感操作',
      target: approval.card.target || undefined,
      canApprove: canDecideCard(approval.card, 'APPROVE'),
      canReject: canDecideCard(approval.card, 'REJECT'),
    };
  }

  if (!input.browserSessionActive) return null;

  const choiceEntries = pending.filter((e) => e.card.kind === 'CHOICE');
  if (choiceEntries.length === 0) return null;

  const grouped = groupChoiceQuestions(choiceEntries);
  const firstGroup = grouped[0];
  const groupItems = firstGroup?.choices?.length ? firstGroup.choices : [firstGroup];
  const conversationId = groupItems[0]?.card.conversationId || fallbackConvId;
  const responseId = firstGroup?.responseId;

  return {
    kind: 'CHOICE',
    conversationId,
    responseId,
    batch: groupItems.length > 1 && Boolean(responseId),
    questions: groupItems.map((item) => ({
      toolCallId: item.card.toolCallId,
      version: item.card.version ?? null,
      question: item.card.content || item.card.title || '请选择',
      options: item.card.options ?? [],
      canAnswer: canDecideCard(item.card, 'ANSWER'),
    })),
  };
}

export interface BrowserHudActionHandlers {
  decideToolCall: ToolDecisionHandler;
  answerChoices: ChoiceAnswersHandler;
  getActiveTab: () => ProjectPageTab | undefined;
}

function generateCommandId(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return `hud-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

/** 将悬浮卡通过 CDP 隔离世界绑定回传的用户动作分发给既有决策通道。 */
export async function dispatchBrowserHudAction(
  payload: ProjectPageHudActionPayload,
  handlers: BrowserHudActionHandlers,
): Promise<void> {
  if (!payload || typeof payload !== 'object') return;
  const tab = handlers.getActiveTab();

  if (payload.kind === 'BROWSER_WAIT_USER') {
    if (!payload.conversationId || !payload.toolCallId) return;
    const text = formatBrowserWaitUserDecisionText({
      approved: payload.action === 'APPROVE',
      note: payload.text,
      tabId: tab?.id,
      url: tab?.url,
      title: tab?.title,
    });
    await handlers.decideToolCall({
      conversationId: String(payload.conversationId),
      toolCallId: String(payload.toolCallId),
      action: payload.action,
      text,
      expectedVersion: payload.version ?? null,
    });
    return;
  }

  if (payload.kind === 'CHOICE') {
    if (!payload.conversationId || !payload.toolCallId || !payload.text?.trim()) return;
    await handlers.decideToolCall({
      conversationId: String(payload.conversationId),
      toolCallId: String(payload.toolCallId),
      action: 'ANSWER',
      text: payload.text.trim(),
      expectedVersion: payload.version ?? null,
    });
    return;
  }

  if (payload.kind === 'CHOICE_BATCH') {
    if (!payload.conversationId || !payload.responseId || !Array.isArray(payload.answers) || payload.answers.length === 0) {
      return;
    }
    await handlers.answerChoices({
      conversationId: String(payload.conversationId),
      responseId: String(payload.responseId),
      commandId: generateCommandId(),
      answers: payload.answers.map((a) => ({
        toolCallId: String(a.toolCallId),
        expectedVersion: a.expectedVersion ?? 0,
        text: String(a.text ?? '').trim(),
      })),
    });
    return;
  }

  if (payload.kind === 'BROWSER') {
    if (!payload.conversationId || !payload.toolCallId) return;
    await handlers.decideToolCall({
      conversationId: String(payload.conversationId),
      toolCallId: String(payload.toolCallId),
      action: payload.action,
      expectedVersion: payload.version ?? null,
    });
  }
}
