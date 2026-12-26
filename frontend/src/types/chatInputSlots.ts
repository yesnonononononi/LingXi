import type {Component, InjectionKey} from 'vue';
import type {ModelConfig, ReasoningEffort} from './chat';
import type {ReasoningEffortOption} from '../composables/useReasoningEffort';
import type {ContextWindowOption} from '../composables/useContextWindow';
import type {ContextWindowPreset} from '../utils/enum';

/**
 * 上下文用量指示器插槽：**零回调**的纯展示边界（对应 ChatInputArea 1537–1573）。
 *
 * <p><b>容器常驻，不再按「有没有数据」整块卸载</b>：框架按 `usageReportInterval`（默认 5 个模型轮次）
 * 节流汇报用量，会话头几轮没有 `CONTEXT_UPDATE`；模型未配上下文窗口时采集结果本身就是 null。
 * 曾经用 `v-if` 按文本存在与否卸载环，表现就是「图标有时凭空消失」，故容器恒渲染，
 * 「有没有数据」改由 {@link ChatInputContextUsageSlotProps.hasUsage} 表达，消费者自行决定空环长什么样。</p>
 */
export interface ChatInputContextUsageSlotProps {
  readonly isDark: boolean;
  /** 已格式化的人读文本（形如 `12.3% · 24.6K / 200K 上下文已使用`）；**空串 = 尚未采集到用量**。 */
  readonly contextUsageText: string;
  /** 浮层文案，**永不为空**；未采集时是占位文案（`resolveContextUsageTip`）。 */
  readonly contextUsageTip: string;
  /** 是否已采集到用量：false 时环只该画空底轨，不要伪造百分比。 */
  readonly hasUsage: boolean;
  /** 环形进度的 stroke-dasharray 值（已按半径 6 算好，直接绑到 circle 上即可）；未采集时为 `0 <周长>`。 */
  readonly contextRingDash: string;
  /**
   * 悬浮浮层是否显示。
   *
   * <p><b>为什么这个状态必须由组件提供、而不是让默认实现自己监听鼠标</b>：触发区是**外层容器**
   * （`relative inline-flex h-7 …`，28px 高）的属性，容器归组件所有。若把 `mouseenter/mouseleave`
   * 挪进渲染器，触发区会缩到图标本身（18×18），同一位置的悬停行为就变了 —— 那是行为漂移，
   * 不属于「只替换容器内部内容」。</p>
   */
  readonly tooltipVisible: boolean;
}

/** Agent/团队驱动本轮时的「实际生效模型」信息（对应 602–639 的 drivenModel）。 */
export interface ChatInputDrivenModel {
  readonly text: string;
  readonly tip: string;
  /** true = 预设留空且没有可用默认模型（呈现警示色）。 */
  readonly missing: boolean;
  /** 点击徽标跳转的设置页签（缺省 `'agents'`；外部 ACP 跳 `'connections'`）。 */
  readonly settingsTab?: string;
}

/**
 * 模型选择器插槽（对应 **1575–1632 整段**）。
 *
 * <p><b>两个真实生产态由组件决定，不由消费者决定：</b>`drivenModel !== null` ⇒ 本轮由 Agent/团队
 * 驱动，选择器不参与本轮（原 1575–1597 的徽标态）；`drivenModel === null` ⇒ 选择器即权威（原 1599–1632）。</p>
 */
export interface ChatInputModelSelectorSlotProps {
  readonly isDark: boolean;
  readonly models: readonly ModelConfig[];
  readonly selectedModelId?: string | number;
  readonly drivenModel: ChatInputDrivenModel | null;
  /** 唯一模型变更入口（内部 `emit('updateModel', id)`）。消费者不得自行 emit。 */
  readonly onUpdateModel: (modelId: string | number) => void;
  /** 「去改预设」的唯一入口（内部 `emit('openSettingsTab', tab)`，原 1591 传 'agents'）。 */
  readonly onOpenSettingsTab: (tab: string) => void;
  /** 「打开模型编辑器」的唯一入口（内部 `emit('openModelEditor')`）。 */
  readonly onOpenModelEditor: () => void;
  /** 当前思考档位（后端真值）；收进模型选择菜单的二级菜单。 */
  readonly effort?: ReasoningEffort;
  /** 思考档位表（由弱到强）。 */
  readonly effortOptions?: readonly ReasoningEffortOption[];
  /** 思考档位落库中标记。 */
  readonly effortPending?: boolean;
  /** 是否已切到最强思考档位。 */
  readonly effortMaxed?: boolean;
  /** 唯一思考档位写入口（内部 `emit('updateReasoningEffort', effort)`）。 */
  readonly onUpdateEffort?: (effort: ReasoningEffort) => void;
  /** 当前上下文窗口档位（后端 settings.json 的 model.contextWindow 真值）。 */
  readonly contextWindow?: ContextWindowPreset;
  /** 上下文窗口档位表（由小到大）。 */
  readonly contextWindowOptions?: readonly ContextWindowOption[];
  /** 上下文窗口档位落库中标记。 */
  readonly contextWindowPending?: boolean;
  /** 唯一上下文窗口档位写入口（内部 `emit('updateContextWindow', preset)`）。 */
  readonly onUpdateContextWindow?: (preset: ContextWindowPreset) => void;
}

/**
 * 发送/停止按钮插槽（对应 1657–1683 的 SlingButton 整体）。
 *
 * <p>发送与停止是**同一个按钮的二态**：组件内 `onSendClick`（966）按 `isSending` 分流
 * `emit('stopGeneration')` / `handleSend()`。因此这里只暴露**一个** `onSend`，
 * 消费者不可能把「发送」与「停止」各接一次而双触发。</p>
 *
 * <p>配色不在这里透出：原 `colors`（5 个 hex 色）是写死色阶，主题包覆盖不到，
 * 且内置实现的按钮早已改成直接吃 `--lx-*` 令牌。自定义实现按 `isSending` / `armed`
 * 自己选令牌类即可，契约里不再有第二套色板。</p>
 */
export interface ChatInputSendButtonSlotProps {
  readonly isSending: boolean;
  /** `!!isSending || canSend`（926）：false 时应禁用按钮。 */
  readonly armed: boolean;
  readonly isDark: boolean;
  /** 唯一发送/停止入口。 */
  readonly onSend: () => void;
}

/**
 * 思考强度控件插槽（`conversation.input.effort`，对应 ChatInputEffortControl 整块）。
 *
 * <p><b>受控契约</b>：档位、浮层开合与全部写入口由组件给出，消费者不许自己再存一份档位
 * —— 真值在 userConfig store（后端 `user_configs.reasoning_effort`），自己缓存必然分叉。
 * 浮层开合也归组件：发送、切会话、焦点变化等宿主时机都会强制收起，消费者自建开合状态就关不掉。</p>
 */
export interface ChatInputEffortSlotProps {
  readonly isDark: boolean;
  /** 当前档位（后端真值）。 */
  readonly effort: ReasoningEffort;
  /** 档位表（由弱到强），渲染顺序即强度顺序。 */
  readonly options: readonly ReasoningEffortOption[];
  /** 正在落库：为 true 时展示同步中提示。 */
  readonly pending: boolean;
  /** 浮层是否展开（由组件裁决并通过 {@link onOpenChange} 请求变更）。 */
  readonly open: boolean;
  /** 是否已拉到最强档位（input 外壳的微光粒子与 `data-max` 样式依赖它）。 */
  readonly maxed: boolean;
  /** 唯一档位写入口：只表达意图，落库由宿主 store 负责。 */
  readonly onChange: (effort: ReasoningEffort) => void;
  /** 唯一浮层开合入口（关闭时宿主不抢焦点）。 */
  readonly onOpenChange: (open: boolean) => void;
  /** Esc 关闭并把焦点交回输入框。 */
  readonly onCloseFocus: () => void;
}

/**
 * 宿主可注册的输入区渲染器集合。字段缺省 = 使用内置默认实现。
 *
 * <p>结构刻意与 `ChatMessageSlotOverrides` 同构（只有 `Component` 字段、零事件字段），
 * 见 `types/chatMessageSlots.ts`；两侧**不共享**泛型基座，理由见设计文档 §2.2（J1–J4）。</p>
 */
export interface ChatInputSlotOverrides {
  readonly contextUsage?: Component<ChatInputContextUsageSlotProps>;
  readonly modelSelector?: Component<ChatInputModelSelectorSlotProps>;
  readonly sendButton?: Component<ChatInputSendButtonSlotProps>;
}

/** 能力注入键：由宿主（ChatView）provide，ChatInputArea inject。范式同 FILE_PREVIEW_KEY / CHAT_MESSAGE_SLOTS_KEY。 */
export const CHAT_INPUT_SLOTS_KEY: InjectionKey<ChatInputSlotOverrides> = Symbol('chat-input-slots');
