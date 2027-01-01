'use strict';
/**
 * `list_mcp_tools` 结果渲染器契约：结构化清单代替原始 JSON。
 *
 * <p>锁三件事：完整窗口只显总数、被窗口截断时补「已列出」与「后续还有工具」、
 * 服务名写错时给出 `servers` 线索；解析不出对象（失败纯文本）退回文本兜底。</p>
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const {nextTick} = require('vue');
const harness = require('./support/chatProcessHarness.cjs');
const {text, mountComponent} = harness;

const McpToolsResult = harness.componentFromSrc('components/chat/process/toolResult/McpToolsResult.vue',
  {compileId: 'mcp-tools-result'});
const {resolveToolResultPayload} = harness.loadFromSrc('utils/toolResultPayload.ts');

/** 造一条 list_mcp_tools 工具轨迹，result 为回执 JSON 文本。 */
function toolCall(result) {
  return {id: 'mcp-list-1', toolName: 'list_mcp_tools', order: 0, status: 'success', result};
}

/** 挂载渲染器并返回根节点。 */
function mount(t, result) {
  const tool = toolCall(result);
  return mountComponent(t, McpToolsResult, {
    tool,
    payload: resolveToolResultPayload(tool),
    meta: null,
    isDark: true,
  });
}

test('完整窗口：显示服务名、总数与工具清单，不出现截断徽标', t => {
  const root = mount(t, JSON.stringify({
    mcpName: 'lingxi-browser',
    total: 2,
    start: 0,
    end: 2,
    hasMore: false,
    tools: [
      {name: 'mcp_lingxi-browser_navigate', description: '打开页面'},
      {name: 'mcp_lingxi-browser_snapshot', description: '读取页面结构'},
    ],
    servers: null,
  }));
  const visible = text(root);
  assert.match(visible, /lingxi-browser/);
  assert.match(visible, /共 2 个工具/);
  assert.match(visible, /mcp_lingxi-browser_navigate/);
  assert.match(visible, /打开页面/);
  assert.match(visible, /mcp_lingxi-browser_snapshot/);
  assert.doesNotMatch(visible, /已列出/);
  assert.doesNotMatch(visible, /后续还有工具/);
  assert.doesNotMatch(visible, /可用 MCP 服务/);
  assert.doesNotMatch(visible, /\{"mcpName"/, '不得把原始 JSON 糊在正文里');
});

test('窗口截断：补「已列出 N 个」与「后续还有工具」', t => {
  const root = mount(t, JSON.stringify({
    mcpName: 'github',
    total: 47,
    start: 0,
    end: 2,
    hasMore: true,
    tools: [
      {name: 'mcp_github_create_issue', description: '新建 issue'},
      {name: 'mcp_github_list_issues', description: '列出 issue'},
    ],
    servers: null,
  }));
  const visible = text(root);
  assert.match(visible, /共 47 个工具/);
  assert.match(visible, /已列出 2 个/);
  assert.match(visible, /后续还有工具/);
});

test('服务名写错：没有工具时给出可用服务线索', t => {
  const root = mount(t, JSON.stringify({
    mcpName: 'ghost',
    total: 0,
    start: 0,
    end: 0,
    hasMore: false,
    tools: [],
    servers: ['lingxi-browser', 'github'],
  }));
  const visible = text(root);
  assert.match(visible, /ghost/);
  assert.match(visible, /共 0 个工具/);
  assert.match(visible, /可用 MCP 服务：lingxi-browser, github/);
});

test('解析不出对象（失败纯文本）：退回文本兜底', t => {
  const root = mount(t, 'list_mcp_tools failed: boom');
  const visible = text(root).trim();
  assert.equal(visible, 'list_mcp_tools failed: boom');
});

test('回执是截断的半个 JSON：不臆断，同样退回文本兜底', async t => {
  const root = mount(t, '{"mcpName":"github","total":47,"tools":[{"name":"mcp_github_create_issue"...[OUTPUT_TRUNCATED]...');
  await nextTick();
  assert.match(text(root), /\[OUTPUT_TRUNCATED\]/);
  assert.doesNotMatch(text(root), /共 47 个工具/);
});
