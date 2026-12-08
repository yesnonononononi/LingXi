/**
 * `edit_file` 流式增删行数（工具行头部的 +N/−M）。
 *
 * <p>契约：参数生成期间数字由前端按分片实时算；完整入参到达后收敛一次；工具收尾后一律以后端
 * `metaData.fileEdit.plusLines/minusLines` 为准。这条优先级链任何一环写反，用户看到的要么是
 * 永远不动的数字，要么是永远不收敛的假数字。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import type {AgentEvent} from '../src/types/Event';
import type {ChatMessage} from '../src/types/chat';
import {TurnStreamReducer} from '../src/views/chat/turnStreamReducer';
import {getTurnState} from '../src/views/chat/turnRenderState';
import {AgentToolName} from '../src/utils/toolNames';

const metadata = { sessionId: '7', turnId: '900' };

function setup(): { bubble: ChatMessage; reducer: TurnStreamReducer } {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(() => messages, { sessionId: '7' });
  reducer.consume({ type: 'EXECUTION_STARTED', executionId: 'e', timestamp: '', metaData: metadata });
  return { reducer, bubble: messages[0]! };
}

/** 按分片切成若干帧，偏移由拼接顺序决定，避免手算长度写错基准。 */
function prepareFrames(chunks: string[], toolName = AgentToolName.EditFile): AgentEvent[] {
  let offset = 0;
  return chunks.map((chunk) => {
    const event = { type: 'TOOL_CALL_PREPARE', executionId: 'e', timestamp: '', metaData: metadata,
      responseId: '101', toolCallId: 'c1', toolName, partialArguments: chunk, partialArgsOffset: offset,
      order: 2 } as AgentEvent;
    offset += chunk.length;
    return event;
  });
}

function start(args: string, toolName = AgentToolName.EditFile): AgentEvent {
  return { type: 'TOOL_CALL', executionId: 'e', timestamp: '', metaData: metadata,
    responseId: '101', requestId: 'c1', toolName, args, order: 2 } as AgentEvent;
}

function completed(plusLines: number, minusLines: number): AgentEvent {
  return { type: 'TOOL_COMPLETED', executionId: 'e', timestamp: '', responseId: '101',
    metaData: { ...metadata, fileEdit: { plusLines, minusLines, oldStartLine: 3, oldEndLine: 4,
      newStartLine: 3, newEndLine: 5 } },
    requestId: 'c1', toolName: AgentToolName.EditFile, resultStatus: 'SUCCESS', output: '{}' } as unknown as AgentEvent;
}

function statOf(bubble: ChatMessage): { plus?: number; minus?: number } {
  const trace = getTurnState(bubble).tools['c1']!;
  return { plus: trace.plusLines, minus: trace.minusLines };
}

test('edit_file：参数流式生成期间增删行数随分片实时变化', () => {
  const { reducer, bubble } = setup();
  const frames = prepareFrames([
    '{"path":"a.txt","edits":[{"type":"REPLACE","oldText":"a\\nb\\nc","newText":"',
    'a\\nb\\nc\\nd',
    '\\ne"}]}'
  ]);

  reducer.consume(frames[0]!);
  // 新内容一个字都还没到：此刻算出来是「-3（整段删除）」，下一帧又一路回退，所以干脆不出数字。
  assert.deepEqual(statOf(bubble), { plus: undefined, minus: undefined }, '新内容还没来就先不报数');

  reducer.consume(frames[1]!);
  assert.deepEqual(statOf(bubble), { plus: 1, minus: 0 }, '相同行不重复计成删除');

  reducer.consume(frames[2]!);
  assert.deepEqual(statOf(bubble), { plus: 2, minus: 0 });
});

test('edit_file：偏移对不上的分片不会把数字算歪', () => {
  const { reducer, bubble } = setup();
  const frames = prepareFrames(['{"edits":[{"oldText":"x","newText":"y"}]}']);

  reducer.consume(frames[0]!);
  assert.deepEqual(statOf(bubble), { plus: 1, minus: 1 });

  // 偏移落在已收内容中间（重复帧）：丢弃，保持上一次结果。
  reducer.consume({ type: 'TOOL_CALL_PREPARE', executionId: 'e', timestamp: '', metaData: metadata,
    responseId: '101', toolCallId: 'c1', toolName: AgentToolName.EditFile,
    partialArguments: '{"oldText":"完全不同的参数"}', partialArgsOffset: 3, order: 2 } as AgentEvent);

  assert.deepEqual(statOf(bubble), { plus: 1, minus: 1 });
});

test('edit_file：完整入参到达后收敛，收尾以后端数字为准', () => {
  const { reducer, bubble } = setup();

  reducer.consume(prepareFrames(['{"edits":[{"oldText":"x","newText":"y'])[0]!);
  assert.deepEqual(statOf(bubble), { plus: 1, minus: 1 });

  reducer.consume(start('{"path":"a.txt","edits":[{"type":"REPLACE","oldText":"x\\ny","newText":"y"}]}'));
  assert.deepEqual(statOf(bubble), { plus: 0, minus: 1 }, '完整入参重算一次，丢过帧也能收敛');

  reducer.consume(completed(7, 2));
  assert.deepEqual(statOf(bubble), { plus: 7, minus: 2 }, '后端整文件 diff 才是权威');
});

test('write_file 不算实时增删：整份内容不是「改了多少行」', () => {
  const { reducer, bubble } = setup();

  reducer.consume(prepareFrames(['{"path":"a.txt","content":"a\\nb\\nc"}'], AgentToolName.WriteFile)[0]!);

  assert.deepEqual(statOf(bubble), { plus: undefined, minus: undefined });
});

test('edit_file：编辑失败后行尾不能继续挂着流式数字', () => {
  const { reducer, bubble } = setup();

  reducer.consume(prepareFrames(['{"edits":[{"type":"REPLACE","oldText":"a\\nb","newText":"a\\nb\\nc"}]}'])[0]!);
  assert.deepEqual(statOf(bubble), { plus: 1, minus: 0 });

  // oldText 没命中 / 越界被拒 / 用户拒绝：后端没有 fileEdit，输出也不是可解析的编辑摘要
  reducer.consume({ type: 'TOOL_COMPLETED', executionId: 'e', timestamp: '', responseId: '101',
    metaData: metadata, requestId: 'c1', toolName: AgentToolName.EditFile,
    resultStatus: 'FAILED', output: 'oldText 未匹配' } as unknown as AgentEvent);

  assert.deepEqual(statOf(bubble), { plus: undefined, minus: undefined }, '终态没有数字就是真的没有');
});

test('edit_file：轮次取消（工具无结论）时同样清掉流式数字', () => {
  const { reducer, bubble } = setup();

  reducer.consume(prepareFrames(['{"edits":[{"type":"REPLACE","oldText":"a\\nb","newText":"a\\nb\\nc"}]}'])[0]!);
  assert.deepEqual(statOf(bubble), { plus: 1, minus: 0 });

  reducer.consume({ type: 'EXECUTION_CANCELLED', executionId: 'e', timestamp: '',
    metaData: metadata } as unknown as AgentEvent);

  assert.deepEqual(statOf(bubble), { plus: undefined, minus: undefined });
});
