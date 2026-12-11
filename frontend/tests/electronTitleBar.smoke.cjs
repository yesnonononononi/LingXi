const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { createRequire } = require('node:module');
const electron = require('electron');

const frontendRoot = path.resolve(__dirname, '..');
const requireMain = createRequire(path.join(frontendRoot, 'electron/main.cjs'));
const outputDir = path.join(frontendRoot, 'node_modules/.tmp/titlebar-verification');
fs.mkdirSync(outputDir, { recursive: true });
electron.app.setPath('userData', outputDir);
electron.app.on('window-all-closed', () => {});

// 复用真实窗口配置和主题处理器，隔离应用启动，避免触碰正在运行的会话与后端。
let windowOptions;
const handlers = new Map();
class WindowStub {
  constructor(options) {
    windowOptions = options;
    this.webContents = { setWindowOpenHandler() {}, on() {} };
  }
  once() {}
  setAppDetails() {}
  on() {}
  loadFile() {}
  loadURL() {}
}
/**
 * main.cjs 启动期真正会碰到的 Electron API 才列在这里。
 *
 * <p>桩不追求全覆盖：`whenReady` 返回空 thenable，所以启动回调体不会执行，
 * 桩只需要撑住模块顶层那几十行（身份设定、userData 目录、单实例锁）与随后的 createWindow()。</p>
 */
const appStub = {
  isPackaged: true,
  setAppUserModelId() {},
  setName() {},
  setPath() {},
  getPath: () => outputDir,
  getAppPath: () => frontendRoot,
  getVersion: () => '0.0.0-smoke',
  requestSingleInstanceLock: () => true,
  whenReady: () => ({ then() {} }),
  on() {},
  once() {},
  quit() {},
  exit() {},
  relaunch() {},
};
const context = vm.createContext({
  require(name) {
    if (name === 'electron') return {
      ...electron,
      BrowserWindow: WindowStub,
      ipcMain: {
        handle: (name, handler) => handlers.set(name, handler),
        // main.cjs 在模块顶层就挂了几个 ipcMain.on 的推送通道（插件 MCP 回调等），桩要撑住它们
        on() {},
      },
      app: appStub,
    };
    if (name === './backend.cjs') return {};
    if (name === './file-preview.cjs') return require('../electron/file-preview.cjs');
    return requireMain(name);
  },
  __dirname: path.join(frontendRoot, 'electron'),
  process: {
    platform: process.platform,
    argv: [],
    env: {},
    execPath: process.execPath,
    cwd: () => frontendRoot,
    on() {},
    once() {},
    off() {},
    emit() {},
    exit() {},
  },
  console,
});
vm.runInContext(fs.readFileSync(path.join(frontendRoot, 'electron/main.cjs'), 'utf8'), context);
vm.runInContext('createWindow()', context);

const deadline = setTimeout(() => {
  console.error('标题栏验证超时');
  electron.app.exit(1);
}, 30000);

electron.app.whenReady().then(async () => {
  const window = new electron.BrowserWindow({ ...windowOptions, show: false });
  context.verifiedWindow = window;
  vm.runInContext('mainWindow = verifiedWindow', context);
  const applyTheme = handlers.get('window:set-titlebar-theme');
  electron.ipcMain.handle('window:set-titlebar-theme', applyTheme);
  let overlay;
  const updateOverlay = window.setTitleBarOverlay.bind(window);
  window.setTitleBarOverlay = options => {
    overlay = options;
    updateOverlay(options);
  };

  await window.loadFile(path.join(frontendRoot, 'dist/index.html'));
  for (const theme of ['dark', 'light']) {
    await window.webContents.executeJavaScript(`localStorage.setItem('lingxi-theme', '${theme}')`);
    await window.loadFile(path.join(frontendRoot, 'dist/index.html'));
    await new Promise(resolve => setTimeout(resolve, 250));
    const state = await window.webContents.executeJavaScript(`(() => {
      const bar = document.querySelector('.desktop-titlebar');
      const content = document.querySelector('.desktop-content');
      const shell = document.querySelector('.lx-chat-shell');
      const sidebar = document.querySelector('[data-slot="sidebar"]');
      const sidebarSurface = sidebar?.firstElementChild ?? null;
      const topBar = document.querySelector('.lx-chat-top-bar');
      const band = document.querySelector('[data-slot="titlebar-band"]');
      const chatHeader = document.querySelector('[data-testid="chat-header-bar"]');
      let controls = null;
      try {
        controls = navigator.windowControlsOverlay?.getTitlebarAreaRect?.() ?? null;
      } catch (error) {
        controls = null;
      }
      const top = (el) => (el ? Math.round(el.getBoundingClientRect().top) : null);
      return {
        customTitleBar: window.electronAPI.customTitleBar,
        overlayVisible: navigator.windowControlsOverlay?.visible,
        headerCount: document.querySelectorAll('.desktop-titlebar').length,
        headerHeight: bar?.getBoundingClientRect().height,
        background: getComputedStyle(bar).backgroundColor,
        contentPaddingTop: content ? getComputedStyle(content).paddingTop : null,
        shellTop: top(shell),
        sidebarTop: top(sidebar),
        sidebarPaddingTop: sidebar ? getComputedStyle(sidebar).paddingTop : null,
        // 侧栏靠内部内容的条带让位（.lx-titlebar-inset）让开窗口按钮，整列不吃 padding-top
        topBarTop: top(topBar),
        bandTop: top(band),
        bandHeight: band ? Math.round(band.getBoundingClientRect().height) : null,
        // 条带全宽只有一层玻璃：顶栏只放控件不刷底色，否则会叠成两层
        topBarBackground: topBar ? getComputedStyle(topBar).backgroundColor : null,
        bandBackground: band ? getComputedStyle(band).backgroundColor : null,
        // 整列表面从条带下沿起铺：盖进条带就是第二层玻璃，侧栏右缘会横穿顶栏
        sidebarSurfaceTop: top(sidebarSurface),
        chatHeaderTop: top(chatHeader),
        controlsTop: controls ? Math.round(controls.y) : null,
        controlsHeight: controls ? Math.round(controls.height) : null,
      };
    })()`);
    assert.equal(state.customTitleBar, true);
    assert.equal(state.headerCount, 1);
    assert.equal(state.headerHeight, 36);
    // 标题栏透明：玻璃/壁纸要从 y=0 连续铺过去，不靠它自己刷底色
    assert.equal(state.background, 'rgba(0, 0, 0, 0)');
    assert.equal(state.contentPaddingTop, '0px');
    // 侧栏表面铺到窗口顶，只有内部内容退到条带下方
    assert.equal(state.sidebarTop, 0);
    // 让位由列内内容提供（整列不吃 padding-top）：顶栏贴着窗口顶，而且正好一条带高
    assert.equal(state.sidebarPaddingTop, '0px');
    assert.equal(state.topBarTop, 0);
    // 条带：全宽占位、从窗口顶铺起，但**不自铺表面** —— 顶栏直接透出画布/壁纸
    assert.equal(state.bandTop, 0);
    assert.equal(state.bandHeight, 36);
    assert.equal(state.bandBackground, 'rgba(0, 0, 0, 0)', '条带改为透明：顶栏不再有自己的底色');
    // 顶栏不自铺表面：它一刷底色就是在条带里再叠一层，侧栏右缘会被映成一条横穿顶栏的线
    assert.equal(state.topBarBackground, 'rgba(0, 0, 0, 0)');
    // 侧栏表面从条带下沿起铺（= 条带高）：盖进条带就是两层玻璃
    assert.equal(state.sidebarSurfaceTop, 36);
    // 会话顶栏让开标题栏带：否则右端的用量审计入口会被窗口按钮压住、点击落到拖动区
    assert.ok(state.chatHeaderTop !== null, '聊天页顶栏没渲染，无法验证顶部让位');
    assert.equal(state.chatHeaderTop, 36);
    assert.equal(electron.nativeTheme.themeSource, theme);
    if (process.platform !== 'darwin') {
      assert.equal(state.overlayVisible, true);
      assert.equal(overlay.color, '#00000000');
      assert.equal(overlay.symbolColor, theme === 'dark' ? '#a1a1aa' : '#52525b');
      if (state.controlsHeight !== null) {
        assert.ok(
          state.chatHeaderTop >= state.controlsTop + state.controlsHeight,
          `会话顶栏必须落在窗口按钮条带下方（chatHeaderTop=${state.chatHeaderTop}, controls=${state.controlsTop}+${state.controlsHeight}）`
        );
      }
    }
    const screenshot = await window.capturePage({ x: 0, y: 0, width: 1200, height: 140 });
    fs.writeFileSync(path.join(outputDir, `${theme}.png`), screenshot.toPNG());
    console.log(`${theme}: 标题栏、系统按钮、边框主题和内容高度验证通过`);
  }
  // 跟随系统：主进程必须把原生主题交还给系统，并回报权威系统明暗。
  // 只传布尔值的话，渲染层的 prefers-color-scheme 读到的是我们自己写进去的值，
  // 「跟随系统」就成了自己跟自己的假动作。
  const systemResult = await window.webContents.executeJavaScript("window.electronAPI.setTitleBarTheme('system')");
  assert.equal(electron.nativeTheme.themeSource, 'system');
  assert.equal(
    systemResult,
    electron.nativeTheme.shouldUseDarkColors,
    '跟随系统时主进程要回报真实系统明暗，渲染层靠它校正缓存',
  );

  // 非法取值不许改动原生主题（白名单：布尔值或 'system'）
  await window.webContents.executeJavaScript("window.electronAPI.setTitleBarTheme('bogus')");
  assert.equal(electron.nativeTheme.themeSource, 'system', '非法取值必须被忽略，不能把原生主题设成别的花样');

  window.destroy();

  const legacyWindow = new electron.BrowserWindow({
    ...windowOptions, show: false, titleBarStyle: 'default', titleBarOverlay: false,
    webPreferences: { ...windowOptions.webPreferences, additionalArguments: [] },
  });
  await legacyWindow.loadFile(path.join(frontendRoot, 'dist/index.html'));
  const legacyState = await legacyWindow.webContents.executeJavaScript(`({
    customTitleBar: window.electronAPI.customTitleBar,
    headerCount: document.querySelectorAll('.desktop-titlebar').length,
  })`);
  assert.equal(legacyState.customTitleBar, false);
  assert.equal(legacyState.headerCount, 0);
  console.log('旧窗口: 不再叠加第二层标题栏');
  fs.writeFileSync(path.join(outputDir, 'result.json'), JSON.stringify({
    verifiedAt: new Date().toISOString(), dark: true, light: true, legacyWindow: true,
  }, null, 2));
  legacyWindow.destroy();
  clearTimeout(deadline);
  electron.app.exit(0);
}).catch(error => {
  console.error(error);
  fs.writeFileSync(path.join(outputDir, 'error.log'), String(error.stack || error));
  clearTimeout(deadline);
  electron.app.exit(1);
});
