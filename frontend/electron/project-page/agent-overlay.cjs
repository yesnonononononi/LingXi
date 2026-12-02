/**
 * Agent 接管期间注入网页的遮罩：光环、忙碌横幅与输入屏蔽。
 *
 * <p>脚本体住在 electron/page-scripts/agent-overlay.js，注入由 mcp/page-scripts.cjs 拼装，
 * 这里只负责算状态、注入、以及在页面未就绪时及时放弃。</p>
 */

const {buildPageScript} = require('../mcp/page-scripts.cjs');
const {OVERLAY_INJECT_TIMEOUT_MS, isAgentGlowActive} = require('./contract.cjs');

/** 工具调用结束后光晕多留一会儿，让用户看清刚才操作到哪。 */
const AGENT_BUSY_HOLD_MS = 800;

function clearAgentOverlayTimer(tab) {
  clearTimeout(tab.agentOverlayTimer);
  tab.agentOverlayTimer = undefined;
}

/**
 * 按标签当前状态同步遮罩。
 *
 * @param tab 目标标签
 * @param forceHide 强制隐藏（人工接管、截图前净屏）
 * @param waitForPaint 关闭遮罩后等两帧再返回，供截图使用
 */
async function syncAgentOverlay(tab, {forceHide = false, waitForPaint = false} = {}) {
  const contents = tab?.contents;
  if (!contents || contents.isDestroyed() || typeof contents.executeJavaScript !== 'function') return;
  // 空白新标签页尚未加载任何文档时 executeJavaScript 可能永不 resolve，直接跳过注入。
  const currentUrl = tab.url || (typeof contents.getURL === 'function' ? contents.getURL() : '');
  if (!currentUrl) return;
  const lockedByAgent = !forceHide && !tab.agentPaused && (isAgentGlowActive(tab) || Boolean(tab.agentBusy));
  const script = buildPageScript('agent-overlay', {
    glowVisible: !forceHide && isAgentGlowActive(tab),
    busyVisible: !forceHide && Boolean(tab.agentBusy),
    shieldVisible: lockedByAgent && !tab.agentDispatching,
    lockedByAgent,
    waitForPaint: Boolean(waitForPaint),
  });
  try {
    await Promise.race([
      contents.executeJavaScript(script, true),
      new Promise(resolve => setTimeout(resolve, OVERLAY_INJECT_TIMEOUT_MS)),
    ]);
  } catch {
    // 忽略页面尚未就绪或已销毁时的注入异常
  }
}

/** 进入自动化操作：立即点亮忙碌态。 */
function beginAgentControl(tab) {
  clearAgentOverlayTimer(tab);
  tab.agentBusy = true;
  void syncAgentOverlay(tab);
  tab.notifyState?.();
}

/** 退出自动化操作：延后关闭忙碌态，避免连续调用的遮罩闪烁。 */
function endAgentControl(tab, holdMs = AGENT_BUSY_HOLD_MS) {
  clearAgentOverlayTimer(tab);
  tab.agentOverlayTimer = setTimeout(() => {
    tab.agentOverlayTimer = undefined;
    tab.agentBusy = false;
    void syncAgentOverlay(tab);
    // 此刻没有导航事件会顺带发布快照，不主动推一次渲染层就永远停在「锁定」。
    tab.notifyState?.();
  }, holdMs);
}

module.exports = {clearAgentOverlayTimer, syncAgentOverlay, beginAgentControl, endAgentControl};
