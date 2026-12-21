import type {Component} from 'vue';
import type {
    CommandActionContext,
    EventListener,
    ExtEventName,
    SlashCommandInput,
    SlotContribution,
    SlotName,
    ThemeDefinition,
    ThemeSnapshot,
    ThemeTokenOverrides,
} from '../extensions';
import type {TerminalMenuCommand, TextEditCommand} from '../utils/contextMenu';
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
  /**
   * 快捷指令菜单里的图标：若干段 `path d`（1024 视框），宿主按 currentColor 填充。
   *
   * <p>只收形状数据，不收整段 SVG：宿主菜单会用 `v-html` 之外的方式渲染，
   * 才不用信任插件给的标记。省略时菜单只显示文字。</p>
   */
  readonly icon?: readonly string[];
  readonly run: (ctx: SlashCommandContext) => void | Promise<void>;
}

/** 快捷键范围：`global` 走窗口级分发，`input` 只在输入框内判定。 */
export type PluginShortcutScope = 'global' | 'input';

/**
 * 插件声明的快捷键动作。
 *
 * <p>声明即进入宿主的动作注册表：设置页会自动列出、参与冲突检测、跟着绑定表分发 ——
 * 插件拿到的不是一条"旁路监听"，而是和内置动作同等的动作位。</p>
 */
export interface ShortcutContribution {
  /** 插件内唯一的动作 id；落到绑定时会加 `plugin:<插件 id>:` 前缀。 */
  readonly id: string;
  /** 设置页展示名。 */
  readonly label: string;
  /** 默认组合键，写法与宿主一致（`Mod+Shift+K`）；非法会在声明期直接抛错。 */
  readonly keys: string;
  /** 缺省 `global`。 */
  readonly scope?: PluginShortcutScope;
  /** 应用失焦时也触发（仅 `global`，桌面端）；被别的应用占用时设置页会提示。 */
  readonly system?: boolean;
  readonly run: () => void;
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

/** 工作区写盘请求：只允许 `.lingxi/design/*.html`，白名单与原子写都在主进程。 */
export interface WorkspaceWriteRequest {
  /** 工作区所属会话；没有它主进程无法解析工作目录。 */
  readonly sessionId: string | number;
  readonly path: string;
  readonly content: string;
}

export interface WorkspaceWriteResult {
  readonly path: string;
  readonly size: number;
}

/** 文件监听句柄：`content` 是首读内容，`dispose` 释放 watcher（插件停用必须释放）。 */
export interface WorkspaceFileWatchResult {
  readonly content: string;
  readonly path: string;
  readonly dispose: Disposable;
}

/**
 * 工作区能力（仅受信 / 内置插件可用）。
 *
 * <p>设计原型这类功能要「画布保存到工作区 + Agent 改完自动刷新」，这两件事都得经主进程白名单；
 * 插件不许自己摸 `window.electronAPI`，否则契约外行为既无类型也无回收。</p>
 */
export interface PluginWorkspaceApi {
  readonly writeDesignDocument: (request: WorkspaceWriteRequest) => Promise<WorkspaceWriteResult>;
  /** 监听工作区文件：返回首读内容与释放句柄，文件被外部改动时回调新内容。 */
  readonly watchFile: (
    request: {readonly sessionId: string | number; readonly path: string},
    onChange: (content: string) => void,
  ) => Promise<WorkspaceFileWatchResult>;
}

/** 主进程 `design-mcp:request` 的下发形态。 */
export interface DesignCanvasRequest {
  readonly requestId: string;
  readonly action: string;
  readonly payload?: Record<string, unknown>;
}

export interface DesignCanvasResponse {
  readonly requestId: string;
  readonly ok: boolean;
  readonly data?: unknown;
  /** 分支错误码（如 `TARGET_NOT_FOUND`）：模型据此判断是「画布不可用」还是「目标不存在」。 */
  readonly code?: string;
  readonly error?: string;
}

/**
 * 设计画布 MCP 通道（仅受信 / 内置插件可用）。
 *
 * <p>主进程把 Agent 的 `design_get_state` / `design_resolve_comment` 广播给渲染层，
 * 画面板的插件必须自己能应答；以前这条通道是宿主画布直接抓 `window.electronAPI.designMcp`。</p>
 */
export interface PluginDesignCanvasApi {
  readonly onRequest: (handler: (request: DesignCanvasRequest) => void) => Disposable;
  readonly respond: (response: DesignCanvasResponse) => void;
}

/** 插件向 Agent 发布的工具；handler 在渲染层执行，返回值按 MCP content 输出（可带 images）。 */
export interface PluginMcpTool {
  readonly name: string;
  readonly description: string;
  /** JSON Schema（对象形态）；宿主原样发布给后端，参数合法性由模型侧与插件自己负责 */
  readonly inputSchema: Record<string, unknown>;
  readonly handler: (args: Record<string, unknown>) => Promise<unknown> | unknown;
}

/**
 * 插件 MCP 工具通道（需 manifest 声明 `mcp` 权限）。
 *
 * <p>宿主负责起回环 MCP 服务、把地址与令牌写进后端记录、插件停用时删记录；
 * 插件只声明工具与处理函数，不接触协议、端口与令牌。</p>
 */
export interface ScopedMcpApi {
  /** 发布一个工具；返回的 dispose 把它从工具表摘掉，摘到空时宿主关闭该插件的服务。 */
  publish: (tool: PluginMcpTool) => Disposable;
}

/** 按插件 id 隔离的键值存储，供插件在设置的动态 Tab 或激活期持久化自身配置。 */export interface PluginStorage {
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

/**
 * 插件 node 运行时（`utilityProcess`）。
 *
 * <p>声明 `runtime.node` 且有 `native` 权限的插件可以在自己的目录里起一个 node 进程：
 * 带原生依赖的能力（终端要 node-pty）在渲染进程里根本没有入口。**它不是沙箱** ——
 * 进程跑在本机用户权限下，能读写用户的文件；能拦的只有安装时的能力确认。</p>
 */
export interface PluginRuntimeStartResult {
  readonly status: string;
  readonly pid: number | null;
}

/** 子进程退出（含崩溃）：插件要据此把界面切成「已退出，可重启」，而不是继续假装在跑。 */
export interface PluginRuntimeExitInfo {
  readonly code: number;
  /** 还没起来就退了（入口缺失、原生依赖加载失败）。 */
  readonly starting: boolean;
  /** 退出前的 stderr 尾部，直接给用户看。 */
  readonly stderrTail: readonly string[];
}

export interface PluginRuntimeSnapshot {
  readonly status: 'running' | 'starting' | 'stopped' | 'crashed';
  readonly pid: number | null;
  readonly exitCode: number | null;
  readonly diagnostics: readonly string[];
}

export interface PluginRuntimeApi {
  /** 起进程（幂等）。未声明 `runtime.node`、缺 `native` 权限、已达进程数上限都会抛错。 */
  readonly start: () => Promise<PluginRuntimeStartResult>;
  /** 停进程；插件停用时宿主会自动调，插件自己不必再管。 */
  readonly stop: () => Promise<void>;
  /** 调子进程方法：`{t:'req', method, params}` → 等 `{t:'res'}`，默认 30 秒超时。 */
  readonly request: <T = unknown>(method: string, params?: unknown) => Promise<T>;
  /** 订阅插件自己推的事件（`postMessage({t:'evt', event, payload})`）；返回退订函数。 */
  readonly on: (event: string, listener: (payload: unknown) => void) => Disposable;
  readonly onExit: (listener: (info: PluginRuntimeExitInfo) => void) => Disposable;
  readonly status: () => Promise<PluginRuntimeSnapshot>;
}

export interface PluginWindowHandle {
  readonly id: string;
  readonly pluginId: string;
  readonly visible: boolean;
  show: () => Promise<boolean>;
  hide: () => Promise<boolean>;
  toggle: () => Promise<boolean>;
  sendCommand: (command: string, payload?: unknown) => Promise<void>;
}

/** 主窗口侧访问插件声明的悬浮窗口池（需声明 `window` 权限）。 */
export interface ScopedWindowsApi {
  open: (id: string) => Promise<PluginWindowHandle>;
  get: (id: string) => PluginWindowHandle | undefined;
  list: () => readonly PluginWindowHandle[];
  close: (id: string) => Promise<void>;
}

export interface PluginSystemApi {
  prefersReducedMotion: () => Promise<boolean>;
}

export interface MenuItemSpec {
  readonly id?: string;
  readonly label?: string;
  readonly type?: 'normal' | 'checkbox' | 'separator';
  readonly checked?: boolean;
  readonly enabled?: boolean;
  readonly payload?: unknown;
}

/** 窗口页内契约（由宿主桥接层注入）。 */
export interface PluginWindowApi {
  readonly id: string;
  readonly pluginId: string;
  show: () => Promise<boolean>;
  hide: () => Promise<boolean>;
  toggle: () => Promise<boolean>;
  isVisible: () => Promise<boolean>;
  setClickThrough: (ignore: boolean) => Promise<boolean>;
  setPosition: (x: number, y: number) => Promise<{ x: number; y: number; width: number; height: number }>;
  getBounds: () => Promise<{ x: number; y: number; width: number; height: number }>;
  beginDrag: () => Promise<boolean>;
  endDrag: () => Promise<{ x: number; y: number; width: number; height: number }>;
  animateTo: (
    target: { readonly x?: number; readonly y?: number },
    options?: { readonly durationMs?: number; readonly easing?: string },
  ) => Promise<void>;
  onCursor: (handler: (point: { x: number; y: number }) => void, options?: { readonly intervalMs?: number }) => Disposable;
  onCommand: (handler: (command: string, payload?: unknown) => void) => Disposable;
  onVisibilityChange: (handler: (visible: boolean) => void) => Disposable;
  openContextMenu: (items: readonly MenuItemSpec[]) => void;
  prefersReducedMotion: () => Promise<boolean>;
}

/** 窗口页入口 `activateWindow(ctx)` 收到的上下文。 */
export interface PluginWindowContext {
  readonly pluginId: string;
  readonly windowId: string;
  readonly rootElement: HTMLElement;
  readonly window: PluginWindowApi;
  readonly storage: PluginStorage;
  readonly system: PluginSystemApi;
  readonly styles: {
    add: (css: string, key?: string) => Disposable;
  };
}

/** 宿主统一右键菜单通道：插件复用的就是全站唯一的那份浮层（i18n、主题、键盘、top layer 全走宿主）。 */
export interface PluginContextMenuApi {
  /**
   * 在右键落点弹出文本编辑菜单（只显示此刻可用的命令）。
   *
   * <p>返回 true 时调用方需 `event.preventDefault()`，避免文档监听再弹一份；
   * 没传自定义动作的命令自动走宿主默认文本命令通路（如 `paste` 走主进程 `webContents.paste()`）。</p>
   */
  readonly openTextCommands: (
    event: MouseEvent,
    commands: readonly (TextEditCommand | TerminalMenuCommand)[],
    actions?: Partial<Record<TextEditCommand | TerminalMenuCommand, () => void | Promise<void>>>,
  ) => boolean;
}

export interface PluginContext {
  readonly pluginId: string;
  readonly storage: PluginStorage;
  /** 插件自己的 node 运行时；插件没声明 `runtime.node` 时调用即报错（不静默降级）。 */
  readonly runtime: PluginRuntimeApi;
  readonly slots: ScopedSlotsApi;
  readonly styles: ScopedStylesApi;
  readonly events: ScopedEventsApi;
  readonly commands: ScopedCommandsApi;
  readonly theme: ScopedThemeApi;
  readonly previewTabs: ScopedPreviewTabsApi;
  readonly contextMenu: PluginContextMenuApi;
  /** 悬浮窗口池（需声明 `window` 权限）；未声明时为 `undefined`。 */
  readonly windows?: ScopedWindowsApi;
  readonly system: PluginSystemApi;
  /** 工作区写盘与文件监听；只有受信（内置）插件拿得到，第三方插件为 `undefined`。 */
  readonly workspace?: PluginWorkspaceApi;
  /** 设计画布 MCP 应答通道；只有受信（内置）插件拿得到。 */
  readonly designCanvas?: PluginDesignCanvasApi;
  /** 向 Agent 发布工具的通道（需声明 `mcp` 权限）；未声明时为 `undefined`。 */
  readonly mcp?: ScopedMcpApi;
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
  /** 声明快捷键动作：进入宿主动作注册表，设置页可改键、参与冲突检测。 */
  registerShortcut: (contribution: ShortcutContribution) => Disposable;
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
  /** 安装来源类型：`zip` 安装的插件没有源目录，刷新按钮要禁用并说明只能重装。 */
  readonly sourceType?: 'dir' | 'zip' | '';
  /**
   * 受信插件（随包内置），才装配工作区写盘、文件监听与设计画布 MCP 通道。
   *
   * <p>由宿主登记方按来源给出，**不从 manifest 读**：manifest 是插件自己写的，
   * 让它自称受信等于把写盘权限广播给任何装进来的插件。</p>
   */
  readonly trusted?: boolean;
  /** 清单声明为内置的身份：默认启用，且天然受信（`trusted` 由它派生）。 */
  readonly builtin?: boolean;
  /** 插件目录在用户插件目录里，可以卸载；随应用预置的插件为 false（默认 true）。 */
  readonly removable?: boolean;
  /** 已确认权限清单：用于决定是否装配 `windows` 等受控能力。 */
  readonly permissions?: readonly string[];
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
  /** 安装来源类型：`dir` 可刷新快照，`zip` 只能重装。 */
  readonly sourceType?: 'dir' | 'zip' | '';
  /** 清单声明的内置身份：设置页按它分「内置插件」Tab。 */
  readonly builtin?: boolean;
  /** 可以卸载：随应用预置的插件为 false，即使它落在第三方栏也不给卸载按钮。 */
  readonly removable?: boolean;
  readonly commandCount: number;
  readonly rendererCount: number;
  readonly styleCount: number;
  readonly slotCount: number;
  readonly settingsTabCount: number;
  readonly shortcutCount: number;
}