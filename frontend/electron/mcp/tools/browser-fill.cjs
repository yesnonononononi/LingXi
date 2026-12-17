/**
 * browser_fill：给输入框/文本域/下拉框填值，必要时提交。
 *
 *优先原生输入通道（isTrusted，React 受控组件才认），拿不到时退 CDP，
 * 再拿不到才走页面脚本写值。提交语义两条路径统一走 submit 脚本。
 */

const {normalizeBoolean, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');
const {captureErrorBaseline, collectNewErrors, formatRecoveryHint} = require('../tool-hints.cjs');

module.exports = {
  name: 'browser_fill',
  method: 'fill',
  description: 'Fill text into an input, textarea, contenteditable, or select an option in a <select> by ref (from browser_query; the ref stays valid across queries) or CSS selector. Prefer this over clicking to focus and then browser_type: it clears, fills and (with submit: true) submits in one call, reports valueLength and returns a snapshot of the elements added, changed or removed since your last snapshot, so no follow-up browser_query is needed.',
  inputSchema: {
    type: 'object',
    properties: {
      ref: {type: 'string', description: 'Optional element ref from any browser_query result (e.g. "e2"). Refs stay valid while the element remains in the DOM.'},
      selector: {type: 'string', description: 'Optional CSS selector matching the input/select element (required if ref is omitted).'},
      value: {type: 'string', description: 'Text value to fill (or option value/label for <select>).'},
      index: {type: 'integer', minimum: 0, description: 'Zero-based index when multiple visible elements match. Defaults to 0.'},
      clear: {type: 'boolean', description: 'Clear existing content before filling. Defaults to true.'},
      submit: {type: 'boolean', description: 'Dispatch Enter key and submit enclosing form after filling. Defaults to false.'},
      returnSnapshot: {type: 'boolean', description: 'Include a snapshot of interactive elements added, changed or removed since the last snapshot. Defaults to true; pass false to suppress.'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
    },
    required: ['value'],
  },

  async run(host, args) {
    const rawRef = normalizeText(args.ref);
    const selector = normalizeText(args.selector);
    if (!rawRef && !selector) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'ref 与 selector 不能同时为空');
    }
    const textValue = args.value === undefined || args.value === null ? '' : String(args.value);
    const clear = normalizeBoolean(args.clear, true);
    const submit = normalizeBoolean(args.submit, false);
    const target = {
      rawRef,
      selector,
      index: normalizeInt(args.index, {fallback: 0, min: 0, max: 10000}),
      textValue,
      clear,
      submit,
    };

    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const errBaseline = submit ? captureErrorBaseline(host, tab) : null;
    const navWatch = submit ? host.beginNavigationWatch(tab) : null;

    let result;
    try {
      result = await host.withAgentControl(tab, async () => {
        const prepared = await host.runScript(tab, 'fill-prepare', target);
        if (!prepared || !prepared.ok) {
          const code = prepared?.staleRef ? TOOL_ERROR.REF_STALE : TOOL_ERROR.TARGET_NOT_FOUND;
          const hint = await formatRecoveryHint(host, tab);
          throw toolError(code, ((prepared && prepared.error) || '填充元素失败') + hint);
        }
        // select 由页面脚本直接改完值，原生输入通道对下拉无效
        if (prepared.handled) return prepared;

        let read;
        if (host.canInsertText(tab)) {
          const viewVisible = typeof host.isViewVisible === 'function' ? host.isViewVisible(tab) : true;
          if (!viewVisible && host.canCdpInsert(tab)) {
            if (clear && textValue === '') {
              if (!prepared.isEmptyBefore) {
                if (typeof host.canCdpSendKey === 'function' && host.canCdpSendKey(tab)) {
                  await host.cdpSendKey(tab, 'Backspace', []);
                } else {
                  host.deleteContent(tab);
                }
              }
            } else if (textValue !== '') {
              await host.cdpInsertText(tab, textValue);
            }
            read = await host.runScript(tab, 'fill-read', target);
          } else {
            host.focusContents(tab);
            if (clear && textValue === '') {
              if (!prepared.isEmptyBefore) host.deleteContent(tab);
            } else if (textValue !== '') {
              await host.insertText(tab, textValue);
            }
            read = await host.runScript(tab, 'fill-read', target);
            const minExpected = clear
              ? 1
              : (Number.isFinite(prepared.valueLengthBefore) ? prepared.valueLengthBefore + 1 : 1);
            // 面板失焦导致原生 insertText 被吞或漏字时，用 CDP 补一次
            if (textValue !== '' && read && read.ok && read.valueLength < minExpected && host.canCdpInsert(tab)) {
              await host.cdpInsertText(tab, textValue);
              read = await host.runScript(tab, 'fill-read', target);
            }
          }
        } else {
          read = await host.runScript(tab, 'fill-type', target);
        }
        if (!read || !read.ok) {
          const code = read?.staleRef ? TOOL_ERROR.REF_STALE : TOOL_ERROR.TARGET_NOT_FOUND;
          throw toolError(code, (read && read.error) || '填充元素失败');
        }
        if (submit) {
          // 原生 Enter 已可触发表单提交；仅在无原生键盘通道时才退回脚本派发提交事件，避免重复触发非可信事件
          let submittedViaNative = false;
          if (host.canInsertText(tab)) {
            if (host.isViewVisible(tab)) {
              host.pressEnter(tab);
              submittedViaNative = true;
            } else if (host.canCdpSendKey(tab)) {
              await host.cdpSendKey(tab, 'Enter', []);
              submittedViaNative = true;
            }
          }
          if (!submittedViaNative) {
            await host.runScript(tab, 'submit', target);
          }
        }
        return read;
      });
    } catch (error) {
      if (navWatch) {
        await navWatch.settle({silenceMs: 0, maxWaitMs: 0}).catch(() => undefined);
      }
      throw error;
    }

    const navigation = navWatch ? await navWatch.settle() : null;
    const newErrors = errBaseline ? collectNewErrors(host, tab, errBaseline) : null;
    const snapshot = normalizeBoolean(args.returnSnapshot, true) && typeof host.captureSnapshot === 'function'
      ? await host.captureSnapshot(tab, {changedOnly: true})
      : null;
    return {
      ...result,
      tabId: tab.id,
      url: (navigation && navigation.url) || tab.url,
      title: (navigation && navigation.title) || tab.title,
      navigated: Boolean(navigation && navigation.navigated),
      ...(snapshot ? {snapshot} : {}),
      ...(newErrors ? {newErrors} : {}),
    };
  },
};
