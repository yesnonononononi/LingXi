/**
 * Agent 接管忙碌态计时器：仅在宿主层维护 {@code tab.agentBusy} 并通知渲染层展示外框光环与横幅，
 * 不向目标网页 DOM / window 注入任何节点或全局标记。
 */

/** 工具调用结束后光晕多留一会儿，让用户看清刚才操作刚结束。 */
const AGENT_BUSY_HOLD_MS = 800;

function clearAgentOverlayTimer(tab) {
  clearTimeout(tab.agentOverlayTimer);
  tab.agentOverlayTimer = undefined;
}

/** 进入自动化操作：立即点亮忙碌态并推送宿主状态。 */
function beginAgentControl(tab) {
  clearAgentOverlayTimer(tab);
  tab.agentBusy = true;
  tab.notifyState?.();
}

/** 退出自动化操作：延后关闭忙碌态，避免连续调用时宿主状态条闪烁。 */
function endAgentControl(tab, holdMs = AGENT_BUSY_HOLD_MS) {
  clearAgentOverlayTimer(tab);
  tab.agentOverlayTimer = setTimeout(() => {
    tab.agentOverlayTimer = undefined;
    tab.agentBusy = false;
    // 此刻没有导航事件会顺带发布快照，必须主动推一次渲染层，否则工具栏会停在忙碌态。
    tab.notifyState?.();
  }, holdMs);
}

module.exports = {clearAgentOverlayTimer, beginAgentControl, endAgentControl};
