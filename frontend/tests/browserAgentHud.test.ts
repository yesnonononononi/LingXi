import test from 'node:test';
import assert from 'node:assert/strict';
import type {AgentEvent} from '../src/types/Event';
import type {ProjectPageAgentHudRequest} from '../src/types/projectPagePreview';
import {createBrowserAgentHudBridge, isBuiltInBrowserTool} from '../src/views/chat/browserAgentHud';

function makeEvent<T extends AgentEvent['type']>(
  type: T,
  extra: Record<string, unknown> = {},
): AgentEvent {
  return {
    type,
    executionId: 'exec-1',
    timestamp: '2026-12-19T12:00:00Z',
    ...extra,
  } as AgentEvent;
}

interface FakeEnv {
  calls: ProjectPageAgentHudRequest[];
  restore: () => void;
}

function installFakeEnv(): FakeEnv {
  const calls: ProjectPageAgentHudRequest[] = [];
  const origWindow = (globalThis as Record<string, unknown>).window;

  (globalThis as Record<string, unknown>).window = {
    electronAPI: {
      projectPage: {
        updateAgentHud: async (req: ProjectPageAgentHudRequest) => {
          calls.push(req);
          return {ok: true as const, data: {applied: true}};
        },
      },
    },
  };

  return {
    calls,
    restore() {
      if (origWindow === undefined) {
        delete (globalThis as Record<string, unknown>).window;
      } else {
        (globalThis as Record<string, unknown>).window = origWindow;
      }
    },
  };
}

test('isBuiltInBrowserTool 仅匹配内置 lingxi-browser 的浏览器操作工具', () => {
  assert.equal(isBuiltInBrowserTool('browser_click'), true);
  assert.equal(isBuiltInBrowserTool('lingxi-browser__browser_fill'), true);
  assert.equal(isBuiltInBrowserTool('mcp__lingxi-browser__browser_navigate'), true);
  assert.equal(isBuiltInBrowserTool('mcp_lingxi-browser_browser_navigate'), true);
  assert.equal(isBuiltInBrowserTool('mcp_lingxi-browser_browser_click'), true);
  assert.equal(isBuiltInBrowserTool('mcp_lingxi_browser_browser_fill'), true);
  assert.equal(isBuiltInBrowserTool('lingxi-browser_browser_tabs'), true);
  assert.equal(isBuiltInBrowserTool('browser_type'), false);
  assert.equal(isBuiltInBrowserTool('browser_network_detail'), false);
  assert.equal(isBuiltInBrowserTool('playwright__browser_click'), false);
  assert.equal(isBuiltInBrowserTool('mcp_playwright_browser_click'), false);
  assert.equal(isBuiltInBrowserTool('search_files'), false);
  assert.equal(isBuiltInBrowserTool('design_capture'), false);
  assert.equal(isBuiltInBrowserTool(''), false);
});

test('idle 态对普通对话、思考增量、非浏览器与外置 MCP 工具完全静默', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('EXECUTION_STARTED'));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '思考中...'}));
    hud.onEvent(makeEvent('TOOL_CALL_PREPARE', {requestId: 'r1', toolName: 'search_files'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'search_files'}));
    hud.onEvent(makeEvent('TOOL_COMPLETED', {requestId: 'r1'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r2', toolName: 'playwright__browser_click'}));
    hud.onEvent(makeEvent('EXECUTION_SUSPENDED'));
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));

    assert.equal(env.calls.length, 0);

    hud.setTargetAvailable(false);
    hud.dispose();
    assert.equal(env.calls.length, 0);
  } finally {
    env.restore();
  }
});

test('调用内置浏览器工具才进入操控态，同工具 PREPARE/CALL 去重且不覆盖坐标', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('TOOL_CALL_PREPARE', {requestId: 'r1', toolName: 'lingxi-browser__browser_fill'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'lingxi-browser__browser_fill'}));

    assert.equal(env.calls.length, 1);
    assert.deepEqual(env.calls[0], {
      active: true,
      phase: 'busy',
      label: '填入内容',
    });
    assert.equal('x' in env.calls[0], false);
    assert.equal('y' in env.calls[0], false);

    // 完成后切入思考中，且不再为 PARTIAL_THINKING 推送高频正文
    hud.onEvent(makeEvent('TOOL_COMPLETED', {requestId: 'r1'}));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '第一步'}));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '第二步'}));

    assert.equal(env.calls.length, 2);
    assert.deepEqual(env.calls[1], {
      active: true,
      phase: 'thinking',
      label: '思考中',
    });

    // 挂起与恢复仅在活跃态流转
    hud.onEvent(makeEvent('EXECUTION_SUSPENDED'));
    assert.deepEqual(env.calls[2], {active: true, phase: 'paused', label: '等待确认'});

    hud.onEvent(makeEvent('EXECUTION_RESUME'));
    assert.deepEqual(env.calls[3], {active: true, phase: 'thinking', label: '思考中'});

    hud.dispose();
  } finally {
    env.restore();
  }
});

test('切离浏览器工具或执行结束时立即释放操控态与指针，且不重复派发', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'browser_click'}));
    assert.equal(env.calls.length, 1);

    // 切到非浏览器工具 -> 立刻释放操控态
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r2', toolName: 'search_files'}));
    assert.deepEqual(env.calls[1], {active: false, releaseControl: true});

    // 已回 idle，后续终态不再重复派发
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    assert.equal(env.calls.length, 2);

    // 再次进入操控态，终态直接释放
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r3', toolName: 'browser_navigate'}));
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    assert.deepEqual(env.calls.at(-1), {active: false, releaseControl: true});
    assert.equal(env.calls.length, 4);

    hud.dispose();
    assert.equal(env.calls.length, 4);
  } finally {
    env.restore();
  }
});

test('无网页标签目标时不推送激活，但仍记录操控态并在终态或面板关闭时释放', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();

    // 面板尚未展开时调用内置浏览器工具：不推空转 IPC，但记录进入操控态（Rust 侧会拉起面板）
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'browser_navigate'}));
    assert.equal(env.calls.length, 0);

    // 面板随后展开并执行结束 -> 仍能补发一次释放，确保 Rust 操控态与指针被关掉
    hud.setTargetAvailable(true);
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    assert.deepEqual(env.calls[0], {active: false, releaseControl: true});
    assert.equal(env.calls.length, 1);

    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r2', toolName: 'browser_click'}));
    assert.equal(env.calls.length, 2);

    hud.setTargetAvailable(false);
    assert.deepEqual(env.calls[2], {active: false, releaseControl: true});
    assert.equal(env.calls.length, 3);

    // 面板关闭后再收到浏览器工具事件不推激活 IPC
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r3', toolName: 'browser_scroll'}));
    assert.equal(env.calls.length, 3);

    hud.dispose();
  } finally {
    env.restore();
  }
});

test('onFirstBrowserTool 单轮内仅在首次内置浏览器调用时触发一次，终态或新一轮开始后重置', () => {
  const env = installFakeEnv();
  try {
    let openCount = 0;
    const hud = createBrowserAgentHudBridge({
      onFirstBrowserTool: () => {
        openCount += 1;
      },
    });

    hud.onEvent(makeEvent('EXECUTION_STARTED'));
    // 非浏览器与外置 MCP 工具不触发
    hud.onEvent(makeEvent('TOOL_CALL_PREPARE', {requestId: 'r0', toolName: 'search_files'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r0b', toolName: 'playwright__browser_click'}));
    assert.equal(openCount, 0);

    // 首次内置浏览器工具触发 1 次，PREPARE + CALL 及后续多次调用均不重复触发
    hud.onEvent(makeEvent('TOOL_CALL_PREPARE', {requestId: 'r1', toolName: 'lingxi-browser__browser_navigate'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'lingxi-browser__browser_navigate'}));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r2', toolName: 'browser_click'}));
    assert.equal(openCount, 1);

    // 用户中途收起面板后继续调用内置浏览器工具，不再强行弹开
    hud.setTargetAvailable(false);
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r3', toolName: 'browser_scroll'}));
    assert.equal(openCount, 1);

    // 本轮结束进入新一轮，再次首次调用时恢复触发
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    hud.onEvent(makeEvent('EXECUTION_STARTED'));
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r4', toolName: 'browser_navigate'}));
    assert.equal(openCount, 2);

    hud.dispose();
  } finally {
    env.restore();
  }
});
