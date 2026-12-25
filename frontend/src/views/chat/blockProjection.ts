/** 历史与块事件只转换输入，展示统一由轮次状态生成。 */

import type {BlockStatus, ToolBlock, TurnViewVO} from '../../types/block';
import {parseVersion} from '../../types/block';
import type {ChatMessage, MessageAttachment, ToolCallTrace} from '../../types/chat';
import {cloneInputSchemas} from '../../types/chatInputSchema';
import {resolveToolCategory, TOOL_CATEGORY} from '../../utils/toolMeta';
import {toObject} from '../../utils/json';
import {parseToolDiff} from '../../utils/toolDiff';
import {
    applyTextPlacement,
    applyTurnStatus,
    discardUncommittedStreamingDrafts,
    getTurnState,
    renderTurnState,
    writeResponseText,
    writeToolTrace
} from './turnRenderState';


/** 思考 / 文本块的状态取值（后端 {@code BlockStatus} 的响应生命周期两态）。 */
const RESPONSE_STREAMING = 'STREAMING';
const RESPONSE_COMPLETE = 'COMPLETE';

/** 工具块状态 → {@link ToolCallTrace['status']}（与 {@code utils/toolMeta.ts#resolveToolExecutionStatus} 的四态对齐）。 */
function toolStatus(status: BlockStatus): ToolCallTrace['status'] {
  switch (status) {
    // 已收尾（成功 / 被批准 / 已回答）—— 后端在落库时统一给 COMPLETED
    case 'COMPLETED':
      return 'success';
    case 'FAILED':
    case 'REJECTED':
    case 'TIMED_OUT':
    case 'CANCELLED':
      return 'failed';
    case 'PROMISED':
      return 'pending';
    case 'STARTED':
    case RESPONSE_STREAMING:
    default:
      // 未收尾：本地「已请求、等待结果」态。绝不显示成成功或失败。
      return 'calling';
  }
}

/** 工具块 → 工具调用轨迹。 */
function toToolTrace(block: ToolBlock): ToolCallTrace {
  const isExternal = block.isExternal === true;
  const argsObj = toObject(block.arguments ?? '{}', {});
  const diff = isExternal ? null : parseToolDiff({ toolName: block.toolName, result: block.output ?? undefined });
  return {
    id: block.toolCallId,
    version: block.version == null ? undefined : parseVersion(block.version),
    toolName: block.toolName,
    args: argsObj,
    query: block.arguments ?? undefined,
    result: block.output ?? undefined,
    status: toolStatus(block.status),
    category: isExternal ? TOOL_CATEGORY.DEFAULT : resolveToolCategory(block.toolName),
    plusLines: isExternal ? undefined : (block.plusLines ?? diff?.plusLines ?? undefined),
    minusLines: isExternal ? undefined : (block.minusLines ?? diff?.minusLines ?? undefined),
    // 行号只在后端持久化的 fileEdit 里有：缺了就让行号列留空，不拿别的数字凑。
    oldStartLine: block.oldStartLine ?? undefined,
    oldEndLine: block.oldEndLine ?? undefined,
    newStartLine: block.newStartLine ?? undefined,
    newEndLine: block.newEndLine ?? undefined,
    editRanges: block.editRanges ?? undefined,
    recordId: block.fileRecordId ?? undefined,
    // 命令摘要同样是「有没有」而非「是不是 0」：缺字段就不写，别用 0 冒充成功退出码。
    exitCode: block.exitCode ?? undefined,
    outputTruncated: block.truncated ?? undefined,
    // 执行标识是取差异的路径段：缺了它历史里的编辑行点不出差异。
    executionId: block.executionId ?? undefined,
    isExternal: block.isExternal ?? undefined,
    order: block.order,
    responseId: block.responseId,
  };
}

/** 历史与实时快照只补齐同一份状态，不再覆盖展示数组。 */
export function projectTurnView(bubble: ChatMessage, view: TurnViewVO): boolean {
  const state = getTurnState(bubble);
  const incoming = parseVersion(view.viewVersion);
  if (state.viewVersion !== undefined && incoming < state.viewVersion) return false;
  state.viewVersion = incoming;
  upsertBlockIntoBubble(bubble, view);
  applyTurnStatus(bubble, view.status);
  if (view.status === 'WAITING' && bubble.isSuspended) {
    discardUncommittedStreamingDrafts(bubble);
  }
  // 终态标记由快照（唯一权威源）直接给出：空组的提示由渲染层按 `turn.errorReason` / 状态生成，
  // 不往 content 里拼字 —— 正文每次投影都会重算，拼进去的文字会被下一次投影抹掉。
  bubble.cancelled = view.status === 'CANCELLED';
  bubble.failed = view.status === 'FAILED';
  // 「本轮改动」清单一并落到气泡上：与状态同一帧，卡片不再自己请求，也就不会有迟到的第二次排版。
  // 快照/历史页都走完整视图，缺省即「本轮没改文件」。
  bubble.turnFileChanges = view.fileChanges ?? [];
  // 只有终态或挂起态快照才清除压缩提示：运行中轮次在 SQUEEZE_STARTED 时也会收到同源推送的
  // 带块快照（TurnViewRuntimeListener#onContextUpdate），不能凭 blocks.length > 0 误清。
  if (bubble.isComplete || bubble.isSuspended) {
    bubble.isCompressingContext = false;
  }
  return true;
}

/**
 * 由后端轮次视图**直接构造**助手气泡（历史与实时共用的唯一落点）。
 *
 * <p><b>为什么需要它</b>：这是「只保留一条展示链路」的入口 —— 后端 {@link TurnViewVO}
 * 已完整给出该轮的用户提问、块列表（含 order / isBody / status），前端无需再从原始
 * 消息行聚合。历史分页与实时快照走同一函数，产出的气泡必然同形状。</p>
 *
 * <p><b>身份</b>：气泡 id 取自 {@code sessionId + turnId}（与实时
 * {@code obtainActiveBubble} 的命名一致），使「同一轮无论从历史还是实时来」都是同一条。</p>
 */
export function buildBubbleFromTurnView(view: TurnViewVO, fallbackTimestamp = Date.now()): ChatMessage {
  const bubble: ChatMessage = {
    id: `bubble-${view.sessionId}-${view.turnId}`,
    role: 'assistant',
    content: '',
    timestamp: fallbackTimestamp,
    turnId: view.turnId,
    isComplete: false,
    isThinking: false,
    isExploring: false,
    isSuspended: false,
    thoughtSteps: [],
    toolCalls: [],
    aiMessages: [],
  };
  projectTurnView(bubble, view);
  return bubble;
}

/**
 * 视图的用户提问 → 用户气泡（历史侧唯一来源）。
 *
 * <p>没有提问文本时返回 {@code null}：不造空用户气泡（后端旧数据可能缺该字段）。</p>
 */
export function buildUserMessageFromTurnView(
  view: TurnViewVO,
  fallbackTimestamp = Date.now()
): ChatMessage | null {
  const text = view.userMessage;
  if (!text && !view.userImageUrls?.length && !view.userAttachments?.length && !view.userInputSchemas?.length) return null;
  return {
    id: `user-${view.sessionId}-turn-${view.turnId}`,
    serverMessageId: view.userMessageId,
    parentTurnId: view.parentTurnId,
    role: 'user',
    content: text ?? '',
    imageUrls: view.userImageUrls ? [...view.userImageUrls] : [],
    attachments: view.userAttachments ? view.userAttachments.map(copyAttachment) : [],
    inputSchemas: view.userInputSchemas ? cloneInputSchemas(view.userInputSchemas) : [],
    timestamp: fallbackTimestamp,
    turnId: view.turnId,
    // 目标随视图落到用户气泡上：气泡上的 🎯 标签只认这一格。
    goalId: view.goalId ?? undefined,
  };
}

function copyAttachment(attachment: MessageAttachment): MessageAttachment {
  return {...attachment};
}

/**
 * 权威视图 → 已存在的用户气泡。
 *
 * <p>整组同步包括正文、图片、文件附件元信息及目标快照，避免本地乐观气泡与历史视图分叉。</p>
 */
export function syncUserMessageFromView(userMessage: ChatMessage, view: TurnViewVO): void {
  if (view.userMessageId != null) userMessage.serverMessageId = view.userMessageId;
  if (view.parentTurnId !== undefined) userMessage.parentTurnId = view.parentTurnId;
  // 正文以视图为准：权威正文由后端按双通道协议产生。
  if (view.userMessage !== undefined) userMessage.content = view.userMessage ?? '';
  if (view.userImageUrls !== undefined) userMessage.imageUrls = [...view.userImageUrls];
  if (view.userAttachments !== undefined) userMessage.attachments = view.userAttachments.map(copyAttachment);
  if (view.userInputSchemas !== undefined) userMessage.inputSchemas = cloneInputSchemas(view.userInputSchemas);
  if (view.goalId !== undefined) userMessage.goalId = view.goalId ?? undefined;
}

/** 按权威轮次与版本补齐状态；每个轮次（含空块终态）都会落到一条 assistant 行。 */
export function upsertTurnViewIntoMessages(
  messages: ChatMessage[],
  view: TurnViewVO,
  fallbackTimestamp = Date.now()
): ChatMessage | null {
  const existing = messages.find(message => message.role === 'assistant' && message.turnId === view.turnId);
  if (existing && !projectTurnView(existing, view)) return null;

  const existingUser = messages.find(message => message.role === 'user' && !message.isResumeSupplement && message.turnId === view.turnId);
  if (existingUser) syncUserMessageFromView(existingUser, view);

  // 原气泡只补齐状态，避免替换对象导致 DOM 重建。
  if (existing) {
    // 用户气泡文本若在历史里出现（首屏从未给过），补上；已存在则不动。
    if ((view.userMessage || view.userImageUrls?.length || view.userAttachments?.length || view.userInputSchemas?.length) && !existingUser) {
      const userMessage = buildUserMessageFromTurnView(view, fallbackTimestamp);
      if (userMessage) messages.splice(messages.indexOf(existing), 0, userMessage);
    }
    upsertResumeSupplements(messages, view, existing, fallbackTimestamp);
    return existing;
  }

  // 终态（含空块的 FAILED / CANCELLED）也照常建气泡：空组的提示由渲染层按 `turn.errorReason`
  // 与状态生成。**不能**往 content 里拼失败原因 —— 正文每次投影都会由块重算，
  // 拼进去的文字会被下一次投影（对账 / 翻页 / 快照）抹掉，失败轮就彻底看不见了。
  // 没有 turnView 的旧数据仍由 synthesizeFailedTurnBubbles 兜底（它只在缺 assistant 行时补）。
  const insertAt = resolveTurnInsertIndex(messages, view.turnId);
  const bubble = buildBubbleFromTurnView(view, fallbackTimestamp);
  const userMessage = buildUserMessageFromTurnView(view, fallbackTimestamp);
  const pair = userMessage && !existingUser ? [userMessage, bubble] : [bubble];
  messages.splice(insertAt, 0, ...pair);
  upsertResumeSupplements(messages, view, bubble, fallbackTimestamp);
  return bubble;
}

function upsertResumeSupplements(messages: ChatMessage[], view: TurnViewVO, bubble: ChatMessage, fallbackTimestamp: number): void {
  for (const supplement of view.resumeSupplements ?? []) {
    if (messages.some(message => message.serverMessageId === supplement.messageId)) continue;
    messages.splice(messages.indexOf(bubble), 0, {
      id: `user-${view.sessionId}-message-${supplement.messageId}`, serverMessageId: supplement.messageId,
      role: 'user', turnId: view.turnId, content: supplement.text, isResumeSupplement: true,
      timestamp: supplement.createdAt ? Date.parse(supplement.createdAt) : fallbackTimestamp,
    });
  }
}

/**
 * 新轮次相对消息数组的插入位置：按 turnId 雪花键升序。
 *
 * <p>解析不出雪花键（异常数据）时追加到末尾 —— 与既有历史排序口径保持一致。</p>
 */
function resolveTurnInsertIndex(messages: ChatMessage[], turnId: string): number {
  const key = parseSnowflakeKey(turnId);
  if (key === null) return messages.length;
  for (let i = 0; i < messages.length; i++) {
    const currentKey = parseSnowflakeKey(messages[i].turnId);
    if (currentKey !== null && key < currentKey) return i;
  }
  return messages.length;
}

/** turnId → BigInt（雪花超 JS 安全整数，必须用 BigInt 比较）；非纯数字返回 null。 */
function parseSnowflakeKey(raw: unknown): bigint | null {
  if (raw === null || raw === undefined) return null;
  const text = String(raw).trim();
  return /^\d+$/.test(text) ? BigInt(text) : null;
}

/** 快照和单块更新使用同一条写入路径，缺少的块不能删除已收到的内容。 */
export function upsertBlockIntoBubble(bubble: ChatMessage, view: TurnViewVO): void {
  for (const block of view.blocks) {
    if (block.responseId && getTurnState(bubble).rejectedResponses?.[block.responseId]) continue;
    if (block.type === 'TOOL') {
      writeToolTrace(bubble, toToolTrace(block));
      continue;
    }
    const buffer = writeResponseText(bubble, block.blockId, block.type, 0, block.text);
    if (!buffer) continue;
    buffer.order = block.order;
    buffer.responseId = block.responseId ?? buffer.responseId;
    buffer.complete ||= block.status === RESPONSE_COMPLETE && block.text.length >= buffer.text.length;
    if (block.type === 'TEXT') {
      buffer.imageUrls = block.imageUrls ?? [];
      applyTextPlacement(bubble, block.blockId, block.isBody);
    }
  }
  renderTurnState(bubble);
}
