/**
 * browser_query：列出可见交互元素与其稳定 ref。
 */

const {normalizeBoolean, normalizeInt, normalizeText} = require('../args.cjs');

const MAX_ITEMS = 100;
const DEFAULT_ITEMS = 60;

module.exports = {
  name: 'browser_query',
  method: 'query',
  description: 'Inspect visible interactive elements (including stable ref IDs like "e1", roles, states, values, labels, viewport visibility, selector hints, text), scroll position, and page text excerpt. Refs are stable across queries: an element keeps its ref until it leaves the DOM, newly appearing elements get fresh ids that are never recycled, so an old ref only ever goes stale (REF_STALE) and never points at a different element. Do not re-query just to refresh refs.',
  inputSchema: {
    type: 'object',
    properties: {
      selector: {type: 'string', description: 'Optional CSS selector filter. Defaults to common interactive elements.'},
      limit: {type: 'integer', minimum: 1, maximum: MAX_ITEMS, description: `Maximum elements to return (1-100). Defaults to ${DEFAULT_ITEMS}.`},
      includeDetails: {type: 'boolean', description: 'Include verbose className, index, and fallback path selectorHint fields. Defaults to false for compact output. Never changes refs.'},
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
    },
  },

  async run(host, args) {
    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const result = await host.withAgentControl(tab, () => host.runScript(tab, 'query', {
      customSelector: normalizeText(args.selector),
      maxItems: normalizeInt(args.limit, {fallback: DEFAULT_ITEMS, min: 1, max: MAX_ITEMS}),
      defaultSelector: host.defaultInteractiveSelector,
      includeDetails: normalizeBoolean(args.includeDetails, false),
    }));
    return {...result, tabId: tab.id};
  },
};
