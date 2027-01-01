'use strict';
/**
 * 工具结果渲染注册表守卫：形态判别、组件表覆盖、欠账可见。
 *
 * <p>不挂载组件（挂载属于 DOM 等价契约，见 `processDetailsSplit.test.cjs`），
 * 这里只锁「谁是哪种形态」「欠哪几个渲染器」这两件事。</p>
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const harness = require('./support/chatProcessHarness.cjs');

const {loadFromSrc} = harness;

const renderers = loadFromSrc('components/chat/process/toolResult/toolResultRenderers.ts');
const {AgentToolName} = loadFromSrc('utils/toolNames.ts');

/** 结果形态全集：新增形态必须同步这里，否则下面的覆盖断言会漏。 */
const KINDS = ['file-edit', 'file-delete', 'command', 'document', 'image', 'wiki', 'checklist', 'mcp-tools', 'text'];

test('组件表覆盖每一个结果形态，且没有多余键', () => {
  const mapped = Object.keys(renderers.TOOL_RESULT_COMPONENTS).sort();
  assert.deepEqual(mapped, [...KINDS].sort(), '形态与组件必须一一对应');
  for (const kind of KINDS) {
    assert.ok(renderers.TOOL_RESULT_COMPONENTS[kind], `形态 ${kind} 缺少组件，禁止 undefined（会白屏）`);
  }
});

test('欠账可见：复用文本兜底的形态必须显式登记在 PENDING_RENDERER_KINDS', () => {
  const fallback = renderers.FALLBACK_TEXT_RENDERER;
  const pending = new Set(renderers.PENDING_RENDERER_KINDS);
  for (const kind of KINDS) {
    // `text` 本体就是兜底形态，不参与「欠账」判定。
    if (kind === 'text') continue;
    const isFallback = renderers.TOOL_RESULT_COMPONENTS[kind] === fallback;
    assert.equal(isFallback, pending.has(kind),
      isFallback
        ? `形态 ${kind} 还是文本兜底，就必须留在 PENDING_RENDERER_KINDS 里`
        : `形态 ${kind} 已实现渲染器，必须从 PENDING_RENDERER_KINDS 移除`);
  }
  assert.equal(renderers.TOOL_RESULT_COMPONENTS.text, fallback, '文本兜底必须指向兜底组件本身');
});

test('全部固定工具都能解析出合法形态（未登记落 text，绝不 undefined）', () => {
  for (const name of Object.values(AgentToolName)) {
    const kind = renderers.resolveToolResultKind(name);
    assert.ok(KINDS.includes(kind), `工具 ${name} 解析出非法形态: ${kind}`);
  }
});

test('抽样：编辑走 diff 形态，读文件与动态工具落文本兜底', () => {
  assert.equal(renderers.resolveToolResultKind(AgentToolName.EditFile), 'file-edit');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.WriteFile), 'file-edit');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.UpdateChecklistStep), 'checklist');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.ExecuteCommand), 'command');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.ReadDocument), 'document');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.ListMcpTools), 'mcp-tools');

  // 读文件结果不进界面、MCP 远端形状不可枚举 —— 两者都必须落兜底。
  assert.equal(renderers.resolveToolResultKind(AgentToolName.ReadFile), 'text');
  assert.equal(renderers.resolveToolResultKind(AgentToolName.CallTool), 'text');
  assert.equal(renderers.resolveToolResultKind('mcp_some_server_some_tool'), 'text');
  assert.equal(renderers.resolveToolResultKind(''), 'text');
  assert.equal(renderers.resolveToolResultKind(undefined), 'text');
});
