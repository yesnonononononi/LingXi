/**
 * `lx run` 交互等待提示测试：验证收到 permission_request / elicitation_request 时
 * stderr 会输出可操作的提示信息，同时 stdout 保持只包含正文输出。
 */
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';

const CLI_ENTRY = fileURLToPath(new URL('../dist/index.js', import.meta.url));

function startMockBackend() {
  let stream = null;
  let seq = 0;

  const push = (sessionId, turnId, event) => {
    if (!stream) return;
    const envelope = {
      seq: ++seq,
      sessionId,
      turnId,
      timestamp: new Date().toISOString(),
      event,
    };
    stream.write(`event: envelope\ndata: ${JSON.stringify(envelope)}\n\n`);
  };

  const server = createServer((req, res) => {
    const url = new URL(req.url ?? '/', 'http://127.0.0.1');
    const path = url.pathname;

    if (req.method === 'POST' && path === '/sessions') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(
        JSON.stringify({
          code: 1,
          data: {
            sessionId: 's-run-1',
            cwd: process.cwd(),
            title: 'run test',
            status: 'DRAFT',
            currentMode: 'AUTO',
            availableModes: ['AUTO', 'PLAN', 'ASK'],
            configOptions: [],
          },
        }),
      );
      return;
    }

    if (req.method === 'GET' && path === '/sessions/s-run-1/events') {
      res.writeHead(200, {
        'Content-Type': 'text/event-stream',
        'Cache-Control': 'no-cache',
        Connection: 'keep-alive',
      });
      stream = res;
      res.write(`event: READY\ndata: ${JSON.stringify({ sessionId: 's-run-1' })}\n\n`);
      return;
    }

    if (req.method === 'POST' && path === '/sessions/s-run-1/prompt') {
      res.writeHead(200, { 'Content-Type': 'application/json' });
      res.end(
        JSON.stringify({
          code: 1,
          data: {
            sessionId: 's-run-1',
            turnId: 't-run-1',
            accepted: true,
            state: 'ACCEPTED',
          },
        }),
      );
      setImmediate(() => {
        push('s-run-1', 't-run-1', {
          type: 'permission_request',
          interactionId: 'perm-1',
          toolCallId: 'tc-1',
          title: '执行命令',
          payload: null,
        });
        push('s-run-1', 't-run-1', {
          type: 'elicitation_request',
          interactionId: 'ask-1',
          toolCallId: 'tc-2',
          prompt: '请选择方案',
          schema: null,
        });
        push('s-run-1', 't-run-1', {
          type: 'agent_message_chunk',
          messageId: 'm-1',
          text: '已完成',
        });
        push('s-run-1', 't-run-1', {
          type: 'turn_completed',
          stopReason: 'end_turn',
          errorMessage: null,
        });
        stream?.end();
      });
      return;
    }

    res.writeHead(404);
    res.end();
  });

  return new Promise((resolve) => {
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({
        baseUrl: `http://127.0.0.1:${addr.port}`,
        close: () => new Promise((done) => server.close(() => done())),
      });
    });
  });
}

test('lx run writes permission and elicitation hints to stderr without polluting stdout', async () => {
  const backend = await startMockBackend();
  try {
    const result = await new Promise((resolve, reject) => {
      const child = spawn(
        process.execPath,
        [CLI_ENTRY, 'run', '--url', backend.baseUrl, '--token', 'test-token', '测试交互提示'],
        { stdio: ['ignore', 'pipe', 'pipe'] },
      );
      let stdout = '';
      let stderr = '';
      child.stdout.setEncoding('utf8');
      child.stderr.setEncoding('utf8');
      child.stdout.on('data', (chunk) => (stdout += chunk));
      child.stderr.on('data', (chunk) => (stderr += chunk));
      child.on('error', reject);
      child.on('close', (code) => resolve({ code, stdout, stderr }));
    });

    assert.equal(result.code, 0);
    assert.equal(result.stdout, '已完成\n');
    assert.match(result.stderr, /perm-1/);
    assert.match(result.stderr, /执行命令/);
    assert.match(result.stderr, /ask-1/);
    assert.match(result.stderr, /请选择方案/);
  } finally {
    await backend.close();
  }
});
