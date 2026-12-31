/**
 * 跨平台环境与系统能力抽象层。
 *
 * 在桌面客户端 (Tauri) 下调用操作系统原生能力 (系统文件夹选择、原生横幅通知、托盘交互等)，
 * 在 Web 浏览器环境下自动优雅降级。
 */

import type {
  CodeDefinitionRequest,
  CodeDefinitionResult,
  FilePreviewIpcRequest,
  FilePreviewPayload,
  MentionFileReadRequest,
  NativeFileResult,
  RevealFileRequest,
  SessionAttachmentOpenRequest,
  SessionAttachmentOpenResult,
  WorkspaceAttachmentReadResult,
  WorkspaceDirListing,
  WorkspaceDirRequest,
  WorkspaceImageReadResult,
  WorkspaceSearchRequest,
  WorkspaceSearchResult
} from '../types/filePreview';
import type {BrowserDataInfo, BrowserSettings} from '../types/browserSettings';
import type {DesktopImageAPI} from '../types/imageActions';
import type {
  ProjectPageAgentHudRequest,
  ProjectPageState,
  ProjectPageIpcResult,
  ProjectPageCommandRequest,
  ProjectPageLayoutRequest,
  ProjectPageMenuLabels,
  ShowWithAgentPayload,
} from '../types/projectPagePreview';
import type {FileDropEvent, NotifyKind} from '../types/shellApi';
import type {UpdateActionResult, UpdateLookupResult, UpdateStatePayload} from '../types/update';
import type {TextEditCommand} from './contextMenu';
import {readImageBlob, suggestImageFileName, toPngBytes} from './imageTransfer';

export type {FileDropEvent, NotifyKind};

/** 一条任务通知的请求体。 */
export interface NotifyRequest {
  title: string;
  body: string;
  /** 归属会话；用户点通知时据此跳转。 */
  sessionId?: string | number | null;
  kind?: NotifyKind;
  /** 停留时长（毫秒）；不传由主进程取默认值。 */
  duration?: number;
  /** 主应用当前主题，通知卡片据此配色（不传则通知窗口自行回退）。 */
  theme?: 'dark' | 'light';
  /** 提示音 id；不传则该条通知不出声（静音由调用方决定，主进程不做默认填充）。 */
  sound?: string;
}

/** 用户点击通知后主进程回传的信息。 */
export interface NotifyActivation {
  sessionId: string | null;
  kind: string | null;
}

/** 主页背景选图结果（主进程已完成大小/类型/解码校验；取消时 canceled=true）。 */
export interface BackgroundPickResult {
  readonly ok: boolean;
  readonly canceled?: boolean;
  /** 本机文件名（**不是路径**）：渲染层只保管它，用来重启后回读。 */
  readonly fileName?: string;
  readonly dataUrl?: string;
  readonly width?: number;
  readonly height?: number;
  readonly error?: string;
}

/** 主页背景读图结果。 */
export interface BackgroundLoadResult {
  readonly ok: boolean;
  readonly fileName?: string;
  readonly dataUrl?: string;
  readonly error?: string;
}

/** 主页背景清除结果。 */
export interface BackgroundClearResult {
  readonly ok: boolean;
  /** 实际删除的文件数。 */
  readonly removed?: number;
  readonly error?: string;
}

/**
 * 主页背景 IPC（桌面端可用，Web 端为 undefined）。
 *
 * <p>⚠️ 三个方法都只接受/返回**文件名与 data URL**，没有任何传路径的入口 ——
 * 目录穿越在主进程侧就会被文件名白名单拒绝。</p>
 */
export interface DesktopBackgroundAPI {
  pick: () => Promise<BackgroundPickResult>;
  load: (fileName: string) => Promise<BackgroundLoadResult>;
  clear: () => Promise<BackgroundClearResult>;
}

/** 网页视图仅在主进程创建，远程页面不持有此通道。 */
export interface DesktopProjectPageAPI {
  command: (request: ProjectPageCommandRequest) => Promise<ProjectPageIpcResult<ProjectPageState>>;
  layout: (request: ProjectPageLayoutRequest) => Promise<ProjectPageIpcResult<{applied: boolean}>>;
  /** 原生右键菜单文案（按当前语言推送）。旧客户端没有此方法，调用方需判空。 */
  setLabels?: (labels: ProjectPageMenuLabels) => Promise<ProjectPageIpcResult<{applied: boolean}>>;
  /** 推送内置浏览器虚拟鼠标与流式动作气泡（150ms 节流，无网页标签时静默）。 */
  updateAgentHud?: (request: ProjectPageAgentHudRequest) => Promise<ProjectPageIpcResult<{applied: boolean}>>;
  /** 同步内嵌浏览器 UA 清洗开关（WebView2 宿主层即时生效）。 */
  setUaSanitization?: (enabled: boolean) => Promise<boolean>;
  onEvent: (callback: (event: ProjectPageState) => void) => () => void;
  onShowWithAgent?: (callback: (payload: ShowWithAgentPayload) => void) => () => void;
  onEnsureOpen?: (callback: () => void) => () => void;
}

export interface BrowserMcpServerStatus {
  running: boolean;
  port: number;
  url: string;
  token: string;
}

export interface DesktopBrowserMcpAPI {
  getStatus: () => Promise<ProjectPageIpcResult<BrowserMcpServerStatus>>;
  start: () => Promise<ProjectPageIpcResult<BrowserMcpServerStatus>>;
  stop: () => Promise<ProjectPageIpcResult<BrowserMcpServerStatus>>;
}

export interface DesktopBrowserSettingsAPI {
  sync: (settings: BrowserSettings) => Promise<ProjectPageIpcResult<BrowserSettings>>;
  getDataInfo: () => Promise<ProjectPageIpcResult<BrowserDataInfo>>;
  clearData: () => Promise<ProjectPageIpcResult<{dataDir: string; dataSizeBytes: number}>>;
  openDataDir: () => Promise<ProjectPageIpcResult<boolean>>;
}

/**
 * 桌面宿主行为偏好（对应后端 settings.json 的 desktop 节点）。
 *
 * <p>它只描述本机宿主的行为，没有跨设备语义：默认值与后端归一保持一致
 * （防休眠关、关闭时隐藏到托盘开）。</p>
 */
export interface DesktopBehavior {
  /** 应用运行期间是否阻止系统进入睡眠与息屏。 */
  keepAwake: boolean;
  /** 关闭主窗口时是否隐藏到托盘；关闭则点关闭按钮直接退出应用。 */
  hideOnClose: boolean;
}

/** 桌面宿主行为同步通道（Web 端为 undefined）。 */
export interface DesktopBehaviorAPI {
  sync: (behavior: DesktopBehavior) => Promise<DesktopBehavior>;
}

/** 插件工具的线上形态：只有描述信息，处理函数留在渲染层。 */
export interface DesktopPluginMcpToolDefinition {
  name: string;
  description: string;
  inputSchema: Record<string, unknown>;
}

/** 插件网关端点：服务地址随工具集变化重发，serverName 由主进程统一命名（后端服务名上限 64）。 */
export interface DesktopPluginMcpEndpoint extends BrowserMcpServerStatus {
  serverName: string;
}

/**
 * 插件 MCP 网关通道（宿主服务使用，插件代码拿不到）。
 *
 * <p>插件只声明工具；起服务、写后端记录、清记录都由宿主完成，工具执行再回到渲染层。
 * 空工具表也走 `sync`：主进程据此关闭该插件的服务并回报记录名，避免两个入口维护同一状态。</p>
 */
export interface DesktopPluginMcpAPI {
  sync: (pluginId: string, tools: readonly DesktopPluginMcpToolDefinition[]) => Promise<ProjectPageIpcResult<DesktopPluginMcpEndpoint>>;
  onRequest: (callback: (payload: { requestId: string; pluginId: string; name: string; args: Record<string, unknown> }) => void) => () => void;
  respond: (payload: { requestId: string; ok: boolean; result?: unknown; error?: string }) => void;
}

/** 系统级快捷键条目：id 是动作 id，accelerator 是桌面宿主词表的组合键。 */
export interface SystemShortcutRegistration {
  readonly id: string;
  readonly accelerator: string;
}

/**
 * 系统级快捷键通道。
 *
 * <p>整表覆盖式同步：主进程先注销自己登记过的热键再按这张表重注册，
 * 所以改键、停插件、卸载都不需要单独的注销接口。`failed` 里是被其它应用占用注册失败的动作。</p>
 */
export interface DesktopShortcutsAPI {
  syncSystem: (entries: SystemShortcutRegistration[]) => Promise<{ok: boolean; failed?: string[]}>;
  /** 订阅热键触发；返回取消订阅函数。 */
  onTriggered: (callback: (actionId: string) => void) => () => void;
}

/**
 * 主进程记着的一台后端（相当于 ssh config 里的一段 Host）。
 *
 * <p>按 instanceId 索引而不是按地址：地址会变，一变按地址存的凭证就全失联。
 * fingerprint 是后端签署密钥指纹，相当于 known_hosts 里的那一行。</p>
 */
export interface RemoteBackendEntry {
  baseUrl: string;
  alias: string;
  instanceId: string;
  fingerprint: string;
  deviceId: string;
  deviceName: string;
  /** DESKTOP / MOBILE */
  kind: string;
  deviceFingerprint?: string;
  addedAt?: string;
  /** 此刻手上是否有可用凭证。 */
  hasToken?: boolean;
  /** 经 SSH 隧道接入时的主机目标（config 别名或 [user@]host[:port]），由主进程作为唯一真源保存。 */
  sshTarget?: string;
  /** 可选自定义 ssh config 路径。 */
  sshConfigPath?: string;
  /** 远端安装根下的实例名（默认 default）。 */
  sshProfile?: string;
}

/** 用一次性接入码接入一台后端的请求。 */
export interface RemoteBootstrapRequest {
  baseUrl: string;
  code: string;
  /** 上报给后端的设备展示名；缺省由宿主取本机主机名 */
  deviceName?: string;
  /** 本机后端列表里的显示名，不上报后端 */
  alias?: string;
  /** DESKTOP / MOBILE，缺省 DESKTOP */
  kind?: string;
  sshTarget?: string;
  sshConfigPath?: string;
  sshProfile?: string;
}

/**
 * 一次重新握手的结论。
 *
 * <p>失败时 {@code code} 是机器可读原因（{@code IDENTITY_CHANGED} / {@code NOT_PAIRED} /
 * {@code BACKEND_UNREACHABLE} …），渲染层据此给出可执行的提示，而不是笼统的 401。</p>
 */
export interface RemoteAuthRenewal {
  token: string | null;
  failure: { code: string; message: string } | null;
}

/**
 * 宿主托管后端的启动归因。
 *
 * <p>就绪判据是 {@code GET /startup/ready}；这份状态只回答「为什么还没就绪」，
 * 不参与「能不能开始发请求」的判定。</p>
 */
export interface BackendBootReport {
  phase: 'unmanaged' | 'starting' | 'ready' | 'failed';
  /** 失败归因机器码：portBusy / artifactMissing / spawnFailed / exited / timeout。 */
  reason?: string;
}

/** 桌面端后端启动通道（Web 端为 undefined）。 */
export interface DesktopBackendBootAPI {
  report: () => Promise<BackendBootReport>;
  /** 只从失败态重来一轮；返回宿主是否真的重新拉起。 */
  retry: () => Promise<boolean>;
  openLogDir: () => Promise<{ok: boolean; error?: string}>;
}

export interface DesktopAPI {
  /** 当前档位的默认后端 origin（安装版 8088 / 开发版 8089），由宿主单点给出。 */
  defaultBackendOrigin?: string;
  /** 订阅宿主主窗口原生文件拖放事件（回传本机绝对路径）；Web 端为 undefined。 */
  onFileDrop?: (callback: (event: FileDropEvent) => void) => () => void;
  /** 可选本地文件对象到磁盘绝对路径的映射钩子。 */
  pathForFile?: (file: File) => string;
  /**
   * 远程接入凭证（Bearer token），按后端地址取。
   *
   * <p>与 {@link renewRemoteToken} 同一形态：取不到时把机器可读原因一并带回（未接入 / 后端不可达 /
   * 身份已变化），渲染层据此决定是重新接入还是等后端恢复。台账里记的缓存凭证只有在当前这个地址
   * 后面确实是那台后端时才会发出来。</p>
   */
  authToken?: (baseUrl: string) => Promise<RemoteAuthRenewal>;
  /** 强制重新握手换一张凭证；失败原因（NOT_PAIRED / IDENTITY_CHANGED 等）随结果回传。 */
  renewRemoteToken?: (baseUrl: string) => Promise<RemoteAuthRenewal>;
  /**
   * 认领地址：核对后端身份后刷新已知后端记录里那台的 baseUrl（地址未记录时才会问到后端）。
   *
   * <p>只做身份核对与刷地址，不取凭证、不握手；没命中记录或后端不可达返回 null。</p>
   */
  claimRemoteBackend?: (baseUrl: string) => Promise<RemoteBackendEntry | null>;
  /** 已知后端清单。 */
  listRemoteBackends?: () => Promise<RemoteBackendEntry[]>;
  /** 用一次性接入码接入一台后端。 */
  bootstrapRemote?: (request: RemoteBootstrapRequest) => Promise<RemoteBackendEntry>;
  /** 删掉一台后端的记录与凭证。 */
  removeRemoteBackend?: (instanceId: string) => Promise<number>;
  /**
   * 当前后端是否运行在本机。
   *
   * <p>判据是两端机器标识相等，不是地址回环 —— 隧道把远端后端映射到 localhost 时，
   * 回环判据会把客户端路径当后端路径用。</p>
   */
  isLocalBackend?: (baseUrl: string) => Promise<boolean>;
  previewFile?: (request: FilePreviewIpcRequest) => Promise<NativeFileResult<FilePreviewPayload>>;
  openFile?: (request: FilePreviewIpcRequest) => Promise<NativeFileResult<void>>;
  revealFile?: (request: RevealFileRequest) => Promise<NativeFileResult<void>>;
  unwatchFile?: (watchId: string) => Promise<NativeFileResult<void>>;
  /** 工作区目录树：列一个目录的直接子项；只接受工作区内相对路径。 */
  listPreviewDir?: (request: WorkspaceDirRequest) => Promise<NativeFileResult<WorkspaceDirListing>>;
  /** 工作区目录树筛选：按文件名递归搜索工作区。 */
  searchPreviewFiles?: (request: WorkspaceSearchRequest) => Promise<NativeFileResult<WorkspaceSearchResult>>;
  /** L1 按需代码定义解析（Ctrl+B / Ctrl+Click 跳转）。 */
  resolveCodeDefinitions?: (request: CodeDefinitionRequest) => Promise<NativeFileResult<CodeDefinitionResult>>;
  /** @ 引用读取工作区文档/文本附件字节，交由后端上传与解析。 */
  readWorkspaceAttachment?: (request: MentionFileReadRequest) => Promise<NativeFileResult<WorkspaceAttachmentReadResult>>;
  /** @ 引用读取工作区图片字节。 */
  readWorkspaceImage?: (request: MentionFileReadRequest) => Promise<NativeFileResult<WorkspaceImageReadResult>>;
  /** 拉取会话文件附件并用系统默认程序打开（非安全扩展名降级到文件管理器定位）。 */
  openSessionAttachment?: (request: SessionAttachmentOpenRequest) => Promise<NativeFileResult<SessionAttachmentOpenResult>>;
  /** 只把会话文件附件落到本机临时目录并返回绝对路径，不调起任何系统程序。 */
  materializeSessionAttachment?: (request: SessionAttachmentOpenRequest) => Promise<NativeFileResult<{ path: string }>>;
  onFileChanged?: (callback: (change: { watchId: string }) => void) => () => void;
  selectDirectory: () => Promise<string | null>;
  selectFile?: () => Promise<string | null>;
  /** 在文件管理器中打开用户级记忆目录（`~/.lingxi/memory`）；路径由主进程自己拼。Web 端为 undefined。 */
  openMemoryDir?: () => Promise<{ ok: boolean; error?: string }>;
  /** 重启应用（仅桌面端；主进程会先停后端再重启）。Web 端为 undefined。 */
  relaunchApp?: () => Promise<boolean>;
  /** 退出应用（仅桌面端；主进程走 before-quit / will-quit 的统一收尾）。Web 端为 undefined。 */
  quitApp?: () => Promise<boolean>;
  /** 重载主窗口页面（仅桌面端；经宿主命令执行页面重载）。Web 端为 undefined。 */
  reloadPage?: () => Promise<boolean>;
  /** 发送任务通知（自绘云母卡片，系统不支持时退回原生横幅） */
  notify: (options: NotifyRequest) => Promise<boolean>;
  /** 订阅「用户点了通知」事件；返回取消订阅函数。Web 端为 undefined。 */
  onNotificationActivate?: (callback: (payload: NotifyActivation) => void) => () => void;

  platform: string;
  /**
   * 同步原生标题栏主题。
   *
   * <p>`'system'` 表示把原生主题交还给系统（跟随系统必须这么做，否则渲染层的
   * `prefers-color-scheme` 读回来的是我们自己写进去的值）。resolve 出主进程权威的系统明暗。</p>
   */
  setTitleBarTheme?: (value: boolean | 'system') => Promise<boolean | void>;
  /** 订阅系统明暗变化（主进程 `nativeTheme` 驱动）；返回取消订阅函数。Web 端为 undefined。 */
  onNativeThemeChange?: (callback: (isDark: boolean) => void) => () => void;
  customTitleBar?: boolean;
  /** 主页背景（选图 / 读图 / 清除）。Web 端为 undefined，调用方需判空。 */
  background?: DesktopBackgroundAPI;
  plugins?: DesktopPluginsAPI;
  hostFs?: DesktopHostFsAPI;
  /** 插件系统级快捷键通道（应用失焦也生效）。Web 端为 undefined，调用方需判空。 */
  shortcuts?: DesktopShortcutsAPI;
  /** 项目页面原生视图通道。Web 端为 undefined，调用方需判空。 */
  projectPage?: DesktopProjectPageAPI;
  /** 内置浏览器本地 MCP 服务通道。Web 端为 undefined，调用方需判空。 */
  browserMcp?: DesktopBrowserMcpAPI;
  /** 内置浏览器运行时配置同步与本地缓存管理通道。Web 端为 undefined，调用方需判空。 */
  browserSettings?: DesktopBrowserSettingsAPI;
  /** 桌面宿主行为（防休眠 / 关闭窗口时隐藏到托盘）同步通道。Web 端为 undefined，调用方需判空。 */
  desktopBehavior?: DesktopBehaviorAPI;
  /** 插件 MCP 网关通道。Web 端为 undefined，调用方需判空。 */
  pluginMcp?: DesktopPluginMcpAPI;
  /** 后端启动状态与失败归因（桌面端）。Web 端为 undefined，调用方需判空。 */
  backendBoot?: DesktopBackendBootAPI;
  /** 自动更新（桌面端打包态可用）。Web 端为 undefined，调用方需判空。 */
  updater?: DesktopUpdaterAPI;
  /**
   * 文本编辑命令（右键菜单的剪切/复制/粘贴/全选）。
   *
   * <p>为什么必须走主进程：渲染层的 `document.execCommand('paste')` 被 Chromium 禁用，
   * 只有宿主原生粘贴命令能把系统剪贴板内容落进焦点输入框（也才进撤销栈）。
   * 四条命令在主进程按白名单校验，渲染层给不了别的动作。</p>
   */
  edit?: (command: TextEditCommand) => Promise<boolean>;
  /**
   * 图片动作（右键菜单的复制图片）。Web 端为 undefined，调用方需判空。
   *
   * <p>字节由渲染层取好再交过来：图源可能是只有渲染进程能解析的 `blob:`。</p>
   */
  image?: DesktopImageAPI;
  /**
   * 把产物交给用户保存（主进程弹系统保存对话框并写盘）。Web 端为 undefined。
   *
   * <p>载荷只有字节、建议名与产物类别，没有任何路径入参：保存位置一律由用户在系统对话框里选。
   * 会话导出、配置包导出、图片另存共用这一条。</p>
   */
  saveArtifact?: (
    bytes: ArrayBuffer,
    suggestedName: string,
    kind: SaveArtifactKind,
  ) => Promise<UserFileSaveResult>;
}

/** 已安装插件的清单：只描述身份，插件改了哪些界面由插件自己决定。 */
export interface InstalledPluginManifest {
  readonly schemaVersion?: number;
  readonly id: string;
  readonly name: string;
  readonly version: string;
  readonly main: string | null;
  /** 清单声明的构建产物样式表（CSS Modules 打包结果）；手写单文件插件为 null。 */
  readonly styles?: string | null;
  readonly hostApiVersion: string;
  readonly description: string;
  readonly author: string;
  readonly publisher?: string;
  /** 清单声明为随应用分发的内置插件：默认启用、继承受信能力（写盘 / 监听 / 画布 MCP）。 */
  readonly builtin?: boolean;
  /** 插件目录在用户插件目录里，可以卸载；随应用预置的插件为 false。 */
  readonly removable?: boolean;
  readonly contributes?: {
    readonly themes?: ReadonlyArray<{
      readonly id: string;
      readonly label: string;
      readonly variants?: {
        readonly light?: Readonly<Record<string, string>>;
        readonly dark?: Readonly<Record<string, string>>;
      };
    }>;
    readonly commands?: ReadonlyArray<{
      readonly id: string;
      readonly name: string;
      readonly desc?: string;
      readonly insertText?: string;
    }>;
    readonly canvasImage?: ReadonlyArray<{
      readonly id: string;
      readonly label: string;
      readonly source: string;
    }>;
    readonly windows?: ReadonlyArray<{
      readonly id: string;
      readonly title?: string;
      readonly entry: string;
      readonly defaultVisible?: boolean;
      readonly window?: {
        readonly width?: number;
        readonly height?: number;
        readonly transparent?: boolean;
        readonly frame?: boolean;
        readonly focusable?: boolean;
        readonly hasShadow?: boolean;
        readonly resizable?: boolean;
        readonly movable?: boolean;
        readonly skipTaskbar?: boolean;
        readonly alwaysOnTop?: boolean;
        readonly placement?: 'bottom-right' | 'bottom-left' | 'top-right' | 'top-left' | 'center';
        readonly clickThrough?: 'manual' | 'always' | 'never';
      };
    }>;
    readonly tray?: ReadonlyArray<{
      readonly id?: string;
      readonly label?: string;
      readonly type?: 'normal' | 'checkbox' | 'separator';
      readonly target?: string;
    }>;
    /**
     * 声明式快捷键：按键触发已声明的命令，插件不写一行 JS。
     *
     * <p>`command` 写 `contributes.commands[].id`；这条契约把"键"和"做什么"分开，
     * 同一份命令可以被菜单点、也可以被键按，不存在第二套执行逻辑。</p>
     */
    readonly keybindings?: ReadonlyArray<{
      readonly id: string;
      readonly label: string;
      readonly keys: string;
      readonly command: string;
      /** 应用失焦时也触发（桌面端）。 */
      readonly system?: boolean;
    }>;
  };
  readonly permissions?: readonly string[];
  /** 入口形态：`single`（单文件 ESM，历史形态）或 `package`（自带 deps 的包形态）。 */
  readonly module?: 'single' | 'package';
  /** 插件自带依赖：包名 → 版本声明。宿主不提供任何包，这份清单就是解析依据。 */
  readonly dependencies?: Readonly<Record<string, string>>;
  /** 安装来源类型：`dir`（从目录安装，可刷新）或 `zip`（安装包，只能重装）。 */
  readonly sourceType?: 'dir' | 'zip' | '';
  /**
   * 安装时记录的源目录（空串 = 没有来源，刷新快照无从谈起）。
   *
   * <p>它是**安装元数据**不是插件身份：只用来给「刷新快照」按钮判可点性与显示出处，
   * 加载链路一个字节都不读它。</p>
   */
  readonly sourceDir?: string;
}

export interface HostFsGrantItem {
  readonly grantId: string;
  readonly dir: string;
  readonly updatedAt: number;
}

export interface HostFsDirEntry {
  readonly name: string;
  readonly isDirectory: boolean;
  readonly size: number;
  readonly mtime: number;
}

export interface HostFsDataFileItem {
  readonly fileName: string;
  readonly ext: string;
  readonly size: number;
  readonly mtime: number;
  readonly mediaUrl: string;
}

export interface DesktopHostFsAPI {
  pickDirectory: (request: { pluginId: string; title?: string; defaultPath?: string }) => Promise<{
    ok: boolean;
    canceled?: boolean;
    grantId?: string;
    dir?: string;
    error?: string;
  }>;
  listGrants: (request: { pluginId: string }) => Promise<{
    ok: boolean;
    items?: HostFsGrantItem[];
    error?: string;
  }>;
  readDir: (request: { pluginId: string; grantId: string; relPath?: string }) => Promise<{
    ok: boolean;
    entries?: HostFsDirEntry[];
    error?: string;
  }>;
  readText: (request: { pluginId: string; grantId: string; relPath: string }) => Promise<{
    ok: boolean;
    content?: string;
    error?: string;
  }>;
  readSubdirTextBatch?: (request: {
    pluginId: string;
    grantId: string;
    relPath?: string;
    targetFile: string;
    maxEntries?: number;
  }) => Promise<{
    ok: boolean;
    items?: Array<{ dirName: string; content: string }>;
    error?: string;
  }>;
  importFile: (request: {
    pluginId: string;
    grantId: string;
    relPath: string;
    targetName?: string;
  }) => Promise<{
    ok: boolean;
    item?: HostFsDataFileItem;
    error?: string;
  }>;
  listDataFiles: (request: { pluginId: string }) => Promise<{
    ok: boolean;
    items?: HostFsDataFileItem[];
    error?: string;
  }>;
  deleteDataFile: (request: { pluginId: string; fileName: string }) => Promise<{
    ok: boolean;
    deleted?: boolean;
    error?: string;
  }>;
}

/** 加载前体检结果：deps 的实际版本与能力声明校验。 */
export interface PluginInspectResult {
  readonly ok: boolean;
  readonly manifest: InstalledPluginManifest | null;
  readonly deps: Readonly<Record<string, { readonly declared: string; readonly actual: string | null; readonly path: string }>>;
  readonly nativeBinary: boolean;
  readonly warnings: readonly string[];
  readonly errors: ReadonlyArray<{ readonly code: string; readonly message: string }>;
  readonly builtin?: boolean;
}

/** 安装包摘要：用户确认能力之前先让 ta 看清这个包是谁、要什么权限、有多大。 */
export interface PluginPackagePreview {
  readonly manifest: InstalledPluginManifest;
  readonly zipPath: string;
  readonly entryCount: number;
  readonly totalBytes: number;
  /** 包内自带 integrity.json（逐文件 sha256），安装时强校验。 */
  readonly hasIntegrity: boolean;
}

export interface DesktopPluginsAPI {
  list: () => Promise<{ ok: boolean; plugins?: InstalledPluginManifest[]; error?: string }>;
  /** 加载前体检：依赖与权限声明一次验完；失败要整体跳过而不是半注册。 */
  inspect: (pluginId: string) => Promise<{ ok: boolean; inspect?: PluginInspectResult; error?: string }>;

  readEntry: (pluginId: string) => Promise<{
    ok: boolean;
    manifest?: InstalledPluginManifest;
    source?: string;
    /** 清单 styles 指向文件的文本；没声明或文件缺失时是空串。 */
    styles?: string;
    error?: string;
  }>;
  readAsset: (request: { id: string; path: string }) => Promise<{ ok: boolean; dataUrl?: string; error?: string }>;
  installFromDir: () => Promise<{ ok: boolean; canceled?: boolean; manifest?: InstalledPluginManifest; error?: string }>;
  /** 选插件安装包并返回摘要，不安装。 */
  pickZip: () => Promise<{ok: boolean; canceled?: boolean; preview?: PluginPackagePreview; error?: string}>;
  /** 安装刚才选中的包；permissions 必须覆盖清单声明的全部能力。 */
  installFromZip: (permissions: readonly string[]) => Promise<{
    ok: boolean;
    manifest?: InstalledPluginManifest;
    error?: string;
  }>;
  refresh: (pluginId: string) => Promise<{ ok: boolean; manifest?: InstalledPluginManifest; error?: string }>;
  uninstall: (pluginId: string) => Promise<{ ok: boolean; error?: string }>;
  openDir: () => Promise<{ ok: boolean; error?: string }>;
  windows?: {
    registerPlugin: (manifest: InstalledPluginManifest) => Promise<{ ok: boolean; error?: string }>;
    unregisterPlugin: (pluginId: string) => Promise<{ ok: boolean; error?: string }>;
    open: (pluginId: string, winId: string) => Promise<{ ok: boolean; handle?: { pluginId: string; id: string; visible: boolean }; error?: string }>;
    close: (pluginId: string, winId: string) => Promise<{ ok: boolean; error?: string }>;
    closeAll: (pluginId: string) => Promise<{ ok: boolean; error?: string }>;
    show: (pluginId: string, winId: string) => Promise<{ ok: boolean; visible?: boolean; error?: string }>;
    hide: (pluginId: string, winId: string) => Promise<{ ok: boolean; visible?: boolean; error?: string }>;
    toggle: (pluginId: string, winId: string) => Promise<{ ok: boolean; visible?: boolean; error?: string }>;
    list: (pluginId: string) => Promise<{ ok: boolean; handles?: Array<{ pluginId: string; id: string; visible: boolean }>; error?: string }>;
    sendCommand: (pluginId: string, winId: string, command: string, payload?: unknown) => Promise<{ ok: boolean; error?: string }>;
    prefersReducedMotion: () => Promise<boolean>;
  };
}

/**
 * 渲染层可用的更新接口。
 *
 * ⚠️ 这里刻意只有「读状态」和「发意图」两类方法，没有任何涉及 URL 或文件的方法。
 *    下载、校验、安装全部在主进程完成 —— 渲染层接触不到，也就无法被注入利用。
 */
export interface DesktopUpdaterAPI {
  getState: () => Promise<UpdateLookupResult | null>;
  check: () => Promise<UpdateActionResult>;
  download: () => Promise<UpdateActionResult>;
  install: () => Promise<UpdateActionResult>;
  openLog: () => Promise<boolean>;
  /** 订阅更新状态；返回取消订阅函数 */
  onState: (callback: (state: UpdateStatePayload) => void) => () => void;
}

declare global {
  interface Window {
    desktopAPI?: DesktopAPI;
  }
}

/** 当前是否运行于桌面宿主环境（存在桌面桥接对象）。 */
export function hasDesktopBridge(): boolean {
  return typeof window !== 'undefined' && Boolean(window.desktopAPI);
}

/** `hasDesktopBridge()` 的兼容别名。 */
export function isDesktop(): boolean {
  return hasDesktopBridge();
}

/**
 * 调起本地文件夹选择器。
 *
 * - 在桌面端环境下：调用原生系统的选择目录对话框，返回选中的真实物理绝对路径。
 * - 在 Web 浏览器环境下：返回 null（调用方可提示或降级为手动输入）。
 */
export async function openDirectoryPicker(): Promise<string | null> {
  if (isDesktop() && window.desktopAPI?.selectDirectory) {
    try {
      const selected = await window.desktopAPI.selectDirectory();
      return selected || null;
    } catch (err) {
      console.error('[openDirectoryPicker] 原生目录选择失败:', err);
      return null;
    }
  }
  return null;
}

/**
 * 调起本地文件选择器。
 *
 * - 在桌面端环境下：调用原生系统的选择文件对话框，返回选中的真实物理绝对路径。
 * - 在 Web 浏览器环境下：返回 null。
 */
export async function openFilePicker(): Promise<string | null> {
  if (isDesktop() && window.desktopAPI?.selectFile) {
    try {
      const selected = await window.desktopAPI.selectFile();
      return selected || null;
    } catch (err) {
      console.error('[openFilePicker] 原生文件选择失败:', err);
      return null;
    }
  }
  return null;
}

/** 在文件管理器中打开后端日志目录（桌面端）；Web 端没有宿主，返回 false。 */
export async function openBackendLogDir(): Promise<boolean> {
  if (!isDesktop() || !window.desktopAPI?.backendBoot) return false;
  try {
    const res = await window.desktopAPI.backendBoot.openLogDir();
    return Boolean(res?.ok);
  } catch (err) {
    console.error('[openBackendLogDir] 打开后端日志目录失败:', err);
    return false;
  }
}

/**
 * 重启应用（数据目录改完必须重启才切得过去）。
 *
 * <p>桌面端由主进程先停后端、再 relaunch；Web 端没有可重启的进程，返回 false
 * 交给调用方提示用户手动重启 —— 这里不做任何「假装重启成功」的降级。</p>
 *
 * @returns 是否真的把重启意图交给了桌面端
 */
export async function relaunchApp(): Promise<boolean> {
  if (isDesktop() && window.desktopAPI?.relaunchApp) {
    try {
      await window.desktopAPI.relaunchApp();
      return true;
    } catch (err) {
      console.error('[relaunchApp] 重启失败:', err);
      return false;
    }
  }
  return false;
}

/**
 * 退出应用（标题栏菜单条的「退出」）。
 *
 * <p>Web 端没有可退出的进程，返回 false 让调用方提示 —— 不假装退出成功。</p>
 *
 * @returns 是否真的把退出意图交给了桌面端
 */
export async function quitApp(): Promise<boolean> {
  if (isDesktop() && window.desktopAPI?.quitApp) {
    try {
      await window.desktopAPI.quitApp();
      return true;
    } catch (err) {
      console.error('[quitApp] 退出失败:', err);
      return false;
    }
  }
  return false;
}

/**
 * 重载当前页面（标题栏菜单条的「视图 → 重载页面」）。
 *
 * <p>桌面端走宿主 `app_reload` 命令，避免被主窗口导航防护拦截；
 * Web 端直接走 `window.location.reload()`。</p>
 */
export async function reloadPage(): Promise<boolean> {
  if (isDesktop() && window.desktopAPI?.reloadPage) {
    try {
      return Boolean(await window.desktopAPI.reloadPage());
    } catch (err) {
      console.error('[reloadPage] 重载失败:', err);
      return false;
    }
  }
  if (typeof window !== 'undefined' && typeof window.location?.reload === 'function') {
    window.location.reload();
    return true;
  }
  return false;
}

/** 将内嵌浏览器 UA 清洗开关同步到桌面宿主（Web 端静默跳过）。 */
export function syncBrowserUaSanitization(enabled: boolean): void {
  if (!isDesktop() || !window.desktopAPI?.projectPage?.setUaSanitization) return;
  void window.desktopAPI.projectPage.setUaSanitization(enabled).catch((err) => {
    console.error('[syncBrowserUaSanitization] 同步 UA 清洗开关失败:', err);
  });
}

/** 将后端真源的浏览器与自动化设置同步到桌面宿主内存态（Web 端静默跳过）。 */
export function syncBrowserSettings(settings: BrowserSettings): void {
  if (!isDesktop() || !window.desktopAPI?.browserSettings?.sync) return;
  void window.desktopAPI.browserSettings.sync(settings).catch((err) => {
    console.error('[syncBrowserSettings] 同步浏览器设置失败:', err);
  });
}

/** 将后端真源的桌面宿主行为同步到宿主内存态（Web 端静默跳过）。 */
export function syncDesktopBehavior(behavior: DesktopBehavior): void {
  if (!isDesktop() || !window.desktopAPI?.desktopBehavior?.sync) return;
  void window.desktopAPI.desktopBehavior.sync(behavior).catch((err) => {
    console.error('[syncDesktopBehavior] 同步桌面行为设置失败:', err);
  });
}

/** 判定当前应用是否处于后台、最小化或失焦状态（用于在用户未查看窗口时触发系统提醒） */
export function isAppInactive(): boolean {
  if (typeof document === 'undefined') return false;
  return document.hidden || (typeof document.hasFocus === 'function' && !document.hasFocus());
}

/**
 * 发送一条任务通知（桌面端自绘云母卡片，Web 端降级为浏览器通知）。
 *
 * @param request 通知内容与归属会话
 * @param onlyWhenInactive 若为 true，则仅在应用处于后台/未聚焦时弹出
 * @returns 是否成功弹出
 */
export async function sendDesktopNotification(
  request: NotifyRequest,
  onlyWhenInactive: boolean = false
): Promise<boolean> {
  if (onlyWhenInactive && !isAppInactive()) {
    return false;
  }
  const { title, body } = request;

  // 1. 桌面端：宿主建自绘云母窗口，建不出来时它自己退回原生横幅
  if (isDesktop() && window.desktopAPI?.notify) {
    try {
      return await window.desktopAPI.notify(request);
    } catch (err) {
      console.warn('[sendDesktopNotification] 桌面通知发送失败:', err);
    }
  }

  // 2. Web 浏览器端降级通知 (若用户已授权)
  if (typeof window !== 'undefined' && 'Notification' in window) {
    if (Notification.permission === 'granted') {
      new Notification(title, { body });
      return true;
    }
  }

  return false;
}

/**
 * 订阅「用户点击了通知」。
 *
 * @param handler 收到归属会话后由调用方负责切会话
 * @returns 取消订阅函数；非桌面端返回空实现
 */
export function onNotificationActivate(handler: (payload: NotifyActivation) => void): () => void {
  if (!isDesktop() || !window.desktopAPI?.onNotificationActivate) {
    return () => {};
  }
  return window.desktopAPI.onNotificationActivate(handler);
}

/** 读取当前焦点输入框或文档的选中文本。 */
function readSelectedText(): string {
  const active = document.activeElement;
  if (active instanceof HTMLTextAreaElement || active instanceof HTMLInputElement) {
    const start = active.selectionStart;
    const end = active.selectionEnd;
    if (start !== null && end !== null && start !== end) {
      return active.value.slice(start, end);
    }
    return '';
  }
  return window.getSelection()?.toString() ?? '';
}

/**
 * 执行一条文本编辑命令（右键菜单的剪切 / 复制 / 粘贴 / 全选）。
 *
 * <p>`paste` 在桌面端走主进程原生剪贴板读出并派发 `paste` 事件；
 * `cut` / `copy` / `selectAll` 直接在点击菜单项的同步用户手势内执行 `execCommand`
 * （避免经异步 IPC 再 `eval` 丢失用户手势导致 WebView2 拒绝执行），失败时再退回 Clipboard API 兜底。</p>
 *
 * @param command 命令 id
 * @returns 命令是否真的派发出去（失败时返回 false，调用方无需额外提示）
 */
export async function runTextEditCommand(command: TextEditCommand): Promise<boolean> {
  if (typeof document === 'undefined') {
    return false;
  }
  if (command === 'paste') {
    const bridge = isDesktop() ? window.desktopAPI?.edit : undefined;
    if (bridge) {
      try {
        return await bridge(command);
      } catch (err) {
        console.error('执行文本命令失败:', err);
        return false;
      }
    }
    try {
      const text = await navigator.clipboard.readText();
      return text ? document.execCommand('insertText', false, text) : true;
    } catch (err) {
      console.error('执行文本命令失败:', err);
      return false;
    }
  }
  if (command === 'selectAll') {
    return document.execCommand('selectAll');
  }
  const active = document.activeElement;
  const selected = readSelectedText();
  if (document.execCommand(command)) {
    return true;
  }
  if (!selected || !navigator.clipboard?.writeText) {
    return false;
  }
  try {
    await navigator.clipboard.writeText(selected);
    if (command === 'cut') {
      if (active instanceof HTMLTextAreaElement || active instanceof HTMLInputElement) {
        const start = active.selectionStart;
        const end = active.selectionEnd;
        if (start !== null && end !== null && start !== end && !active.readOnly && !active.disabled) {
          active.setRangeText('', start, end, 'start');
          active.dispatchEvent(new Event('input', {bubbles: true}));
        }
      } else if (active instanceof HTMLElement && active.isContentEditable) {
        document.execCommand('delete');
      }
    }
    return true;
  } catch (err) {
    console.error('执行文本命令失败:', err);
    return false;
  }
}

/** 用户可见产物的保存类别：主进程据此定扩展名过滤与内容校验。 */
export type SaveArtifactKind = 'profile' | 'image' | 'markdown' | 'model';

/** 主进程保存结果的 IPC 契约。 */
export interface UserFileSaveResult {
  readonly ok: boolean;
  readonly canceled?: boolean;
  readonly path?: string;
  readonly error?: string;
}

/** 保存结局：区分成功、用户取消与失败，避免假成功提示。 */
export type UserFileSaveOutcome =
  | { outcome: 'saved'; path?: string }
  | { outcome: 'canceled' }
  | { outcome: 'failed'; error?: string };

/**
 * 把产物交给用户：桌面端弹系统保存对话框，Web 端退回浏览器下载。
 *
 * <p><b>为什么不各自写下载</b>：桌面端默认没人接管 WebView 的下载，`<a download>` 会把文件
 * 悄悄写进系统下载目录，既不弹框也不提示，用户点完像是没反应。走主进程才有保存对话框、
 * 权威的成功/取消/失败结局与最终落盘路径。</p>
 *
 * @param blob 要落盘的字节
 * @param suggestedName 建议文件名（主进程会再净化一次）
 * @param kind 产物类别
 * @returns 保存结局
 */
export async function saveUserFile(
  blob: Blob,
  suggestedName: string,
  kind: SaveArtifactKind,
): Promise<UserFileSaveOutcome> {
  const bridge = isDesktop() ? window.desktopAPI?.saveArtifact : undefined;
  if (bridge) {
    try {
      const result = await bridge(await blob.arrayBuffer(), suggestedName, kind);
      if (result.ok) {
        return {outcome: 'saved', path: result.path};
      }
      if (result.canceled) {
        return {outcome: 'canceled'};
      }
      return {outcome: 'failed', error: result.error};
    } catch (err) {
      console.error('保存文件失败:', err);
      return {outcome: 'failed', error: err instanceof Error ? err.message : undefined};
    }
  }
  downloadInBrowser(blob, suggestedName);
  return {outcome: 'saved'};
}

/**
 * Web 端的浏览器下载。
 *
 * <p>节点必须挂进文档、URL 延后释放：立即 `revokeObjectURL` 会让部分 Chromium/WebView 版本
 * 读到空地址，下载直接失败。</p>
 */
function downloadInBrowser(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  document.body.appendChild(link);
  link.click();
  link.remove();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

/** 图片保存的结果。`saved` 与 `canceled` 都是正常结局，只有 `failed` 需要用户重试。 */
export type ImageSaveOutcome = 'saved' | 'canceled' | 'failed';

/**
 * 把图片复制进系统剪贴板。
 *
 * <p>桌面端交给主进程 `clipboard.writeImage`：渲染层的 `navigator.clipboard.write` 在
 * `file://` 页面里不可用，也没有位图写入的可靠路径。Web 端退回标准 Clipboard API。</p>
 *
 * @param src 图片地址（data: / blob: / http(s)）
 * @returns 是否成功写入剪贴板（失败已打日志，调用方无需再提示）
 */
export async function copyImageToClipboard(src: string): Promise<boolean> {
  try {
    const blob = await readImageBlob(src);
    const png = await toPngBytes(blob);
    const bridge = isDesktop() ? window.desktopAPI?.image : undefined;
    if (bridge) {
      const result = await bridge.copy(png);
      if (!result.ok) {
        console.error('复制图片失败:', result.error);
      }
      return result.ok;
    }
    await navigator.clipboard.write([new ClipboardItem({'image/png': new Blob([png], {type: 'image/png'})})]);
    return true;
  } catch (err) {
    console.error('复制图片失败:', err);
    return false;
  }
}

/**
 * 另存一张图片：桌面端弹系统保存对话框，Web 端退到浏览器下载。
 *
 * <p>保存位置由用户在系统对话框里选，渲染层从头到尾拿不到路径入参 —— 不给「任意路径写文件」
 * 留任何入口。</p>
 *
 * @param src 图片地址（data: / blob: / http(s)）
 * @param suggestedName 默认文件名（来自图片说明或原文件名）
 * @returns 保存结局
 */
export async function saveImageFile(src: string, suggestedName: string): Promise<ImageSaveOutcome> {
  try {
    const blob = await readImageBlob(src);
    const fileName = suggestImageFileName(suggestedName, blob.type);
    const saved = await saveUserFile(blob, fileName, 'image');
    if (saved.outcome === 'saved') {
      return 'saved';
    }
    if (saved.outcome === 'canceled') {
      return 'canceled';
    }
    console.error('保存图片失败:', saved.error);
    return 'failed';
  } catch (err) {
    console.error('保存图片失败:', err);
    return 'failed';
  }
}

/**
 * 在系统文件管理器中定位一个文件（右键本地文件链接的命令）。
 *
 * <p>主进程会先 `realpath` 再 `showItemInFolder`，路径不存在就是明确失败；
 * Web 端没有文件管理器，直接视为不可用。</p>
 *
 * @param path 文件绝对路径
 * @returns 定位成功为 true；失败已打日志，调用方无需再提示
 */
export async function revealFileInFolder(path: string): Promise<boolean> {
  const bridge = isDesktop() ? window.desktopAPI?.revealFile : undefined;
  if (!bridge) {
    console.error('当前环境不支持在文件管理器中定位文件');
    return false;
  }
  try {
    const result = await bridge({path});
    if (!result.ok) {
      console.error('在文件管理器中定位失败:', result.error);
    }
    return result.ok;
  } catch (err) {
    console.error('在文件管理器中定位失败:', err);
    return false;
  }
}

/**
 * 在文件管理器中打开用户级记忆目录（`~/.lingxi/memory`）。
 *
 * <p>目录由主进程按当前用户主目录自己拼，渲染层传不了路径；Web 端没有文件管理器，
 * 直接视为不可用。</p>
 *
 * @returns 是否真的把目录打开；失败已打日志，调用方只需给出提示
 */
export async function openUserMemoryDir(): Promise<boolean> {
  const bridge = isDesktop() ? window.desktopAPI?.openMemoryDir : undefined;
  if (!bridge) {
    console.error('当前环境不支持打开记忆目录');
    return false;
  }
  try {
    const result = await bridge();
    if (!result.ok) {
      console.error('打开记忆目录失败:', result.error);
    }
    return result.ok;
  } catch (err) {
    console.error('打开记忆目录失败:', err);
    return false;
  }
}


