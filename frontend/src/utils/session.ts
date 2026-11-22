import type {ChatMessage, ChatSession, ChatTurn, SubSessionVO} from '../types/chat';
import type {TurnViewVO} from '../types/block';
import {upsertTurnViewIntoMessages} from '../views/chat/blockProjection';
import {t} from '../i18n';

/**
 * 会话历史的纯函数工具集（分组 / 摘要 / 树对账 / 视图投影 / 失败轮合成 / 导出）。
 *
 * <p><b>展示内容的唯一来源是后端轮次视图</b>：历史分页与实时快照共用
 * {@link upsertTurnViewIntoMessages}，本模块不再从原始消息行聚合任何字段。
 * 消息的分组（{@link groupMessagesByTurn}）与轮次摘要绑定（{@link buildMessageTurnMap}）
 * 仍按 turnId 进行 —— 它们只负责「把已是权威的气泡归组」，不产生内容。</p>
 */

/**
 * 归一化 turnId：字符串（雪花 ID 已 Long→String）保留，空值/缺失归为 null。
 *
 * <p>null 表示「归属未知」（旧数据），调用方须走降级路径，**不得**据此伪造统计。</p>
 */
function normalizeTurnId(value: unknown): string | null {
  if (value === undefined || value === null) return null;
  const s = String(value).trim();
  return s ? s : null;
}

/** 回答组：以 turnId 为唯一键的一段连续消息。 */
export interface AnswerGroup {
  /** 分组键：turnId；旧数据（归属未知）为 null。 */
  turnId: string | null;
  messages: ChatMessage[];
}

/**
 * 按 turnId 把消息切成回答组（渲染层唯一分组规则，主会话与子会话共用）。
 *
 * <p>规则（务必与后端契约一致）：</p>
 * <ol>
 *   <li>按服务端顺序遍历；USER 消息一律开启新组 —— 用户提问是轮次的起点；</li>
 *   <li>非 USER 消息：turnId 与当前组相同则并入，**不同必须拆组**，
 *       绝不能被旧的「USER 边界」逻辑跨轮次合并；</li>
 *   <li>turnId 为 null 的旧数据沿用「USER 边界」降级，且不伪造任何统计。</li>
 * </ol>
 */
export function groupMessagesByTurn(messages: ChatMessage[]): AnswerGroup[] {
  const groups: AnswerGroup[] = [];
  let current: AnswerGroup | null = null;
  for (const msg of messages) {
    const turnId = normalizeTurnId(msg.turnId);
    // USER 开新组；turnId 变化也开新组（含旧数据 null 的边界降级）。
    if (!current || msg.role === 'user' || current.turnId !== turnId) {
      current = { turnId, messages: [] };
      groups.push(current);
    }
    current.messages.push(msg);
  }
  return groups;
}

/** 消息 → 所属回答组的轮次摘要与组尾标记（主会话与子会话共用同一分组规则）。 */
export interface MessageTurnBinding {
  /** 该组所属轮次的权威摘要；null = 无摘要（旧数据 / 未采集），展示层须隐藏统计、绝不显示成 0。 */
  turn: ChatTurn | null;
  /** 是否为组尾：同一轮次只在组尾展示一次执行元信息。 */
  isGroupTail: boolean;
}

/**
 * 按 turnId 把消息分组，并把每组的轮次摘要（来自会话轮次表 `session.turns`）绑定到组内每条消息。
 *
 * <p>回答组的 token / 模型 / 耗时 / 状态是整轮属性，同组消息共享同一 turn。turnId 缺失
 * （旧数据）或轮次表无该键时保持 null —— 不得回落成会话累计用量或 0。</p>
 *
 * <p><b>键必须是消息对象引用，不能是 {@code m.id}</b>：聚合器会给同一轮的助手气泡发稳定
 * id（{@code msg-<sessionId>-turn-<turnId>}），跨页各聚合一次就会产生两条 <b>同 id 不同对象</b>
 * 的气泡；按 id 做键时后者覆盖前者，两条都被读成 {@code isGroupTail: true}，工具条在同一轮重复出现。
 * 键用对象引用后两条各自绑定，组尾仍唯一。</p>
 */
export function buildMessageTurnMap(
  messages: ChatMessage[],
  turns?: Record<string, ChatTurn> | null
): Map<ChatMessage, MessageTurnBinding> {
  const map = new Map<ChatMessage, MessageTurnBinding>();
  for (const group of groupMessagesByTurn(messages)) {
    const lastIdx = group.messages.length - 1;
    const turn = group.turnId != null ? turns?.[group.turnId] ?? null : null;
    group.messages.forEach((m, i) => {
      map.set(m, { turn, isGroupTail: i === lastIdx });
    });
  }
  return map;
}

/**
 * 逐页 union 合并轮次摘要表（键 = turnId，后到的覆盖先到的 —— 更新的快照更准确）。
 *
 * <p>返回新对象，不改动入参；缺失归一为 `{}`（无摘要 ≠ 用量为 0）。供消息对账与分页加载
 * 把每页下发的 turns 累积进会话实体的 `session.turns`。</p>
 */
export function mergeTurns(
  base: Record<string, ChatTurn> | null | undefined,
  incoming: Record<string, ChatTurn> | null | undefined
): Record<string, ChatTurn> {
  if (!base && !incoming) return {};
  return { ...(base ?? {}), ...(incoming ?? {}) };
}

/**
 * 合并不同分页的块视图表（键 = turnId）。
 *
 * <p><b>后到的覆盖先到的</b>：装配器按 turnId 读该轮的**全部**消息，与「本页切在哪」无关，
 * 因此任意一页给出的同轮视图都是完整的；而后发起的请求看到的是更新的库状态，故以它为准。
 * 与 {@link mergeTurns} 同口径，不做版本比较。</p>
 */
export function mergeTurnViews(
  base: Record<string, TurnViewVO> | null | undefined,
  incoming: Record<string, TurnViewVO> | null | undefined
): Record<string, TurnViewVO> {
  if (!base && !incoming) return {};
  return { ...(base ?? {}), ...(incoming ?? {}) };
}

/**
 * 会话是否处于「运行中」（进行中 或 挂起等待）。
 *
 * <p>生成中判据的唯一真源：受理是同步的（POST 立刻返回），只看 POST 会让界面在返回瞬间
 * 闪回可发送态；挂起（SUSPENDED）同样算运行中 —— 此时后端拒绝开新一轮，用户也不该能发。</p>
 */
export function isSessionRunning(runStatus: string | null | undefined): boolean {
  return runStatus === 'RUNNING' || runStatus === 'SUSPENDED';
}

export interface SessionActiveOptions {
  /** 当前是否有消息正在流式生成或在途提交 */
  isGenerating?: boolean;
  /** 当前处于选中态的会话 ID */
  activeSessionId?: string | number | null;
  /**
   * 权威全局状态字典（可选）：键是会话 ID，值是投影后的运行态。
   *
   * <p>`id` 参与匹配：字典的键与实体 ID 都可能是字符串形态的雪花 ID，
   * 而调用方（`applicationSessions.states`）的值本身带 `id`，用它兜住「键与实体 id 写法不一致」。</p>
   */
  applicationStates?: Map<string, {
    id?: string | number | null;
    runStatus?: string | null;
    renderStatus?: string | null;
    rootSessionId?: string | number | null;
  }>;
}

/**
 * 判断会话是否处于活跃状态（正在执行、挂起等待或流式生成中）。
 *
 * <p>删除会话的硬性门槛：处于活跃状态的会话一律禁止删除。
 * 判定依据包括：当前会话前台生成态、实体本身的 runStatus/renderStatus、
 * 子会话树的活跃态以及全局权威同步状态。</p>
 */
export function isSessionActive(
  session: Pick<ChatSession, 'id' | 'runStatus' | 'renderStatus' | 'subSessions'> | null | undefined,
  options?: SessionActiveOptions
): boolean {
  if (!session || session.id == null) return false;
  const idStr = String(session.id);

  // 1. 若当前会话正处于选中态且前台正在生成/提交，视为活跃
  if (options?.isGenerating && options.activeSessionId != null && idStr === String(options.activeSessionId)) {
    return true;
  }

  // 2. 本地实体自身的运行态或展示态
  if (isSessionRunning(session.runStatus)) {
    return true;
  }
  if (session.renderStatus === 'RUNNING') {
    return true;
  }

  // 3. 委派产生的子会话树任一处于活跃中
  if (session.subSessions?.some(sub => isSessionRunning(sub.runStatus) || sub.renderStatus === 'RUNNING')) {
    return true;
  }

  // 4. 全局权威会话状态（若有提供）
  if (options?.applicationStates) {
    for (const state of options.applicationStates.values()) {
      if (String(state.rootSessionId) === idStr || String(state.id ?? '') === idStr) {
        if (isSessionRunning(state.runStatus) || state.renderStatus === 'RUNNING') {
          return true;
        }
      }
    }
  }

  return false;
}

/**
 * 会话树对账时合并子会话：树只下发元数据、不带消息正文，按 id 保留旧 VO 上已加载的消息。
 *
 * <p><b>为什么不能整体替换</b>：{@code subSessions} 每次对账都被树的新 VO 替换，而新 VO 的
 * {@code messages} 是空的；直接替换会把已加载/已实时渲染的子会话历史整段丢掉，且分页守卫会
 * 让后续点击不再重拉（表现为「点了子会话卡片，历史一闪就没了，再点也不加载」）。
 * 保留同一个 {@code messages} 数组引用，实时 reducer 也才能继续写进当前数组。</p>
 *
 * <p>轮次摘要逐页 union（键 = turnId，后到覆盖先到），语义同 {@link mergeTurns}。</p>
 */
export function mergeSubSessionTree(
  previous: SubSessionVO[] | null | undefined,
  incoming: SubSessionVO[]
): SubSessionVO[] {
  const prevById = new Map<string, SubSessionVO>();
  for (const sub of previous ?? []) {
    if (sub?.id == null) continue;
    prevById.set(String(sub.id), sub);
  }
  return incoming.map(fresh => {
    const old = prevById.get(String(fresh.id));
    if (!old) return fresh;
    // 保留 VO 身份，避免在途历史响应写回已脱离会话树的旧对象。
    return Object.assign(old, {
      ...fresh,
      messages: old.messages ?? fresh.messages,
      turns: mergeTurns(old.turns, fresh.turns),
      turnViews: mergeTurnViews(old.turnViews, fresh.turnViews),
    });
  });
}

/**
 * 解析会话实体的根会话 id（订阅键与子会话归属判定的唯一真源）。
 *
 * <p>后端契约：{@code rootSessionId} 为 {@code 0}（{@code Session.ROOT_SESSION_ID}）或 null
 * 都表示「自身即根」。只有非空且非 {@code '0'} 时才回指真正的根，否则取会话自身 id ——
 * 把 {@code '0'} 当连接键会请求 {@code /a/completion/0/events}，后端 {@code Unknown session: 0} → HTTP 500。</p>
 *
 * <p>会话 id 一律是后端权威雪花 id（前端不再有临时会话），因此只有「非空且非 '0'」才回指根，
 * 否则取会话自身 id —— 把 {@code '0'} 当连接键会请求 {@code /a/completion/0/events}，
 * 后端 {@code Unknown session: 0} → HTTP 500。</p>
 */
export function resolveRootSessionId(session: ChatSession | null | undefined): string | null {
  if (!session) return null;
  const id = String(session.id);
  const declared = session.rootSessionId != null ? String(session.rootSessionId) : null;
  return declared && declared !== '0' ? declared : id;
}

/**
 * 历史分页响应 → 消息列表的**唯一入口**（与实时快照/增量同一条更新规则）。
 *
 * <p><b>为什么不做「从原始消息行聚合」</b>：后端每一轮都随响应下发完整的
 * {@link TurnViewVO}（含用户提问、块列表、order / isBody / status），这正是
 * 实时链路拿到的那份契约。现在两侧共用 {@link upsertTurnViewIntoMessages}：
 * 按 {@code sessionId + turnId} 定位、按 {@code viewVersion} 接受更新。</p>
 *
 * <p><b>合页语义</b>：调用方必须把多页的 {@code turnViews} 累积后再调用一次
 * （同一 turnId 横跨两页时，视它们为同一条的更新，按版本取新）。</p>
 *
 * @param sessionId 会话 id，参与气泡身份构造
 * @param turnViews 已累计的块视图表（键 = turnId）；这就是展示内容的唯一来源
 */
export function aggregateRecordsByIdentity(
  sessionId: string | number,
  turnViews?: Record<string, TurnViewVO> | null
): ChatMessage[] {
  const messages: ChatMessage[] = [];
  if (!turnViews) return messages;
  // 依次并入（而非先收集再按 key 遍历）：upsert 内部按雪花键决定插入位次，
  // 顺序无关，且每条视图的版本比较就地生效。
  for (const view of Object.values(turnViews)) {
    if (!view) continue;
    upsertTurnViewIntoMessages(messages, { ...view, sessionId: view.sessionId ?? String(sessionId) });
  }
  return messages;
}

/**
 * 为「失败但没有任何 assistant 行」的轮次合成组尾错误气泡。
 *
 * <p>失败轮次（如模型接口 400，一轮输出都没有）在 session_message 里常常只有 USER 行，
 * 而回答组的 FAILED 徽标只挂在 assistant 气泡（组尾）上 —— 缺行即徽标无处渲染，
 * 用户刷新后彻底看不见失败。此函数按 turns 权威数据合成错误气泡，与实时路径
 * （EXECUTION_FAILED 把原因写进气泡）同形；幂等：该轮次已有 assistant 行则不合成。</p>
 */
export function synthesizeFailedTurnBubbles(
  messages: ChatMessage[],
  turns: Record<string, ChatTurn>
): ChatMessage[] {
  const result = [...messages];
  for (const [turnId, turn] of Object.entries(turns || {})) {
    if (turn?.status !== 'FAILED') continue;
    if (result.some(m => m.role === 'assistant' && normalizeTurnId(m.turnId) === turnId)) continue;
    const synthetic: ChatMessage = {
      id: `synthetic-failed-${turnId}`,
      role: 'assistant',
      content: (turn.errorReason || '').trim() || t('turn.status.failed'),
      turnId,
      timestamp: Date.now(),
      isComplete: true,
      thoughtSteps: [],
      toolCalls: [],
      aiMessages: []
    };
    const lastIdx = result.map(m => normalizeTurnId(m.turnId)).lastIndexOf(turnId);
    if (lastIdx >= 0) result.splice(lastIdx + 1, 0, synthetic);
    else result.push(synthetic);
  }
  return result;
}

/** 格式化标准日期时间：YYYY-MM-DD HH:mm:ss。 */
function formatDateTime(value: number | Date | string | undefined | null): string {
  if (!value) return '';
  const date = typeof value === 'object' && value instanceof Date ? value : new Date(value);
  if (Number.isNaN(date.getTime())) return '';
  const pad = (n: number) => String(n).padStart(2, '0');
  const year = date.getFullYear();
  const month = pad(date.getMonth() + 1);
  const day = pad(date.getDate());
  const hours = pad(date.getHours());
  const minutes = pad(date.getMinutes());
  const seconds = pad(date.getSeconds());
  return `${year}-${month}-${day} ${hours}:${minutes}:${seconds}`;
}

/** 解析消息发送方角色文案。 */
function resolveSenderName(role: string): string {
  if (role === 'user') return t('chatExport.user');
  if (role === 'assistant') return t('chatExport.assistant');
  if (role === 'system') return t('chatExport.system');
  return role;
}

/** 构造消息元信息副标题（模型名称、时间戳与工具调用概括）。 */
function buildMessageMetaLine(message: ChatMessage): string | null {
  const parts: string[] = [];
  if (message.model && message.role === 'assistant') {
    parts.push(`${t('chatExport.model')}：${message.model}`);
  }
  const timeStr = formatDateTime(message.timestamp);
  if (timeStr) {
    parts.push(`${t('chatExport.time')}：${timeStr}`);
  }
  if (message.role === 'assistant' && message.toolCalls && message.toolCalls.length > 0) {
    parts.push(t('chatExport.toolInvocations', { count: message.toolCalls.length }));
  }
  if (parts.length === 0) return null;
  return `> *${parts.join(' · ')}*`;
}

/** 会话 Markdown 导出可选参数。 */
export interface SessionMarkdownExportOptions {
  exportTime?: number | Date | string;
}

/**
 * 把会话消息拼成可下载的工程级规范 Markdown 正文（导出入口的唯一内容构造点）。
 *
 * <p>特性：
 * 1. 结构化 YAML Frontmatter 与元数据概览表，便于 Obsidian / Notion 归档；
 * 2. 剥离 Emoji 图标，规范角色文案与轮次边界；
 * 3. 过滤未发送气泡与无实质内容的幽灵气泡，工具调用以折叠块摘要输出；
 * 4. 保持纯函数无副作用，支持测试环境时间注入。</p>
 *
 * @param title    会话标题（空串回落「灵犀会话记录」）
 * @param messages 消息数组
 * @param options  导出参数（如导出时间注入）
 */
export function buildSessionMarkdown(
  title: string | undefined,
  messages: ChatMessage[],
  options?: SessionMarkdownExportOptions
): string {
  const resolvedTitle = title?.trim() || t('chatExport.defaultTitle');
  const exportTime = formatDateTime(options?.exportTime ?? new Date());

  // 过滤未发送气泡与正文为空的幽灵气泡，杜绝导出空白标题与冗余结构
  const validMessages = messages.filter(message => {
    if (message.unsent) return false;
    return typeof message.content === 'string' && message.content.trim().length > 0;
  });

  if (validMessages.length === 0) {
    return `# ${resolvedTitle}\n\n> *(${t('chat.view.nothingToExport')})*\n`;
  }

  const groups = groupMessagesByTurn(validMessages);
  const turnCount = groups.length;
  const messageCount = validMessages.length;

  // YAML Frontmatter (规范技术文档与知识库元数据)
  const safeTitle = resolvedTitle.replace(/\\/g, '\\\\').replace(/"/g, '\\"');
  const frontmatter = [
    '---',
    `title: "${safeTitle}"`,
    `date: "${exportTime}"`,
    'generator: "agent"',
    `turns: ${turnCount}`,
    `messages: ${messageCount}`,
    '---',
  ].join('\n');

  // 概览信息表
  const overviewTable = [
    `# ${resolvedTitle}`,
    '',
    `| ${t('chatExport.overviewField')} | ${t('chatExport.overviewValue')} |`,
    '|:---|:---|',
    `| **${t('chatExport.exportedAt')}** | ${exportTime} |`,
    `| **${t('chatExport.dialogueTurns')}** | ${t('chatExport.totalTurns', { count: turnCount })} |`,
    `| **${t('chatExport.totalMessages')}** | ${t('chatExport.messageCountValue', { count: messageCount })} |`,
    `| **${t('chatExport.exportFormat')}** | ${t('chatExport.exportFormatValue')} |`,
  ].join('\n');

  // 对话轮次正文
  const renderedGroups = groups.map((group, groupIndex) => {
    const padIndex = String(groupIndex + 1).padStart(2, '0');
    const roundHeading = `## ${t('chatExport.roundHeader', { index: padIndex })}`;

    const groupContent = group.messages.map(message => {
      const sender = resolveSenderName(message.role);
      const blocks: string[] = [`### ${sender}`];

      const metaLine = buildMessageMetaLine(message);
      if (metaLine) {
        blocks.push(metaLine);
      }

      if (typeof message.content === 'string' && message.content.trim().length > 0) {
        blocks.push(message.content.trim());
      }

      return blocks.join('\n\n');
    }).join('\n\n');

    return `${roundHeading}\n\n${groupContent}`;
  });

  const headerSection = `${frontmatter}\n\n${overviewTable}`;
  return [headerSection, ...renderedGroups].join('\n\n---\n\n') + '\n';
}
