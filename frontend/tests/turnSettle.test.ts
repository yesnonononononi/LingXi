import test from 'node:test';
import assert from 'node:assert/strict';

import type {AgentEvent} from '../src/types/Event';
import type {ChatMessage} from '../src/types/chat';
import {TurnStreamReducer} from '../src/views/chat/turnStreamReducer';
import {
    renderTurnState,
    settleTurnLiveItems,
    writeResponseText,
    writeToolTrace
} from '../src/views/chat/turnRenderState';
import {summarizeProcess} from '../src/utils/processSegments';
import {buildProcessTimeline} from '../src/utils/processTimeline';
import {AgentToolName} from '../src/utils/toolNames';

/**
 * 轮次终态收尾：仍声称「进行中」的残留条目必须被结算掉。
 *
 * <p>守的是一次真实故障：用户点停止后，被打断的那次响应永远等不到「与已流式文本等长的
 * COMPLETE 帧」，思考条目就一直是 `running`，折叠行于是在已取消的轮次上挂着「1 项进行中」；
 * 同时工具行也一直转圈。</p>
 */

const metadata = { sessionId: '7', turnId: '900' };

function bubble(patch: Partial<ChatMessage> = {}): ChatMessage {
  return {
    id: 'b1', role: 'assistant', content: '', timestamp: 0, isComplete: false,
    isThinking: true, isExploring: false, isSuspended: false,
    thoughtSteps: [], toolCalls: [], aiMessages: [], ...patch,
  } as ChatMessage;
}

/** 一次被打断的响应：思考只流了一半，工具刚发出还没有结论。 */
function interrupted(patch: Partial<ChatMessage> = {}): ChatMessage {
  const message = bubble(patch);
  writeResponseText(message, 'thinking:9', 'THINKING', 0, '被打断的推理');
  writeToolTrace(message, { id: 'c1', toolName: AgentToolName.ExecuteCommand, status: 'calling', order: 1 });
  return message;
}

test('轮次收尾后，残留的进行中条目被结算，折叠行不再出现「进行中」', () => {
  const message = interrupted({ isComplete: true });
  settleTurnLiveItems(message);

  assert.equal(message.thoughtSteps?.[0]?.status, 'success', '被打断的思考必须收尾');
  assert.equal(message.toolCalls?.[0]?.status, 'unknown', '没拿到结论的工具只能是「无结论」，不是失败');
  assert.equal(summarizeProcess(buildProcessTimeline(message)).runningCount, 0);
});

test('轮次未收尾时不得提前结算（实时态照旧）', () => {
  const message = interrupted();
  renderTurnState(message);

  assert.equal(message.thoughtSteps?.[0]?.status, 'running', '还在流式就是 running');
  assert.equal(message.toolCalls?.[0]?.status, 'calling', '还没有结论就是 calling');
});

test('取消事件走完整链路：气泡上的残留条目在终态帧到达时结算', () => {
  const messages: ChatMessage[] = [];
  const reducer = new TurnStreamReducer(() => messages, { sessionId: '7' });
  const send = (event: AgentEvent) => reducer.consume(event);
  send({ type: 'EXECUTION_STARTED', executionId: 'e', timestamp: '', metaData: metadata } as AgentEvent);
  const partial = (content: string, offset: number): AgentEvent => ({
    type: 'PARTIAL_THINKING', executionId: 'e', timestamp: '', metaData: metadata,
    responseId: '101', content, offset,
  });
  send(partial('还在推理', 0));
  send({ type: 'TOOL_CALL', executionId: 'e', timestamp: '', metaData: metadata,
    requestId: 'c1', toolName: AgentToolName.ExecuteCommand, order: 1, args: '{"command":"ls"}' } as AgentEvent);
  send({ type: 'EXECUTION_CANCELLED', executionId: 'e', timestamp: '', metaData: metadata } as AgentEvent);

  const answer = messages[0]!;
  assert.equal(answer.cancelled, true);
  assert.equal(answer.thoughtSteps?.[0]?.status, 'success');
  assert.equal(answer.toolCalls?.[0]?.status, 'unknown');
  assert.equal(summarizeProcess(buildProcessTimeline(answer)).runningCount, 0);
});
