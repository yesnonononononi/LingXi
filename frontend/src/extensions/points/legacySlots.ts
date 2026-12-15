import type {ChatBackgroundSlots} from '../../types/backgroundSlots';
import type {
    ChatInputContextUsageSlotProps,
    ChatInputModelSelectorSlotProps,
    ChatInputSendButtonSlotProps,
    ChatInputSlotOverrides,
} from '../../types/chatInputSlots';
import type {
    ChatMessageActionsSlotProps,
    ChatMessageBodySlotProps,
    ChatMessageItemSlotProps,
    ChatMessageSlotOverrides,
    ChatMessageUserBodySlotProps,
    ProcessThoughtSlotProps,
    ProcessToolSlotProps,
} from '../../types/chatMessageSlots';
import type {
    ChoiceGroupSlotProps,
    InteractionCardSlotOverrides,
    InteractionCardSlotProps,
} from '../../types/interactionCardSlots';
import type {SidebarFooterSlotProps, SidebarSlotOverrides, SidebarTreeSlotProps,} from '../../types/sidebarSlots';
import type {
    BackgroundPanelSlotProps,
    ChecklistPanelSlotProps,
    PendingQueuePanelSlotProps,
    TaskProgressSlotOverrides,
    TeamCollabPanelSlotProps,
    WorkflowRunPanelSlotProps,
} from '../../types/taskProgressSlots';
import type {ImageProcessItem} from '../../utils/readImageTools';
import type {RendererContext} from '../../components/chat/process/processRenderers';
import type {BeforeSendContext, SessionChangeEvent, SlashCommandContext, TurnFinishedEvent,} from '../../plugins/types';
import type {SlotName} from '../slots/contract';

/**
 * 业务组件槽位、设置页、过程渲染器与 5 个事件通道的声明合并。
 * 各业务域组件的 props 契约原样复用自 `types/*Slots.ts`。
 */
declare module '../slots/contract' {
  interface SlotMap {
    'app.background.surface': {readonly kind: 'single'; readonly owner: Record<string, never>};
    'app.background.media': {readonly kind: 'single'; readonly owner: Record<string, never>};

    'conversation.input.contextUsage': {readonly kind: 'single'; readonly owner: ChatInputContextUsageSlotProps};
    'conversation.input.modelSelector': {readonly kind: 'single'; readonly owner: ChatInputModelSelectorSlotProps};
    'conversation.input.sendButton': {readonly kind: 'single'; readonly owner: ChatInputSendButtonSlotProps};

    'conversation.message.body': {readonly kind: 'single'; readonly owner: ChatMessageBodySlotProps};
    'conversation.message.actions': {readonly kind: 'single'; readonly owner: ChatMessageActionsSlotProps};
    'conversation.message.userBody': {readonly kind: 'single'; readonly owner: ChatMessageUserBodySlotProps};
    'conversation.message.item': {readonly kind: 'single'; readonly owner: ChatMessageItemSlotProps};
    'conversation.process.thought': {readonly kind: 'single'; readonly owner: ProcessThoughtSlotProps};
    'conversation.process.tool': {readonly kind: 'single'; readonly owner: ProcessToolSlotProps};

    'interaction.approvalCard': {readonly kind: 'single'; readonly owner: InteractionCardSlotProps};
    'interaction.planCard': {readonly kind: 'single'; readonly owner: InteractionCardSlotProps};
    'interaction.choiceGroup': {readonly kind: 'single'; readonly owner: ChoiceGroupSlotProps};

    'sidebar.workspaceTree': {readonly kind: 'single'; readonly owner: SidebarTreeSlotProps};
    'sidebar.footer': {readonly kind: 'single'; readonly owner: SidebarFooterSlotProps};

    'taskProgress.backgroundPanel': {readonly kind: 'single'; readonly owner: BackgroundPanelSlotProps};
    'taskProgress.checklistPanel': {readonly kind: 'single'; readonly owner: ChecklistPanelSlotProps};
    'taskProgress.teamCollabPanel': {readonly kind: 'single'; readonly owner: TeamCollabPanelSlotProps};
    'taskProgress.pendingQueuePanel': {readonly kind: 'single'; readonly owner: PendingQueuePanelSlotProps};
    'taskProgress.workflowRunPanel': {readonly kind: 'single'; readonly owner: WorkflowRunPanelSlotProps};

    'conversation.chat.node': {
      readonly kind: 'chain';
      readonly owner: {readonly item: ImageProcessItem; readonly ctx: RendererContext};
      readonly matched: ImageProcessItem;
    };
  }
}

declare module '../events/defineEvent' {
  interface ExtEvents {
    'composer/keydown': {
      readonly kind: 'bail';
      readonly payload: {readonly event: KeyboardEvent; readonly ctx: SlashCommandContext};
    };
    'app/shortcut': {readonly kind: 'bail'; readonly payload: KeyboardEvent};
    'composer/before-send': {
      readonly kind: 'waterfall';
      readonly payload: BeforeSendContext;
      readonly result: void;
    };
    'turn/finished': {readonly kind: 'emit'; readonly payload: TurnFinishedEvent};
    'session/changed': {readonly kind: 'emit'; readonly payload: SessionChangeEvent};
  }
}

export interface LegacySlotMapping {
  readonly domain:
    | 'background'
    | 'chatInput'
    | 'chatMessage'
    | 'interactionCard'
    | 'sidebar'
    | 'taskProgress';
  readonly field: string;
  readonly slot: SlotName;
}

/** 旧 6 域 `registerSlot` 字段到新 19 个 `SlotName` 的精确映射表。 */
export const LEGACY_SLOT_MAPPINGS: readonly LegacySlotMapping[] = [
  {domain: 'background', field: 'surface' satisfies keyof ChatBackgroundSlots, slot: 'app.background.surface'},

  {domain: 'chatInput', field: 'contextUsage' satisfies keyof ChatInputSlotOverrides, slot: 'conversation.input.contextUsage'},
  {domain: 'chatInput', field: 'modelSelector' satisfies keyof ChatInputSlotOverrides, slot: 'conversation.input.modelSelector'},
  {domain: 'chatInput', field: 'sendButton' satisfies keyof ChatInputSlotOverrides, slot: 'conversation.input.sendButton'},

  {domain: 'chatMessage', field: 'body' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.message.body'},
  {domain: 'chatMessage', field: 'actions' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.message.actions'},
  {domain: 'chatMessage', field: 'userBody' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.message.userBody'},
  {domain: 'chatMessage', field: 'messageItem' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.message.item'},
  {domain: 'chatMessage', field: 'processThought' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.process.thought'},
  {domain: 'chatMessage', field: 'processTool' satisfies keyof ChatMessageSlotOverrides, slot: 'conversation.process.tool'},

  {domain: 'interactionCard', field: 'approvalCard' satisfies keyof InteractionCardSlotOverrides, slot: 'interaction.approvalCard'},
  {domain: 'interactionCard', field: 'planCard' satisfies keyof InteractionCardSlotOverrides, slot: 'interaction.planCard'},
  {domain: 'interactionCard', field: 'choiceGroup' satisfies keyof InteractionCardSlotOverrides, slot: 'interaction.choiceGroup'},

  {domain: 'sidebar', field: 'workspaceTree' satisfies keyof SidebarSlotOverrides, slot: 'sidebar.workspaceTree'},
  {domain: 'sidebar', field: 'sidebarFooter' satisfies keyof SidebarSlotOverrides, slot: 'sidebar.footer'},

  {domain: 'taskProgress', field: 'backgroundPanel' satisfies keyof TaskProgressSlotOverrides, slot: 'taskProgress.backgroundPanel'},
  {domain: 'taskProgress', field: 'checklistPanel' satisfies keyof TaskProgressSlotOverrides, slot: 'taskProgress.checklistPanel'},
  {domain: 'taskProgress', field: 'teamCollabPanel' satisfies keyof TaskProgressSlotOverrides, slot: 'taskProgress.teamCollabPanel'},
  {domain: 'taskProgress', field: 'pendingQueuePanel' satisfies keyof TaskProgressSlotOverrides, slot: 'taskProgress.pendingQueuePanel'},
  {domain: 'taskProgress', field: 'workflowRunPanel' satisfies keyof TaskProgressSlotOverrides, slot: 'taskProgress.workflowRunPanel'},
];

export function resolveLegacySlotName(domain: string, field: string): SlotName | undefined {
  return LEGACY_SLOT_MAPPINGS.find(item => item.domain === domain && item.field === field)?.slot;
}
