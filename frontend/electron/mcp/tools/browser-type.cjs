/**
 * browser_type：向当前焦点直接输入连续文本（不依赖 DOM 选择器，适用于 Canvas / noVNC 终端等场景）。
 */

const {normalizeBoolean, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');

async function dispatchEnter(host, tab) {
  if (host.canCdpSendKey(tab) && (!host.canSendInputEvent(tab) || !host.isViewVisible(tab))) {
    await host.cdpSendKey(tab, 'Enter', []);
    return 'cdp';
  }
  if (host.canSendInputEvent(tab) && host.isViewVisible(tab)) {
    host.pressEnter(tab);
    return 'native';
  }
  if (host.canCdpSendKey(tab)) {
    await host.cdpSendKey(tab, 'Enter', []);
    return 'cdp';
  }
  return 'none';
}

async function dispatchSegment(host, tab, segment, delayMs) {
  if (!segment) return;
  if (delayMs > 0 && host.canCdpSendKey(tab)) {
    for (const ch of segment) {
      if (ch.charCodeAt(0) <= 127) {
        await host.cdpSendKey(tab, ch, []);
      } else if (host.canCdpInsert(tab)) {
        await host.cdpInsertText(tab, ch);
      }
      await host.sleep(delayMs);
    }
    return;
  }
  if (host.isViewVisible(tab) && host.canInsertText(tab)) {
    await host.insertText(tab, segment);
    return;
  }
  if (host.canCdpInsert(tab)) {
    await host.cdpInsertText(tab, segment);
    return;
  }
  if (host.canInsertText(tab)) {
    await host.insertText(tab, segment);
    return;
  }
  throw toolError(TOOL_ERROR.INVALID_ARGUMENT, '当前标签页不支持文本输入通道');
}

module.exports = {
  name: 'browser_type',
  method: 'type',
  description: 'Type continuous text directly into the currently focused element or canvas without requiring a DOM selector (ideal for terminals, noVNC, or canvas editors). For inputs, selects and toggles use browser_fill (targets a selector, clears and validates); use this only when there is no DOM element to target or real keyboard events are required.',
  inputSchema: {
    type: 'object',
    properties: {
      text: {type: 'string', description: 'Text to type. Newlines ("\\n") are dispatched as Enter key presses.'},
      submit: {type: 'boolean', description: 'Press Enter after typing the text. Defaults to false.'},
      delayMs: {type: 'integer', minimum: 0, maximum: 500, description: 'Optional delay in milliseconds between characters. Defaults to 0.'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
    },
    required: ['text'],
  },

  async run(host, args) {
    if (typeof args.text !== 'string' || args.text.length === 0) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'text 不能为空');
    }
    const submit = normalizeBoolean(args.submit, false);
    const delayMs = normalizeInt(args.delayMs, {fallback: 0, min: 0, max: 500});
    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const navWatch = submit || args.text.includes('\n') ? host.beginNavigationWatch(tab) : null;

    const activeElement = await host.withAgentControl(tab, async () => {
      const willUseCdp = typeof host.withCdpSession === 'function'
        && ((delayMs > 0 && host.canCdpSendKey(tab))
          || (!host.isViewVisible(tab) && (host.canCdpInsert(tab) || host.canCdpSendKey(tab))));
      const runType = async () => {
        host.focusContents(tab);
        const lines = args.text.replace(/\r\n/g, '\n').split('\n');
        for (let i = 0; i < lines.length; i += 1) {
          await dispatchSegment(host, tab, lines[i], delayMs);
          if (i < lines.length - 1) {
            await dispatchEnter(host, tab);
          }
        }
        if (submit) {
          await dispatchEnter(host, tab);
        }
        return typeof host.readActiveElement === 'function' ? host.readActiveElement(tab) : null;
      };
      return willUseCdp ? host.withCdpSession(tab, runType) : runType();
    });

    const navigation = navWatch ? await navWatch.settle() : null;
    return {
      ok: true,
      length: args.text.length,
      submit,
      ...(activeElement ? {activeElement} : {}),
      tabId: tab.id,
      url: (navigation && navigation.url) || tab.url,
      title: (navigation && navigation.title) || tab.title,
      navigated: Boolean(navigation && navigation.navigated),
    };
  },
};
