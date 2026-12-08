import test from 'node:test';
import assert from 'node:assert/strict';

import type {AgentEvent} from '../src/types/Event';
import type {ToolBlock, TurnViewVO} from '../src/types/block';
import type {ChatMessage} from '../src/types/chat';
import {upsertTurnViewIntoMessages} from '../src/views/chat/blockProjection';
import {TurnStreamReducer} from '../src/views/chat/turnStreamReducer';

function toolBlock(patch: Partial<ToolBlock>): ToolBlock {
  return {
    type: 'TOOL',
    blockId: 'tool:call-1',
    responseId: '900',
    order: 2,
    status: 'STARTED',
    toolCallId: 'call-1',
    toolName: 'execute_command',
    arguments: '{"command":"echo hi","description":"run command"}',
    ...patch,
  };
}

function turnView(blocks: ToolBlock[], status: TurnViewVO['status'] = 'RUNNING', viewVersion = 1): TurnViewVO {
  return {
    sessionId: '100',
    turnId: '800',
    status,
    viewVersion,
    blocks,
  };
}

function blockEvent(type: 'TURN_SNAPSHOT' | 'BLOCK_UPSERT', view: TurnViewVO): AgentEvent {
  return {
    type,
    turnId: view.turnId,
    view,
  } as unknown as AgentEvent;
}

test('挂起审批中的命令在 EXECUTION_RESUME 到达前仍接收 TERMINAL_OUTPUT 并投影到 toolCalls', () => {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(() => messages, {sessionId: '100'});

  reducer.consume({
    type: 'EXECUTION_STARTED',
    metaData: {turnId: '800', sessionId: '100', rootSessionId: '100'},
  } as AgentEvent);

  // T1 挂起并写入占位 raw_output（stdout 为空）后，命令切入 STARTED（calling）开始执行
  reducer.consume(blockEvent('TURN_SNAPSHOT', turnView([
    toolBlock({status: 'PROMISED', version: '1', output: '{"outcome":"approved","stdout":""}'}),
  ], 'WAITING', 2)));
  reducer.consume({
    type: 'EXECUTION_SUSPENDED',
    metaData: {turnId: '800', sessionId: '100', rootSessionId: '100'},
  } as AgentEvent);
  reducer.consume(blockEvent('BLOCK_UPSERT', turnView([
    toolBlock({status: 'STARTED', version: '2', output: '{"outcome":"approved","stdout":""}'}),
  ], 'WAITING', 2)));

  assert.equal(messages.at(-1)?.isSuspended, true);

  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 0, chunk: 'line1\n'});
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 6, chunk: 'line2\n'});

  const trace = messages.at(-1)?.toolCalls?.find(tc => tc.id === 'call-1');
  assert.equal(trace?.status, 'calling');
  assert.equal(trace?.liveOutput, 'line1\nline2\n');
});

test('切回会话或刷新恢复运行中气泡后，currentTurnId 为空且首帧 offset > 0 也能续接', () => {
  const messages: ChatMessage[] = [];
  // 模拟切回会话时的历史回查：仅通过 upsertTurnViewIntoMessages 恢复气泡，reducer 的 currentTurnId 仍为 null
  upsertTurnViewIntoMessages(messages, turnView([toolBlock({status: 'STARTED', version: '1'})], 'RUNNING', 1));
  const reducer = new TurnStreamReducer(() => messages, {sessionId: '100'});

  // 中途接入，首帧 offset > 0
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 120, chunk: 'chunk-a\n'});
  // 重叠帧去重
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 120, chunk: 'chunk-a\nchunk-b\n'});
  // 完全重复帧忽略
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 124, chunk: 'k-a\n'});

  const trace = messages[0]?.toolCalls?.find(tc => tc.id === 'call-1');
  assert.equal(trace?.liveOutput, 'chunk-a\nchunk-b\n');
});

test('遇到断线缺口后仍能继续追加后续增量', () => {
  const messages: ChatMessage[] = [];
  upsertTurnViewIntoMessages(messages, turnView([toolBlock({status: 'STARTED', version: '1'})], 'RUNNING', 1));
  const reducer = new TurnStreamReducer(() => messages, {sessionId: '100'});

  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 0, chunk: 'part1\n'});
  // 中间 [6, 20) 丢失，直接收到 offset=20
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 20, chunk: 'part3\n'});
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 26, chunk: 'part4\n'});

  const trace = messages[0]?.toolCalls?.find(tc => tc.id === 'call-1');
  assert.equal(trace?.liveOutput, 'part1\npart3\npart4\n');
});

test('终态 BLOCK_UPSERT 与 TOOL_COMPLETED 清理 liveOutput，且后续迟到增量不再写回', () => {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(() => messages, {sessionId: '100'});

  reducer.consume(blockEvent('TURN_SNAPSHOT', turnView([
    toolBlock({status: 'STARTED', version: '1', output: '{"outcome":"approved","stdout":""}'}),
  ], 'WAITING', 1)));

  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 0, chunk: 'running...'});
  assert.equal(messages[0]?.toolCalls?.[0]?.liveOutput, 'running...');

  // 审批命令通过 BLOCK_UPSERT 收尾（未必经过 TOOL_COMPLETED）
  reducer.consume(blockEvent('BLOCK_UPSERT', turnView([
    toolBlock({status: 'COMPLETED', version: '2', output: '{"outcome":"approved","stdout":"done\\n"}'}),
  ], 'WAITING', 1)));

  const trace = messages[0]?.toolCalls?.[0];
  assert.equal(trace?.status, 'success');
  assert.equal(trace?.liveOutput, undefined);
  assert.equal('liveOutput' in (trace ?? {}), false);

  // 终态后迟到的增量不得复活 liveOutput
  reducer.consumeTerminalOutput({toolCallId: 'call-1', offset: 10, chunk: 'stale'});
  assert.equal(trace?.liveOutput, undefined);
});
