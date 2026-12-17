/**
 * browser_navigate：打开地址或前进/后退/刷新。
 *
 *写工具的约定：`run(host, args)` 只做参数归一与顺序编排，页面/标签能力全部经 host，
 * 这样单个工具可以在没有 Electron 的环境里用假 host 单测。
 */

const {normalizeBoolean, normalizeEnum, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');
const {captureErrorBaseline, collectNewErrors} = require('../tool-hints.cjs');

const ACTIONS = ['goto', 'back', 'forward', 'reload'];
const MAX_WAIT_MS = 30000;

module.exports = {
  name: 'browser_navigate',
  method: 'navigate',
  description: 'Navigate the built-in desktop browser: open a URL (goto) or go back, forward, or reload. It waits for load and returns a snapshot by default, so do not follow it with browser_query or browser_wait.',
  inputSchema: {
    type: 'object',
    properties: {
      action: {type: 'string', enum: ACTIONS, description: 'Navigation action. Defaults to goto.'},
      url: {type: 'string', description: 'Target http/https URL (required when action is goto).'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
      newTab: {type: 'boolean', description: 'Force opening a brand-new tab. By default the current blank tab or an already-open tab with the same URL is reused, so repeated navigation never stacks duplicate pages. Defaults to false.'},
      waitUntilLoad: {type: 'boolean', description: 'Wait for page load completion. Defaults to true.'},
      waitTimeoutMs: {type: 'integer', minimum: 1, maximum: MAX_WAIT_MS, description: 'Load wait timeout in milliseconds (max 30000).'},
      returnSnapshot: {type: 'boolean', description: 'Include a compact interactive elements snapshot with refs after load completes. Defaults to true when waitUntilLoad is true.'},
    },
    // url 只对 goto 必填：写成顶层 required 会让 back/forward/reload 被严格客户端拒掉，
    // 所以这条约束放在 run 里校验
  },

  async run(host, args) {
    const action = normalizeEnum(args.action, ACTIONS, 'goto');
    const tabId = normalizeText(args.tabId);
    const waitUntilLoad = normalizeBoolean(args.waitUntilLoad, true);
    const waitTimeoutMs = normalizeInt(args.waitTimeoutMs, {fallback: 15000, min: 1, max: MAX_WAIT_MS});
    const returnSnapshot = normalizeBoolean(args.returnSnapshot, waitUntilLoad);

    if (action !== 'goto') {
      const state = await host.acquireState();
      const tab = host.resolveTab(state, tabId);
      const errBaseline = captureErrorBaseline(host, tab);
      return host.withAgentControl(tab, async () => {
        state.activeTabId = tab.id;
        host.navigateHistory(state, tab, action);
        const loadResult = waitUntilLoad ? await host.waitForTabLoad(tab, waitTimeoutMs) : null;
        const snapshot = returnSnapshot && loadResult?.loadState !== 'failed' && typeof host.captureSnapshot === 'function'
          ? await host.captureSnapshot(tab)
          : null;
        const newErrors = collectNewErrors(host, tab, errBaseline);
        return this.describe(tab, action, loadResult, snapshot, newErrors);
      });
    }

    const url = normalizeText(args.url);
    if (!url) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'action=goto 时必须提供 url');
    }
    // 先自己判一遍协议：host 的校验只会抛普通 Error，模型就看不到错误码
    let parsedUrl = null;
    try {
      parsedUrl = new URL(url);
    } catch {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, `页面地址格式不正确: ${url}`);
    }
    if (parsedUrl.protocol !== 'http:' && parsedUrl.protocol !== 'https:') {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, `页面地址必须使用 http/https 协议: ${url}`);
    }
    const state = await host.acquireState();
    // 默认走 host 的落点判定：当前页就是目标 → 空白标签 → 同地址标签 → 新开。
    // 这样「多个 navigate」不会把同一页面叠成一排标签；newTab=true 才是强制新开。
    const tab = tabId
      ? host.resolveTab(state, tabId)
      : (normalizeBoolean(args.newTab, false) ? host.createTab(state) : host.resolveOpenTarget(state, url));
    if (!tab.url) tab.openedByAgent = true;

    const errBaseline = captureErrorBaseline(host, tab);
    return host.withAgentControl(tab, async () => {
      state.activeTabId = tab.id;
      const loadPromise = waitUntilLoad ? host.waitForTabLoad(tab, waitTimeoutMs) : null;
      host.loadUrl(state, tab, url);
      const loadResult = loadPromise ? await loadPromise : null;
      const snapshot = returnSnapshot && loadResult?.loadState !== 'failed' && typeof host.captureSnapshot === 'function'
        ? await host.captureSnapshot(tab)
        : null;
      const newErrors = collectNewErrors(host, tab, errBaseline);
      return this.describe(tab, 'goto', loadResult, snapshot, newErrors);
    });
  },

  /** 回给模型的状态摘要；加载结果与快照均为可选。 */
  describe(tab, action, loadResult, snapshot = null, newErrors = null) {
    return {
      action,
      tabId: tab.id,
      url: tab.url,
      title: tab.title,
      loadState: (loadResult && loadResult.loadState) || tab.loadState,
      errorCode: (loadResult && loadResult.errorCode) || tab.errorCode || 0,
      errorDescription: (loadResult && loadResult.errorDescription) || tab.errorDescription || '',
      ...(snapshot ? {snapshot} : {}),
      ...(newErrors ? {newErrors} : {}),
    };
  },
};
