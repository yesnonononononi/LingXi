/**
 * Block 展示契约的 TypeScript 映射（唯一手写契约层）。
 *
 * <p><b>真源：</b>后端 {@code com.summit.dp.shared.vo.block} 包 +
 * {@code com.summit.dp.shared.event.BlockEventType}。历史查询（{@code SessionMessagePageVO.turnViews}）
 * 与实时 SSE（{@code TURN_SNAPSHOT} / {@code BLOCK_UPSERT}）共用这一份形状 ——
 * 这正是本次改造要收掉「历史一套、实时一套」的地方。</p>
 *
 * <p><b>为什么不复用前端自造的排序/去重</b>：{@link Block#order} 与 {@link Block#blockId}
 * 全部由后端唯一确定（后端装配器 = 历史与实时同一份实现）。前端只负责按 order 升序渲染、
 * 按 blockId 替换 —— 不再自己算 order、不再用内容指纹猜身份。</p>
 *
 * <p><b>序列化约定</b>：Long → 十进制字符串（雪花 ID 超 JS 安全整数范围），
 * 故 id 一律是 {@code string}。</p>
 */

import type {MessageAttachment} from './chat';

/** 块类型判别式（对应后端 {@code Block.TYPE_*}）。 */
export type BlockType = 'THINKING' | 'TEXT' | 'TOOL';

/**
 * 块状态（对应后端 {@code BlockStatus}）。
 *
 * <p>⚠️ 这是**块**的生命周期状态，不是工具的业务结论。工具块的结论（成功/失败/被拒/超时）
 * 由后端从框架 {@code ToolCallStatus} 映射进 {@code status}，前端**不得**再自行推断。</p>
 *
 * <p><b>取值必须逐字对齐后端 {@code BlockStatus} 常量</b>：思考 / 文本块是
 * {@code STREAMING}（流式中）/ {@code COMPLETE}（已完整）；工具块是
 * {@code STARTED} / {@code COMPLETED} / {@code PROMISED} / {@code REJECTED} /
 * {@code FAILED} / {@code TIMED_OUT} / {@code CANCELLED}。
 * 这里曾写作 {@code 'DONE'}，而后端**从不发** {@code DONE} —— 真实数据下
 * 「思考已完成」被判成 failed、「工具已成功收尾」落 default 被当成「仍在调用」。
 * 测试 fixture 也照抄同一个错值，两边一起错、全绿通过，直到跑真实 SSE 才暴露。</p>
 */
export type BlockStatus =
  | 'STREAMING'
  | 'COMPLETE'
  | 'STARTED'
  | 'COMPLETED'
  | 'PROMISED'
  | 'REJECTED'
  | 'FAILED'
  | 'TIMED_OUT'
  | 'CANCELLED';

/** 所有块的公共字段（对应后端 {@code Block} 接口）。 */
export interface BlockBase {
  /**
   * 块身份，后端唯一确定：{@code thinking:<responseId>} / {@code text:<responseId>} /
   * {@code tool:<toolCallId>}；无 responseId 的旧数据退化为 {@code thinking|text:message:<行ID>}。
   *
   * <p>前端按它做 upsert 替换 —— 这是唯一的块身份，**不要再用内容指纹**。</p>
   */
  blockId: string;
  /** 判别式，与 {@link BlockType} 对齐 */
  type: BlockType;
  /** 产生该块的模型响应身份；旧数据可以缺失 */
  responseId?: string | null;
  /**
   * 响应内展示位置（THINKING=0 / TEXT=1 / TOOL=2..），先比较 responseId 再比较此字段。
   * 旧 UUID 历史保留原 responseOrder * 1000 + slot。
   */
  order: number;
  /** 块状态 */
  status: BlockStatus;
}

/** 思考块（对应后端 {@code ThinkingBlock}）。 */
export interface ThinkingBlock extends BlockBase {
  type: 'THINKING';
  /**
   * 思考正文。
   *
   * <p><b>字段名必须与后端一致（{@code text}）</b>：后端三个块 record 一律用
   * {@code @JsonProperty("text")} 序列化文本载荷。此处曾写作 {@code content}，
   * 于是运行时读到的永远是 {@code undefined} —— 而测试 fixture 也照抄了同一个错名，
   * 两边一起错、全绿通过，直到接通真实接口才暴露（投影后正文与思考全被清空）。</p>
   */
  text: string;
}

/** 正文块（对应后端 {@code TextBlock}）。 */
export interface TextBlock extends BlockBase {
  imageUrls?: string[];
  type: 'TEXT';
  /** 正文；字段名同 {@link ThinkingBlock.text}，必须与后端 {@code text} 对齐 */
  text: string;
  /** 正文归属：true=正文区，false=过程区；由后端唯一判定 */
  isBody: boolean;
}

/** 工具块（对应后端 {@code ToolBlock}）。 */
export interface ToolBlock extends BlockBase {
  type: 'TOOL';
  /** 工具调用行的持久化版本；尚未落库时为空，与轮次版本独立。 */
  version?: string | null;
  /** 工具调用 id（{@code call_xxx}），与 {@code ToolCallVO.id} 同源 */
  toolCallId: string;
  /** 工具名（仅展示） */
  toolName: string;
  /** 调用参数（JSON 字符串） */
  arguments?: string | null;
  /** 输出载荷（JSON 字符串；结论在 outcome 里） */
  output?: string | null;
  /** 变更行数统计（文件类工具）；未知为 null */
  plusLines?: number | null;
  minusLines?: number | null;
  /**
   * 该次编辑在文件中的行号区间（{@code 0} = 该侧不存在），来自后端持久化的
   * {@code _meta.fileEdit}。**历史消息能不能显示行号全靠它**。
   */
  oldStartLine?: number | null;
  oldEndLine?: number | null;
  newStartLine?: number | null;
  newEndLine?: number | null;
  /** 多处编辑时每处的行号区间，与入参 `edits` 按下标对应；单处编辑为空。 */
  editRanges?: Array<{oldStartLine: number; oldEndLine: number; newStartLine: number; newEndLine: number}> | null;
  /** 对应的文件编辑记录标识，需要按需取差异时用 */
  fileRecordId?: string | null;
  /**
   * 该工具调用所属的执行标识（字符串）。取差异的接口是
   * {@code /a/file-edits/{executionId}/{recordId}}，缺了它历史消息里的编辑行连「差异」入口都没有。
   */
  executionId?: string | null;
  /**
   * 命令进程退出码，来自 {@code _meta.commandOutput.exitCode}。
   *
   * <p>{@code null} = 没有这个信息（非命令工具、命令超时没跑完），与 {@code 0} 语义完全不同；
   * 渲染时不得把 null 当 0。</p>
   */
  exitCode?: number | null;
  /** 命令输出是否因预算被截断；非命令工具为空。 */
  truncated?: boolean | null;
}

/** 判别联合：拿到 {@code type} 即可安全收窄。 */
export type Block = ThinkingBlock | TextBlock | ToolBlock;

/**
 * 一轮的完整展示视图（对应后端 {@code TurnViewVO}）。
 *
 * <p><b>历史与实时共用</b>：历史查询以 {@code Map<turnId, TurnViewVO>} 随分页返回；
 * 实时以 {@code TURN_SNAPSHOT}（整轮）/ {@code BLOCK_UPSERT}（单块，blocks 只含变化块）下发。</p>
 */
export interface TurnViewVO {
  /** 块内容的**真实归属**会话（子会话即子会话自身；不是路由用的根会话） */
  sessionId: string;
  /** 业务轮次 id */
  turnId: string;
  /** 轮次状态（ACCEPTED/RUNNING/WAITING/COMPLETED/FAILED/CANCELLED） */
  status: string;
  /**
   * 该轮展示的更新批次号（单调不减）。
   *
   * <p>前端排序判据：{@code TURN_SNAPSHOT} 拿到**更小**的版本号即丢弃（乱序旧帧）。</p>
   * <p>⚠️ {@code BLOCK_UPSERT} 的版本号可能与前一次相等（工具收尾不改 chat_turn），
   * 因此**增量不做版本比较**，一律按 {@code blockId} 覆盖（天然幂等）。</p>
   * <p>⚠️ <b>线上是十进制字符串</b>：后端 {@code long} 经统一序列化约定输出为字符串
   * （同 id 的处理，见 {@code types/Event.ts} 头部说明）。比较前必须显式转数值 ——
   * 直接对字符串用 {@code <} 会做字典序比较，{@code "10" < "9"} 为真，
   * 导致第 10 帧之后所有合法新快照被误判成旧帧丢弃。</p>
   */
  viewVersion: string;
  /** 该轮的用户提问；旧数据可能为 null */
  userMessage?: string | null;
  userMessageId?: string | null;
  /** 委派身份随正文到达，不依赖另一次历史查询。 */
  parentTurnId?: string | null;
  userImageUrls?: string[];
  userAttachments?: MessageAttachment[];
  userInputSchemas?: import('./chatInputSchema').ChatInputSchema[];
  resumeSupplements?: { messageId: string; text: string; createdAt?: string | null }[];
  /** 块列表（已按 order 升序）；增量事件时只含变化的那一块 */
  blocks: Block[];
  /** 上下文用量快照；未配置上限或未采集为 null */
  metric?: ContextUsageVO | null;
  /**
   * 「本轮改动」清单（对应后端 {@code TurnViewVO.fileChanges}）。
   *
   * <p><b>随视图同帧到达</b>：卡片不再自己请求汇总。曾经是挂载后单独 fetch，
   * 结果会话加载完毕后卡片迟到、列表高度二次增长，视图被强行顶走一段。</p>
   */
  fileChanges?: TurnFileChangeVO[];
  /**
   * 本轮的发送意图（后端 {@code chat_turn.submit_mode} 的快照）。
   *
   * <p>{@code 'PLAN'} = 用户要求先出方案再动手；{@code 'AUTO'} / 缺省 = 普通提问。
   * 它不是界面状态的回声 —— 是**落库事实**，刷新和翻历史都必须一致，
   * 所以界面只读它，绝不按「当前输入区是不是 plan 模式」去推断历史消息。</p>
   */
  submitMode?: string | null;
  /** 本轮受理时生效的会话目标 ID；null = 本轮没有目标。 */
  goalId?: string | null;
}

/**
 * 一轮里单个文件的净改动（「本轮改动」清单的一行，对应后端 {@code TurnFileChangeVO}）。
 *
 * <p>数字是后端重放后算出的**净改动**，前端不得自行累加。</p>
 */
export interface TurnFileChangeVO {
  /** 文件绝对路径 */
  filePath: string;
  /** 净新增行数 */
  plusLines: number;
  /** 净删除行数 */
  minusLines: number;
  /** 本轮编辑次数 */
  edits: number;
  /** 该文件是否由本轮新建 */
  created: boolean;
  /** 执行标识，打开差异视图要用 */
  executionId?: string | null;
  /** 末条记录标识，打开差异视图要用 */
  recordId?: string | null;
  /** 差异能否点开；该文件本轮有可重放的记录就为 true（不限最新轮次） */
  diffAvailable?: boolean;
  /** 该文件在这次执行里是否已被按基线回填过（来自后端 rolled_back_at） */
  rolledBack?: boolean;
  /** 汇总时该路径已不是磁盘上的常规文件（被删掉、挪走）；这一行仍在清单里，只标「已删除」 */
  deleted?: boolean;
}

/** 上下文用量（对应后端 {@code ContextUsageMetric}）。 */
export interface ContextUsageVO {
  tokenCount: number;
  maxTokens: number;
  ratio: number;
}

/* ------------------------------------------------------------------ */
/* SSE 业务事件载荷                                                      */
/* ------------------------------------------------------------------ */

/**
 * 业务事件载荷（对应后端 {@code BlockEventType.BlockEventPayload}）。
 *
 * <p>SSE 事件名（{@code event:} 行）就是 {@code TURN_SNAPSHOT} 或 {@code BLOCK_UPSERT}，
 * 事件体即本接口的 JSON。</p>
 */
export interface BlockEventPayload {
  /** 块内容的真实归属会话（与 {@code view.sessionId} 同值，冗余便于分派） */
  sessionId: string;
  /** 业务轮次 id */
  turnId: string;
  /** 该轮展示的更新批次号（线上为十进制字符串，比较前需转数值） */
  viewVersion: string;
  /** 该轮视图；{@code BLOCK_UPSERT} 时 {@code blocks} 只含变化的块 */
  view: TurnViewVO;
}

/**
 * 把线上「十进制字符串」形式的{long}字段解析成数值。
 *
 * <p>后端 {@code long} 一律序列化为字符串（雪花 ID 超 JS 安全整数范围）；
 * 版本号同样如此。解析失败或缺失时回落到 {@code 0} —— 版本 0 表示「无信息」，
 * 既不冒充最新（不会误挡合法更新）也不冒充旧帧。</p>
 */
export function parseVersion(raw: unknown): number {
  if (typeof raw === 'number') return Number.isFinite(raw) ? raw : 0;
  if (typeof raw === 'string') {
    const n = Number(raw);
    return Number.isFinite(n) ? n : 0;
  }
  return 0;
}

/** SSE 业务事件名（对应后端 {@code BlockEventType}）。 */
export const BlockEventName = {
  /** 整轮快照：前端按 viewVersion 整轮替换 */
  TURN_SNAPSHOT: 'TURN_SNAPSHOT',
  /** 单块增量：前端按 blockId upsert */
  BLOCK_UPSERT: 'BLOCK_UPSERT',
} as const;

export type BlockEventNameValue = (typeof BlockEventName)[keyof typeof BlockEventName];
