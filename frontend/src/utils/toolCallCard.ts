import type {ChatMessage, ChatSession, PlanDecisionItem, PromptCardData, ToolCallVO} from '../types/chat';
import type {PlanPreviewTab} from '../types/previewPanel';
import {asObject, toText} from './json';
import {AgentToolName} from './toolNames';
import {t} from '../i18n';

/**
 * {@link ToolCallVO} → {@link PromptCardData} 的唯一映射点（历史与实时共用）。
 *
 * <p>卡片形态只认 {@code content.kind}（后端唯一判别依据），{@code tool_name} 仅用于展示。
 * {@code kind} 缺失 / 非法（含 {@code EXECUTE}）一律降级为 {@code UNAVAILABLE}，
 * **绝不**回落成 {@code COMMAND} —— 否则语义未知的卡片会被渲染成带「批准并执行」按钮的命令审批卡。</p>
 */

/** 后端可识别的卡片形态（{@code content.kind} 的合法取值）。 */
const KNOWN_CARD_KINDS = ['PLAN', 'CHOICE', 'COMMAND', 'FILE_WRITE', 'BROWSER', 'BROWSER_WAIT_USER'] as const;

type CardKind = PromptCardData['kind'];

/**
 * 解析卡片形态：仅接受后端 `ToolCallKind` 中的人工/委派形态；
 * 其余（缺失、`EXECUTE`、乱值）统一返回 `UNAVAILABLE`。
 */
export function resolveCardKind(content: unknown): CardKind {
  const node = asObject(content);
  const raw = node && node.kind != null ? String(node.kind).trim().toUpperCase() : '';
  return (KNOWN_CARD_KINDS as readonly string[]).includes(raw) ? (raw as CardKind) : 'UNAVAILABLE';
}

/**
 * 工具名是否可能承载互动卡片（后端 PROMISE 形态：计划 / 提问 / 命令审批 / 文件改动审批）。
 *
 * <p>**不包含** {@code call_sub_agent}：异步委派下该工具**不再产生 PROMISE 槽位**
 * （{@code AsyncDelegationResultRenderer} 返回受理即完成的普通 {@code success}）。
 * 若保留该判断，前端会为一个**永远不会存在**的卡片触发 {@code requestPromptCard}，
 * 进而按 {@code CARD_RETRY_MAX} 做 5 次 × 400ms 的无效重试与请求。
 * 去掉后 {@code call_sub_agent} 的工具块照常渲染（它走工具轨迹，不走卡片）。</p>
 *
 * <p>写类工具要在这里列出：越过工作区边界时后端会为它们挂起并产出 {@code FILE_WRITE} 卡片，
 * 漏一个就等于「后端卡住了，前端看不见，用户永远批不了」。</p>
 */
/**
 * 内置浏览器 MCP 的工具名前缀（与后端 `McpToolNaming.buildPrefix('lingxi-browser')` 同源）。
 *
 * <p>内置浏览器工具只通过网关调用，模型看到的真实工具名带着它：`mcp_lingxi-browser_browser_fill`。
 * 审批卡挂在这三个可能被「敏感操作前确认」拦下的动作上。</p>
 */
const BUILTIN_BROWSER_TOOL_PREFIX = 'mcp_lingxi-browser_';
/** 只有这三个浏览器动作会挂起成 `BROWSER` 审批卡；其余浏览器工具永远不会产生卡片。 */
const BROWSER_APPROVAL_TOOLS = ['browser_fill', 'browser_evaluate', 'browser_batch'] as const;
/** 显式人工等待工具：始终产生 `BROWSER_WAIT_USER` PROMISE 卡片。 */
const BROWSER_WAIT_USER_TOOL = `${BUILTIN_BROWSER_TOOL_PREFIX}browser_wait_user`;

export function isCardToolName(toolName?: string | null): boolean {
  return isIntrinsicCardToolName(toolName)
    || toolName === AgentToolName.ExecuteCommand
    || toolName === AgentToolName.WriteFile
    || toolName === AgentToolName.EditFile
    || toolName === AgentToolName.DeleteFile
    || isBrowserApprovalTool(toolName);
}

/** 内置浏览器里可能被挂起成审批卡的工具名（导航 / 截图等不产生卡片，列进来只会做无效拉卡）。 */
function isBrowserApprovalTool(toolName?: string | null): boolean {
  if (typeof toolName !== 'string' || !toolName.startsWith(BUILTIN_BROWSER_TOOL_PREFIX)) return false;
  const shortName = toolName.slice(BUILTIN_BROWSER_TOOL_PREFIX.length);
  return (BROWSER_APPROVAL_TOOLS as readonly string[]).includes(shortName);
}

/**
 * 必定产生 PROMISE 卡片的互动工具（计划 / 提问）。
 *
 * <p>命令执行与文件写类工具仅在策略拦截时才转为 PROMISE，由 {@code TOOL_COMPLETED(PROMISED)}
 * 或挂起/块快照的 {@code pending} 状态触发拉卡，不在 {@code TOOL_CALL} 阶段盲目轮询。</p>
 */
export function isIntrinsicCardToolName(toolName?: string | null): boolean {
  return toolName === AgentToolName.CreatePlan
    || toolName === AgentToolName.RequireChoice
    || toolName === BROWSER_WAIT_USER_TOOL;
}

/**
 * ★ 唯一可审批判定：`type==='PROMISE' && status==='pending'`（后端权威）。
 * 禁止用 `status` 单字段或 `pending` 布尔自行推断。
 */
export function isApprovableCard(card: ToolCallVO): boolean {
  return card.type === 'PROMISE' && card.status === 'pending';
}

/**
 * 卡片决策动作（与后端 `allowedActions` 元素同集合）。
 */
export type CardDecisionAction = 'APPROVE' | 'REJECT' | 'ANSWER';

/**
 * 卡片操作按钮是否可用：**必须叠加权威 `pending`**（= {@link isApprovableCard}），
 * 再要求后端动作集合含目标动作。只判 `allowedActions` 会被「已决但残留动作」的脏数据骗过，
 * 在已决卡上渲染出可点按钮（A3 纵深防御）。四类卡片的按钮门控统一走此判定。
 */
export function canDecideCard(card: PromptCardData, action: CardDecisionAction): boolean {
  return card.pending === true && card.allowedActions?.includes(action) === true;
}

/** 生命周期状态映射：后端 `preparing/pending/in_progress/completed` → 卡片状态；未知归 `preparing`。 */
function resolveCardStatus(status?: string): PromptCardData['status'] {
  switch ((status ?? '').trim().toLowerCase()) {
    case 'pending':
      return 'pending';
    case 'in_progress':
      return 'in_progress';
    case 'completed':
      return 'completed';
    default:
      return 'preparing';
  }
}

/** 按形态取卡片正文（PLAN 计划书 / CHOICE 问题 / COMMAND 命令 / FILE_WRITE 目标路径 / BROWSER 敏感动作）。 */
function resolveCardContent(kind: CardKind, content: Record<string, any> | null): string {
  if (!content) return '';
  switch (kind) {
    case 'PLAN':
      return content.text != null ? toText(content.text) : '';
    case 'CHOICE':
      return content.question != null ? toText(content.question) : '';
    case 'COMMAND':
      return content.command != null ? toText(content.command) : '';
    case 'FILE_WRITE':
      return content.path != null ? toText(content.path) : '';
    case 'BROWSER':
      return content.action != null ? toText(content.action) : '';
    case 'BROWSER_WAIT_USER':
      return content.instruction != null ? toText(content.instruction) : '';
    default:
      return '';
  }
}

/** CHOICE 候选答案：仅接受字符串数组，逐项去空；非数组返回 undefined。 */
function resolveOptions(content: Record<string, any> | null): string[] | undefined {
  if (!content || !Array.isArray(content.options)) return undefined;
  return content.options.map((item: unknown) => String(item ?? '').trim()).filter(Boolean);
}

/** PLAN 待拍板项：逐项校验 id/question 非空，options 转为字符串数组。 */
function resolvePlanDecisions(content: Record<string, any> | null): PlanDecisionItem[] | undefined {
  if (!content || !Array.isArray(content.decisions)) return undefined;
  const items: PlanDecisionItem[] = [];
  for (const raw of content.decisions) {
    const entry = asObject(raw);
    if (!entry) continue;
    const id = entry.id != null ? toText(entry.id).trim() : '';
    const question = entry.question != null ? toText(entry.question).trim() : '';
    if (!id || !question) continue;
    const options = Array.isArray(entry.options)
      ? entry.options.map((opt: unknown) => String(opt ?? '').trim()).filter(Boolean)
      : [];
    items.push({ id, question, options });
  }
  return items.length > 0 ? items : undefined;
}

/** PLAN 已拍板答案：仅接受纯对象并转为非空字符串映射，其余忽略。 */
function resolveDecisionAnswers(rawOutput: Record<string, any> | null): Record<string, string> | undefined {
  const source = rawOutput ? asObject(rawOutput.decisionAnswers) : null;
  if (!source) return undefined;
  const answers: Record<string, string> = {};
  for (const [rawKey, rawValue] of Object.entries(source)) {
    const key = rawKey.trim();
    if (!key || rawValue == null) continue;
    const value = toText(rawValue).trim();
    if (value) answers[key] = value;
  }
  return Object.keys(answers).length > 0 ? answers : undefined;
}

/** 把权威 {@link ToolCallVO} 映射为卡片展示数据。 */
export function toPromptCardData(card: ToolCallVO): PromptCardData {
  const content = asObject(card.content);
  const rawOutput = asObject(card.rawOutput);
  const kind = resolveCardKind(card.content);

  const planTitle = content && content.title != null ? toText(content.title) : '';
  const planSummary = kind === 'PLAN' && content && content.summary != null ? toText(content.summary).trim() : '';
  const title = planTitle || card.title || '';

  const exitCodeRaw = rawOutput ? rawOutput.exitCode : undefined;
  const exitCode = typeof exitCodeRaw === 'number' ? exitCodeRaw : undefined;

  return {
    kind,
    toolCallId: card.id != null ? String(card.id) : '',
    conversationId: card.conversationId != null ? String(card.conversationId) : undefined,
    title,
    content: resolveCardContent(kind, content),
    summary: planSummary || undefined,
    decisions: kind === 'PLAN' ? resolvePlanDecisions(content) : undefined,
    decisionAnswers: kind === 'PLAN' ? resolveDecisionAnswers(rawOutput) : undefined,
    options: kind === 'CHOICE' ? resolveOptions(content) : undefined,
    workDir: content && content.workDir != null ? toText(content.workDir) : undefined,
    shell: content && content.shell != null ? toText(content.shell) : undefined,
    command: content && content.command != null ? toText(content.command) : undefined,
    path: content && content.path != null ? toText(content.path) : undefined,
    target: content && content.target != null ? toText(content.target) : undefined,
    intention: content && content.intention != null ? toText(content.intention) : undefined,
    status: resolveCardStatus(card.status),
    version: card.version != null ? String(card.version) : undefined,
    allowedActions: card.allowedActions,
    unavailableReason: card.unavailableReason,
    pending: isApprovableCard(card),
    outcome: rawOutput && rawOutput.outcome != null ? String(rawOutput.outcome) : undefined,
    answer: rawOutput && rawOutput.answer != null ? toText(rawOutput.answer) : undefined,
    stdout: rawOutput && rawOutput.stdout != null ? toText(rawOutput.stdout) : undefined,
    exitCode,
    unavailable: kind === 'UNAVAILABLE'
  };
}

/**
 * ★ 把权威卡片 VO 写入气泡的 `promptCards`（按 id 覆盖 / 追加）—— 历史与实时的**唯一落点**。
 *
 * <p>为什么必须收敛成一处：历史路径（`utils/session.ts` 的聚合器，卡片随原始行重建）与
 * 实时路径（`views/chat/turnStreamReducer.ts` 的 {@code resolvePromptCard}，异步拉权威 VO）
 * 原本各写了一份「按 id 覆盖否则 push」的逻辑。两份实现的差异是**静默**的 ——
 * 只有「历史刷新后卡片状态和实时不一致」这种事后才发现的现象，没有任何编译期或测试期的提示。
 * 历史上已经因为这种漂移出过问题（`toolCallCard.ts` 是后来才补的第三处映射点）。</p>
 *
 * <p>幂等语义（两条路径都依赖）：同 id 覆盖而非追加，保证「重试拉取」「对账重放」
 * 不会在同一气泡里堆出多张同 id 卡片。</p>
 *
 * @param bubble 目标气泡（就地修改其 promptCards）
 * @param card   权威 ToolCallVO
 * @returns 是否发生写入（`card.type !== 'PROMISE'` 时不写入，调用方可据此判断）
 */
export function upsertPromptCard(
  bubble: { promptCards?: ToolCallVO[] },
  card: ToolCallVO | null | undefined
): boolean {
  // 只有 PROMISE 才是人工在环卡片；其余形态（含 EXECUTE）不入 promptCards
  if (!card || card.type !== 'PROMISE') return false;
  if (!bubble.promptCards) bubble.promptCards = [];
  const idx = bubble.promptCards.findIndex(c => String(c.id) === String(card.id));
  if (idx >= 0) {
    bubble.promptCards[idx] = card;
  } else {
    bubble.promptCards.push(card);
  }
  return true;
}

/** 只给块视图已确认的工具调用补齐权威卡片，不从原始消息重建气泡或审批内容。 */
export function attachPromptCards(messages: ChatMessage[], cards: readonly ToolCallVO[]): void {
  const owners = new Map<string, ChatMessage>();
  for (const message of messages) {
    if (message.role !== 'assistant') continue;
    for (const tool of message.toolCalls ?? []) owners.set(String(tool.id), message);
  }
  for (const card of cards) {
    const owner = owners.get(String(card.id));
    if (owner) upsertPromptCard(owner, card);
  }
}

/** 卡片类型标签 key（已决卡片折叠摘要用）。 */
const CARD_KIND_LABEL_KEY: Record<CardKind, string> = {
  PLAN: 'card.kind.plan',
  CHOICE: 'card.kind.choice',
  COMMAND: 'card.kind.command',
  FILE_WRITE: 'card.kind.fileWrite',
  BROWSER: 'card.kind.browser',
  BROWSER_WAIT_USER: 'card.kind.browserWaitUser',
  UNAVAILABLE: 'card.kind.unavailable'
};

/** 结论标签 key（已决卡片折叠摘要用）。 */
const CARD_OUTCOME_LABEL_KEY: Record<string, string> = {
  APPROVED: 'card.outcome.approved',
  REJECTED: 'card.outcome.rejected',
  ANSWERED: 'card.outcome.answered',
  CANCELLED: 'card.outcome.cancelled',
  SUCCEEDED: 'card.outcome.succeeded',
  FAILED: 'card.outcome.failed',
  TIMED_OUT: 'card.outcome.timedOut'
};

/**
 * 卡片阶段标签 key（无结论时摘要尾巴）。
 *
 * <p>与卡内状态文案同口径。**禁止用「缺 outcome」推断已结束**：后端 PREPARING 时
 * {@code pending=true}（未终结），前端就绪位为 false → 卡片走折叠摘要，若据此标「已结束」，
 * 就会出现外层「已结束」、展开后卡内「准备中」的自相矛盾。</p>
 */
const CARD_STATUS_LABEL_KEY: Record<PromptCardData['status'], string> = {
  preparing: 'card.status.preparing',
  pending: 'card.status.pending',
  in_progress: 'card.status.inProgress',
  completed: 'card.status.completed'
};

/** 分组列表与卡片摘要共用状态口径，缺少结论时保留真实生命周期。 */
export function resolveCardStatusLabel(card: PromptCardData): string {
  return card.outcome
    ? t(CARD_OUTCOME_LABEL_KEY[card.outcome] ?? '')
      || card.outcome
    : t(CARD_STATUS_LABEL_KEY[card.status]);
}

/**
 * 审批卡的单行摘要（分组列表头部 / 悬停提示）：命令取意图或命令、文件改动取路径、
 * 浏览器操作取动作并附带目标；都没有时回落到卡片标题。
 */
export function resolveApprovalHeadline(card: PromptCardData): string {
  if (card.kind === 'BROWSER') {
    const action = card.content || '';
    return card.target ? `${action}：${card.target}` : action;
  }
  if (card.kind === 'BROWSER_WAIT_USER') {
    return card.content || card.title || '';
  }
  return card.intention || card.command || card.path || card.title || '';
}

/** 卡片单行摘要文案：有结论按结论，无结论按生命周期阶段。 */
export function buildCardSummary(card: PromptCardData): string {
  const kind = t(CARD_KIND_LABEL_KEY[card.kind]);
  const tail = resolveCardStatusLabel(card);
  const title = card.title || (card.kind === 'CHOICE' ? card.content : '');
  return title
    ? t('card.summaryWithTitle', { kind, title, tail })
    : t('card.summaryPlain', { kind, tail });
}

/**
 * 按 {@code toolCallId} 从会话列表中读取最新的权威计划卡片，避免预览 Tab 持有过期快照。
 * 找不到匹配卡片时回退原 Tab。
 */
export function resolveLivePlanTab(
  tab: PlanPreviewTab,
  sessions: readonly ChatSession[]
): PlanPreviewTab {
  const targetId = tab.promptCard.toolCallId;
  if (!targetId) return tab;
  for (const session of sessions) {
    for (const target of [session, ...(session.subSessions || [])]) {
      for (const message of target.messages || []) {
        const matched = message.promptCards?.find(card => String(card.id) === targetId);
        if (matched) {
          const liveCard = toPromptCardData(matched);
          return {
            ...tab,
            title: liveCard.title || tab.title,
            promptCard: liveCard
          };
        }
      }
    }
  }
  return tab;
}
