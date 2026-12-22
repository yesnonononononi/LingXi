/**
 * Tauri v2 桌面宿主桥接层。
 *
 * <p>当页面运行在 Tauri WebView2 宿主内时，将 Tauri 的 `invoke` / `listen` 适配为
 * `window.desktopAPI` / `window.notificationAPI` / `window.pluginWindowAPI` 契约。</p>
 *
 * <p>错误语义约定：
 * 1. 业务信封型命令（如 `NativeFileResult` / `{ ok, error }`）在业务失败时 resolve 为 `{ ok: false, error }`；
 * 2. 宿主守卫拦截、参数序列化错误或底层 IPC 异常时，Tauri `invoke` 会 reject，由调用方或 `invokeQuiet` 捕获记录。</p>
 */

import {invoke} from '@tauri-apps/api/core';
import {listen, type UnlistenFn} from '@tauri-apps/api/event';
import type {MenuItemSpec} from '../plugins/types';
import type {FileDropEvent, NotificationData} from '../types/shellApi';
import type {
  BackgroundClearResult,
  BackgroundLoadResult,
  BackgroundPickResult,
  BackendBootReport,
  DesktopAPI,
  DesktopBrowserMcpAPI,
  DesktopBrowserSettingsAPI,
  DesktopHostFsAPI,
  DesktopPluginMcpAPI,
  DesktopPluginsAPI,
  DesktopProjectPageAPI,
  DesktopShortcutsAPI,
  DesktopUpdaterAPI,
  NotifyActivation,
  NotifyRequest,
  PluginRuntimeEvent,
  RemoteAuthRenewal,
  RemoteBackendEntry,
  RemoteBootstrapRequest,
} from './platform';
import type {
  DesignDocumentWriteRequest,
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
  WorkspaceSearchResult,
} from '../types/filePreview';
import type {ImageCopyResult, ImageSaveResult} from '../types/imageActions';
import type {ShowWithAgentPayload} from '../types/projectPagePreview';
import type {TextEditCommand} from './contextMenu';

declare global {
  interface Window {
    __TAURI_INTERNALS__?: unknown;
    __LINGXI_DEFAULT_ORIGIN__?: string;
  }
}

/** Tauri 宿主命令名集中常量表（与 `src-tauri/src/lib.rs` `generate_handler!` 双向契约对齐）。 */
export const SHELL_CMD = {
  windowSetTitlebarTheme: 'window_set_titlebar_theme',
  windowSetTitle: 'window_set_title',
  appQuit: 'app_quit',
  appRelaunch: 'app_relaunch',
  appReload: 'app_reload',
  backendBootReport: 'backend_boot_report',
  backendRetry: 'backend_retry',
  backendOpenLogDir: 'backend_open_log_dir',
  remoteAuthToken: 'remote_auth_token',
  remoteAuthRenew: 'remote_auth_renew',
  remoteBackends: 'remote_backends',
  remoteBootstrap: 'remote_bootstrap',
  remoteBackendsRemove: 'remote_backends_remove',
  hostIdentityIsLocalBackend: 'host_identity_is_local_backend',
  dialogSelectDirectory: 'dialog_select_directory',
  memoryOpenDir: 'memory_open_dir',
  filePreviewRead: 'file_preview_read',
  filePreviewUnwatch: 'file_preview_unwatch',
  filePreviewOpen: 'file_preview_open',
  filePreviewReveal: 'file_preview_reveal',
  filePreviewListDir: 'file_preview_list_dir',
  filePreviewSearch: 'file_preview_search',
  filePreviewReadAttachment: 'file_preview_read_attachment',
  filePreviewReadImage: 'file_preview_read_image',
  filePreviewOpenSessionAttachment: 'file_preview_open_session_attachment',
  filePreviewMaterializeSessionAttachment: 'file_preview_materialize_session_attachment',
  designDocWrite: 'design_doc_write',
  backgroundPick: 'background_pick',
  backgroundLoad: 'background_load',
  backgroundClear: 'background_clear',
  imageCopy: 'image_copy',
  imageSave: 'image_save',
  editCommand: 'edit_command',
  notifyShow: 'notify_show',
  notificationSetHover: 'notification_set_hover',
  notificationActivate: 'notification_activate',
  notificationDismiss: 'notification_dismiss',
  hostFsPickDirectory: 'host_fs_pick_directory',
  hostFsListGrants: 'host_fs_list_grants',
  hostFsReadDir: 'host_fs_read_dir',
  hostFsReadText: 'host_fs_read_text',
  hostFsReadSubdirTextBatch: 'host_fs_read_subdir_text_batch',
  hostFsImportFile: 'host_fs_import_file',
  hostFsListDataFiles: 'host_fs_list_data_files',
  hostFsDeleteDataFile: 'host_fs_delete_data_file',
  pluginsList: 'plugins_list',
  pluginsInspect: 'plugins_inspect',
  pluginsReadEntry: 'plugins_read_entry',
  pluginsReadAsset: 'plugins_read_asset',
  pluginsInstallFromDir: 'plugins_install_from_dir',
  pluginsPickZip: 'plugins_pick_zip',
  pluginsInstallFromZip: 'plugins_install_from_zip',
  pluginsRefresh: 'plugins_refresh',
  pluginsUninstall: 'plugins_uninstall',
  pluginsOpenDir: 'plugins_open_dir',
  pluginShortcutsSync: 'plugin_shortcuts_sync',
  pluginsRuntimeStart: 'plugins_runtime_start',
  pluginsRuntimeStop: 'plugins_runtime_stop',
  pluginsRuntimeCall: 'plugins_runtime_call',
  pluginsRuntimeStatus: 'plugins_runtime_status',
  pluginsRuntimeStopAll: 'plugins_runtime_stop_all',
  pluginWindowsRegisterPlugin: 'plugin_windows_register_plugin',
  pluginWindowsUnregisterPlugin: 'plugin_windows_unregister_plugin',
  pluginWindowsOpen: 'plugin_windows_open',
  pluginWindowsClose: 'plugin_windows_close',
  pluginWindowsCloseAll: 'plugin_windows_close_all',
  pluginWindowsShow: 'plugin_windows_show',
  pluginWindowsHide: 'plugin_windows_hide',
  pluginWindowsToggle: 'plugin_windows_toggle',
  pluginWindowsList: 'plugin_windows_list',
  pluginWindowsSendCommand: 'plugin_windows_send_command',
  pluginWindowsPrefersReducedMotion: 'plugin_windows_prefers_reduced_motion',
  pluginWindowShow: 'plugin_window_show',
  pluginWindowHide: 'plugin_window_hide',
  pluginWindowToggle: 'plugin_window_toggle',
  pluginWindowIsVisible: 'plugin_window_is_visible',
  pluginWindowSetClickThrough: 'plugin_window_set_click_through',
  pluginWindowSetPosition: 'plugin_window_set_position',
  pluginWindowGetBounds: 'plugin_window_get_bounds',
  pluginWindowBeginDrag: 'plugin_window_begin_drag',
  pluginWindowEndDrag: 'plugin_window_end_drag',
  pluginWindowAnimateTo: 'plugin_window_animate_to',
  pluginWindowCursorSubscribe: 'plugin_window_cursor_subscribe',
  pluginWindowCursorUnsubscribe: 'plugin_window_cursor_unsubscribe',
  pluginWindowOpenContextMenu: 'plugin_window_open_context_menu',
  pluginWindowPrefersReducedMotion: 'plugin_window_prefers_reduced_motion',
  pluginMcpSync: 'plugin_mcp_sync',
  pluginMcpRespond: 'plugin_mcp_respond',
  designMcpRespond: 'design_mcp_respond',
  projectPageCommand: 'project_page_command',
  projectPageLayout: 'project_page_layout',
  projectPageSetLabels: 'project_page_set_labels',
  projectPageUpdateAgentHud: 'project_page_update_agent_hud',
  projectPageSetUaSanitization: 'project_page_set_ua_sanitization',
  browserSettingsSync: 'browser_settings_sync',
  browserDataGetInfo: 'browser_data_get_info',
  browserDataClear: 'browser_data_clear',
  browserDataOpenDir: 'browser_data_open_dir',
  browserMcpGetStatus: 'browser_mcp_get_status',
  browserMcpStart: 'browser_mcp_start',
  browserMcpStop: 'browser_mcp_stop',
  updaterGetState: 'updater_get_state',
  updaterCheck: 'updater_check',
  updaterDownload: 'updater_download',
  updaterInstall: 'updater_install',
  updaterOpenLog: 'updater_open_log',
} as const;

/** 当前是否运行在 Tauri 桌面壳内。 */
export function isTauriRuntime(): boolean {
  return typeof window !== 'undefined' && typeof window.__TAURI_INTERNALS__ !== 'undefined';
}

const DESKTOP_SCHEME_RE = /^(lx-plugin|lx-media):\/\/(.+)$/i;
let protocolRewriterCleanup: (() => void) | null = null;

/** 将 `<scheme>://<host>/<path>` 转为当前运行时可访问的地址。 */
export function rewriteDesktopProtocolUrl(raw: string): string {
  if (!isTauriRuntime() || typeof raw !== 'string') return raw;
  const match = DESKTOP_SCHEME_RE.exec(raw);
  if (!match) return raw;
  return `http://${match[1].toLowerCase()}.localhost/${match[2]}`;
}

/**
 * 统一构造自定义协议 URL。
 *
 * <p>Windows WebView2 将自定义协议映射为 `http://<scheme>.localhost/<host>/<path>`。</p>
 */
export function resolveDesktopProtocolUrl(
  scheme: 'lx-plugin' | 'lx-media',
  host: string,
  relPath: string,
): string {
  const cleanHost = host.replace(/^\/+|\/+$/g, '');
  const cleanRel = relPath.replace(/^\/+/, '');
  if (isTauriRuntime()) {
    return `http://${scheme}.localhost/${cleanHost}/${cleanRel}`;
  }
  return `${scheme}://${cleanHost}/${cleanRel}`;
}

function rewriteElementUrl(value: unknown): unknown {
  return typeof value === 'string' ? rewriteDesktopProtocolUrl(value) : value;
}

/**
 * 在 Tauri WebView2 下透明改写插件发起的 `lx-plugin://` / `lx-media://` 请求，
 * 让未改动的插件产物也能直接走 `http://<scheme>.localhost/...`。
 */
export function installDesktopProtocolRewriter(): void {
  if (!isTauriRuntime() || protocolRewriterCleanup || typeof window === 'undefined') return;

  const origFetch = window.fetch;
  const boundFetch = origFetch.bind(window);
  window.fetch = ((input: RequestInfo | URL, init?: RequestInit) => {
    if (typeof input === 'string') {
      const rewritten = rewriteDesktopProtocolUrl(input);
      if (rewritten !== input) return boundFetch(rewritten, init);
    } else if (input instanceof URL) {
      const raw = input.toString();
      const rewritten = rewriteDesktopProtocolUrl(raw);
      if (rewritten !== raw) return boundFetch(rewritten, init);
    } else if (input instanceof Request) {
      const rewritten = rewriteDesktopProtocolUrl(input.url);
      if (rewritten !== input.url) {
        const nextReq = new Request(rewritten, init ? {...init} : input);
        return boundFetch(nextReq);
      }
    }
    return boundFetch(input, init);
  }) as typeof window.fetch;

  const restores: Array<() => void> = [];
  const patchProp = (proto: object | undefined, prop: string) => {
    if (!proto) return;
    const desc = Object.getOwnPropertyDescriptor(proto, prop);
    if (!desc?.set || !desc.get) return;
    Object.defineProperty(proto, prop, {
      configurable: true,
      enumerable: desc.enumerable,
      get() {
        return desc.get!.call(this);
      },
      set(value: string) {
        desc.set!.call(this, rewriteElementUrl(value) as string);
      },
    });
    restores.push(() => {
      Object.defineProperty(proto, prop, desc);
    });
  };

  patchProp(HTMLImageElement.prototype, 'src');
  patchProp(HTMLMediaElement.prototype, 'src');
  patchProp(HTMLSourceElement.prototype, 'src');
  patchProp(HTMLIFrameElement.prototype, 'src');
  patchProp(HTMLLinkElement.prototype, 'href');
  patchProp(HTMLAnchorElement.prototype, 'href');

  const origSetAttribute = Element.prototype.setAttribute;
  Element.prototype.setAttribute = function (name: string, value: string) {
    const lower = name.toLowerCase();
    if ((lower === 'src' || lower === 'href') && typeof value === 'string') {
      return origSetAttribute.call(this, name, rewriteDesktopProtocolUrl(value));
    }
    return origSetAttribute.call(this, name, value);
  };

  protocolRewriterCleanup = () => {
    window.fetch = origFetch;
    Element.prototype.setAttribute = origSetAttribute;
    while (restores.length > 0) restores.pop()?.();
  };
}

/** 卸载自定义协议改写器（供测试清理或生命周期回收）。 */
export function uninstallDesktopProtocolRewriter(): void {
  protocolRewriterCleanup?.();
  protocolRewriterCleanup = null;
}

/**
 * 将 Tauri 异步 `listen` 封装为同步取消订阅函数，并对订阅失败打日志。
 */
function subscribeTauriEvent<T>(eventName: string, callback: (payload: T) => void): () => void {
  let disposed = false;
  let unlisten: UnlistenFn | null = null;

  void listen<T>(eventName, (event) => {
    if (!disposed) callback(event.payload);
  })
    .then((fn) => {
      if (disposed) {
        fn();
      } else {
        unlisten = fn;
      }
    })
    .catch((err) => {
      console.error(`[tauriBridge] 订阅事件失败: ${eventName}`, err);
    });

  return () => {
    disposed = true;
    if (unlisten) {
      unlisten();
      unlisten = null;
    }
  };
}

/** 发射无需等待返回值的宿主命令，但记录 IPC 异常而不是静默丢弃。 */
function invokeQuiet(cmd: string, args?: Record<string, unknown>): void {
  void invoke(cmd, args).catch((err) => {
    console.error(`[tauriBridge] 调用命令失败: ${cmd}`, err);
  });
}

function toByteArray(input: ArrayBuffer | ArrayBufferView): number[] {
  if (input instanceof ArrayBuffer) {
    return Array.from(new Uint8Array(input));
  }
  return Array.from(new Uint8Array(input.buffer, input.byteOffset, input.byteLength));
}

function coerceBytes(raw: unknown): Uint8Array<ArrayBuffer> {
  if (raw instanceof Uint8Array) return new Uint8Array(raw);
  if (Array.isArray(raw)) return new Uint8Array(raw);
  return new Uint8Array(0);
}

function normalizeImageBytes<T extends {bytes: unknown}>(
  res: NativeFileResult<T>,
): NativeFileResult<Omit<T, 'bytes'> & {bytes: Uint8Array<ArrayBuffer>}> {
  if (!res.ok) return res;
  return {ok: true, data: {...res.data, bytes: coerceBytes(res.data.bytes)}};
}

/**
 * 监听 `document.title` 变更并同步到 Tauri 原生主窗口标题（Windows 任务栏预览与窗口标题栏）。
 */
function installDocumentTitleSync(): void {
  if (typeof document === 'undefined') return;
  let lastSyncedTitle = '';
  const syncTitle = (raw: string): void => {
    const next = raw.trim();
    if (!next || next === lastSyncedTitle) return;
    lastSyncedTitle = next;
    invokeQuiet(SHELL_CMD.windowSetTitle, {title: next});
  };

  const proto = Document.prototype;
  const desc = Object.getOwnPropertyDescriptor(proto, 'title');
  if (desc?.configurable && desc.get && desc.set) {
    Object.defineProperty(proto, 'title', {
      configurable: true,
      enumerable: desc.enumerable ?? true,
      get() {
        return desc.get!.call(this);
      },
      set(value: string) {
        desc.set!.call(this, value);
        if (this === document) {
          syncTitle(String(value ?? ''));
        }
      },
    });
  }

  syncTitle(document.title);
}

/**
 * 为主窗口注入 `window.desktopAPI` 桌面桥（仅在 Tauri 宿主下生效）。
 */
export function installTauriMainBridge(): void {
  if (!isTauriRuntime() || window.desktopAPI) return;
  installDesktopProtocolRewriter();
  installDocumentTitleSync();

  const fallbackOrigin = import.meta.env.DEV ? 'http://localhost:8089' : 'http://localhost:8088';
  const defaultBackendOrigin =
    typeof window.__LINGXI_DEFAULT_ORIGIN__ === 'string' && window.__LINGXI_DEFAULT_ORIGIN__.length > 0
      ? window.__LINGXI_DEFAULT_ORIGIN__
      : fallbackOrigin;

  const bridge: DesktopAPI = {
    defaultBackendOrigin,
    platform: 'win32',
    customTitleBar: true,
    onFileDrop: (callback) => subscribeTauriEvent<FileDropEvent>('file-drop', callback),
    authToken: (baseUrl: string) => invoke<string | null>(SHELL_CMD.remoteAuthToken, {baseUrl}),
    renewRemoteToken: (baseUrl: string) => invoke<RemoteAuthRenewal>(SHELL_CMD.remoteAuthRenew, {baseUrl}),
    listRemoteBackends: () => invoke<RemoteBackendEntry[]>(SHELL_CMD.remoteBackends),
    bootstrapRemote: (request: RemoteBootstrapRequest) =>
      invoke<RemoteBackendEntry>(SHELL_CMD.remoteBootstrap, {request}),
    removeRemoteBackend: (instanceId: string) =>
      invoke<number>(SHELL_CMD.remoteBackendsRemove, {instanceId}),
    isLocalBackend: (baseUrl: string) =>
      invoke<boolean>(SHELL_CMD.hostIdentityIsLocalBackend, {baseUrl}),
    backendBoot: {
      report: () => invoke<BackendBootReport>(SHELL_CMD.backendBootReport),
      retry: () => invoke<boolean>(SHELL_CMD.backendRetry),
      openLogDir: () => invoke<{ok: boolean; error?: string}>(SHELL_CMD.backendOpenLogDir),
    },
    selectDirectory: () => invoke<string | null>(SHELL_CMD.dialogSelectDirectory),
    openMemoryDir: () => invoke<{ok: boolean; error?: string}>(SHELL_CMD.memoryOpenDir),

    // 文件预览、目录树、@ 搜索与附件
    previewFile: async (request: FilePreviewIpcRequest) => {
      const res = await invoke<NativeFileResult<FilePreviewPayload>>(SHELL_CMD.filePreviewRead, {request});
      if (res.ok && res.data.kind === 'image') {
        return {ok: true, data: {...res.data, bytes: coerceBytes(res.data.bytes)}};
      }
      return res;
    },
    openFile: (request: FilePreviewIpcRequest) =>
      invoke<NativeFileResult<void>>(SHELL_CMD.filePreviewOpen, {request}),
    revealFile: (request: RevealFileRequest) =>
      invoke<NativeFileResult<void>>(SHELL_CMD.filePreviewReveal, {request}),
    unwatchFile: (watchId: string) =>
      invoke<NativeFileResult<void>>(SHELL_CMD.filePreviewUnwatch, {watchId}),
    listPreviewDir: (request: WorkspaceDirRequest) =>
      invoke<NativeFileResult<WorkspaceDirListing>>(SHELL_CMD.filePreviewListDir, {request}),
    searchPreviewFiles: (request: WorkspaceSearchRequest) =>
      invoke<NativeFileResult<WorkspaceSearchResult>>(SHELL_CMD.filePreviewSearch, {request}),
    readWorkspaceAttachment: async (request: MentionFileReadRequest) => {
      const res = await invoke<NativeFileResult<WorkspaceAttachmentReadResult>>(
        SHELL_CMD.filePreviewReadAttachment,
        {request},
      );
      return normalizeImageBytes(res);
    },
    readWorkspaceImage: async (request: MentionFileReadRequest) => {
      const res = await invoke<NativeFileResult<WorkspaceImageReadResult>>(
        SHELL_CMD.filePreviewReadImage,
        {request},
      );
      return normalizeImageBytes(res);
    },
    openSessionAttachment: (request: SessionAttachmentOpenRequest) =>
      invoke<NativeFileResult<SessionAttachmentOpenResult>>(
        SHELL_CMD.filePreviewOpenSessionAttachment,
        {request},
      ),
    materializeSessionAttachment: (request: SessionAttachmentOpenRequest) =>
      invoke<NativeFileResult<{path: string}>>(
        SHELL_CMD.filePreviewMaterializeSessionAttachment,
        {request},
      ),
    writeDesignDocument: (request: DesignDocumentWriteRequest) =>
      invoke<NativeFileResult<{path: string; size: number}>>(SHELL_CMD.designDocWrite, {request}),
    onFileChanged: (callback) => subscribeTauriEvent<{watchId: string}>('file-preview:changed', callback),

    // 背景图 / 剪贴板 / 图片右键 / 文本编辑
    background: {
      pick: () => invoke<BackgroundPickResult>(SHELL_CMD.backgroundPick),
      load: (fileName: string) => invoke<BackgroundLoadResult>(SHELL_CMD.backgroundLoad, {fileName}),
      clear: () => invoke<BackgroundClearResult>(SHELL_CMD.backgroundClear),
    },
    image: {
      copy: (bytes: ArrayBuffer) =>
        invoke<ImageCopyResult>(SHELL_CMD.imageCopy, {bytes: toByteArray(bytes)}),
      save: (bytes: ArrayBuffer, suggestedName: string) =>
        invoke<ImageSaveResult>(SHELL_CMD.imageSave, {bytes: toByteArray(bytes), suggestedName}),
    },
    edit: (command: TextEditCommand) => invoke<boolean>(SHELL_CMD.editCommand, {command}),

    // 自绘通知窗口
    notify: (options: NotifyRequest) => invoke<boolean>(SHELL_CMD.notifyShow, {options}),
    onNotificationActivate: (callback) =>
      subscribeTauriEvent<NotifyActivation>('notification:activate', callback),

    // 插件通用受控本地文件系统
    hostFs: {
      pickDirectory: (request) => invoke(SHELL_CMD.hostFsPickDirectory, {request}),
      listGrants: (request) => invoke(SHELL_CMD.hostFsListGrants, {request}),
      readDir: (request) => invoke(SHELL_CMD.hostFsReadDir, {request}),
      readText: (request) => invoke(SHELL_CMD.hostFsReadText, {request}),
      readSubdirTextBatch: (request) => invoke(SHELL_CMD.hostFsReadSubdirTextBatch, {request}),
      importFile: (request) => invoke(SHELL_CMD.hostFsImportFile, {request}),
      listDataFiles: (request) => invoke(SHELL_CMD.hostFsListDataFiles, {request}),
      deleteDataFile: (request) => invoke(SHELL_CMD.hostFsDeleteDataFile, {request}),
    } satisfies DesktopHostFsAPI,

    // 前端插件管理器、原生运行时与派生窗口池
    plugins: {
      list: () => invoke(SHELL_CMD.pluginsList),
      inspect: (pluginId) => invoke(SHELL_CMD.pluginsInspect, {pluginId}),
      readEntry: (pluginId) => invoke(SHELL_CMD.pluginsReadEntry, {pluginId}),
      readAsset: (request) => invoke(SHELL_CMD.pluginsReadAsset, {request}),
      installFromDir: () => invoke(SHELL_CMD.pluginsInstallFromDir),
      pickZip: () => invoke(SHELL_CMD.pluginsPickZip),
      installFromZip: (permissions) =>
        invoke(SHELL_CMD.pluginsInstallFromZip, {permissions: Array.from(permissions)}),
      refresh: (pluginId) => invoke(SHELL_CMD.pluginsRefresh, {pluginId}),
      uninstall: (pluginId) => invoke(SHELL_CMD.pluginsUninstall, {pluginId}),
      openDir: () => invoke(SHELL_CMD.pluginsOpenDir),
      runtimeStart: (pluginId) => invoke(SHELL_CMD.pluginsRuntimeStart, {pluginId}),
      runtimeStop: (pluginId) => invoke(SHELL_CMD.pluginsRuntimeStop, {pluginId}),
      runtimeCall: (request) => invoke(SHELL_CMD.pluginsRuntimeCall, {request}),
      runtimeStatus: (pluginId) => invoke(SHELL_CMD.pluginsRuntimeStatus, {pluginId}),
      runtimeStopAll: () => invoke(SHELL_CMD.pluginsRuntimeStopAll),
      onRuntimeEvent: (callback) =>
        subscribeTauriEvent<PluginRuntimeEvent>('plugins:runtime-event', callback),
      windows: {
        registerPlugin: (manifest) => invoke(SHELL_CMD.pluginWindowsRegisterPlugin, {manifest}),
        unregisterPlugin: (pluginId) => invoke(SHELL_CMD.pluginWindowsUnregisterPlugin, {pluginId}),
        open: (pluginId, winId) => invoke(SHELL_CMD.pluginWindowsOpen, {pluginId, winId}),
        close: (pluginId, winId) => invoke(SHELL_CMD.pluginWindowsClose, {pluginId, winId}),
        closeAll: (pluginId) => invoke(SHELL_CMD.pluginWindowsCloseAll, {pluginId}),
        show: (pluginId, winId) => invoke(SHELL_CMD.pluginWindowsShow, {pluginId, winId}),
        hide: (pluginId, winId) => invoke(SHELL_CMD.pluginWindowsHide, {pluginId, winId}),
        toggle: (pluginId, winId) => invoke(SHELL_CMD.pluginWindowsToggle, {pluginId, winId}),
        list: (pluginId) => invoke(SHELL_CMD.pluginWindowsList, {pluginId}),
        sendCommand: (pluginId, winId, command, payload) =>
          invoke(SHELL_CMD.pluginWindowsSendCommand, {pluginId, winId, command, payload}),
        prefersReducedMotion: () => invoke<boolean>(SHELL_CMD.pluginWindowsPrefersReducedMotion),
      },
    } satisfies DesktopPluginsAPI,

    // 系统级全局快捷键
    shortcuts: {
      syncSystem: (entries) => invoke(SHELL_CMD.pluginShortcutsSync, {entries}),
      onTriggered: (callback) => subscribeTauriEvent<string>('plugin-shortcuts:triggered', callback),
    } satisfies DesktopShortcutsAPI,

    // 插件 MCP 网关与 Design 画布 MCP 桥
    pluginMcp: {
      sync: (pluginId, tools) => invoke(SHELL_CMD.pluginMcpSync, {pluginId, tools: Array.from(tools)}),
      onRequest: (callback) => subscribeTauriEvent('plugin-mcp:request', callback),
      respond: (payload) => {
        invokeQuiet(SHELL_CMD.pluginMcpRespond, {payload});
      },
    } satisfies DesktopPluginMcpAPI,
    designMcp: {
      onRequest: (callback) => subscribeTauriEvent('design-mcp:request', callback),
      respond: (payload) => {
        invokeQuiet(SHELL_CMD.designMcpRespond, {payload});
      },
    },

    // 内置多标签网页视图（project-page）与内置浏览器 MCP
    projectPage: {
      command: (request) => invoke(SHELL_CMD.projectPageCommand, {request}),
      layout: (request) => invoke(SHELL_CMD.projectPageLayout, {request}),
      setLabels: (labels) => invoke(SHELL_CMD.projectPageSetLabels, {labels}),
      updateAgentHud: (request) => invoke(SHELL_CMD.projectPageUpdateAgentHud, {request}),
      setUaSanitization: (enabled) => invoke<boolean>(SHELL_CMD.projectPageSetUaSanitization, {enabled}),
      onEvent: (callback) => subscribeTauriEvent('project-page:event', callback),
      onShowWithAgent: (callback) =>
        subscribeTauriEvent<Omit<ShowWithAgentPayload, 'imageBuffer'> & {imageBuffer: number[] | Uint8Array}>(
          'project-page:show-with-agent',
          (payload) => {
            callback({...payload, imageBuffer: coerceBytes(payload.imageBuffer)});
          },
        ),
      onEnsureOpen: (callback) => subscribeTauriEvent('project-page:ensure-open', () => callback()),
    } satisfies DesktopProjectPageAPI,
    browserMcp: {
      getStatus: () => invoke(SHELL_CMD.browserMcpGetStatus),
      start: () => invoke(SHELL_CMD.browserMcpStart),
      stop: () => invoke(SHELL_CMD.browserMcpStop),
    } satisfies DesktopBrowserMcpAPI,
    browserSettings: {
      sync: (settings) => invoke(SHELL_CMD.browserSettingsSync, {settings}),
      getDataInfo: () => invoke(SHELL_CMD.browserDataGetInfo),
      clearData: () => invoke(SHELL_CMD.browserDataClear),
      openDataDir: () => invoke(SHELL_CMD.browserDataOpenDir),
    } satisfies DesktopBrowserSettingsAPI,
    updater: {
      getState: () => invoke(SHELL_CMD.updaterGetState),
      check: () => invoke(SHELL_CMD.updaterCheck),
      download: () => invoke(SHELL_CMD.updaterDownload),
      install: () => invoke(SHELL_CMD.updaterInstall),
      openLog: () => invoke<boolean>(SHELL_CMD.updaterOpenLog),
      onState: (callback) => subscribeTauriEvent('updater:state', callback),
    } satisfies DesktopUpdaterAPI,

    // 生命周期与标题栏主题
    quitApp: () => invoke<boolean>(SHELL_CMD.appQuit),
    relaunchApp: () => invoke<boolean>(SHELL_CMD.appRelaunch),
    reloadPage: () => invoke<boolean>(SHELL_CMD.appReload),
    setTitleBarTheme: (value) => {
      const mode = value === 'system' ? 'system' : value ? 'dark' : 'light';
      return invoke<boolean>(SHELL_CMD.windowSetTitlebarTheme, {mode});
    },
    onNativeThemeChange: (callback) =>
      subscribeTauriEvent<boolean>('window:native-theme-changed', (isDark) => callback(isDark === true)),
  };

  window.desktopAPI = bridge;
}

/** 为通知窗口注入 `window.notificationAPI` 桌面桥（仅在 Tauri 宿主下生效）。 */
export function installTauriNotificationBridge(): void {
  if (!isTauriRuntime() || window.notificationAPI) return;

  window.notificationAPI = {
    onData: (callback) => subscribeTauriEvent<NotificationData>('notification:data', callback),
    setHover: (hovered) => invoke<boolean>(SHELL_CMD.notificationSetHover, {hovered: hovered === true}),
    activate: () => invoke<boolean>(SHELL_CMD.notificationActivate),
    dismiss: () => invoke<boolean>(SHELL_CMD.notificationDismiss),
  };
}

/** 为插件悬浮窗口页注入 `window.pluginWindowAPI` 桌面桥（仅在 Tauri 宿主下生效）。 */
export function installTauriPluginWindowBridge(): void {
  if (!isTauriRuntime() || window.pluginWindowAPI) return;

  const params = new URLSearchParams(window.location.search);
  const pluginId = (params.get('plugin') ?? '').trim();
  const windowId = (params.get('window') ?? '').trim();

  const cursorListeners = new Set<(point: {x: number; y: number}) => void>();
  let cursorSubscribed = false;
  let cursorUnlisten: (() => void) | null = null;

  window.pluginWindowAPI = {
    id: windowId,
    pluginId,
    show: () => invoke<boolean>(SHELL_CMD.pluginWindowShow),
    hide: () => invoke<boolean>(SHELL_CMD.pluginWindowHide),
    toggle: () => invoke<boolean>(SHELL_CMD.pluginWindowToggle),
    isVisible: () => invoke<boolean>(SHELL_CMD.pluginWindowIsVisible),
    setClickThrough: (ignore: boolean) =>
      invoke<boolean>(SHELL_CMD.pluginWindowSetClickThrough, {ignore: Boolean(ignore)}),
    setPosition: (x: number, y: number) => invoke(SHELL_CMD.pluginWindowSetPosition, {x, y}),
    getBounds: () => invoke(SHELL_CMD.pluginWindowGetBounds),
    beginDrag: () => invoke<boolean>(SHELL_CMD.pluginWindowBeginDrag),
    endDrag: () => invoke(SHELL_CMD.pluginWindowEndDrag),
    animateTo: (
      target: {readonly x?: number; readonly y?: number},
      options?: {readonly durationMs?: number; readonly easing?: string},
    ) => invoke(SHELL_CMD.pluginWindowAnimateTo, {target, options}),
    onCursor: (
      handler: (point: {x: number; y: number}) => void,
      options?: {readonly intervalMs?: number},
    ) => {
      if (typeof handler !== 'function') return () => {};
      cursorListeners.add(handler);
      if (!cursorSubscribed) {
        cursorSubscribed = true;
        cursorUnlisten = subscribeTauriEvent<{x: number; y: number}>(
          'plugin-window:cursor',
          (point) => {
            for (const listener of [...cursorListeners]) {
              try {
                listener(point);
              } catch {
                // 单个监听器异常不中断其他监听器
              }
            }
          },
        );
        invokeQuiet(SHELL_CMD.pluginWindowCursorSubscribe, {intervalMs: options?.intervalMs});
      }
      return () => {
        cursorListeners.delete(handler);
        if (cursorListeners.size === 0 && cursorSubscribed) {
          cursorSubscribed = false;
          cursorUnlisten?.();
          cursorUnlisten = null;
          invokeQuiet(SHELL_CMD.pluginWindowCursorUnsubscribe);
        }
      };
    },
    onCommand: (handler: (command: string, payload?: unknown) => void) => {
      if (typeof handler !== 'function') return () => {};
      return subscribeTauriEvent<{command?: string; payload?: unknown}>(
        'plugin-window:command',
        (data) => {
          if (data?.command) handler(data.command, data.payload);
        },
      );
    },
    onVisibilityChange: (handler: (visible: boolean) => void) => {
      if (typeof handler !== 'function') return () => {};
      return subscribeTauriEvent<boolean>('plugin-window:visibility', (visible) =>
        handler(Boolean(visible)),
      );
    },
    openContextMenu: (items: readonly MenuItemSpec[]) => {
      invokeQuiet(SHELL_CMD.pluginWindowOpenContextMenu, {items});
    },
    prefersReducedMotion: () => invoke<boolean>(SHELL_CMD.pluginWindowPrefersReducedMotion),
  };
}
