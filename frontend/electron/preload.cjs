const { contextBridge, ipcRenderer } = require('electron');

contextBridge.exposeInMainWorld('electronAPI', {
  previewFile: (request) => ipcRenderer.invoke('file-preview:read', request),
  openFile: (request) => ipcRenderer.invoke('file-preview:open', request),
  revealFile: (request) => ipcRenderer.invoke('file-preview:reveal', request),
  unwatchFile: (watchId) => ipcRenderer.invoke('file-preview:unwatch', watchId),
  onFileChanged: (callback) => {
    const listener = (_event, change) => callback(change);
    ipcRenderer.on('file-preview:changed', listener);
    return () => ipcRenderer.removeListener('file-preview:changed', listener);
  },
  /** 调起系统原生目录选择器，返回所选文件夹绝对物理路径 */
  selectDirectory: () => ipcRenderer.invoke('dialog:select-directory'),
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
  /** 重启应用（数据目录变更后需要重启才生效）；主进程会校验调用来源 */
  relaunchApp: () => ipcRenderer.invoke('app:relaunch'),
  /**
   * 项目页面预览（阶段一）：主进程只回传**目标 iframe** 的加载诊断事件。
   * watch 带上 origin + generation，事件里的 generation 由渲染层用来丢弃迟到结果。
   */
  projectPage: {
    watch: (request) => ipcRenderer.invoke('project-page:watch', request),
    unwatch: () => ipcRenderer.invoke('project-page:unwatch'),
    onEvent: (callback) => {
      const listener = (_event, payload) => callback(payload);
      ipcRenderer.on('project-page:event', listener);
      return () => ipcRenderer.removeListener('project-page:event', listener);
    },
  },
  /**
   * 项目页面编辑通道（阶段二）：Glide 服务的启停、状态与地址预填。
   *
   * <p>渲染层只提交 `{baseUrl, sessionId, targetUrl}`——**不能提交路径**：工作区一律由主进程
   * 从后端 `/workspace/find/{id}` 的 `hostDir` 解析并 realpath 校验，这是安全边界而不是实现细节。</p>
   */
  glide: {
    /** 启动（或复用）编辑服务；返回 {editorUrl, editorPort, targetPort, workspaceRoot, pid, version, runtimeSource} */
    start: (request) => ipcRenderer.invoke('glide:start', request),
    /** 停止全部实例并回收副作用；返回 {stopped, writesUnconfirmed} */
    stop: () => ipcRenderer.invoke('glide:stop'),
    /** 当前实例状态快照数组 */
    status: () => ipcRenderer.invoke('glide:status'),
    /** 向编辑器帧预填代理地址（fail-soft：applied 为 false 时界面给手工粘贴提示） */
    prefill: (request) => ipcRenderer.invoke('glide:prefill', request),
    /** 订阅状态推送（主进程广播）；返回取消订阅函数 */
    onState: (callback) => {
      const listener = (_event, snapshot) => callback(snapshot);
      ipcRenderer.on('glide:state', listener);
      return () => ipcRenderer.removeListener('glide:state', listener);
    },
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

  setTitleBarTheme: (isDark) => ipcRenderer.invoke('window:set-titlebar-theme', isDark),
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
