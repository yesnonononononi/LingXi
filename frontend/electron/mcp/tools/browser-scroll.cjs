/**
 * browser_scroll：整页或指定容器按方向滚动。
 */

const {normalizeBoolean, normalizeEnum, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');

const DIRECTIONS = ['down', 'up', 'top', 'bottom'];
const MAX_SCROLL_PX = 100000;

module.exports = {
  name: 'browser_scroll',
  method: 'scroll',
  description: 'Scroll the page or a specific scrollable container (down, up, top, bottom, or by pixel amount). browser_click scrolls its target into view by itself; use this for lazy or infinite content. Each scroll returns the interactive elements added, changed or removed since your last snapshot, so lazy-loaded content arrives ready to use without a follow-up browser_query.',
  inputSchema: {
    type: 'object',
    properties: {
      direction: {type: 'string', enum: DIRECTIONS, description: 'Scroll direction. Defaults to down.'},
      amount: {type: 'integer', minimum: 1, maximum: MAX_SCROLL_PX, description: 'Optional pixel offset for up/down scrolling. Defaults to 80% of viewport height.'},
      selector: {type: 'string', description: 'Optional CSS selector of a target container or element to scroll.'},
      returnSnapshot: {type: 'boolean', description: 'Include a snapshot of interactive elements added, changed or removed since the last snapshot. Defaults to true; pass false to suppress.'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
    },
  },

  async run(host, args) {
    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const returnSnapshot = normalizeBoolean(args.returnSnapshot, true);
    const {result, snapshot} = await host.withAgentControl(tab, async () => {
      const scrollRes = await host.runScript(tab, 'scroll', {
        direction: normalizeEnum(args.direction, DIRECTIONS, 'down'),
        px: normalizeInt(args.amount, {fallback: 0, min: 1, max: MAX_SCROLL_PX}),
        selector: normalizeText(args.selector),
      });
      if (!scrollRes || !scrollRes.ok) {
        throw toolError(TOOL_ERROR.TARGET_NOT_FOUND, (scrollRes && scrollRes.error) || '滚动页面失败');
      }
      const snap = returnSnapshot && typeof host.captureSnapshot === 'function'
        ? await host.captureSnapshot(tab, {changedOnly: true})
        : null;
      return {result: scrollRes, snapshot: snap};
    });
    return {...result, tabId: tab.id, ...(snapshot ? {snapshot} : {})};
  },
};
