import type {Component} from 'vue';
import type {
  CommandActionContext,
  ExtEventName,
  EventListener,
  SlashCommandInput,
  SlotContribution,
  SlotName,
  ThemeDefinition,
  ThemeSnapshot,
  ThemeTokenOverrides,
} from '../extensions';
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

/** 插件往设置页追加的 Tab：插件停用时随上下文一起撤销。 */
export interface SettingsTabContribution {
  readonly id: string;
  readonly title: string;
  readonly component: Component;
  /** 导航图标的 SVG path（24x24 视窗，描边绘制），缺省用插件图标。 */
  readonly iconPath?: string;
  /** 越小越靠前；缺省按注册顺序排在内置 Tab 之后。 */
  readonly order?: number;
}

/** 已注册设置 Tab 的视图：key 带插件 id 前缀，避免不同插件的 Tab id 撞车。 */
export interface RegisteredSettingsTab extends SettingsTabContribution {
  readonly key: string;
  readonly pluginId: string;
}

/** 插件往右侧预览面板开的一个标签：宿主只负责标签条与激活，内容由插件自己往 `preview.panel.content` 抢。 */
export interface PluginPreviewTabSpec {
  /** 插件内唯一：同一个 id 重复 `open` 等于就地更新并重新激活。 */
  readonly id: string;
  readonly title: string;
  /** 24x24 视窗的 SVG path（描边绘制），省略时用通用图标。 */
  readonly iconPath?: string;
  /** 传给渲染器的业务数据，渲染器从 `owner.tab.data` 取。 */
  readonly data?: unknown;
  /**
   * 要顶掉的标签键（如 `new:<id>`）：像宿主的「设计原型」卡片那样替换新标签页，
   * 而不是并排多开一个。键从 `preview.panel.content` 的 `owner.tabs` 里取。
   */
  readonly replaceKey?: string;
}

/** 标签就地更新：不动位置，也不重新激活。 */
export interface PluginPreviewTabPatch {
  readonly title?: string;
  readonly iconPath?: string;
  readonly data?: unknown;
}

export interface ScopedPreviewTabsApi {
  /** 打开并激活，返回标签条里的全局键（可直接交给面板动作切回来）。 */
  open: (spec: PluginPreviewTabSpec) => string;
  update: (id: string, patch: PluginPreviewTabPatch) => void;
  close: (id: string) => void;
  closeAll: () => void;
}

/** 按插件 id 隔离的键值存储，供插件在设置的动态 Tab 或激活期持久化自身配置。 */
export interface PluginStorage {
  get: <T>(key: string, fallback: T) => T;
  set: (key: string, value: unknown) => void;
  remove: (key: string) => void;
}

export interface ScopedSlotsApi {
  contribute: <K extends SlotName>(name: K, item: SlotContribution<K>) => Disposable;
  inject: <K extends SlotName>(name: K, apply: () => void | Disposable) => Disposable;
}

export interface ScopedEventsApi {
  on: <E extends ExtEventName>(
    event: E,
    listener: EventListener<E>,
    options?: { readonly prepend?: boolean },
  ) => Disposable;
}

export interface ScopedCommandsApi {
  register: <Ctx = CommandActionContext>(cmd: SlashCommandInput<Ctx>) => Disposable;
}

export interface ScopedThemeApi {
  getSnapshot: () => ThemeSnapshot;
  register: (def: ThemeDefinition) => Disposable;
  selectTheme: (themeId: string | null) => void;
  overrideTokens: (tokens: ThemeTokenOverrides, layerKey?: string) => Disposable;
  subscribe: (listener: (snapshot: ThemeSnapshot) => void) => Disposable;
  /** 宿主令牌表的 CSS 原文（`tokens.css`）：插件要「把项目设计令牌注入自己的产物」时用。 */
  getTokensCss: () => string;
}

export interface PluginStyleOptions {
  /** 同一插件内的样式节点标识；省略时用 default。同 key 重复注入先摘旧节点。 */
  readonly key?: string;
  /** 手写单文件插件用：每条规则必须带 [data-lx-region] / [data-slot] 锚点，否则抛错。 */
  readonly scoped?: boolean;
}

export interface ScopedStylesApi {
  add: (css: string, options?: PluginStyleOptions) => Disposable;
}

export interface PluginContext {
  readonly pluginId: string;
  readonly storage: PluginStorage;
  readonly slots: ScopedSlotsApi;
  readonly styles: ScopedStylesApi;
  readonly events: ScopedEventsApi;
  readonly commands: ScopedCommandsApi;
  readonly theme: ScopedThemeApi;
  readonly previewTabs: ScopedPreviewTabsApi;
  registerCommand: (cmd: SlashCommandContribution) => Disposable;
  registerProcessRenderer: (spec: ProcessRendererContribution) => Disposable;
  registerSlot: <K extends PluginSlotDomain>(
    domain: K,
    overrides: Partial<PluginSlotsState[K]>,
    priority?: number,
  ) => Disposable;
  registerSettingsTab: (tab: SettingsTabContribution) => Disposable;
  registerInputKeydown: (handler: InputKeydownHook) => Disposable;
  onBeforeSend: (handler: BeforeSendHook) => Disposable;
  registerGlobalShortcut: (handler: GlobalShortcutHook) => Disposable;
  onTurnFinished: (handler: TurnFinishedHook) => Disposable;
  onSessionChange: (handler: SessionChangeHook) => Disposable;
  /** 读取插件目录内的资源（字体、图片），返回 data URL；内置插件没有目录，调用即报错。 */
  resolveAsset: (relativePath: string) => Promise<string>;
  onDispose: (fn: Disposable) => void;
}

export interface LingXiPlugin {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  readonly author?: string;
  activate: (ctx: PluginContext) => void | Disposable | Promise<void | Disposable>;
}

export interface RegisterPluginOptions {
  /** 是否在无用户启停记忆时立即启用；默认 false（等待用户在插件管理页手动应用）。 */
  readonly autoActivate?: boolean;
  readonly resolveAsset?: (relativePath: string) => Promise<string>;
  /** 安装来源目录（只有从目录安装的插件才有）；管理页用它判断「刷新快照」可不可点。 */
  readonly sourceDir?: string;
}

export interface RegisteredPluginInfo {
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly description?: string;
  readonly author?: string;
  readonly active: boolean;
  readonly error?: string;
  readonly sourceDir?: string;
  readonly commandCount: number;
  readonly rendererCount: number;
  readonly styleCount: number;
  readonly slotCount: number;
  readonly settingsTabCount: number;
}