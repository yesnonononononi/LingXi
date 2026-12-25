import type {
    AiMessageItem,
    ChatMessage,
    ChatTurn,
    ResponseTextBuffer,
    ThoughtStep,
    ToolCallTrace,
    TurnRenderState
} from '../../types/chat';
import type {ResponsePosition} from '../../utils/responseOrder';
import {compareResponsePosition} from '../../utils/responseOrder';
import {TURN_STATUSES} from '../../utils/turnStatus';
import {t} from '../../i18n';

export function getTurnState(bubble: ChatMessage): TurnRenderState {
  return bubble.turnState ??= { texts: {}, tools: {} };
}

/** 旧运行快照不能重开终态或解除挂起，恢复必须由恢复事件驱动。 */
export function applyTurnStatus(bubble: ChatMessage, status: string): void {
  if (bubble.isComplete && (status === 'RUNNING' || status === 'WAITING' || status === 'ACCEPTED')) return;
  if (bubble.isSuspended && (status === 'RUNNING' || status === 'ACCEPTED')) return;
  // 权威状态逐条记在消息上：渲染层判「这一轮收尾没有」只认它，不再拿会话级运行态去推断。
  // 未收录的状态不写（不臆断），保持 undefined = 未知。
  if (TURN_STATUSES.includes(status)) bubble.turnStatus = status as ChatTurn['status'];
  if (status === 'COMPLETED' || status === 'FAILED' || status === 'CANCELLED') {
    bubble.modelRetry = undefined;
    bubble.isComplete = true;
    bubble.isThinking = false;
    bubble.isExploring = false;
    bubble.isSuspended = false;
    bubble.isCompressingContext = false;
    if (bubble.contextUsage?.phase === 'SQUEEZE_STARTED') {
      bubble.contextUsage = { ...bubble.contextUsage, phase: undefined, band: undefined };
    }
  } else if (status === 'WAITING') {
    bubble.modelRetry = undefined;
    bubble.isSuspended = true;
    bubble.isThinking = false;
    bubble.isExploring = false;
  } else if (status === 'RUNNING' || status === 'ACCEPTED') {
    bubble.isThinking = true;
    bubble.isSuspended = false;
    bubble.isComplete = false;
  }
}

/** 正文归属只接受后端字段；只允许 false → true 升级，一旦定正文就不接受降级（迟到的旧帧不得把它拉回过程区）。 */
export function applyTextPlacement(bubble: ChatMessage, id: string, isBody?: boolean): void {
  const buffer = getTurnState(bubble).texts[id];
  if (!buffer || isBody === undefined) return;
  if (buffer.isBody === true) return;
  buffer.isBody = isBody;
}

/** offset 使用 UTF-16 长度；全文和历史都从零写入，缺口补齐后再连续打印。 */
export function writeResponseText(
  bubble: ChatMessage, id: string, kind: 'TEXT' | 'THINKING', offset: number, text: string
): ResponseTextBuffer | null {
  if (!Number.isSafeInteger(offset) || offset < 0 || typeof text !== 'string') return null;
  const texts = getTurnState(bubble).texts;
  const buffer = texts[id] ??= { kind, text: '', pending: {}, complete: false };
  if (offset === buffer.text.length && Object.keys(buffer.pending).length === 0) {
    buffer.text += text;
    return buffer;
  }
  const segments = [{ offset: 0, text: buffer.text }, ...Object.entries(buffer.pending)
    .map(([start, value]) => ({ offset: Number(start), text: value }))];
  for (const segment of segments) {
    const start = Math.max(offset, segment.offset);
    const end = Math.min(offset + text.length, segment.offset + segment.text.length);
    if (start < end && text.slice(start - offset, end - offset) !== segment.text.slice(start - segment.offset, end - segment.offset)) {
      console.warn(`响应文本冲突: turnId=${bubble.turnId}, response=${id}, offset=${offset}`);
      return null;
    }
  }
  buffer.pending[offset] = text.length >= (buffer.pending[offset]?.length ?? 0) ? text : buffer.pending[offset]!;
  for (const start of Object.keys(buffer.pending).map(Number).sort((a, b) => a - b)) {
    if (start > buffer.text.length) break;
    const segment = buffer.pending[start]!;
    if (start + segment.length > buffer.text.length) buffer.text += segment.slice(buffer.text.length - start);
    delete buffer.pending[start];
  }
  return buffer;
}

/** 实时与历史都按真实调用 ID 更新；缺失字段和较早的运行态不能抹掉收尾结果。 */
export function writeToolTrace(bubble: ChatMessage, incoming: ToolCallTrace): void {
  const tools = getTurnState(bubble).tools;
  const previous = tools[incoming.id];
  if (!previous) {
    tools[incoming.id] = incoming;
    return;
  }
  // 一旦拿到持久化工具块，后续结果只接受同源的新版本，不再靠状态猜新旧。
  if (previous.version !== undefined &&
      (incoming.version === undefined || incoming.version <= previous.version)) return;
  const terminal = previous.status === 'success' || previous.status === 'failed';
  // 较新持久化版本已证明状态推进，不能把批准后的执行中仍锁在待审批。
  const retainResult = (terminal && incoming.status !== 'success' && incoming.status !== 'failed') ||
    (incoming.version === undefined && previous.status === 'pending' && incoming.status === 'calling');
  // 增删行数在结论为「失败 / 无结论」时由这一帧说了算：没有数字就是真的没有 —— 必须能把流式阶段
  // 算出来的假数字清掉，否则编辑失败的行尾会一直挂着 `+N −M`，直到刷新页面。
  // 成功态反过来：后端落盘成功的编辑一定带着自己算的行数，某帧缺这一格只说明该帧没带，
  // 不能据此认定「真的没有」—— 所以成功态仍按「缺字段不抹已有值」处理。
  const noNumberConclusion = incoming.status === 'failed' || incoming.status === 'unknown';
  // 编辑定位（行号区间 / 记录标识 / 执行标识）一旦获得就不会再「没有」：来源只有更晚的那条链，
  // 而任何一帧缺字段都不代表信息失效。`{...incoming}` 里这些键的值是 undefined 也照样存在，
  // Object.assign 会把它赋进去 —— 少写一条回退就等于允许后到的帧把行号抹成空（踩过）。
  const wasPreparing = previous.preparing === true;
  Object.assign(previous, { ...incoming,
    version: incoming.version ?? previous.version,
    order: incoming.order ?? previous.order,
    responseId: incoming.responseId ?? previous.responseId,
    query: incoming.query ?? previous.query,
    args: incoming.query === undefined ? previous.args : incoming.args,
    shouldShowArgv: incoming.shouldShowArgv ?? previous.shouldShowArgv,
    result: retainResult ? previous.result : incoming.result ?? previous.result,
    status: retainResult ? previous.status : incoming.status,
    plusLines: noNumberConclusion ? incoming.plusLines : incoming.plusLines ?? previous.plusLines,
    minusLines: noNumberConclusion ? incoming.minusLines : incoming.minusLines ?? previous.minusLines,
    // `streamArgs` 只在参数流式生成期间存在：两边都没有时不要凭空建这个键 —— 否则同一轮的工具条目
    // 会因「有没有走过流式合并」而对象形状不同，实时与历史两路投影比对时凭空多出一处差异。
    ...(incoming.streamArgs !== undefined || previous.streamArgs !== undefined
      ? {streamArgs: incoming.streamArgs ?? previous.streamArgs}
      : {}),
    oldStartLine: incoming.oldStartLine ?? previous.oldStartLine,
    oldEndLine: incoming.oldEndLine ?? previous.oldEndLine,
    newStartLine: incoming.newStartLine ?? previous.newStartLine,
    newEndLine: incoming.newEndLine ?? previous.newEndLine,
    editRanges: incoming.editRanges ?? previous.editRanges,
    recordId: incoming.recordId ?? previous.recordId,
    executionId: incoming.executionId ?? previous.executionId });
  // 一旦收到非 PREPARE 帧（TOOL_CALL / TOOL_COMPLETED / 持久化块），或此前已脱离 PREPARE 态，
  // 立即用 delete 清除草稿标记，既防止迟到的 PREPARE 帧回退状态，也保持对象形状与历史一致。
  if (incoming.preparing !== true || !wasPreparing) {
    delete previous.preparing;
  }
  // 终态落定后清除运行期增量，保证审批命令经 BLOCK_UPSERT / TURN_SNAPSHOT 收尾时不残留半截输出；
  // 使用 delete 而不赋值 undefined，避免给从未流式过的轨迹凭空多出一个键。
  if (!retainResult && (incoming.status === 'success' || incoming.status === 'failed' || incoming.status === 'unknown')) {
    delete previous.liveOutput;
  }
}

/** 保留条目身份，只有成员或位置变化才替换数组，已排序的列表不重复排序。 */
function reconcileRenderItems<T extends ResponsePosition & { id?: string }>(previous: T[] | undefined, incoming: T[]): T[] {
  const current = previous ?? [];
  const remaining = new Map(incoming.map(item => [item.id, item]));
  const next: T[] = [];
  for (const item of current) {
    const update = remaining.get(item.id);
    if (!update) continue;
    if (item !== update) {
      for (const key of Object.keys(update) as (keyof T)[]) {
        if (item[key] !== update[key]) item[key] = update[key];
      }
    }
    next.push(item);
    remaining.delete(item.id);
  }
  next.push(...remaining.values());
  if (next.some((item, index) => index > 0 && compareResponsePosition(next[index - 1]!, item) > 0)) {
    next.sort(compareResponsePosition);
  }
  return current.length === next.length && current.every((item, index) => item === next[index]) ? current : next;
}

/**
 * 轮次是否已收尾（＝不会再有结论落下）。
 *
 * <p>只认 {@code isComplete} 这一枚信号：完成 / 失败 / 取消三个终态事件与历史投影都会写它，
 * 恢复会把它清回 {@code false}，因此不必再 OR 一遍 {@code cancelled} / {@code failed} / {@code turnStatus}。</p>
 */
function isSettledTurn(bubble: ChatMessage): boolean {
  return bubble.isComplete === true;
}

/**
 * 轮次终态收尾：把仍声称「进行中」的残留条目结算成「无结论」。
 *
 * <p><b>为什么必须有这条入口</b>：{@code calling} 只在拿到工具结论时才会被改写，而被取消 / 失败的
 * 轮次永远等不到那一帧结论 —— 残留的 {@code calling} 会被 {@code summarizeProcess} 计入
 * {@code runningCount}，于是已经收尾的轮次上还挂着「N 项进行中」，工具行也一直转圈。</p>
 *
 * <p><b>为什么结算成 {@code unknown} 而不是 {@code failed}</b>：前端确实没拿到结论，
 * 契约里 {@code unknown} 正是「无结论」这一态（不得显示为成功或失败）；改判失败等于编造结论。</p>
 *
 * <p>思考条目的状态由 {@link renderTurnState} 按 {@code isComplete} 派生，这里只负责触发一次重算。</p>
 *
 * @param bubble 已经打上终态标记的助手气泡
 */
export function settleTurnLiveItems(bubble: ChatMessage): void {
  for (const trace of Object.values(getTurnState(bubble).tools)) {
    if (trace.status !== 'calling') continue;
    trace.status = 'unknown';
    // 结论没拿到，流式阶段算出的增删行数也就没人确认过：编辑被取消 / 轮次失败时，
    // 行尾不能继续挂着那对假数字。
    trace.plusLines = undefined;
    trace.minusLines = undefined;
    delete trace.liveOutput;
  }
  renderTurnState(bubble);
}

/**
 * 挂起收口：撤下尚未提交（未落盘）的流式草稿，使实时视图与刷新后的持久化视图一致。
 *
 * <p>框架在模型流式生成中途响应挂起（{@code ExecutionInterruptedException(SUSPEND)}）时会直接中止本次
 * 模型调用，跳过 {@code COMPLETE_TEXT} / {@code AI_MESSAGE} 与持久化落盘；已进入工具执行阶段的调用则会
 * 跑完并提交后再挂起。因此挂起时刻：</p>
 * <ul>
 *   <li>未收到完整提交的文本 / 思考缓冲（{@code complete !== true}）属于未落盘草稿，一律撤下；</li>
 *   <li>仅停留在 {@code TOOL_CALL_PREPARE} 阶段的工具轨迹（{@code preparing === true}）属于未落盘草稿，撤下；</li>
 *   <li>已提交的文本 / 思考以及已开始 / 待审批 / 已收尾的工具调用全部保留。</li>
 * </ul>
 */
export function discardUncommittedStreamingDrafts(bubble: ChatMessage): void {
  const state = getTurnState(bubble);
  for (const [id, buffer] of Object.entries(state.texts)) {
    if (!buffer.complete) delete state.texts[id];
  }
  for (const [id, trace] of Object.entries(state.tools)) {
    if (trace.preparing === true) delete state.tools[id];
  }
  renderTurnState(bubble);
}

/** 内容变化只更新原条目，避免每个文本分片使工具区与完整过程列表失效。 */
export function renderTurnState(bubble: ChatMessage): void {
  const state = getTurnState(bubble);
  const thoughts: ThoughtStep[] = [];
  const messages: AiMessageItem[] = [];
  let body: ResponseTextBuffer | undefined;
  // 轮次已收尾 ⇒ 思考不可能仍在生成：被取消 / 失败的那次响应永远等不到
  // 「与已流式文本等长的 COMPLETE 帧」，不收尾就会一直计进 runningCount。
  const settled = isSettledTurn(bubble);
  for (const [id, buffer] of Object.entries(state.texts)) {
    if (!buffer.text && !buffer.imageUrls?.length) continue;
    if (buffer.kind === 'THINKING') {
      const step = { id, title: t('tool.category.think'), content: buffer.text,
        status: buffer.complete || settled ? 'success' as const : 'running' as const, order: buffer.order, responseId: buffer.responseId };
      thoughts.push(step);
    } else if (buffer.isBody !== true) {
      buffer.renderedInProcess = true;
      const message = { id, text: buffer.text, order: buffer.order, responseId: buffer.responseId };
      messages.push(message);
    } else if (!body || compareResponsePosition(body, buffer) <= 0) {
      body = buffer;
    }
  }
  state.bodyPromotedFromProcess = Boolean(body?.renderedInProcess);
  bubble.thoughtSteps = reconcileRenderItems(bubble.thoughtSteps, thoughts);
  bubble.aiMessages = reconcileRenderItems(bubble.aiMessages, messages);
  bubble.toolCalls = reconcileRenderItems(bubble.toolCalls, Object.values(state.tools));
  // 正文只由后端 isBody === true 决定，前端不猜工具调用是否出现。
  bubble.content = body?.text ?? '';
  const nextImageUrls = body?.imageUrls;
  if (nextImageUrls) {
    if (bubble.responseImageUrls !== nextImageUrls) bubble.responseImageUrls = nextImageUrls;
  } else if (!bubble.responseImageUrls || bubble.responseImageUrls.length > 0) {
    bubble.responseImageUrls = [];
  }
}
