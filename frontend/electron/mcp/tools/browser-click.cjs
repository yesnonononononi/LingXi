/**
 * browser_click：按 ref / selector / 文本点击或悬停。
 *
 *点击可能触发导航，因此动作后给一个短静默窗口等导航起头（P1：旧实现直接返回点击
 * 瞬间的旧 URL，等于对模型撒谎），返回体统一带 loadState。
 */

const {normalizeBoolean, normalizeEnum, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');
const {captureErrorBaseline, collectNewErrors, formatRecoveryHint} = require('../tool-hints.cjs');

const MOUSE_BUTTONS = ['left', 'right', 'middle'];

module.exports = {
  name: 'browser_click',
  method: 'click',
  description: 'Click (or hover/drag) an element in the built-in browser page by ref (from browser_query; the ref stays valid across queries), CSS selector, visible text, or viewport coordinates (x, y) for canvas/no-DOM targets. The click waits for any navigation it triggers, reports url/loadState plus new console errors and failed requests, and returns snapshot: the interactive elements added, changed or removed since your last snapshot — act on those refs directly instead of spending a follow-up browser_query, browser_wait or browser_screenshot turn.',
  inputSchema: {
    type: 'object',
    properties: {
      ref: {type: 'string', description: 'Optional element ref from any browser_query result (e.g. "e3"). Refs stay valid while the element remains in the DOM, so re-query only after the element disappeared or the page navigated. Preferred for reliable targeting.'},
      selector: {type: 'string', description: 'Optional CSS selector (e.g. ".submit-btn", "#login", "button").'},
      text: {type: 'string', description: 'Optional visible text substring to match clickable elements (useful when classes are obfuscated or Tailwind-based).'},
      x: {type: 'integer', minimum: 0, description: 'Optional viewport X coordinate (pixels) in the actual preview panel CSS viewport (call browser_screenshot with viewportWidth: 0 first to match coordinates).'},
      y: {type: 'integer', minimum: 0, description: 'Optional viewport Y coordinate (pixels) in the actual preview panel CSS viewport (call browser_screenshot with viewportWidth: 0 first to match coordinates).'},
      button: {type: 'string', enum: MOUSE_BUTTONS, description: 'Mouse button: left, right, or middle. Defaults to left.'},
      clickCount: {type: 'integer', minimum: 1, maximum: 3, description: 'Number of clicks (1=single, 2=double, 3=triple). Defaults to 1.'},
      dragTo: {
        type: 'object',
        description: 'Optional destination coordinates {x, y} to drag from the target to.',
        properties: {
          x: {type: 'integer', minimum: 0},
          y: {type: 'integer', minimum: 0},
        },
        required: ['x', 'y'],
      },
      index: {type: 'integer', minimum: 0, description: 'Zero-based index when multiple visible elements match. Defaults to 0.'},
      hoverOnly: {type: 'boolean', description: 'Move mouse over the element without clicking (triggers CSS :hover and mouseenter/mouseover for dropdown menus or tooltips). Defaults to false.'},
      waitForNavigation: {type: 'boolean', description: 'Wait briefly for a navigation started by this click before returning. Defaults to true.'},
      returnSnapshot: {type: 'boolean', description: 'Include a snapshot of interactive elements added, changed or removed since the last snapshot. Defaults to true; pass false to suppress.'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
    },
  },

  async run(host, args) {
    const rawRef = normalizeText(args.ref);
    const rawSelector = normalizeText(args.selector);
    const rawText = normalizeText(args.text);
    const hasCoords = Number.isFinite(args.x) && Number.isFinite(args.y);
    if (!rawRef && !rawSelector && !rawText && !hasCoords) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'ref、selector、text 与坐标 (x, y) 不能同时为空');
    }
    const shouldHoverOnly = normalizeBoolean(args.hoverOnly, false);
    const shouldWaitNavigation = normalizeBoolean(args.waitForNavigation, true);
    const button = normalizeEnum(args.button, MOUSE_BUTTONS, 'left');
    const clickCount = normalizeInt(args.clickCount, {fallback: 1, min: 1, max: 3});
    const dragTo = args.dragTo && Number.isFinite(args.dragTo.x) && Number.isFinite(args.dragTo.y)
      ? {x: Math.max(0, Math.round(args.dragTo.x)), y: Math.max(0, Math.round(args.dragTo.y))}
      : null;

    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const errBaseline = captureErrorBaseline(host, tab);

    const navWatch = shouldWaitNavigation && !shouldHoverOnly ? host.beginNavigationWatch(tab) : null;
    const result = await host.withAgentControl(tab, async () => {
      if (hasCoords && !rawRef && !rawSelector && !rawText) {
        if (typeof host.dispatchMouse !== 'function') {
          throw toolError(TOOL_ERROR.UNSUPPORTED_OPERATION || 'UNSUPPORTED_OPERATION', '当前宿主不支持坐标鼠标事件');
        }
        const mouseRes = await host.dispatchMouse(tab, {
          x: Math.max(0, Math.round(args.x)),
          y: Math.max(0, Math.round(args.y)),
          button,
          clickCount,
          hoverOnly: shouldHoverOnly,
          dragTo,
        });
        const activeElement = typeof host.readActiveElement === 'function' ? await host.readActiveElement(tab) : null;
        const panelViewport = typeof host.getPanelViewport === 'function' ? host.getPanelViewport(tab) : null;
        return {
          ...mouseRes,
          ...(activeElement ? {activeElement} : {}),
          ...(panelViewport ? {panelViewport} : {}),
        };
      }
      const canNativeMouse = typeof host.canDispatchMouse === 'function' && host.canDispatchMouse(tab);
      const scriptArgs = {
        rawRef,
        rawSelector,
        rawText,
        targetIndex: normalizeInt(args.index, {fallback: 0, min: 0, max: 10000}),
        hoverOnly: shouldHoverOnly,
        defaultClickSelector: host.defaultClickSelector,
        domFallback: !canNativeMouse,
      };
      const res = await host.runScript(tab, 'click', scriptArgs);
      if (res && res.ok && canNativeMouse) {
        const mouseRes = await host.dispatchMouse(tab, {
          x: res.centerX,
          y: res.centerY,
          button,
          clickCount,
          hoverOnly: shouldHoverOnly,
          dragTo,
        });
        if (shouldHoverOnly && typeof host.sleep === 'function') {
          await host.sleep(60);
        }
        return {...res, ...(mouseRes?.channel ? {channel: mouseRes.channel} : {})};
      }
      if (res && res.ok && shouldHoverOnly && typeof host.dispatchHover === 'function') {
        await host.dispatchHover(tab, res.centerX, res.centerY);
      }
      return res;
    });
    if (!result || !result.ok) {
      if (navWatch) {
        await navWatch.settle({silenceMs: 0, maxWaitMs: 0}).catch(() => undefined);
      }
      const code = result?.staleRef ? TOOL_ERROR.REF_STALE : TOOL_ERROR.TARGET_NOT_FOUND;
      const hint = await formatRecoveryHint(host, tab);
      throw toolError(code, ((result && result.error) || '点击元素失败') + hint);
    }

    // 监听必须在动作之前注册、在动作之后 settle：先 settle 就开始计时，会漏掉点击引发的导航
    const silenceMs = result.nonNavControl ? 50 : 150;
    const navigation = navWatch ? await navWatch.settle({silenceMs}) : null;
    const openedTab = navigation?.openedTabId && typeof host.getTabById === 'function'
      ? host.getTabById(state, navigation.openedTabId)
      : null;
    const wantSnapshot = normalizeBoolean(args.returnSnapshot, true);
    const snapshotTarget = openedTab || tab;
    const snapshot = wantSnapshot && typeof host.captureSnapshot === 'function'
      ? await host.captureSnapshot(snapshotTarget, {changedOnly: true})
      : null;
    const newErrors = collectNewErrors(host, tab, errBaseline);
    return {
      ...result,
      tabId: tab.id,
      url: (navigation && navigation.url) || result.currentUrl || tab.url,
      title: (navigation && navigation.title) || result.currentTitle || tab.title,
      loadState: (navigation && navigation.loadState) || tab.loadState,
      navigated: Boolean(navigation && navigation.navigated),
      ...(navigation?.inPlace ? {inPlace: true} : {}),
      ...(navigation?.openedTabId ? {
        openedTabId: navigation.openedTabId,
        openedUrl: navigation.openedUrl || openedTab?.url || '',
        openedTitle: navigation.openedTitle || openedTab?.title || '',
      } : {}),
      ...(snapshot ? {snapshot} : {}),
      ...(newErrors ? {newErrors} : {}),
    };
  },
};
