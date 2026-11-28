/**
 * 插件系统级快捷键（应用失焦也生效）。
 *
 * <p>只有渲染层没有的能力落在这里：把规范绑定文本翻成 Electron accelerator、以及
 * 系统级热键的注册/注销。整表覆盖式同步 —— 渲染层每次送完整清单，主进程先撤自己登记过的
 * 全部热键再重注册，所以改键、停插件、卸载都不需要单独的注销通道。</p>
 *
 * <p>注册失败（被其它应用占用）会把动作 id 回报给渲染层，由设置页提示「应用失焦时不生效」，
 * 不静默假装成功。</p>
 */

/** 渲染层送来的动作 id 清单不会超过这个量级；超出直接拒绝，避免被当成任意注册入口。 */
const MAX_ENTRIES = 64;

function registerPluginShortcuts({ ipcMain, getWindow, globalShortcut, app }) {
  /** 已登记的 accelerator：整表同步时按它逐个注销。 */
  let registered = [];

  const isFromMainWindow = event => {
    const win = getWindow();
    if (!win || win.isDestroyed?.() || event.sender !== win.webContents) return false;
    const senderFrame = event.senderFrame;
    return !senderFrame || senderFrame === win.webContents.mainFrame;
  };

  const unregisterAll = () => {
    for (const accelerator of registered) {
      try {
        globalShortcut.unregister(accelerator);
      } catch {
        // 注销失败只影响这一条，主进程退出时系统会统一回收
      }
    }
    registered = [];
  };

  ipcMain.handle('plugin-shortcuts:sync', (event, entries) => {
    if (!isFromMainWindow(event)) return { ok: false, failed: [] };
    const list = Array.isArray(entries) ? entries.slice(0, MAX_ENTRIES) : [];

    unregisterAll();
    const failed = [];
    for (const entry of list) {
      const id = typeof entry?.id === 'string' ? entry.id : '';
      const accelerator = typeof entry?.accelerator === 'string' ? entry.accelerator : '';
      if (!id || !accelerator) continue;
      let ok = false;
      try {
        ok = globalShortcut.register(accelerator, () => {
          const win = getWindow();
          if (!win || win.isDestroyed?.()) return;
          win.webContents.send('plugin-shortcuts:triggered', id);
        });
      } catch {
        ok = false;
      }
      if (ok) registered.push(accelerator);
      else failed.push(id);
    }
    return { ok: true, failed };
  });

  // 应用退出前必须撤掉热键：系统级热键不随窗口销毁回收，留着会残到下一次启动
  app.on('will-quit', unregisterAll);

  return { unregisterAll };
}

module.exports = { registerPluginShortcuts };
