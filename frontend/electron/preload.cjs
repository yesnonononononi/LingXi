const { contextBridge, ipcRenderer, webUtils } = require('electron');

/**
 * 当前档位的默认后端 origin（安装版 8088 / 开发版 8089），主进程是唯一真源。
 *
 * <p>渲染层在开发态走 Vite 代理，请求基址是空串；凭证与「当前后端」判定却按后端
 * origin 记账，所以这个值必须在页面跑起来之前就到手，取同步通道。</p>
 */
const DEFAULT_BACKEND_ORIGIN = ipcRenderer.sendSync('remote:default-origin') || '';

contextBridge.exposeInMainWorld('electronAPI', {
  /** 当前档位的默认后端 origin；非桌面端不存在这个字段。 */
  defaultBackendOrigin: DEFAULT_BACKEND_ORIGIN,
  /**
   * 选中的本地文件 → 磁盘绝对路径。
   *
   * <p>Electron 32 起渲染层的 `File.path` 已删除，路径只能由 preload 用 `webUtils.getPathForFile` 取；
   * 拿不到绝对路径就无法走「按路径读盘」的引用链路（文本文件附件的唯一入口）。</p>
   */
  pathForFile: (file) => webUtils.getPathForFile(file),
  /**
   * 远程接入凭证（Bearer token），按后端地址取。
   *
   * <p>同一台桌面端可以同时记着多台后端，每台一份凭证，互不混用。
   * 返回 null 表示这台后端尚未接入或凭证已过期，调用方需区分“没接入”与“后端未起”。</p>
   */
  authToken: (baseUrl) => ipcRenderer.invoke('remote:auth-token', baseUrl),
  /**
   * 强制重新握手换一张凭证（核对后端指纹 -> 领挑战串 -> 用私钥签名）。
   *
   * <p>返回 `{token, failure}`：跨 IPC 抛错会丢掉 `code`，渲染层就分不清「后端身份已变化」
   * 与「尚未接入」，因此失败原因必须随结果回传。</p>
   */
  renewRemoteToken: (baseUrl) => ipcRenderer.invoke('remote:auth-renew', baseUrl),
  /** 已知后端清单（含每台是否有可用凭证）。*/
  listRemoteBackends: () => ipcRenderer.invoke('remote:backends'),
  /** 用一次性接入码接入一台后端。*/
  bootstrapRemote: (request) => ipcRenderer.invoke('remote:bootstrap', request),
  /** 删掉一台后端的记录与凭证（后端身份变化后靠它重来）。*/
  removeRemoteBackend: (instanceId) => ipcRenderer.invoke('remote:backends-remove', instanceId),
  /**
   * 当前后端是否运行在本机（两端机器标识相等即同机）。
   *
   * <p>文件选择器、本地文件预览、工作区目录树都靠它分流：同机才读客户端磁盘。</p>
   */
  isLocalBackend: (baseUrl) => ipcRenderer.invoke('host-identity:is-local-backend', baseUrl),
  previewFile: (request) => ipcRenderer.invoke('file-preview:read', request),
  openFile: (request) => ipcRenderer.invoke('file-preview:open', request),
  revealFile: (request) => ipcRenderer.invoke('file-preview:reveal', request),
  unwatchFile: (watchId) => ipcRenderer.invoke('file-preview:unwatch', watchId),
  /** 工作区目录树：列一个目录的直接子项（只接受工作区内相对路径） */
  listPreviewDir: (request) => ipcRenderer.invoke('file-preview:list-dir', request),
  /** 工作区目录树筛选：按文件名递归搜索（忽略规则与目录树一致） */
  searchPreviewFiles: (request) => ipcRenderer.invoke('file-preview:search', request),
  /** @ 引用读取工作区文档/文本附件原始字节用于上传 */
  readWorkspaceAttachment: (request) => ipcRenderer.invoke('file-preview:read-attachment', request),
  /** @ 引用读取工作区图片字节用于草稿图片上传 */
  readWorkspaceImage: (request) => ipcRenderer.invoke('file-preview:read-image', request),
  /** 拉取会话文件附件并用系统默认程序打开（高危脚本扩展名降级到文件管理器定位） */
  openSessionAttachment: (request) => ipcRenderer.invoke('file-preview:open-session-attachment', request),
  /** 只把会话文件附件拉到本机临时目录并返回绝对路径，不调起任何系统程序 */
  materializeSessionAttachment: (request) => ipcRenderer.invoke('file-preview:materialize-session-attachment', request),
  /** 设计原型落盘（仅限工作区 .lingxi/design/*.html） */
  writeDesignDocument: (request) => ipcRenderer.invoke('design-doc:write', request),
  onFileChanged: (callback) => {
    const listener = (_event, change) => callback(change);
    ipcRenderer.on('file-preview:changed', listener);
    return () => ipcRenderer.removeListener('file-preview:changed', listener);
  },
  /** 调起系统原生目录选择器，返回所选文件夹绝对物理路径 */
  selectDirectory: () => ipcRenderer.invoke('dialog:select-directory'),
  /** 在文件管理器中打开用户级记忆目录（~/.lingxi/memory，路径由主进程自己拼） */
  openMemoryDir: () => ipcRenderer.invoke('memory:open-dir'),
  /**
   * 主页背景（图片文件只在主进程落盘；渲染层全程只拿「文件名 + data URL」，
   * 永远不接触路径 —— 目录穿越在主进程侧就被文件名白名单挡掉）。
   */
  background: {
    /** 选图并落地保存；返回 { ok, fileName, dataUrl, width, height }，取消时 { ok:false, canceled:true } */
    pick: () => ipcRenderer.invoke('background:pick'),
    /** 按文件名读回 data URL（只接受纯文件名，非法名返回 { ok:false, error }） */
    load: (fileName) => ipcRenderer.invoke('background:load', fileName),
    /** 清除本机背景图片文件 */
    clear: () => ipcRenderer.invoke('background:clear'),
  },
  /** 前端插件：只能按 id 读已安装插件，安装必须经用户在系统对话框中选目录。 */
  plugins: {
    list: () => ipcRenderer.invoke('plugins:list'),
    /** 加载前体检：依赖、node 运行时、权限声明；失败时整体不加载。 */
    inspect: (pluginId) => ipcRenderer.invoke('plugins:inspect', pluginId),
    readEntry: (pluginId) => ipcRenderer.invoke('plugins:read-entry', pluginId),
    readAsset: (request) => ipcRenderer.invoke('plugins:read-asset', request),
    installFromDir: () => ipcRenderer.invoke('plugins:install-from-dir'),
    /** 选插件安装包并返回摘要（含所需能力），此步不安装。 */
    pickZip: () => ipcRenderer.invoke('plugins:pick-zip'),
    /** 安装刚才选中的包；permissions 必须覆盖清单声明的全部能力，否则主进程拒绝。 */
    installFromZip: (permissions) => ipcRenderer.invoke('plugins:install-from-zip', {permissions}),
    /** 按安装时记录的源目录重刷快照（开发态改完插件不用重复走两次选目录）。 */
    refresh: (pluginId) => ipcRenderer.invoke('plugins:refresh', pluginId),
    uninstall: (pluginId) => ipcRenderer.invoke('plugins:uninstall', pluginId),
    openDir: () => ipcRenderer.invoke('plugins:open-dir'),
    /**
     * 插件自己的 node 运行时（utilityProcess）。
     *
     * <p>启动前的目录解析、体检、`native` 权限判定全在主进程；渲染层只发意图。
     * 进程是用户级权限，UI 必须标注「以本机用户权限执行」。</p>
     */
    runtimeStart: (pluginId) => ipcRenderer.invoke('plugins:runtime-start', pluginId),
    runtimeStop: (pluginId) => ipcRenderer.invoke('plugins:runtime-stop', pluginId),
    runtimeCall: (request) => ipcRenderer.invoke('plugins:runtime-call', request),
    runtimeStatus: (pluginId) => ipcRenderer.invoke('plugins:runtime-status', pluginId),
    /** 页面重载不销毁 webContents，卸载时由渲染层主动收自己的进程。 */
    runtimeStopAll: () => ipcRenderer.invoke('plugins:runtime-stop-all'),
    windows: {
      registerPlugin: (manifest) => ipcRenderer.invoke('plugin-windows:register-plugin', manifest),
      unregisterPlugin: (pluginId) => ipcRenderer.invoke('plugin-windows:unregister-plugin', pluginId),
      open: (pluginId, winId) => ipcRenderer.invoke('plugin-windows:open', { pluginId, winId }),
      close: (pluginId, winId) => ipcRenderer.invoke('plugin-windows:close', { pluginId, winId }),
      closeAll: (pluginId) => ipcRenderer.invoke('plugin-windows:close-all', pluginId),
      show: (pluginId, winId) => ipcRenderer.invoke('plugin-windows:show', { pluginId, winId }),
      hide: (pluginId, winId) => ipcRenderer.invoke('plugin-windows:hide', { pluginId, winId }),
      toggle: (pluginId, winId) => ipcRenderer.invoke('plugin-windows:toggle', { pluginId, winId }),
      list: (pluginId) => ipcRenderer.invoke('plugin-windows:list', pluginId),
      sendCommand: (pluginId, winId, command, payload) =>
        ipcRenderer.invoke('plugin-windows:send-command', { pluginId, winId, command, payload }),
      prefersReducedMotion: () => ipcRenderer.invoke('plugin-windows:prefers-reduced-motion'),
    },
    onRuntimeEvent: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('plugins:runtime-event', listener);
      return () => ipcRenderer.removeListener('plugins:runtime-event', listener);
    },
  },
  /** 重启应用（数据目录变更后需要重启才生效）；主进程会校验调用来源 */
  /** 插件通用受控本地文件系统（目录授权、读文本/目录、私有数据文件与 lx-media:// 流式协议）。 */
  hostFs: {
    pickDirectory: (request) => ipcRenderer.invoke('host-fs:pick-directory', request),
    listGrants: (request) => ipcRenderer.invoke('host-fs:list-grants', request),
    readDir: (request) => ipcRenderer.invoke('host-fs:read-dir', request),
    readText: (request) => ipcRenderer.invoke('host-fs:read-text', request),
    readSubdirTextBatch: (request) => ipcRenderer.invoke('host-fs:read-subdir-text-batch', request),
    importFile: (request) => ipcRenderer.invoke('host-fs:import-file', request),
    listDataFiles: (request) => ipcRenderer.invoke('host-fs:list-data-files', request),
    deleteDataFile: (request) => ipcRenderer.invoke('host-fs:delete-data-file', request),
  },
  /**
   * 系统级快捷键通道：只有渲染层做不到的「应用失焦也触发」才走主进程。
   *
   * <p>`syncSystem` 是整表覆盖：送完整清单，主进程先撤再按表注册；
   * 被其它应用占用而注册失败的动作 id 会回来，由设置页提示。</p>
   */
  shortcuts: {
    syncSystem: (entries) => ipcRenderer.invoke('plugin-shortcuts:sync', entries),
    onTriggered: (callback) => {
      const listener = (_event, actionId) => callback(actionId);
      ipcRenderer.on('plugin-shortcuts:triggered', listener);
      return () => ipcRenderer.removeListener('plugin-shortcuts:triggered', listener);
    },
  },
  relaunchApp: () => ipcRenderer.invoke('app:relaunch'),
  /** 退出应用（标题栏菜单条）；主进程仍走 before-quit / will-quit 的收尾链路。 */
  quitApp: () => ipcRenderer.invoke('app:quit'),
  /** 重载主窗口页面（视图 → 重载页面）；经主进程调用 webContents.reload 绕开 will-navigate 防护。 */
  reloadPage: () => ipcRenderer.invoke('app:reload'),
  /** 仅主页面使用，网页视图不加载此 preload。 */
  projectPage: {
    command: (request) => ipcRenderer.invoke('project-page:command', request),
    layout: (request) => ipcRenderer.invoke('project-page:layout', request),
    /** 把当前语言的右键菜单文案推给主进程，原生菜单没有 i18n 运行时。 */
    setLabels: (labels) => ipcRenderer.invoke('project-page:labels', labels),
    onEvent: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('project-page:event', listener);
      return () => ipcRenderer.removeListener('project-page:event', listener);
    },
    onShowWithAgent: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('project-page:show-with-agent', listener);
      return () => ipcRenderer.removeListener('project-page:show-with-agent', listener);
    },
    onEnsureOpen: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('project-page:ensure-open', listener);
      return () => ipcRenderer.removeListener('project-page:ensure-open', listener);
    },
  },
  browserMcp: {
    getStatus: () => ipcRenderer.invoke('browser-mcp:get-status'),
    start: () => ipcRenderer.invoke('browser-mcp:start'),
    stop: () => ipcRenderer.invoke('browser-mcp:stop'),
  },
  designMcp: {
    onRequest: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('design-mcp:request', listener);
      return () => ipcRenderer.removeListener('design-mcp:request', listener);
    },
    respond: (payload) => ipcRenderer.send('design-mcp:response', payload),
  },
  /** 插件 MCP 网关：宿主服务写用，插件代码拿不到（插件只通过 ctx.mcp.publish 声明工具） */
  pluginMcp: {
    sync: (pluginId, tools) => ipcRenderer.invoke('plugin-mcp:sync', {pluginId, tools}),
    onRequest: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('plugin-mcp:request', listener);
      return () => ipcRenderer.removeListener('plugin-mcp:request', listener);
    },
    respond: (payload) => ipcRenderer.send('plugin-mcp:response', payload),
  },
  /** 发送任务通知（自绘云母卡片，系统不支持时退回原生横幅） */
  notify: (options) => ipcRenderer.invoke('notify', options),
  /**
   * 订阅「用户点了通知」事件。返回取消订阅函数。
   *
   * 回调收到 { sessionId, kind }：主进程负责唤起窗口，渲染层负责切到对应会话。
   */
  onNotificationActivate: (callback) => {
    const listener = (_event, payload) => callback(payload);
    ipcRenderer.on('notification:activate', listener);
    return () => ipcRenderer.removeListener('notification:activate', listener);
  },

  /**
   * 同步原生标题栏主题：布尔值=显式明暗，'system'=把原生主题交还系统。
   * resolve 出主进程权威的系统明暗（跟随系统时渲染层要靠它校正自己那份缓存）。
   */
  setTitleBarTheme: value => ipcRenderer.invoke('window:set-titlebar-theme', value),
  /** 订阅系统明暗变化；返回取消订阅函数。 */
  onNativeThemeChange: (callback) => {
    const listener = (_event, isDark) => callback(isDark === true);
    ipcRenderer.on('window:native-theme-changed', listener);
    return () => ipcRenderer.removeListener('window:native-theme-changed', listener);
  },
  /**
   * 文本编辑命令（右键菜单）。渲染层的 execCommand('paste') 被 Chromium 禁用，
   * 剪切/复制/粘贴/全选一律交主进程按白名单派发。
   */
  edit: (command) => ipcRenderer.invoke('edit:command', command),
  /**
   * 图片动作（右键菜单的复制图片 / 保存图片）。
   *
   * 字节由渲染层取好再交过来（`blob:` 图源只有渲染进程能解析），保存位置由用户在系统
   * 对话框里选 —— 渲染层没有任何路径入参。
   */
  image: {
    copy: (bytes) => ipcRenderer.invoke('image:copy', bytes),
    save: (bytes, suggestedName) => ipcRenderer.invoke('image:save', bytes, suggestedName),
  },
  // 窗口创建参数不会随页面热更新，不能凭接口存在就展示第二层标题栏。
  customTitleBar: process.argv.includes('--lingxi-custom-titlebar'),
  /** 当前宿主系统平台 (win32 / darwin / linux) */
  platform: process.platform,

  // ────────────────────────────────────────────────────────────
  // 自动更新
  // ⚠️ 渲染层只能「读状态」和「发意图」。所有下载/校验/安装都在主进程完成，
  //    这里不做任何 URL 拼接、不做任何文件操作 —— 那是最容易被注入利用的部分。
  // ────────────────────────────────────────────────────────────
  updater: {
    /** 拉取当前更新状态初值；主进程会校验调用来源，非法来源返回 null */
    getState: () => ipcRenderer.invoke('update:get-state'),
    /** 手动检查更新 */
    check: () => ipcRenderer.invoke('update:check'),
    /** 下载已发现的更新 */
    download: () => ipcRenderer.invoke('update:download'),
    /** 安装并重启应用 */
    install: () => ipcRenderer.invoke('update:install'),
    /** 在文件管理器中定位更新日志（排障用） */
    openLog: () => ipcRenderer.invoke('update:open-log'),
    /**
     * 订阅更新状态。返回取消订阅函数。
     * 回调收到 { state, currentVersion, availableVersion?, releaseNotes?, forceupdate?, ... }
     */
    onState: (callback) => {
      const listener = (_event, state) => callback(state);
      ipcRenderer.on('update:state', listener);
      return () => ipcRenderer.removeListener('update:state', listener);
    },
  },
});
