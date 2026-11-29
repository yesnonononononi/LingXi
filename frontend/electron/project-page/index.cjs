/**
 * 网页预览的组合根：把主进程依赖收成 `deps`，装配共享上下文、IPC 通道与 MCP 自动化门面。
 *
 * <p>只有本文件知道各模块怎么拼在一起；其余模块都以 {@code ctx} 作为唯一协作面，
 * 不直接依赖 Electron，也不互相耦合装配顺序。</p>
 */

const {PROJECT_PAGE_LOAD_TIMEOUT_MS} = require('./contract.cjs');
const {createPreviewContext} = require('./preview-context.cjs');
const {createCommand, registerIpc, closeAll} = require('./preview-commands.cjs');
const {buildAutomation} = require('./automation-host.cjs');

/**
 * 注册网页预览。
 *
 * @param deps Electron 能力与外部注入（ipcMain / getWindow / WebContentsView / session / Menu /
 *   nativeTheme / nativeImage / designBridge / createOffstageHost / timeoutMs）
 * @returns {{setTheme: Function, automation: object, close: Function}}
 */
function registerProjectPagePreview(deps) {
  const ctx = createPreviewContext({...deps, timeoutMs: deps.timeoutMs ?? PROJECT_PAGE_LOAD_TIMEOUT_MS});
  const ipc = registerIpc(ctx, {command: createCommand(ctx)});
  return {
    setTheme: ipc.setTheme,
    automation: buildAutomation(ctx),
    close: () => {
      closeAll(ctx);
      ipc.removeHandlers();
    },
  };
}

module.exports = {registerProjectPagePreview};
