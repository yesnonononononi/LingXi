const { app, BrowserWindow, BaseWindow, WebContentsView, session, ipcMain, dialog, shell, Tray, Menu, Notification, nativeTheme, nativeImage, clipboard, ClipboardItem, systemPreferences, protocol, utilityProcess, screen, globalShortcut } = require('electron');
const path = require('path');
const fs = require('fs');
const {randomUUID} = require('node:crypto');
const backend = require('./backend.cjs');
const { registerFilePreview } = require('./file-preview.cjs');
const { isLocalBackend } = require('./host-identity.cjs');
const { registerProjectPagePreview } = require('./project-page/index.cjs');
const { registerDesignMcpBridge } = require('./design-mcp-bridge.cjs');
const { createBrowserMcpServer } = require('./browser-mcp-server.cjs');
const { createPluginMcpGateway } = require('./plugin-mcp-gateway.cjs');
const { registerBackgroundImages } = require('./background-images.cjs');
const { registerPluginsManager, resolveBuiltinPluginsRoot, prepareBuiltinPlugins } = require('./plugins-manager.cjs');
const pluginProtocol = require('./plugin-protocol.cjs');
const { registerPluginRuntime } = require('./plugin-runtime.cjs');
const { registerPluginHostFs } = require('./plugin-host-fs.cjs');
const { registerPluginWindows } = require('./plugin-windows.cjs');
const { registerImageActions } = require('./image-actions.cjs');
const { registerPluginShortcuts } = require('./plugin-shortcuts.cjs');
const { registerNotificationWindow, normalizePayload } = require('./notification-window.cjs');
const { resolveUserDataDir } = require('./user-data-dir.cjs');
const { createRemoteIdentity } = require('./remote-identity.cjs');

const { createUpdater } = require('./updater.cjs');

// 生产环境下关闭默认冗余的控制台警告
process.env['ELECTRON_DISABLE_SECURITY_WARNINGS'] = 'true';

// 开发宿主与安装版不能共用任务栏分组，否则 Windows 会复用另一侧的图标关联。
const windowsAppId = app.isPackaged ? 'com.lingxi.lx' : 'com.lingxi.lx.development';
if (process.platform === 'win32') {
  app.setAppUserModelId(windowsAppId);
}

// 产品名的唯一真源：Electron 的原生对话框（window.alert 等 JS 对话框）标题取 app.name，
// 而 app.name 缺省读 package.json 的 name —— 该字段已改为 LingXi，这里的显式设置保持幂等，
// 也兜住「有人把 package.json 的 name 改回历史名」的情况。
// 必须在任何 app.getPath('userData') 之前调用，否则默认目录已按当时的名字算出来。
app.setName('LingXi');

// 数据目录的解析与迁移只有一个入口（electron/user-data-dir.cjs）：产品名一改，
// Electron 算出来的就是空目录，老用户的数据还在历史包名的目录里躺着。
// 这一步必须在 app.whenReady 之前完成，否则 Chromium 已经按旧路径建好 profile。
app.setPath('userData', resolveUserDataDir({
  appDataDir: app.getPath('appData'),
  isPackaged: app.isPackaged,
}));

/**
 * 远程接入身份：设备私钥、已知后端清单与每后端凭证，统一落在 userData 下。
 *
 * <p>主进程独占这份状态，渲染层只能通过 IPC 间接拿到某台后端的凭证 ——
 * 私钥永远不出主进程，也就不会被页面里渲染的任何内容读到。</p>
 */
const remoteIdentity = createRemoteIdentity({
  dir: path.join(app.getPath('userData'), 'remote-identity'),
  localBootstrapCodePath: app.isPackaged
    ? undefined
    : path.resolve(__dirname, '..', '..', '.lingxi', 'development', 'remote', 'bootstrap-code'),
});

// 同一版本只保留一个窗口；开发与安装版各有自己的 userData 和锁。
// 必须在 whenReady 之前调用，否则拿不到锁的进程窗口已经建出来了。
const gotSingleInstanceLock = app.requestSingleInstanceLock();
if (!gotSingleInstanceLock) {
  app.quit();
}

let mainWindow = null;
let splashWindow = null;
let tray = null;
let isQuiting = false;
let backendStopped = false;
/**
 * 主动重启（数据目录变更后切换生效）标记。
 *
 * <p>重启时要先停后端，而停后端会触发 onCrash —— 那是「意外退出」的告警路径，
 * 这里必须能被识别成主动行为，否则用户会先看到一句「后端服务已停止」的错误框。</p>
 */
let relaunching = false;
const closeFilePreviews = registerFilePreview({
  ipcMain,
  shell,
  getWindow: () => mainWindow,
  getAuthToken: (baseUrl) => remoteIdentity.tokenFor(baseUrl),
});
/**
 * 同机判据：后端与客户端是否同一台机器。
 *
 * <p>判据单点放在主进程，渲染层与文件预览都问它 —— 两份实现必然漂移，而这里判错的代价是
 * 拿客户端路径去糊另一台机器的后端。</p>
 */
ipcMain.handle('host-identity:is-local-backend', (event, baseUrl) => {
  if (!assertTrustedSender(event)) throw new Error('调用方不可信');
  return isLocalBackend(baseUrl);
});
/** 插件系统级快捷键：应用失焦时也要能触发插件动作。 */
registerPluginShortcuts({ ipcMain, app, globalShortcut, getWindow: () => mainWindow });

const designMcpBridge = registerDesignMcpBridge({ ipcMain, getWindow: () => mainWindow, BrowserWindow });
/** 网页独立于主页面，保留主窗口原有外链策略。 */
const projectPagePreview = registerProjectPagePreview({
  ipcMain,
  getWindow: () => mainWindow,
  WebContentsView,
  session,
  Menu,
  nativeTheme,
  nativeImage,
  designBridge: designMcpBridge,
  // 面板收起时承载网页视图的隐藏窗口：留在主窗口里会让 Chromium 把视口算成 0×0，
  // 且没有合成帧（截图会被判定「display surface 不可用」）。放到常规桌面坐标配合全透明与鼠标穿透即可，
  // 既不进任务栏、不抢焦点，也避免暴露 -20000 这种极端异常 screenX/screenY 指纹。
  createOffstageHost: size => {
    const win = new BaseWindow({
      show: false,
      width: size.width,
      height: size.height,
      x: 0,
      y: 0,
      opacity: 0,
      frame: false,
      skipTaskbar: true,
      focusable: false,
    });
    win.setIgnoreMouseEvents(true);
    return win;
  },
});
const browserMcpServer = createBrowserMcpServer({ automation: projectPagePreview.automation, designBridge: designMcpBridge });

const assertMainFrameSender = (event) => {
  if (!mainWindow || mainWindow.isDestroyed() || event.sender !== mainWindow.webContents || !event.senderFrame || event.senderFrame !== mainWindow.webContents.mainFrame) {
    throw new Error('仅允许主窗口主框架调用');
  }
};

ipcMain.handle('browser-mcp:get-status', (event) => {
  try {
    assertMainFrameSender(event);
    return { ok: true, data: browserMcpServer.getStatus() };
  } catch (error) {
    return { ok: false, error: error.message };
  }
});

ipcMain.handle('browser-mcp:start', async (event) => {
  try {
    assertMainFrameSender(event);
    return { ok: true, data: await browserMcpServer.start() };
  } catch (error) {
    return { ok: false, error: error.message };
  }
});

ipcMain.handle('browser-mcp:stop', async (event) => {
  try {
    assertMainFrameSender(event);
    return { ok: true, data: await browserMcpServer.stop() };
  } catch (error) {
    return { ok: false, error: error.message };
  }
});

/** 插件工具调用等渲染层应答的上限：插件 handler 挂死不能把后端那条连接一起拖住。 */
const PLUGIN_TOOL_TIMEOUT_MS = 60_000;
/** requestId → {resolve, reject, timer}；只在主进程内配对，不落盘。 */
const pendingPluginToolCalls = new Map();

const pluginMcpGateway = createPluginMcpGateway({
  dispatch: (pluginId, name, args) => requestPluginToolFromRenderer(pluginId, name, args),
});

/**
 * 把工具调用转给渲染层插件代码执行。
 *
 * <p>插件 handler 是插件自己写的函数，只能在渲染层跑（那里才有插件上下文与 UI）；
 * 主进程负责请求/应答配对与超时，超时后不再等——让后端把明确的失败回给模型。</p>
 */
function requestPluginToolFromRenderer(pluginId, name, args) {
  const target = mainWindow && !mainWindow.isDestroyed() ? mainWindow.webContents : null;
  if (!target) return Promise.reject(new Error('界面窗口不可用，插件工具无法执行'));
  const requestId = randomUUID();
  return new Promise((resolve, reject) => {
    const timer = setTimeout(() => {
      pendingPluginToolCalls.delete(requestId);
      reject(new Error('插件工具执行超时'));
    }, PLUGIN_TOOL_TIMEOUT_MS);
    pendingPluginToolCalls.set(requestId, {resolve, reject, timer});
    target.send('plugin-mcp:request', {requestId, pluginId, name, args});
  });
}

/** 结算在飞调用：插件页面已经重载或销毁，再等下去只会等成一条超时错误。 */
function settlePendingPluginToolCalls(reason) {
  for (const [requestId, pending] of pendingPluginToolCalls) {
    clearTimeout(pending.timer);
    pending.reject(new Error(reason));
    pendingPluginToolCalls.delete(requestId);
  }
}

ipcMain.on('plugin-mcp:response', (event, payload) => {
  if (!mainWindow || mainWindow.isDestroyed() || event.sender !== mainWindow.webContents) return;
  const requestId = payload?.requestId;
  if (typeof requestId !== 'string') return;
  const pending = pendingPluginToolCalls.get(requestId);
  if (!pending) return;
  clearTimeout(pending.timer);
  pendingPluginToolCalls.delete(requestId);
  if (payload.ok) {
    pending.resolve(payload.result);
  } else {
    pending.reject(new Error(typeof payload.error === 'string' && payload.error ? payload.error : '插件工具执行失败'));
  }
});

ipcMain.handle('plugin-mcp:sync', async (event, payload) => {
  try {
    assertMainFrameSender(event);
    return { ok: true, data: await pluginMcpGateway.sync(payload?.pluginId, payload?.tools) };
  } catch (error) {
    return { ok: false, error: error.message };
  }
});

// 开发态判定（与 createWindow 内保持一致）：开发态允许缺后端产物，由开发者在 IDE 里起后端
const isDev = !app.isPackaged || process.env.NODE_ENV === 'development' || process.argv.includes('--dev');

/** 应用根目录（打包后为 resources/app）；通知窗口按它解析 dist/notification.html。 */
const frontendRoot = path.resolve(__dirname, '..');

/**
 * 自绘通知窗口管理器。
 *
 * <p>放在这里（而不是 main 顶部）是因为它需要 isDev 与 frontendRoot 才能解析入口页面，
 * 且必须在任何 notify IPC 之前完成注册。</p>
 */
const notifications = registerNotificationWindow({
  ipcMain,
  getWindow: () => mainWindow,
  isDev,
  frontendRoot,
});

protocol.registerSchemesAsPrivileged([
  {
    scheme: 'lx-media',
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      stream: true,
      corsEnabled: true,
    },
  },
  {
    // 插件包资源：标准 scheme 才有 host 结构（host 当插件 id），secure + corsEnabled
    // 才能被渲染进程跨源 import 与 fetch
    scheme: pluginProtocol.SCHEME,
    privileges: {
      standard: true,
      secure: true,
      supportFetchAPI: true,
      stream: true,
      corsEnabled: true,
    },
  },
]);


// 后端日志与工作目录都放 userData：安装到 Program Files 后应用目录不可写
const userDataDir = app.getPath('userData');
const backendLogPath = path.join(userDataDir, 'logs', 'backend.log');
const mainLogPath = path.join(userDataDir, 'logs', 'main.log');

/**
 * 主进程未捕获异常/未处理拒绝的兜底：**只记日志，绝不弹框**。
 *
 * <p><b>为什么必须自己登记监听器</b>：Electron 在「除它自己以外没有任何 uncaughtException
 * 监听器」时，会弹一个 `A JavaScript error occurred in the main process` 的原生错误框。
 * agent 运行期驱动的一切都跑在主进程里（浏览器自动化 MCP、网页预览、扩展包读写、图片动作），
 * 那些脚本报错属于**内部错误**，弹给用户只有一个效果：让用户以为是自己弄坏了什么。</p>
 *
 * <p><b>为什么只写文件不弹框</b>：真正的用户级故障都有显式出口（后端崩溃走 onCrash 的
 * showErrorBox、启动失败走 createWindow 的兜底），兜底通道不该越权替它们发言。</p>
 */
const logMainFailure = (kind, error) => {
  const detail = error instanceof Error ? (error.stack || `${error.name}: ${error.message}`) : String(error);
  console.error(`[main] ${kind}: ${detail}`);
  try {
    fs.mkdirSync(path.dirname(mainLogPath), {recursive: true});
    fs.appendFileSync(mainLogPath, `[${new Date().toISOString()}] ${kind}: ${detail}\n`);
  } catch (writeError) {
    // 日志写不进去也不能反过来把应用搞崩：只剩控制台一条记录。
    console.warn(`[main] 写主进程日志失败: ${(writeError && writeError.message) || writeError}`);
  }
};
process.on('uncaughtException', (error) => logMainFailure('uncaughtException', error));
process.on('unhandledRejection', (reason) => logMainFailure('unhandledRejection', reason));

// ---------------------------------------------------------------- 更新器日志

/**
 * 更新器日志独立成一个文件。
 *
 * 为什么不并进 backend.log：两者生命周期不同（后端每次启动一条新流，更新器在
 * 应用存活期常驻），且排查「为什么没更新」时需要一份干净、不被后端输出淹没的记录。
 * 只保留最近一次运行（覆盖写），避免无限增长。
 */
const updaterLogPath = path.join(userDataDir, 'logs', 'updater.log');
let updaterLogStream = null;
function ensureUpdaterLog() {
  if (updaterLogStream) return updaterLogStream;
  try {
    fs.mkdirSync(path.dirname(updaterLogPath), { recursive: true });
    updaterLogStream = fs.createWriteStream(updaterLogPath, { flags: 'w' });
  } catch {
    // 日志写不了不能影响更新功能本身，退化为只走控制台
    updaterLogStream = null;
  }
  return updaterLogStream;
}

const updaterLogger = {
  info(msg) {
    const line = `[${new Date().toISOString()}] [INFO] ${msg}`;
    console.log(`[Updater] ${msg}`);
    ensureUpdaterLog()?.write(`${line}\n`);
  },
  warn(msg) {
    const line = `[${new Date().toISOString()}] [WARN] ${msg}`;
    console.warn(`[Updater] ${msg}`);
    ensureUpdaterLog()?.write(`${line}\n`);
  },
  error(msg) {
    const line = `[${new Date().toISOString()}] [ERROR] ${msg}`;
    console.error(`[Updater] ${msg}`);
    ensureUpdaterLog()?.write(`${line}\n`);
  },
};

/**
 * 把更新状态推给渲染层。
 *
 * 只在窗口存活时推；窗口销毁（用户点了彻底退出）后静默丢弃 ——
 * 与 SseEventPublisher「无订阅者时静默丢弃」的处理保持一致，不阻塞主进程。
 */
function broadcastUpdateState(state) {
  if (!mainWindow || mainWindow.isDestroyed()) return;
  try {
    mainWindow.webContents.send('update:state', state);
  } catch {
    // 窗口正在销毁竞态下 send 会抛，忽略即可
  }
}

const updater = createUpdater({
  app,
  getWindow: () => mainWindow,
  broadcast: broadcastUpdateState,
  logger: updaterLogger,
});

/**
 * 所有更新类 IPC 的收发校验。
 *
 * ⚠️ 为什么每个 handler 都要查 event.sender：
 *    本应用 sandbox:false + 页面里可能渲染用户/模型产出的内容（含 iframe、外链）。
 *    不做来源校验的话，任何一个注入点都能调用更新接口 —— 而更新接口能触发
 *    「下载并执行一个可执行文件」，是最高的权限。这是本项目里最需要严格把关的入口。
 */
function assertTrustedSender(event) {
  return !!mainWindow && !mainWindow.isDestroyed() && event.sender === mainWindow.webContents;
}

/**
 * 主页背景图片 IPC（选图 / 读图 / 清除）。
 *
 * <p>与 file-preview 同构地做成独立模块：校验逻辑（文件名白名单、大小上限、解码校验、
 * 先写后删）全在 `background-images.cjs` 里，本文件只注入 electron 能力。
 * 三条 handler 都做来源校验 —— 渲染层虽然只拿文件名与 data URL，但落盘与删文件是高权限动作。</p>
 */
const backgroundImages = registerBackgroundImages({
  ipcMain,
  dialog,
  nativeImage,
  userDataDir,
  getWindow: () => mainWindow,
  assertTrustedSender,
});

/**
 * 内置插件根。
 *
 * <p>打包态是 `resources/plugins/*.zip`，启动时解压到 `userData/plugins-builtin/`
 * 再交给宿主（安装目录只读、且要与用户安装的插件同构）；开发态就是仓库 `plugins/` 目录。</p>
 */
const builtinPluginsSource = resolveBuiltinPluginsRoot({
  isPackaged: app.isPackaged,
  resourcesPath: process.resourcesPath,
  env: process.env,
});

const builtinPluginsRoot = prepareBuiltinPlugins({
  zipRoot: builtinPluginsSource,
  targetRoot: path.join(userDataDir, 'plugins-builtin'),
});

/**
 * 插件 node 运行时宿主：声明 `runtime.node` 的插件在 utilityProcess 里跑（终端靠它拿 node-pty）。
 *
 * <p>必须比插件管理器先建：覆盖安装、刷新快照、卸载都要先停掉旧进程，否则 Windows 上
 * 被占用的 `.node` 换不动，而旧进程还会继续跑旧代码。</p>
 */
const pluginRuntime = registerPluginRuntime({
  ipcMain,
  utilityProcess,
  userDataDir,
  builtinPluginsRoot,
  getWindow: () => mainWindow,
  assertTrustedSender,
});

const pluginsManager = registerPluginsManager({
  ipcMain,
  dialog,
  shell,
  getWindow: () => mainWindow,
  userDataDir,
  builtinPluginsRoot,
  assertTrustedSender,
  stopPluginRuntime: pluginId => pluginRuntime.stop(pluginId),
});

const pluginHostFs = registerPluginHostFs({
  ipcMain,
  dialog,
  userDataDir,
  getWindow: () => mainWindow,
  assertTrustedSender,
});

const pluginWindows = registerPluginWindows({
  ipcMain,
  BrowserWindow,
  screen,
  Menu,
  app,
  systemPreferences,
  userDataDir,
  frontendRoot: path.resolve(__dirname, '..'),
  isDev,
  devServerUrl: process.env.ELECTRON_URL || 'http://localhost:5174',
  assertTrustedSender,
  onTrayChange: () => {
    if (tray) rebuildTrayMenu();
  },
});

/**
 * 图片右键动作（复制图片 / 保存图片）。
 *
 * <p>字节由渲染层取好再交过来（`blob:` 图源只有渲染进程能解析），主进程只做「写系统剪贴板」
 * 与「弹系统保存对话框 + 写盘」两件渲染层做不到的事。两条 handler 都做来源校验：
 * 写剪贴板会覆盖用户的剪贴板内容，弹对话框 + 写文件更是高权限动作。</p>
 */
const imageActions = registerImageActions({
  ipcMain,
  dialog,
  clipboard,
  ClipboardItem,
  nativeImage,
  downloadsDir: app.getPath('downloads'),
  getWindow: () => mainWindow,
  assertTrustedSender,
});

/** 启动遮罩：后端就绪前必须给用户反馈，否则首次启动会「点了没反应」好几秒 */
function createSplash() {
  splashWindow = new BrowserWindow({
    width: 380,
    height: 210,
    frame: false,
    resizable: false,
    center: true,
    show: true,
    alwaysOnTop: true,
    skipTaskbar: true,
    backgroundColor: '#ffffff',
    webPreferences: { contextIsolation: true, nodeIntegration: false },
  });

  const html = `<!DOCTYPE html><html><head><meta charset="utf-8"><style>
    html,body{margin:0;height:100%;background:white;color:#e2e8f0;
      font-family:"Segoe UI","Microsoft YaHei",sans-serif;display:flex;
      align-items:center;justify-content:center;flex-direction:column;gap:14px;user-select:none}
    .title{font-size:15px;font-weight:600;letter-spacing:.5px;color:black}
    .tip{font-size:12px;color:black}
    .bar{width:180px;height:3px;border-radius:2px;background:#e4e4e7;overflow:hidden}
    .bar::after{content:"";display:block;width:40%;height:100%;border-radius:2px;
      background:linear-gradient(90deg,#52525b,#0a0a0a);animation:slide 1.1s ease-in-out infinite}
    @keyframes slide{0%{transform:translateX(-110%)}100%{transform:translateX(280%)}}
  </style></head><body>
    <div class="title">LX</div>
    <div class="bar"></div>
    <div class="tip">奋力加载中…</div>
  </body></html>`;

  splashWindow.loadURL('data:text/html;charset=utf-8,' + encodeURIComponent(html));
}

function closeSplash() {
  if (splashWindow && !splashWindow.isDestroyed()) {
    splashWindow.destroy();
  }
  splashWindow = null;
}

/**
 * 配置应用菜单：移除 Electron 默认的 Ctrl/Cmd+R 与 Ctrl/Cmd+Shift+R 整窗重载快捷键，
 * 避免在终端（Ctrl+R 历史搜索）或内置浏览器中误触把主窗口直接刷掉；重载由左上角「视图 → 重载页面」触发。
 *
 * <p>Windows / Linux 已使用自绘标题栏菜单条，置空原生菜单可同时避免按 Alt 弹出系统菜单栏；
 * macOS 需保留最小 App/Edit/Window 菜单以维持 Cmd+C/V/X/A/Z 等原生编辑键。</p>
 */
function configureApplicationMenu() {
  if (process.platform === 'darwin') {
    Menu.setApplicationMenu(Menu.buildFromTemplate([
      { role: 'appMenu' },
      { role: 'editMenu' },
      { role: 'windowMenu' },
    ]));
    return;
  }
  Menu.setApplicationMenu(null);
}

function createWindow() {
  const iconPath = process.platform === 'win32'
    ? path.join(__dirname, 'resources/icon.ico')
    : path.join(__dirname, 'resources/icon.png');
  // 原生主题默认交给系统：渲染层的 prefers-color-scheme 只有在这时才反映真实系统值，
  // 「跟随系统」才读得到东西（用户选过显式明暗后，渲染层会自己改写 themeSource）。
  nativeTheme.themeSource = 'system';
  const icon = nativeImage.createFromPath(iconPath);
  mainWindow = new BrowserWindow({
    width: 1400,
    height: 900,
    // 最小宽度对应「单列窄窗」：侧栏到 1100 以下已经自动收起（useSidebarAutoCollapse），
    // 800 是去掉侧栏后仍能放下对话列 + 输入卡片工具栏的宽度。
    minWidth: 800,
    minHeight: 680,
    center: true,
    show: false,
    backgroundColor: '#09090b',
    title: 'LX',
    titleBarStyle: 'hidden',
    ...(process.platform !== 'darwin' ? {
      titleBarOverlay: { color: '#00000000', symbolColor: '#a1a1aa', height: 36 },
    } : {}),
    icon: icon,
    autoHideMenuBar: true,
    webPreferences: {
      preload: path.join(__dirname, 'preload.cjs'),
      additionalArguments: ['--lingxi-custom-titlebar'],
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: false,
      // 禁用后台节流，保证窗口最小化到托盘时长任务/SSE流依然全速运行
      backgroundThrottling: false,
    },
  });

  if (process.platform === 'win32') {
    // 必须在显示前设置；Shell 读不到 asar 内的 ICO，安装版直接使用已嵌入图标的 EXE。
    mainWindow.setAppDetails({
      appId: windowsAppId,
      appIconPath: app.isPackaged ? process.execPath : iconPath,
      appIconIndex: 0,
      relaunchCommand: app.isPackaged
        ? `"${process.execPath}"`
        : `"${process.execPath}" "${app.getAppPath()}" --dev`,
      relaunchDisplayName: app.isPackaged ? 'LX' : 'LX 开发版',
    });
  }

  // 窗口销毁后插件进程就没人管了：不带走它们，用户重启/重载几次就会撞上进程数上限
  mainWindow.webContents.on('destroyed', () => pluginRuntime.host.stopAll());

  // 页面重载会丢掉渲染层的插件工具表与在飞应答：先结算，再让重载后的插件重新发布
  mainWindow.webContents.on('did-start-loading', () => settlePendingPluginToolCalls('插件页面已重新加载'));

  // 窗口准备好后再显示，消除白屏/黑屏闪烁；同时撤掉启动遮罩
  mainWindow.once('ready-to-show', () => {
    if (mainWindow) {
      mainWindow.show();
    }
    closeSplash();
  });

  // 拦截外链点击，改由系统默认浏览器打开
  mainWindow.webContents.setWindowOpenHandler(({ url }) => {
    if (url.startsWith('http:') || url.startsWith('https:')) {
      shell.openExternal(url);
      return { action: 'deny' };
    }
    return { action: 'allow' };
  });

  // 应用是单页：任何顶层导航都是事故 —— 把文件拖到输入卡片以外的区域，Chromium 默认会直接打开那个 file:// 目标，
  // 整个界面被换成文件内容（拖 Word/图片进来最常踩）。路由走内存态，不依赖顶层导航，拦掉不影响正常使用。
  mainWindow.webContents.on('will-navigate', (event) => {
    event.preventDefault();
  });

  // 拦截点击窗口右上角 "X" 关闭按钮：改为隐藏至系统托盘常驻
  mainWindow.on('close', (event) => {
    if (!isQuiting) {
      event.preventDefault();
      mainWindow.hide();
    }
  });

  const devUrl = process.env.ELECTRON_URL || 'http://localhost:5174';

  if (isDev) {
    mainWindow.loadURL(devUrl);
    // 开发模式允许使用 F12 切换控制台
    mainWindow.webContents.on('before-input-event', (event, input) => {
      if (input.key === 'F12' && input.type === 'keyDown') {
        mainWindow.webContents.toggleDevTools();
        event.preventDefault();
      }
    });
  } else {
    mainWindow.loadFile(path.join(__dirname, '../dist/index.html'));
  }

  mainWindow.on('closed', () => {
    mainWindow = null;
  });
}

// 创建与初始化系统托盘
function setupTray() {
  const iconPath = path.join(__dirname, 'resources/icon.ico');
  tray = new Tray(iconPath);
  tray.setToolTip('LX ');
  rebuildTrayMenu();

  // 鼠标左键点击托盘图标：智能切换 显示 / 隐藏
  tray.on('click', () => {
    if (!mainWindow) return;
    if (mainWindow.isVisible()) {
      if (mainWindow.isFocused()) {
        mainWindow.hide();
      } else {
        mainWindow.focus();
      }
    } else {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.show();
      mainWindow.focus();
    }
  });
}

/**
 * 重建托盘菜单。
 *
 * <p>模板唯一来源是宿主窗口模块的托盘注册表：宿主固定项 + 各插件 `contributes.tray`
 * 贡献项。插件停用时其条目随注册表一起移除，宿主里不留任何插件专属文案。</p>
 *
 * @returns {void}
 */
function rebuildTrayMenu() {
  if (!tray) return;
  const template = pluginWindows.trayRegistry.buildTemplate({
    onShowMain: () => {
      if (!mainWindow) return;
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.show();
      mainWindow.focus();
    },
    onQuitApp: () => {
      isQuiting = true;
      app.quit();
    },
    isWindowVisible: (pluginId, winId) => pluginWindows.isWindowVisible(pluginId, winId),
    onToggleWindow: (pluginId, winId) => {
      try {
        pluginWindows.toggleWindow(pluginId, winId);
      } catch (err) {
        console.warn(`[plugin-windows] 托盘切换窗口失败: plugin=${pluginId}, win=${winId}, error=${(err && err.message) || err}`);
      }
    },
    onSendCommand: (pluginId, command) => pluginWindows.sendCommandToPlugin(pluginId, command),
  });
  tray.setContextMenu(Menu.buildFromTemplate(template));
}

// 托盘菜单由宿主固定项与插件贡献共同驱动，变更时通过 rebuildTrayMenu 重建。

/** 原生窗口按钮与页面主题同步，避免深色页面顶部仍出现浅色按钮。 */
function applyTitleBarOverlay(isDark) {
  if (process.platform === 'darwin') return;
  if (!mainWindow || typeof mainWindow.setTitleBarOverlay !== 'function') return;
  mainWindow.setTitleBarOverlay({
    color: '#00000000',
    symbolColor: isDark ? '#a1a1aa' : '#52525b',
    height: 36,
  });
}

/**
 * 把系统明暗推给渲染层。
 *
 * <p>`nativeTheme` 是系统主题的唯一真源：渲染层的 `prefers-color-scheme` 会被本进程的
 * `themeSource` 覆盖，跟随系统时只有这里还知道系统真值。**只在 `themeSource` 交还系统时
 * 广播** —— 显式明暗时 `shouldUseDarkColors` 是我们自己钉住的值，推过去只会让渲染层
 * 拿假信息覆盖它那份系统明暗缓存。</p>
 */
function broadcastSystemTheme() {
  if (nativeTheme.themeSource !== 'system') return;
  const webContents = mainWindow && (typeof mainWindow.isDestroyed !== 'function' || !mainWindow.isDestroyed())
    ? mainWindow.webContents
    : null;
  if (!webContents || typeof webContents.send !== 'function') return;
  webContents.send('window:native-theme-changed', nativeTheme.shouldUseDarkColors);
}

// 系统切换明暗时，原生外观与渲染层一起跟上
nativeTheme.on('updated', () => {
  projectPagePreview.setTheme(nativeTheme.shouldUseDarkColors);
  applyTitleBarOverlay(nativeTheme.shouldUseDarkColors);
  broadcastSystemTheme();
});

// 原生按钮与页面主题同步：value 是显式明暗的布尔值，或 'system'（把原生主题交还系统）
ipcMain.handle('window:set-titlebar-theme', (event, value) => {
  if (!mainWindow || mainWindow.isDestroyed() || event.sender !== mainWindow.webContents) return undefined;
  const followingSystem = value === 'system';
  // 只认这三种取值，别的一律当没收到，不让页面把原生主题设成别的花样
  if (!followingSystem && typeof value !== 'boolean') return undefined;
  // 跟随系统必须把 themeSource 交还系统：否则下面读到的 shouldUseDarkColors 就是页面刚写进去的值
  nativeTheme.themeSource = followingSystem ? 'system' : (value ? 'dark' : 'light');
  const isDark = nativeTheme.shouldUseDarkColors;
  projectPagePreview.setTheme(isDark);
  applyTitleBarOverlay(isDark);
  broadcastSystemTheme();
  // 回报权威系统明暗：渲染层切到「跟随系统」时靠它校正缓存
  return isDark;
});

/**
 * 右键菜单的文本编辑命令白名单。
 *
 * <p>四个名字同时是 `webContents` 上的方法名（cut / copy / paste / selectAll），
 * 白名单就是「渲染层只能调这四个」的唯一闸门 —— 不做白名单等于把 webContents
 * 的方法表暴露给页面。</p>
 */
const EDIT_COMMANDS = new Set(['cut', 'copy', 'paste', 'selectAll']);

// IPC 处理器：执行文本编辑命令（右键菜单用）
ipcMain.handle('edit:command', (event, command) => {
  if (!assertTrustedSender(event)) return false;
  if (!EDIT_COMMANDS.has(command)) return false;
  // 用 event.sender 而非 mainWindow.webContents：这里的调用方就是被右键的那个页面
  event.sender[command]();
  return true;
});

// IPC 处理器：系统原生文件夹选择器
ipcMain.handle('dialog:select-directory', async (event) => {
  const win = BrowserWindow.fromWebContents(event.sender);
  const result = await dialog.showOpenDialog(win || mainWindow, {
    title: '选择工作空间目录',
    properties: ['openDirectory', 'createDirectory'],
  });

  if (result.canceled || !result.filePaths || result.filePaths.length === 0) {
    return null;
  }
  return result.filePaths[0];
});

/**
 * IPC 处理器：在文件管理器中打开用户级记忆目录（`~/.lingxi/memory`）。
 *
 * <p>目录由主进程按当前用户主目录自己拼，渲染层没有任何传路径的口子。首次使用时
 * 目录可能还不存在（还没写过任何记忆），先建出来再打开，否则 shell 只会回报路径不存在。</p>
 */
ipcMain.handle('memory:open-dir', async (event) => {
  if (!assertTrustedSender(event)) return { ok: false, error: '来源未授权' };
  const memoryDir = path.join(app.getPath('home'), '.lingxi', 'memory');
  try {
    fs.mkdirSync(memoryDir, { recursive: true });
    const openError = await shell.openPath(memoryDir);
    return openError ? { ok: false, error: openError } : { ok: true };
  } catch (err) {
    return { ok: false, error: (err && err.message) || String(err) };
  }
});

/**
 * 远程接入：设备接入与凭证取用。
 *
 * <p>凭证按后端地址取：每台后端一份，互不混用。桌面端与手机走同一套判据——
 * 都是「用接入码登记一把公钥，之后用私钥换短期凭证」，没有哪台设备因为跑在本机就免于鉴权。</p>
 *
 * <p>取不到时返回 null，而不是拿空 token 去反复撞 401：渲染层据此提示「尚未接入」或「后端未起」。</p>
 */
ipcMain.handle('remote:auth-token', (event, baseUrl) => {
  if (!assertTrustedSender(event)) return null;
  try {
    return remoteIdentity.tokenFor(baseUrl);
  } catch {
    return null;
  }
});

/**
 * 当前档位的默认后端 origin —— 凭证与「当前后端」判定的真实身份。
 *
 * <p>开发态渲染层的请求走 Vite 代理，请求基址是空串；凭证却按后端 origin 记账。
 * 真源在 `backend.cjs`，这里只读，渲染层不自己拼。同步返回是因为 preload
 * 在暴露 `electronAPI` 时就要定下这个值，而渲染层有多处同步取值。</p>
 */
ipcMain.on('remote:default-origin', (event) => {
  event.returnValue = assertTrustedSender(event) ? backend.backendOrigin(app.isPackaged) : null;
});

ipcMain.handle('remote:auth-renew', async (event, baseUrl) => {
  if (!assertTrustedSender(event)) {
    return { token: null, failure: { code: 'UNTRUSTED_SENDER', message: '调用方不可信' } };
  }
  try {
    return { token: (await remoteIdentity.ensureToken(baseUrl)) ?? null, failure: null };
  } catch (error) {
    // code 必须随结果回传：跨 IPC 抛错只剩 message，渲染层就分不清「身份变化」与「尚未接入」。
    return { token: null, failure: { code: error?.code || 'HANDSHAKE_FAILED', message: error?.message || '握手失败' } };
  }
});

ipcMain.handle('remote:backends', (event) => {
  if (!assertTrustedSender(event)) return [];
  return remoteIdentity.list();
});

ipcMain.handle('remote:bootstrap', async (event, request) => {
  if (!assertTrustedSender(event)) throw new Error('调用方不可信');
  return remoteIdentity.bootstrap(request || {});
});

ipcMain.handle('remote:backends-remove', (event, instanceId) => {
  if (!assertTrustedSender(event)) return 0;
  return remoteIdentity.remove(instanceId);
});

// IPC 处理器：推送一条任务通知（自绘云母卡片，失败时退回系统原生横幅）
ipcMain.handle('notify', (event, payload) => {
  // 与更新类 IPC 同一口径：本应用 sandbox:false 且页面会渲染用户/模型产出的内容，
  // 不校验来源的话任何注入点都能弹任意文案。
  if (!assertTrustedSender(event)) return false;
  // 长度、类型、枚举在模块内统一收口，自绘与原生两条路径共用同一份结果
  const request = normalizePayload(payload);

  if (notifications.show(request)) return true;
  return showNativeNotification(request.title, request.body);
});

/**
 * 系统原生通知：仅在自绘窗口建不出来时兜底。
 *
 * <p>原生 Toast 的样式由 Explorer 决定，做不出云母半透明，所以它只是「宁可难看也别没提醒」
 * 的退路，不是主路径。</p>
 */
function showNativeNotification(title, body) {
  if (!Notification.isSupported()) return false;
  const iconPath = path.join(__dirname, 'resources/icon.ico');
  const notification = new Notification({ title: title || 'LX', body: body || '', icon: iconPath });

  // 用户点击系统横幅通知时，自动打开并激活 LX 窗口
  notification.on('click', () => {
    if (mainWindow) {
      if (mainWindow.isMinimized()) mainWindow.restore();
      mainWindow.show();
      mainWindow.focus();
    }
  });

  notification.show();
  return true;
}


// ---------------------------------------------------------------- 更新 IPC

/** 查询当前更新状态（渲染层挂载时拉一次初值，之后靠 update:state 事件驱动） */
ipcMain.handle('update:get-state', (event) => {
  if (!assertTrustedSender(event)) return null;
  const s = updater.getState();
  return {
    currentVersion: s.currentVersion,
    enabled: updater.isEnabled(),
    // ⚠️ phase 与 progress 必须一并下发：缺了它们，渲染层重开设置页时
    //    只能把任何 pending 一律还原成 available（历史缺口）。
    phase: s.phase,
    error: s.error ?? null,
    progress: s.progress ?? { percent: 0, bytesPerSecond: 0, transferred: 0, total: 0 },
    pending: s.pending
      ? {
        version: s.pending.version,
        releaseNotes: s.pending.changeLog,
        forceupdate: s.pending.forceupdate,
        mandatory: s.pending.mandatory,
        installable: s.pending.installable,
        rejectReason: s.pending.rejectReason ?? null,
      }
      : null,
  };
});

/** 手动检查更新 */
ipcMain.handle('update:check', async (event) => {
  if (!assertTrustedSender(event)) return { ok: false, error: '来源未授权' };
  if (!updater.isEnabled()) return { ok: false, error: '当前环境不支持自动更新' };
  await updater.check({ manual: true });
  return { ok: true };
});

/** 下载已发现的更新 */
ipcMain.handle('update:download', async (event) => {
  if (!assertTrustedSender(event)) return { ok: false, error: '来源未授权' };
  try {
    await updater.startDownload();
    return { ok: true };
  } catch (err) {
    return { ok: false, error: (err && err.message) || String(err) };
  }
});

/**
 * 安装并重启。
 *
 * ⚠️ 强制更新（mandatory=true）时不校验前端传入的意图：
 *    一旦 pending.mandatory 为真，前端无论如何都必须走到安装。
 *    这是「强制」的定义。用户唯一的出路是卸载应用。
 *
 * ⚠️ 但「是否已下载完成」必须由主进程判定：install() 会拒绝尚未下载的状态，
 *    并把真实原因回给渲染层（历史缺口：未下载也返回 true，用户点了没反应）。
 */
ipcMain.handle('update:install', (event) => {
  if (!assertTrustedSender(event)) return { ok: false, error: '来源未授权' };
  return updater.install();
});

/** 打开更新器日志（排障用：用户报「更新失败」时让 TA 直接把文件发过来） */
ipcMain.handle('update:open-log', async (event) => {
  if (!assertTrustedSender(event)) return false;
  ensureUpdaterLog()?.end();
  updaterLogStream = null;
  shell.showItemInFolder(updaterLogPath);
  return true;
});

/**
 * IPC 处理器：重启应用。
 *
 * <p>数据目录（H2 库位置）在进程启动时就定死了，改目录必须重启才切得过去。
 * 这里不能只调 app.relaunch —— Windows 不会随父进程带走子进程，残留的 JVM
 * 会继续占着旧目录，新进程再启动就被端口探测判为「后端已就绪」而直接复用。
 * 因此必须先停后端、确认停干净，再重启。</p>
 */
ipcMain.handle('app:relaunch', async (event) => {
  if (!assertTrustedSender(event)) return false;
  relaunching = true;
  isQuiting = true;
  await backend.stop().catch(() => { });
  backendStopped = true;
  app.relaunch();
  app.exit(0);
  return true;
});

/**
 * IPC 处理器：退出应用（标题栏菜单条的「退出」）。
 *
 * <p>只置标志再 `app.quit()`，不自己停后端：`before-quit` / `will-quit` 里已经有一条
 * 「先收资源、再停后端、最后真正退出」的链路，这里重复一遍会与 will-quit 的收尾抢时序。</p>
 */
ipcMain.handle('app:quit', (event) => {
  if (!assertTrustedSender(event)) return false;
  isQuiting = true;
  app.quit();
  return true;
});

/**
 * IPC 处理器：重载主窗口页面（左上角「视图 → 重载页面」）。
 *
 * <p>渲染层直接调 `window.location.reload()` 会被 `will-navigate` 防拖放门禁拦掉，
 * 必须由主进程调 `webContents.reload()` 执行。</p>
 */
ipcMain.handle('app:reload', (event) => {
  if (!assertTrustedSender(event)) return false;
  if (!mainWindow || mainWindow.isDestroyed()) return false;
  mainWindow.webContents.reload();
  return true;
});

// 第二次启动：不新建窗口，把已有窗口唤到前台（单实例锁的配套处理）
app.on('second-instance', () => {
  if (!mainWindow) return;
  if (mainWindow.isMinimized()) mainWindow.restore();
  mainWindow.show();
  mainWindow.focus();
});

app.whenReady().then(async () => {
  if (!gotSingleInstanceLock) return;
  configureApplicationMenu();

  try {
    protocol.handle('lx-media', (request) => pluginHostFs.handleMediaRequest(request));
  } catch (err) {
    console.warn(`[host-fs] lx-media 协议注册失败: ${(err && err.message) || err}`);
  }

  // 插件包资源协议：包形态插件靠它解析入口与相对 import，注册失败插件就加载不出来
  try {
    pluginProtocol.registerPluginProtocol({pluginsRoot: pluginsManager.dir, builtinRoot: builtinPluginsRoot});
  } catch (err) {
    console.warn(`[plugin] lx-plugin 协议注册失败: ${(err && err.message) || err}`);
  }

  // 先起后端再建窗口：前端一加载就发请求，后端没就绪会满屏请求失败
  createSplash();

  let trayReady = false;
  try {
    setupTray();
    trayReady = true;
  } catch (err) {
    console.warn(`[tray] 托盘创建失败（不影响应用使用）: ${(err && err.message) || err}`);
  }

  try {
    await backend.start({
      frontendRoot: path.resolve(__dirname, '..'),
      isPackaged: app.isPackaged,
      executablePath: app.getPath('exe'),
      resourcesPath: process.resourcesPath,
      userDataDir,
      logPath: backendLogPath,
      isDev,
      onCrash: (code, signal) => {
        // 主动重启时后端是被我们自己停掉的，不是崩溃。
        if (relaunching) return;
        // 运行期后端挂掉不能静默吞掉，明确告诉用户去哪看日志
        dialog.showErrorBox(
          'LX 后端服务已停止',
          `本地服务意外退出 (code=${code} signal=${signal})。\n请重启应用。\n日志: ${backendLogPath}`
        );
        isQuiting = true;
        app.quit();
      },
    });
  } catch (err) {
    closeSplash();
    dialog.showErrorBox('LX 启动失败', String((err && err.message) || err));
    isQuiting = true;
    app.quit();
    return;
  }

  // 主窗口仍然只在后端就绪后才建：前端一加载就发请求，后端没就绪会满屏请求失败。
  // 插件窗口与托盘已在前面建好，这里只补主窗口。
  createWindow();

  // 更新器在窗口建好之后再起：它的状态要推给渲染层，且首次检查是延时的，
  // 不影响启动路径（更新失败绝不能让应用起不来）。
  try {
    updater.start();
  } catch (err) {
    updaterLogger.error(`初始化失败（不影响应用使用）: ${(err && err.message) || err}`);
  }

  app.on('activate', () => {
    if (BrowserWindow.getAllWindows().length === 0) {
      createWindow();
    } else if (mainWindow) {
      mainWindow.show();
    }
  });
});

// 在退出前标记彻底退出，确保关闭窗口拦截器放行
app.on('before-quit', () => {
  isQuiting = true;
  closeFilePreviews();
  // 页面预览只是摘掉 webContents 监听器与 IPC handler，没有需要落盘的状态
  projectPagePreview.close();
  designMcpBridge.close();
  void browserMcpServer.stop();
  // 插件 MCP 网关：每条服务都有自己的回环端口，退出时一并关掉
  void pluginMcpGateway.stopAll();
  // 背景 IPC 只是注销通道，不删用户图片（图片要跨重启保留）
  backgroundImages.close();
  pluginsManager.close();
  pluginWindows.close();
  // 插件 node 运行时：进程是用户级权限的子进程，必须显式 kill（窗口关了它也不会自己退）
  pluginRuntime.close();
  pluginHostFs.close();
  // 图片动作只是注销两条通道，没有需要落盘的状态
  imageActions.close();
  // 通知卡片不进任务栏，退出后没人能关掉它们，必须在这里主动收干净
  notifications.closeAll();

  // 停掉更新器的定时器，避免退出过程中触发一次检查
  updater.stop();
  updaterLogStream?.end();
  updaterLogStream = null;
});

// 退出前必须把后端进程收干净：Windows 不会因为父进程退出而带走子进程。
// will-quit 里做异步收尾要先 preventDefault，收完再 quit 一次（此时 backendStopped 已置位、放行）。
app.on('will-quit', (event) => {
  if (backendStopped) return;
  event.preventDefault();
  backend
    .stop()
    .catch(() => { })
    .finally(() => {
      backendStopped = true;
      app.quit();
    });
});

app.on('window-all-closed', () => {
  // 托盘模式下窗口全部关闭时不自动退出，保持托盘后台驻留
  if (process.platform === 'darwin' || isQuiting) {
    app.quit();
  }
});
