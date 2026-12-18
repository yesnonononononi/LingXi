import type {ChatMode, SubmitMode} from '../types/chat';

/**
 * 输入栏斜杠命令的**纯解析层**。
 *
 * <p><b>为什么要把解析抽出来</b>：命令的历史实现是「watch(inputText) 看到 /plan 就改写文本」，
 * 于是任何写入 inputText 的路径（宿主 setInputText 回填历史消息、prompt 优化草稿回填、
 * 粘贴、编辑重发）都会被当成「用户敲了命令」，静默吞掉用户内容。解析与文本状态解耦之后，
 * 副作用只能发生在两个明确时机：用户显式选中菜单项，或 submit 时解析本次输入。</p>
 *
 * <p>本模块是纯函数，没有任何 Vue 依赖（只引用类型），因此可以被单测逐条钉死。</p>
 */

/**
 * 命令名清单：必须与 ChatInputArea 的快捷指令菜单 id 一一对应，
 * 因此这里的「已知命令」判定同时决定了「整段输入是不是一个命令 token」。
 */
export const CHAT_COMMAND_NAMES: readonly string[] = [
  'plan',
  'goal',
  'compact',
  'export',
  'agent',
  'optimize-prompt',
  'side-chat',
  'scheduled-tasks',
];

/**
 * 不接受正文的命令。
 *
 * <p>这些命令是「一次动作」而不是「一段输入」：`/compact` 只压缩当前上下文，没有可调参数。
 * 带着正文发它，说明用户以为能「按这段要求压缩」—— 静默丢弃正文就是吞掉他写的内容，
 * 安静压缩又等于答非所问。所以一律拒绝并保留正文，让他自己决定怎么处理。</p>
 */
export const CHAT_COMMAND_NO_BODY: readonly string[] = ['compact', 'side-chat', 'scheduled-tasks'];

/** 斜杠命令的解析结果：命令名 + 命令之后的正文。 */
export interface ChatCommandDraft {
  /** 命令名（保持用户原样大小写，判定已知命令时另行规范化）。 */
  name: string;
  /** 命令后面的正文（已去掉命令与正文之间的空白）；没有正文时为空串。 */
  body: string;
}

/** 中文说明：只有「/命令名」后跟空白或直接结束，才算命令；「/plan把这段」这类连写不解释成命令。 */
const COMMAND_PATTERN = /^\/([A-Za-z][A-Za-z0-9-]*)(\s[\s\S]*)?$/;

/** 从命令锚点起到末尾「只是一个命令 token」（允许是命令名前缀，如 "/pl"）时使用的形态判据。 */
const TOKEN_ONLY_PATTERN = /^\/([A-Za-z][A-Za-z0-9-]*)?\s*$/;

/** 唤起快捷指令菜单的字符。 */
const COMMAND_TRIGGER = '/';

/**
 * 把命令锚点夹进 `[0, 文本长度]`。
 *
 * <p>锚点是「用户敲下那个斜杠时光标前一位的下标」：光标在行首敲 `/` 时算出 0，
 * 而调用方（提交路径）没有光标信息，直接给 0 表示从行首算起。</p>
 *
 * @param text 输入框全文
 * @param anchor 命令锚点
 * @returns 合法锚点
 */
function clampAnchor(text: string, anchor: number): number {
  return Math.min(Math.max(anchor, 0), text.length);
}

/** 一次输入事件里与「是不是敲了个斜杠」相关的字段。 */
export interface CommandInputProbe {
  /** 输入类型（`InputEvent.inputType`）：粘贴 / 拖入不算敲击。 */
  inputType?: string;
  /** 本次插入的文本（`InputEvent.data`）。 */
  data?: string | null;
  /** 是否处于输入法组合中。 */
  isComposing?: boolean;
}

/**
 * 本次输入是否敲进了一个斜杠（快捷指令菜单的**唯一**唤起条件）。
 *
 * <p>判据只落在事件自己身上：粘贴与拖入带的是整段内容、组合输入还没上屏，
 * 三种情况都不该弹出菜单。用事件判定而不是跨事件的标记，是因为「设置标记后文本没变化」
 * 时标记会残留，下一次真实输入就被误判成粘贴，菜单于是莫名其妙不弹。</p>
 *
 * @param probe 输入事件里与本判据相关的字段
 * @returns true = 应当在光标处唤出快捷指令菜单
 */
export function isCommandMenuTrigger(probe: CommandInputProbe): boolean {
  if (probe.isComposing) {
    return false;
  }
  const type = probe.inputType ?? '';
  if (type === 'insertFromPaste' || type === 'insertFromDrop') {
    return false;
  }
  return probe.data === COMMAND_TRIGGER;
}

/**
 * 菜单筛选用的关键词：命令锚点之后、去掉首尾空白并小写。
 *
 * <p>取「锚点之后全部文本」而不是只取命令名，是为了让「/plan 接着写正文」时过滤落空、
 * 菜单自动收起，而不是一直挂在输入框上方。</p>
 *
 * @param text 输入框全文
 * @param anchor 命令锚点
 * @returns 筛选关键词（空串 = 还没开始筛选）
 */
export function resolveCommandQuery(text: string, anchor: number): string {
  return text.slice(clampAnchor(text, anchor) + 1).trim().toLowerCase();
}

/**
 * 解析整段输入里的斜杠命令。
 *
 * @param text 输入框全文
 * @returns 命令草稿；不是「/命令名」形态时返回 null（调用方据此按普通文本处理）
 */
export function resolveChatCommandDraft(text: string): ChatCommandDraft | null {
  if (typeof text !== 'string') {
    return null;
  }
  const matched = COMMAND_PATTERN.exec(text);
  if (!matched) {
    return null;
  }
  const name = matched[1] ?? '';
  if (name === '') {
    return null;
  }
  return { name, body: (matched[2] ?? '').replace(/^\s+/, '') };
}

/**
 * 命令名是否为已知命令（大小写不敏感）。
 *
 * @param name 待判定命令名
 * @returns true = 是输入栏支持的命令
 */
export function isChatCommandName(name: string): boolean {
  const normalized = (name ?? '').toLowerCase();
  return normalized !== '' && CHAT_COMMAND_NAMES.includes(normalized);
}

/**
 * 从命令锚点起到末尾是否「只是一个命令 token」，没有任何正文。
 *
 * <p>允许命令名前缀（用户还在筛选菜单，如 "/pl"），因为此时清空不损失任何用户内容；
 * 而 "/帮我修这个bug"、"<code>/plan 正文</code>" 这类带正文的输入一律返回 false ——
 * 它们承载用户已经写下的内容，绝不允许被清空。</p>
 *
 * <p>锚点是「斜杠在文本里的下标」：行首敲斜杠时锚点为 0，判据与「整段输入只是一个命令 token」
 * 完全等价；正文写完在末尾补斜杠时锚点落在正文之后，判据就只看那一段待删的命令 token。</p>
 *
 * @param text 输入框全文
 * @param anchor 命令锚点
 * @returns true = 可以安全清空这一段
 */
export function isCommandTokenOnly(text: string, anchor = 0): boolean {
  if (typeof text !== 'string') {
    return false;
  }
  const matched = TOKEN_ONLY_PATTERN.exec(text.slice(clampAnchor(text, anchor)));
  if (!matched) {
    return false;
  }
  const token = (matched[1] ?? '').toLowerCase();
  // 只有一个 "/"：菜单还在筛选阶段，清掉它不损失信息。
  if (token === '') {
    return true;
  }
  return CHAT_COMMAND_NAMES.some(name => name.startsWith(token));
}

/**
 * 菜单选中命令后应当保留的文本。
 *
 * <p>这是**唯一**的清空判据：所有命令共用它，不允许每个菜单项各写一套清空逻辑。</p>
 *
 * @param text 选中命令前的输入框全文
 * @param anchor 命令锚点（默认 0 = 从行首算起，与提交路径同一口径）
 * @returns 删掉命令 token 后的文本；token 后面还有正文时原样返回用户内容
 */
export function resolveTextAfterCommandSelect(text: string, anchor = 0): string {
  if (!isCommandTokenOnly(text, anchor)) {
    return text;
  }
  return text.slice(0, clampAnchor(text, anchor)).replace(/\s+$/, '');
}

/**
 * 解析 submit 时输入里的命令调用。
 *
 * @param text 输入框全文
 * @returns 已知命令的调用（含正文）；不是已知命令时返回 null
 */
export function resolveChatCommandInvocation(text: string): ChatCommandDraft | null {
  const draft = resolveChatCommandDraft(text);
  if (!draft || !isChatCommandName(draft.name)) {
    return null;
  }
  return { name: draft.name.toLowerCase(), body: draft.body };
}

/**
 * 该命令是否不接受正文（大小写不敏感）。
 *
 * @param name 命令名
 * @returns true = 这个命令只能单独发，不能带参数
 */
export function isBodylessChatCommand(name: string): boolean {
  const normalized = (name ?? '').toLowerCase();
  return normalized !== '' && CHAT_COMMAND_NO_BODY.includes(normalized);
}

/**
 * 这次提交是否是「不接受正文的命令被塞了正文」。
 *
 * <p>提交层用它决定：拒绝执行并保留用户写的内容。前端与后端各校验一次 ——
 * 只在前端拦，绕过界面（直接打接口）就没人管了。</p>
 *
 * @param draft 解析出的命令草稿；普通文本传 null
 * @returns true = 应当拒绝执行
 */
export function hasUnexpectedCommandBody(draft: ChatCommandDraft | null): boolean {
  if (!draft || !isBodylessChatCommand(draft.name)) {
    return false;
  }
  return draft.body.trim() !== '';
}

/** 本次发送的最终形态（submit 解析结果）。 */
export interface ChatSendDraft {
  /** 真正发给模型的正文（已剥离命令 token，正文一个字都不丢）。 */
  text: string;
  /** 本轮的发送模式：`/plan` 前缀会把这一条切到 plan，其余沿用受控模式的当前值。 */
  mode: ChatMode;
  /** 提交时识别出的命令名；null = 普通文本。 */
  command: string | null;
}

/**
 * 计算本次发送的正文与发送模式。
 *
 * <p>`/plan 把这段重构成策略模式` 在第 0 帧之前就被解析：模式切到 plan，正文原样保留进消息；
 * 而没有命令前缀的普通文本一律原样发送，模式沿用受控模式当前值。</p>
 *
 * @param text 输入框全文
 * @param mode 受控模式的当前值
 * @returns 发送草稿
 */
export function resolveChatSendDraft(text: string, mode: ChatMode): ChatSendDraft {
  const invocation = resolveChatCommandInvocation(text);
  if (!invocation) {
    return { text, mode, command: null };
  }
  return {
    text: invocation.body,
    mode: invocation.name === 'plan' ? 'plan' : mode,
    command: invocation.name,
  };
}

/**
 * 界面模式到后端发送意图的映射。
 *
 * <p>前端用小写字面量，后端 `SubmitMode` 是枚举名：转换只在这里发生，
 * 请求层不再各自 `toUpperCase()`。</p>
 *
 * @param mode 界面模式
 * @returns 后端契约值
 */
export function toSubmitMode(mode: ChatMode): SubmitMode {
  return mode === 'plan' ? 'PLAN' : mode === 'ask' ? 'ASK' : 'AUTO';
}

/**
 * 后端发送意图到界面模式的逆向映射（与 {@link toSubmitMode} 成对，同样只在这一处发生）。
 *
 * <p>会话行的 {@code submit_mode} 是下一轮默认意图的落库位置，界面模式由它派生；
 * 无法识别的取值一律当普通发送，不把脏数据当成计划模式。</p>
 *
 * @param submitMode 后端契约值（缺省为普通发送）
 * @returns 界面模式
 */
export function toChatMode(submitMode: SubmitMode | string | null | undefined): ChatMode {
  const normalized = String(submitMode ?? '').trim().toUpperCase();
  return normalized === 'PLAN' ? 'plan' : normalized === 'ASK' ? 'ask' : 'auto';
}
