import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {resolve} from 'node:path';
import type {ChatTurn} from '../src/types/chat';
import {
  formatExecutionElapsed,
  resolveActiveExecutionStartMs,
} from '../src/views/chat/executionElapsedTimer';

test('formatExecutionElapsed 按 MM:SS 与 H:MM:SS 格式化累计耗时', () => {
  assert.equal(formatExecutionElapsed(0), '00:00');
  assert.equal(formatExecutionElapsed(-5000), '00:00');
  assert.equal(formatExecutionElapsed(Number.NaN), '00:00');
  assert.equal(formatExecutionElapsed(999), '00:00');
  assert.equal(formatExecutionElapsed(5_000), '00:05');
  assert.equal(formatExecutionElapsed(59_999), '00:59');
  assert.equal(formatExecutionElapsed(258_000), '04:18');
  assert.equal(formatExecutionElapsed(3_599_000), '59:59');
  assert.equal(formatExecutionElapsed(3_600_000), '1:00:00');
  assert.equal(formatExecutionElapsed(3_858_000), '1:04:18');
});

test('resolveActiveExecutionStartMs 仅取进行中主轮次的最新 startedAt', () => {
  assert.equal(resolveActiveExecutionStartMs(undefined), null);
  assert.equal(resolveActiveExecutionStartMs({}), null);

  const completedOnly: Record<string, ChatTurn> = {
    t1: {
      turnId: 't1',
      status: 'COMPLETED',
      startedAt: '2026-12-19T15:00:00.000Z',
    },
  };
  assert.equal(resolveActiveExecutionStartMs(completedOnly), null);

  const withChildAndMain: Record<string, ChatTurn> = {
    t1: {
      turnId: 't1',
      status: 'COMPLETED',
      startedAt: '2026-12-19T15:00:00.000Z',
    },
    t2: {
      turnId: 't2',
      status: 'RUNNING',
      startedAt: '2026-12-19T15:10:00.000Z',
    },
    t2Child: {
      turnId: 't2Child',
      parentTurnId: 't2',
      status: 'RUNNING',
      startedAt: '2026-12-19T15:12:00.000Z',
    },
  };
  assert.equal(
    resolveActiveExecutionStartMs(withChildAndMain),
    Date.parse('2026-12-19T15:10:00.000Z'),
  );

  const waitingTurn: Record<string, ChatTurn> = {
    t3: {
      turnId: 't3',
      status: 'WAITING',
      startedAt: '2026-12-19T15:20:00.000Z',
    },
  };
  assert.equal(
    resolveActiveExecutionStartMs(waitingTurn),
    Date.parse('2026-12-19T15:20:00.000Z'),
  );
});

test('ChatView 顶栏会话名右侧挂接无呼吸点等宽数字计时器', () => {
  const chatViewSrc = readFileSync(
    resolve(process.cwd(), 'src/views/chat/ChatView.vue'),
    'utf8',
  );
  const titleIdx = chatViewSrc.indexOf('data-testid="chat-title"');
  const timerIdx = chatViewSrc.indexOf('data-testid="chat-execution-timer"');
  const auditIdx = chatViewSrc.indexOf('data-testid="token-audit-entry"');
  assert.ok(titleIdx > 0 && timerIdx > titleIdx && auditIdx > timerIdx, '计时器必须位于会话标题与用量审计之间');
  assert.match(chatViewSrc, /data-testid="chat-execution-timer"[\s\S]{0,400}tabular-nums/, '计时器必须使用 tabular-nums 防抖动');
  const timerBlock = chatViewSrc.slice(timerIdx, timerIdx + 500);
  assert.doesNotMatch(timerBlock, /animate-pulse|animate-ping/, '计时器不得包含跳动呼吸点');
});
