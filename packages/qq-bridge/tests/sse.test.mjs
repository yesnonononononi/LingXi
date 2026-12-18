import test from 'node:test';
import assert from 'node:assert/strict';
import { createSseParser } from '../src/sse.mjs';

test('一帧被切成两段也能拼回来', () => {
  const frames = [];
  const parse = createSseParser((frame) => frames.push(frame));

  parse('event: AI_MES');
  parse('SAGE\ndata: {"text":"你好"}\n');
  parse('\n');

  assert.deepEqual(frames, [{ event: 'AI_MESSAGE', data: '{"text":"你好"}' }]);
});

test('多帧连发 + 注释心跳 + 冒号后带空格', () => {
  const frames = [];
  const parse = createSseParser((frame) => frames.push(frame));

  parse(': heartbeat\n\nevent: READY\ndata:{"rootSessionId":"1"}\n\nevent: TOOL_COMPLETED\ndata: {"toolName":"x"}\n\n');

  assert.deepEqual(frames, [
    { event: 'READY', data: '{"rootSessionId":"1"}' },
    { event: 'TOOL_COMPLETED', data: '{"toolName":"x"}' },
  ]);
});

test('CRLF 换行同样能解析', () => {
  const frames = [];
  const parse = createSseParser((frame) => frames.push(frame));

  parse('event: HEARTBEAT\r\ndata: {"timestamp":1}\r\n\r\n');

  assert.deepEqual(frames, [{ event: 'HEARTBEAT', data: '{"timestamp":1}' }]);
});
