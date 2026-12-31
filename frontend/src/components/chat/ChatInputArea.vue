<script setup lang="ts">
import {computed, inject, nextTick, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {globalCommandRegistry} from '../../extensions';
import {Cancel01Icon, Mic01Icon, PlusSignIcon, Tick02Icon} from '@hugeicons/core-free-icons';
import {HugeiconsIcon, type IconArray} from '@hugeicons/vue';
import AgentAvatar from '../common/AgentAvatar.vue';
import ImageLightbox from '../common/ImageLightbox.vue';
import SparkTrail from '../common/SparkTrail.vue';
import ChatInputPlusMenu from './ChatInputPlusMenu.vue';
import ChatInputAccessMenu from './ChatInputAccessMenu.vue';
import ChatInputBranchMenu from './ChatInputBranchMenu.vue';
import ChatInputFileMentionMenu from './ChatInputFileMentionMenu.vue';
import ChatInputInlineTag from './ChatInputInlineTag.vue';
import {CHAT_COMMAND_ICONS} from './commandIcons';
import type {ChatInputPageContext} from '../../types/chatInputCommands';
import type {
  ChatInputContextUsageSlotProps,
  ChatInputModelSelectorSlotProps,
  ChatInputSendButtonSlotProps
} from '../../types/chatInputSlots';
import {CHAT_INPUT_SLOTS_KEY} from '../../types/chatInputSlots';
import type {CommandActionContext} from '../../extensions/commands/registry';
import {composePageContextPrompt} from '../../utils/pageContextPrompt';
import type {
  AgentPermissionMode,
  AgentVO,
  McpConnectionStateVO,
  McpVO,
  ModelConfig,
  ReasoningEffort,
  RemoveBranchWorktreeRequest,
  TeamVO,
  WorkspaceBranchState,
  WorkspaceEnvType
} from '../../types/chat';
import {reasoningEffortOptions} from '../../composables/useReasoningEffort';
import {contextWindowOptions} from '../../composables/useContextWindow';
import type {ContextWindowPreset} from '../../utils/enum';
import {TeamAPI} from '../../services/team';
import {McpAPI} from '../../services/mcp';
import {AcpPeerAPI, type AcpPeerView} from '../../services/acpPeers';
import {AgentAPI} from '../../services/agent';
import {isOk} from '../../utils/api';
import {nextMcpStatus} from '../../utils/mcpStatus';
import {type ChatDraftAttachment, useChatImageAttachments} from '../../composables/useChatImageAttachments';
import {useChatFileMentions} from '../../composables/useChatFileMentions';
import type {WorkspaceDirEntry} from '../../types/filePreview';
import {isFileMentionTrigger, stripFileMentionTrigger} from '../../utils/fileMention';
import type {DraftImageRef, SessionAttachmentRef} from '../../services/draft';
import {draftImageUrl} from '../../services/draft';
import {useSkillList} from '../../composables/useSkillList';
import {isPromptOptimizationCommand, usePromptOptimization} from '../../composables/usePromptOptimization';
import {useConfirm} from '../../composables/useConfirm';
import {useVoiceInput} from '../../composables/useVoiceInput';
import {toast} from '../../composables/useToast';
import {isImageAvatar} from '../../utils/avatar';
import PastedDocumentCard from './PastedDocumentCard.vue';
import PastedDocumentPreviewModal from './PastedDocumentPreviewModal.vue';
import {
  composeMessageWithDocuments,
  createPastedDocument,
  isLargePastedText,
  type PastedDocument
} from '../../utils/pastedDocument';
import {t} from '../../i18n';
import {runInputShortcut, useShortcuts} from '../../composables/useShortcuts';
import {
  activateInputCommandContext,
  provideInputCommandContext,
  runBeforeSendHooks,
  runInputKeydownHooks,
  togglePlugin,
  usePluginHost
} from '../../plugins/pluginHost';
import {
  isAccessModeMismatch,
  resolveAccessBadgeKey,
  resolveAccessTipKey,
  resolveSandboxState,
} from '../../utils/accessModePresentation';
import ChatInputContextUsage from './ChatInputContextUsage.vue';
import {registerWindowFileDropTarget, type WindowFileDropHandle} from './windowFileDrop';
import {
  resolveContextRingDash,
  resolveContextUsageRatio,
  resolveContextUsageText,
  resolveContextUsageTip
} from '../../views/chat/contextUsagePresentation';
import ChatInputModelSelector from './ChatInputModelSelector.vue';
import ChatInputSendButton from './ChatInputSendButton.vue';
import ChatRadialActions from './ChatRadialActions.vue';
import {ICON_BTN, MUTED} from '../../utils/promptBarStyles';
import {
  BROWSER_CONTROL_SKILL_NAME,
  hasUnexpectedCommandBody,
  isCommandMenuTrigger,
  rankCommandCandidates,
  resolveChatCommandDraft,
  resolveChatSendDraft,
  resolveCommandQuery,
  resolveTextAfterCommandSelect,
} from '../../utils/chatCommand';
import LxInput from '../common/LxInput.vue';
import ImageReviewWorkbenchModal from './ImageReviewWorkbenchModal.vue';
import type {
  ChatInputSchema,
  ImageReviewDraftItem,
  ImageReviewSchema,
} from '../../types/chatInputSchema';

const props = defineProps<{
  isSending?: boolean;
  /**
   * 暂停态恢复动作（继续 / 发送 / 入队）：会话挂起且无待审批卡片时由宿主注入，缺省不展示。
   *
   * <p>动作条挂在发送按钮上方，鼠标进入按钮才淡入 —— 暂停态不占消息区版面。
   * 「发送」把输入框正文与粘贴的大文本文档卡片一起作为补充要求随恢复提交，受理成功才清掉已提交内容；
   * 图片与文件附件没随补充提交，仍留在输入框里。</p>
   */
  pausedActions?: { resuming: boolean; resume: (input?: string) => Promise<boolean> } | null;
  /**
   * 执行中的暂停动作：会话运行中且可交互暂停时由宿主注入，缺省不展示。
   *
   * <p>与 {@link pausedActions} 互斥（一个 RUNNING、一个 SUSPENDED），挂在同一个悬浮辐射位，
   * 只有主按钮 hover/聚焦时才淡入 —— 执行中不占消息区版面。</p>
   */
  pauseControl?: { pausing: boolean; pause: () => Promise<boolean> } | null;
  /**
   * 手工压缩（`/compact`）在途。
   *
   * <p>压缩是一次几十秒级的模型调用，界面必须给出「正在压」的反馈，否则用户只会重复点，
   * 而后端第二次必然以「在执行中 / 用量不足 20%」拒绝，看着像坏了。同时在途期间禁止发送：
   * 后端要写回会话上下文正文，此时再起一轮就是在和压缩抢同一份上下文。</p>
   */
  isCompacting?: boolean;
  /**
   * 当前会话的目标正文（null = 没有进行中的目标）。
   *
   * <p>只用来渲染徽标，不参与判定：目标是后端的会话级事实，界面**不得**自己推断它是否达成。</p>
   */
  activeGoal?: string | null;
  /** 把文件上传到当前会话的草稿并拿回权威图片引用；返回 null 表示失败。 */
  uploadDraftImage?: (file: File) => Promise<DraftImageRef | null>;
  /** 从当前会话的草稿里删掉一张图（张数上限数的是磁盘，所以必须真删）。 */
  deleteDraftImage?: (imageId: string) => Promise<void>;
  /** 把文档或纯文本附件上传到当前会话并拿回权威标识；返回 null 表示失败。`sourcePath` 是工作区相对来源路径（可选）。 */
  uploadAttachment?: (file: File, sourcePath?: string) => Promise<SessionAttachmentRef | null>;
  queueMessage?: (text: string, plan: boolean, agentId: string | number | null | undefined, images: DraftImageRef[], attachments?: SessionAttachmentRef[], inputSchemas?: ChatInputSchema[]) => Promise<boolean>;
  /**
   * 编辑态下的提交：把输入框内容原位写回队列里的**那一条**（`PUT`），而不是发新消息。
   *
   * <p>和 `queueMessage` 分开是因为语义不同：入队是新增，这里是更新，混成一个回调
   * 只能靠调用方猜「当前是不是编辑态」，猜错就是两条消息。</p>
   */
  updateQueuedMessage?: (text: string, plan: boolean, agentId: string | number | null | undefined, images: DraftImageRef[], attachments: SessionAttachmentRef[]) => Promise<boolean>;
  /** 当前输入框里回填的是队列中某一条待发送消息（提交即更新那一条）。 */
  editingQueued?: boolean;
  isDark?: boolean;
  models?: ModelConfig[];
  /**
   * 不提供的斜杠命令 id（如分屏不支持的 `/compact` `/export` `/goal`）。
   *
   * <p>宿主做不到的命令不进菜单：留在菜单里点了没反应，等于告诉用户可以而其实不行。</p>
   */
  hiddenCommands?: readonly string[];
  selectedModelId?: string | number;
  /**
   * 单例默认模型（`user_configs.model_id` 的真源，不做「列表第一项」兜底）。
   *
   * <p>Agent / 指挥者预设留空表示「跟随默认模型」，后端本轮取的就是这个值；徽标据此显示
   * 实际生效模型，而不是把正常状态画成「未绑定模型」警告。</p>
   */
  defaultModelId?: string | number | null;
  hasActiveSession?: boolean;
  sessionId?: string | number | null;
  selectedWorkspaceId?: string | number | null;
  accessMode?: AgentPermissionMode | string;
  /** 执行环境：档位语义随它变化，徽标必须一起读，不能只看档位。 */
  envType?: WorkspaceEnvType | string;
  /**
   * 当前工作区本地 Git 分支与工作树状态（缺省时不展示分支控件）。
   *
   * <p>数据完全由宿主驱动，组件不直接发请求。</p>
   */
  branchState?: WorkspaceBranchState | null;
  /**
   * 当前会话是否允许调整分支（与左上角项目选择 `canChangeWorkspace` 同一判据：仅草稿会话可调，否则置灰）。
   */
  canChangeBranch?: boolean;
  reasoningEffort?: ReasoningEffort;
  reasoningEffortPending?: boolean;
  /** 上下文窗口档位（后端 user_configs.context_window 的真值）。 */
  contextWindow?: ContextWindowPreset;
  /** 上下文窗口档位落库中标记。 */
  contextWindowPending?: boolean;
  teams?: TeamVO[];
  selectedTeamId?: string | number | null;
  /**
   * 执行绑定（团队 / 单 Agent）已锁定：当前会话正在执行或提交在途。
   *
   * <p>判据在宿主（`useExecutionBindingLock#bindingLocked`），与后端闸门同口径；这里只做抑制：
   * 注定被拒的请求不必真发出去。</p>
   */
  bindingLocked?: boolean;
  /** 当前会话是否仍为草稿（true=尚未发首条消息，可自由切换执行驱动；false=正式会话，涉及外部 ACP 禁止原地换绑）。 */
  sessionIsDraft?: boolean;
  agents?: AgentVO[];
  selectedAgentId?: string | number | null;
  /**
   * 「下一条指令」建议（后端按终态轮次预测）。
   *
   * <p>渲染方式是**占位文本**而不是独立气泡：建议本来就该待在用户要写字的那个位置，
   * 按 Tab 直接补全。输入框一有内容占位文本自然消失，不需要额外判空。</p>
   */
  prediction?: string;
  /**
   * 上下文用量指示器数据（模型选择器左侧展示）：
   * usedTokens 来自运行时 CONTEXT_UPDATE 事件；分母是当前上下文窗口档位的输入预算，
   * 由宿主按档位重算后传入（见 `resolveContextUsageWindow`）。
   * null / usedTokens 缺失 = 会话尚无上下文数据，指示器隐藏（绝不显示伪造的 0）。
   */
  contextUsage?: {
    usedTokens: number;
    maxTokens?: number | null;
    ratio?: number | null;
    phase?: string;
    /** 产生该事件的压缩档位：MANUAL=本地截断（毫秒级），SUMMARY=模型深度压缩 */
    band?: string;
    message?: string;
  } | null;
}>();

/** 发送键来自个性化配置（默认 Enter），与设置页共用同一份运行时绑定。 */
const shortcutRuntime = useShortcuts();
/** 输入区命令上下文提供者的回收句柄（声明式快捷键执行命令时要用）。 */
let disposeCommandContext: (() => void) | null = null;

const emit = defineEmits<{
  (e: 'openModelEditor'): void;
  (e: 'sendMessage', text: string, plan: boolean, teamId?: string | number | null, agentId?: string | number | null, images?: DraftImageRef[], attachments?: SessionAttachmentRef[], inputSchemas?: ChatInputSchema[]): void;
  (e: 'stopGeneration'): void;
  (e: 'updateModel', modelId: string | number): void;
  (e: 'updateReasoningEffort', effort: ReasoningEffort): void;
  (e: 'updateContextWindow', preset: ContextWindowPreset): void;
  (e: 'updateTeam', teamId: string | number | null): void;
  (e: 'updateAgent', agentId: string | number | null): void;
  (e: 'clearCurrentSession'): void;
  (e: 'exportSession'): void;
  (e: 'openSettings'): void;
  /** 直达设置弹窗的指定 tab（如 'mcp'），由宿主透传给 SettingsModal 的 initialTab */
  (e: 'openSettingsTab', tab: string): void;
  /** 采纳「下一条指令」建议（宿主据此清空建议） */
  (e: 'applyPrediction', text: string): void;
  /** 输入框是否已空：宿主据此决定要不要开始预测计时（有草稿就别预测） */
  (e: 'updateDraftEmpty', empty: boolean): void;
  /** 当前会话是否绑定了外部 ACP 智能体（宿主据此禁用编辑重发与暂停等不支持动作） */
  (e: 'updateExternalAgent', external: boolean): void;
  /** 当前外部 ACP 智能体是否支持原生 session/fork（null 表示尚未探测或非外部会话）。 */
  (e: 'updateExternalForkSupported', supported: boolean | null): void;
  /** 工作区权限档位变更（去向必须是 userConfig，与安全中心同一处真源） */
  (e: 'updateAccessMode', mode: AgentPermissionMode): void;
  /** 打开当前分支上拉框（宿主可借此按需刷新本地分支列表） */
  (e: 'openBranchMenu'): void;
  /** 选中本地分支（意图交给宿主处理） */
  (e: 'selectBranch', branch: string): void;
  /** 切换「在新工作树中工作」开关（意图交给宿主处理） */
  (e: 'toggleWorktree', enabled: boolean): void;
  /** 新建本地分支（意图交给宿主处理：以当前分支为起点创建并检出） */
  (e: 'createBranch', name: string): void;
  /** 删除本地分支（意图交给宿主处理） */
  (e: 'deleteBranch', branch: string): void;
  /** 移除分支关联工作树（可选连同删除本地分支，意图交给宿主处理） */
  (e: 'removeWorktree', request: RemoveBranchWorktreeRequest): void;
  /** 手工压缩当前会话上下文（/compact）：宿主负责调接口并回填用量与审计 */
  (e: 'compactContext'): void;
  /** 设定会话目标（/goal 正文）：宿主负责落库并回读权威快照 */
  (e: 'setGoal', goalText: string): void;
  /** 清除会话目标：宿主负责调撤销接口 */
  (e: 'clearGoal'): void;
  /** 输入框失焦：宿主据此把当前内容写回会话草稿（草稿不做定时保存）。 */
  (e: 'inputBlur'): void;
  /** 打开/收起侧栏对话（/side-chat）：宿主决定来源会话与面板开合 */
  (e: 'openSideChat'): void;
  /** 打开定时任务面板（/scheduled-tasks）：宿主负责弹窗开合 */
  (e: 'openScheduledTasks'): void;
}>();

defineSlots<{
  /** 上下文用量指示器。出现时机（有无数据）由组件裁决，本插槽只替换环+浮层本身。 */
  contextUsage(props: ChatInputContextUsageSlotProps): unknown;
  /** 模型选择器（含「驱动徽标」与「权威下拉」两个状态，二选一由组件决定）。 */
  modelSelector(props: ChatInputModelSelectorSlotProps): unknown;
  /** 发送/停止按钮（二态共用 onSend 一个入口）。 */
  sendButton(props: ChatInputSendButtonSlotProps): unknown;
}>();

// PromptBar 样式常量已抽到 utils/promptBarStyles.ts（供留在本组件的按钮与默认实现组件共用）
const commandContainerRef = ref<HTMLDivElement | null>(null);
const inputRowRef = ref<HTMLDivElement | null>(null);
const inlineTagsRef = ref<HTMLDivElement | null>(null);
const inputContainerRef = ref<HTMLDivElement | null>(null);
const sparkRef = ref<InstanceType<typeof SparkTrail> | null>(null);

const inputText = ref('');
const inputRef = ref<HTMLTextAreaElement | null>(null);
/** 行内意图/文件标签单行叠放在首行左端，靠 textarea 首行 text-indent 让出空间，第二行起自动顶格。 */
const inlineTagsOverlay = ref(false);
const inlineTagIndent = ref(0);
const inputScrollTop = ref(0);
/** 有预测且没在录音 / 写目标时，占位文本就是那条建议 + 补全提示。 */
const predictionHint = computed(() => {
  const text = (props.prediction ?? '').trim();
  return text ? `${text} ${t('chat.input.predictionHint')}` : '';
});
const inputPlaceholder = computed(() => {
  if (voiceRecording.value) return t('chat.input.placeholderListening');
  if (goalDraftMode.value) return t('chat.input.placeholderGoal');
  return predictionHint.value || t('chat.input.placeholderDefault');
});
let inputDisposed = false;

const focusInput = () => {
  // 附件选择后的聚焦会排队，卸载后不能再访问输入框。
  nextTick(() => {
    if (inputDisposed || !inputRef.value) return;
    inputRef.value.focus();
    inputRef.value.setSelectionRange(inputText.value.length, inputText.value.length);
  });
};

/**
 * 采纳「下一条指令」建议：整段替换输入框内容并聚焦。
 *
 * <p>不解析命令、不切模式：预测出来的只是一句自然语言，按命令解析等于替用户改主意。</p>
 */
const applyPrediction = () => {
  const text = (props.prediction ?? '').trim();
  if (!text) return;
  emit('applyPrediction', text);
  writeInputText(text);
  focusInput();
};

const promptOptimization = usePromptOptimization(inputText, focusInput, (text: string) => {
  // 草稿回填只是文本替换：不解析命令、不切模式、不改写内容，只收起可能挡视线的浮层。
  closeCommandLayer();
  writeInputText(text);
}, () => props.sessionId);
const { state: confirmationState, notice } = useConfirm();

// 附件管理：列表里只有草稿图片引用，上传由宿主（草稿 composable）完成
const { attachments, maxImages, maxInputChars, limitsLoading, limitsError, canAttach,
  loadLimits, addImages, removeImage, clearImages, applyDraftImages, toRefs } = useChatImageAttachments({
  uploadImage: file => props.uploadDraftImage
    ? props.uploadDraftImage(file)
    : Promise.resolve(null),
  deleteImage: props.deleteDraftImage,
});

const fileMention = useChatFileMentions({
  sessionId: () => props.sessionId,
  workspaceId: () => props.selectedWorkspaceId,
  maxImages,
  canAttachImages: canAttach,
  currentImageCount: () => attachments.value.length,
  uploadDraftImage: file => props.uploadDraftImage
    ? props.uploadDraftImage(file)
    : Promise.resolve(null),
  uploadAttachment: (file, sourcePath) => props.uploadAttachment
    ? props.uploadAttachment(file, sourcePath)
    : Promise.resolve(null),
});

/**
 * 空态上抛：宿主用它当预测闸门之一（输入框有草稿就不该计时）。
 *
 * <p>只上报「空/非空」这一个事实，不把整段草稿传出去 —— 草稿是输入框的私有状态。</p>
 */
watch([inputText, () => fileMention.mentionedFiles.value.length], () => {
  emit('updateDraftEmpty', inputText.value.trim() === '' && fileMention.mentionedFiles.value.length === 0);
}, {immediate: true});
const fileInputRef = ref<HTMLInputElement | null>(null);

// ====== 附件大图预览 ======
/** 正在预览的附件快照；关闭后**保留** src，让 dialog 元素不重建（原生焦点回收依赖它）。 */
const previewingAttachment = ref<{src: string; name: string} | null>(null);
const isImagePreviewOpen = ref(false);

/** chip 缩略图 → 大图：只消费真实的 `attachment.preview`，不构造任何临时实体。 */
const openImagePreview = (attachment: ChatDraftAttachment) => {
  previewingAttachment.value = {
    src: attachment.preview,
    name: attachment.name || t('chat.input.imageAttachment')
  };
  isImagePreviewOpen.value = true;
};

const closeImagePreview = () => {
  isImagePreviewOpen.value = false;
};

/**
 * 删除附件：预览开着就先关预览、再让 composable revoke。
 *
 * <p>顺序不能反 —— `revokeObjectURL` 之后 `<img>` 立刻失去图源，用户会看到裂图；
 * 而「关闭预览」不释放任何资源，先做没有代价。</p>
 */
/** 每张草稿主图对应的截取评论列表（键为草稿图 id）。 */
const imageReviews = ref<Record<string, ImageReviewDraftItem[]>>({});
const annotatingAttachmentId = ref<string | null>(null);
const uploadingImageReviews = ref(false);

const annotatingAttachment = computed(() =>
  attachments.value.find(item => item.id === annotatingAttachmentId.value) ?? null,
);

const totalImageReviewCount = computed(() =>
  Object.values(imageReviews.value).reduce((sum, list) => sum + list.length, 0),
);

const usedImageSlots = computed(() => attachments.value.length + totalImageReviewCount.value);

const maxCommentsForAnnotating = computed(() => {
  const limit = maxImages.value ?? 9;
  const currentCount = annotatingAttachmentId.value
    ? (imageReviews.value[annotatingAttachmentId.value]?.length ?? 0)
    : 0;
  const otherSlots = attachments.value.length + (totalImageReviewCount.value - currentCount);
  return Math.max(0, limit - otherSlots);
});

const openImageReviewWorkbench = (attachment: ChatDraftAttachment) => {
  annotatingAttachmentId.value = attachment.id;
};

const closeImageReviewWorkbench = () => {
  annotatingAttachmentId.value = null;
};

const saveImageReviewItems = (nextItems: ImageReviewDraftItem[]) => {
  const targetId = annotatingAttachmentId.value;
  if (!targetId) return;
  if (nextItems.length === 0) {
    const next = {...imageReviews.value};
    delete next[targetId];
    imageReviews.value = next;
  } else {
    imageReviews.value = {...imageReviews.value, [targetId]: nextItems};
  }
  annotatingAttachmentId.value = null;
};

const removeImageAttachment = async (index: number) => {
  const target = attachments.value[index];
  if (target && previewingAttachment.value?.src === target.preview) {
    closeImagePreview();
  }
  if (target && annotatingAttachmentId.value === target.id) {
    closeImageReviewWorkbench();
  }
  await removeImage(index);
  if (target && imageReviews.value[target.id]) {
    const next = {...imageReviews.value};
    delete next[target.id];
    imageReviews.value = next;
  }
};

/** 清空附件同理：先关预览再统一 revoke，避免裂图与内存泄漏。 */
const clearImageAttachments = () => {
  closeImagePreview();
  closeImageReviewWorkbench();
  imageReviews.value = {};
  clearImages();
};

/** 选图/拖入：上传成功后才有引用，返回与入参一一对齐的结果供宿主建立「队列附件 ↔ 草稿图片」对应表。 */
const processImageFiles = async (files: File[]): Promise<(DraftImageRef | null)[]> => {
  if (externalImageUnsupportedReason.value) {
    void notice(externalImageUnsupportedReason.value);
    focusInput();
    return [];
  }
  const uploaded = await addImages(files);
  focusInput();
  return uploaded;
};

/**
 * 程序写入输入框的**唯一**通道。
 *
 * <p>命令副作用只允许发生在「用户显式选中菜单项」与「submit 解析」两个时机。这里只做文本替换，
 * 不碰任何标记：快捷指令菜单的唤起只认 DOM 输入事件（见 `handleInput`），程序写入不会产生
 * 输入事件，于是天然不可能被一次回填弹出菜单或执行命令。</p>
 */
const writeInputText = (text: string) => {
  inputText.value = text;
};

/**
 * 把 `/plan ` 单轮指令前缀插到输入框（已有前缀时不重复加）。
 *
 * <p>`/plan` 只是本轮指令：解析发生在 submit 时，这里只做文本插入，
 * 不写任何会话级 / 回合级的持久状态（不碰用户的正文以外的内容）。</p>
 */
const insertPlanPrefix = () => {
  const trimmed = inputText.value.replace(/^\s+/, '');
  writeInputText(/^\/plan(\s|$)/i.test(trimmed) ? trimmed : (trimmed ? `/plan ${trimmed}` : '/plan '));
};

/**
 * 把 `/browser ` 单轮指令前缀插到输入框（已有前缀时不重复加）。
 *
 * <p>与 `/plan` 同构：只在 submit 时解析并自动注入 `browser-control` 技能，不写任何持久状态。</p>
 */
const insertBrowserPrefix = () => {
  const trimmed = inputText.value.replace(/^\s+/, '');
  writeInputText(/^\/browser(\s|$)/i.test(trimmed) ? trimmed : (trimmed ? `/browser ${trimmed}` : '/browser '));
};

// ====== 语音输入 (Mic)：录音走后端语音转文字，失败用 toast 明说，不静默复位 ======
const {
  recording: voiceRecording,
  transcribing: voiceTranscribing,
  toggle: toggleVoice,
} = useVoiceInput({
  onText: (text: string) => {
    const input = inputRef.value;
    const start = input?.selectionStart ?? inputText.value.length;
    const end = input?.selectionEnd ?? start;
    writeInputText(inputText.value.slice(0, start) + text + inputText.value.slice(end));
    focusInput();
  },
  onNotice: (message: string) => toast(message, 'danger'),
});

/** 收起斜杠指令 / Agent / Skill / 文件引用四层浮层（只动浮层，绝不触碰输入文本）。 */
const closeCommandLayer = () => {
  closeCommandMenu();
  isAgentMenuOpen.value = false;
  fileMention.close();
};

const selectMentionFile = (entry: WorkspaceDirEntry) => {
  const caret = inputRef.value?.selectionStart ?? inputText.value.length;
  const next = stripFileMentionTrigger(inputText.value, fileMention.anchor.value, caret);
  writeInputText(next.text);
  fileMention.addFile(entry);
  fileMention.close();
  nextTick(() => {
    if (inputDisposed || !inputRef.value) return;
    inputRef.value.focus();
    inputRef.value.setSelectionRange(next.caret, next.caret);
  });
};

/**
 * 用户输入事件：快捷指令菜单与 `@` 文件引用菜单的**唯一**唤起点。
 *
 * <p>判据是「这一次输入敲进了一个 `/` 或 `@`」，不是「整段文本以触发符开头」—— 正文写完再在末尾补个
 * 符号，同样得能唤出菜单。锚点记下触发符在文本里的下标，筛选与清理都以它为界，
 * 于是前面的正文一个字都不会被带走。</p>
 *
 * <p>输入来源由事件自己携带（`inputType` / `isComposing`），不靠跨事件标记传递：
 * 标记在「设置之后文本没变化」时会残留，把下一次真实输入误判成粘贴，菜单于是莫名不弹。</p>
 */
const handleInput = (event: Event) => {
  const input = event as InputEvent;
  const target = event.target as HTMLTextAreaElement | null;
  const text = target?.value ?? inputText.value;
  const caret = target?.selectionStart ?? text.length;
  if (!isAgentMenuOpen.value && isFileMentionTrigger(input, text, caret - 1)) {
    closeCommandMenu();
    fileMention.open(caret - 1);
    return;
  }
  if (fileMention.isOpen.value) {
    fileMention.syncWithInput(text, caret);
  }
  if (isAgentMenuOpen.value || !isCommandMenuTrigger(input)) return;
  const anchor = (target?.selectionStart ?? text.length) - 1;
  if (text[anchor] !== '/') return;
  fileMention.close();
  openCommandMenu(anchor);
};

watch(inputText, () => {
  sparkRef.value?.ping();
  // 唤起只发生在敲斜杠那一下；这里只负责「锚点失效就收起」：
  // 用户在斜杠之前插入或删除字符后，锚点位置已经不是 /，再留着菜单会把清理算到错误的区间上。
  if (isCommandMenuOpen.value && inputText.value[commandAnchor.value] !== '/') {
    closeCommandMenu();
  }
  if (fileMention.isOpen.value && inputText.value[fileMention.anchor.value] !== '@') {
    fileMention.close();
  }
});

const syncInputScrollTop = (): void => {
  const input = inputRef.value;
  inputScrollTop.value = input ? input.scrollTop : 0;
};

const handleInputScroll = (event: Event): void => {
  const target = event.target as HTMLTextAreaElement | null;
  inputScrollTop.value = target ? target.scrollTop : 0;
};

watch(inputText, syncInputScrollTop, { flush: 'post' });

// ====== 粘贴大文本转文档小卡片管理 ======
const pastedDocuments = ref<PastedDocument[]>([]);
const previewingDocument = ref<PastedDocument | null>(null);
const isDocumentPreviewOpen = ref(false);

const addPastedDocument = (text: string, options?: { title?: string }) => {
  const doc = createPastedDocument(text, options);
  pastedDocuments.value.push(doc);
  focusInput();
};

const removePastedDocument = (index: number) => {
  pastedDocuments.value.splice(index, 1);
};

const clearPastedDocuments = () => {
  pastedDocuments.value = [];
  previewingDocument.value = null;
  isDocumentPreviewOpen.value = false;
};

const openDocumentPreview = (doc: PastedDocument) => {
  previewingDocument.value = doc;
  isDocumentPreviewOpen.value = true;
};

const closeDocumentPreview = () => {
  isDocumentPreviewOpen.value = false;
  previewingDocument.value = null;
};

const expandDocumentToInput = (doc: PastedDocument) => {
  const index = pastedDocuments.value.findIndex(d => d.id === doc.id);
  if (index >= 0) pastedDocuments.value.splice(index, 1);
  closeDocumentPreview();
  const existing = inputText.value.trim();
  writeInputText(existing ? `${existing}\n\n${doc.content}` : doc.content);
  focusInput();
};

const handlePaste = (e: ClipboardEvent) => {
  const items = e.clipboardData?.items;
  if (items && items.length > 0) {
    const files = Array.from(items).filter(item => item.type.startsWith('image/'))
      .map(item => item.getAsFile()).filter((file): file is File => file !== null);
    if (files.length > 0) {
      e.preventDefault();
      processImageFiles(files);
      return;
    }
  }
  const text = e.clipboardData?.getData('text/plain') || e.clipboardData?.getData('text') || '';
  if (text && isLargePastedText(text)) {
    e.preventDefault();
    addPastedDocument(text);
  }
};

/**
 * 系统文件选择器结果：图片进草稿上传，其余按文本文件走引用链路。
 *
 * <p>只保留一个入口（菜单「上传文件」）与一个判据（`addLocalFiles` 里的扩展名分类）——
 * 图片的草稿上传、文本的内联文档、>100 KB 的路径引用都由各自既有链路处理，这里不做二次校验。</p>
 */
/** 选择器与拖拽共用的入口：图片进草稿上传，其余按文本引用（判据在 addLocalFiles 里）。 */
const acceptFiles = (files: File[]): void => {
  if (!files.length) return;
  const images = fileMention.addLocalFiles(files);
  if (images.length) void processImageFiles(images);
  focusInput();
};

/** 拖拽中：只认「拖的是文件」，文本选区拖拽不点亮、也不吞掉默认行为。 */
const isFileDragOver = ref(false);

const handleFileDragOver = (e: DragEvent): void => {
  if (!e.dataTransfer?.types.includes('Files')) return;
  e.preventDefault();
  isFileDragOver.value = true;
};

const handleFileDragLeave = (e: DragEvent): void => {
  // 指针在卡片内部子元素之间移动也会触发 dragleave，只有真的离开才清状态
  const next = e.relatedTarget as Node | null;
  if (next && (e.currentTarget as HTMLElement).contains(next)) return;
  isFileDragOver.value = false;
};

const handleFileDrop = (e: DragEvent): void => {
  isFileDragOver.value = false;
  acceptFiles(Array.from(e.dataTransfer?.files ?? []));
};

const handleFileChange = (e: Event) => {
  const target = e.target as HTMLInputElement;
  const files = Array.from(target.files ?? []);
  target.value = '';
  acceptFiles(files);
};

/** 菜单「添加文件」与隐藏 input 共用的入口：先收菜单，否则选完文件浮层还挡在输入框上。 */
const triggerUpload = () => {
  closePlusMenu();
  fileInputRef.value?.click();
};

const effortOpen = ref(false);
/** 已拉到最强档：驱动输入舱微光粒子与 `data-max` 样式。 */
const maxed = computed(() => props.reasoningEffort === 'max');

/**
 * 思考强度的宿主侧编排：档位写入只 emit，落 store 由父级负责；
 * 浮层开合留在宿主 —— 发送、切会话、聚焦等时机都要强制收起，
 * 状态放进子组件或插件里就没法被这些时机关掉。
 */
const handleEffortChange = (value: ReasoningEffort) => emit('updateReasoningEffort', value);

// ====== Team 团队列表（数据源在 + 菜单的「协作」分组里消费） ======
const localTeams = ref<TeamVO[]>([]);
const isLoadingTeams = ref(false);
const teamPage = ref(1);
const teamPageSize = ref(20);
const teamTotal = ref(0);

const fetchTeams = async (page = 1) => {
  isLoadingTeams.value = true;
  try {
    const res = await TeamAPI.list(page, teamPageSize.value);
    if (isOk(res.code) && res.data) {
      teamPage.value = res.data.current || page;
      teamTotal.value = res.data.total || 0;
      localTeams.value = res.data.records || [];
    }
  } catch (err) {
    console.error('获取 Team 团队列表失败:', err);
  } finally {
    isLoadingTeams.value = false;
  }
};

/**
 * 协作团队与单 Agent 的选中态都是**纯派生**（读宿主注入的 props）＋ 只 emit。
 *
 * <p>不得再在这里存一份可写副本：副本会在切换会话 / 写接口失败时与库里分岔，
 * 界面就会说 A 队、实际按 B 队跑。互斥语义（选团队即清 Agent、反之亦然）由宿主
 * {@code useChatCollaboration} 的单笔整写保证，这里只 emit 对应维度，避免单次点击发两次写请求。</p>
 */
const selectedTeam = computed<string | number>({
  get: () => props.selectedTeamId ?? '',
  set: (val) => {
    emit('updateTeam', val ? val : null);
  }
});

// ====== 单 Agent 直聊选择与后端分页获取 ======
const localAgents = ref<AgentVO[]>([]);
const isLoadingAgents = ref(false);
const agentPage = ref(1);
const agentPageSize = ref(50);
const agentTotal = ref(0);

const fetchAgents = async (page = 1) => {
  isLoadingAgents.value = true;
  try {
    const res = await AgentAPI.list(page, agentPageSize.value);
    if (isOk(res.code) && res.data) {
      agentPage.value = res.data.current || page;
      agentTotal.value = res.data.total || 0;
      localAgents.value = res.data.records || [];
    }
  } catch (err) {
    console.error('获取 Agent 列表失败:', err);
  } finally {
    isLoadingAgents.value = false;
  }
};

const selectedAgent = computed<string | number>({
  get: () => props.selectedAgentId ?? '',
  set: (val) => {
    emit('updateAgent', val ? val : null);
  }
});

const currentAgentName = computed(() => {
  if (!selectedAgent.value) return '';
  const list = props.agents && props.agents.length > 0 ? props.agents : localAgents.value;
  const found = list.find(a => String(a.id) === String(selectedAgent.value));
  // 默认智能体是基线态：不占徒标，“没选 Agent”的界面就是它。
  if (found?.builtinKey === DEFAULT_AGENT_BUILTIN_KEY) return '';
  return found?.name || `Agent #${selectedAgent.value}`;
});

const clearSelectedAgent = () => {
  selectedAgent.value = '';
};

/**
 * 协作模式（选中团队）在输入行里的徽标文案。
 *
 * <p>找名字只用两份数据源：宿主注入的 `teams`（权威）和挂载时自己拉的那页 `localTeams`。
 * 都还没到就显示 `团队 #id` —— 徽标必须让用户看见「现在是协作模式」，不能因为列表没回来就凭空消失。</p>
 */
const currentTeamName = computed(() => {
  if (!selectedTeam.value) return '';
  const list = props.teams && props.teams.length > 0 ? props.teams : localTeams.value;
  const found = list.find(item => String(item.id) === String(selectedTeam.value));
  return found?.name || t('chat.input.teamFallback', { id: selectedTeam.value });
});

/** 徽标上的 × 与 Plan 徽标对称：只清协作，不动模式与草稿。 */
const clearSelectedTeam = () => {
  selectedTeam.value = '';
};

// ====== /agent 触发的上拉浮层菜单 ======
const isAgentMenuOpen = ref(false);
const agentMenuRef = ref<HTMLElement | null>(null);
const agentSearchInputRef = ref<{ focus: () => void } | null>(null);
const agentSearchQuery = ref('');
const activeAgentIndex = ref(0);
const agentRowRefs: (HTMLButtonElement | null)[] = [];
const agentGlowRef = ref<HTMLSpanElement | null>(null);

interface AgentItem {
  id: string | number;
  name: string;
  description: string;
  modelId?: string | number;
  followDefaultModel?: boolean;
  avatar?: string;
  kind?: string | null;
  builtinKey?: string | null;
}

/**
 * 内置默认智能体的稳定主键，与后端 {@code Agent.BUILTIN_KEY_DEFAULT} 同值。
 *
 * <p>会话未指定执行体时后端落的就是这条记录，因此它不占输入区的「已选 Agent」位置：
 * 徒标不显示、模型选择器仍由全局默认模型驱动，与改造前未选 Agent 时的界面一致。</p>
 */
const DEFAULT_AGENT_BUILTIN_KEY = 'default';

/** 二级 Tab：本地 Agent（内置 + 自定义）与外部 ACP Agent 分列，外部身份不再靠行内徽标识别。 */
type AgentTab = 'local' | 'external';
const activeAgentTab = ref<AgentTab>('local');

const allAgentsList = computed<AgentItem[]>(() => {
  const list = props.agents && props.agents.length > 0 ? props.agents : localAgents.value;
  return list
    .filter(a => !(a.kind === 'EXTERNAL' && a.status === 0))
    .map(a => ({
      id: a.id,
      name: a.name || `Agent #${a.id}`,
      description: a.description || (a.kind === 'EXTERNAL' ? '外部 ACP 智能体' : (a.modelId ? t('session.modelFallback', { id: a.modelId }) : '')),
      modelId: a.modelId,
      followDefaultModel: a.followDefaultModel,
      avatar: a.avatar,
      kind: a.kind,
      builtinKey: a.builtinKey
    }));
});

/** 当前会话选中的外部 ACP 智能体（支持直连单外部 Agent，以及由外部 Agent 担任指挥者的协作团队）。 */
const selectedExternalAgent = computed<AgentVO | null>(() => {
  const teamId = props.selectedTeamId;
  if (teamId != null && teamId !== '') {
    const teamList = props.teams && props.teams.length > 0 ? props.teams : localTeams.value;
    const team = teamList.find(item => String(item.id) === String(teamId));
    const commander = (team?.teamAgents ?? []).find(member => String(member.agentId) === String(team?.commanderAgentId))?.agent;
    return commander?.kind === 'EXTERNAL' ? commander : null;
  }
  const agentId = props.selectedAgentId;
  if (agentId == null || agentId === '') return null;
  const list = props.agents && props.agents.length > 0 ? props.agents : localAgents.value;
  const found = list.find(a => String(a.id) === String(agentId));
  return found?.kind === 'EXTERNAL' ? found : null;
});

/** 当前会话是否选中了外部 ACP 智能体。 */
const isExternalAgentSelected = computed<boolean>(() => selectedExternalAgent.value !== null);

/** 选中的外部 ACP 智能体对应的节点探测视图（用于识别 supportsImage 等能力声明）。 */
const selectedExternalPeer = computed<AcpPeerView | null>(() => {
  const peerKey = selectedExternalAgent.value?.externalPeerKey;
  if (!peerKey) return null;
  return acpPeers.value.find(peer => peer.peerKey === peerKey) ?? null;
});

/** 外部 ACP 智能体已明确声明不支持图片输入时的拦截文案。 */
const externalImageUnsupportedReason = computed<string>(() => {
  if (!isExternalAgentSelected.value) return '';
  const peer = selectedExternalPeer.value;
  if (!peer || peer.supportsImage !== false) return '';
  return t('chat.input.externalUnsupportedImage', {
    name: peer.name || selectedExternalAgent.value?.name || '',
  });
});

/** 已转正的正式会话（非草稿）：涉及外部 ACP 的跨驱动换绑受后端硬门禁禁止。 */
const isPromotedSession = computed<boolean>(() =>
  props.hasActiveSession !== false && props.sessionIsDraft === false);

/** 外部 ACP 正式会话整体锁定执行绑定切换。 */
const externalBindingLocked = computed<boolean>(() =>
  isPromotedSession.value && isExternalAgentSelected.value);

/** 实际生效的绑定锁定状态（运行中锁定 或 外部 ACP 正式会话锁定）。 */
const effectiveBindingLocked = computed<boolean>(() =>
  Boolean(props.bindingLocked) || externalBindingLocked.value);

/** 实际生效的绑定锁定文案（优先解释外部 ACP 上下文锁定）。 */
const effectiveBindingLockedReason = computed<string>(() =>
  props.bindingLocked
    ? t('chat.input.bindingLocked')
    : t('chat.input.externalBindingLocked'));

/** 单个 Agent 选项是否禁用：整体锁定，或本地正式会话中试图切换到外部 ACP。 */
const isAgentOptionDisabled = (agent: AgentItem): boolean =>
  effectiveBindingLocked.value || (isPromotedSession.value && !isExternalAgentSelected.value && agent.kind === 'EXTERNAL');

const agentOptionTitle = (agent: AgentItem): string | undefined => {
  if (effectiveBindingLocked.value) return effectiveBindingLockedReason.value;
  if (isPromotedSession.value && !isExternalAgentSelected.value && agent.kind === 'EXTERNAL') {
    return t('chat.input.externalBindingLocked');
  }
  return undefined;
};

const localAgentItems = computed<AgentItem[]>(() => allAgentsList.value.filter(a => a.kind !== 'EXTERNAL'));
const externalAgentItems = computed<AgentItem[]>(() => allAgentsList.value.filter(a => a.kind === 'EXTERNAL'));

/** 外部 Agent 一个都没有时整条 Tab 不渲染：只列本地，不摆空页签。 */
const hasExternalAgents = computed<boolean>(() => externalAgentItems.value.length > 0);

const agentTabs = computed<{ id: AgentTab; label: string }[]>(() => [
  {id: 'local', label: t('chat.input.agentTabLocal')},
  {id: 'external', label: t('chat.input.agentTabExternal')},
]);

/** 当前 Tab 的候选全集（搜索前的口径）。 */
const tabAgentItems = computed<AgentItem[]>(() =>
  activeAgentTab.value === 'external' ? externalAgentItems.value : localAgentItems.value
);

const filteredAgentList = computed<AgentItem[]>(() => {
  const q = agentSearchQuery.value.trim().toLowerCase();
  if (!q) return tabAgentItems.value;
  return tabAgentItems.value.filter(a =>
    a.name.toLowerCase().includes(q) ||
    a.description.toLowerCase().includes(q)
  );
});

/** 切 Tab 即换候选清单，键盘高亮回到首行。 */
const selectAgentTab = (tab: AgentTab) => {
  if (activeAgentTab.value === tab) return;
  activeAgentTab.value = tab;
  activeAgentIndex.value = 0;
};

watch(agentSearchQuery, () => {
  activeAgentIndex.value = 0;
});

const openAgentMenu = () => {
  isAgentMenuOpen.value = true;
  closeCommandMenu();
  effortOpen.value = false;
  agentSearchQuery.value = '';
  const selected = allAgentsList.value.find(a => String(a.id) === String(selectedAgent.value));
  activeAgentTab.value = selected?.kind === 'EXTERNAL' && hasExternalAgents.value ? 'external' : 'local';
  const currentIdx = filteredAgentList.value.findIndex(a => String(a.id) === String(selectedAgent.value));
  activeAgentIndex.value = currentIdx >= 0 ? currentIdx : 0;
  nextTick(() => {
    agentSearchInputRef.value?.focus();
  });
};

const closeAgentMenu = () => {
  if (!isAgentMenuOpen.value) return;
  isAgentMenuOpen.value = false;
  agentSearchQuery.value = '';
  focusInput();
};

const navigateAgent = (direction: number) => {
  const total = filteredAgentList.value.length;
  if (total === 0) return;
  activeAgentIndex.value = (activeAgentIndex.value + direction + total) % total;
};

const handleAgentEnter = () => {
  if (filteredAgentList.value.length > 0) {
    const selected = filteredAgentList.value[activeAgentIndex.value];
    if (selected) {
      selectAgentItem(selected);
    }
  }
};

const selectAgentItem = (agent: AgentItem) => {
  if (isAgentOptionDisabled(agent)) return;
  selectedAgent.value = agent.id;
  closeAgentMenu();
};

// ====== Skill 清单：斜杠菜单的候选与 `/技能名` 调用共用这一份数据 ======
const skillList = useSkillList();
/** 技能名：既进斜杠菜单当候选，也是提交时判定 `/技能名` 算不算一次技能调用的名单。 */
const skillNames = computed<string[]>(() => skillList.skills.value.map(skill => skill.name));
/** 技能清单取不到的原因：菜单里的技能候选因此缺席，得明说而不是静静地什么都不显。 */
const skillLoadError = computed(() => skillList.loadError.value);

const selectedSkillName = ref<string | null>(null);
const pageContext = ref<ChatInputPageContext | null>(null);

const clearSelectedSkill = () => {
  selectedSkillName.value = null;
  focusInput();
};

const clearPageContext = () => {
  pageContext.value = null;
  focusInput();
};

/**
 * 把已选技能转成结构化输入 Schema。
 *
 * <p>正文由后端按当前技能目录解析后注入模型输入，前端不再往正文里拼一句「请使用 Skill…」——
 * 那句话既重复（模型还得再 read_skill），又会被当成用户原文在回放里展示。</p>
 */
const withSkillSchema = (schemas: ChatInputSchema[], extraSkillName?: string | null): ChatInputSchema[] => {
  const names: string[] = [];
  if (selectedSkillName.value) names.push(selectedSkillName.value);
  if (extraSkillName && !names.includes(extraSkillName)) names.push(extraSkillName);
  if (names.length === 0) return schemas;
  return [...schemas, ...names.map(name => ({type: 'skill' as const, name}))];
};

watch(
  [isAgentMenuOpen, activeAgentIndex, filteredAgentList],
  () => {
    const glow = agentGlowRef.value;
    if (!glow || !isAgentMenuOpen.value) return;
    const row = agentRowRefs[activeAgentIndex.value];
    if (!row) {
      glow.style.opacity = '0';
      return;
    }
    glow.style.top = `${row.offsetTop}px`;
    glow.style.height = `${row.offsetHeight}px`;
    glow.style.opacity = '1';
  },
  { flush: 'post' }
);



// 基座模型的下拉选项与选中值已随模型选择器搬进 `ChatInputModelSelector.vue`
// （连同 `+ 添加自定义模型` 的哨兵值路由：哨兵 → onOpenModelEditor，其余 → onUpdateModel）。

/**
 * 本轮实际生效的模型（Agent/团队预设驱动时）。
 *
 * <p>输入栏的模型选择器只映 {@code user_configs.model_id}，与 Agent/指挥者预设无关；而
 * Agent 选中或会话绑团队时，本轮模型由预设决定、显式 modelId 不参与（后端
 * {@code RequestPreparer#effectiveCommand}）。这个错位在界面上原本完全看不出来 ——
 * 「选了 deepseek-flash 却用 claude」只能靠事后翻轮次记录才能发现，所以这里把实际生效模型
 * 与来源显式呈现；点击可直接跳到「智能体」设置改预设。</p>
 *
 * <p>返回 null 表示没有 Agent/团队在驱动，此时选择器就是权威，照常显示下拉框。</p>
 *
 * <p><b>跟随默认模型</b>由显式字段 {@code followDefaultModel === true} 决定（与后端
 * {@code RequestPreparer#requireAgentPresetModel} 同口径）：勾选跟随且有默认模型时显示
 * 「跟随默认模型 · 模型名」；未勾选且未绑模型则直接走警示态，避免发送后才报错。</p>
 */
const drivenModel = computed<{ text: string; tip: string; missing: boolean; settingsTab?: string } | null>(() => {
  const modelNameOf = (modelId: string | number | null | undefined): string => {
    if (modelId == null || modelId === '') return '';
    const found = (props.models ?? []).find(m => String(m.id) === String(modelId));
    return found?.name || found?.modelName || t('session.modelFallback', { id: modelId });
  };
  /**
   * 可用的默认模型（后端 `settings.modelId()` 的同口径）：
   * 没选或已不在模型列表里都算「取不到」—— 后者后端也会报模型不存在。
   */
  const defaultModelName = (): string => {
    const id = props.defaultModelId;
    if (id == null || id === '') return '';
    return (props.models ?? []).some(m => String(m.id) === String(id)) ? modelNameOf(id) : '';
  };
  const describe = (
    agentName: string,
    presetModelId: string | number | null | undefined,
    followDefaultModel: boolean | undefined,
    source: string,
  ) => {
    if (followDefaultModel === true) {
      const defaultModel = defaultModelName();
      if (defaultModel !== '') {
        return {
          text: `${t('chat.input.modelSourceDefault')} · ${defaultModel}`,
          tip: t('chat.input.modelDrivenDefaultTip', { name: agentName, model: defaultModel }),
          missing: false,
        };
      }
      return {
        text: t('chat.input.modelDrivenUnbound', { name: agentName }),
        tip: t('chat.input.modelDrivenMissingTip', { name: agentName }),
        missing: true,
      };
    }
    if (presetModelId != null && presetModelId !== '') {
      return {
        text: `${modelNameOf(presetModelId)} · ${source}`,
        tip: t('chat.input.modelDrivenTip', { name: agentName, source }),
        missing: false,
      };
    }
    return {
      text: t('chat.input.modelDrivenUnbound', { name: agentName }),
      tip: t('chat.input.modelDrivenUnboundTip', { name: agentName }),
      missing: true,
    };
  };

  // 1) 会话绑定的团队：后端强制指挥者预设（成员子执行各用各的预设，不在此展示）
  const teamList = props.teams && props.teams.length > 0 ? props.teams : localTeams.value;
  const team = teamList.find(item => String(item.id) === String(props.selectedTeamId ?? ''));
  if (team && String(props.selectedTeamId ?? '') !== '') {
    const commander = (team.teamAgents ?? []).find(member => String(member.agentId) === String(team.commanderAgentId))?.agent;
    const commanderName = commander?.name || t('chat.input.commanderFallback');
    if (commander?.kind === 'EXTERNAL') {
      return {
        text: `${commanderName} · ACP`,
        tip: '由外部 ACP 指挥者驱动，模型与执行参数在「外部连接」设置中管理',
        missing: false,
        settingsTab: 'connections',
      };
    }
    return describe(commanderName, commander?.modelId, commander?.followDefaultModel, t('chat.input.modelSourceCommander'));
  }

  // 2) 显式选中的单 Agent：用它自己的预设。内置默认智能体例外 —— 它出厂即跟随默认模型，
  //    而输入栏选择器改的正是这个默认模型，所以它不算预设驱动，选择器照常是权威。
  const agentId = props.selectedAgentId;
  if (agentId != null && agentId !== '') {
    const agentList = props.agents && props.agents.length > 0 ? props.agents : localAgents.value;
    const agent = agentList.find(a => String(a.id) === String(agentId));
    if (agent?.builtinKey === DEFAULT_AGENT_BUILTIN_KEY) return null;
    if (agent?.kind === 'EXTERNAL') {
      return {
        text: `${agent.name} · ACP`,
        tip: '由外部 ACP 智能体驱动，模型与执行参数在「外部连接」设置中管理',
        missing: false,
        settingsTab: 'connections',
      };
    }
    const agentName = agent?.name || t('chat.input.modelAgentFallback');
    return describe(agentName, agent?.modelId, agent?.followDefaultModel, t('chat.input.modelSourceAgent'));
  }
  return null;
});

const contextUsageText = computed(() => resolveContextUsageText(props.contextUsage));
const contextRingDash = computed(() => resolveContextRingDash(props.contextUsage));
const contextUsageRatio = computed(() => resolveContextUsageRatio(props.contextUsage));
// 环常驻，「有没有数据」只影响画法：未采集时只有空底轨 + 占位浮层文案。
const hasContextUsage = computed(() => contextUsageText.value !== '');
const contextUsageTip = computed(() => resolveContextUsageTip(props.contextUsage));

// 上下文浮层的悬停状态**没有**随浮层搬进 `ChatInputContextUsage.vue`：触发区是外层容器
// （28px 高）的交互属性，容器归组件所有；渲染器只按 `tooltipVisible` 决定画不画。
// 曾经把它挪进 svg，结果触发区缩到 18×18 —— 已由契约测试用例 7 锁死，别再搬。



// 快捷指令 (/ 或 + 触发)
interface CommandItem {
  id: string;
  name: string;
  desc: string;
  /** 菜单图标（1024 视框的 path 段）；缺省时只显示文字，不画半个图标。 */
  icon?: readonly string[];
  /** 是否在当前上下文中不可用（置灰显示并阻止点击/回车触发）。 */
  disabled?: boolean;
  /** 禁用原因文案（展示在副标题与 title 中）。 */
  disabledReason?: string;
  action: () => void;
}

const isCommandMenuOpen = ref(false);

/**
 * 本次唤起快捷指令菜单的斜杠在文本里的下标（-1 = 没有生效的锚点）。
 *
 * <p>锚点界定命令 token 的起点：筛选只看锚点之后的文本，选中命令后也只删锚点之后那一段，
 * 所以「写了一段正文再敲 /」时前面的正文一个字都不会被带走。谁置位：`openCommandMenu`
 * 在用户敲下斜杠时置位；谁清除：`closeCommandMenu`；清不掉的后果是清理区间错位，
 * 因此 `watch(inputText)` 里还会校验锚点处仍是 `/`，否则立即收起菜单。</p>
 */
const commandAnchor = ref(-1);

/** 按用户敲下斜杠的位置唤起快捷指令菜单。 */
const openCommandMenu = (anchor: number) => {
  commandAnchor.value = anchor;
  isCommandMenuOpen.value = true;
  activeCommandIndex.value = 0;
  // 技能只在斜杠菜单里露面：每次唤起都重取一次清单，目录改了不用重开界面
  void skillList.load();
};

/** 收起快捷指令菜单并清掉锚点（所有关闭点都走这里，别单独赋 false）。 */
const closeCommandMenu = () => {
  isCommandMenuOpen.value = false;
  commandAnchor.value = -1;
};

/**
 * 「正在写目标」态（`/goal` 选中或裸提交后进入）。
 *
 * <p>和 `/plan` 同构：命令**不进输入框当正文**（那会留下一串黑色 `/goal` 字样，看着像普通消息），
 * 而是切成一个可取消的填写态 —— 左侧蓝色徽标标记意图，输入框里只有用户要写的目标本体。</p>
 */
const goalDraftMode = ref(false);
const activeCommandIndex = ref(0);
const commandRowRefs: (HTMLButtonElement | null)[] = [];
const commandGlowRef = ref<HTMLSpanElement | null>(null);

const { commands: pluginCommands, plugins: registeredPlugins } = usePluginHost();

const buildInputActionContext = (): CommandActionContext => ({
  getText: () => inputText.value,
  setText: (text: string) => writeInputText(text),
  appendText: (text: string) => writeInputText(inputText.value ? `${inputText.value}${text}` : text),
  focusInput,
});

const allCommands = computed<CommandItem[]>(() => {
  const external = isExternalAgentSelected.value;
  const builtinCommands: CommandItem[] = [
  {
    id: 'plan',
    name: 'plan',
    desc: t('chat.command.plan'),
    icon: CHAT_COMMAND_ICONS.plan,
    disabled: external,
    disabledReason: external ? t('chat.input.externalUnsupportedPlan') : undefined,
    action: () => {
      // `/plan` 是单轮指令：往输入框插入命令前缀，本轮发送时再解析成 plan=true；
      // 不写任何会话级 / 回合级持久状态，也不碰用户已写的正文。
      insertPlanPrefix();
    }
  },
  {
    id: 'browser',
    name: 'browser',
    desc: t('chat.command.browser'),
    icon: CHAT_COMMAND_ICONS.browser,
    disabled: external,
    disabledReason: external ? t('chat.input.externalUnsupportedBrowser') : undefined,
    action: () => {
      // `/browser` 是单轮指令：往输入框插入命令前缀，本轮发送时自动注入 browser-control 技能与执行硬约束。
      insertBrowserPrefix();
    }
  },
  {
    id: 'goal',
    name: 'goal',
    desc: t('chat.command.goal'),
    icon: CHAT_COMMAND_ICONS.goal,
    disabled: external,
    disabledReason: external ? t('chat.input.externalUnsupportedGoal') : undefined,
    action: () => {
      // 正文已经是目标本体：直接落目标。否则进入填写态，命令 token 不进输入框。
      const draft = resolveChatCommandDraft(inputText.value);
      const body = draft && draft.name.toLowerCase() === 'goal' ? draft.body.trim() : '';
      if (body) {
        requestSetGoal(body);
        writeInputText('');
        return;
      }
      writeInputText(resolveTextAfterCommandSelect(inputText.value));
      goalDraftMode.value = true;
      focusInput();
    }
  },
  {
    id: 'compact',
    name: 'compact',
    desc: t('chat.command.compact'),
    icon: CHAT_COMMAND_ICONS.compact,
    disabled: external,
    disabledReason: external ? t('chat.input.externalUnsupportedCompact') : undefined,
    action: () => {
      // 压缩是一次会话级动作，不需要正文；宿主负责调接口并把用量与审计回填到界面。
      emit('compactContext');
    }
  },
  {
    id: 'export',
    name: 'export',
    desc: t('chat.command.export'),
    icon: CHAT_COMMAND_ICONS.export,
    action: () => {
      emit('exportSession');
    }
  },
  {
    id: 'agent',
    name: 'agent',
    desc: t('chat.command.agent'),
    icon: CHAT_COMMAND_ICONS.agent,
    action: () => {
      openAgentMenu();
    }
  },
  {
    id: 'optimize-prompt',
    name: 'optimize-prompt',
    desc: t('chat.command.optimizePrompt'),
    icon: CHAT_COMMAND_ICONS['optimize-prompt'],
    action: () => { void promptOptimization.optimize(); }
  },
  {
    id: 'side-chat',
    name: 'side-chat',
    desc: t('chat.command.sideChat'),
    icon: CHAT_COMMAND_ICONS['side-chat'],
    disabledReason: external && selectedExternalPeer.value?.supportsForkSession === false
      ? t('chat.input.externalUnsupportedSideChat')
      : undefined,
    action: () => {
      // 侧栏对话挂在来源会话的上下文上：没有会话就没有可挂的基架，先挡住再让宿主开面板。
      if (props.hasActiveSession === false) {
        void notice(t('chat.command.sideChatNeedsSession'));
        return;
      }
      if (isExternalAgentSelected.value && selectedExternalPeer.value?.supportsForkSession === false) {
        void notice(t('chat.input.externalUnsupportedSideChat'));
        return;
      }
      emit('openSideChat');
    }
  },
  {
    id: 'scheduled-tasks',
    name: 'scheduled-tasks',
    desc: t('chat.command.scheduledTasks'),
    icon: CHAT_COMMAND_ICONS['scheduled-tasks'],
    action: () => {
      // 定时任务是全局管理面（不依赖当前会话），所以这里不做会话闸门。
      emit('openScheduledTasks');
    }
  }
];
  const mappedPluginCommands: CommandItem[] = [];
  const seenKeys = new Set<string>();
  const seenNames = new Set<string>();
  for (const cmd of globalCommandRegistry.list()) {
    seenKeys.add(cmd.key);
    seenNames.add(cmd.name);
    mappedPluginCommands.push({
      id: cmd.key,
      name: cmd.name,
      desc: cmd.desc,
      icon: cmd.icon,
      action: () => {
        void cmd.run(buildInputActionContext());
      },
    });
  }
  for (const cmd of pluginCommands) {
    if (seenKeys.has(cmd.id) || seenNames.has(cmd.name)) continue;
    seenKeys.add(cmd.id);
    seenNames.add(cmd.name);
    mappedPluginCommands.push({
      id: cmd.id,
      name: cmd.name,
      desc: cmd.desc,
      icon: cmd.icon,
      action: () => {
        void cmd.run(buildInputActionContext());
      },
    });
  }
  // 技能也是斜杠菜单的条目：输入 `/` 后按名称筛选，选中即本轮携带该技能
  const skillCommands: CommandItem[] = skillList.skills.value.map(skill => {
    const blocked = external && skill.name === BROWSER_CONTROL_SKILL_NAME;
    return {
      id: `skill:${skill.name}`,
      name: skill.name,
      desc: skill.description,
      icon: CHAT_COMMAND_ICONS.skill,
      disabled: blocked,
      disabledReason: blocked ? t('chat.input.externalUnsupportedBrowserSkill') : undefined,
      action: () => {
        // 选中只把技能挂到输入行左侧，不覆盖也不污染用户已输入的正文。
        selectedSkillName.value = skill.name;
      },
    };
  });
  return [
    ...builtinCommands.filter(command => !props.hiddenCommands?.includes(command.id)),
    ...mappedPluginCommands,
    ...skillCommands,
  ];
});

/** 目标徽标最长显示多少个字符：徽标是提示不是正文，长了会把输入行挤成两截。 */
const GOAL_BADGE_MAX = 18;

/** 目标徽标文本（空串表示没有目标，徽标不出现）。 */
const goalBadgeText = computed(() => {
  const text = (props.activeGoal ?? '').trim();
  if (!text) return '';
  return text.length <= GOAL_BADGE_MAX ? text : `${text.slice(0, GOAL_BADGE_MAX)}…`;
});

const clearGoalBadge = () => {
  emit('clearGoal');
};

/** 退出目标填写态：只退态，不动用户已经写下的正文。 */
const cancelGoalDraft = () => {
  goalDraftMode.value = false;
  focusInput();
};

/**
 * 派发设定目标，并在前面把「没有正文」挡住。
 *
 * <p><b>这里不判有没有会话</b>：「界面上没选中会话」不等于「没有会话」——草稿会话不进侧栏列表，
 * 首屏一行都不是选中态时后端仍有这条暂存位。缺会话由宿主用唯一的建法（草稿会话幂等取/建）补上，
 * 三条入口（菜单项 / 命令提交 / 填写态回车）共用本入口。</p>
 *
 * @param rawGoalText 目标正文
 * @returns true = 已派发；false = 被拦截（已给出提示）
 */
const requestSetGoal = (rawGoalText: string): boolean => {
  const goalText = rawGoalText.trim();
  if (!goalText) {
    void notice(t('chat.command.goalNeedsBody'));
    return false;
  }
  emit('setGoal', goalText);
  return true;
};

/** 菜单筛选关键词：只看斜杠锚点之后的文本（锚点 -1 时菜单本来就没开）。 */
const commandQuery = computed(() => {
  if (commandAnchor.value < 0) return '';
  return resolveCommandQuery(inputText.value, commandAnchor.value);
});

const filteredCommands = computed(() => {
  if (commandAnchor.value < 0) return [];
  // 名字命中优先于描述命中，档内保持命令声明顺序（内置 → 插件 → 技能）。
  return rankCommandCandidates(allCommands.value, commandQuery.value);
});

watch(
  [isCommandMenuOpen, activeCommandIndex, filteredCommands],
  () => {
    const glow = commandGlowRef.value;
    if (!glow || !isCommandMenuOpen.value) return;
    const row = commandRowRefs[activeCommandIndex.value];
    if (!row) {
      glow.style.opacity = '0';
      return;
    }
    glow.style.top = `${row.offsetTop}px`;
    glow.style.height = `${row.offsetHeight}px`;
    glow.style.opacity = '1';
  },
  { flush: 'post' }
);

// ====== 「+」分组菜单：一级分组 + 右侧二级浮层（/ 指令清单不再由 + 触发） ======
const isPlusMenuOpen = ref(false);
/** 打开时要直接展开的分组；`/team` 这类命令直达协作面板，不再绕一层点击。 */
const plusMenuInitialGroup = ref<string | null>(null);

const plusMenuTeams = computed<TeamVO[]>(() =>
  (props.teams && props.teams.length > 0 ? props.teams : localTeams.value));

const mcpServers = ref<McpVO[]>([]);
const mcpStates = ref<McpConnectionStateVO[]>([]);
const mcpLoading = ref(false);
const mcpError = ref('');
/** 行内动作进行中标记（按 `String(server.id)`）：按钮置灰挡连点，面板本身不切回加载占位。 */
const mcpBusy = ref<Record<string, boolean>>({});

const markMcpBusy = (key: string, busy: boolean): void => {
  mcpBusy.value = {...mcpBusy.value, [key]: busy};
};

/**
 * 按需拉取 MCP 服务与共享连接状态。
 *
 * <p>只在菜单打开时请求：MCP 是全局配置，输入区每次挂载都拉一遍等于白烧一次往返。
 * 连接状态拿不到时保持空数组，由菜单自己说「未连接」，绝不编造工具数。</p>
 */
const loadMcpServers = async () => {
  mcpLoading.value = true;
  mcpError.value = '';
  try {
    const res = await McpAPI.list(1, 50);
    if (!isOk(res.code) || !res.data) {
      mcpServers.value = [];
      mcpStates.value = [];
      mcpError.value = res.errMsg || t('chat.input.plusMcpFailed');
      return;
    }
    mcpServers.value = res.data.records ?? [];
    if (!mcpServers.value.length) {
      mcpStates.value = [];
      return;
    }
    const states = await McpAPI.listStates(mcpServers.value.map(item => item.id));
    mcpStates.value = isOk(states.code) && states.data ? states.data : [];
  } catch (err) {
    mcpServers.value = [];
    mcpStates.value = [];
    mcpError.value = err instanceof Error ? err.message : t('chat.input.plusMcpFailed');
  } finally {
    mcpLoading.value = false;
  }
};

const closePlusMenu = () => {
  isPlusMenuOpen.value = false;
  plusMenuInitialGroup.value = null;
};

const openPlusMenu = (group?: string) => {
  closeCommandMenu();
  isAgentMenuOpen.value = false;
  isAccessMenuOpen.value = false;
  isBranchMenuOpen.value = false;
  effortOpen.value = false;
  plusMenuInitialGroup.value = group ?? null;
  isPlusMenuOpen.value = true;
  if (group) void loadPlusGroup(group);
};

/**
 * 分组展开时才去取数据。
 *
 * <p>菜单里的分组是点开才渲染面板，数据不在菜单挂载时全量预取；也不在 `openPlusMenu`
 * 里按参数猜 —— 用户从「+」进去再点分组，走的是这条同一个入口，否则 MCP 面板永远是空的。</p>
 */
const acpPeers = ref<AcpPeerView[]>([]);
const acpPeersLoading = ref(false);
const acpPeersError = ref('');
const acpPeerBusy = ref<Record<string, boolean>>({});

const loadAcpPeers = async () => {
  acpPeersLoading.value = true;
  acpPeersError.value = '';
  try {
    const res = await AcpPeerAPI.list();
    acpPeers.value = Array.isArray(res?.data) ? res.data : [];
  } catch (e: any) {
    acpPeersError.value = e?.message || '加载外部连接失败';
  } finally {
    acpPeersLoading.value = false;
  }
};

const handlePlusProbeAcpPeer = async (peer: AcpPeerView) => {
  const key = String(peer.id);
  if (acpPeerBusy.value[key]) return;
  acpPeerBusy.value = {...acpPeerBusy.value, [key]: true};
  try {
    const res = await AcpPeerAPI.probe(peer.id);
    const updated = res?.data;
    if (updated) {
      acpPeers.value = acpPeers.value.map(item => (item.id === peer.id ? updated : item));
    }
  } finally {
    acpPeerBusy.value = {...acpPeerBusy.value, [key]: false};
  }
};

const handleOpenConnectionsSettings = () => {
  closePlusMenu();
  emit('openSettingsTab', 'teams');
};

const loadPlusGroup = async (group: string) => {
  if (group === 'mcp' && !mcpLoading.value) await loadMcpServers();
  if (group === 'teams' && !plusMenuTeams.value.length) await fetchTeams();
  if (group === 'connections' && !acpPeersLoading.value) await loadAcpPeers();
  // 插件分组不用在这取数据：已注册插件清单由 pluginHost 常驻内存，启动时已扫描完成
};

const handlePlusClick = () => {
  effortOpen.value = false;
  isAgentMenuOpen.value = false;
  if (isPlusMenuOpen.value) {
    closePlusMenu();
    return;
  }
  openPlusMenu();
};

/** 协作面板选团队：复用 `selectedTeam` 的 setter（与单 Agent 互斥、回传宿主都只有一份实现）。 */
const handlePlusSelectTeam = (teamId: string | number | null) => {
  selectedTeam.value = teamId ?? '';
  closePlusMenu();
  focusInput();
};

const handleOpenMcpSettings = () => {
  closePlusMenu();
  emit('openSettingsTab', 'mcp');
};

/**
 * 「插件」分组：启停是前端本地行为（pluginHost 写启停记录），没有后端请求，所以不需要加载态。
 *
 * <p>按插件 id 记进行中标记：`togglePlugin` 激活插件要 `await` 插件自己的 `activate`，
 * 期间按钮置灰挡连点，否则同一插件会被连续激活两次。</p>
 */
const pluginBusy = ref<Record<string, boolean>>({});

const handlePlusTogglePlugin = async (plugin: { id: string }) => {
  const key = plugin.id;
  if (pluginBusy.value[key]) return;
  pluginBusy.value = {...pluginBusy.value, [key]: true};
  try {
    await togglePlugin(key);
  } finally {
    // 不删键：菜单还开着时行内按钮要稳定存在，只把忙标记翻回去
    pluginBusy.value = {...pluginBusy.value, [key]: false};
  }
};

const handleOpenPluginsSettings = () => {
  closePlusMenu();
  emit('openSettingsTab', 'plugins');
};

/**
 * 只刷新单个服务的共享连接状态。
 *
 * <p>行内动作后不能走 `loadMcpServers`：整块置 loading 会把面板切回「正在加载 MCP 服务…」，
 * 用户眼前闪一下、服务行也消失片刻。</p>
 */
const applyMcpState = (key: string, state: McpConnectionStateVO): void => {
  mcpStates.value = [...mcpStates.value.filter(item => String(item.id) !== key), state];
};

const refreshMcpState = async (server: McpVO): Promise<void> => {
  const key = String(server.id);
  try {
    const res = await McpAPI.listStates([server.id]);
    if (!isOk(res.code) || !res.data) return;
    const latest = res.data.find(item => String(item.id) === key);
    if (latest) applyMcpState(key, latest);
  } catch {
    // 状态刷新失败不动已有状态：动作本身已经成功，不能因为刷新把徽标清空。
  }
};

/**
 * 行内启用 / 停用。
 *
 * <p>只提交 `{id, status}`：后端按缺省字段保持原值，把 url / command 一起回传等于另一种
 * 传输方式的连接参数被写空（与设置页 `handleToggleMcp` 同一语义）。</p>
 */
const handlePlusToggleMcp = async (server: McpVO) => {
  const key = String(server.id);
  if (mcpBusy.value[key]) return;
  markMcpBusy(key, true);
  mcpError.value = '';
  const nextStatus = nextMcpStatus(server.status);
  try {
    const res = await McpAPI.update({id: server.id, status: nextStatus});
    if (!isOk(res.code)) {
      mcpError.value = res.errMsg || t('chat.input.plusMcpActionFailed');
      return;
    }
    mcpServers.value = mcpServers.value.map(item =>
      String(item.id) === key ? {...item, status: nextStatus} : item);
    // 启用后后端会立刻建连，状态表才有新值；不刷新会一直显示「未连接」。
    await refreshMcpState(server);
  } catch (err) {
    mcpError.value = err instanceof Error ? err.message : t('chat.input.plusMcpActionFailed');
  } finally {
    markMcpBusy(key, false);
  }
};

/** 行内重新连接：返回的 `McpConnectionStateVO` 就是最新状态，失败原因由后端记进状态表。 */
const handlePlusReconnectMcp = async (server: McpVO) => {
  const key = String(server.id);
  if (mcpBusy.value[key]) return;
  markMcpBusy(key, true);
  mcpError.value = '';
  let applied = false;
  try {
    const res = await McpAPI.reconnect(server);
    if (isOk(res.code) && res.data) {
      applyMcpState(key, res.data);
      applied = true;
    } else {
      mcpError.value = res.errMsg || t('chat.input.plusMcpActionFailed');
    }
  } catch (err) {
    mcpError.value = err instanceof Error ? err.message : t('chat.input.plusMcpActionFailed');
  } finally {
    // 失败时后端把原因写进了状态表，拉一次才看得见；成功时已有权威返回值，不必再问一次。
    if (!applied) await refreshMcpState(server);
    markMcpBusy(key, false);
  }
};

// ====== 工作区权限上拉框（常驻触发器，菜单里切档） ======
const isAccessMenuOpen = ref(false);

const toggleAccessMenu = () => {
  const willOpen = !isAccessMenuOpen.value;
  closePlusMenu();
  closeCommandMenu();
  isAgentMenuOpen.value = false;
  isBranchMenuOpen.value = false;
  effortOpen.value = false;
  isAccessMenuOpen.value = willOpen;
};

const handleSelectAccessMode = (mode: AgentPermissionMode) => {
  isAccessMenuOpen.value = false;
  emit('updateAccessMode', mode);
  focusInput();
};

const handleOpenSecurity = () => {
  isAccessMenuOpen.value = false;
  emit('openSettingsTab', 'security');
};

/**
 * 外部 ACP 状态投影：切到外部智能体时收掉只属于本地驱动的状态，并按需拉一次连接列表。
 *
 * <p>两个 watch 都带 immediate，setup 期就会执行，所以必须写在它们读到的
 * `selectedSkillName` / `goalDraftMode` / `acpPeers` / `isAccessMenuOpen` 之后 ——
 * 写到前面去会撞暂时性死区（挂载时已选中外部智能体就当场抛错）。</p>
 */
watch([isExternalAgentSelected, selectedExternalPeer], ([external, peer]) => {
  emit('updateExternalForkSupported', external ? (peer?.supportsForkSession ?? null) : null);
}, {immediate: true});

watch(isExternalAgentSelected, (external) => {
  emit('updateExternalAgent', external);
  if (!external) return;
  isAccessMenuOpen.value = false;
  if (selectedSkillName.value === BROWSER_CONTROL_SKILL_NAME) {
    selectedSkillName.value = null;
  }
  goalDraftMode.value = false;
  if (acpPeers.value.length === 0 && !acpPeersLoading.value) {
    void loadAcpPeers();
  }
}, {immediate: true});

// ====== 当前分支上拉框（仅草稿会话可调整，否则置灰；与左上角项目选择同一判据） ======
const isBranchMenuOpen = ref(false);
const branchEditable = computed(() => props.canChangeBranch === true);

watch(branchEditable, (editable) => {
  if (!editable) isBranchMenuOpen.value = false;
});

const branchTriggerLabel = computed(() => {
  const state = props.branchState;
  if (state?.useWorktree) {
    const pending = (state.pendingBranch ?? '').trim();
    return pending
      ? t('chat.input.branchWorktreeBadge', {branch: pending})
      : t('chat.input.branchWorktreeBadgeShort');
  }
  const branch = (state?.currentBranch ?? '').trim();
  return branch || t('chat.input.branchLabel');
});

const branchTriggerTip = computed(() => {
  if (!branchEditable.value) return t('chat.input.branchLockedTip');
  const state = props.branchState;
  if (state?.useWorktree) {
    const pending = (state.pendingBranch ?? '').trim();
    return pending
      ? t('chat.input.branchWorktreeTip', {branch: pending})
      : t('chat.input.branchWorktreeTipNoBranch');
  }
  const branch = (state?.currentBranch ?? '').trim();
  return branch
    ? t('chat.input.branchCurrentTip', {branch})
    : t('chat.input.branchSelectTip');
});

const toggleBranchMenu = () => {
  if (!branchEditable.value) return;
  const willOpen = !isBranchMenuOpen.value;
  closePlusMenu();
  closeCommandMenu();
  isAgentMenuOpen.value = false;
  isAccessMenuOpen.value = false;
  effortOpen.value = false;
  isBranchMenuOpen.value = willOpen;
  if (willOpen) emit('openBranchMenu');
};

const handleSelectBranch = (branch: string) => {
  isBranchMenuOpen.value = false;
  emit('selectBranch', branch);
  focusInput();
};

const handleToggleWorktree = () => {
  const next = !props.branchState?.useWorktree;
  // 开启工作树模式时保持菜单打开，方便用户紧接着选择或新建目标分支；关闭时收起菜单。
  if (!next) {
    isBranchMenuOpen.value = false;
    focusInput();
  }
  emit('toggleWorktree', next);
};


/**
 * 选中菜单项。
 *
 * <p>清理规则**只有一条**：以锚点为界、锚点到末尾只是一个命令 token（如用户只打了 "/plan"）
 * 时删掉它，其余情况一个字都不动 —— 用户可能正打到一半，替写掉就是毁数据。历史实现里
 * 「只要文本以 / 开头就整段清空」正是缺陷本体（"/帮我修这个bug" 会被整段吞掉）。</p>
 */
const selectCommand = (cmd: CommandItem) => {
  if (cmd.disabled) return;
  writeInputText(resolveTextAfterCommandSelect(inputText.value, commandAnchor.value, skillNames.value));
  closeCommandMenu();
  cmd.action();
  nextTick(() => {
    if (!isAgentMenuOpen.value) {
      focusInput();
    }
  });
};

const handleClickOutside = (event: MouseEvent) => {
  const target = event.target as Node;
  // Teleport 到 body 的动作菜单属于当前浮层的延伸，点击其面板内条目不得提前卸载分支菜单。
  if (target instanceof Element && target.closest('[data-action-menu-panel]')) {
    return;
  }
  if (commandContainerRef.value && !commandContainerRef.value.contains(target)) {
    closeCommandMenu();
    isAgentMenuOpen.value = false;
    fileMention.close();
    effortOpen.value = false;
    closePlusMenu();
    isAccessMenuOpen.value = false;
    isBranchMenuOpen.value = false;
  } else if (agentMenuRef.value && !agentMenuRef.value.contains(target) && inputContainerRef.value?.contains(target)) {
    isAgentMenuOpen.value = false;
  }
};

// ====== Send 按钮与 Vue Bits SlingButton 状态映射 ======
const canSend = computed(() => {
  if (props.reasoningEffortPending) return false;
  // 压缩在途时不给发送态：上下文正要被改写，此时发出的一轮读到的可能是压缩前的旧正文。
  if (props.isCompacting || fileMention.resolving.value) return false;
  if (attachments.value.length > 0) return true;
  if (pastedDocuments.value.length > 0) return true;
  if (fileMention.mentionedFiles.value.length > 0) return true;
  if (selectedSkillName.value) return true;
  if (pageContext.value) return true;
  const text = inputText.value.trim();
  return text.length > 0;
});
const queueSubmitting = ref(false);
// 编辑态同样算「可提交」：它提交到队列里的那一条（PUT），不是发新消息。
const hasQueueableInput = computed(() => (!!props.queueMessage || !!props.updateQueuedMessage)
  && !props.reasoningEffortPending
  && !fileMention.resolving.value
  && (attachments.value.length > 0 || inputText.value.trim().length > 0 || pastedDocuments.value.length > 0 || fileMention.mentionedFiles.value.length > 0 || !!selectedSkillName.value || !!pageContext.value));
const canQueue = computed(() => hasQueueableInput.value && !queueSubmitting.value);
// 暂停态主按钮始终保持「取消执行」态（发送/入队已收进 hover 辐射分支）；运行中但输入框有可入队内容时切为「可发送」态。
const showStop = computed(() => !!props.pausedActions || (!!props.isSending && !hasQueueableInput.value));
const isReadyToSend = computed(() => (props.isSending || props.queueMessage ? canQueue.value : canSend.value));
const armed = computed(() => showStop.value || isReadyToSend.value);

const onSendClick = () => {
  if (showStop.value) emit('stopGeneration');
  else handleSend();
};

/**
 * 三个插槽的 props 投影。
 *
 * <p>共同原则：只暴露「消费者渲染所需」的只读派生值 + **唯一**行为入口；输入区的行为状态
 * （inputText / 附件 / 语音听写 / 斜杠菜单 / 拖拽缩放 / 弹弓力学）一概不暴露，
 * 这样替换实现最多改变"长什么样"，改不掉"怎么工作"，也不会出现第二条触发路径。</p>
 */
const contextUsageSlotProps = computed<ChatInputContextUsageSlotProps>(() => ({
  isDark: props.isDark !== false,
  contextUsageText: contextUsageText.value,
  contextUsageTip: contextUsageTip.value,
  hasUsage: hasContextUsage.value,
  contextRingDash: contextRingDash.value,
  tooltipVisible: isContextTooltipVisible.value
}));

const modelSelectorSlotProps = computed<ChatInputModelSelectorSlotProps>(() => ({
  isDark: props.isDark !== false,
  models: props.models ?? [],
  selectedModelId: props.selectedModelId,
  drivenModel: drivenModel.value,
  onUpdateModel: (modelId: string | number) => emit('updateModel', modelId),
  onOpenSettingsTab: (tab: string) => emit('openSettingsTab', tab),
  onOpenModelEditor: () => emit('openModelEditor'),
  effort: props.reasoningEffort ?? 'low',
  effortOptions: reasoningEffortOptions,
  effortPending: props.reasoningEffortPending === true,
  effortMaxed: maxed.value,
  onUpdateEffort: handleEffortChange,
  contextWindow: props.contextWindow ?? '256k',
  contextWindowOptions,
  contextWindowPending: props.contextWindowPending === true,
  onUpdateContextWindow: (preset: ContextWindowPreset) => emit('updateContextWindow', preset)
}));

/**
 * 当前访问档位徽标。
 *
 * <p>档位语义随执行环境变化（本地环境没有沙箱，只读档只剩「文件工具被禁用」），
 * 所以徽标必须同时读两者，取值走 {@code accessModePresentation} 的同一份真源。</p>
 */
const accessSandboxState = computed(() => resolveSandboxState(props.envType));
const accessBadge = computed(() => ({
  label: t(resolveAccessBadgeKey(props.accessMode)),
  tip: `${t(resolveAccessTipKey(props.accessMode, accessSandboxState.value))}\n${t('chat.input.accessModeTipAction')}`,
  warn: isAccessModeMismatch(props.accessMode, accessSandboxState.value),
}));

const sendButtonSlotProps = computed<ChatInputSendButtonSlotProps>(() => ({
  isSending: showStop.value,
  armed: armed.value,
  isDark: props.isDark !== false,
  onSend: onSendClick
}));

/** 输入框存在可随补充提交的文本内容（正文或粘贴文档卡片）：图片与文件附件进不了补充请求。 */
const hasDraftText = computed(() => inputText.value.trim().length > 0 || pastedDocuments.value.length > 0);

/**
 * 暂停态动作条的「继续」与「发送」：差别只在要不要把输入框正文与粘贴文档作为补充要求一起交出去。
 *
 * <p>粘贴大文本在输入区折成了文档卡片，但落到消息正文里仍是纯文本 `[文档: 标题]` 围栏，
 * 与普通发送共用 {@link composeMessageWithDocuments}，不得在补充链路中丢弃。
 * 受理成功只清本次已提交的正文与文档卡片 —— 在途新敲的字或新贴的文档保留，
 * 图片与文件附件没随补充提交，也留在输入框里；点「继续」不提交补充时什么都不清。</p>
 */
const resumeFromActions = (withText: boolean): void => {
  const actions = props.pausedActions;
  if (!actions || actions.resuming) return;
  const original = inputText.value;
  const submittedDocs = withText ? [...pastedDocuments.value] : [];
  const text = withText ? composeMessageWithDocuments(original, submittedDocs) : '';
  if (withText && !text) return;
  const submittedDocIds = new Set(submittedDocs.map(doc => doc.id));
  void actions.resume(text).then(accepted => {
    if (!accepted || !withText) return;
    if (inputText.value === original) {
      writeInputText('');
    }
    if (submittedDocIds.size > 0) {
      pastedDocuments.value = pastedDocuments.value.filter(doc => !submittedDocIds.has(doc.id));
      if (previewingDocument.value && submittedDocIds.has(previewingDocument.value.id)) {
        closeDocumentPreview();
      }
    }
    // 补充正文已提交：同步把清空后的快照（保留未提交图片）写回服务端草稿，避免旧补充残留。
    emit('inputBlur');
  });
};

/** 辐射组在途判据：挂起态看恢复与入队，执行中态只看暂停。 */
const radialBusy = computed(() => props.pausedActions
  ? props.pausedActions.resuming || queueSubmitting.value
  : !!props.pauseControl?.pausing);

/**
 * 执行中的「暂停」：唯一入口，在途二次点击直接吞掉。
 *
 * <p>失败提示由宿主统一 toast，这里不再报一次 —— 两处各报一次就是两次弹窗。</p>
 */
const pauseFromActions = (): void => {
  const control = props.pauseControl;
  if (!control || control.pausing) return;
  void control.pause();
};

const INLINE_TAG_GAP_PX = 6;
const MIN_INLINE_INPUT_WIDTH_PX = 140;

const hasInlineTags = computed(() =>
  goalDraftMode.value
  || Boolean(goalBadgeText.value)
  || Boolean(currentTeamName.value)
  || Boolean(currentAgentName.value)
  || Boolean(selectedSkillName.value)
  || Boolean(pageContext.value)
  || fileMention.mentionedFiles.value.length > 0,
);

const inlineTagsSignature = computed(() => [
  goalDraftMode.value ? '1' : '0',
  goalBadgeText.value ?? '',
  currentTeamName.value ?? '',
  currentAgentName.value ?? '',
  selectedSkillName.value ?? '',
  pageContext.value ? (pageContext.value.title || pageContext.value.url) : '',
  fileMention.mentionedFiles.value.map(entry => entry.path).join('\0'),
].join('|'));

const syncInlineTagLayout = (): void => {
  const rowEl = inputRowRef.value;
  const tagsEl = inlineTagsRef.value;
  if (!rowEl || !tagsEl || !hasInlineTags.value) {
    inlineTagsOverlay.value = false;
    inlineTagIndent.value = 0;
    inputScrollTop.value = 0;
    return;
  }
  const containerWidth = rowEl.clientWidth;
  const items = Array.from(tagsEl.children) as HTMLElement[];
  if (items.length === 0 || containerWidth <= 0) {
    inlineTagsOverlay.value = false;
    inlineTagIndent.value = 0;
    return;
  }
  // 直接量每个标签自身的固有宽度，不依赖容器当前是 overlay 还是堆叠态，避免切换抖动。
  const tagsWidth = items.reduce((sum, el, index) => {
    const width = typeof el.getBoundingClientRect === 'function' ? el.getBoundingClientRect().width : 0;
    return sum + width + (index > 0 ? INLINE_TAG_GAP_PX : 0);
  }, 0);
  if (tagsWidth <= 0) {
    inlineTagsOverlay.value = false;
    inlineTagIndent.value = 0;
    return;
  }
  const fitsOneLine = containerWidth - tagsWidth - INLINE_TAG_GAP_PX >= MIN_INLINE_INPUT_WIDTH_PX;
  inlineTagsOverlay.value = fitsOneLine;
  inlineTagIndent.value = fitsOneLine ? Math.ceil(tagsWidth + INLINE_TAG_GAP_PX) : 0;
};

watch(inlineTagsSignature, syncInlineTagLayout, { flush: 'post' });
watch([inlineTagIndent, inlineTagsOverlay], syncInputScrollTop, { flush: 'post' });

let windowFileDrop: WindowFileDropHandle | null = null;
let inputRowResizeObserver: ResizeObserver | null = null;

/** 输入框聚焦：标记本输入区为窗口拖放的优先落点（同一窗口下可能有主视图与多个分屏）。 */
const handleInputFocus = (): void => {
  effortOpen.value = false;
  windowFileDrop?.markFocused();
  // 声明式快捷键命令读的上下文跟着焦点的输入区走：后挂载的分屏不能一直占着它。
  activateInputCommandContext(buildInputActionContext);
};

onMounted(() => {
  void loadLimits();
  document.addEventListener('mousedown', handleClickOutside);
  fetchTeams(1);
  fetchAgents(1);
  // 声明式快捷键触发的命令要读当前输入框，上下文由这里提供
  disposeCommandContext = provideInputCommandContext(buildInputActionContext);
  // 窗口拖放只交给一个输入区（焦点所在，否则主视图）：多实例各自监听会把同一批文件塞进每个输入框。
  windowFileDrop = registerWindowFileDropTarget((paths) => {
    isFileDragOver.value = false;
    fileMention.addDroppedPaths([...paths]);
    focusInput();
  });
  if (typeof ResizeObserver !== 'undefined' && inputRowRef.value) {
    inputRowResizeObserver = new ResizeObserver(() => {
      syncInlineTagLayout();
      syncInputScrollTop();
    });
    inputRowResizeObserver.observe(inputRowRef.value);
  }
  syncInlineTagLayout();
});

onBeforeUnmount(() => {
  inputDisposed = true;
  document.removeEventListener('mousedown', handleClickOutside);
  inputRowResizeObserver?.disconnect();
  inputRowResizeObserver = null;
  clearImageAttachments();
  clearPastedDocuments();
  fileMention.clearFiles();
  fileMention.close();
  disposeCommandContext?.();
  windowFileDrop?.dispose();
  windowFileDrop = null;
});

/**
 * 「打断当前执行并发送」（Ctrl/⌘+Enter）的等待态。
 *
 * <p><b>为什么必须先停止、等运行态落下再发</b>：会话还在跑时受理会把这句塞进待发送队列，
 * 而停止入口会把队头暂停成「待确认」—— 用户按下这个键的意思明明是「别管刚才那轮，改按我说的做」，
 * 结果却要先点一次「继续」。等运行态落下再发，这一轮走空闲直投，队列里不留任何残留。</p>
 *
 * <p>等待不能没有尽头：取消是协作式的（工具执行、MCP 调用等长阻塞点未必有检查点），
 * 停不下来时必须明确告知，不能按了键什么也不发生。</p>
 */
const interruptSendPending = ref(false);
let interruptSendTimer: ReturnType<typeof setTimeout> | null = null;

/** 等待上限：超过就放弃这次发送并告知原因，正文留在输入框里。 */
const INTERRUPT_SEND_WAIT_MS = 30_000;

/** 收起等待态（发送、超时、卸载三处共用），别让标志与定时器漏到下一条指令。 */
const clearInterruptSend = (): void => {
  interruptSendPending.value = false;
  if (interruptSendTimer !== null) {
    clearTimeout(interruptSendTimer);
    interruptSendTimer = null;
  }
};

const handleInterruptAndSend = (): void => {
  if (!props.isSending) {
    handleSend();
    return;
  }
  // 已在等待中：连按不该重复发停止请求，也不该排队第二条发送。
  if (interruptSendPending.value) return;
  interruptSendPending.value = true;
  interruptSendTimer = setTimeout(() => {
    clearInterruptSend();
    void notice(t('chat.input.interruptSendTimeout'));
  }, INTERRUPT_SEND_WAIT_MS);
  emit('stopGeneration');
};

watch(() => props.isSending, sending => {
  if (sending || !interruptSendPending.value) return;
  clearInterruptSend();
  handleSend();
});

onBeforeUnmount(clearInterruptSend);

const handleKeyDown = (e: KeyboardEvent) => {
  if (confirmationState.value.isOpen) {
    if (e.key === 'Enter') e.preventDefault();
    return;
  }

  if (isAgentMenuOpen.value) {
    if (e.key === 'Escape') {
      e.preventDefault();
      closeAgentMenu();
      return;
    }
  }

  if (fileMention.isOpen.value) {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      fileMention.navigate(1);
      return;
    }
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      fileMention.navigate(-1);
      return;
    }
    if ((e.key === 'Enter' || e.key === 'Tab') && fileMention.results.value.length > 0) {
      e.preventDefault();
      const selected = fileMention.activeEntry.value;
      if (selected) selectMentionFile(selected);
      return;
    }
    if (e.key === 'Escape') {
      e.preventDefault();
      fileMention.close();
      return;
    }
  }

  if (isCommandMenuOpen.value && filteredCommands.value.length > 0) {
    if (e.key === 'ArrowDown') {
      e.preventDefault();
      activeCommandIndex.value = (activeCommandIndex.value + 1) % filteredCommands.value.length;
      return;
    }
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      activeCommandIndex.value = (activeCommandIndex.value - 1 + filteredCommands.value.length) % filteredCommands.value.length;
      return;
    }
    if (e.key === 'Enter' || e.key === 'Tab') {
      e.preventDefault();
      const selected = filteredCommands.value[activeCommandIndex.value];
      if (selected) {
        selectCommand(selected);
      }
      return;
    }
    if (e.key === 'Escape') {
      e.preventDefault();
      closeCommandMenu();
      return;
    }
  }

  if (e.key === 'Escape' && (isBranchMenuOpen.value || isAccessMenuOpen.value)) {
    e.preventDefault();
    isBranchMenuOpen.value = false;
    isAccessMenuOpen.value = false;
    return;
  }

  // 插件在输入框范围声明的快捷键：与内置发送键共用同一张绑定表，命中即交给插件处理器
  if (runInputShortcut(e)) return;

  if (runInputKeydownHooks(e, buildInputActionContext())) {
    e.preventDefault();
    return;
  }

  const isEmpty = !inputText.value;

  // Tab 补全预测指令：占位文本里写的就是这条提示，只在该「空输入框 + 有建议」时生效，
  // 不抢命令菜单的 Tab（菜单那种情况上面已 return）。
  if (e.key === 'Tab' && !e.shiftKey && !e.isComposing && isEmpty && predictionHint.value) {
    e.preventDefault();
    applyPrediction();
    return;
  }

  if (e.key === 'Backspace' && goalDraftMode.value && isEmpty) {
    e.preventDefault();
    goalDraftMode.value = false;
    return;
  }

  if (e.key === 'Backspace' && fileMention.mentionedFiles.value.length > 0 && isEmpty) {
    e.preventDefault();
    fileMention.removeFile(fileMention.mentionedFiles.value.length - 1);
    return;
  }

  if (e.key === 'Backspace' && pageContext.value && isEmpty) {
    e.preventDefault();
    clearPageContext();
    return;
  }

  if (e.key === 'Backspace' && selectedSkillName.value && isEmpty) {
    e.preventDefault();
    clearSelectedSkill();
    return;
  }

  if (e.key === 'Backspace' && selectedAgent.value && isEmpty) {
    e.preventDefault();
    clearSelectedAgent();
    return;
  }

  // 打断并发送：与发送键共用一张绑定表，判定顺序必须在发送之前 ——
  // 它是「发送 + 先停止」的超集，被发送分支吃掉就退化成普通入队。
  if (!e.isComposing && shortcutRuntime.matches('interruptAndSend', e)) {
    e.preventDefault();
    handleInterruptAndSend();
    return;
  }

  // 发送键来自个性化配置（默认 Enter）：只拦「正好等于发送组合」的那一次按键。
  // 换行不用拦 —— 只要不是发送组合，textarea 天然换行；反手拦一下才会把换行吃掉。
  if (!e.isComposing && shortcutRuntime.matches('sendMessage', e)) {
    e.preventDefault();
    handleSend();
  }
};

/**
 * 执行一次「菜单项那一档」的命令（submit 解析到命令名时用同一个入口）。
 *
 * <p>复用 `allCommands` 的 action，而不是另写一套分支：命令只有一份实现，
 * 菜单选中与 submit 解析走的是同一条路径，不会出现行为漂移。</p>
 *
 * @param commandId 命令 id（= 命令名）
 * @returns 是否命中已知命令
 */
const runUiCommand = (commandId: string): boolean => {
  const command = allCommands.value.find(item => item.id === commandId);
  if (!command) {
    return false;
  }
  command.action();
  return true;
};

/**
 * 一次「写进队列」的提交：入队（新增）与编辑（更新那一条）共用同一套收尾。
 *
 * <p>比文本很关键：请求期间用户可能已经接着打字，跟请求前的原文不一样就不能清空 ——
 * 清了等于吞掉他刚敲的内容。</p>
 *
 * <p>{@code uploadedAttachments} 刻意没有默认值：漏传就等于静默丢掉刚上传的文档附件，
 * 而这件事在类型层拦一次比运行时发现「文件传上去了、正文里没有」便宜得多。</p>
 */
const submitQueued = (
  submit: (text: string, plan: boolean, agentId: string | number | null | undefined, images: DraftImageRef[], attachments: SessionAttachmentRef[], inputSchemas?: ChatInputSchema[]) => Promise<boolean>,
  combinedText: string,
  plan: boolean,
  images: DraftImageRef[],
  uploadedAttachments: SessionAttachmentRef[],
  inputSchemas: ChatInputSchema[] = []
): void => {
  const original = inputText.value;
  queueSubmitting.value = true;
  void submit(combinedText, plan, selectedAgent.value, images, uploadedAttachments, inputSchemas).then(accepted => {
    if (!accepted || inputText.value !== original) return;
    writeInputText('');
    selectedSkillName.value = null;
    pageContext.value = null;
    // 图片与文档都随这次提交交出去了：留着会让下一条消息莫名其妙带上上一张图。
    clearImageAttachments();
    clearPastedDocuments();
    fileMention.clearFiles();
  }).finally(() => { queueSubmitting.value = false; });
};

/**
 * 将带有截取评论的草稿主图转换为 ImageReviewSchema：
 * - 逐张上传裁剪图拿回草稿图 id
 * - 纳入 image_review 的主图从普通 draftImageIds 中剔除，避免重复占槽位
 */
const prepareImageReviewPayload = async (
  images: DraftImageRef[],
): Promise<{ plainImages: DraftImageRef[]; inputSchemas: ChatInputSchema[] } | null> => {
  const hasAnyReview = images.some(img => (imageReviews.value[img.id]?.length ?? 0) > 0);
  if (!hasAnyReview) {
    return { plainImages: images, inputSchemas: [] };
  }
  if (!props.uploadDraftImage) {
    toast(t('attachment.uploadUnavailable'), 'danger');
    return null;
  }
  uploadingImageReviews.value = true;
  try {
    const plainImages: DraftImageRef[] = [];
    const inputSchemas: ChatInputSchema[] = [];
    for (const img of images) {
      const reviewItems = imageReviews.value[img.id];
      if (!reviewItems || reviewItems.length === 0) {
        plainImages.push(img);
        continue;
      }
      const uploadedItems: ImageReviewSchema['items'] = [];
      for (let idx = 0; idx < reviewItems.length; idx++) {
        const item = reviewItems[idx];
        let blob = item.cropBlob;
        if (!blob && item.cropDataUrl) {
          const resp = await fetch(item.cropDataUrl);
          blob = await resp.blob();
        }
        if (!blob) {
          toast(t('attachment.uploadFailed'), 'danger');
          return null;
        }
        const cropFile = new File([blob], `crop_${String(idx + 1).padStart(2, '0')}.png`, { type: 'image/png' });
        const uploaded = await props.uploadDraftImage(cropFile);
        if (!uploaded) {
          toast(t('attachment.uploadFailed'), 'danger');
          return null;
        }
        uploadedItems.push({
          cropImage: { draftImageId: uploaded.id, name: uploaded.name || cropFile.name },
          rect: { ...item.rect },
          comment: item.comment,
        });
      }
      inputSchemas.push({
        type: 'image_review',
        primaryImage: { draftImageId: img.id, name: img.name },
        items: uploadedItems,
      });
    }
    return { plainImages, inputSchemas };
  } finally {
    uploadingImageReviews.value = false;
  }
};

const resolveAndSend = async (
  textWithContext: string,
  docs: PastedDocument[],
  plan: boolean,
  images: DraftImageRef[],
  extraSkillName?: string | null
): Promise<void> => {
  const resolved = await fileMention.resolveForSend(textWithContext, docs);
  if (!resolved.ok) {
    focusInput();
    return;
  }
  const allImages = [...images, ...resolved.uploadedImages];
  const prepared = await prepareImageReviewPayload(allImages);
  if (!prepared) return;
  const plainImages = prepared.plainImages;
  const inputSchemas = withSkillSchema(prepared.inputSchemas, extraSkillName);
  const uploadedAttachments = resolved.uploadedAttachments;
  const combinedText = resolved.combinedText;
  if (props.editingQueued && props.updateQueuedMessage) {
    submitQueued(props.updateQueuedMessage, combinedText, plan, plainImages, uploadedAttachments, inputSchemas);
    return;
  }
  if (props.isSending || props.queueMessage) {
    if (!canQueue.value || !props.queueMessage) return;
    submitQueued(props.queueMessage, combinedText, plan, plainImages, uploadedAttachments, inputSchemas);
    return;
  }
  const effectiveText = combinedText
    || (plainImages.length > 0 && uploadedAttachments.length === 0 && inputSchemas.length === 0 ? t('chat.input.analyzeImagesPrompt') : '');
  emit(
    'sendMessage',
    effectiveText,
    plan,
    props.selectedTeamId ?? null,
    props.selectedAgentId ?? null,
    plainImages,
    uploadedAttachments,
    inputSchemas
  );
  writeInputText('');
  selectedSkillName.value = null;
  pageContext.value = null;
  clearImageAttachments();
  clearPastedDocuments();
  fileMention.clearFiles();
};

const handleSend = () => {
  if (confirmationState.value.isOpen || fileMention.resolving.value) return;
  if (isPromptOptimizationCommand(inputText.value)) {
    closeCommandMenu();
    void promptOptimization.optimize();
    return;
  }

  // 目标填写态：输入框里的内容就是目标本体，回车即设定，不发消息。
  if (goalDraftMode.value) {
    const goalText = inputText.value.trim();
    if (goalText === '') {
      void notice(t('chat.command.goalNeedsBody'));
      focusInput();
      return;
    }
    // 被拦下时保留填写态与正文，用户补上目标还能接着用。
    if (requestSetGoal(goalText)) {
      writeInputText('');
      goalDraftMode.value = false;
    }
    focusInput();
    return;
  }

  // submit 是除「显式选中菜单项」之外**唯一**允许执行命令的时机。
  // 解析放在这一层，输入过程中的任何文本写入都不会再产生副作用。
  const draft = resolveChatSendDraft(inputText.value, skillNames.value);

  // `/技能名 正文`：命中当前技能清单就本轮携带该技能，技能名被剔掉、正文照常发送。
  if (draft.skill !== null) {
    if (isExternalAgentSelected.value && draft.skill === BROWSER_CONTROL_SKILL_NAME) {
      closeCommandLayer();
      void notice(t('chat.input.externalUnsupportedBrowserSkill'));
      focusInput();
      return;
    }
    selectedSkillName.value = draft.skill;
  }

  // 宿主不支持的命令不进菜单，手打回车也不行：不能当作特殊命令吞掉用户正文，
  // 也不能默默无事后把正文留在框里让人以为已经执行了。
  if (draft.command !== null && props.hiddenCommands?.includes(draft.command)) {
    void notice(t('chat.command.unavailableHere', {name: draft.command}));
    focusInput();
    return;
  }

  // 外部 ACP 智能体不支持的斜杠命令直接拦截提示，不发往后端报错。
  if (isExternalAgentSelected.value && draft.command !== null) {
    const blockedReason = draft.command === 'plan'
      ? t('chat.input.externalUnsupportedPlan')
      : draft.command === 'browser'
        ? t('chat.input.externalUnsupportedBrowser')
        : draft.command === 'goal'
          ? t('chat.input.externalUnsupportedGoal')
          : draft.command === 'compact'
            ? t('chat.input.externalUnsupportedCompact')
            : null;
    if (blockedReason) {
      closeCommandLayer();
      void notice(blockedReason);
      focusInput();
      return;
    }
  }

  // `/plan` 后面没有正文：本轮没有可发送的内容，只把前缀规整成 `/plan ` 让用户补正文。
  if (draft.command === 'plan' && draft.text.trim() === '') {
    writeInputText('/plan ');
    focusInput();
    return;
  }

  // `/browser` 后面没有正文：只规整前缀等待用户补充浏览器需求。
  if (draft.command === 'browser' && draft.text.trim() === '') {
    writeInputText('/browser ');
    focusInput();
    return;
  }

  // `/goal` 是「设目标」的一次性动作：正文即目标本体，落库后不发消息、不留残余文本。
  if (draft.command === 'goal') {
    closeCommandLayer();
    const goalText = draft.text.trim();
    if (goalText === '') {
      // 裸 `/goal`：进填写态，把命令 token 从输入框里清掉（统一判据），不留黑字。
      writeInputText(resolveTextAfterCommandSelect(inputText.value));
      goalDraftMode.value = true;
      focusInput();
      return;
    }
    if (requestSetGoal(goalText)) writeInputText('');
    focusInput();
    return;
  }

  // 非消息类命令不是发送内容：执行它，把命令之后的正文原样还给用户继续编辑。
  if (draft.command !== null && draft.command !== 'plan' && draft.command !== 'browser') {
    closeCommandLayer();
    // 「不接受正文」的命令被塞了正文：拒绝执行并保留原文。吞掉正文发一次压缩，
    // 用户看到的会是「我写的要求没了，上下文却莫名其妙被压了」。
    if (hasUnexpectedCommandBody({ name: draft.command, body: draft.text })) {
      void notice(t('chat.command.noBodyRejects', {name: draft.command}));
      focusInput();
      return;
    }
    // 菜单里找不到这个命令（白名单与菜单漂移）时，绝不能清掉用户正文 ——
    // 「解析出命令名 → 执行落空 → token 被吞」正是静默丢字的那条路径。
    if (!runUiCommand(draft.command)) {
      focusInput();
      return;
    }
    writeInputText(draft.text);
    focusInput();
    return;
  }

  // `/plan 正文`：只读 + 允许出计划；`/browser 正文`：自动注入 browser-control 技能与三出口硬约束。
  const commandSkillName = draft.command === 'browser' ? BROWSER_CONTROL_SKILL_NAME : null;

  const beforeSend = runBeforeSendHooks(draft.text.trim());
  if (beforeSend.cancelled) return;
  const text = beforeSend.text;
  const textWithContext = pageContext.value
    ? composePageContextPrompt(pageContext.value, text)
    : text;
  const images = toRefs();
  if (images.length > 0 && externalImageUnsupportedReason.value) {
    void notice(externalImageUnsupportedReason.value);
    focusInput();
    return;
  }
  const docs = pastedDocuments.value;
  const hasMentions = fileMention.mentionedFiles.value.length > 0;
  if ((!textWithContext && images.length === 0 && docs.length === 0 && !hasMentions && !selectedSkillName.value) || props.reasoningEffortPending || queueSubmitting.value || uploadingImageReviews.value || props.isCompacting) return;

  if (hasMentions) {
    void resolveAndSend(textWithContext, docs, draft.plan, images, commandSkillName);
    return;
  }

  const combinedText = composeMessageWithDocuments(textWithContext, docs);

  const dispatchAfterPrepare = (plainImages: DraftImageRef[], imageSchemas: ChatInputSchema[]) => {
    const inputSchemas = withSkillSchema(imageSchemas, commandSkillName);
    // 编辑态排在最前：这条本来就在队列里，提交只能是原位更新；走成「发一条新的」就是两条消息。
    if (props.editingQueued && props.updateQueuedMessage) {
      submitQueued(props.updateQueuedMessage, combinedText, draft.plan, plainImages, [], inputSchemas);
      return;
    }

    if (props.isSending || props.queueMessage) {
      if (!canQueue.value || !props.queueMessage) return;
      submitQueued(props.queueMessage, combinedText, draft.plan, plainImages, [], inputSchemas);
      return;
    }

    const effectiveText = combinedText
      || (plainImages.length > 0 && inputSchemas.length === 0 ? t('chat.input.analyzeImagesPrompt') : '');

    emit(
      'sendMessage',
      effectiveText,
      draft.plan,
      props.selectedTeamId ?? null,
      props.selectedAgentId ?? null,
      plainImages,
      [],
      inputSchemas
    );

    writeInputText('');
    selectedSkillName.value = null;
    pageContext.value = null;
    clearImageAttachments();
    clearPastedDocuments();
  };

  const hasImageReviews = images.some(img => (imageReviews.value[img.id]?.length ?? 0) > 0);
  if (hasImageReviews) {
    void prepareImageReviewPayload(images).then(prepared => {
      if (!prepared) return;
      dispatchAfterPrepare(prepared.plainImages, prepared.inputSchemas);
    });
    return;
  }

  dispatchAfterPrepare(images, []);
};

/**
 * 宿主注册的输入区渲染器（三层解析的中间层：父级 `$slots` > 宿主注入 > 内置默认）。
 *
 * <p>必须**按字段判空**，不能按对象真值判：宿主 `provide(CHAT_INPUT_SLOTS_KEY, {})` 时对象为真
 * 但三个字段都缺省，按对象真值判会把它们都当成「已注册」，结果整块区域渲染成空白。
 * 理由与写法照抄 `ChatMessageItem.vue` 的同名逻辑，保持两个组件的解析规则一致。</p>
 */
const slotOverrides = inject(CHAT_INPUT_SLOTS_KEY, undefined);const injectedContextUsage = computed(() => slotOverrides?.contextUsage);
const injectedModelSelector = computed(() => slotOverrides?.modelSelector);
const injectedSendButton = computed(() => slotOverrides?.sendButton);

/**
 * 上下文用量浮层的显示状态。
 *
 * <p>留在组件侧是有意的：触发区是**外层容器**（`relative inline-flex h-7 …`，28px 高）的交互属性，
 * 而容器归组件所有。若随浮层一起搬进渲染器，触发区会缩成 18×18 图标，悬停行为即漂移。</p>
 */
const isContextTooltipVisible = ref(false);

/**
 * 思考强度滑块的几何变量（位置/填充比例，不是颜色）。
 *
 * <p>原来还有一层 `--pb-ink/--pb-menu/--pb-spark/--pb-radius` 的「令牌别名」，
 * 已整体删掉：别名让门禁看不出这些颜色到底出自哪个令牌，主题包也得多记一套前缀。
 * 现在模板直接吃 `--lx-*` 工具类（`text-lx-primary` / `bg-lx-surface/95` …）。</p>
 */

defineExpose({
  focus: focusInput,
  focusInput: focusInput,
  setInputText: (text: string) => {
    // 宿主回填（编辑重发 / 提示词回填）只是文本替换：标成程序写入，绝不触发命令副作用。
    writeInputText(text);
  },
  getInputText: (): string => inputText.value,
  setAttachedImage: (file: File | null) => {
    if (file) void processImageFiles([file]);
    else clearImageAttachments();
  },
  /** 返回上传后的草稿图片引用：宿主据此建立「队列附件 ↔ 草稿图片」对应表。 */
  setAttachedImages: processImageFiles,
  getDraftImageRefs: (): DraftImageRef[] => toRefs(),
  /** 载入草稿图片：预览地址按**传入的**会话拼服务端地址，跨刷新有效。 */
  applyDraftImages: (sessionId: string, images: DraftImageRef[]) => {
    if (!sessionId) {
      clearImages();
      return;
    }
    applyDraftImages(images, image => draftImageUrl(sessionId, image.id));
  },
  fetchTeams,
  fetchAgents,
  openAgentMenu,
  addPastedDocument,
  clearPastedDocuments,
  restoreDocumentAttachments: fileMention.restoreUploadedAttachments,
  setPageContext: (context: ChatInputPageContext | null) => {
    pageContext.value = context;
  }
});
</script>

<template>
  <!-- 输入区：子树内的浮层统一继承「跟随输入卡片底色」的浮层口径（见 style.css 的 data-slot 作用域） -->
  <div data-slot="chat-input-area" class="w-full max-w-lx-chat mx-auto px-4 select-none">
    <!-- 主输入框卡片：底色/描边/圆角由内置外壳承担，装饰效果留给 ornament 槽位接管 -->
    <SlotOutlet
      name="conversation.input.ornament"
      kind="hoc"
      :owner="{ isDark: isDark !== false, isSending, maxed, contextUsageRatio }"
    >
      <SlotOutlet
        name="conversation.input.shell"
        kind="single"
        :owner="{ isDark: isDark !== false, isSending, maxed }"
      >
        <div
          data-slot="chat-input-shell"
          class="relative w-full transition-all border border-lx-border-subtle dark:border-transparent rounded-lx-lg shadow-lx-2 bg-lx-field-bg"
        >
      <div
        ref="commandContainerRef"
        data-slot="chat-input-card"
        class="group relative z-10 text-lx-fs-xl leading-[22px] text-lx-primary rounded-lx-lg transition-all isolate @container before:-z-10 before:absolute before:inset-0 before:rounded-[inherit] before:content-[''] before:pointer-events-none before:[transition:opacity_500ms_ease] data-[max]:before:opacity-100 before:opacity-0 before:[background:radial-gradient(140%_120%_at_0%_100%,color-mix(in_srgb,var(--lx-accent-spark)_26%,transparent),transparent_62%)] p-3 flex flex-col gap-2 bg-transparent border-0"
        :class="isFileDragOver ? 'ring-2 ring-inset ring-lx-primary/25' : ''"
        :data-busy="isSending ? '' : undefined"
        :data-max="maxed ? '' : undefined"
        :data-drop-active="isFileDragOver ? '' : undefined"
        @paste="handlePaste"
        @dragover="handleFileDragOver"
        @dragleave="handleFileDragLeave"
        @drop.prevent="handleFileDrop"
      >
      <!-- 背景飘浮微光粒子（思考强度拉满时点亮；打字时由 onInput 提亮） -->
      <SparkTrail
        ref="sparkRef"
        :active="maxed"
        ink="var(--lx-accent-spark)"
        class="-z-10 absolute inset-0 rounded-[inherit]"
      />


      <!-- 快捷指令菜单（只由输入框打 / 触发）：底边紧贴输入卡片上沿，去掉阴影 -->
      <SlotOutlet v-if="isCommandMenuOpen && filteredCommands.length > 0" name="conversation.input.popoverShell" kind="hoc" entry-key="command" :owner="{ kind: 'command' }">
      <div
        data-testid="chat-command-menu"
        data-slot="chat-input-command-menu"
        class="bottom-full z-40 absolute inset-x-0 p-1.5 lx-material-popover-flat rounded-lg border border-lx-border-subtle dark:border-transparent [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both]"
      >
        <div class="px-2.5 pt-1 pb-1.5 text-xs font-medium select-none" :class="MUTED">
                    {{ t('chat.input.quickCommands') }}
        </div>
        <div class="relative max-h-60 overflow-y-auto scrollbar-thin grid grid-cols-[auto_max-content_minmax(0,1fr)] gap-y-0.5">
          <span
            ref="commandGlowRef"
            class="absolute inset-x-0 opacity-0 bg-lx-primary/8 rounded-md pointer-events-none [transition:opacity_150ms_ease]"
            aria-hidden="true"
          />
          <button
            v-for="(cmd, idx) in filteredCommands"
            :key="cmd.id"
            :ref="el => (commandRowRefs[idx] = el as HTMLButtonElement | null)"
            type="button"
            :disabled="cmd.disabled || (cmd.id === 'compact' && isCompacting)"
            :aria-disabled="cmd.disabled ? 'true' : undefined"
            :title="cmd.disabledReason || undefined"
            class="z-[1] relative col-span-3 grid grid-cols-subgrid items-center gap-x-3 px-3 py-2 rounded-md cursor-pointer transition-colors text-xs select-none w-full text-left bg-transparent border-0 outline-none disabled:cursor-not-allowed disabled:opacity-50"
            @mouseenter="activeCommandIndex = idx"
            @click="selectCommand(cmd)"
          >
            <svg
              v-if="cmd.icon && cmd.icon.length > 0"
              class="w-3.5 h-3.5 shrink-0"
              :class="MUTED"
              viewBox="0 0 1024 1024"
              fill="currentColor"
              aria-hidden="true"
            >
              <path v-for="(d, pathIdx) in cmd.icon" :key="pathIdx" :d="d" />
            </svg>
            <span v-else class="w-3.5 h-3.5 shrink-0" aria-hidden="true" />
            <span class="font-medium whitespace-nowrap text-lx-primary">
              {{ cmd.name }}
            </span>
            <span class="min-w-0 truncate" :class="MUTED">
              {{ cmd.disabledReason || (cmd.id === 'compact' && isCompacting ? t('chat.compact.loading') : cmd.desc) }}
            </span>
          </button>
        </div>
        <p
          v-if="skillLoadError"
          data-testid="chat-command-skill-error"
          class="px-3 pt-1 pb-0.5 text-xs text-lx-danger break-all"
          :title="skillLoadError"
        >
          {{ t('chat.input.skillLoadFailed') }}
        </p>
      </div>
      </SlotOutlet>

      <!-- Agent 选择菜单 (/agent 触发) -->
      <SlotOutlet v-if="isAgentMenuOpen" name="conversation.input.popoverShell" kind="hoc" entry-key="agent" :owner="{ kind: 'agent' }">
      <div
        ref="agentMenuRef"
        data-slot="chat-input-agent-menu"
        class="bottom-[calc(100%+8px)] z-50 absolute inset-x-0 lx-material-popover p-1.5 rounded-lg border [animation:prompt-bar-pop_180ms_cubic-bezier(0.23,1,0.32,1)_both]"
        :class="isDark !== false ? 'border-transparent text-lx-secondary' : 'border-lx-border text-lx-primary-soft'"
      >
        <div
          class="px-2.5 pt-1.5 shrink-0"
          :class="hasExternalAgents ? '' : 'pb-1.5 border-b border-lx-border-subtle'"
        >
          <LxInput
            ref="agentSearchInputRef"
            v-model="agentSearchQuery"
            type="text"
            variant="plain"
            size="sm"
            :placeholder="t('chat.input.searchAgent')"
            class="w-full px-1 py-0.5 select-text"
            @keydown.down.prevent="navigateAgent(1)"
            @keydown.up.prevent="navigateAgent(-1)"
            @keydown.enter.prevent="handleAgentEnter"
            @keydown.esc.prevent="closeAgentMenu"
          />
        </div>

        <!-- 二级 Tab：本地 Agent / 外部 Agent（无外部 Agent 时整条不渲染） -->
        <div
          v-if="hasExternalAgents"
          role="tablist"
          :aria-label="t('chat.input.agentTabLabel')"
          class="flex items-center gap-4 px-2.5 shrink-0 border-b border-lx-border-subtle"
        >
          <button
            v-for="tab in agentTabs"
            :key="tab.id"
            type="button"
            role="tab"
            :aria-selected="activeAgentTab === tab.id"
            :data-testid="`agent-menu-tab-${tab.id}`"
            class="relative inline-flex items-center gap-1.5 pt-1.5 pb-1.5 text-xs transition cursor-pointer bg-transparent border-0"
            :class="activeAgentTab === tab.id ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
            @click="selectAgentTab(tab.id)"
          >
            <span>{{ tab.label }}</span>
            <span
              v-if="activeAgentTab === tab.id"
              class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary"
            />
          </button>
        </div>

        <div v-if="effectiveBindingLocked" class="px-2.5 pt-1.5 pb-0.5 shrink-0 text-xs leading-snug" :class="MUTED">
          {{ effectiveBindingLockedReason }}
        </div>

        <div class="relative h-60 overflow-y-auto scrollbar-thin space-y-0.5 pt-1">
          <div
            v-if="filteredAgentList.length === 0"
            class="h-full flex items-center justify-center px-3 text-xs text-center"
            :class="MUTED"
          >
                        {{ t('chat.input.noMatchedAgent') }}
          </div>

          <span
            ref="agentGlowRef"
            class="absolute inset-x-0 opacity-0 bg-lx-primary/8 rounded-md pointer-events-none [transition:opacity_150ms_ease]"
            aria-hidden="true"
          />

          <button
            v-for="(agent, idx) in filteredAgentList"
            :key="agent.id"
            :ref="el => (agentRowRefs[idx] = el as HTMLButtonElement | null)"
            type="button"
            :disabled="isAgentOptionDisabled(agent)"
            :title="agentOptionTitle(agent)"
            :class="isAgentOptionDisabled(agent) ? 'opacity-50 cursor-not-allowed' : 'cursor-pointer'"
            class="z-[1] relative flex items-center justify-between gap-3 px-3 py-2 rounded-md text-xs select-none w-full text-left bg-transparent border-0 outline-none"
            @mouseenter="activeAgentIndex = idx"
            @click="selectAgentItem(agent)"
          >
            <span class="flex items-center gap-2 min-w-0 shrink-0 max-w-[45%]">
              <!-- 头像：URL 走 <img>，Emoji 按文本，未配置时复用首字符 + 稳定底色头像 -->
              <img
                v-if="agent.avatar && isImageAvatar(agent.avatar)"
                :src="agent.avatar"
                :alt="agent.name"
                class="w-4 h-4 rounded-full object-cover shrink-0"
              />
              <span
                v-else-if="agent.avatar"
                class="w-4 h-4 rounded-full flex items-center justify-center text-lx-fs-xs leading-none shrink-0 select-none bg-lx-primary/10"
              >{{ agent.avatar }}</span>
              <AgentAvatar v-else :name="agent.name" :size="16" />
              <span class="font-medium truncate text-lx-primary">
                {{ agent.name }}
              </span>
            </span>
            <div class="flex items-center gap-2 overflow-hidden justify-end flex-1 min-w-0">
              <span class="text-xs truncate text-right" :class="MUTED">
                {{ agent.description }}
              </span>
              <HugeiconsIcon
                v-if="String(agent.id) === String(selectedAgent)"
                :icon="Tick02Icon as IconArray"
                :size="14"
                :stroke-width="2.5"
                class="shrink-0 text-lx-primary"
              />
            </div>
          </button>
        </div>
      </div>
      </SlotOutlet>

      <!-- @ 文件引用搜索浮层 -->
      <SlotOutlet v-if="fileMention.isOpen.value" name="conversation.input.popoverShell" kind="hoc" entry-key="file-mention" :owner="{ kind: 'file-mention' }">
        <ChatInputFileMentionMenu
          :results="fileMention.results.value"
          :active-index="fileMention.activeIndex.value"
          :loading="fileMention.loading.value"
          :error="fileMention.searchError.value"
          :query="fileMention.query.value"
          :truncated="fileMention.truncated.value"
          :partial="fileMention.partial.value"
          :is-dark="isDark !== false"
          @hover="idx => (fileMention.activeIndex.value = idx)"
          @select="selectMentionFile"
        />
      </SlotOutlet>

      <p v-if="promptOptimization.isOptimizing.value" role="status" class="text-xs text-lx-muted">
        {{ t('chat.optimizePrompt.loading') }}
      </p>
      <!-- 压缩在途：没有这行用户就只剩一个「点了没反应」的输入区，然后反复点 -->
      <p
        v-if="isCompacting"
        role="status"
        data-testid="chat-compact-loading"
        class="flex items-center gap-1.5 text-xs text-lx-muted"
      >
        {{ t('chat.compact.loading') }}
      </p>
      <p v-if="fileMention.resolving.value" role="status" class="text-xs text-lx-muted">
        {{ t('chat.input.fileMentionResolving') }}
      </p>

      <!-- 图片与附件 Chips 栏 -->
      <SlotOutlet
        name="conversation.input.attachmentRail"
        kind="single"
        :owner="{ count: attachments.length, maxImages }"
      >
        <div v-if="attachments.length" class="flex flex-wrap gap-1.5 pb-0.5" data-testid="image-attachments">
        <span
          v-for="(attachment, index) in attachments"
          :key="attachment.id"
          class="inline-flex items-center gap-1.5 pr-1.5 bg-lx-primary/8 pl-2 rounded-lg h-[28px] text-lx-fs-md motion-reduce:[animation:none] [animation:prompt-bar-pop_200ms_cubic-bezier(0.23,1,0.32,1)_both] border border-lx-border-subtle"
        >
          <!-- 缩略图本身就是预览入口：@click.stop 保证不连带触发 chip 上的其它动作。
               焦点环交给 .chat-input-chip-preview（键盘用户必须看得见当前焦点在哪）。 -->
          <button
            type="button"
            class="chat-input-chip-preview inline-grid place-items-center flex-none p-0 bg-transparent border-0 rounded cursor-zoom-in text-inherit"
            :aria-label="t('chat.input.previewAttachmentNamed', { name: attachment.name || t('chat.input.imageAttachment') })"
            :title="t('chat.input.previewAttachmentNamed', { name: attachment.name || t('chat.input.imageAttachment') })"
            data-testid="image-attachment-preview"
            @click.stop="openImagePreview(attachment)"
          >
            <img
              :src="attachment.preview"
              :alt="attachment.name"
              class="w-4 h-4 rounded object-cover flex-none"
            />
          </button>
          <span class="max-w-[150px] truncate text-xs">{{ attachment.name || t('chat.input.imageAttachment') }}</span>
          <button
            type="button"
            class="inline-flex items-center px-1.5 h-[20px] rounded text-[11px] border-0 cursor-pointer transition-colors"
            :class="(imageReviews[attachment.id]?.length ?? 0) > 0 ? 'bg-lx-accent text-lx-on-accent font-medium' : 'bg-lx-primary/10 text-lx-secondary hover:text-lx-primary'"
            data-testid="image-attachment-annotate"
            @click.stop="openImageReviewWorkbench(attachment)"
          >
            {{ (imageReviews[attachment.id]?.length ?? 0) > 0 ? `标注 ${imageReviews[attachment.id].length}` : '标注' }}
          </button>
          <button
            type="button"
            class="inline-grid place-items-center bg-transparent opacity-60 hover:opacity-100 p-0 hover:bg-lx-primary/10 border-0 rounded-[5px] outline-none w-[18px] h-[18px] text-inherit cursor-pointer [transition:opacity_120ms_ease,background-color_120ms_ease]"
            :title="t('chat.input.removeAttachment')"
            :aria-label="t('chat.input.removeAttachmentNamed', { name: attachment.name })"
            @click.stop="removeImageAttachment(index)"
          >
            <HugeiconsIcon :icon="Cancel01Icon as IconArray" :size="10" :stroke-width="2.5" />
          </button>
        </span>
        </div>
      </SlotOutlet>

      <!-- 大图预览：唯一样式与交互实现是 common/ImageLightbox（原生 dialog 自带焦点陷阱与 Esc 关闭） -->
      <ImageLightbox
        v-if="previewingAttachment"
        :open="isImagePreviewOpen"
        :src="previewingAttachment.src"
        :name="previewingAttachment.name"
        test-id="image-attachment-lightbox"
        @close="closeImagePreview"
      />
      <!-- 图片截取评论工作台 -->
      <ImageReviewWorkbenchModal
        v-if="annotatingAttachment"
        :open="!!annotatingAttachment"
        :image-src="annotatingAttachment.preview"
        :image-name="annotatingAttachment.name || t('chat.input.imageAttachment')"
        :initial-items="imageReviews[annotatingAttachment.id] ?? []"
        :max-comments="maxCommentsForAnnotating"
        @close="closeImageReviewWorkbench"
        @save="saveImageReviewItems"
      />
      <div class="text-xs text-lx-muted" aria-live="polite">
        <span v-if="limitsLoading">{{ t('chat.input.readingImageLimit') }}</span>
        <span v-else-if="limitsError" class="text-lx-danger">{{ limitsError }}
          <button type="button" class="ml-2 underline" @click="loadLimits">{{ t('common.retry') }}</button>
        </span>
        <span v-else-if="attachments.length">
          {{ t('chat.input.selectedImages', { count: usedImageSlots, max: maxImages ?? 0 }) }}
          <template v-if="totalImageReviewCount > 0">（含 {{ totalImageReviewCount }} 条评论裁剪图）</template>
        </span>
      </div>

      <!-- 粘贴文档小卡片栏 -->
      <div v-if="pastedDocuments.length" class="flex flex-wrap gap-1.5 pb-0.5" data-testid="pasted-documents">
        <PastedDocumentCard
          v-for="(doc, index) in pastedDocuments"
          :key="doc.id"
          :document="doc"
          :is-dark="isDark"
          @preview="openDocumentPreview(doc)"
          @remove="removePastedDocument(index)"
          @expand="expandDocumentToInput(doc)"
        />
      </div>

      <!-- 文本输入区 -->
      <div
        ref="inputRowRef"
        class="relative w-full min-w-0"
        :class="{ 'overflow-hidden': inlineTagsOverlay }"
      >
        <div
          v-if="hasInlineTags"
          ref="inlineTagsRef"
          class="flex flex-wrap items-start gap-x-1.5 gap-y-1 min-w-0"
          :class="inlineTagsOverlay ? 'chat-inline-tags-overlay absolute top-0 left-0 z-[1] max-w-full pointer-events-none' : 'mb-1'"
          :style="inlineTagsOverlay ? { transform: `translateY(-${inputScrollTop}px)` } : undefined"
        >
          <!-- 目标徽标：只投影会话目标这个权威事实，不投影任何回合级发送模式 -->
          <ChatInputInlineTag
            v-if="goalDraftMode"
            test-id="chat-input-goal-draft-badge"
            :label="`🎯 ${t('chat.input.goalBadge')}`"
            :title="t('chat.input.cancelGoalDraftTip')"
            @click="cancelGoalDraft"
          />

          <ChatInputInlineTag
            v-else-if="goalBadgeText"
            test-id="chat-input-goal-badge"
            :label="`🎯 ${goalBadgeText}`"
            :title="t('chat.input.exitGoalTip')"
            @click="clearGoalBadge"
          />

          <!-- 协作徽标与 /plan 同一套纯文本标签：投影「本轮跑在哪个团队」，点击退出协作 -->
          <ChatInputInlineTag
            v-if="currentTeamName"
            test-id="chat-input-team-badge"
            :label="`👥 ${currentTeamName}`"
            :title="effectiveBindingLocked ? effectiveBindingLockedReason : t('chat.input.exitTeamTip')"
            :disabled="effectiveBindingLocked"
            @click="clearSelectedTeam"
          />

          <ChatInputInlineTag
            v-if="currentAgentName"
            test-id="chat-input-agent-badge"
            :label="currentAgentName"
            :title="t('chat.input.exitAgentTip')"
            @click="clearSelectedAgent"
          />

          <ChatInputInlineTag
            v-if="selectedSkillName"
            test-id="chat-input-skill-badge"
            :label="selectedSkillName"
            :title="t('chat.input.exitSkillTip')"
            @click="clearSelectedSkill"
          />

          <ChatInputInlineTag
            v-if="pageContext"
            test-id="chat-input-page-badge"
            :label="pageContext.title || pageContext.url"
            :title="t('chat.input.exitPageContextTip')"
            @click="clearPageContext"
          />

          <ChatInputInlineTag
            v-for="(entry, index) in fileMention.mentionedFiles.value"
            :key="entry.path"
            test-id="chat-input-file-mention-badge"
            :label="`@${entry.name}`"
            :title="`${entry.path} · ${t('chat.input.fileMentionRemoveNamed', { name: entry.name })}`"
            @click="fileMention.removeFile(index)"
          />
        </div>

        <div
          ref="inputContainerRef"
          class="chat-text-input-wrap relative w-full min-w-0"
          :data-replicated-value="inputText"
          :style="inlineTagIndent > 0 ? { '--chat-input-indent': `${inlineTagIndent}px` } : undefined"
        >
          <textarea
            ref="inputRef"
            v-model="inputText"
            :placeholder="inputPlaceholder"
            :aria-label="inputPlaceholder"
            :maxlength="maxInputChars"
            rows="1"
            class="chat-text-input w-full text-lx-fs-xl leading-[22px] text-lx-primary caret-lx-primary cursor-text select-text"
            :style="inlineTagIndent > 0 ? { textIndent: `${inlineTagIndent}px` } : undefined"
            @focus="handleInputFocus"
            @blur="emit('inputBlur')"
            @input="handleInput"
            @scroll="handleInputScroll"
            @keydown="handleKeyDown"
          />
        </div>
      </div>

      <!-- 底部工具栏行：允许换行。右侧面板夹紧后对话列最窄 400px（见 utils/chatColumnLayout），
           工具组合计约 450px 放不进一行 —— nowrap 会把整张卡片撑破、按钮被列裁掉。
           减负规则用容器查询（卡片是 `@container`，见 chat-input-card）：侧栏展开、面板夹紧
           都能把卡片压窄，但它们不改视口宽度，跟着断点走就会变成「窗口很大、卡片很坏」。 -->
      <div class="flex items-center justify-between pt-1 flex-wrap gap-x-2 gap-y-1.5 min-w-0">
        <!-- 左侧工具组：+ 分组菜单（添加文件 / 协作 / MCP / 插件 / 连接）、当前访问档位 -->
        <div class="flex items-center gap-1 flex-nowrap shrink min-w-0">
          <!-- + 按钮 -->
          <!-- 菜单锚在这个容器上：底边与「+」按钮上沿齐平，而不是贴输入卡片的上沿 -->
          <div class="relative inline-flex shrink-0">
            <button
              type="button"
              :class="ICON_BTN"
              :aria-label="t('chat.input.quickCommandsTip')"
              :aria-expanded="isPlusMenuOpen"
              :data-on="isPlusMenuOpen ? '' : undefined"
              :title="t('chat.input.quickCommandsTip')"
              @mousedown.prevent
              @click="handlePlusClick"
            >
              <HugeiconsIcon :icon="PlusSignIcon as IconArray" :size="16" :stroke-width="2" />
            </button>

            <!-- 「+」分组菜单：添加文件 / 协作 / MCP / 插件 / 外部连接；二级浮层由子组件贴合各自分组行 -->
            <SlotOutlet
              v-if="isPlusMenuOpen"
              name="conversation.input.plusMenu"
              kind="single"
              :owner="{ isDark }"
            >
              <ChatInputPlusMenu
                :is-dark="isDark"
                :teams="plusMenuTeams"
                :selected-team-id="selectedTeam"
                :binding-locked="effectiveBindingLocked"
                :binding-locked-reason="effectiveBindingLockedReason"
                :external-team-blocked="isPromotedSession && !isExternalAgentSelected"
                :mcp-servers="mcpServers"
                :mcp-states="mcpStates"
                :mcp-loading="mcpLoading"
                :mcp-error="mcpError"
                :mcp-busy="mcpBusy"
                :plugins="registeredPlugins"
                :plugin-busy="pluginBusy"
                :acp-peers="acpPeers"
                :acp-peers-loading="acpPeersLoading"
                :acp-peers-error="acpPeersError"
                :acp-peer-busy="acpPeerBusy"
                :initial-group="plusMenuInitialGroup"
                :external-agent="isExternalAgentSelected"
                @upload-file="triggerUpload"
                @select-team="handlePlusSelectTeam"
                @open-mcp-settings="handleOpenMcpSettings"
                @toggle-mcp="handlePlusToggleMcp"
                @reconnect-mcp="handlePlusReconnectMcp"
                @toggle-plugin="handlePlusTogglePlugin"
                @open-plugins-settings="handleOpenPluginsSettings"
                @probe-acp-peer="handlePlusProbeAcpPeer"
                @open-connections-settings="handleOpenConnectionsSettings"
                @open-group="loadPlusGroup"
              />
            </SlotOutlet>
          </div>

          <!-- 隐藏的文件输入：入口只剩「+」菜单的「上传文件」，工具栏不再挂第二个上传按钮。
               不写 accept：文本文件类型太多（.md/.log/.json/各种源码），白名单只会漏；
               选进来的图片与文本按扩展名在 handleFileChange 里分流，二进制由主进程拒绝。 -->
          <input
            ref="fileInputRef"
            type="file"
            multiple
            class="hidden"
            @change="handleFileChange"
          />

          <!-- 团队选择已收进 + 菜单的「协作」分组：输入区不再常驻一个下拉，给写作留出宽度 -->

          <!-- 当前访问档位：边界必须常驻可见，不能只藏在安全中心里；
               本地+只读是唯一会让人误以为「已被保护」的组合，单独染色警示。
               点击展开三档上拉框，选中即落到内置默认智能体的权限档位（与安全中心同一处真源）。 -->
          <span class="relative inline-flex">
            <button
              type="button"
              class="inline-flex h-7 flex-none cursor-pointer touch-manipulation items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-lx-fs-md font-medium outline-none select-none whitespace-nowrap [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease] disabled:opacity-45 disabled:cursor-not-allowed"
              :class="[
                isExternalAgentSelected
                  ? 'text-lx-muted'
                  : (accessBadge.warn
                    ? 'text-lx-warning bg-lx-warning/10'
                    : 'text-lx-muted [@media(hover:hover)_and_(pointer:fine)]:hover:bg-lx-primary/8'),
                !isExternalAgentSelected && isAccessMenuOpen ? 'bg-lx-primary/8 text-lx-primary' : ''
              ]"
              data-testid="chat-access-mode"
              :disabled="isExternalAgentSelected"
              :aria-disabled="isExternalAgentSelected ? 'true' : undefined"
              :data-mode="props.accessMode ?? ''"
              :data-warn="!isExternalAgentSelected && accessBadge.warn ? '' : undefined"
              :aria-label="isExternalAgentSelected ? t('chat.input.externalUnsupportedAccessMode') : accessBadge.label"
              :aria-expanded="isExternalAgentSelected ? false : isAccessMenuOpen"
              :title="isExternalAgentSelected ? t('chat.input.externalUnsupportedAccessMode') : accessBadge.tip"
              @mousedown.prevent
              @click="!isExternalAgentSelected && toggleAccessMenu()"
            >
              <span>{{ accessBadge.label }}</span>
              <svg
                class="w-3 h-3 shrink-0 opacity-70 transition-transform duration-200"
                :class="isAccessMenuOpen ? 'rotate-180' : ''"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                aria-hidden="true"
              >
                <path stroke-linecap="round" stroke-linejoin="round" d="M6 15l6-6 6 6" />
              </svg>
            </button>

            <SlotOutlet
              v-if="isAccessMenuOpen"
              name="conversation.input.accessMenu"
              kind="single"
              :owner="{ isDark, accessMode, envType }"
            >
              <ChatInputAccessMenu
                :is-dark="isDark"
                :access-mode="accessMode"
                :env-type="envType"
                @select="handleSelectAccessMode"
                @open-security="handleOpenSecurity"
              />
            </SlotOutlet>
          </span>

          <!-- 当前分支：紧邻权限档位，仅草稿会话可调整（与左上角项目选择同一判据），已转正会话置灰锁定 -->
          <span v-if="props.branchState" class="relative inline-flex min-w-0">
            <button
              type="button"
              class="inline-flex h-7 flex-none max-w-[168px] cursor-pointer touch-manipulation items-center gap-1 rounded-lg border-0 bg-transparent px-2 text-lx-fs-md font-medium outline-none select-none whitespace-nowrap [font:inherit] [-webkit-tap-highlight-color:transparent] [transition:background-color_150ms_ease,color_150ms_ease] disabled:opacity-45 disabled:cursor-not-allowed"
              :class="[
                !branchEditable
                  ? 'text-lx-muted'
                  : (props.branchState.useWorktree
                    ? 'text-lx-primary [@media(hover:hover)_and_(pointer:fine)]:hover:bg-lx-primary/8'
                    : 'text-lx-muted [@media(hover:hover)_and_(pointer:fine)]:hover:bg-lx-primary/8'),
                branchEditable && isBranchMenuOpen ? 'bg-lx-primary/8 text-lx-primary' : ''
              ]"
              data-testid="chat-branch-trigger"
              :disabled="!branchEditable"
              :aria-disabled="!branchEditable ? 'true' : undefined"
              :aria-label="branchTriggerTip"
              :aria-expanded="branchEditable ? isBranchMenuOpen : false"
              :title="branchTriggerTip"
              @mousedown.prevent
              @click="branchEditable && toggleBranchMenu()"
              @keydown.esc.stop="isBranchMenuOpen = false"
            >
              <!-- 工作树模式展示分叉箭头，常规检出展示 Git 分支图标 -->
              <svg
                v-if="props.branchState.useWorktree"
                class="w-3.5 h-3.5 shrink-0 opacity-85"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <path d="M12 20v-7" />
                <path d="M12 13c0-3.5-2.5-5.5-6-7" />
                <path d="M12 13c0-3.5 2.5-5.5 6-7" />
                <path d="M9.2 5.2L6 6l.8 3.2" />
                <path d="M14.8 5.2L18 6l-.8 3.2" />
              </svg>
              <svg
                v-else
                class="w-3.5 h-3.5 shrink-0 opacity-80"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.9"
                stroke-linecap="round"
                stroke-linejoin="round"
                aria-hidden="true"
              >
                <circle cx="6" cy="6" r="2.2" />
                <circle cx="18" cy="6" r="2.2" />
                <circle cx="6" cy="18" r="2.2" />
                <path d="M6 8.2v7.6" />
                <path d="M18 8.2a6 6 0 0 1-6 6H6" />
              </svg>
              <span class="truncate">{{ branchTriggerLabel }}</span>
              <svg
                class="w-3 h-3 shrink-0 opacity-70 transition-transform duration-200"
                :class="isBranchMenuOpen ? 'rotate-180' : ''"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="2.2"
                aria-hidden="true"
              >
                <path stroke-linecap="round" stroke-linejoin="round" d="M6 15l6-6 6 6" />
              </svg>
            </button>

            <ChatInputBranchMenu
              v-if="branchEditable && isBranchMenuOpen"
              :is-dark="isDark"
              :project-name="props.branchState.projectName"
              :current-branch="props.branchState.currentBranch"
              :branches="props.branchState.branches"
              :checked-out-branches="props.branchState.checkedOutBranches"
              :use-worktree="props.branchState.useWorktree"
              :pending-branch="props.branchState.pendingBranch"
              :loading="props.branchState.loading"
              :deleting-branch="props.branchState.deletingBranch"
              @select-branch="handleSelectBranch"
              @toggle-worktree="handleToggleWorktree"
              @create-branch="emit('createBranch', $event)"
              @delete-branch="emit('deleteBranch', $event)"
              @remove-worktree="emit('removeWorktree', $event)"
            />
          </span>
        </div>

        <!-- 右侧工具组：上下文用量环、模型选择器、语音听写、Morphing 发送按钮。
             `ml-auto` 是换行时的对齐规则：窄列下这组会被挤到第二行，而 `justify-between`
             对只剩一个子项的行按 flex-start 排 ⇒ 发送按钮就跑到左下角了。窄列的视觉重心
             必须仍在右下（与宽列一致），所以自己靠右。 -->
        <div class="flex items-center gap-1.5 shrink-0 ml-auto">
          <!-- 上下文用量指示器：常驻（未采集时不卸载，只画空环）；仅悬浮于圆环图标时触发浮层。
               极窄列（卡片 < 470px）让它先让位：用量在用量审计面板里还能看，
               而它是把工具栏挤换行的元凶之一。 -->
          <div
            class="relative inline-flex h-7 items-center justify-center select-none cursor-help mr-0.5 @max-[470px]:hidden"
            :class="MUTED"
            :data-has-usage="hasContextUsage ? '' : undefined"
            @mouseenter="isContextTooltipVisible = true"
            @mouseleave="isContextTooltipVisible = false"
          >
            <slot name="contextUsage" v-bind="contextUsageSlotProps">
              <SlotOutlet name="conversation.input.contextUsage" kind="single" :owner="contextUsageSlotProps">
                <component :is="injectedContextUsage" v-if="injectedContextUsage" v-bind="contextUsageSlotProps" />
                <ChatInputContextUsage v-else v-bind="contextUsageSlotProps" />
              </SlotOutlet>
            </slot>
          </div>

          <!-- 模型：Agent/团队预设驱动时选择器不参与本轮，改显实际生效模型与来源（点击去改预设）；
               思考档位与上下文窗口档位已收进模型选择菜单的二级菜单中（ChatInputModelSelector） -->
          <slot name="modelSelector" v-bind="modelSelectorSlotProps">
            <SlotOutlet name="conversation.input.modelSelector" kind="single" :owner="modelSelectorSlotProps">
              <component :is="injectedModelSelector" v-if="injectedModelSelector" v-bind="modelSelectorSlotProps" />
              <ChatInputModelSelector v-else v-bind="modelSelectorSlotProps" />
            </SlotOutlet>
          </slot>

          <!-- 语音录入 (Mic) 按钮：录音发后端转成文字填进输入框；转写中显示环形进度并禁用。
               卡片 < 560px 时让位（语音是可选入口，工具栏保持单行优先；宽列照旧常驻）。 -->
          <button
            type="button"
            class="@max-[560px]:hidden"
            :class="ICON_BTN"
            :disabled="voiceTranscribing"
            :aria-label="voiceRecording ? t('chat.input.stopRecording') : t('chat.input.voiceInput')"
            :aria-pressed="voiceRecording"
            :data-on="voiceRecording ? '' : undefined"
            :title="voiceTranscribing ? t('chat.input.voiceTranscribing') : t('chat.input.voiceInput')"
            @mousedown.prevent
            @click="toggleVoice"
          >
            <span
              v-if="voiceRecording"
              class="[&>i]:block flex items-center gap-[2.5px] [&>i]:bg-current [&>i]:rounded-full [&>i]:w-[2.5px] h-3.5 [&>i]:h-full [&>i]:origin-center [&>i]:[animation:prompt-bar-eq_900ms_ease-in-out_infinite] [&>i:nth-child(2)]:[animation-delay:150ms] [&>i:nth-child(3)]:[animation-delay:300ms]"
              aria-hidden="true"
            >
              <i />
              <i />
              <i />
            </span>
            <svg
              v-else-if="voiceTranscribing"
              class="w-3.5 h-3.5 animate-spin"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              aria-hidden="true"
            >
              <circle cx="12" cy="12" r="9" stroke-width="2" stroke-opacity="0.25" />
              <path d="M21 12a9 9 0 0 0-9-9" stroke-width="2" stroke-linecap="round" />
            </svg>
            <HugeiconsIcon v-else :icon="Mic01Icon as IconArray" :size="15" :stroke-width="2" />
          </button>

          <!-- 发送 / 停止按钮：外面套一层命名 group/radial-send，仅主按钮 hover/聚焦时淡入辐射动作 —— 挂起态是恢复（继续 / 发送 / 入队），执行中是暂停 -->
          <div
            class="relative flex shrink-0 items-center"
            :class="pausedActions || pauseControl ? 'group/radial-send' : ''"
            data-testid="send-button-wrap"
          >
            <slot name="sendButton" v-bind="sendButtonSlotProps">
              <SlotOutlet name="conversation.input.sendButton" kind="single" :owner="sendButtonSlotProps">
                <component :is="injectedSendButton" v-if="injectedSendButton" v-bind="sendButtonSlotProps" />
                <ChatInputSendButton v-else v-bind="sendButtonSlotProps" />
              </SlotOutlet>
            </slot>
            <ChatRadialActions
              v-if="pausedActions || pauseControl"
              :phase="pausedActions ? 'paused' : 'running'"
              :busy="radialBusy"
              :hasText="hasDraftText"
              :canEnqueue="canQueue"
              @resume="resumeFromActions(false)"
              @send="resumeFromActions(true)"
              @enqueue="handleSend()"
              @pause="pauseFromActions()"
            />
          </div>
        </div>
      </div>
    </div>
        </div>
      </SlotOutlet>
    </SlotOutlet>

    <!-- 文档小卡片全文预览弹窗 -->
    <PastedDocumentPreviewModal
      :open="isDocumentPreviewOpen"
      :document="previewingDocument"
      :is-dark="isDark"
      @close="closeDocumentPreview"
      @expand="previewingDocument && expandDocumentToInput(previewingDocument)"
    />
  </div>
</template>

<style>
/* 附件 chip 的缩略图预览入口：键盘聚焦时必须能看见焦点。 */
.chat-input-chip-preview:focus-visible {
  outline: 2px solid var(--lx-text-primary);
  outline-offset: 2px;
}

.chat-inline-tags-overlay > * {
  pointer-events: auto;
}

.chat-text-input {
  display: block;
  field-sizing: content;
  height: auto;
  padding: 0;
  border: 0;
  background: transparent;
  resize: none;
  outline: none;
  min-height: 22px;
  max-height: 120px;
  overflow-y: auto;
  word-break: break-word;
  white-space: pre-wrap;
  font-family: inherit;
  font-size: var(--lx-font-size-xl);
  line-height: 22px;
}

@supports not (field-sizing: content) {
  .chat-text-input-wrap {
    display: grid;
    grid-template-columns: minmax(0, 1fr);
  }
  .chat-text-input-wrap::after,
  .chat-text-input-wrap > .chat-text-input {
    grid-area: 1 / 1 / 2 / 2;
    min-width: 0;
    font-family: inherit;
    font-size: var(--lx-font-size-xl);
    line-height: 22px;
    min-height: 22px;
    max-height: 120px;
    padding: 0;
    border: 0;
    word-break: break-word;
    overflow-wrap: anywhere;
    white-space: pre-wrap;
    text-indent: var(--chat-input-indent, 0px);
  }
  .chat-text-input-wrap::after {
    content: attr(data-replicated-value) " ";
    visibility: hidden;
    overflow: hidden;
    pointer-events: none;
  }
  .chat-text-input-wrap > .chat-text-input {
    height: 100%;
  }
}
.chat-text-input::placeholder {
  color: color-mix(in srgb, var(--lx-text-primary) 45%, transparent);
}

/* 输入区浮层弹出仅做位移动效：不做 opacity 从 0 淡入，避免浮层展开与加载瞬间底色透出背后正文。 */
@keyframes prompt-bar-pop {
  from {
    transform: translateY(4px) scale(0.98);
  }
}
@keyframes prompt-bar-eq {
  0%,
  100% {
    transform: scaleY(0.35);
  }
  50% {
    transform: scaleY(1);
  }
}
</style>
