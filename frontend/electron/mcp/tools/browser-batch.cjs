/**
 * browser_batch：单次调用按序执行多个浏览器动作，减少模型推理往返。
 */

const {normalizeBoolean, normalizeInt, normalizeText} = require('../args.cjs');
const {TOOL_ERROR, toolError} = require('../errors.cjs');
const {describeForModel} = require('../errors.cjs');

const MAX_ACTIONS = 30;
const MAX_DELAY_MS = 5000;

module.exports = {
  name: 'browser_batch',
  method: 'batch',
  description: 'Execute a sequence of browser actions (browser_click, browser_fill, browser_type, browser_press_key, browser_wait, browser_scroll, browser_navigate, browser_query, browser_screenshot, browser_evaluate, browser_console, browser_network, browser_network_detail) in a single call. ALWAYS prefer this over issuing the same steps as separate browser_* calls once you know 2+ upcoming steps: one call replaces one model turn per step, and it ends with a changed-only snapshot so the batch is itself the observation step. Nested steps return no snapshot and browser_tabs is rejected; nesting browser_batch is rejected.',
  inputSchema: {
    type: 'object',
    properties: {
      actions: {
        type: 'array',
        minItems: 1,
        maxItems: MAX_ACTIONS,
        description: 'Ordered list of browser tool invocations to execute sequentially.',
        items: {
          type: 'object',
          properties: {
            tool: {type: 'string', description: 'Browser tool name (e.g. "browser_click", "browser_type", "browser_wait", "browser_screenshot").'},
            args: {type: 'object', description: 'Arguments passed to the target browser tool.'},
          },
          required: ['tool'],
        },
      },
      stopOnError: {type: 'boolean', description: 'Stop immediately if any step fails. Defaults to true.'},
      defaultDelayMs: {type: 'integer', minimum: 0, maximum: MAX_DELAY_MS, description: 'Delay in milliseconds between consecutive steps. Defaults to 30.'},
      snapshotAtEnd: {type: 'boolean', description: 'After all steps succeed, return the interactive elements added, changed or removed since the last snapshot. Defaults to true; pass false to suppress. Nested steps themselves return no snapshot unless a step sets returnSnapshot: true.'},
      tabId: {type: 'string', description: 'Optional default tab ID inherited by steps that omit args.tabId.'},
    },
    required: ['actions'],
  },

  async run(host, args) {
    if (!Array.isArray(args.actions) || args.actions.length === 0) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, 'actions 不能为空');
    }
    if (args.actions.length > MAX_ACTIONS) {
      throw toolError(TOOL_ERROR.INVALID_ARGUMENT, `actions 最多支持 ${MAX_ACTIONS} 步`);
    }
    // 延迟加载避免与 registry.cjs 循环引用
    const {findTool} = require('../registry.cjs');
    const stopOnError = normalizeBoolean(args.stopOnError, true);
    const defaultDelayMs = normalizeInt(args.defaultDelayMs, {fallback: 30, min: 0, max: MAX_DELAY_MS});
    const snapshotAtEnd = normalizeBoolean(args.snapshotAtEnd, true);
    const defaultTabId = normalizeText(args.tabId);

    const validatedSteps = [];
    for (let i = 0; i < args.actions.length; i += 1) {
      const step = args.actions[i] || {};
      const toolName = normalizeText(step.tool);
      if (!toolName || toolName === 'browser_batch') {
        throw toolError(TOOL_ERROR.INVALID_ARGUMENT, `第 ${i + 1} 步工具名无效或不允许嵌套调用 browser_batch`);
      }
      const targetTool = findTool(toolName);
      if (!targetTool || !targetTool.method) {
        throw toolError(TOOL_ERROR.INVALID_ARGUMENT, `第 ${i + 1} 步引用了未知浏览器工具: ${toolName}`);
      }
      const stepArgs = step.args && typeof step.args === 'object' ? {...step.args} : {};
      if (defaultTabId && !stepArgs.tabId) stepArgs.tabId = defaultTabId;
      // 快照只在 batch 结尾给一次：每步都带会把 30 步的批量结果变成 30 份快照
      if (stepArgs.returnSnapshot === undefined) stepArgs.returnSnapshot = false;
      validatedSteps.push({toolName, targetTool, stepArgs});
    }

    const state = await host.acquireState();
    const initialTabId = defaultTabId || normalizeText(validatedSteps[0]?.stepArgs?.tabId);
    const baseTab = host.resolveTab(state, initialTabId);

    const executeBatch = async () => {
      const results = [];
      let latestImages = null;
      let lastTabId = baseTab?.id || '';

      for (let i = 0; i < validatedSteps.length; i += 1) {
        const {toolName, targetTool, stepArgs} = validatedSteps[i];
        try {
          const res = await targetTool.run(host, stepArgs);
          if (res && typeof res.tabId === 'string' && res.tabId) lastTabId = res.tabId;
          if (res && Array.isArray(res.images) && res.images.length > 0) {
            latestImages = res.images;
            const summary = {...res};
            delete summary.images;
            results.push({step: i, tool: toolName, ok: true, result: summary});
          } else {
            results.push({step: i, tool: toolName, ok: true, result: res});
          }
        } catch (error) {
          results.push({step: i, tool: toolName, ok: false, error: describeForModel(error)});
          if (stopOnError) {
            return {
              ok: false,
              completedSteps: i,
              totalSteps: validatedSteps.length,
              results,
              ...(latestImages ? {images: latestImages} : {}),
            };
          }
        }

        if (defaultDelayMs > 0 && i < validatedSteps.length - 1) {
          await host.sleep(defaultDelayMs);
        }
      }

      const allOk = results.every(item => item.ok);
      let snapshot = null;
      if (snapshotAtEnd && allOk && typeof host.captureSnapshot === 'function') {
        const snapTab = (lastTabId && typeof host.getTabById === 'function' ? host.getTabById(state, lastTabId) : null) || baseTab;
        if (snapTab) snapshot = await host.captureSnapshot(snapTab, {changedOnly: true});
      }

      return {
        ok: allOk,
        completedSteps: results.length,
        totalSteps: validatedSteps.length,
        results,
        ...(snapshot ? {snapshot} : {}),
        ...(latestImages ? {images: latestImages} : {}),
      };
    };

    const runWithControl = async () => {
      const needCdpSession = baseTab
        && typeof host.withCdpSession === 'function'
        && typeof host.isViewVisible === 'function'
        && !host.isViewVisible(baseTab);
      return needCdpSession ? host.withCdpSession(baseTab, executeBatch) : executeBatch();
    };

    return baseTab && typeof host.withAgentControl === 'function'
      ? host.withAgentControl(baseTab, runWithControl)
      : runWithControl();
  },
};
