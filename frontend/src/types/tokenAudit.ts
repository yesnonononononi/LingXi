/**
 * 「用量审计」面板的后端契约类型。
 *
 * <p>契约来源：`GET /session/{id}/token-audit` → `Result&lt;SessionTokenAuditVO&gt;`。
 * 字段命名、层级、可空性与后端 VO 一一对应，前端<b>不得</b>自行增删或改名。</p>
 *
 * <p>三条渲染铁律（类型层面同样要守）：</p>
 * <ol>
 *   <li>`null` / `undefined` 表示「不知道」，**不等于 0**。字段缺失时整行不渲染。</li>
 *   <li>调用次数（`callCount`）**已从契约移除，后端不再下发**：前端不得声明、读取或渲染它。
 *       需要「N 项」时取明细数组长度，需要「N 类」时取存在的分组个数。</li>
 *   <li>所有分项计数与百分比一律取框架给出的字段，前端不做除法/减法；
 *       仅允许把 ratio 乘 100 转成百分数文本、以及直接用 ratio 当进度条宽度。</li>
 * </ol>
 *
 * <p><b>两族类型，别混用</b>：</p>
 * <ul>
 *   <li>带 {@code VO} 后缀的一族是<b>原始载荷</b>（{@link SessionTokenAuditVO} 等）。它们的数值字段声明为
 *       {@link TokenAuditNumeric}，因为项目全局 Jackson 配置会把 {@code Long} 序列化成<b>字符串</b>
 *       （`{"liveTotalTokens": "148200"}`），而 `sessionId` 这类雪花 ID 永远只能是字符串。这是线上真实契约。</li>
 *   <li>不带 {@code VO} 后缀的一族是<b>已归一</b>类型（{@link SessionTokenAuditSnapshot} 等）。数值字段一律
 *       `number | null`，只由 {@code normalizeTokenAuditSnapshot} 产出，是渲染层唯一该消费的形状。</li>
 * </ul>
 * <p>两族之间的唯一通道是 `views/chat/tokenAuditStream.ts` 的 `normalizeTokenAuditSnapshot`：
 * 渲染层若直接吃原始载荷，就会重演「字符串被当成未知 → 整行消失」的事故。</p>
 */

/**
 * 数值语义字段在**原始载荷**里的形态。
 *
 * <p>`number`（Jackson 未特殊处理）与纯数字字符串（`Long`/`BigDecimal` 被序列化成字符串）都合法；
 * `null`/`undefined` 表示后端没给值。归一化时纯数字串转数值，其余一律收敛为 `null`（未知，不猜 0）。</p>
 */
export type TokenAuditNumeric = number | string | null | undefined;

/** `CAPTURING` 表示已采集快照与当前上下文总量有差额。 */
export type TokenAuditDisplayState = 'NOT_COLLECTED' | 'CAPTURING' | 'COLLECTED' | 'FAILED';

/**
 * 消息分项类型：系统 / 动态上下文 / 用户 / 附件 / 模型 / 工具返回。
 *
 * <p>`DYNAMIC_CONTEXT` 是框架每轮插入的那条背景消息（MCP 摘要、技能、记忆正文、任务清单）。
 * 它既不是系统提示词也不是用户原话，框架已把它从 `userTokens` 里摘出来单列 ——
 * 前端必须当成独立分项渲染，混进系统或用户都会让消息构成合计与快照总量对不上。</p>
 */
export type TokenAuditCategoryType =
  | 'SYSTEM'
  | 'DYNAMIC_CONTEXT'
  | 'USER'
  | 'ATTACHMENT'
  | 'AI'
  | 'TOOL';

/** 工具来源分组：普通工具 / MCP / Skill。 */
export type TokenAuditToolGroupKind = 'MCP' | 'SKILL' | 'ORDINARY';

/** 「token 数 + 占比」的最小取值对（工具定义小节等复用）。**原始载荷**，数值可能是字符串。 */
export interface TokenAuditAmountVO {
  /** 该组占用的 token 数。`Long` 可能被序列化成字符串，归一化时统一收敛。 */
  tokens?: TokenAuditNumeric;
  /** 占比（0..1）：分母是**上下文上限**（窗口占用），后端已算好；缺失表示「不知道」。 */
  ratio?: TokenAuditNumeric;
  /**
   * 占比（0..1）：分母是**本次审计的上下文总量**（内部构成）。
   *
   * <p>两份口径的分母不同，同一行两个数不可相加、不可互换：`ratio` 回答「窗口用了多少」，
   * `ratioByTotal` 回答「这一份占了本次发出去的内容多少」。缺失表示框架没测到（老快照没有这个字段），
   * **不等于 0**。</p>
   */
  ratioByTotal?: TokenAuditNumeric;
}

/** 单个工具的 token 占用。 */
export interface TokenAuditToolItemVO {
  tokens?: TokenAuditNumeric;
  /** 工具机器名（如 `search_web`），原样展示，不做展示名映射。 */
  toolName: string;
  /** 入参 token，只读说明字段，不参与任何求和。 */
  argumentTokens?: TokenAuditNumeric;
  /** 出参 token，只读说明字段，不参与任何求和。 */
  outputTokens?: TokenAuditNumeric;
}

/** 工具来源分组（普通工具 / MCP / Skill）。 */
export interface TokenAuditToolGroupVO extends TokenAuditAmountVO {
  /** 分组种类，决定展示文案。 */
  groupKind: TokenAuditToolGroupKind;
}

/** 工具返回消息（TOOL 分项）的二级构成。 */
export interface TokenAuditToolBreakdownVO extends TokenAuditAmountVO {
  /** MCP 工具分组；`null`/`undefined` 表示不存在该来源，不渲染。 */
  mcp?: TokenAuditToolGroupVO | null;
  /** Skill 工具分组；`null`/`undefined` 表示不存在该来源，不渲染。 */
  skill?: TokenAuditToolGroupVO | null;
  /** 普通工具分组；`null`/`undefined` 表示不存在该来源，不渲染。 */
  ordinary?: {items?: TokenAuditToolItemVO[] | null} | null;
}

/** 消息构成里的单个分项（仅包含框架成功给出的 SYSTEM / USER / ATTACHMENT / AI / TOOL）。 */
export interface TokenAuditCategoryVO extends TokenAuditAmountVO {
  /** 分项类型。 */
  type: TokenAuditCategoryType;
  /** 是否可展开（仅 TOOL 分项为 true）。 */
  expandable: boolean;
}

/** 「其他消息」（请求开销）小节。 */
export interface TokenAuditRequestOverheadVO {
  /** 父项总量（= 快照总量 − 消息构成合计）。 */
  tokens?: TokenAuditNumeric;
  /** 父项占上下文上限的比例。 */
  ratio?: TokenAuditNumeric;
  /** 项数，即「其他消息 N 项」里的 N。**必须取此字段，不得用数组长度替代**。 */
  itemCount?: TokenAuditNumeric;
  /** 内核工具定义占用。 */
  toolDefinition?: TokenAuditAmountVO | null;
  /** MCP 工具定义占用。 */
  mcpToolDefinition?: TokenAuditAmountVO | null;
  /** 框架残差（可为负），前端展示为「其它」。 */
  framingResidualTokens?: TokenAuditNumeric;
}
/**
 * 归因明细：**已包含在某个消息分项内部**的二级说明。**原始载荷**。
 *
 * <p>这里的数值不允许参与任何合计：`memoryTokens` 已经算在 DYNAMIC_CONTEXT 分项里，
 * 再加一次就会让「消息构成合计」与快照总量对不上（恒等式当场破）。</p>
 */
export interface TokenAuditContextAttributionVO {
  /** 记忆正文 token（AGENTS.md 正文 + 项目 wiki 索引）；null/undefined 表示后端没给。 */
  memoryTokens?: TokenAuditNumeric;
  /**
   * 动态上下文的按段拆分（MCP / SKILL / MEMORY / TASK）；后端没切段时为空数组。
   *
   * <p>各段之和不等于整块（分词跨段合并、段标题不属于任何一段），因此只作明细，
   * 且 `MEMORY` 段与 `memoryTokens` 同源 —— 渲染时二选一，绝不并排。</p>
   */
  sections?: TokenAuditContextSectionVO[] | null;
  /**
   * 不属于任何一段的剩余部分（整块 − Σ各段），面板展示为「其它」；可能为负数。
   *
   * <p>`null`/`undefined` 表示后端没给（框架没切段或整块未知）——那时整块归「其它」只会误导。</p>
   */
  unattributedTokens?: TokenAuditNumeric;
}

/** 动态上下文的一段（**原始载荷**）：段类 + 该段 token 数。 */
export interface TokenAuditContextSectionVO {
  /** 段类名，取值见 {@link TokenAuditContextSectionKind}；后端可能下发未知段类（整行丢弃）。 */
  kind?: string;
  /** 该段 token；同一段类多块已由后端合并。 */
  tokens?: TokenAuditNumeric;
}


/** 会话级时序与用量汇总（**原始载荷**）：数值可能是字符串，归一化时收敛。 */
export interface SessionTimingStatsVO {
  /** 参与计时的轮次数。 */
  timedTurnCount?: TokenAuditNumeric;
  /** 模型用时累计（毫秒）。 */
  modelMillis?: TokenAuditNumeric;
  /** 平均首 token 延迟（毫秒）；缺失表示没有流式样本，**不是 0**。 */
  avgFirstTokenMillis?: TokenAuditNumeric;
  /** 加权输出速度（tokens/秒），后端已用 Σ输出/Σ生成时长 算好。 */
  tokensPerSecond?: TokenAuditNumeric;
  /** 缓存命中率（0..1）。 */
  cacheHitRatio?: TokenAuditNumeric;
  /** 输出 token 累计。 */
  outputTokens?: TokenAuditNumeric;
  /** 工具调用条数。 */
  toolCallCount?: TokenAuditNumeric;
}

/** 会话用量审计聚合视图对象。**原始载荷**：数值字段可能是字符串。 */
export interface SessionTokenAuditVO {
  /** 会话 ID（雪花 ID，按字符串透传，禁止 Number() 强转）。 */
  sessionId: string;
  /** 采集状态，驱动整块渲染分支。 */
  displayState: TokenAuditDisplayState;
  /** 当前上下文实时总量。 */
  liveTotalTokens?: TokenAuditNumeric;
  /** 当前上下文上限。 */
  liveMaxTokens?: TokenAuditNumeric;
  /** 实时占用比（0..1，后端已算好，前端不得重算）。 */
  liveRatio?: TokenAuditNumeric;
  /** 剩余可用 token。 */
  remainingTokens?: TokenAuditNumeric;
  /** 剩余占比（0..1）。 */
  remainingRatio?: TokenAuditNumeric;
  /** 快照总量。 */
  totalTokens?: TokenAuditNumeric;
  /**
   * 构成口径的分母：框架各估算桶之和，`ratioByTotal` 全部以它为分母。
   *
   * <p>与 `totalTokens` **不同源**，一般也不相等：后者是会话上下文总量，含框架没分桶的请求框架。
   * 缺失表示整份快照没有任何可用估算。</p>
   */
  estimatedTotalTokens?: TokenAuditNumeric;
  /** 快照与实时的差额。 */
  driftTokens?: TokenAuditNumeric;
  /** 采集时刻（ISO 8601，可能是字符串也可能是 epoch 数值）。 */
  capturedAt?: string | number | null;
  /** 采集失败原因（仅 `FAILED` 态有值）。 */
  failReason?: string | null;
  /** 框架成功给出的消息分项。 */
  messages?: TokenAuditCategoryVO[] | null;
  /** 工具返回消息的二级构成。 */
  tools?: TokenAuditToolBreakdownVO | null;
  /** 其他消息（请求开销）。 */
  requestOverhead?: TokenAuditRequestOverheadVO | null;
  /** 归因明细（记忆正文等）；缺失表示后端没给。 */
  contextAttribution?: TokenAuditContextAttributionVO | null;
  /** 会话级时序汇总；缺失 = 本会话还没有任何已计时的轮次。 */
  timing?: SessionTimingStatsVO | null;
}

/* ------------------------------------------------------------------ */
/* 已归一类型：只由 normalizeTokenAuditSnapshot 产出，渲染层唯一消费形状  */
/* ------------------------------------------------------------------ */

/**
 * 「token 数 + 占比」的**已归一**形态：数值字段一律 `number | null`。
 *
 * <p>注意 `tokens` 允许为 `null`（后端没给）而对象本身仍保留 —— 行是否渲染由渲染层的
 * `isRenderableAmount` 判断。这样「分组存在但 token 未知」不会被误当成「分组不存在」，
 * `itemCount` 之类的兄弟字段也不会跟着丢失。</p>
 */
export interface TokenAuditAmount {
  /** 该组占用的 token 数；`null` = 不知道（不是 0）。 */
  tokens: number | null;
  /** 占比（0..1），分母是上下文上限；`null` = 不知道。 */
  ratio: number | null;
  /** 占比（0..1），分母是本次上下文总量；`null`/缺失 = 不知道（不是 0，老快照没有这一项）。 */
  ratioByTotal?: number | null;
}

/** 单个工具的 token 占用（已归一）。 */
export interface TokenAuditToolItem {
  tokens: number | null;
  /** 工具机器名。 */
  toolName: string;
  /** 入参 token；`null` = 不知道。 */
  argumentTokens: number | null;
  /** 出参 token；`null` = 不知道。 */
  outputTokens: number | null;
}

/** 工具来源分组（已归一）。 */
export interface TokenAuditToolGroup extends TokenAuditAmount {
  /** 分组种类。 */
  groupKind: TokenAuditToolGroupKind;
}

/** 工具返回消息的二级构成（已归一）。 */
export interface TokenAuditToolBreakdown extends TokenAuditAmount {
  /** MCP 分组；`null` = 该来源不存在。 */
  mcp: TokenAuditToolGroup | null;
  /** Skill 分组；`null` = 该来源不存在。 */
  skill: TokenAuditToolGroup | null;
  /** 普通工具分组；`null` = 该来源不存在。 */
  ordinary: {items: TokenAuditToolItem[] | null} | null;
}

/** 消息构成里的单个分项（已归一）。 */
export interface TokenAuditCategory extends TokenAuditAmount {
  /** 分项类型。 */
  type: TokenAuditCategoryType;
  /** 是否可展开（仅 TOOL 分项为 true）。 */
  expandable: boolean;
}

/** 「其他消息」（请求开销）小节（已归一）。 */
export interface TokenAuditRequestOverhead {
  /** 父项总量（= 快照总量 − 消息构成合计）；null 表示未知。 */
  tokens: number | null;
  /** 父项占上下文上限的比例（后端算好，前端不做除法）；null 表示未知。 */
  ratio: number | null;
  /** 「其他消息 N 项」里的 N（取后端字段，不用数组长度替代）。 */
  itemCount: number | null;
  /** 内核工具定义占用。 */
  toolDefinition: TokenAuditAmount | null;
  /** MCP 工具定义占用。 */
  mcpToolDefinition: TokenAuditAmount | null;
  /**
   * 框架残差（合并计数与分开计数的分词差异，**可为负**）。
   *
   * <p>展示为「其它」+ 说明气泡，不直接暴露内部术语。null 表示未知。</p>
   */
  framingResidualTokens: number | null;
}

/**
 * 会话用量审计聚合视图对象（**已归一**）。
 *
 * <p>渲染层只认这个类型：所有数值字段都是 `number | null`，`sessionId` 永远是字符串
 * （雪花 ID 不得转数值）。它只能由 `normalizeTokenAuditSnapshot` 产出。</p>
 */
/**
 * 归因明细（**已归一**）。
 *
 * <p>它是「某个分项内部的构成说明」，不是独立开销：`memoryTokens` 已含在 DYNAMIC_CONTEXT
 * 分项内，既不加进消息构成合计，也不参与 `total = messages + requestOverhead`。</p>
 */
export interface TokenAuditContextAttribution {
  /** 记忆正文 token；null = 不知道（不是 0）。 */
  memoryTokens: number | null;
  /**
   * 动态上下文的按段拆分；`null` = 后端没给（框架没切段/历史快照），**不是「各段为 0」**。
   *
   * <p>只保留已知段类（MCP / SKILL / SKILL_BODY / MEMORY / DEFERRED_TOOLS / TASK），未知段类整行丢弃；同一段类只留一条。</p>
   */
  sections: TokenAuditContextSection[] | null;
  /**
   * 不属于任何一段的剩余部分（整块 − Σ各段），展示为「其它」行；`null` = 不知道（不是 0）。
   *
   * <p>由后端减法派生，前端不做这个减法（渲染铁律 3）。可能为负数，负值照常渲染。</p>
   */
  unattributedTokens: number | null;
}

/** 动态上下文的一段（**已归一**）。 */
export interface TokenAuditContextSection {
  kind: TokenAuditContextSectionKind;
  /** 该段 token；null = 不知道（不是 0）。 */
  tokens: number | null;
}

/**
 * 动态上下文的段类，与框架 `ContextSectionKind` 同名。
 *
 * <p>{@code MEMORY} 与 {@code contextAttribution.memoryTokens} 同源，渲染时二选一。</p>
 */
export type TokenAuditContextSectionKind = 'MCP' | 'SKILL' | 'SKILL_BODY' | 'MEMORY' | 'DEFERRED_TOOLS' | 'TASK';

/**
 * 会话级时序汇总（**已归一**）。
 *
 * <p>比率与平均由后端算好，前端只格式化显示；`null` = 没有可用样本（例如全程非流式就没有
 * 首字延迟），与 0 语义相反，对应行整行不渲染。</p>
 */
export interface SessionTimingStats {
  /** 参与计时的轮次数。 */
  timedTurnCount: number | null;
  /** 模型用时累计（毫秒）。 */
  modelMillis: number | null;
  /** 平均首 token 延迟（毫秒）。 */
  avgFirstTokenMillis: number | null;
  /** 加权输出速度（tokens/秒）。 */
  tokensPerSecond: number | null;
  /** 缓存命中率（0..1）。 */
  cacheHitRatio: number | null;
  /** 输出 token 累计。 */
  outputTokens: number | null;
  /** 工具调用条数。 */
  toolCallCount: number | null;
}

export interface SessionTokenAuditSnapshot {
  /** 会话 ID（字符串，雪花精度安全）。 */
  sessionId: string;
  /** 采集状态。 */
  displayState: TokenAuditDisplayState;
  /** 当前上下文实时总量。 */
  liveTotalTokens: number | null;
  /** 当前上下文上限。 */
  liveMaxTokens: number | null;
  /** 实时占用比（0..1）。 */
  liveRatio: number | null;
  /** 剩余可用 token。 */
  remainingTokens: number | null;
  /** 剩余占比（0..1）。 */
  remainingRatio: number | null;
  /** 快照总量。 */
  totalTokens: number | null;
  /** 构成口径分母（框架估算总量）；null = 整份快照没有可用估算。 */
  estimatedTotalTokens: number | null;
  /** 快照与实时的差额。 */
  driftTokens: number | null;
  /** 采集时刻（ISO 字符串或 epoch 数值，原样保留，由展示层解析）。 */
  capturedAt: string | number | null;
  /** 采集失败原因。 */
  failReason: string | null;
  /** 消息构成分项。 */
  messages: TokenAuditCategory[] | null;
  /** 工具返回消息的二级构成。 */
  tools: TokenAuditToolBreakdown | null;
  /** 其他消息（请求开销）。 */
  requestOverhead: TokenAuditRequestOverhead | null;
  /** 归因明细（记忆正文等）；null = 后端没给该小节。 */
  contextAttribution: TokenAuditContextAttribution | null;
  /** 会话级时序汇总；null = 还没有已计时的轮次（整块不渲染）。 */
  timing: SessionTimingStats | null;
}
