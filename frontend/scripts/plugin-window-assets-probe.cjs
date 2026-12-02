'use strict';
/**
 * 插件悬浮窗口的**资产与渲染**探针（手动跑，不进 CI：需要桌面会话）。
 *
 * <p>解决的问题：窗口能开、但页面里出现坏图/只有半张脸/底色不透时，靠肉眼分不清是
 * ① 资产 URL 取不到（协议层 404）、② 样式没生效（布局塌）、③ 装的那份插件是旧产物缺文件。
 * 所以这里把宿主真实链路搬进一个最小 main：注册 `lx-plugin://`、用与
 * `plugin-windows.cjs` 相同的 preload 与查询参数加载容器页，再把每个 `<img>` 的
 * src/加载结果/尺寸、body 与 html 的计算背景色、样式表 href、失败请求逐条打出来。</p>
 *
 * <p>用法：`npx electron scripts/plugin-window-assets-probe.cjs <插件目录>`
 * 插件目录必须显式给出（仓库内 `plugins/<插件名>` 或安装副本 `<userData>/plugins/<插件名>`），
 * 探针本身不预设任何具体插件。</p>
 */
const path = require('node:path');
const fs = require('node:fs');
const { app, BrowserWindow, protocol, ipcMain } = require('electron');

const FRONTEND_ROOT = path.resolve(__dirname, '..');
const PLUGIN_ARG = process.argv[2];
if (!PLUGIN_ARG) {
  console.error('用法：npx electron scripts/plugin-window-assets-probe.cjs <插件目录>');
  process.exit(1);
}
const PLUGIN_DIR = path.resolve(PLUGIN_ARG);
const PLUGINS_ROOT = path.dirname(PLUGIN_DIR);
const PLUGIN_ID = path.basename(PLUGIN_DIR);
const WINDOW_ID = 'float';

protocol.registerSchemesAsPrivileged([
  {
    scheme: 'lx-plugin',
    privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true },
  },
]);

const failures = [];
const consoleLines = [];

function stubWindowIpc() {
  // 与 plugin-window-preload.cjs 暴露的通道一一对应：返回良性值，让插件走到渲染而不是卡在 IPC。
  const handlers = {
    'plugin-window:show': () => true,
    'plugin-window:hide': () => true,
    'plugin-window:toggle': () => true,
    'plugin-window:is-visible': () => true,
    'plugin-window:set-click-through': () => true,
    'plugin-window:set-position': () => true,
    'plugin-window:get-bounds': () => ({ x: 100, y: 100, width: 360, height: 540 }),
    'plugin-window:begin-drag': () => true,
    'plugin-window:end-drag': () => true,
    'plugin-window:animate-to': () => true,
    'plugin-window:cursor-subscribe': () => true,
    'plugin-window:cursor-unsubscribe': () => true,
    'plugin-window:prefers-reduced-motion': () => false,
  };
  for (const [channel, handler] of Object.entries(handlers)) ipcMain.handle(channel, handler);
}

const COLLECT_SCRIPT = `(() => {
  const imgs = [...document.querySelectorAll('img')].map((img) => {
    const rect = img.getBoundingClientRect();
    const style = getComputedStyle(img);
    return {
      src: img.currentSrc || img.src,
      complete: img.complete,
      natural: [img.naturalWidth, img.naturalHeight],
      rect: [Math.round(rect.x), Math.round(rect.y), Math.round(rect.width), Math.round(rect.height)],
      display: style.display,
      opacity: style.opacity,
      objectFit: style.objectFit,
      alt: img.alt,
      data: Object.fromEntries([...img.attributes].filter((a) => a.name.startsWith('data-')).map((a) => [a.name, a.value])),
    };
  });
  const styleSheets = [...document.styleSheets].map((sheet) => sheet.href || '(inline)');
  const inlineStyles = [...document.querySelectorAll('style')].map((node) => (node.id || '(no id)') + ':' + (node.textContent || '').length + 'B');
  return {
    bodyBackground: getComputedStyle(document.body).backgroundColor,
    htmlBackground: getComputedStyle(document.documentElement).backgroundColor,
    bodyBox: [document.body.scrollWidth, document.body.scrollHeight],
    rootHtml: (document.getElementById('app')?.innerHTML || '').slice(0, 400),
    imageCount: imgs.length,
    imgs,
    styleSheets,
    inlineStyles,
  };
})()`;

async function run() {
  if (!fs.existsSync(path.join(PLUGIN_DIR, 'manifest.json'))) {
    throw new Error(`插件目录里没有 manifest.json：${PLUGIN_DIR}`);
  }
  const { registerPluginProtocol } = require(path.join(FRONTEND_ROOT, 'electron', 'plugin-protocol.cjs'));
  registerPluginProtocol({ pluginsRoot: PLUGINS_ROOT });
  stubWindowIpc();

  const win = new BrowserWindow({
    x: 120,
    y: 120,
    width: 360,
    height: 540,
    show: false,
    frame: false,
    transparent: true,
    hasShadow: false,
    resizable: false,
    movable: false,
    skipTaskbar: true,
    webPreferences: {
      preload: path.join(FRONTEND_ROOT, 'electron', 'plugin-window-preload.cjs'),
      nodeIntegration: false,
      contextIsolation: true,
      sandbox: false,
      backgroundThrottling: false,
      additionalArguments: [`--lx-plugin-id=${PLUGIN_ID}`, `--lx-window-id=${WINDOW_ID}`],
    },
  });

  win.webContents.session.webRequest.onErrorOccurred({ urls: ['lx-plugin://*/*'] }, (details) => {
    failures.push(`请求失败 ${details.error} · ${details.url}`);
  });
  win.webContents.session.webRequest.onCompleted({ urls: ['lx-plugin://*/*'] }, (details) => {
    if (details.statusCode >= 400) failures.push(`HTTP ${details.statusCode} · ${details.url}`);
  });
  win.webContents.on('did-fail-load', (_event, code, desc, url) => {
    failures.push(`页面加载失败 ${code} ${desc} · ${url}`);
  });
  win.webContents.on('console-message', (_event, level, message) => {
    consoleLines.push(`[console:${level}] ${message}`);
  });

  const query = `plugin=${encodeURIComponent(PLUGIN_ID)}&window=${WINDOW_ID}&entry=${encodeURIComponent('dist/window.js')}`;
  const pageUrl = `file://${path.join(FRONTEND_ROOT, 'dist', 'plugin-window.html').replace(/\\/g, '/')}?${query}`;
  console.log(`探针目标：${PLUGIN_DIR}`);
  console.log(`容器页：${pageUrl}`);

  await win.loadURL(pageUrl);
  win.showInactive();
  await new Promise((resolve) => setTimeout(resolve, 4000));

  const report = await win.webContents.executeJavaScript(COLLECT_SCRIPT);

  console.log(`\n=== 背景（透明窗口的底色）===\nhtml=${report.htmlBackground} body=${report.bodyBackground}`);
  console.log(`\n=== 样式表 ===\n${report.styleSheets.join('\n') || '(无外部样式表)'}`);
  console.log(`内联 style：${report.inlineStyles.join(', ') || '(无)'}`);
  console.log(`\n=== 图片 ${report.imageCount} 张 ===`);
  for (const img of report.imgs) {
    // 空 src 是设计内的占位（双缓冲的第二张、尚未换帧的姿态图），不算坏图
    const empty = !img.src;
    const ok = empty || (img.complete && img.natural[0] > 0);
    console.log(
      `${empty ? 'EMPTY' : ok ? 'OK  ' : 'FAIL'} ${img.src}\n     natural=${img.natural.join('x')} rect=${img.rect.join(',')} display=${img.display} opacity=${img.opacity} objectFit=${img.objectFit} alt=${JSON.stringify(img.alt)} ${JSON.stringify(img.data)}`,
    );
  }
  console.log(`\n=== 失败请求 ===\n${failures.join('\n') || '(无)'}`);
  console.log(`\n=== 控制台 ===\n${consoleLines.join('\n') || '(无)'}`);
  console.log(`\n=== #app 片段 ===\n${report.rootHtml}`);

  const badImages = report.imgs.filter((img) => img.src && (!img.complete || img.natural[0] === 0)).length;
  console.log(`\n汇总：坏图 ${badImages}/${report.imageCount} · 失败请求 ${failures.length} · 控制台 ${consoleLines.length}`);
  win.destroy();
  app.quit();
}

app.on('window-all-closed', () => {});
app.whenReady().then(() => {
  run().catch((err) => {
    console.error(`探针失败：${(err && err.stack) || err}`);
    process.exitCode = 1;
    app.quit();
  });
});
