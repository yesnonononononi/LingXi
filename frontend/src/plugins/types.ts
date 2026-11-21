import type {Component} from 'vue';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';
import type {ChatBackgroundSlots} from '../types/backgroundSlots';
import type {ChatInputSlotOverrides} from '../types/chatInputSlots';
import type {ChatMessageSlotOverrides} from '../types/chatMessageSlots';
import type {InteractionCardSlotOverrides} from '../types/interactionCardSlots';
import type {SidebarSlotOverrides} from '../types/sidebarSlots';
import type {TaskProgressSlotOverrides} from '../types/taskProgressSlots';

export type Disposable = () => void;

export interface PluginSlotsState {
  readonly background: ChatBackgroundSlots;
  readonly chatInput: ChatInputSlotOverrides;
  readonly chatMessage: ChatMessageSlotOverrides;
  readonly interactionCard: InteractionCardSlotOverrides;
  readonly sidebar: SidebarSlotOverrides;
  readonly taskProgress: TaskProgressSlotOverrides;
}

export type PluginSlotDomain = keyof PluginSlotsState;

export interface SlashCommandContext {
  readonly getText: () => string;
  readonly setText: (text: string) => void;
  readonly appendText: (text: string) => void;
  readonly focusInput: () => void;
}

export type InputKeydownHook = (event: KeyboardEvent, ctx: SlashCommandContext) => boolean | void;

export interface BeforeSendContext {
  readonly text: string;
  readonly setText: (next: string) => void;
  readonly cancel: () => void;
}

export type BeforeSendHook = (ctx: BeforeSendContext) => void;

export type GlobalShortcutHook = (event: KeyboardEvent) => boolean | void;

export interface TurnFinishedEvent {
  readonly sessionId: string | number | null | undefined;
}

export type TurnFinishedHook = (event: TurnFinishedEvent) => void;

export interface SessionChangeEvent {
  readonly sessionId: string | number | null | undefined;
  readonly previousSessionId: string | number | null | undefined;
}

export type SessionChangeHook = (event: SessionChangeEvent) => void;

export interface SlashCommandContribution {
  readonly id: string;
  readonly name: string;
  readonly desc: string;
  readonly run: (ctx: SlashCommandContext) => void | Promise<void>;
}

export interface ProcessRendererContribution {
  readonly id: string;
  /** 优先级越高越先匹配；默认 100，高于内置 PROCESS_RENDERERS 兜底链。 */
  readonly priority?: number;
  readonly match: (item: ImageProcessItem, ctx: RendererContext) => boolean;
  readonly component: Component;
}

export interface PluginStyleOptions {
  readonly doc?: Document;
  readonly attrName?: string;
  readonly attrValue?: string;
}

export interface PluginContext {
  readonly pluginId: string;
  registerCommand: (cmd: SlashCommandContribution) => Disposable;
  registerProcessRenderer: (spec: ProcessRendererContribution) => Disposable;
  registerStyle: (id: string, cssText: string, options?: PluginStyleOptions) => Disposable;
  registerSlot: <K extends PluginSlotDomain>(
    domain: K,
    overrides: Partial<PluginSlotsState[K]>,
    priority?: number,
  ) => Disposable;
  registerInputKeydown: (handler: InputKeydownHook) => Disposable;
  onBeforeSend: (handler: BeforeSendHook) => Disposable;
  registerGlobalShortcut: (handler: GlobalShortcutHook) => Disposable;
  onTurnFinished: (handler: TurnFinishedHook) => Disposable;
  onSessionChange: (handler: SessionChangeHook) => Disposable;
  onDispose: (fn: Disposable) => void;
}

export interface LingXiPlugin {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  /** 同互斥组内同时只允许一个插件处于激活态（如外观主题、输入舱）。 */
  readonly exclusiveGroup?: string;
  activate: (ctx: PluginContext) => void | Promise<void>;
}

export interface RegisteredPluginInfo {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  readonly exclusiveGroup?: string;
  readonly active: boolean;
  readonly error?: string;
  readonly commandCount: number;
  readonly rendererCount: number;
  readonly styleCount: number;
  readonly slotCount: number;
}
