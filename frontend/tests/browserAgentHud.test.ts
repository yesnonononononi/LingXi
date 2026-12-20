import test from 'node:test';
import assert from 'node:assert/strict';
import type {AgentEvent} from '../src/types/Event';
import type {ProjectPageAgentHudRequest} from '../src/types/projectPagePreview';
import {createBrowserAgentHudBridge} from '../src/views/chat/browserAgentHud';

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

interface FakeClock {
  calls: ProjectPageAgentHudRequest[];
  advance: (ms: number) => void;
  restore: () => void;
}

function installFakeEnv(): FakeClock {
  let now = 1_700_000_000_000;
  let nextTimerId = 1;
  const timers = new Map<number, {due: number; fn: () => void}>();
  const calls: ProjectPageAgentHudRequest[] = [];
  const origDateNow = Date.now;
  const origWindow = (globalThis as Record<string, unknown>).window;

  Date.now = () => now;
  (globalThis as Record<string, unknown>).window = {
    setTimeout: (fn: () => void, delay = 0) => {
      const id = nextTimerId++;
      timers.set(id, {due: now + Math.max(0, delay), fn});
      return id;
    },
    clearTimeout: (id: number) => {
      timers.delete(id);
    },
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
    advance(ms: number) {
      const target = now + ms;
      while (true) {
        let earliestId: number | null = null;
        let earliestDue = Infinity;
        for (const [id, entry] of timers) {
          if (entry.due <= target && entry.due < earliestDue) {
            earliestDue = entry.due;
            earliestId = id;
          }
        }
        if (earliestId === null) break;
        const entry = timers.get(earliestId);
        timers.delete(earliestId);
        now = earliestDue;
        entry?.fn();
      }
      now = target;
    },
    restore() {
      Date.now = origDateNow;
      if (origWindow === undefined) {
        delete (globalThis as Record<string, unknown>).window;
      } else {
        (globalThis as Record<string, unknown>).window = origWindow;
      }
    },
  };
}

test('createBrowserAgentHudBridge 以 150ms 尾沿节流合并高频思考增量并保留尾部缓冲', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '第一步'}));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '检查页面'}));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '并定位按钮'}));

    assert.equal(env.calls.length, 1);
    assert.deepEqual(env.calls[0], {
      active: true,
      phase: 'thinking',
      label: '思考中',
      streamText: '第一步',
    });

    env.advance(150);
    assert.equal(env.calls.length, 2);
    assert.deepEqual(env.calls[1], {
      active: true,
      phase: 'thinking',
      label: '思考中',
      streamText: '第一步检查页面并定位按钮',
    });

    hud.dispose();
  } finally {
    env.restore();
  }
});

test('createBrowserAgentHudBridge 识别内置浏览器工具与带 MCP 前缀工具名，且不覆盖坐标', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r1', toolName: 'lingxi-browser__browser_fill'}));
    assert.deepEqual(env.calls.at(-1), {
      active: true,
      phase: 'busy',
      label: '填入内容',
      streamText: '',
    });
    assert.equal('x' in (env.calls.at(-1) ?? {}), false);
    assert.equal('y' in (env.calls.at(-1) ?? {}), false);

    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r2', toolName: 'search_files'}));
    assert.deepEqual(env.calls.at(-1), {
      active: true,
      phase: 'busy',
      label: '调用 · search_files',
      streamText: '',
    });

    hud.dispose();
  } finally {
    env.restore();
  }
});

test('createBrowserAgentHudBridge 终态延迟 700ms 隐藏，新轮次启动则取消隐藏', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('EXECUTION_STARTED'));
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    env.advance(400);
    assert.equal(env.calls.some(c => c.active === false), false);

    hud.onEvent(makeEvent('EXECUTION_STARTED'));
    env.advance(500);
    assert.equal(env.calls.some(c => c.active === false), false);

    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    env.advance(700);
    assert.deepEqual(env.calls.at(-1), {active: false, streamText: ''});

    hud.dispose();
  } finally {
    env.restore();
  }
});

test('createBrowserAgentHudBridge dispose 后取消待发节流与隐藏定时器', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();
    hud.setTargetAvailable(true);

    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: 'A'}));
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: 'B'}));
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    hud.dispose();

    const countBefore = env.calls.length;
    env.advance(1000);
    assert.equal(env.calls.length, countBefore);
  } finally {
    env.restore();
  }
});

test('createBrowserAgentHudBridge 无网页标签目标时不推送，目标消失补发一次隐藏', () => {
  const env = installFakeEnv();
  try {
    const hud = createBrowserAgentHudBridge();

    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '不该发出'}));
    hud.onEvent(makeEvent('EXECUTION_COMPLETED'));
    env.advance(1000);
    assert.equal(env.calls.length, 0);

    hud.setTargetAvailable(true);
    hud.onEvent(makeEvent('PARTIAL_THINKING', {content: '发出'}));
    assert.equal(env.calls.length, 1);

    hud.setTargetAvailable(false);
    assert.deepEqual(env.calls.at(-1), {active: false, streamText: ''});
    assert.equal(env.calls.length, 2);

    // 目标消失后即便再收到事件也不推，避免面板收起后继续空转 IPC。
    hud.onEvent(makeEvent('TOOL_CALL', {requestId: 'r9', toolName: 'browser_click'}));
    env.advance(1000);
    assert.equal(env.calls.length, 2);

    hud.dispose();
  } finally {
    env.restore();
  }
});
