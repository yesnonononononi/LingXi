import type {ResponseMetrics, TokenInfo} from './Event';
import type {ModelCapability, ModelProtocol} from '../utils/modelCapabilities';
import type {ResponsePosition} from '../utils/responseOrder';
import type {TurnFileChangeVO, TurnViewVO} from './block';
import type {ChatInputSchema} from './chatInputSchema';
import type {BrowserSettings} from './browserSettings';
import type {CollectUrl} from './collectUrl';
import type {TranscriptionMode} from '../utils/enum';

/** 消息角色定义 */
export type MessageRole = 'user' | 'assistant' | 'system';

/** 思维链步骤接口 */
export interface ThoughtStep extends ResponsePosition {
  id: string;
  title: string;          // 步骤名称，如 "检索知识库", "Thought for"
  content: string;        // 步骤详细思考内容
  status: 'running' | 'success' | 'failed';
  durationMs?: number;    // 后端执行耗时
  order?: number;         // 执行时间线顺序
  timestamp?: number;
}

/**
 * 一次编辑覆盖的行号区间（行号从 1 起，`0` 表示该侧不存在）。
 *
 * <p>正交口径与后端 `FileEditorResult.ContentInfo` 一致：REPLACE 双侧都有；
 * DELETE 只有旧侧；INSERT 与新建文件只有新侧。前端据此直接给 diff 行标号，
 * 不需要回取全文或再算一次差异。</p>
 */
export interface EditLineRange {
  oldStartLine?: number;
  oldEndLine?: number;
  newStartLine?: number;
  newEndLine?: number;
}

/** Agent 工具调用日志 */
export interface ToolCallTrace extends ResponsePosition, EditLineRange {
  id: string;
  /** 多处编辑时每处的行号区间，与入参 `edits` 按下标对应；单处编辑为空，以外层四个行号为准。 */
  editRanges?: EditLineRange[];
  /** 权威工具块版本；框架事件不携带持久化版本。 */
  version?: number;
  toolName: string;          // 工具名称，如 "execute_command", "search_wiki", "read_file"
  query?: string;            // 调用输入参数
  args?: any;                // 结构化输入参数对象
  result?: string;           // 工具返回的原始数据或状态
  /**
   * 执行状态。`calling` 为本地「已请求、等待结果」态；其余来自
   * `utils/toolMeta.ts#resolveToolExecutionStatus` 的四态映射（success/failed/pending/unknown）。
   * `pending` 表示挂起待人工决策，`unknown` 表示状态未知 —— 二者**不得**显示为成功或失败。
   */
  status: 'calling' | 'success' | 'failed' | 'pending' | 'unknown';
  description?: string;      // 描述或操作意图，如 "List top-level files in workspace"
  target?: string;           // 目标文件或参数，如 "README.md"
  command?: string;          // 终端命令详情
  workDir?: string;          // 工作空间或目录名
  category?: string;         // 分类：执行命令 / 读取 / 写入 / 思考 / 子代理
  subAgentId?: string | number;   // 子代理 ID
  subAgentName?: string;         // 子代理名称，如 "数学专家 (MathSpecialist)"
  subSessionId?: string | number;// 关联的子会话 ID
  subTask?: string;              // 委派的具体任务描述
  subPrompt?: string;            // Commander 提供的补充提示词
  plusLines?: number;            // 文件变更添加行数 (+N)
  minusLines?: number;           // 文件变更删除行数 (-N)
  /**
   * 流式累积的工具参数原文（仅 PREPARE 阶段用）。
   *
   * <p>用于在参数还没生成完时算实时 `+N/−M`：`query` 只放完整入参，不能拿来当累积缓冲，
   * 否则半截参数会被当成完整参数展示。完整入参到达后它只作历史，不再参与渲染。</p>
   */
  streamArgs?: string;
  /**
   * 仅收到 TOOL_CALL_PREPARE（参数流式生成中、尚未真正进入 TOOL_CALL / 落盘）的草稿标记。
   *
   * <p>一旦收到 TOOL_CALL、TOOL_COMPLETED 或持久化工具块，会通过 {@code delete} 清除此键
   * （不留 {@code undefined}，保持实时与历史对象形状一致）。挂起时仍带此标记的条目会被撤下。</p>
   */
  preparing?: true;
  /**
   * 运行中命令输出的累积文本（仅前台终端命令流式期间存在）。
   *
   * <p>与 `result` 分开：`result` 只在 TOOL_COMPLETED 时一次性写入权威全文，
   * 这里装的是运行中的增量。终态到达后以 `result` 为准，本字段不再参与渲染。</p>
   */
  liveOutput?: string;
  /** 产生该次编辑的执行标识；预览面板撤销要按它定位记录分区。 */
  executionId?: string;
  recordId?: string;             // 文件记录标识，差异与撤销都按它取
  /** 命令退出码（后端 `_meta.commandOutput` 权威下发）；缺省 = 无此信息，不等于 0。 */
  exitCode?: number;
  /** 命令输出是否被预算截断（权威下发）；文本标记只作历史数据的兜底。 */
  outputTruncated?: boolean;
  /** 是否来自外部 ACP 代理的工具调用（避免同名外部工具被前端误当成内置工具渲染）。 */
  isExternal?: boolean;
  displayIndex?: number;         // 团队协同成员显示序号 (1-indexed)
  order?: number;                // 执行时间线顺序
  timestamp?: number;
}

/**
 * 轮次 Token 统计信息。
 *
 * <p>真源在 `types/Event.ts`（与终结事件的 {@code tokenInfo} 同形，避免两处漂移）；此处仅转发，
 * 供会话 / 轮次实体引用。null = 未采集（≠ 0）。</p>
 */
export type { TokenInfo };

/** 文件编辑记录（来源：TOOL_COMPLETED 事件的 metaData.fileEdit，由后端 edit_file 工具写入） */
export interface FileEditRecord extends EditLineRange {
  turnId?: string;
  recordId?: any;
  filePath: string;
  oldContent?: string;
  newContent?: string;
  plusLines?: number;
  minusLines?: number;
}

/** 上下文窗口用量及压缩指标 (对应后端 ContextUpdateEvent) */
export interface ContextUsageData {
  phase?: 'UPDATE' | 'SQUEEZE_STARTED' | 'SQUEEZE_COMPLETED' | string;
  /** 产生该事件的压缩档位；SNAPSHOT 快照与纯用量遥测（UPDATE）不带 */
  band?: 'PRUNE' | 'SUMMARY' | string;
  tokenCount?: number;
  maxTokens?: number;
  ratio?: number;
  message?: string;
}

export interface AiMessageItem extends ResponsePosition {
  id?: string;
  text?: string;
  thinking?: string;
  timestamp?: number;
  order?: number;
}

/**
 * 执行时序时间线单项 (按时间线交替排列思考与工具调用)。
 *
 * <p>{@code prompt_card} 是「用户可操作项」：PLAN / CHOICE / COMMAND 三类 PROMISE 卡片。
 * 它虽与思考、工具共用同一时序集合，但**必须在过程折叠区之外**渲染 —— 否则用户可操作项会被
 * 吞进「已思考并调用 N 个工具」大框里，折叠起来就再也点不到按钮。卡片数据用 {@code ToolCallVO}
 * （卡片唯一权威数据源），渲染时再映射为 {@link PromptCardData}。</p>
 */
export interface ProcessTimelineItem extends ResponsePosition {
  id: string;
  type: 'thought' | 'intermediate_ai' | 'tool' | 'prompt_card';
  order: number;
  step?: ThoughtStep;
  message?: AiMessageItem;
  tool?: ToolCallTrace;
  /** 互动卡片载荷（仅 type==='prompt_card' 时有值） */
  card?: ToolCallVO;
}

/** 缺口后的片段等待前文，不提前拼出错误文本。 */
export interface ResponseTextBuffer extends ResponsePosition {
  imageUrls?: string[];
  kind: 'TEXT' | 'THINKING';
  text: string;
  pending: Record<number, string>;
  complete: boolean;
  /** 正文归属：true=正文区，false=过程区；由后端唯一判定，缺失表示尚未确定 */
  isBody?: boolean;
  /** 是否已在过程区渲染过；升级为正文时据此抑制首包重播淡入，避免闪烁 */
  renderedInProcess?: boolean;
  order?: number;
}

/** 输入只更新这份状态，组件使用的数组统一从这里派生。 */
export interface TurnRenderState {
  /** 历史与 SSE 共用已接受版本，随轮次状态一并保留或作废。 */
  viewVersion?: number;
  /** 当前正文是否由过程区文本升级而来（已展示过的内容不再重播首包渐显） */
  bodyPromotedFromProcess?: boolean;
  texts: Record<string, ResponseTextBuffer>;
  tools: Record<string, ToolCallTrace>;
  rejectedResponses?: Record<string, true>;
}

/**
 * 模型调用失败后、下一次尝试开始前的等待标记（`INVOKE_RETRY` 的展示态）。
 *
 * <p><b>它只是实时提示，不是权威事实</b>：不进轮次视图，刷新即消失；轮次是否还在跑由执行事件
 * 与 {@code TurnViewVO.status} 决定。任何渲染方都只能把它当成「一行提示」，不得据此改变气泡的
 * 终态、正文归属或用量统计。</p>
 *
 * <p>{@code retryDelay} 恒为毫秒（框架契约 {@code TimeUnit.MILLISECONDS}），展示格式化集中在
 * {@code views/chat/modelRetryStatus.ts}，禁止各渲染点各写一套单位换算。</p>
 */
export interface ModelRetryState {
  /** 被放弃的那次尝试的响应 id（雪花字符串，用于判定尝试新旧） */
  responseId: string;
  /** 第几次重试，从 1 开始 */
  retryCount: number;
  /** 下一次尝试开始前的等待时长（毫秒） */
  retryDelay: number;
  /** 接收事件时换算出的单调时钟截止点，供各视图共享。 */
  retryAt: number;
}

/** 单条消息接口 (支持多分支对话) */
export interface MessageAttachment {
  id: string;
  name: string;
  extension: string;
  kind?: 'image' | 'document' | 'text';
  mime?: string;
  sizeBytes: number;
  pageCount?: number | null;
}

export interface ChatMessage {
  responseImageUrls?: string[];
  id: string;
  /** 服务端用户消息主键；展示气泡 ID 不可用于历史重发。 */
  serverMessageId?: string | null;
  /** 来自轮次视图的委派身份，首帧渲染时摘要可能尚未到达。 */
  parentTurnId?: string | null;
  role: MessageRole;
  content: string;
  timestamp: number;
  turnState?: TurnRenderState;

  /**
   * 产生本条消息的业务轮次 id（字符串；**旧数据为 null = 归属未知**）。
   *
   * <p>回答组以 turnId 为唯一键：同 turnId 的连续消息归为同一组，
   * turnId 变化必须拆组，绝不能跨轮次合并；null 的旧数据按 USER 边界降级，
   * 且**不得伪造任何统计**。</p>
   */
  turnId?: string | null;

  /**
   * 本条消息所属轮次的**后端权威状态**（逐条下发，不是整会话状态）。
   *
   * <p>由轮次视图投影（`TurnViewVO.status`）与实时终结事件写入，是「这一轮到底收尾没有」的唯一
   * 权威来源。{@code undefined} = 未知（旧数据 / 本地乐观气泡），此时渲染层才允许退化成推断。</p>
   *
   * <p><b>为什么必须逐条带</b>：会话级的运行态（`session.runStatus`）在「上一轮刚收尾 →
   * 下一轮接管」的窗口里一直是运行中，用它推断单条消息是否收尾，会把已收尾的轮次底栏藏起来。</p>
   */
  turnStatus?: ChatTurn['status'];

  /**
   * 「未发送」标记：受理被拒（单飞校验 / 前置校验 / 网络失败等）的本地乐观气泡。
   *
   * <p>这类消息**后端根本不存在**（不在 transcript、也不在模型上下文），turnId 恒为 null。
   * 标记出来是为了不把一条幽灵呈现成「已发送」——界面必须恒定基于权威事实；
   * 用户可据此重发，或刷新页面让它消失。</p>
   */
  unsent?: boolean;
  isResumeSupplement?: boolean;

  // 消息模型标识
  model?: string;
  thoughtSteps?: ThoughtStep[];     // 思维链思考轨迹
  toolCalls?: ToolCallTrace[];       // 工具调用日志
  /**
   * 互动卡片（PLAN / CHOICE / COMMAND 等 PROMISE 工具调用）。
   *
   * <p>权威数据源是 {@link ToolCallVO}；历史路径由 TOOL 行携带的聚合 VO 还原，实时路径由
   * `ToolCallAPI.find(toolCallId)` 拉取。卡片是用户可操作项，渲染在过程折叠区之外。</p>
   */
  promptCards?: ToolCallVO[];
  aiMessages?: AiMessageItem[];      // 运行时收到的所有 AI 轮次消息
  fileEdits?: FileEditRecord[];      // 文件修改记录
  /**
   * 「本轮改动」清单：由轮次视图（{@code TurnViewVO.fileChanges}）投影而来，随视图同帧到达。
   *
   * <p>卡片只读这一份数据，不再挂载后单独请求汇总 —— 那会让清单迟到、列表高度二次增长。</p>
   */
  turnFileChanges?: TurnFileChangeVO[];
  /** 本轮受理时生效的会话目标 ID；缺省 = 没有目标。 */
  goalId?: string;
  /** 用户消息的结构化输入 Schema（代码行评论、图片截取评论等）。 */
  inputSchemas?: ChatInputSchema[];
  contextUsage?: ContextUsageData;   // 上下文用量与压缩状态
  isCompressingContext?: boolean;    // 是否正在压缩上下文中
  modelRetry?: ModelRetryState;
  isThinking?: boolean;              // 是否正在思考中
  isExploring?: boolean;             // 是否正在探索中（发送消息到第一个工具调用之间）
  isComplete?: boolean;              // 会话/轮次是否已结束
  isSuspended?: boolean;             // 是否处于协作式暂停/挂起等待中
  /**
   * 本组被用户停止（EXECUTION_CANCELLED / 快照 status=CANCELLED）。
   *
   * <p>停止发生在模型首个 token 之前时，这一组既没有正文也没有工具 —— 若不做标记，
   * 界面上用户气泡下面空无一物，看起来像回答丢了。由渲染层据此给出「已取消」行。</p>
   */
  cancelled?: boolean;
  /**
   * 本组以失败结束（快照 status=FAILED / EXECUTION_FAILED）。
   *
   * <p>失败原因在 {@code turn.errorReason}，**不写进 content**：空失败轮没有正文块，
   * 一旦后续投影重算正文就会把拼进去的原因抹掉（历史缺陷）。渲染层据此给出「已失败」行。</p>
   */
  failed?: boolean;
  durationMs?: number;               // 轮次总耗时毫秒
  /**
   * 实时流送来的失败原因（EXECUTION_FAILED 的 {@code errMsg}）。
   *
   * <p>只在权威轮次摘要还没到时兜底：展示位置是终态说明行，**不写进 content**；
   * 摘要一到即以 {@code turn.errorReason} 为准。
   */
  sendError?: string;
  /**
   * 旧数据合成的失败气泡：{@code content} 装的只是失败原因副本，不是模型输出。
   *
   * <p>由 {@code synthesizeFailedTurnBubbles} 置位（会话导出仍需要这段文字）。渲染层据此跳过正文区，
   * 让失败原因只由终态说明行呈现 —— 不拿 content 与说明行比字符串，避免两份归一化口径不等时重影。</p>
   */
  failureNoticeBody?: boolean;
  tokens?: number;                   // 消耗 token 数
  tokenInfo?: TokenInfo;             // 真实 token 计数明细
  /**
   * 本轮模型调用的时序（来自 AI_MESSAGE 的 {@code metrics}）。
   *
   * <p>轮次终态快照到达前，气泡靠它显示「多久、多快」；快照到达后以轮次为准
   * （轮次含该轮所有模型调用的累加）。缺失表示未采集到。</p>
   */
  roundMetrics?: ResponseMetrics;
  imageUrl?: string;                 // 用户上传/携带的图片 URL 或 Base64 Data URL
  imageUrls?: string[];
  attachments?: MessageAttachment[]; // 用户上传/引用的文件附件元数据（PDF / Office / 文本）
}

/** 聊天会话接口 */
export interface ChatSession {
  renderStatus?: SessionVO['renderStatus'];
  isRead?: boolean;
  /** 是否置顶（后端 ORDER BY 最前一级）；子会话继承所属根会话。 */
  isPinned?: boolean;
  /**
   * 是否草稿会话：点「新会话」建出、还没发过首条消息。侧栏不显示它，
   * 首条消息受理成功后置 false（后端同时清 {@code draft_key}），会话才进列表。
   */
  isDraft?: boolean;
  version?: string;
  id: string;
  historyRevision?: string;
  invalidatedTurnIds?: Set<string>;
  title: string;
  createdAt: number;
  /** 最后活动时间（毫秒）：取后端 {@code lastActivityTime}，侧栏「多久没动过」标签的口径。 */
  lastActivityAt: number;
  modelId: string | number;          // 绑定的模型配置
  activeTools: string[];             // 开启的工具列表
  messages: ChatMessage[];
  workspaceId?: number | string;     // 关联的工作空间书签ID（桌面端 UI 展示用）
  cwd?: string | null;               // 会话实际运行的规范化物理工作目录（工作树会话指向工作树路径）
  projectDir?: string | null;        // 会话逻辑归属的项目目录（普通会话默认同 cwd，工作树会话指向原项目目录）
  workDir?: string;                  // 工作目录 (workDir)
  teamId?: string | null;            // 绑定的协作团队 ID（未绑定为 null；后端 JSON 序列化为字符串）
  executorAgentId?: string | null;   // 本会话的单 Agent 执行体（未绑定为 null）
  executorAgentName?: string | null; // 执行体展示名（后端批量装配，缺失则界面自行回落）
  /** 外部 ACP 节点标识；非空表示该会话由外部 ACP 智能体驱动（侧栏外部会话标识的唯一判据）。 */
  externalPeerKey?: string | null;
  agentId?: number | string;         // 关联的 Agent ID
  rootSessionId?: number | string;   // 关联的根会话 ID
  /** 会话来源：USER（普通交互会话）/ SCHEDULED（定时任务审计会话）/ SIDE（侧栏聊天会话）。 */
  source?: 'USER' | 'SCHEDULED' | 'SIDE';
  /** 所属定时任务 ID（仅 SCHEDULED 会话非空）。 */
  scheduledTaskId?: string | null;
  /** 分叉来源会话 id；缺省表示不是分叉会话（侧栏分叉标识的唯一判据）。 */
  branchSourceSessionId?: number | string | null;
  /** 侧栏聊天依附的来源会话 id；缺省表示不是侧栏会话（侧栏只能从来源会话的入口找回）。 */
  sideSourceSessionId?: number | string | null;
  /** 是否存在正在运行的依附侧栏会话（由应用级状态流聚合，供侧栏展示旁路运行态）。 */
  hasRunningSideChat?: boolean;
  runStatus?: SessionVO['runStatus'];
  lastOutcome?: SessionVO['lastOutcome'];
  hasMoreMessages?: boolean;         // 游标分页：是否还有更多消息
  nextMessageCursor?: string | null; // 游标分页：下一页游标
  subSessions?: SubSessionVO[];      // 团队模式下委派产生的子会话列表
  /**
   * 本会话已加载的业务轮次摘要表：键 = turnId 字符串。
   *
   * <p>由消息分页接口每页额外返回的 turns 字典逐页 union 合并（键为 turnId，
   * 后到的覆盖先到的 —— 更新的快照更准确）。缺失或空对象表示本会话暂无轮次摘要
   * （旧数据 / 未采集），**不是**「用量为 0」。</p>
   */
  turns?: Record<string, ChatTurn>;
  /**
   * 本会话已加载的**块视图**表：键 = turnId 字符串。
   *
   * <p>与 {@link turns} 同级、同来源（消息分页接口每页额外返回的 turnViews 字典逐页合并，
   * 后到的覆盖先到的）：{@code turns} 管统计/状态元数据，本字段管**块内容与顺序**。
   * 翻页 / 对账重新聚合时必须把它一起传进去，否则同一轮的气泡会退回前端自造顺序。</p>
   */
  turnViews?: Record<string, TurnViewVO>;
  /** 上下文用量快照（最近一次终结执行回写，随 tree/detail 下发）；详见 SessionVO 同名字段。 */
  contextTokenCount?: number | null;
  contextMaxTokens?: number | null;
  contextRatio?: number | null;
}


/**
 * 子会话展示态：由后端 runStatus + lastOutcome 派生，前端不再接收后端生命周期枚举。
 * 唯一定义处；映射函数见 {@link ./utils/subSessionStatus}。
 */
export type SubItemStatus = 'running' | 'suspended' | 'completed' | 'failed' | 'cancelled' | 'idle' | 'unknown';

/** 子会话 = 会话树里除根会话外的节点；沿用旧命名，各展示组件无需改动 */
export interface SubSessionVO extends Omit<SessionVO, 'isRead' | 'version' | 'renderStatus'> {
  isRead?: boolean;
  version?: string;
  renderStatus?: SessionVO['renderStatus'];
  /** 是否存在正在运行的依附侧栏会话（由应用级状态流聚合）。 */
  hasRunningSideChat?: boolean;
  // 前端补充的展示数据，不属于后端会话元数据。
  agentName?: string;
  agentDescription?: string;
  task?: string;
  messages?: ChatMessage[];
  /** 本子会话已加载的轮次摘要表（键 = turnId），由消息分页接口逐页 union 合并；语义同 {@link ChatSession.turns}。 */
  turns?: Record<string, ChatTurn>;
  /** 本子会话已加载的块视图表（键 = turnId），逐页合并；语义同 {@link ChatSession.turnViews}。 */
  turnViews?: Record<string, TurnViewVO>;
}

/** 会话树 (对应后端 SessionTreeVO)：平铺列表 + 真正的根会话 id */
export interface SessionTreeVO {
  rootSessionId: string | number;
  sessions: SessionVO[];
}

/** 模型配置接口 (对齐后端真实模型配置列表) */
export interface ModelConfig {
  id: string | number;
  name: string;
  modelName?: string;
  description?: string;
  baseUrl?: string;
  apiKey?: string;
  /** 所属提供商预设（聚合自 provider_config）；上拉框按它分组 */
  providerConfigId?: string | number | null;
  providerName?: string | null;
  providerIcon?: string | null;
}

/** 后端 ModelConfigVO 领域实体 */
export interface ModelConfigVO {
  useProvider: boolean;
  vision: boolean;
  id?: number | string;
  modelName?: string;
  /** 实际请求地址：跟随提供商时为按当前配置解析出的结果，不是模型上的副本 */
  baseUrl?: string | null;
  /** 端点是否跟随提供商实时解析（模型未保存副本） */
  followProviderEndpoint?: boolean;
  /** 前 20% + *** + 后 20% 的只读展示值，不可作为新密钥提交 */
  apiKey?: string;
  /** 密钥是否已配置（三态展示：已配置 / 未配置） */
  credentialConfigured?: boolean;
  /** 旧记录里的框架 provider 名，只用于回填用途；路由按 protocol 走 */
  provider?: string;
  /** 接口用途：文本 / 生图 / 语音合成 / 语音转写；与模型名一起构成模型行的身份 */
  capability?: ModelCapability;
  /** 线路协议：决定框架用哪套实现发请求，空按 OpenAI 兼容处理 */
  protocol?: ModelProtocol | null;
  /** 所属提供方 ID；空表示未归属，提供方删除后仍保留原 ID。 */
  providerConfigId?: string | number | null;
  /** 聚合自 provider_config 的展示名/图标，分组与徽章都用它 */
  providerName?: string | null;
  providerIcon?: string | null;
  /** 已脱敏的模型级请求头覆盖；敏感头值恒为 MODEL_HEADER_MASKED_VALUE */
  headers?: Record<string, string> | null;
}

/** 提供商配置预设（后端 ProviderConfigVO） */
export interface ProviderConfigVO {
  id: string | number;
  name: string;
  /** 内置图标 key、emoji 或图片 URL */
  icon?: string | null;
  baseUrl?: string | null;
  /** 掩码展示值，不可作为新密钥提交 */
  apiKey?: string | null;
  sortOrder?: number | null;
  credentialConfigured?: boolean;
  /** 已脱敏的提供商级请求头；敏感头值恒为 MODEL_HEADER_MASKED_VALUE */
  headers?: Record<string, string> | null;
}

/** 提供商 + 模型聚合分组（后端 ProviderModelGroupVO） */
export interface ProviderModelGroupVO {
  /** 空 = 未分组 */
  providerConfigId?: string | number | null;
  providerName?: string | null;
  providerIcon?: string | null;
  baseUrl?: string | null;
  modelCount: number;
  models: ModelConfigVO[];
}

/** 提供商新增/更新载荷 */
export interface ProviderConfigPayload {
  id?: number | string;
  name: string;
  icon?: string | null;
  baseUrl?: string | null;
  /** 留空 = 保留已有密钥 */
  apiKey?: string | null;
  sortOrder?: number | null;
  /** 自定义请求头；不传或值为掩码表示「不改动」，空对象表示清空 */
  headers?: Record<string, string>;
}

/**
 * 聚合工具调用视图（对应后端 ToolCallVO）—— 卡片唯一权威数据源。
 *
 * <p>`id`/`conversationId`/`sessionMessageId`/`executionId` 均为字符串
 * （后端 JsonConfig 全局 Long→String）；`content`/`rawInput`/`rawOutput`/`metaData`
 * 后端已解析为对象，前端直接用。</p>
 */
export interface ToolCallVO {
  id?: string;
  conversationId?: string;
  sessionMessageId?: string;
  executionId?: string;
  version?: string;
  allowedActions?: Array<'APPROVE' | 'REJECT' | 'ANSWER'>;
  unavailableReason?: string;
  /** 原始工具名（仅展示，不作卡片判别依据） */
  toolName?: string;
  /** 调用类型：PROMISE（人工在环）/ EXECUTE（框架直通） */
  type?: 'PROMISE' | 'EXECUTE' | string;
  /** 生命周期：pending / in_progress / completed */
  status?: 'pending' | 'in_progress' | 'completed' | string;
  /** 卡片标题 */
  title?: string;
  /** 多态内容块：{kind:'PLAN'|'CHOICE'|'COMMAND'|'FILE_WRITE'|'BROWSER'|'BROWSER_WAIT_USER', ...} */
  content?: any;
  /** 输入载荷：{args, answers?} */
  rawInput?: any;
  /** 输出载荷：{outcome, answer?, stdout?, exitCode?, reason?} */
  rawOutput?: any;
  /** 扩展元数据 _meta */
  metaData?: any;
  /**
   * 后端 `isUnresolved()`：`type==='PROMISE' && status!=='completed'`（未终结即 true），
   * **PREPARING / IN_PROGRESS 也是 true** —— 语义是「未终结」，不是「可审批」。
   * 可审批判定看 {@link PromptCardData.pending}（= `type==='PROMISE' && status==='pending'`）。
   */
  pending?: boolean;
  createdAt?: string | number;
  updatedAt?: string | number;
}

/** 计划书内嵌待拍板项 */
export interface PlanDecisionItem {
  id: string;
  question: string;
  options: string[];
}

/**
 * 互动卡片展示数据（由 {@link ToolCallVO} 映射而来，供卡片组件消费）。
 *
 * <p>契约来源：后端 {@code content} 多态块 + {@code raw_output} 结论。所有字段都由
 * {@code utils/toolCallCard.ts#toPromptCardData} 从权威 {@link ToolCallVO} 派生，
 * 卡片组件**不得**再自行解析 {@code content}。</p>
 */
export interface PromptCardData {
  /**
   * 卡片形态：`PLAN` / `CHOICE` / `COMMAND` / `FILE_WRITE` / `BROWSER` / `BROWSER_WAIT_USER`（= `toolCall.content.kind`）。
   * `UNAVAILABLE` 表示 `content.kind` 缺失/非法（后端 `fromName()` 识别不了返回 `null`），
   * 渲染为「状态不可用」，**绝不**回落成 `COMMAND`（否则语义未知的卡片会被渲染成带「批准并执行」按钮的命令审批卡）。
   */
  kind: 'PLAN' | 'CHOICE' | 'COMMAND' | 'FILE_WRITE' | 'BROWSER' | 'BROWSER_WAIT_USER' | 'UNAVAILABLE';
  /** 决策锚点：tool_call.id / 模型 call_id */
  toolCallId: string;
  /** 归属会话（= session.id）；提交决策时回传 */
  conversationId?: string;
  /** 卡片标题（PLAN 计划标题 / CHOICE 问题 / COMMAND 命令审批） */
  title: string;
  /** 卡片正文：PLAN 为计划书 Markdown；CHOICE 为问题正文；COMMAND 为命令；BROWSER 为待批准的敏感动作名 */
  content: string;
  /** PLAN：可选的一行摘要（content.summary） */
  summary?: string;
  /** PLAN：内嵌待拍板项（content.decisions） */
  decisions?: PlanDecisionItem[];
  /** PLAN：已提交的待拍板项答案映射（raw_output.decisionAnswers） */
  decisionAnswers?: Record<string, string>;
  /** CHOICE：候选答案；空数组表示只需自由输入 */
  options?: string[];
  /** COMMAND：执行工作目录 / shell 类型 / 原始命令 */
  workDir?: string;
  shell?: string;
  command?: string;
  /** COMMAND：模型声明的命令意图（content.intention，后端从 args 提取；缺失时无此键） */
  intention?: string;
  /** FILE_WRITE：待改动的工作区外路径（content.path，模型原始 arg） */
  path?: string;
  /** BROWSER：敏感动作的目标摘要（content.target，目标元素描述或脚本正文） */
  target?: string;
  /** 生命周期：pending / in_progress / completed */
  status: 'preparing' | 'pending' | 'in_progress' | 'completed';
  version?: string;
  allowedActions?: Array<'APPROVE' | 'REJECT' | 'ANSWER'>;
  unavailableReason?: string;
  /** ★ 唯一可审批判定（后端权威）：type==='PROMISE' && status==='pending' */
  pending: boolean;
  /** 结论/异常（raw_output.outcome）：APPROVED/REJECTED/ANSWERED/CANCELLED/SUCCEEDED/FAILED/TIMED_OUT */
  outcome?: string;
  /** 已决断时的用户答复原文 */
  answer?: string;
  /** COMMAND 批准后的命令输出 */
  stdout?: string;
  exitCode?: number;
  /** tool_call 缺行 / content 解析失败时的诚实降级标记 */
  unavailable?: boolean;
}

/** 模型请求视图里的工具调用（对应后端 ModelToolCallVO：{id,name,arguments}） */
export interface ModelToolCallVO {
  id?: string;
  name?: string;
  /** 调用参数：JSON 字符串 */
  arguments?: string;
}

/**
 * 一个业务轮次的摘要（对应后端 ChatTurnVO）。
 *
 * <p><b>一个轮次 = 一次用户请求</b>：主会话中一次新提问；子会话中一次新委派。
 * 审批后继续、暂停后恢复都**沿用同一个 turnId**，SSE 重新订阅**不创建**新轮次。
 * 子 Agent 委派产生的轮次通过 `parentTurnId` 指向发起委派的主轮次。</p>
 *
 * <p><b>null 语义（禁止当作 0）</b>：项目全局把 Long 序列化成字符串（防雪花 ID 精度丢失），
 * 但统计量被后端专门覆盖为真正的 JSON 数字，且**可能为 null**：
 * `inputTokens` / `outputTokens` / `totalTokens` 为 null 表示「未采集到」；
 * `elapsedMs` 为 null 表示 `startedAt` 缺失、无法计算；`completedAt` 为 null 表示轮次尚未结束。
 * 展示层遇到 null 一律显示「暂无统计」或隐藏，**绝不能显示成 0**。</p>
 */
export interface ChatTurn {
  /** 轮次主键（字符串，雪花 ID 全局 Long→String 序列化） */
  turnId: string;
  /** 子 Agent 委派指向发起委派的主轮次；普通提问为 null */
  parentTurnId?: string | null;
  /**
   * 业务状态。`ACCEPTED` = 已受理尚未开始执行；`WAITING` = 挂起等待人工审批；
   * `ACCEPTED` / `RUNNING` / `WAITING` 三者均属「进行中」。
   */
  status: 'ACCEPTED' | 'RUNNING' | 'WAITING' | 'COMPLETED' | 'FAILED' | 'CANCELLED';
  /** 面向用户的失败原因；仅 status=FAILED 时有值，其余为 null */
  errorReason?: string | null;
  /** 面向用户的轮次提示（如保留输入、外部代理会话重建）；与失败原因分列，成功轮次也会渲染 */
  notice?: string | null;
  /** 模型名；可能为 null（未采集）—— 为空时展示层隐藏模型项 */
  modelName?: string | null;
  /** 模型提供方；可能为 null */
  modelProvider?: string | null;
  /** 输入 token；null = 未采集到（≠ 0） */
  inputTokens?: number | null;
  /** 输出 token；null = 未采集到（≠ 0） */
  outputTokens?: number | null;
  /** 总 token；null = 未采集到（≠ 0） */
  totalTokens?: number | null;
  /** 输入中的缓存命中 token；null = 未采集到 */
  cacheTokens?: number | null;
  /** 输出中的推理 token；null = 未采集到 */
  reasoningTokens?: number | null;
  /** 模型调用累计墙钟（毫秒，跨 loop round），**不含排队与审批等待**；null = 未采集到 */
  modelMillis?: number | null;
  /** 首个 loop round 的首 token 延迟（毫秒）；null = 非流式或未采集，展示时隐藏 */
  firstTokenMillis?: number | null;
  /** 纯生成时长累计（毫秒，每轮 output − 该轮 TTFT）；null = 未采集到 */
  generationMillis?: number | null;
  /** 参与计时的 loop round 数；null = 未采集到 */
  modelRoundCount?: number | null;
  /** 本轮输出速度（tokens/秒，后端用 Σ输出/Σ生成时长 算好）；null = 未采集到或时长不可测 */
  tokensPerSecond?: number | null;
  /** 开始时间；可能为 null */
  startedAt?: string | null;
  /** 完成时间；null = 尚未结束 */
  completedAt?: string | null;
  /**
   * 总历时（毫秒），**包含暂停与等待审批的时间**；`startedAt` 为 null 时为 null。
   * 状态为进行中（ACCEPTED/RUNNING/WAITING）时，这是「截至查询时刻」的已历时，不是最终值。
   */
  elapsedMs?: number | null;
}

/** 后端会话消息 VO（对应 SessionMessageVO） */
export interface SessionMessageVO {
  imageUrls?: string[];
  attachments?: MessageAttachment[];
  inputSchemas?: ChatInputSchema[];
  id?: number | string;
  /**
   * 产生本条消息的业务轮次 id（字符串；**旧数据为 null = 归属未知**）。
   * 回答组以此字段为唯一分组键。
   */
  turnId?: string | null;
  /** USER / AI / TOOL / SYSTEM（失败不再以消息形式落库，改由 turns[turnId].errorReason 呈现） */
  type?: string;
  /** USER、SYSTEM、ERROR 正文；AI 回复正文 */
  text?: string;
  /** 结构化思考内容 */
  thinking?: string;
  /** AI 发起的工具调用（模型请求视图） */
  toolCalls?: ModelToolCallVO[];
  /** TOOL：回指的调用 id（call_id），与 AI 消息 toolCalls[].id 同源，用于精确匹配请求与结果 */
  toolCallId?: string;
  /** TOOL：聚合工具调用（含 type/status/title/content/rawInput/rawOutput/metaData/pending）；缺行时为 null */
  toolCall?: ToolCallVO | null;
  createTime?: string | number;
}

/** 游标分页响应 VO（对应 SessionMessagePageVO） */
export interface SessionMessagePageVO {
  /**
   * 本页的「人工在环」卡片（后端 ToolCallVO，只含 `type === 'PROMISE'`）：
   * 历史渲染走 {@link turnViews} 的块视图，这里只补块视图给不出的审批卡。
   */
  promptCards?: ToolCallVO[];
  /** 本页命中的 tool_call 行数 */
  toolCallCount?: number;
  /**
   * 本页消息涉及的轮次摘要字典：键 = turnId 字符串；无轮次时是 `{}` 或缺失。
   * 与 turnViews 同页返回，供前端把持久化的 token / 模型 / 耗时 / 状态绑定到回答组。
   */
  turns?: Record<string, ChatTurn> | null;
  /**
   * 本页轮次的**块视图**字典：键 = turnId 字符串。
   *
   * <p>与 {@link turns} 分工不同：{@code turns} 管统计/状态元数据，{@code turnViews} 管
   * **块内容与顺序**（后端装配器给出的权威 order / blockId / status）。
   * 与实时 SSE 的 {@code TURN_SNAPSHOT} 共用同一形状。</p>
   */
  turnViews?: Record<string, TurnViewVO> | null;
  nextCursor?: string | null;
  hasMore?: boolean;
}

/**
 * 单条执行状态（对应后端 ExecutionStateVO，v3 bootstrap 信封的 executions 元素）。
 *
 * <p>`status` 是框架 `ExecutionState` 的名字（CREATED | RUNNING | SUSPENDED | COMPLETED |
 * FAILED | CANCELLED），与实时 `EXECUTION_UPDATED.data.state` 同一字面量集合 —— 前端据它
 * 用同一份谓词（`resolveExecutionTerminal`）判「是否结束进行态」（design §8.1 路径 2）。</p>
 *
 * <p>只回答「这个执行现在是什么状态」：**不含** token/模型（那些权威在 `ChatTurn`）。</p>
 */
export interface ExecutionStateVO {
  executionId: string;
  sessionId: string | null;
  status: string;
  startedAt?: string | null;
  completedAt?: string | null;
}

/**
 * v3 显式同步信封（对应后端 SessionBootstrapVO）。
 *
 * <p>字段全部复用既有 VO，不新造读路径（design §8.2）：会话树用 `SessionVO`，历史页用
 * `SessionMessagePageVO`，未决卡片用 `ToolCallVO`，进行中轮次用 `ChatTurn`（= 后端
 * `ChatTurnVO`），唯一新增的是 `executions`（`ExecutionStateVO`）。</p>
 */
export interface SessionBootstrapVO {
  /** 雪花 ID 字符串，即请求路径参数的回显 */
  rootSessionId: string;
  /** 根会话当前代际；读取前后各校验一次，变了则服务端已有限重读 */
  historyRevision: string;
  /** 会话树平铺（根 + 全部子会话）；根由 `id == rootSessionId` 判定 */
  sessions: SessionVO[];
  /** 当前历史页（首屏），含 records/turns/nextCursor/hasMore */
  history: SessionMessagePageVO;
  /** 全部未决卡片（不受历史分页窗口限制） */
  toolCalls: ToolCallVO[];
  /** 进行中（ACCEPTED/RUNNING/WAITING）的轮次；已终结的走 history.turns */
  turns: ChatTurn[];
  /** 本根会话下"进行中或挂起"的执行 */
  executions: ExecutionStateVO[];
}

/** 工具卡片的决策动作（对应后端 ToolCallAction）：APPROVE 放行 / REJECT 终态拒绝 / ANSWER 作答。 */
export type ToolCallAction = 'APPROVE' | 'REJECT' | 'ANSWER';

/**
 * 决策后恢复处置（对应后端 ResumeDisposition）。
 *
 * <p>批准一张卡片后执行**不一定马上跑**：可能还有其他未决槽位在等、可能只是入了队列、
 * 可能恢复失败了。UI 据此决定按钮文案（等其它卡片 / 已排队 / 已结束），
 * 而不是一律显示「正在实施」让用户干等。</p>
 */
export type ResumeDisposition = 'QUEUED' | 'WAITING_OTHER_TOOLS' | 'RUNNING' | 'FAILED' | 'ENDED';

/** 决策回执（对应后端 ToolCallDecisionReceipt）：只承诺「决策已落库」。 */
export interface ToolCallDecisionReceipt {
  commandId: string;
  decisionApplied: boolean;
  decision: ToolCallAction | string;
  toolCall: ToolCallVO;
  resumeDisposition: ResumeDisposition;
}

/**
 * 后端会话 VO（对应 SessionVO）。
 * 注意：后端列表接口只返回会话元数据，不含消息正文，
 * 消息一律走 GET /session/{id}/messages 游标分页。
 */
export interface SessionVO {
  renderStatus: 'WAITING' | 'RUNNING' | 'COMPLETED' | 'FAILED' | null;
  isRead: boolean;
  /** 是否置顶：侧栏排序最前一级。子会话由后端回传所属根会话的值（自身不可置顶）。 */
  isPinned: boolean;
  /**
   * 是否草稿会话（点「新会话」建出、还没发过首条消息的暂存位）。
   * 判据是后端 {@code session.draft_key} 非空；列表接口已过滤，此标识用于让前端把
   * 本地刚建的那条草稿也从会话树里藏起来，直到首条消息受理后转正。
   */
  isDraft?: boolean;
  version: string;
  /** 后端 SessionVO.id 走 ToStringSerializer，线上恒为字符串。 */
  id: string;
  name?: string;
  agentId?: number | string;
  rootSessionId?: number | string;
  /**
   * 分叉来源会话 id；缺省表示不是分叉会话。
   *
   * <p>侧栏的分叉标识只认这一位，不认会话名里的「（分叉）」后缀（用户能改名）。</p>
   */
  branchSourceSessionId?: number | string | null;
  /** 侧栏聊天依附的来源会话 id；缺省表示不是侧栏会话。 */
  sideSourceSessionId?: number | string | null;
  createTime?: string | number;
  /** 行最近一次写入的时间（技术时间戳）：已读、置顶、改名都会刷它，不能当时长读数。 */
  updateTime?: string | number;
  /**
   * 会话最后活动时间：真实会话活动（消息落库）的时刻。
   *
   * <p>侧栏排序与「多久没动过」标签的口径；已读、置顶、改名、上下文用量回写都不推进它。</p>
   */
  lastActivityTime?: string | number;
  teamId?: string | null;
  /** 本会话的单 Agent 执行体（未绑定为 null）。 */
  executorAgentId?: string | null;
  /** 外部 ACP 节点标识；非空表示该会话由外部 ACP 智能体驱动。 */
  externalPeerKey?: string | null;
  /** 本会话单 Agent 执行体的展示名。 */
  executorAgentName?: string | null;
  /** 会话来源：USER（普通交互会话）/ SCHEDULED（定时任务审计会话）/ SIDE（侧栏聊天会话）。 */
  source?: 'USER' | 'SCHEDULED' | 'SIDE';
  /** 所属定时任务 ID（仅 SCHEDULED 会话非空）。 */
  scheduledTaskId?: string | null;
  workspaceId?: number | string;
  cwd?: string | null;
  projectDir?: string | null;
  modelId?: string | null;
  workDir?: string;
  /** 展示状态组合（后端唯一来源）：进行中状态 IDLE | RUNNING | SUSPENDED。 */
  runStatus?: 'IDLE' | 'RUNNING' | 'SUSPENDED';
  /** 展示状态组合：最近一次已终结执行结果 COMPLETED | FAILED | CANCELLED；从未终结为 null。 */
  lastOutcome?: 'COMPLETED' | 'FAILED' | 'CANCELLED' | null;
  /**
   * 上下文用量快照（来自最近一次终结执行回写的 session 表快照，随 tree 接口下发）：
   * 「上下文用量」指示器在无 CONTEXT_UPDATE 事件（历史加载 / 刷新页面）时的权威数据源。
   * 任一项为 null / 缺失表示尚未采集，指示器继续隐藏，不伪造 0。
   */
  contextTokenCount?: number | null;
  contextMaxTokens?: number | null;
  contextRatio?: number | null;
}

/** 侧栏会话搜索命中类型（标题优先于纯用户消息）。 */
export type SessionSearchMatchType = 'TITLE' | 'MESSAGE';

/** 后端 `/session/search` 单条返回结构。 */
export interface SessionSearchHitVO {
  session: SessionVO;
  matchType: SessionSearchMatchType;
  /** 命中的纯用户消息 ID 列表（后端按最新在前排序，字符串形态防精度丢失）。 */
  matchedMessageIds: string[];
}

/** 前端侧栏消费的会话搜索命中结构。 */
export interface SessionSearchHit {
  session: ChatSession;
  matchType: SessionSearchMatchType;
  matchedMessageIds: string[];
}

/** 会话内完整用户消息历史单条视图（对应后端 SessionUserMessageItemVO）。 */
export interface SessionUserMessageItemVO {
  messageId: string;
  turnId?: string | null;
  text: string;
  truncated: boolean;
  imageCount: number;
  attachmentCount: number;
  attachmentNames: string[];
  schemaKinds: string[];
  isSupplement: boolean;
  createTime?: string | number | null;
}

/** 会话内完整用户消息历史游标分页视图（对应后端 SessionUserMessagePageVO）。 */
export interface SessionUserMessagePageVO {
  records: SessionUserMessageItemVO[];
  nextCursor: string | null;
  hasMore: boolean;
  total: number;
}

/**
 * 侧栏会话创建结果（对应后端 SideChatVO）。
 *
 * <p>`inheritRound` 只有来源会话**正在运行**时才有值：那一轮还没落库，侧栏继承的是内存里
 * 最新的轮末上下文；来源未运行时继承已提交上下文，没有「进行中第几轮」可言，故为 null。</p>
 */
export interface SideChatVO {
  session: SessionVO;
  inheritRound?: number | null;
}

/**
 * 工作空间视图对象 (对应后端 WorkspaceVO)。
 *
 * 契约来源：docs/frontend-backend-contract.md §5 —— 后端 `WorkspaceVO` **不含 `type`**
 * （注释：「不含 type / port / image：这三项描述的是『怎么跑』而非『工作空间是什么』」，
 * `20260926_drop_workspace_type.sql` 已删列）。环境类型统一从 `userConfigs[].type` 读取。
 */
export interface WorkspaceVO {
  id?: number | string;
  name?: string;
  workDir?: string;
  hostDir?: string;
  port?: string;
  image?: string;
}

/** 已被其他工作树检出的本地分支归属信息。 */
export interface CheckedOutBranchWorktree {
  /** 检出该分支的工作树目录 */
  readonly path: string;
  /** 是否为主工作树（主工作树受 git 保护，不可移除） */
  readonly isMain: boolean;
}

/** 从分支菜单发起的工作树移除意图。 */
export interface RemoveBranchWorktreeRequest {
  /** 检出在该工作树上的分支名 */
  readonly branch: string;
  /** 工作树绝对路径 */
  readonly path: string;
  /** true=连同本地分支一并删除；false=仅移除工作树 */
  readonly deleteBranch: boolean;
}

/**
 * 工作区本地 Git 分支与工作树状态（输入区「当前分支」上拉框的数据契约）。
 *
 * <p>仅列出本地分支；后续后端接口就绪后由宿主把接口响应映射到本结构。</p>
 */
export interface WorkspaceBranchState {
  /** 所属项目名（展示在菜单顶部文件夹旁） */
  projectName?: string;
  /** 当前选中的本地分支名；缺省表示尚未加载或无可用本地分支 */
  currentBranch?: string | null;
  /** 本地分支列表 */
  branches?: readonly string[];
  /**
   * 已被其他工作树检出的分支 → 检出该分支的工作树信息。
   *
   * <p>这些分支在菜单里置灰不可切换：git 不允许同一分支在两个工作树同时检出。
   * 当前工作区自己检出的分支不在其中（它就是 {@link currentBranch}）。</p>
   */
  checkedOutBranches?: Readonly<Record<string, CheckedOutBranchWorktree>>;
  /** 是否启用「在新工作树中工作」 */
  useWorktree?: boolean;
  /** 工作树模式下用户选定或新建的待建分支名（首次发送时建工作树；未选时为空） */
  pendingBranch?: string | null;
  /** 分支列表加载中 */
  loading?: boolean;
  /** 正在执行删除分支或移除工作树的分支名 */
  deletingBranch?: string | null;
}

/** 沙箱/本地：用户级配置，不由单个工作空间指定；取值为后端 WorkspaceType 枚举名 */
export type WorkspaceEnvType = 'SAND_BOX' | 'LOCAL' | 'NONE';

/**
 * 日志文件位置（对应后端 LogLocationVO）。
 *
 * <p>位置由后端进程自己报告 —— 桌面端可能复用一个已在跑的实例，那种实例的日志目录不是
 * 本次启动器算出来的，前端照自己的值拼就会指错。</p>
 */
export interface LogLocationVO {
  /** 日志目录（绝对路径） */
  dir: string;
  /** WARN/ERROR 日志文件的绝对路径，文件预览面板直接打开它 */
  warnError: string;
  /** 该文件此刻是否存在（刚启动、还没出过 WARN 时为 false） */
  exists: boolean;
}

/** 内置默认智能体的主键，与后端 {@code Agent.BUILTIN_KEY_DEFAULT} 同值。 */
export const DEFAULT_AGENT_BUILTIN_KEY = 'default';

/**
 * 会话权限档位：对应后端 AgentPermissionMode
 * （READ_ONLY_REVIEW | APPROVAL_REQUIRED | DELEGATED_APPROVAL | FULL_ACCESS）。
 *
 * <p>四档全可选：只读访问档位禁用终端与文件写工具（计划工具保留），
 * 其余三档按命令审批粒度区分。`/plan` 只是单轮快捷指令，不是档位。</p>
 */
export type AgentPermissionMode =
  | 'READ_ONLY_REVIEW'
  | 'APPROVAL_REQUIRED'
  | 'DELEGATED_APPROVAL'
  | 'FULL_ACCESS';

export type ReasoningEffort = 'none' | 'low' | 'medium' | 'high' | 'xhigh' | 'max' | (string & {});

/** 通用配置视图对象 (对应后端 UserConfigVO) */
export interface UserConfigVO {
  id?: number | string;
  type?: WorkspaceEnvType | string;
  modelId?: number | string;
  /** 提醒"还有未完成任务"的次数上限（0-20，缺省 3） */
  planMaxReminders?: number;
  /** 模型最大 Token 数；空值表示沿用模型/框架缺省 */
  maxTokens?: number;
  /** 思考深度/推理等级：low/none/medium/high/xhigh/max；空值表示沿用缺省 */
  reasoningEffort?: ReasoningEffort;
  /** 界面渲染主题：LIGHT / DARK */
  renderTheme?: 'LIGHT' | 'DARK' | string;
  /** 数据存储目录（后端已把「设置行/yaml 缺省」解析成生效值）；库文件就在这个目录下 */
  dataDir?: string;
  /** 技能根目录（同上，已是生效值）；空表示未启用 Skill */
  skillDir?: string;
  /** 是否把全局技能清单（~/.agents/skills）一并当技能根；未设置时后端已归一为 true */
  loadGlobalSkills?: boolean;
  /** Git 工作树根目录（同上，已是生效值）；新建工作树落在该目录下 */
  gitWorktreePath?: string;
  /** 团队最大成员数（同上，已是生效值） */
  teamSize?: number;
  /**
   * 文本旁路模型（关联 model_config.id）：压缩、指令预测、会话命名、记忆沉淀共用。
   *
   * <p>空表示未配置，所有旁路功能一律跳过；与 agentId 同构，显式传 null 才是「取消」，
   * 不带这个键表示保持原值 —— 因此类型必须允许 null。</p>
   */
  bypassModelId?: number | string | null;
  /** 旁路调用的思考强度（预设档位或自定义强度）；空表示沿用全局思考强度。 */
  bypassReasoningEffort?: ReasoningEffort | null;
  /** 旁路开关：上下文压缩；未设置时后端已归一为 false（关闭）。 */
  bypassCompaction?: boolean;
  /** 旁路开关：指令预测；未设置时后端已归一为 false（关闭）。 */
  bypassPrediction?: boolean;
  /** 旁路开关：会话命名；未设置时后端已归一为 false（关闭）。 */
  bypassSessionNaming?: boolean;
  imageModelId?: number | string | null;
  imageGenerationMaxCalls?: number | null;
  /** 朗读（语音合成）模型（关联 model_config.id）；空表示未配置，朗读按钮不可用。 */
  speechModelId?: number | string | null;
  /** 语音朗读模式：CLOUD / LOCAL；缺省 CLOUD。 */
  speechMode?: TranscriptionMode | string;
  /** 本地语音朗读模型 ID；空表示未选中。 */
  localSpeechModelId?: string | null;
  /** 语音输入（语音转文字）模型；null 表示未配置，麦克风不可用。 */
  transcriptionModelId?: number | string | null;
  /** 语音识别模式：CLOUD / LOCAL；缺省 CLOUD。 */
  transcriptionMode?: TranscriptionMode | string;
  /** 本地语音识别模型 ID；空表示未选中。 */
  localTranscriptionModelId?: string | null;
  /** 识别语言代码；空表示自动检测。 */
  transcriptionLanguage?: string | null;
  /** 普通模型请求是否流式输出；未设置已归一为 true（流式）。 */
  streamChat?: boolean;
  /** 一次模型调用失败后的最大重放次数；未设置已归一为 3，0 表示不重试。 */
  modelMaxRetries?: number | null;
  /** 相邻两次重放的最长等待间隔（毫秒）；未设置已归一为 10000。 */
  modelMaxRetryDelayMs?: number | null;
  /** 插件启停与 single 槽位仲裁偏好 JSON。 */
  pluginPrefsJson?: string | null;
  /**
   * 数据目录变更是否待重启生效。
   *
   * <p>库文件在进程启动时打开，改目录只能「落库 + 搬文件」，本进程仍写在旧目录上；
   * 为 true 时前端必须提示重启并拦住继续对话，否则这段对话的数据不在新目录的副本里。</p>
   */
  dataDirRestartRequired?: boolean;
  /**
   * 全局字号档位：SMALL / MEDIUM / LARGE / X_LARGE（大写）。
   *
   * <p>后端在未设置时已归一为 `MEDIUM`，因此这里的缺省只做兜底（后端永远是权威），
   * 前端不再另行维护一份默认值。宽类型 `string` 是为了让「后端下发未识别的档位」能落地再被
   * `normalizeFontScale` 降级，而不是在类型层强行断言成合法值。</p>
   */
  fontScale?: 'SMALL' | 'MEDIUM' | 'LARGE' | 'X_LARGE' | string;
  /**
   * 上下文窗口档位：256k / 300k / 512k / 1m（小写字面量）。
   *
   * <p>它是一次模型请求的输入预算，随请求下发给框架；后端未设置时已归一为 256k，
   * 宽类型 `string` 是为了让未识别值能落地再由 `normalizeContextWindow` 降级。</p>
   */
  contextWindow?: string | null;
  /**
   * 通用子代理委派模式开关：开启后非团队会话也能用 `call_sub_agent` 委派给
   * 被标记为通用的 Agent。团队会话不受此开关影响（有 teamId 时走团队名单）。
   */
  subAgentMode?: boolean;
  /** 内嵌浏览器是否开启 UA 清洗（默认 false：保留原生默认 UA）。 */
  browserUaSanitization?: boolean;
  /** 应用运行期间是否阻止系统休眠（默认 false）；未设置已归一为 false。 */
  keepAwake?: boolean;
  /** 关闭主窗口时是否隐藏到托盘（默认 true）；未设置已归一为 true。 */
  hideOnClose?: boolean;
  /** 浏览器与自动化扩展设置（后端 settings.json 的 browser 节点）。 */
  browserSettings?: Partial<BrowserSettings> | null;
  /** 网址收藏列表（后端 settings.json 的 browser.collectUrls）；未设置时为空列表。 */
  collectUrls?: Partial<CollectUrl>[] | null;
  /** 用量统计偏好（后端 settings.json 的 profileStats 节点）。 */
  profileStats?: Partial<import('./tokenUsage').ProfileStatsConfig> | null;
  /** 执行收口后是否旁路自动沉淀记忆（默认 false）。 */
  autoMemoryDistill?: boolean;
  /**
   * 项目 wiki 目录最多展示的篇数（已是生效值，缺省 30）。
   *
   * <p>同时是「是否需要合并」的判据：只有当前篇数超过该值才会在上下文里提示合并。</p>
   */
  wikiMaxEntries?: number | null;
  /** 单篇项目 wiki 的高水位 token 上限（已是生效值，缺省 3000）：写入超过它时只在回执里提醒精简/拆分。 */
  wikiMaxTokens?: number | null;
}

/**
 * 指令预测结果（对应后端 {@code InstructionVO}）。
 *
 * <p>每轮只产出一条并已落库：同一 turnId 重复请求拿到的是同一条，不会重复生成。</p>
 */
export interface InstructionVO {
  sessionId: string | number;
  turnId: string | number;
  /** 预测出的下一条指令正文；后端在无法判断时会给出空文本。 */
  nextInstruction: string;
}

/**
 * 上下文压缩的只读参数（对应后端 CompactionParamsVO）。
 *
 * <p>三个值都由后端给出：阈值与摘要尝试次数来自 yaml 的
 * {@code lingxi.context.compaction.*}，输出上限来自框架的压缩语义常量。
 * 页面只展示，不提交。</p>
 */
export interface CompactionParamsVO {
  /** 摘要触发阈值：上下文用量占比达到该值即开始压缩 */
  modelThreshold?: number;
  /** 单个触发窗口内的摘要总尝试次数 */
  maxSummaryAttempts?: number | null;
  /** 压缩模型最大输出 token 数 */
  compactMaxTokens?: number;
}

/** 工作空间请求体 (对应后端 WorkspaceRequest) */
export interface WorkspaceRequest {
  name?: string;
  hostDir: string;
}

/**
 * 后端目录浏览结果 (对应后端 WorkspaceBrowseVO)。
 *
 * <p>只在「后端不在本机」时用：目录属于后端那台机器，客户端无法代为选择。</p>
 */
export interface WorkspaceBrowseVO {
  /** 当前目录；未指定目录时为空 */
  path?: string | null;
  /** 上级目录；已在根或未指定目录时为空 */
  parent?: string | null;
  /** 文件系统根，仅未指定目录时返回 */
  roots?: string[];
  /** 后端用户主目录，仅未指定目录时返回 */
  home?: string | null;
  entries: WorkspaceBrowseEntry[];
  total: number;
  hasMore: boolean;
  /** 子目录数超过单目录上限，剩余不再列出 */
  capped: boolean;
}

/** 浏览结果里的一个子目录 */
export interface WorkspaceBrowseEntry {
  name: string;
  path: string;
}

/** 后端通用分页结构 (com.summit.ddd.application.vo.PageResult) */
export interface PageResult<T> {
  current: number;
  pageSize: number;
  total: number;
  records: T[];
}

/** 模型配置读写载荷 (对齐后端 ModelConfigRequest) */
export interface ModelConfigPayload {
  /** 接口用途；与模型名一起构成模型行的身份 */
  capability?: ModelCapability;
  /** 线路协议：生图与语音只有 OpenAI 兼容一套，对话可选两种 */
  protocol?: ModelProtocol;
  /** 开启后实时使用提供方密钥，模型不保存副本。 */
  useProvider?: boolean;
  vision: boolean;
  id?: number | string;
  modelName: string;
  /** 完整请求地址；留空表示跟随提供商，由提供商当前配置实时解析 */
  baseUrl: string;
  /**
   * 三态语义（§6-6）：带值 = 新增/替换密钥；**留空（不传）= 保留已有密钥**。
   * 清除走独立端点 DELETE /settings/model/credential，禁用空串/null 表达清除。
   */
  apiKey?: string;
  /** 归属的提供商预设；0 = 显式解除归属，不传 = 不修改 */
  providerConfigId?: string | number | null;
  /** 模型级请求头覆盖；空串表示屏蔽提供商继承的同名头，不传 = 不修改 */
  headers?: Record<string, string>;
}

/** OpenAI 单个模型元数据对象 (对齐标准 /models 响应格式) */
export interface OpenAIModelItem {
  id: string;
  object?: 'model' | string;
  created?: number;
  owned_by?: string;
  shutdown_date?: string | null;
  [key: string]: any;
}

/** Agent 视图对象 (对应后端 AgentVO) */
export interface AgentVO {
  id: number | string;
  name: string;
  modelId?: number | string;
  /** 是否显式跟随默认模型；模型留空且这一位不为真 = 「未配置模型」故障态 */
  followDefaultModel?: boolean;
  toolList?: string[];
  /** 每次执行时预喂给模型的技能名（最多 3 项）；空列表表示不预喂 */
  requireSkills?: string[];
  prompt?: string;
  description?: string;
  /** 头像（Emoji 或图片 URL），可空 */
  avatar?: string;
  status?: number;
  /**
   * 是否可作为「通用子代理」被委派。
   *
   * <p>只有标记为 true 的 Agent 才会出现在非团队会话的委派目录里；未标记的即使
   * 全局开关打开也会被后端拒绝，因此列表与表单都要如实展示这一位。</p>
   */
  delegatable?: boolean;
  /** 思考强度（off/low/medium/high/xhigh/max）；空表示沿用全局设置 */
  reasoningEffort?: ReasoningEffort | null;
  /** 本 Agent 单次执行的最大模型轮数；空表示未声明，沿用框架默认（500） */
  maxSteps?: number | null;
  /** 是否显式跟随默认权限档位；为真时 permissionMode 为空 */
  followDefaultPermission?: boolean;
  /**
   * 执行时的权限档位；跟随默认档位时为空。
   *
   * <p>继承口径：子执行继承主会话（父执行）的生效档位，主会话继承「默认智能体」的档位。</p>
   */
  permissionMode?: AgentPermissionMode | string | null;
  /** 智能体来源分类（SYSTEM / EXTERNAL / CUSTOM） */
  kind?: 'SYSTEM' | 'EXTERNAL' | 'CUSTOM' | string | null;
  /** 内置智能体的稳定主键（仅 SYSTEM 使用）；用户自建与外部智能体为空 */
  builtinKey?: string | null;
  /** 外部 ACP 节点标识（仅 EXTERNAL 使用） */
  externalPeerKey?: string | null;
}

/** 团队成员关联记录 (对应后端 TeamAgentVO)：成员身份 + 责任分工 + 已解析的 Agent */
export interface TeamAgentVO {
  agentId: number | string;
  /** 责任分工，未填为空 */
  responsibility?: string | null;
  /** 成员 Agent 本体（后端已剔除 Agent 不存在的关联记录） */
  agent: AgentVO;
}

/** 团队成员关联记录入参 */
export interface TeamAgentRequest {
  agentId: number | string;
  /** 责任分工；空串 = 不填 */
  responsibility?: string;
}

/** Team 视图对象 (对应后端 TeamVO) */
export interface TeamVO {
  id: number | string;
  name: string;
  commanderAgentId?: number | string;
  commanderName?: string;
  description?: string;
  /** 团队规则：全员提示词注入列（描述只作展示） */
  rules?: string;
  /** 头像（Emoji 或图片 URL），可空 */
  avatar?: string;
  /** 成员关联记录（含指挥者），顺序即成员顺序 */
  teamAgents?: TeamAgentVO[];
}

/** Team 创建请求 */
export interface CreateTeamRequest {
  name: string;
  commanderAgentId: number | string;
  teamAgents: TeamAgentRequest[];
  description?: string;
  /** 团队规则：全员提示词注入列 */
  rules?: string;
  avatar?: string;
}


/** Team 更新请求 */
export interface UpdateTeamRequest {
  id: number | string;
  name?: string;
  commanderAgentId?: number | string;
  teamAgents?: TeamAgentRequest[];
  description?: string;
  /** 团队规则：全员提示词注入列 */
  rules?: string;
  avatar?: string;
}

/** Agent 创建请求 */
export interface CreateAgentRequest {
  name: string;
  /** 基座模型；与 {@code followDefaultModel} 互斥，跟随默认模型时不传，更新时不传 = 不修改 */
  modelId?: number | string;
  /**
   * 显式跟随默认模型。
   *
   * <p>{@code true} = 切到跟随并清掉已绑定模型；{@code false} = 不跟随，必须同时给出 {@code modelId}；
   * 不传 = 不修改这一位（更新时）。</p>
   */
  followDefaultModel?: boolean;
  prompt: string;
  description?: string;
  /** 头像（Emoji 或图片 URL），可空 */
  avatar?: string;
  toolList?: string[];
  /** 预喂给模型的技能名清单（最多 3 项）；不传 = 不修改，新建缺省为空 */
  requireSkills?: string[];
  status?: number;
  /** 是否可作为通用子代理被委派；缺省 false，仅非团队会话的委派目录使用 */
  delegatable?: boolean;
  /**
   * 显式跟随默认权限档位。
   *
   * <p>{@code true} = 切到跟随并清掉已绑定档位；{@code false} = 不跟随，必须同时给出 {@code permissionMode}；
   * 不传 = 不修改这一位（更新时）。</p>
   */
  followDefaultPermission?: boolean;
  /** 权限档位；不传 = 不修改，跟随默认档位时不传这一项 */
  permissionMode?: AgentPermissionMode | string;
  /** 思考强度；空串 = 沿用全局设置，不传 = 不修改 */
  reasoningEffort?: ReasoningEffort | '';
  /** 单次执行的最大模型轮数；不传 = 不修改，正整数生效 */
  maxSteps?: number | null;
}

/** Agent 批量设置基座模型请求 (对应后端 AgentBatchModelRequest) */
export interface AgentBatchModelRequest {
  /** 目标智能体标识集合 */
  ids: (number | string)[];
  /** 统一绑定的模型标识 */
  modelId: number | string;
}

/** Agent 批量删除请求 (对应后端 AgentBatchDeleteCommand) */
export interface AgentBatchDeleteRequest {
  /** 待删除的智能体标识集合 */
  ids: (number | string)[];
}

/** 工具视图对象 (对应后端 ToolVO) */
export interface ToolVO {
  name: string;
  description?: string;
  readOnly?: boolean;
  /** 配置分组判别码 (对应后端 ToolCategory#code)：配工具界面按它分段 */
  category?: string;
}

/**
 * 一次聊天请求的受理回执（对应后端 {@code ChatAcceptanceVO}）。
 *
 * <p>受理 = 「请求线程同步完成后立刻返回」的那一刻：轮次、用户消息、执行行已同事务落库，
 * 模型调用随后异步进行。两个 id 都是雪花值，后端以字符串下发，
 * 前端**不得**用 {@code Number()} 强转（会丢精度，把轮次绑到不存在的 id 上）。</p>
 */
export interface ChatAcceptance {
  /** 本轮次所属会话 id（新建会话时即其权威雪花 id）。 */
  sessionId: string;
  /** 本次受理创建的业务轮次 id；与落库轮次一致，是前端对齐事件与历史的键。 */
  turnId: string;
  /**
   * 本轮已落库提问的附件（含由草稿图片转成的图片附件）。
   *
   * <p>草稿图片字节在受理落库时被清掉，乐观气泡里的草稿地址随即失效；回执带回权威附件，
   * 界面才能在受理当帧换成会话附件地址。空 = 回执没带（幂等回放等），等轮次视图回填。</p>
   */
  userAttachments?: MessageAttachment[] | null;
  userInputSchemas?: ChatInputSchema[] | null;
  /**
   * 受理后会话的权威物理工作目录。
   *
   * <p>首条命令要求在新工作树中启动时，服务端已在受理事务里建树并把会话的 cwd 迁到
   * 工作树目录（落点由后端目录规则算出，前端无从预测）；本地会话据此改到新目录。
   */
  cwd?: string | null;
  historyRevision?: string | null;
  invalidatedTurnIds?: string[] | null;
  invalidatedExecutionIds?: string[] | null;
}

export type ChatCommandReceipt =
  | ChatAcceptance
  | {sessionId: string; pendingId: string; cwd?: string | null}
  /**
   * 已被用户停止：服务端什么都没落库（解析窗口里点了停止）。
   *
   * <p>没有 turnId 也没有 pendingId，界面必须撤掉乐观消息且**不报发送失败** ——
   * 报失败会诱导用户重发一条他刚刚主动放弃的内容。</p>
   */
  | {sessionId: string; stopped: true; cwd?: string | null};

/** 一条排队消息；`status` 决定面板给不给「继续」按钮。 */
export interface PendingTaskEntry {
  id: string;
  input: string;
  /** 后端正在派发这一条（内存标记，不落库）。 */
  dispatching: boolean;
  attachments: MessageAttachment[];
  status: 'PENDING' | 'PAUSED' | 'AWAITING_CONFIRM';
}

/**
 * 待发送队列快照，契约来源：`PendingTaskSnapshot`。
 *
 * <p>`paused` 只表示「有失败暂停的任务」，崩溃遗留的 `AWAITING_CONFIRM` 不在其中 ——
 * 后者要看 `entries[].status`，否则没有故障文案时会以为队列是健康的。</p>
 */
export interface PendingTaskSnapshot {
  paused: boolean;
  failure: string | null;
  entries: PendingTaskEntry[];
}

/**
 * 编辑一条待发送消息时提交的内容（`PUT /pending/{id}`）。
 *
 * <p>文本与附件是补丁：`input` 留空表示只改别的，`keepAttachmentIds` 缺省表示附件不动，
 * 传入数组表示只保留列出的那些（空数组表示全部移除）。
 * 而 `plan` / `agentId` 是**整笔覆盖**：编辑面板总能算出当前界面的选择，
 * 做成可选只会让「没传」与「清空」混为一谈。空串/null 表示不指定（用 Agent 预设或会话默认）。
 * 模型不在请求里：本轮用哪个模型由服务端记录解析，队列不存模型快照。</p>
 */
export interface PendingTaskUpdate {
  input: string;
  keepAttachmentIds?: string[];
  images: File[];
  /** 这次编辑新 @ 的会话附件 id（统一支持图片与文档）。 */
  attachmentIds?: string[];
  /** 本轮是否为 `/plan` 单轮指令（缺省 false）。 */
  plan: boolean;
  agentId: string | number | null;
}

/* ------------------------------------------------------------------ */
/* MCP 服务                                                             */
/* ------------------------------------------------------------------ */

/**
 * MCP 传输方式（界面可选值）。
 * 契约来源：com.summit.dp.mcp.domain.model.Mcp 的 TRANSPORT_* 常量，
 * 与框架侧 McpClientFactory 选择 builder 的取值一致。
 *
 * <p>刻意比后端枚举少一个 `sse`：后端枚举（含 `Mcp.Transport.SSE`）保留是为了兜住存量
 * mcp.json 记录，而本版本没有 SSE 客户端传输 —— 选它装配必被拒，界面因此不提供这个选项。</p>
 */
export const MCP_TRANSPORTS = ['streamable-http', 'stdio'] as const;

/** MCP 认证方式；契约来源：{@code McpAuth.MODE_NONE / MODE_OAUTH}。 */
export const MCP_AUTH_MODES = ['none', 'oauth'] as const;

/**
 * 请求头脱敏掩码。
 * 契约来源：com.summit.dp.mcp.application.vo.McpVO.MASKED_VALUE。
 * 视图层返回的每个 header 值都是它；原样回传即表示「不改动」，后端会保留库中原值。
 */
export const MCP_HEADER_MASKED_VALUE = '__MCP_HEADER_UNCHANGED__';

/**
 * 自定义请求头脱敏掩码。
 * 契约来源：com.summit.dp.shared.model.ModelHeaderTemplates.MASKED_VALUE。
 * 敏感头（含 token / key / secret / cookie / signature / authorization）的值回显为它，
 * 原样回传表示「不改动」，后端按名称大小写不敏感匹配恢复库中原值。
 */
export const MODEL_HEADER_MASKED_VALUE = '__MODEL_HEADER_UNCHANGED__';

/**
 * 协议版本格式：形如 `2025-11-25`。
 * 契约来源：跨仓契约 2.3 取值护栏，与框架侧 McpValidator 的正则保持一致。
 */
export const MCP_PROTOCOL_VERSION_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

/** 协议版本最大长度，对齐 DB 列 `protocol_version VARCHAR(32)`。 */
export const MCP_PROTOCOL_VERSION_MAX_LENGTH = 32;

/**
 * MCP 容错调参字段（4 个）。
 *
 * 铁律（契约 2.2）：**null / 缺省 = 不设置 = 改造前的库默认行为**，
 * 禁止用 `Optional` 或任何「业务默认值」把它补全，否则老配置的行为会被悄悄改变。
 * DB / JSON 一律毫秒数值，前端与后端 JSON 类型完全一致。
 */
export interface McpTuningFields {
  /** 显式协议版本；null 表示保持库默认的协议探测 */
  protocolVersion?: string | null;
  /** 自动健康检查开关；null 表示不设置，沿用库默认（开启） */
  autoHealthCheck?: boolean | null;
  /** 健康检查间隔，毫秒；null 表示不设置，沿用库默认间隔 */
  healthCheckInterval?: number | null;
  /** 重连间隔，毫秒；null 表示不设置，沿用库默认间隔 */
  reconnectInterval?: number | null;
}

/**
 * 图片转发开关。
 *
 * <p>三态：null / 缺省 = 未设置 = 转发，与后端 `Mcp.imagesForwarded()` 一致；
 * `false` 才是「该服务只回文字」。注意框架侧 `McpConfig.MCP.allowImages` 是「未声明即关闭」，
 * 本应用反着来是产品决定：桌面端 MCP 图片的主用途就是内置浏览器截图。</p>
 */
export interface McpImageFields {
  /** 是否把该服务返回的图片转发给模型；null 表示不设置（转发） */
  allowImages?: boolean | null;
}

/**
 * 服务的认证方式，对齐后端 `McpAuth`。
 *
 * <p>`mode` 缺省即 `none`：凭据只来自请求头，与本次改造前完全一致。三个可选字段只在
 * `oauth` 下使用，留空表示交给服务端发现，不要填「业务默认值」。</p>
 */
export interface McpAuthSettings {
  mode?: 'none' | 'oauth' | string | null;
  clientId?: string | null;
  scopes?: string[] | null;
  authorizationServer?: string | null;
}

/** MCP 视图对象 (对应后端 McpVO) */
export interface McpVO extends McpTuningFields, McpImageFields {
  id: number | string;
  name: string;
  transport?: string;
  /** http 系传输的端点；stdio 传输为空 */
  url?: string;
  /** 脱敏后的请求头；值恒为 MCP_HEADER_MASKED_VALUE */
  headers?: Record<string, string>;
  /** stdio 启动命令（argv 风格）；仅 stdio 传输非空 */
  command?: string[];
  /** 脱敏后的 stdio 环境变量；仅 stdio 传输非空 */
  env?: Record<string, string>;
  /** 服务描述，随提示词下发给模型；由业务用户填写 */
  description?: string;
  /** 初始化超时，毫秒 */
  initializationTimeout?: number;
  /** 执行超时，毫秒 */
  executionTimeout?: number;
  maxOutput?: number;
  /** 1 = 启用，0 = 停用 */
  status?: number;
  /** 认证方式；缺省表示未配置认证 */
  auth?: McpAuthSettings | null;
  /** 记录归属：HOST = 宿主自建（内置浏览器、插件网关），USER = 用户手配；宿主自建项不给编辑入口 */
  source?: string;
  createAt?: string;
  updateAt?: string;
}

/** 共享连接运行状态，对齐后端 McpConnectionStateVO。 */
export type McpConnectionState = 'CONNECTED' | 'FAILED' | 'DISCONNECTED' | 'DISABLED' | 'AUTHORIZATION_REQUIRED';

export interface McpConnectionStateVO {
  id: number | string;
  state: McpConnectionState;
  toolCount: number | null;
  error: string | null;
  /** 仅在 AUTHORIZATION_REQUIRED 且有在途授权时非空：拿到它才开浏览器 */
  authorizationUrl?: string | null;
}

/** MCP 连接测试结果，对齐后端 McpConnectionVO。 */
export interface McpConnectionVO {
  toolCount: number;
  toolNames: string[];
  elapsedMillis: number;
}

/** MCP 新增/更新请求 (对应后端 McpRequest) */
export interface McpRequest extends McpTuningFields, McpImageFields {
  id?: number | string;
  name?: string;
  transport?: string;
  url?: string;
  headers?: Record<string, string>;
  /** stdio 启动命令（argv 风格） */
  command?: string[];
  /** stdio 环境变量；值等于 MCP_HEADER_MASKED_VALUE 表示保持库中原值 */
  env?: Record<string, string>;
  /** 服务描述，随提示词下发给模型；由业务用户填写 */
  description?: string;
  initializationTimeout?: number;
  executionTimeout?: number;
  maxOutput?: number;
  status?: number;
  /** 认证方式；不传表示保持库中原值 */
  auth?: McpAuthSettings | null;
  /** 记录归属：HOST = 宿主自建（内置浏览器、插件网关）；不传 = 用户手配 */
  source?: string;
}


/** 本地 Skill 清单条目（对应后端 SkillVO，不含宿主机路径） */
export interface SkillVO {
  name: string;
  description: string;
}

/** 单个 Skill 的详情（对应后端 SkillDetailVO）：正文与入口文件路径随详情单独下发 */
export interface SkillDetailVO {
  name: string;
  description: string | null;
  /** 生效那份 SKILL.md 的绝对路径 */
  path: string;
  /** SKILL.md 原文 */
  content: string;
}
