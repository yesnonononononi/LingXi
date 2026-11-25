'use strict';
/**
 * 插件悬浮窗口的真机冒烟（手动跑，不进 CI：CI runner 没有桌面会话）。
 *
 * <p>验证的是「透明窗口的合成与穿透在真机上确实成立」，这是单测永远覆盖不到的部分：
 * 无边框 + 透明 + 不抢焦点 + 不占任务栏 + 置顶到 `screen-saver` 层 + **一出现就是穿透**。
 * 这些属性都能用 Electron 的 getter 回读，所以可断言；鼠标事件是否真的穿透给下层应用
 * 无法自动断言，脚本会打印人工核对步骤。</p>
 *
 * <p>用法：`npx electron scripts/plugin-window-smoke.cjs`（退出码 0 = 全部断言通过）</p>
 */
const { app, BrowserWindow, screen } = require('electron');

const results = [];
const record = (name, pass, detail) => {
  results.push({ name, pass, detail });
  console.log(`${pass ? 'OK  ' : 'FAIL'} ${name}${detail === undefined ? '' : ` · ${detail}`}`);
};

const PAGE = [
  '<!doctype html><html><head><meta charset="utf-8"><style>',
  'html,body{margin:0;padding:0;background:transparent;overflow:hidden;user-select:none}',
  '</style></head><body><div id="dot" style="width:64px;height:64px;border-radius:32px;background:#4ade80"></div>',
  '<script>window.__smokeMoves=0;addEventListener("mousemove",()=>{window.__smokeMoves++;});</script>',
  '</body></html>',
].join('');

async function run() {
  const workArea = screen.getPrimaryDisplay().workArea;
  const width = 240;
  const height = 360;
  const win = new BrowserWindow({
    x: Math.max(workArea.x, workArea.x + workArea.width - width - 24),
    y: Math.max(workArea.y, workArea.y + workArea.height - height - 24),
    width,
    height,
    frame: false,
    transparent: true,
    hasShadow: false,
    resizable: false,
    movable: false,
    skipTaskbar: true,
    alwaysOnTop: true,
    focusable: false,
    show: false,
    webPreferences: { sandbox: false, contextIsolation: true },
  });

  win.setAlwaysOnTop(true, 'screen-saver');
  win.setIgnoreMouseEvents(true, { forward: true });
  await win.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(PAGE)}`);
  win.showInactive();
  await new Promise((resolve) => setTimeout(resolve, 600));

  record('窗口已创建且可见', win.isVisible() === true, `isVisible=${win.isVisible()}`);
  record('置顶生效', win.isAlwaysOnTop() === true, `isAlwaysOnTop=${win.isAlwaysOnTop()}`);
  record('不抢焦点', win.isFocusable() === false, `isFocusable=${win.isFocusable()}`);
  record('不可缩放', win.isResizable() === false, `isResizable=${win.isResizable()}`);
  record('不可拖动（位置由程序控制）', win.isMovable() === false, `isMovable=${win.isMovable()}`);

  const bounds = win.getBounds();
  // Windows 会给无边框透明窗口补一圈不可见的非客户区边界（实测宽度多 2~4px），
  // 拿 getBounds 和声明值做等值断言必然假红；要紧的是页面布局与窗口同尺寸。
  const layout = await win.webContents.executeJavaScript('({ w: window.innerWidth, h: window.innerHeight })');
  const drift = Math.max(Math.abs(bounds.width - width), Math.abs(bounds.height - height));
  record('声明尺寸落地（OS 边界误差 ≤4px）', drift <= 4, `${JSON.stringify(bounds)} 声明 ${width}x${height}`);
  record('页面布局跟随窗口尺寸', layout.w === bounds.width && layout.h === bounds.height, `inner=${layout.w}x${layout.h} bounds=${bounds.width}x${bounds.height}`);

  const background = await win.webContents.executeJavaScript('getComputedStyle(document.body).backgroundColor');
  record('页面背景透明', background === 'rgba(0, 0, 0, 0)', background);

  const domReady = await win.webContents.executeJavaScript('document.querySelectorAll("#dot").length');
  record('页面 DOM 可用', domReady === 1, `#dot=${domReady}`);

  const cursor = screen.getCursorScreenPoint();
  record('光标坐标可读（命中判定的前提）', Number.isFinite(cursor.x) && Number.isFinite(cursor.y), `x=${cursor.x} y=${cursor.y}`);

  win.setPosition(bounds.x - 8, bounds.y - 8);
  const moved = win.getBounds();
  record('程序化位移生效（漫游/跟随的前提）', moved.x === bounds.x - 8 && moved.y === bounds.y - 8, `${moved.x},${moved.y}`);

  let clickThroughOk = true;
  try {
    win.setIgnoreMouseEvents(false);
    win.setIgnoreMouseEvents(true, { forward: true });
  } catch (err) {
    clickThroughOk = false;
    console.log(`  穿透 API 抛错：${(err && err.message) || err}`);
  }
  record('穿透开关可切换', clickThroughOk);

  const moves = await win.webContents.executeJavaScript('window.__smokeMoves');
  console.log(`\n人工核对（3 秒后自动关闭窗口）：`);
  console.log('  1) 窗口应只有那个绿色圆点可见，圆点以外完全透明（能看见桌面）；');
  console.log('  2) 鼠标在圆点以外的透明区域点击，事件应落到下层应用而不是本窗口；');
  console.log('  3) 把鼠标在窗口上方移动，forward 应把 mousemove 转发给页面（当前计数见下）。');
  console.log(`  当前 mousemove 转发计数：${moves}`);

  await new Promise((resolve) => setTimeout(resolve, 3000));

  win.destroy();
  record('销毁后窗口已释放', win.isDestroyed() === true, `isDestroyed=${win.isDestroyed()}`);

  const failed = results.filter((item) => !item.pass);
  console.log(`\n汇总：${results.length - failed.length}/${results.length} 通过`);
  if (failed.length > 0) {
    for (const item of failed) console.log(`  FAIL ${item.name} · ${item.detail}`);
    process.exitCode = 1;
  }
}

app.on('window-all-closed', () => {});
app.whenReady().then(async () => {
  try {
    await run();
  } catch (err) {
    console.error(`冒烟失败：${(err && err.stack) || err}`);
    process.exitCode = 1;
  } finally {
    app.exit(process.exitCode || 0);
  }
});
