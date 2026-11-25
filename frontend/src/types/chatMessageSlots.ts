import type {Component, InjectionKey} from 'vue';
import type {ChatMessage, ChatTurn, SubSessionVO} from './chat';
import type {TokenInfo} from './Event';
import type {PastedDocument} from '../utils/pastedDocument';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {ThinkingScrollApi} from '../components/chat/process/processRenderers';

/** 执行状态摘要（`execStatusMeta` 的对外投影，行 1295–1306）。null = 无轮次摘要。 */
export interface ChatMessageExecStatusMeta {
  readonly text: string;
  readonly running: boolean;
  readonly failed: boolean;
  /** 失败原因全文；非失败态恒为 ''。 */
  readonly errorReason: string;
}

/** 正文插槽 props：只给「渲染正文所必需」的 3 项，不含组件内部状态。 */
export interface ChatMessageBodySlotProps {
  /** 消息本体：渲染器需要 content / isThinking / isExploring / tokenInfo 等，一律从这里取，禁止消费者另行 import 会话状态。 */
  readonly message: ChatMessage;
  readonly isDark: boolean;
  /** = `message.isThinking && !message.isExploring`（与行 539/545 的判定完全同源）。 */
  readonly isThinking: boolean;
}

/** 操作区插槽 props：10 个只读字段 + 1 个回调（共 11 项），全部来自组件内已有的 computed，消费者一律不重算。 */
export interface ChatMessageActionsSlotProps {
  /** 渲染器注册在宿主级（不是每个 item 一份），必须靠它拿到「当前是哪条消息」。 */
  readonly message: ChatMessage;
  readonly isDark: boolean;
  /** 操作区的时机值（外层 v-if 已由组件裁决，这里只用于消费者内部条件渲染）。 */
  readonly isMessageCompleted: boolean;
  readonly execStatusMeta: ChatMessageExecStatusMeta | null;
  readonly showExecutionMeta: boolean;
  readonly tokenUsage: TokenInfo | null;
  /** 组尾所属轮次：默认实现要把它透给 TokenUsagePopover 的 modelName / modelProvider（行 583–584）。 */
  readonly turn: ChatTurn | null;
  readonly displayDuration: string;
  readonly displayTime: string;
  readonly copied: boolean;
  /**
   * 复制行为的**唯一**执行入口。消费者只能"调用"，不能"改成 emit"——
   * 该回调内部即 `void copyContentRaw(props.message.content)`（行 1317），不经 context / 不经 emits，
   * 因此不会出现"同一次点击走两条路径"（论证见 §4.3）。
   */
  readonly copyContent: () => void;
  /**
   * 复制任意文本到剪贴板的**唯一**宿主动作。
   * 替换实现不得自己调 navigator.clipboard，否则会出现两条写入路径与两套反馈。
   */
  readonly copyText: (text: string) => void;
  /**
   * 从这里分叉：把该组轮次及之前的历史复制成新的独立会话。
   *
   * <p>回调由宿主（ChatView → useChatView）提供；替换实现也要照抄 {@link canBranch} 的判定，
   * 不要自己猜「能不能分叉」。</p>
   */
  readonly onBranch: () => void;
  /** 能否分叉：轮次快照未到或当前正在生成时为 false（后端同样会拒，别让用户白点一次）。 */
  readonly canBranch: boolean;
  /** 分叉按钮的 title：禁用时说明为什么不能点。 */
  readonly branchTitle: string;
}

/** 用户消息气泡插槽 props。 */
export interface ChatMessageUserBodySlotProps {
  readonly message: ChatMessage;
  readonly isDark: boolean;
  readonly parsedText: string;
  readonly documents: readonly PastedDocument[];
  readonly imageUrls: readonly string[];
  readonly displayTime: string;
  readonly copied: boolean;
  readonly canResend: boolean;
  readonly resendTitle: string;
  readonly copyContent: () => void;
  readonly onResendUnsent: () => void;
  readonly onEditResend: () => void;
  readonly onPreviewImage: (url: string, index: number) => void;
  readonly onPreviewDocument: (doc: PastedDocument) => void;
}

/**
 * 用户提问气泡外壳插槽 props（hoc）。
 *
 * <p>这是<b>装饰点</b>：默认槽内容是宿主渲染好的气泡本体，插件包一层做玻璃边框、光晕、角标就够用。
 * 只给「要不要加装饰」的判断依据，正文渲染与动作回调一律留在 `userBody` 插槽，
 * 免得同一个气泡出现两套渲染入口。</p>
 */
export interface ChatMessageUserBubbleSlotProps {
  readonly message: ChatMessage;
  readonly isDark: boolean;
  readonly hasImages: boolean;
  readonly hasDocuments: boolean;
  readonly hasText: boolean;
}

/** 消息列表项整行插槽 props（在 ChatMessageList 中替换整行 ChatMessageItem）。 */
export interface ChatMessageItemSlotProps {
  readonly message: ChatMessage;
  readonly taskRecipientName?: string;
  readonly subSessions?: SubSessionVO[];
  readonly sessionId?: string | number;
  readonly isDark?: boolean;
  readonly turn?: ChatTurn | null;
  readonly isGroupTail?: boolean;
  readonly isLastAssistant?: boolean;
  readonly isSending?: boolean;
  readonly canResend?: boolean;
  readonly dockPendingInteractionCards?: boolean;
  readonly onSelectSubSession: (id: string | number) => void;
  readonly onResendUnsent: (messageId: string) => void;
  readonly onEditResend: (message: ChatMessage) => void;
}

/** 过程区思考步骤插槽 props。 */
export interface ProcessThoughtSlotProps {
  readonly item: ImageProcessItem;
  readonly isDark: boolean;
  readonly isRunningTurn: boolean;
  readonly isMessageComplete?: boolean;
  readonly messageIsSuspended: boolean;
  readonly scroll: ThinkingScrollApi;
}

/** 过程区工具调用插槽 props。 */
export interface ProcessToolSlotProps {
  readonly item: ImageProcessItem;
  readonly isDark: boolean;
  readonly sessionId?: string | number;
  readonly fileEdits?: ChatMessage['fileEdits'];
}

/** 过程区子代理协同插槽 props。 */
export interface ProcessSubAgentSlotProps {
  readonly item: ImageProcessItem;
  readonly isDark: boolean;
  readonly subSessions?: SubSessionVO[];
  readonly onSelectSubSession: (id: string | number) => void;
}

/** 宿主可注册的渲染器集合。缺省（undefined / 字段缺省）= 使用内置默认实现。 */
export interface ChatMessageSlotOverrides {
  readonly body?: Component<ChatMessageBodySlotProps>;
  readonly actions?: Component<ChatMessageActionsSlotProps>;
  readonly userBody?: Component<ChatMessageUserBodySlotProps>;
  readonly messageItem?: Component<ChatMessageItemSlotProps>;
  readonly processThought?: Component<ProcessThoughtSlotProps>;
  readonly processTool?: Component<ProcessToolSlotProps>;
  readonly processSubAgent?: Component<ProcessSubAgentSlotProps>;
}

/** 能力注入键：由宿主（ChatView）provide，Item inject。沿用 FILE_PREVIEW_KEY 的既有范式（types/filePreview.ts:30）。 */
export const CHAT_MESSAGE_SLOTS_KEY: InjectionKey<ChatMessageSlotOverrides> = Symbol('chat-message-slots');
