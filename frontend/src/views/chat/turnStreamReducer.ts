import type {AgentEvent, TokenInfo} from '../../types/Event';
import type {BlockEventPayload} from '../../types/block';
import type {ChatMessage, ContextUsageData, MessageAttachment, ToolCallVO} from '../../types/chat';
import {isCardToolName, isIntrinsicCardToolName, upsertPromptCard} from '../../utils/toolCallCard';
import {upsertBlockIntoBubble, upsertTurnViewIntoMessages} from './blockProjection';
import {consumeResponseText} from './responseText';
import {consumeToolEvent} from './toolStream';
import {discardUncommittedStreamingDrafts, getTurnState, renderTurnState, settleTurnLiveItems} from './turnRenderState';

/** 卡片就绪重试上限（次）。 */
const CARD_RETRY_MAX = 5;
/** 卡片就绪重试间隔（毫秒）。 */
const CARD_RETRY_DELAY_MS = 400;

export interface TurnStreamReducerOptions {
  sessionId: string;
  onScrollFollow?: () => void;
  onContextUsageUpdate?: (sessionId: string, usage: ContextUsageData) => void;
  /**
   * 按 toolCallId 拉取权威 {@link ToolCallVO}（卡片唯一权威数据源）。
   *
   * <p>实时路径收到 PROMISE 类工具调用 / EXECUTION_SUSPENDED 时回调它建卡。返回 null 表示
   * 「查不到」（不建卡、不伪造）；抛异常表示「查失败」（同样不建卡，由后续事件/对账重试）。</p>
   */
  onResolveCard?: (toolCallId: string) => Promise<ToolCallVO | null>;
  /**
   * 卡片就绪前的有界重试调度器：由宿主注入，便于组件卸载时统一取消。
   *
   * <p>不注入则不做重试（保持「单次拉取」：测试 / 无定时器宿主）。这是**安全网**而非主修复：
   * 框架现已保证 {@code PREPARING → PENDING} 先于 SSE 挂起事件完成，正常路径首次拉取即就绪；
   * 重试只兜「事件与落库之间偶发的可见性延迟 / 乱序」，避免卡在拉到的旧 {@code PREPARING}
   * 快照上、永远停在「准备中」。</p>
   */
  scheduleCardRetry?: (handler: () => void, delayMs: number) => number;
  /** 取消 {@link scheduleCardRetry} 返回的定时器。 */
  cancelCardRetry?: (timerId: number) => void;
}

/** 增量立即打印；历史与全文按同一响应身份校准，顺序和落点沿用后端数据。 */
export class TurnStreamReducer {
  private sessionId: string;
  /**
   * 消息数组访问器：每次读写都取「当前」数组。
   *
   * <p>会话对账 / 分页加载会整体替换 {@code session.messages} 引用；若在构造时捕获裸数组，
   * 后续 push / 查找都落在已脱离渲染的旧数组上（表现为「新用户气泡不可见，直到下一轮
   * 对账把数组换回来才与回答一起出现」）。改为访问器后始终作用于最新数组。</p>
   */
  private getMessages: () => ChatMessage[];
  private currentTurnId: string | null = null;
  private activeBubbleId: string | null = null;
  private contextUsageBubbleId?: string;
  private onScrollFollow?: () => void;
  private onContextUsageUpdate?: (sessionId: string, usage: ContextUsageData) => void;
  private onResolveCard?: (toolCallId: string) => Promise<ToolCallVO | null>;
  private scheduleCardRetry?: (handler: () => void, delayMs: number) => number;
  private cancelCardRetry?: (timerId: number) => void;
  /** 待重试的建卡定时器：toolCallId → timerId（可取消）。 */
  private cardRetryTimers = new Map<string, number>();
  /** 正在拉取中的 toolCallId（防并发/重复触发叠加定时器）。 */
  private cardResolving = new Set<string>();
  /**
   * 运行中前台命令已接收到的结束偏移（toolCallId → offset + chunk.length）。
   * 置位：`consumeTerminalOutput` 追加输出后写入；
   * 清除：`TOOL_COMPLETED` 删单条，执行终态（完成/失败/取消）与 `dispose` 清空。
   */
  private liveOutputEndOffsets = new Map<string, number>();
  /**
   * 合并到下一动画帧统一重绘工具轨迹的气泡 id 集合。
   * 置位：`scheduleToolRender` 加入；清除：帧回调消费时或 `dispose` 清空。
   */
  private pendingToolRenderBubbleIds = new Set<string>();
  /** 已释放标记：释放后不再创建重试。 */
  private disposed = false;

  constructor(messages: ChatMessage[] | (() => ChatMessage[]), options: TurnStreamReducerOptions) {
    // 兼容两种入参：裸数组（测试 / 旧调用）与访问器（绑定「当前」数组）
    this.getMessages = typeof messages === 'function' ? messages : () => messages;
    this.sessionId = options.sessionId;
    this.onScrollFollow = options.onScrollFollow;
    this.onContextUsageUpdate = options.onContextUsageUpdate;
    this.onResolveCard = options.onResolveCard;
    this.scheduleCardRetry = options.scheduleCardRetry;
    this.cancelCardRetry = options.cancelCardRetry;
  }

  /** 注入用户乐观提问气泡 */
  public pushUserMessage(
    text: string,
    imageUrls?: string[],
    attachments?: MessageAttachment[],
    inputSchemas?: import('../../types/chatInputSchema').ChatInputSchema[],
  ): ChatMessage {
    const userMessage: ChatMessage = {
      id: `user-${this.sessionId}-${Date.now()}`,
      role: 'user',
      content: text,
      timestamp: Date.now(),
      turnId: null,
      imageUrls,
      attachments: attachments ? [...attachments] : undefined,
      inputSchemas: inputSchemas?.length ? inputSchemas : undefined,
    };
    this.getMessages().push(userMessage);
    this.onScrollFollow?.();
    return userMessage;
  }

  /**
   * 把最后一条尚未绑定轮次的用户乐观气泡绑定到权威 turnId。
   *
   * <p>SSE 事件（EXECUTION_STARTED / TURN_SNAPSHOT）可能早于受理 HTTP 回执到达：
   * 若不在此认领乐观气泡，按轮 upsert 会因找不到同 turnId 的用户气泡而再插一条重复提问。
   * 已有同 turnId 用户气泡时直接跳过；已标为「未发送」的失败幽灵气泡与恢复补充消息不参与认领。</p>
   */
  public bindUserMessageTurn(turnId: string): void {
    if (!turnId) return;
    const messages = this.getMessages();
    if (messages.some(message => message.role === 'user' && !message.isResumeSupplement && message.turnId === turnId)) {
      return;
    }
    for (let i = messages.length - 1; i >= 0; i--) {
      const message = messages[i];
      if (message.role !== 'user' || message.isResumeSupplement || message.unsent === true) continue;
      if (message.turnId == null) message.turnId = turnId;
      return;
    }
  }

  /**
   * 标记最新一条尚未绑定轮次的用户气泡为「未发送」。
   *
   * <p>受理被拒（单飞校验、前置校验、通道未就绪、网络失败）时调用：那条消息**后端根本不存在**，
   * 只是本地乐观气泡。标记而不是静默留着 —— 一条没有 turnId、也不在 transcript 里的提问，
   * 不得呈现成「已发送」（界面必须恒定基于权威事实）。</p>
   *
   * <p>已有 turnId 的气泡不动：受理成功的轮次由执行事件与对账驱动，不归本方法管。</p>
   */
  public markUserMessageUnsent(): void {
    const messages = this.getMessages();
    for (let i = messages.length - 1; i >= 0; i--) {
      const message = messages[i];
      if (message.role !== 'user') continue;
      if (message.turnId == null) message.unsent = true;
      return;
    }
  }

  /**
   * 移除一条未发送的幽灵气泡（重发前清理，避免与新气泡并存）。
   *
   * <p>只允许移除「未绑定轮次」的用户气泡：已受理的消息由后端权威数据负责，
   * 本地不得删除（否则与 transcript 不一致）。</p>
   */
  public removeUnsentUserMessage(id: string): void {
    const messages = this.getMessages();
    const index = messages.findIndex(message => message.id === id);
    if (index < 0) return;
    const message = messages[index];
    if (message.role !== 'user' || message.turnId != null) return;
    messages.splice(index, 1);
  }

  /** 消费运行时事件驱动气泡演进 */
  public consume(event: AgentEvent): void {
    const turnId = event.metaData?.turnId ? String(event.metaData.turnId) : null;
    if (turnId && (!this.currentTurnId || this.currentTurnId !== turnId)) {
      this.currentTurnId = turnId;
    }

    switch (event.type) {
      case 'INVOKE_RETRY': {
        if (!turnId || this.disposed) break;
        const bubble = this.obtainActiveBubble(turnId);
        if (bubble.isComplete || bubble.isSuspended) break;
        if (bubble.isCompressingContext) {
          this.clearCompression(bubble);
        }
        const state = getTurnState(bubble);
        if (state.rejectedResponses?.[event.responseId]) break;
        (state.rejectedResponses ??= {})[event.responseId] = true;
        delete state.texts[`text:${event.responseId}`];
        delete state.texts[`thinking:${event.responseId}`];
        renderTurnState(bubble);
        // 较新响应已经到达时，迟到的重试通知只撤下失败片段。
        if (Object.values(state.texts).some(buffer => buffer.responseId
            && BigInt(buffer.responseId) > BigInt(event.responseId))) break;
        bubble.modelRetry = {
          responseId: event.responseId,
          retryCount: event.retryCount,
          retryDelay: event.retryDelay,
          retryAt: performance.now() + event.retryDelay,
        };
        bubble.isThinking = true;
        bubble.isExploring = false;
        this.onScrollFollow?.();
        break;
      }
      case 'EXECUTION_STARTED':
        this.handleExecutionStarted(turnId);
        break;

      case 'PARTIAL_THINKING':
      case 'PARTIAL_TEXT':
      case 'COMPLETE_TEXT':
      case 'AI_MESSAGE': {
        if (!turnId || !event.responseId || this.disposed) break;
        const bubble = this.obtainActiveBubble(turnId);
        if (bubble.isComplete || bubble.isSuspended) break;
        if (bubble.isCompressingContext) {
          this.clearCompression(bubble);
        }
        if (consumeResponseText(bubble, event)) {
          if (bubble.modelRetry && BigInt(event.responseId) > BigInt(bubble.modelRetry.responseId)) {
            bubble.modelRetry = undefined;
          }
          bubble.isThinking = true;
          bubble.isExploring = false;
          this.onScrollFollow?.();
        }
        break;
      }

      case 'TOOL_CALL_PREPARE': {
        if (turnId && !this.disposed) {
          const bubble = this.obtainActiveBubble(turnId);
          if (!bubble.isComplete && !bubble.isSuspended) {
            if (bubble.isCompressingContext) this.clearCompression(bubble);
            bubble.isExploring = false;
            if (consumeToolEvent(bubble, event)) this.onScrollFollow?.();
          }
        }
        break;
      }

      case 'TOOL_CALL': {
        if (turnId && !this.disposed) {
          const bubble = this.obtainActiveBubble(turnId);
          if (!bubble.isComplete && !bubble.isSuspended) {
            if (bubble.isCompressingContext) this.clearCompression(bubble);
            if (consumeToolEvent(bubble, event)) this.onScrollFollow?.();
          }
        }
        this.handleToolActivity(turnId, event.requestId, event.toolName);
        break;
      }

      case 'TOOL_COMPLETED': {
        if (event.requestId) this.liveOutputEndOffsets.delete(event.requestId);
        if (turnId && !this.disposed) {
          const bubble = this.obtainActiveBubble(turnId);
          if (bubble.isCompressingContext) this.clearCompression(bubble);
          if (consumeToolEvent(bubble, event)) this.onScrollFollow?.();
        }
        this.handleToolCompleted(event);
        break;
      }

      case 'CONTEXT_UPDATE':
        this.handleContextUpdate(event);
        break;

      case 'EXECUTION_SUSPENDED':
        this.handleExecutionSuspended();
        break;

      case 'EXECUTION_RESUME':
        this.handleExecutionResumed();
        break;

      case 'EXECUTION_COMPLETED':
        this.handleExecutionCompleted(event.tokenInfo ?? null);
        break;

      case 'EXECUTION_FAILED':
        this.handleExecutionFailed(event.errMsg, event.tokenInfo ?? null);
        break;

      case 'EXECUTION_CANCELLED':
        this.handleExecutionCancelled(event.tokenInfo ?? null);
        break;

      case 'TURN_SNAPSHOT':
        this.handleTurnSnapshot(event);
        break;

      case 'BLOCK_UPSERT':
        this.handleBlockUpsert(event);
        break;

      default:
        break;
    }
  }

  /** 版本只拦截旧快照，内容补齐同一份轮次状态。 */
  private handleTurnSnapshot(raw: unknown): void {
    const payload = extractBlockPayload(raw);
    if (!payload) return;
    this.bindUserMessageTurn(payload.turnId);
    const existing = this.findBubbleByTurnId(payload.turnId);
    const hadCompressingPhase = existing?.contextUsage?.phase === 'SQUEEZE_STARTED';
    const bubble = upsertTurnViewIntoMessages(this.getMessages(), payload.view);
    if (!bubble) return;
    // 运行中快照会由 TurnViewRuntimeListener#onContextUpdate 在 SQUEEZE_STARTED 时同源推送，
    // 不能仅因快照带块就清除压缩提示；只有终态或挂起态快照才收尾压缩态。
    if (bubble.isComplete || bubble.isSuspended) {
      this.clearCompression(bubble, hadCompressingPhase);
    }
    this.activeBubbleId = bubble.id;
    this.requestBlockCards(bubble);
    this.onScrollFollow?.();
  }

  /**
   * 单块增量：按 {@code blockId} 覆盖，**不做版本比较**。
   *
   * <p>⚠️ 增量与快照共用 {@code chat_turn.version} 作批次号，而工具收尾不改 chat_turn ——
   * 同一轮多次 upsert 的版本号必然相等。按版本丢弃会误杀合法增量，故这里只按 blockId 覆盖。</p>
   */
  private handleBlockUpsert(raw: unknown): void {
    const payload = extractBlockPayload(raw);
    if (!payload) return;
    const turnId = payload.turnId;

    // 尚未建立基线（没收到过快照/历史）时，增量无从叠加 —— 交给后续快照或对账补全，
    // 在此凭空造气泡会让「同一轮两条气泡」复发（历史侧还有一条权威的）。
    const bubble = this.findBubbleByTurnId(turnId);
    if (!bubble) return;

    if (bubble.isCompressingContext) {
      this.clearCompression(bubble);
    }

    upsertBlockIntoBubble(bubble, payload.view);
    this.requestBlockCards(bubble);
  }

  /** 快照和增量也会带来待审批工具，不能只靠已错过的框架工具事件建卡。 */
  private requestBlockCards(bubble: ChatMessage): void {
    for (const tool of bubble.toolCalls ?? []) {
      if (!isCardToolName(tool.toolName)) continue;
      const card = bubble.promptCards?.find(item => String(item.id) === tool.id);
      const needsCard = tool.status === 'pending'
        ? !card || !this.isCardSettled(card)
        : card && card.status !== 'completed';
      if (needsCard) this.requestPromptCard(bubble.id, tool.id, tool.toolName);
    }
  }

  /** 按 turnId 查已存在的助手气泡（不新建）。 */
  private findBubbleByTurnId(turnId: string): ChatMessage | null {
    if (this.activeBubbleId) {
      const active = this.findMessageById(this.activeBubbleId);
      if (active && active.turnId === turnId) return active;
    }
    return this.getMessages().find(m => m.role === 'assistant' && m.turnId === turnId) ?? null;
  }

  /** 获取或建立当前轮次的聚合助手气泡 */
  private obtainActiveBubble(turnId: string | null): ChatMessage {
    if (this.activeBubbleId) {
      const active = this.findMessageById(this.activeBubbleId);
      if (active && (!turnId || !active.turnId || active.turnId === turnId)) {
        if (turnId && !active.turnId) {
          active.turnId = turnId;
        }
        return active;
      }
    }

    // 检查末尾是否已有同 turnId 或进行中的助手气泡
    if (turnId) {
      const existing = this.getMessages().find(m => m.role === 'assistant' && m.turnId === turnId);
      if (existing) {
        this.activeBubbleId = existing.id;
        return existing;
      }
    }

    // 复用末尾尚未绑 turnId 的进行中助手气泡（例如 EXECUTION_STARTED 或 CONTEXT_UPDATE 先后触发）
    const list = this.getMessages();
    const lastMsg = list.length > 0 ? list[list.length - 1] : null;
    if (lastMsg && lastMsg.role === 'assistant' && !lastMsg.isComplete && (!lastMsg.turnId || (turnId && lastMsg.turnId === turnId))) {
      if (turnId && !lastMsg.turnId) {
        lastMsg.turnId = turnId;
      }
      this.activeBubbleId = lastMsg.id;
      return lastMsg;
    }

    const bubbleId = `bubble-${this.sessionId}-${turnId || Date.now()}`;
    const newBubble: ChatMessage = {
      id: bubbleId,
      role: 'assistant',
      content: '',
      timestamp: Date.now(),
      turnId,
      isThinking: true,
      isExploring: true,
      isComplete: false,
      isSuspended: false,
      thoughtSteps: [],
      toolCalls: [],
      aiMessages: [],
    };

    this.getMessages().push(newBubble);
    this.activeBubbleId = bubbleId;
    this.onScrollFollow?.();
    return newBubble;
  }

  private handleExecutionStarted(turnId: string | null): void {
    if (turnId) this.bindUserMessageTurn(turnId);
    const bubble = this.obtainActiveBubble(turnId);
    if (bubble.isCompressingContext) {
      this.clearCompression(bubble);
    }
    bubble.turnStatus = 'RUNNING';
    bubble.modelRetry = undefined;
    bubble.isThinking = true;
    bubble.isExploring = true;
    bubble.isSuspended = false;
    bubble.isComplete = false;
  }

  /** 审批内容必须从权威接口读取，不能把工具参数当作可操作卡片。 */
  private handleToolActivity(turnId: string | null, requestId?: string, toolName?: string): void {
    const bubble = this.obtainActiveBubble(turnId);
    if (bubble.isComplete || bubble.isSuspended) return;
    bubble.isExploring = false;
    bubble.isSuspended = false;

    if (!requestId || !toolName || !isIntrinsicCardToolName(toolName)) return;

    this.requestPromptCard(bubble.id, requestId, toolName);
    this.onScrollFollow?.();
  }

  /** 按 toolCallId 反查尚未终结的助手气泡（不依赖 currentTurnId，也不凭空新建气泡）。 */
  private findBubbleForTool(toolCallId: string): ChatMessage | null {
    const messages = this.getMessages();
    for (let i = messages.length - 1; i >= 0; i--) {
      const message = messages[i];
      if (message.role !== 'assistant' || message.isComplete === true) continue;
      if (message.turnState?.tools[toolCallId]) return message;
    }
    return null;
  }

  /**
   * 前台终端命令的运行中输出增量。
   *
   * <p>与 TOOL_COMPLETED 的分工：这里只画运行中已产生的部分，终态到达时 {@code result} 覆盖为
   * 权威全文。按 {@code toolCallId} 归并到对应工具行，找不到轨迹就丢弃 —— 增量先于
   * TOOL_CALL_PREPARE 到达时没有可挂的位置，等终态一次性展示即可。</p>
   *
   * <p>不拦截 {@code bubble.isSuspended}：人工审批通过后的命令在 {@code EXECUTION_RESUME}
   * 到达前运行期间，轮次仍处于挂起态；且不依赖 {@code currentTurnId}，切回会话或重连恢复
   * 气泡后依然能继续接收增量。渲染合并到动画帧：SSE 每 100ms 一段，逐段改轨迹会重复触发整行文本替换。</p>
   *
   * @param event 输出增量
   */
  public consumeTerminalOutput(event: {toolCallId: string; offset: number; chunk: string}): void {
    if (this.disposed) return;
    const bubble = this.findBubbleForTool(event.toolCallId);
    if (!bubble) return;
    const trace = getTurnState(bubble).tools[event.toolCallId];
    if (!trace) return;
    if (trace.status === 'success' || trace.status === 'failed' || trace.status === 'unknown') return;
    const covered = this.liveOutputEndOffsets.get(event.toolCallId);
    if (covered === undefined) {
      trace.liveOutput = event.chunk;
    } else if (event.offset + event.chunk.length <= covered) {
      return;
    } else if (event.offset <= covered) {
      trace.liveOutput = (trace.liveOutput ?? '') + event.chunk.slice(covered - event.offset);
    } else {
      trace.liveOutput = (trace.liveOutput ?? '') + event.chunk;
    }
    this.liveOutputEndOffsets.set(event.toolCallId, event.offset + event.chunk.length);
    this.scheduleToolRender(bubble.id);
  }

  private toolRenderFrame: number | undefined;

  private scheduleToolRender(bubbleId: string): void {
    this.pendingToolRenderBubbleIds.add(bubbleId);
    const flush = (): void => {
      this.toolRenderFrame = undefined;
      if (this.disposed) {
        this.pendingToolRenderBubbleIds.clear();
        return;
      }
      const ids = Array.from(this.pendingToolRenderBubbleIds);
      this.pendingToolRenderBubbleIds.clear();
      for (const id of ids) {
        const bubble = this.findMessageById(id);
        if (!bubble) continue;
        renderTurnState(bubble);
      }
      this.onScrollFollow?.();
    };
    if (typeof requestAnimationFrame !== 'function') {
      flush();
      return;
    }
    if (this.toolRenderFrame !== undefined) return;
    this.toolRenderFrame = requestAnimationFrame(flush);
  }

  private handleToolCompleted(event: {
    requestId?: string;
    toolName?: string;
    output?: string;
    resultStatus?: string;
  }): void {
    // 终端审批（命令审批）在 policy 内短路，框架只发 TOOL_COMPLETED(resultStatus=PROMISED)、
    // 从不发 TOOL_CALL，必须用完成事件自带的权威调用 ID 直接拉卡 —— 否则实时审批卡要等到
    // 刷新后从历史聚合才出现。requestId 缺失同样不建卡：伪造 ID 会让卡片挂到错误的调用上。
    if (event.resultStatus !== 'PROMISED') {
      if (event.requestId) this.clearCardRetry(event.requestId);
      return;
    }
    if (!event.requestId) return;

    const bubble = this.obtainActiveBubble(this.currentTurnId);
    this.requestPromptCard(bubble.id, event.requestId, event.toolName);
  }

  private handleContextUpdate(event: {
    phase?: string;
    band?: string;
    usage?: { tokenCount: number; maxTokens: number; ratio: number } | null;
    message?: string;
  }): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    if (bubble.isComplete && event.phase === 'SQUEEZE_STARTED') return;
    // 「压缩中」样式的消费权按档位决定：PRUNE 是毫秒级本地剪枝（无模型调用），每个 checkpoint 都会跑
    // 一对 SQUEEZE_STARTED/COMPLETED，照旧渲染会让指示器反复跳变；只有 SUMMARY（深度压缩）才置位。
    // 事件不带档位时保持原行为（!== 'PRUNE' 视为可消费），透传链路丢字段不至于让样式失效。
    if (event.band !== 'PRUNE') {
      if (event.phase === 'SQUEEZE_STARTED') {
        bubble.isCompressingContext = true;
      } else if (event.phase === 'SQUEEZE_COMPLETED') {
        bubble.isCompressingContext = false;
      }
    }

    if (event.usage) {
      const usageData: ContextUsageData = {
        phase: event.phase,
        band: event.band,
        tokenCount: event.usage.tokenCount,
        maxTokens: event.usage.maxTokens,
        ratio: event.usage.ratio,
        message: event.message
      };
      bubble.contextUsage = usageData;
      this.contextUsageBubbleId = bubble.id;
      this.onContextUsageUpdate?.(this.sessionId, usageData);
    }
  }

  /** 执行终结后压缩也已结束，迟到的旧轮次终态只清理自己的提示。 */
  private clearCompression(bubble: ChatMessage, forceNotify = false): void {
    bubble.isCompressingContext = false;
    const usage = bubble.contextUsage;
    if (!usage || (!forceNotify && usage.phase !== 'SQUEEZE_STARTED')) return;
    const settledUsage = { ...usage, phase: undefined, band: undefined, message: undefined };
    bubble.contextUsage = settledUsage;
    if (this.contextUsageBubbleId === bubble.id) {
      this.onContextUsageUpdate?.(this.sessionId, settledUsage);
    }
  }

  private handleExecutionSuspended(): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    bubble.turnStatus = 'WAITING';
    bubble.modelRetry = undefined;
    bubble.isThinking = false;
    bubble.isExploring = false;
    bubble.isSuspended = true;
    discardUncommittedStreamingDrafts(bubble);

    // 挂起时进行中的工具由后端块视图给出 pending 语义；这里只对 PROMISE 类再拉一次权威卡片兜底。
    if (bubble.toolCalls) {
      bubble.toolCalls.forEach(tc => {
        if (tc.status === 'pending' && isCardToolName(tc.toolName)) {
          this.requestPromptCard(bubble.id, tc.id, tc.toolName);
        }
      });
    }

    this.onScrollFollow?.();
  }

  private handleExecutionResumed(): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    this.clearCompression(bubble);
    bubble.turnStatus = 'RUNNING';
    bubble.modelRetry = undefined;
    bubble.isSuspended = false;
    bubble.isThinking = true;
    // 恢复后这一轮不再是「被取消 / 已失败」，否则空内容气泡会一直顶着终态提示行。
    bubble.cancelled = false;
    bubble.failed = false;
    // 旧失败原因一并抹掉：下一次失败没带原因时不能回落到上一轮的串。
    bubble.sendError = undefined;

    this.onScrollFollow?.();
  }

  private handleExecutionCompleted(tokenInfo: TokenInfo | null): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    this.clearCompression(bubble);
    bubble.turnStatus = 'COMPLETED';
    bubble.modelRetry = undefined;
    bubble.isComplete = true;
    bubble.isThinking = false;
    bubble.isExploring = false;
    bubble.isSuspended = false;
    bubble.tokenInfo = tokenInfo ?? undefined;

    // 执行终结：仍在「进行中」的残留条目在这里统一结算，否则折叠行会一直挂着「N 项进行中」。
    settleTurnLiveItems(bubble);
    this.liveOutputEndOffsets.clear();

    // 执行终结：卡片不会再有就绪机会，取消全部待重试定时器
    this.clearAllCardRetries();

    this.activeBubbleId = null;
    this.onScrollFollow?.();
  }

  private handleExecutionFailed(errMsg: string | undefined, tokenInfo: TokenInfo | null): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    this.clearCompression(bubble);
    bubble.turnStatus = 'FAILED';
    bubble.modelRetry = undefined;
    bubble.isComplete = true;
    bubble.isThinking = false;
    bubble.isExploring = false;
    bubble.isSuspended = false;
    bubble.tokenInfo = tokenInfo ?? undefined;
    // 失败也是轮次属性：空失败轮（没有任何输出）由渲染层按此标记出「已失败」行。
    bubble.failed = true;
    bubble.cancelled = false;
    // 执行终结：仍在「进行中」的残留条目在这里统一结算。
    settleTurnLiveItems(bubble);
    this.liveOutputEndOffsets.clear();
    // 执行终结：卡片不会再有就绪机会，取消全部待重试定时器
    this.clearAllCardRetries();
    // 失败原因走 sendError / turn.errorReason 由终态说明行统一呈现，不再拼进正文，避免与状态提示重复。
    if (errMsg) {
      bubble.sendError = errMsg;
    }

    this.activeBubbleId = null;
    this.onScrollFollow?.();
  }

  private handleExecutionCancelled(tokenInfo: TokenInfo | null): void {
    const bubble = this.obtainActiveBubble(this.currentTurnId);
    this.clearCompression(bubble);
    bubble.turnStatus = 'CANCELLED';
    bubble.modelRetry = undefined;
    bubble.isComplete = true;
    bubble.isThinking = false;
    bubble.isExploring = false;
    bubble.isSuspended = false;
    // 首个 token 之前就停止时，这一组没有任何内容 —— 标记出来，渲染层才有「已取消」可挂。
    // 只在已知归属轮次时标记：turnId 未知时这条是临时气泡，权威快照会另建一条，
    // 标在这里等于把提示挂到一条随后被丢弃的行上。
    if (this.currentTurnId) {
      bubble.cancelled = true;
      bubble.failed = false;
    }
    bubble.tokenInfo = tokenInfo ?? undefined;

    // 执行终结：仍在「进行中」的残留条目在这里统一结算，否则折叠行会一直挂着「N 项进行中」。
    settleTurnLiveItems(bubble);
    this.liveOutputEndOffsets.clear();

    // 执行终结：卡片不会再有就绪机会，取消全部待重试定时器
    this.clearAllCardRetries();

    this.activeBubbleId = null;
    this.onScrollFollow?.();
  }

  private findMessageById(id: string): ChatMessage | undefined {
    return this.getMessages().find(m => m.id === id);
  }


  /**
   * 请求一次「卡片就绪」拉取（并发/重复触发按 toolCallId 去重，避免定时器叠加）。
   *
   * @param toolName 事件自带的工具名；仅用于日志留痕，不参与建卡判据
   */
  private requestPromptCard(bubbleId: string, toolCallId: string, toolName?: string): void {
    if (this.disposed || !toolCallId) return;
    if (this.cardResolving.has(toolCallId) || this.cardRetryTimers.has(toolCallId)) return;
    void this.resolvePromptCard(bubbleId, toolCallId, toolName, 0);
  }

  /**
   * 拉取权威卡片并挂到气泡上（幂等：按 id 覆盖）。
   *
   * <p>查不到或查失败时不建卡，只做有界重试；动作可用或已决后停止。</p>
   *
   * <p>气泡按 id 现查而非持引用：会话对账会整体替换 messages，持有旧引用会写到脱离渲染的对象上。</p>
   */
  private async resolvePromptCard(bubbleId: string, toolCallId: string, toolName: string | undefined, attempt: number): Promise<void> {
    if (this.disposed || !this.onResolveCard || !toolCallId) return;
    if (this.cardResolving.has(toolCallId)) return;
    this.cardResolving.add(toolCallId);

    let card: ToolCallVO | null = null;
    try {
      card = await this.onResolveCard(toolCallId);
    } catch (err) {
      // 查失败同样不建卡；纳入重试（网络抖动不该让卡片永远停在「准备中」）
      console.warn('[TurnStreamReducer] 拉取互动卡片失败，稍后重试（不伪造状态）:', toolName ?? toolCallId, err);
      card = null;
    } finally {
      this.cardResolving.delete(toolCallId);
    }
    if (this.disposed) return;

    if (card) {
      if (card.type !== 'PROMISE') {
        // 后端已明确返回非 PROMISE 的普通工具调用，无需继续等待卡片就绪
        this.clearCardRetry(toolCallId);
        return;
      }
      const bubble = this.findMessageById(bubbleId);
      if (bubble) {
        // ⚠️ 落卡走 upsertPromptCard（历史/实时唯一落点）：本地再写一份「覆盖或追加」
        // 就会和历史路径漂移，表现为「实时卡已是新状态、刷新后又变回旧的」。
        upsertPromptCard(bubble, card);
        this.onScrollFollow?.();
      }
      // 就绪或已决：停止重试（已决卡片再拉毫无意义）
      if (this.isCardSettled(card)) {
        this.clearCardRetry(toolCallId);
        return;
      }
    }

    this.scheduleCardAttempt(bubbleId, toolCallId, toolName, attempt + 1);
  }

  /**
   * 卡片先进入 pending，执行退出后才开放动作，不能在两者之间停查。
   * VO 的 pending 仅表示未终结，PREPARING 时同样为 true。
   */
  private isCardSettled(card: ToolCallVO): boolean {
    const status = String(card.status ?? '').trim().toLowerCase();
    return (status === 'pending' && (card.allowedActions?.length ?? 0) > 0)
      || status === 'in_progress' || status === 'completed';
  }

  /**
   * 安排一次有界重试。
   *
   * <p>未注入调度器时不做重试（保持「单次拉取」旧行为）。上限 {@link CARD_RETRY_MAX} 次、
   * 间隔 {@link CARD_RETRY_DELAY_MS} 毫秒 —— 这是安全网：兜住事件与落库之间的偶发可见性延迟，
   * 正常路径首批拉取即就绪。</p>
   */
  private scheduleCardAttempt(bubbleId: string, toolCallId: string, toolName: string | undefined, nextAttempt: number): void {
    if (this.disposed || !this.scheduleCardRetry) return;
    if (nextAttempt > CARD_RETRY_MAX) {
      console.warn('[TurnStreamReducer] 卡片就绪重试已达上限，放弃:', toolName ?? toolCallId);
      return;
    }
    const timerId = this.scheduleCardRetry(() => {
      this.cardRetryTimers.delete(toolCallId);
      void this.resolvePromptCard(bubbleId, toolCallId, toolName, nextAttempt);
    }, CARD_RETRY_DELAY_MS);
    this.cardRetryTimers.set(toolCallId, timerId);
  }

  /** 取消某个 toolCallId 的待重试定时器（就绪 / 已决后调用）。 */
  private clearCardRetry(toolCallId: string): void {
    const timerId = this.cardRetryTimers.get(toolCallId);
    if (timerId !== undefined) {
      this.cancelCardRetry?.(timerId);
      this.cardRetryTimers.delete(toolCallId);
    }
  }

  /** 取消全部待重试定时器（执行终结时调用）。 */
  private clearAllCardRetries(): void {
    for (const toolCallId of Array.from(this.cardRetryTimers.keys())) {
      this.clearCardRetry(toolCallId);
    }
  }

  /**
   * 释放：取消全部待重试的建卡定时器，之后不再接受新的重试。
   *
   * <p>组件卸载 / 会话切换时调用，避免回调写到已销毁的对象上。</p>
   */
  /** 释放：取消全部待重试的建卡定时器，之后不再接受新的重试。 */
  public dispose(): void {
    this.disposed = true;
    if (this.toolRenderFrame !== undefined && typeof cancelAnimationFrame === 'function') {
      cancelAnimationFrame(this.toolRenderFrame);
    }
    this.toolRenderFrame = undefined;
    this.pendingToolRenderBubbleIds.clear();
    this.liveOutputEndOffsets.clear();
    this.clearAllCardRetries();
    this.cardResolving.clear();
  }

  /** 片段同步写入，宿主无需再等待刷新。 */
  public flush(): void {
    // no-op
  }
}

/** 块事件只接受后端平铺载荷，不维护未定义的信封协议。 */
function extractBlockPayload(raw: unknown): BlockEventPayload | null {
  if (!raw || typeof raw !== 'object') return null;
  const payload = raw as BlockEventPayload;
  return payload.view && Array.isArray(payload.view.blocks) ? payload : null;
}
