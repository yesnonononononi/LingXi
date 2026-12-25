/**
 * 后端运行时事件的 TypeScript 映射（唯一手写契约层）。
 *
 * <p><b>真源：</b>框架 {@code com.summit.core.conversation.event} 包。每个接口与后端一个事件类
 * 一一对应，接口名刻意与类名保持一致，便于双向检索；注释里给出该类 {@code type()} 的取值。</p>
 *
 * <p><b>与后端保持同步是人工责任</b>：后端没有代码生成器。新增/改名词表时，两侧必须同时改，
 * 否则事件被消费侧静默丢弃（按字面量匹配未命中即不处理，不报错）。</p>
 *
 * <p><b>线上形态：</b>SSE 事件名 = {@code event.type()}（见 {@code SseEventPublisher#send}），
 * 事件体 = 事件对象的 JSON，业务监听器补充文本偏移与过程位置。序列化规则（{@code JsonConfig} + {@code ExecutionJson}）：
 * Long → 十进制字符串，Instant → ISO-8601 字符串（未开时间戳数字）。故本文件里 id 与时间
 * 一律是 {@code string}。</p>
 */

/* ------------------------------------------------------------------ */
/* 通用载荷                                                             */
/* ------------------------------------------------------------------ */

/**
 * 事件随行元数据（{@code AgentEvent#eventMetaData()}）。
 *
 * <p>键的真源是后端 {@code ExecutionEventMetadata}；值统一是十进制字符串（雪花 ID 超 JS 安全
 * 整数范围，必须走字符串）。框架每次执行构造一份不可变快照，事件里的就是当时的值。</p>
 */
export interface EventMetaData {
  /** 编辑统计独立于模型结果文本，避免输出截断导致摘要丢失。 */
  fileEdit?: {
    filePath?: string; recordId?: string; plusLines?: number; minusLines?: number;
    /** 本次编辑覆盖的行号区间；0 表示该侧不存在（见 `EditLineRange`）。 */
    oldStartLine?: number; oldEndLine?: number; newStartLine?: number; newEndLine?: number;
    /** 多处编辑时每处的行号区间，与入参 `edits` 按下标对应；单处编辑不下发。 */
    ranges?: Array<{oldStartLine: number; oldEndLine: number; newStartLine: number; newEndLine: number}>;
  };
  /** 事件权威归属根会话 id（子执行归父任务） */
  rootSessionId?: string;
  /** 本次执行所属会话 id（子执行取其子会话） */
  sessionId?: string;
  /** 业务轮次 id；受理落库后才已知，缺失表示该执行尚无对应轮次 */
  turnId?: string;
  /** 发起本次子委派的主轮次 id；普通用户提问为 null */
  parentTurnId?: string;
  /**
   * 子执行被委派的 Agent 身份（对应后端 ExecutionEventMetadata 的 agentId / agentName）。
   * 只有子执行事件带；前端在会话树到达之前靠它显示成员名，缺失时不得编造序号冒充。
   */
  agentId?: string;
  agentName?: string;
  /** 构建时根会话的历史代际快照 */
  historyRevision?: string;
  [key: string]: unknown;
}

/** 终结事件（completed / failed / cancelled）携带的用量。null = 未采集（≠ 0）。 */
export interface TokenInfo {
  inputTokenCount?: number | null;
  outputTokenCount?: number | null;
  totalTokenCount?: number | null;
  cacheTokens?: number | null;
  reasoningTokens?: number | null;
}

/** 模型结束原因（对应 {@code ChatResponseEntity.FinishReason}）。 */
export type FinishReason = 'STOP' | 'LENGTH' | 'TOOL_EXECUTION' | 'CONTENT_FILTER' | 'OTHER';

/** 模型响应元信息（对应 {@code ChatResponseEntity.Meta}）。 */
export interface ResponseMeta {
  id?: string;
  modelName?: string;
  finishReason?: FinishReason;
}

/** 工具调用结果状态（对应 {@code com.summit.core.tool.ToolCallStatus}）。 */
export type ToolCallStatus =
  | 'STARTED'
  | 'COMPLETED'
  | 'PROMISED'
  | 'REJECTED'
  | 'FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED';

/** 上下文压缩阶段（对应 {@code ContextUpdateEvent.Phase}）。 */
export type ContextUpdatePhase = 'UPDATE' | 'SQUEEZE_STARTED' | 'SQUEEZE_COMPLETED';

/** 产生压缩事件的档位：PRUNE=本地剪枝（毫秒级、无模型调用），SUMMARY=模型深度压缩（上下文重建）。 */
export type ContextUpdateBand = 'PRUNE' | 'SUMMARY';

/** 上下文用量指标（对应 {@code ContextUsageMetric}）；maxTokens 为 0 表示未配置上限。 */
export interface ContextUsageMetric {
  tokenCount: number;
  maxTokens: number;
  /** 用量比，通常 [0,1]；超上限可 > 1 */
  ratio: number;
}

/* ------------------------------------------------------------------ */
/* 基类                                                                 */
/* ------------------------------------------------------------------ */

/**
 * 所有运行时事件的公共字段（对应框架 {@code AgentEvent}）。
 *
 * <p>{@code type} 保持 {@code string} 而非字面量联合：后端可以新增事件类型，消费侧必须能安全地
 * 「收到但不处理」，而不是编译期就拒绝。具体接口各自把它收窄成自己的字面量。</p>
 */
export interface EventInterface {
  /**
   * 正文归属：模型响应完整结构确定后由业务后端给出；流式增量阶段缺失，
   * 缺失即「尚未确定」。true=正文区，false=过程区。
   */
  isBody?: boolean;
  /** 业务后端提供的过程位置，与历史块 order 一致。 */
  order?: number;
  /** 事件判别式；SSE 事件名与事件体顶层同值（对应 {@code TypedEvent#type()}） */
  type: string;
  /** 框架执行 id */
  executionId: string;
  /** 事件产生时刻（ISO-8601 字符串） */
  timestamp: string;
  /** 业务归属元数据；老检查点可能缺失 */
  metaData?: EventMetaData;
}

/* ------------------------------------------------------------------ */
/* 生命周期事件                                                         */
/* ------------------------------------------------------------------ */

/** EXECUTION_STARTED —— 一轮执行开始（对应 {@code ExecutionStartEvent}）。 */
export interface ExecutionStartEvent extends EventInterface {
  type: 'EXECUTION_STARTED';
}

/** EXECUTION_COMPLETED —— 执行正常结束，可能带用量（对应 {@code ExecutionCompleteEvent}）。 */
export interface ExecutionCompleteEvent extends EventInterface {
  type: 'EXECUTION_COMPLETED';
  tokenInfo?: TokenInfo | null;
}

/** EXECUTION_FAILED —— 执行抛异常终止（对应 {@code ExecutionErrorEvent}）。 */
export interface ExecutionErrorEvent extends EventInterface {
  type: 'EXECUTION_FAILED';
  /** 给用户看的失败原因 */
  errMsg?: string;
  /** 补充说明 */
  extraDes?: string;
  tokenInfo?: TokenInfo | null;
}

/** EXECUTION_CANCELLED —— 用户/外部中断（对应 {@code ExecutionCancelledEvent}）。 */
export interface ExecutionCancelledEvent extends EventInterface {
  type: 'EXECUTION_CANCELLED';
  tokenInfo?: TokenInfo | null;
}

/** EXECUTION_SUSPENDED —— 协作式挂起，非终态（对应 {@code ExecutionSuspendedEvent}）。 */
export interface ExecutionSuspendedEvent extends EventInterface {
  type: 'EXECUTION_SUSPENDED';
}

/** EXECUTION_RESUME —— 挂起的执行被恢复，开始新一轮（对应 {@code ExecutionResumedEvent}）。 */
export interface ExecutionResumedEvent extends EventInterface {
  type: 'EXECUTION_RESUME';
}

/* ------------------------------------------------------------------ */
/* 文本 / 思考事件                                                      */
/* ------------------------------------------------------------------ */

/** PARTIAL_TEXT —— 模型正文增量，高频（对应 {@code AgentPartialTextEvent}）。 */
export interface AgentPartialTextEvent extends EventInterface {
  type: 'PARTIAL_TEXT';
  agentId?: string;
  responseId?: string;
  /** 发送端累计的 UTF-16 偏移。 */
  offset?: number;
  /** 本次增量文本 */
  content: string;
}

/** COMPLETE_TEXT —— 一轮模型的完整文本（对应 {@code AgentCompleteTextEvent}）。 */
export interface AgentCompleteTextEvent extends EventInterface {
  type: 'COMPLETE_TEXT';
  agentId?: string;
  responseId?: string;
  /** 本轮完整正文 */
  content: string | null;
  meta?: ResponseMeta | null;
}

/** PARTIAL_THINKING —— 思考/推理增量，高频（对应 {@code AgentPartialThinkingEvent}）。 */
export interface AgentPartialThinkingEvent extends EventInterface {
  type: 'PARTIAL_THINKING';
  agentId?: string;
  responseId?: string;
  /** 与正文独立累计的 UTF-16 偏移。 */
  offset?: number;
  /** 本次增量思考内容 */
  content: string;
}

/** 单轮模型调用的时序（对应框架 {@code ResponseMetrics}）。 */
export interface ResponseMetrics {
  /** 请求发出到第一个字出现的毫秒数；null = 非流式（没有首 token，不是 0）。 */
  firstTokenMillis?: number | null;
  /** 请求发出到响应结束的毫秒数（含首 token 等待）。 */
  outputMillis?: number;
  /** 纯生成时长 = outputMillis − firstTokenMillis；后端算好，前端不再减。 */
  generationMillis?: number;
  /** 是否流式调用。 */
  streaming?: boolean;
}

/** AI_MESSAGE —— 一轮模型的最终助手消息（对应 {@code AgentMessageEvent}）。 */
export interface AgentMessageEvent extends EventInterface {
  type: 'AI_MESSAGE';
  responseId?: string;
  thinkingOrder?: number;
  /** 正文 */
  text?: string | null;
  /** 结构化思考内容 */
  thinking?: string | null;
  /**
   * 本轮时序；缺失 = 该响应没有采集到（旧路径或未填），整块不渲染。
   *
   * <p>与轮次终态的快照不同：这是**单轮模型调用**的指标，一个轮次里多次调用各有各的值。</p>
   */
  metrics?: ResponseMetrics | null;
  /**
   * 本轮 token 用量，与终态事件的 {@code tokenInfo} 同形（后端用 `TokenInfo.from` 拍平）。
   *
   * <p>缺失 = 未采集到，**不等于 0**：气泡在轮次快照到达前靠它显示，快照到达后以轮次为准。</p>
   */
  tokenUsage?: TokenInfo | null;
}

/* ------------------------------------------------------------------ */
/* 工具调用事件                                                         */
/* ------------------------------------------------------------------ */

/** TOOL_CALL_PREPARE —— 模型开始流式生成工具调用参数（对应 {@code ToolCallPrepareEvent}）。 */
export interface ToolCallPrepareEvent extends EventInterface {
  type: 'TOOL_CALL_PREPARE';
  agentId?: string;
  responseId?: string;
  /** 模型本轮请求中的工具序号 */
  index?: number;
  /** 调用 id，与后续 TOOL_CALL / TOOL_COMPLETED 的 requestId 对齐 */
  toolCallId: string;
  toolName: string;
  /** 本帧参数分片（增量），按 offset 顺序拼接即为完整参数；不是快照 */
  partialArguments?: string;
  /** 本帧分片在整体参数中的起始偏移（UTF-16），从 0 起连续；缺省 = 生产者未跟踪 */
  partialArgsOffset?: number;
  /** 是否允许展示原始入参（由后端统一判定，覆盖特定内置工具与外部 ACP 工具）。 */
  shouldShowArgv?: boolean;
}

/** TOOL_CALL —— 工具即将被调用（对应 {@code ToolCallStartEvent}）。 */
export interface ToolCallStartEvent extends EventInterface {
  type: 'TOOL_CALL';
  responseId?: string;
  /** 框架给出的请求位置，展示使用后端 order。 */
  requestIndex?: number;
  /** 调用 id，与同一 tool_call 行的其他事件关联。框架侧取自 tool_call.id，恒非空 */
  requestId: string;
  /** 工具名。TOOL_CALL 仅在工具已注册且通过审批后发布，恒非空 */
  toolName: string;
  /** 调用参数（JSON 字符串，非对象） */
  args?: string;
  /** 恒为 STARTED */
  resultStatus?: 'STARTED';
  /** 是否允许展示原始入参（由后端统一判定，覆盖特定内置工具与外部 ACP 工具）。 */
  shouldShowArgv?: boolean;
}

/** TOOL_COMPLETED —— 工具执行结束（对应 {@code ToolCallEndEvent}）。 */
export interface ToolCallEndEvent extends EventInterface {
  type: 'TOOL_COMPLETED';
  responseId?: string;
  requestIndex?: number;
  requestId?: string;
  toolName?: string;
  /** 调用参数（JSON 字符串，非对象） */
  args?: string;
  /** 工具输出（JSON 字符串，非对象） */
  output?: string;
  resultStatus?: ToolCallStatus;
  /** 是否允许展示原始入参（由后端统一判定，覆盖特定内置工具与外部 ACP 工具）。 */
  shouldShowArgv?: boolean;
}

/* ------------------------------------------------------------------ */
/* 上下文事件                                                           */
/* ------------------------------------------------------------------ */

/** CONTEXT_UPDATE —— 上下文用量变化 / 压缩进度（对应 {@code ContextUpdateEvent}）。 */
export interface ContextUpdateEvent extends EventInterface {
  type: 'CONTEXT_UPDATE';
  phase?: ContextUpdatePhase;
  /** 产生该事件的压缩档位；纯用量遥测（UPDATE）不带。消费方据此决定是否当作「压缩中」渲染 */
  band?: ContextUpdateBand;
  /** 用量指标；未配置上下文上限时为 null */
  usage?: ContextUsageMetric | null;
  /** 面向 UI 的进度文案（可选） */
  message?: string;
}

/** 上下文变化的理由（对应框架 {@code ContextChangeReason}）。 */
export type ContextChangeReason =
  | 'SYSTEM_PROMPT_INSERTED'
  | 'SYSTEM_PROMPT_REPLACED'
  | 'DYNAMIC_SECTIONS_CHANGED';

/**
 * 一轮上下文里的动态段种类（对应框架 {@code ContextSectionKind}）。
 *
 * <p>取值参与线上字段名（{@code changedSections} 的键），改名即收不到那一段。</p>
 */
export type ContextSectionKind =
  | 'MCP'
  | 'SKILL'
  | 'SKILL_BODY'
  | 'MEMORY'
  | 'WORK_DIR'
  | 'PERMISSION'
  | 'ENVIRONMENT'
  | 'FORBIDDEN_TOOLS'
  | 'DEFERRED_TOOLS'
  | 'TASK';

/** 单个动态段被改写前后的全文（对应框架 {@code ChangedDiff}）；{@code oldContent} 为 null 表示该段此前不存在。 */
export interface ContextChangedSection {
  oldContent?: string | null;
  newContent?: string | null;
}

/**
 * CONTEXT_CHANGED —— 本轮上下文与上一轮不同（对应 {@code ContextChangedEvent}）。
 *
 * <p>框架发布的是**事实**：哪几类东西变了（{@code reasons}）、每个动态段改成了什么
 * （{@code changedSections}，两侧已截断）、{@code reasons} 派生出的缓存前缀是否幸存。
 * 消费侧不得自行推断「大概没变多少」——一律以这里为准。</p>
 */
export interface ContextChangedEvent extends EventInterface {
  type: 'CONTEXT_CHANGED';
  /**
   * 本次事实在执行上下文里的修订号：同一执行内从 1 单调递增，随执行快照持久化。
   *
   * <p>这是事实的唯一身份。载荷不能当身份 —— 两次修订的 reasons、类别、活片段计数可能完全一样，
   * 拿它们拼签名只是靠巧合区分事实。</p>
   */
  contextRevision: number;
  /** 变化理由；发布时不可能为空 */
  reasons: ContextChangeReason[];
  /** 各动态段的 old/new 全文；键是段种类 */
  changedSections?: Partial<Record<ContextSectionKind, ContextChangedSection>>;
  /** 变化后历史里的活上下文块数 */
  currentLiveBlocks?: number;
  /** 部署容忍的活块上限 */
  maxLiveBlocks?: number;
  /** 缓存前缀是否幸存（由 reasons 派生，永远是同一个事实的两种写法） */
  prefixPreserved?: boolean;
}

/** CONTEXT_REBUILT —— 上下文被摘要重建，缓存前缀必然失效（对应 {@code ContextRebuiltEvent}）。 */
export interface ContextRebuiltEvent extends EventInterface {
  type: 'CONTEXT_REBUILT';
  /** 本次事实的上下文修订号，语义与 {@link ContextChangedEvent.contextRevision} 相同（同一个计数器） */
  contextRevision: number;
  /** 重建后的摘要代数；1 表示该会话第一次生成摘要 */
  summaryGeneration: number;
  /** 重建后上下文里的消息条数，用户据此看出「还剩多少历史」 */
  messageCount: number;
  /**
   * 重建所用的摘要正文（压缩产物原文，不含框架的续行提示）：卡片据此给出摘要预览。
   *
   * <p>只随事件下发，不做持久化 —— 会话历史里那条系统消息是另一份。旧后端不带此字段，
   * 消费侧按「没有可预览的摘要」处理。</p>
   */
  summary?: string;
}

/* ------------------------------------------------------------------ */
/* 业务事件（块视图）                                                    */
/* ------------------------------------------------------------------ */

/**
 * TURN_SNAPSHOT —— 整轮权威快照（业务事件，非框架事件）。
 *
 * <p>块的身份 / 顺序 / 状态由后端唯一确定；前端按 {@code viewVersion} 整轮替换，
 * 拿到更小的版本号即丢弃。事件体字段平铺（见后端 {@code BlockEventPayload}）。</p>
 */
export interface TurnSnapshotEvent extends EventInterface {
  type: 'TURN_SNAPSHOT';
  /** 块内容的真实归属会话 */
  sessionId: string;
  /** 业务轮次 id */
  turnId: string;
  /** 该轮展示的更新批次号（线上为十进制字符串；比较前用 {@code parseVersion} 转数值） */
  viewVersion: string;
  /** 该轮完整视图 */
  view: import('./block').TurnViewVO;
}

/**
 * BLOCK_UPSERT —— 单块增量（业务事件，非框架事件）。
 *
 * <p>{@code view.blocks} 只含**变化的那一块**；前端按 {@code blockId} 覆盖。
 * ⚠️ 增量不做版本比较：工具收尾不改 chat_turn，同轮多次增量版本号可能相等。</p>
 */
export interface BlockUpsertEvent extends EventInterface {
  type: 'BLOCK_UPSERT';
  sessionId: string;
  turnId: string;
  /** 该轮展示的更新批次号（线上为十进制字符串；增量不做比较） */
  viewVersion: string;
  /** 只含变化块的视图 */
  view: import('./block').TurnViewVO;
}

/* ------------------------------------------------------------------ */
/* 判别式联合与事件表                                                   */
/* ------------------------------------------------------------------ */

/** 模型失败后即将等待重试，responseId 指向被放弃的尝试。 */
export interface InvokeRetryEvent extends EventInterface {
  type: 'INVOKE_RETRY';
  responseId: string;
  retryCount: number;
  retryDelay: number;
  timeUnit: 'MILLISECONDS';
}

/**
 * 业务事件：用量审计快照（设计 §5.1）。
 *
 * <p>⚠️ **不是框架事件**：事件名由后端 {@code TokenAuditBroadcaster#EVENT_NAME} 定义为字面量
 * {@code token_audit_snapshot}，走<b>会话级流同一条连接</b>下发（不另开连接）。事件体即
 * {@code SessionTokenAuditVO}（字段平铺、无外层信封），与
 * {@code GET /session/{id}/token-audit} 的 {@code data} <b>完全同构</b> ——
 * 前端因此只有一条解析/渲染路径。</p>
 *
 * <p>注意它<b>不带</b> {@link EventInterface} 的执行信封（{@code executionId} / {@code timestamp}）：
 * 它描述的是「会话当前的 token 构成」，与某次执行无关，强行补两个假字段会让类型说谎。
 * 会话归属以事件体自带的 {@code sessionId} 为准；真缺时由消费侧回退到当前根会话（见 useChatView）。</p>
 *
 * <p>路由：后端按<b>根会话</b>推送 —— 看子会话时该帧也落在根会话的流上，
 * 因此消费侧不能按「当前可视会话」过滤掉它。</p>
 */
export type TokenAuditSnapshotEvent = import('./tokenAudit').SessionTokenAuditVO & {
  type: 'token_audit_snapshot';
  /**
   * 框架信封里的归属信息可能被一并透传；本事件**不依赖**它
   * （会话归属以事件体自带的 {@code sessionId} 为准）。
   *
   * <p>这里保留为可选字段，是因为 {@link AgentEvent} 联合的多个消费方统一读 {@code event.metaData}：
   * 若本成员完全没有该字段，整条联合的 {@code .metaData} 访问都会编译不过。</p>
   */
  metaData?: EventMetaData;
};

/**
 * 事件类型 → 接口 的映射表。
 *
 * <p>消费侧用 {@code AgentEventMap[T]} 拿到确定类型；{@link RuntimeEventType} 由它派生，
 * 新增事件只需在这里加一行，不再维护第二份手写字面量联合。</p>
 */
export interface AgentEventMap {
  INVOKE_RETRY: InvokeRetryEvent;
  EXECUTION_STARTED: ExecutionStartEvent;
  EXECUTION_COMPLETED: ExecutionCompleteEvent;
  EXECUTION_FAILED: ExecutionErrorEvent;
  EXECUTION_CANCELLED: ExecutionCancelledEvent;
  EXECUTION_SUSPENDED: ExecutionSuspendedEvent;
  EXECUTION_RESUME: ExecutionResumedEvent;
  PARTIAL_TEXT: AgentPartialTextEvent;
  COMPLETE_TEXT: AgentCompleteTextEvent;
  PARTIAL_THINKING: AgentPartialThinkingEvent;
  AI_MESSAGE: AgentMessageEvent;
  TOOL_CALL_PREPARE: ToolCallPrepareEvent;
  TOOL_CALL: ToolCallStartEvent;
  TOOL_COMPLETED: ToolCallEndEvent;
  CONTEXT_UPDATE: ContextUpdateEvent;
  CONTEXT_CHANGED: ContextChangedEvent;
  CONTEXT_REBUILT: ContextRebuiltEvent;
  /**
   * 业务事件：块视图（整轮快照 / 单块增量）。
   *
   * <p>⚠️ 这两个**不是框架事件**：名与形状由后端 {@code com.summit.dp.shared.event.BlockEventType}
   * 定义，SSE 事件名取自该常量。事件体即 {@link BlockEventPayload}（字段平铺，无外层信封）。</p>
   */
  TURN_SNAPSHOT: TurnSnapshotEvent;
  BLOCK_UPSERT: BlockUpsertEvent;
  /**
   * 业务事件：用量审计快照。事件名是后端契约里的**小写字面量**（SSE 事件名即 `isAgentEventType`
   * 的匹配依据），因此这里不能用 UPPER_SNAKE 风格，改了就收不到帧。
   */
  token_audit_snapshot: TokenAuditSnapshotEvent;
}

/** 全部运行时事件类型的字面量联合（派生自 {@link AgentEventMap}，勿手写）。 */
export type RuntimeEventType = keyof AgentEventMap;

/** 任一运行时事件（判别式联合）。 */
export type AgentEvent = AgentEventMap[RuntimeEventType];

/* ------------------------------------------------------------------ */
/* 传输信封                                                             */
/* ------------------------------------------------------------------ */

/**
 * 一条已解析的 SSE 事件。
 *
 * <p>{@code event} 是 SSE 的 event 名（= 事件体 {@code type}），{@code data} 是反序列化后的事件体；
 * 解析失败为 null，原文见 {@code raw}。二者理论上恒等，但解析失败时 {@code data} 为 null，
 * 消费侧必须先判空再按 {@code event} 收窄。</p>
 *
 * <p>泛型约束只要求判别式 {@code type}：传输信封并不关心事件体是否带框架执行信封
 * （`executionId` / `timestamp`）—— 业务事件 {@code token_audit_snapshot} 就是纯粹的会话快照，
 * 没有那两个字段。写死 {@code extends EventInterface} 会把它挡在 {@link AgentEvent} 之外。</p>
 */
export interface SseEvent<T extends {type: string} = EventInterface> {
  /** SSE event 名，取值同事件体的 {@code type} */
  event: T['type'];
  /** 反序列化后的事件体；解析失败为 null */
  data: T | null;
  /** data 行原文，解析失败时用于排查 */
  raw: string;
}

/** 收窄后的 SSE 事件：把事件名与事件体绑定到同一类型。 */
export type TypedSseEvent<K extends RuntimeEventType> = SseEvent<AgentEventMap[K]>;

/**
 * 事件名是否为已知的运行时事件类型。
 *
 * <p>用于在传输边界把 {@code string} 收窄成 {@link RuntimeEventType}；未知事件应被安全忽略。</p>
 */
export function isAgentEventType(type: string): type is RuntimeEventType {
  return Object.prototype.hasOwnProperty.call(AGENT_EVENT_TYPES, type);
}

/** 已知事件类型集合（运行时校验用，与 {@link AgentEventMap} 同源）。 */
const AGENT_EVENT_TYPES: Record<RuntimeEventType, true> = {
  INVOKE_RETRY: true,
  EXECUTION_STARTED: true,
  EXECUTION_COMPLETED: true,
  EXECUTION_FAILED: true,
  EXECUTION_CANCELLED: true,
  EXECUTION_SUSPENDED: true,
  EXECUTION_RESUME: true,
  PARTIAL_TEXT: true,
  COMPLETE_TEXT: true,
  PARTIAL_THINKING: true,
  AI_MESSAGE: true,
  TOOL_CALL_PREPARE: true,
  TOOL_CALL: true,
  TOOL_COMPLETED: true,
  CONTEXT_UPDATE: true,
  CONTEXT_CHANGED: true,
  CONTEXT_REBUILT: true,
  // 业务事件：后端 BlockEventType 下发。必须在此登记 —— 未登记会被 toAgentEvent 静默丢弃。
  TURN_SNAPSHOT: true,
  BLOCK_UPSERT: true,
  // 业务事件：后端 TokenAuditBroadcaster 下发（会话级流，与 GET 的 data 同构）。
  token_audit_snapshot: true,
};
