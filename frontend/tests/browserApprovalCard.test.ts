import assert from 'node:assert/strict';
import test from 'node:test';
import type {ToolCallVO} from '../src/types/chat';
import {
  buildCardSummary,
  isCardToolName,
  resolveApprovalHeadline,
  resolveCardKind,
  toPromptCardData
} from '../src/utils/toolCallCard';

/** 后端 `content.kind=BROWSER` 的浏览器敏感操作审批卡（ToolCallVO 同形）。 */
function browserCard(overrides: Partial<ToolCallVO> = {}): ToolCallVO {
  return {
    id: '101',
    conversationId: '7',
    toolName: 'mcp_lingxi-browser_browser_fill',
    type: 'PROMISE',
    status: 'pending',
    title: '浏览器操作审批',
    content: {kind: 'BROWSER', action: '填写并提交表单', target: 'selector: #q', args: '{}'},
    allowedActions: ['APPROVE', 'REJECT'],
    ...overrides
  };
}

test('BROWSER 卡片：动作进正文、目标单独成字段，可审批态由保证书推导', () => {
  const card = toPromptCardData(browserCard());

  assert.equal(card.kind, 'BROWSER');
  assert.equal(card.content, '填写并提交表单');
  assert.equal(card.target, 'selector: #q');
  assert.equal(card.pending, true);
  assert.equal(card.unavailable, false);
});

test('BROWSER 卡片：分组摘要与折叠摘要都认这个形态', () => {
  const card = toPromptCardData(browserCard());

  assert.equal(resolveApprovalHeadline(card), '填写并提交表单：selector: #q');
  assert.match(buildCardSummary(card), /浏览器操作审批/);
});

test('卡片形态只认后端 content.kind，未知形态仍降级为 UNAVAILABLE', () => {
  assert.equal(resolveCardKind({kind: 'BROWSER'}), 'BROWSER');
  assert.equal(resolveCardKind({kind: 'browser'}), 'BROWSER');
  assert.equal(resolveCardKind({kind: 'SOMETHING_ELSE'}), 'UNAVAILABLE');
});

test('只有会被挂起成审批卡的浏览器动作才触发拉卡', () => {
  for (const name of [
    'mcp_lingxi-browser_browser_fill',
    'mcp_lingxi-browser_browser_evaluate',
    'mcp_lingxi-browser_browser_batch'
  ]) {
    assert.equal(isCardToolName(name), true, `${name} 可能被「敏感操作前确认」拦下`);
  }
  for (const name of [
    'mcp_lingxi-browser_browser_navigate',
    'mcp_lingxi-browser_browser_query',
    'mcp_other_browser_fill',
    'read_file'
  ]) {
    assert.equal(isCardToolName(name), false, `${name} 不产生审批卡`);
  }
});
