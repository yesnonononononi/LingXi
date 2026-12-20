/**
 * ACP 端到端用例：官方 `@agentclientprotocol/sdk` 客户端 ↔ 真实 `lx acp` 桥（dist 产物）。
 *
 * <p>客户端不是手写桩：协议帧、initialize 顺序、session/update 与 request_permission 的
 * 编解码都由 SDK 负责，用例只提供一台按 /sessions 契约应答的后端（HTTP + SSE）。
 * 覆盖三条链路：session/load 历史回放、审批往返、工具事件往返。</p>
 */
import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { Readable, Writable } from 'node:stream';
import { fileURLToPath } from 'node:url';
import { test } from 'node:test';
import { client, ndJsonStream, PROTOCOL_VERSION } from '@agentclientprotocol/sdk';

const CLI_ENTRY = fileURLToPath(new URL('../dist/index.js', import.meta.url));
/** 与运行时同一套路径规则，保证不同平台上「相对路径归一」的期望值一致。 */
const CWD = resolve(tmpdir(), 'lx-acp-e2e');

function snapshotOf(sessionId, cwd) {
  return {
    sessionId,
    cwd,
    title: '端到端用例',
    status: 'DRAFT',
    currentMode: 'AUTO',
    availableModes: ['AUTO', 'PLAN', 'ASK'],
    configOptions: [],
  };
}

/** 一台只实现 /sessions 契约的后端：REST 回 Result 信封，事件走会话级 SSE。 */
async function startBackend() {
  const state = { streams: new Map(), interactions: [], created: [], sequence: 0 };
  const envelopes = [];

  const envelope = (sessionId, turnId, event) => ({
    seq: ++state.sequence,
    sessionId,
    turnId,
    timestamp: new Date().toISOString(),
    event,
  });

  const push = (sessionId, turnId, event) => {
    const stream = state.streams.get(sessionId);
    if (!stream) return;
    const frame = envelope(sessionId, turnId, event);
    envelopes.push(frame);
    stream.write(`event: envelope\ndata: ${JSON.stringify(frame)}\n\n`);
  };

  const json = (res, data) => {
    res.writeHead(200, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ code: 1, data }));
  };

  const readBody = (req) =>
    new Promise((resolveBody) => {
      const chunks = [];
      req.on('data', (chunk) => chunks.push(chunk));
      req.on('end', () => resolveBody(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {}));
    });

  const server = createServer(async (req, res) => {
    const url = new URL(req.url ?? '/', 'http://127.0.0.1');
    const path = url.pathname;

    if (req.method === 'POST' && path === '/sessions') {
      const body = await readBody(req);
      const created = snapshotOf('s-2', body.cwd ?? CWD);
      state.created.push(body);
      json(res, created);
      return;
    }
    if (req.method === 'GET' && /^\/sessions\/[^/]+$/.test(path)) {
      json(res, snapshotOf(decodeURIComponent(path.split('/')[2]), CWD));
      return;
    }
    if (req.method === 'GET' && /^\/sessions\/[^/]+\/history$/.test(path)) {
      const cursor = url.searchParams.get('cursor');
      if (!cursor) {
        json(res, {
          sessionId: 's-1',
          turns: [{ turnId: 't-2', events: [{ type: 'agent_message_chunk', messageId: 'resp-2', text: '最新一条回复' }] }],
          nextCursor: 'page-1',
          hasMore: true,
        });
      } else {
        json(res, {
          sessionId: 's-1',
          turns: [
            {
              turnId: 't-1',
              events: [
                { type: 'user_message_chunk', messageId: 'u-1', text: '请读取 README' },
                { type: 'agent_thought_chunk', messageId: 'resp-1', text: '先看文件' },
                { type: 'agent_message_chunk', messageId: 'resp-1', text: '读到了 hello-probe' },
                {
                  type: 'tool_call',
                  toolCallId: 'call-9',
                  name: 'read_file',
                  kind: 'read',
                  status: 'running',
                  input: { path: 'README.md' },
                  locations: [{ path: 'README.md', line: 12 }],
                  content: [{ type: 'diff', path: 'README.md', oldText: 'old', newText: 'new' }],
                },
                { type: 'tool_call_update', toolCallId: 'call-9', status: 'completed', output: 'hello-probe' },
              ],
            },
          ],
          nextCursor: null,
          hasMore: false,
        });
      }
      return;
    }
    if (req.method === 'GET' && /^\/sessions\/[^/]+\/events$/.test(path)) {
      const sessionId = decodeURIComponent(path.split('/')[2]);
      res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache', Connection: 'keep-alive' });
      res.write(`event: READY\ndata: ${JSON.stringify({ sessionId })}\n\n`);
      state.streams.set(sessionId, res);
      req.on('close', () => state.streams.delete(sessionId));
      return;
    }
    if (req.method === 'POST' && /^\/sessions\/[^/]+\/prompt$/.test(path)) {
      const sessionId = decodeURIComponent(path.split('/')[2]);
      const body = await readBody(req);
      json(res, { sessionId, turnId: 't-20', accepted: true, state: 'RUNNING' });
      // 先给工具事件，再抛审批请求；工具的收尾等审批回填后再发，形成完整往返。
      push(sessionId, 't-20', {
        type: 'tool_call',
        toolCallId: 'call-1',
        name: 'read_file',
        kind: 'read',
        status: 'running',
        input: { path: 'README.md' },
        locations: [{ path: 'README.md', line: 1 }],
      });
      push(sessionId, 't-20', {
        type: 'permission_request',
        interactionId: 'call-1',
        toolCallId: 'call-1',
        title: '允许读取 README.md？',
        payload: { version: 2 },
      });
      void body;
      return;
    }
    if (req.method === 'POST' && /^\/sessions\/[^/]+\/interactions\/[^/]+$/.test(path)) {
      const [, , sessionId] = path.split('/');
      const interactionId = decodeURIComponent(path.split('/')[4]);
      const body = await readBody(req);
      state.interactions.push({ sessionId: decodeURIComponent(sessionId), interactionId, body });
      json(res, {});
      push(decodeURIComponent(sessionId), 't-20', {
        type: 'tool_call_update',
        toolCallId: 'call-1',
        status: 'completed',
        output: 'hello-probe',
      });
      push(decodeURIComponent(sessionId), 't-20', {
        type: 'agent_message_chunk',
        messageId: 'resp-b',
        text: 'hello-probe',
      });
      push(decodeURIComponent(sessionId), 't-20', { type: 'turn_completed', stopReason: 'end_turn' });
      return;
    }
    if (req.method === 'POST' && /^\/sessions\/[^/]+\/cancel$/.test(path)) {
      json(res, null);
      return;
    }
    res.writeHead(404, { 'Content-Type': 'application/json' });
    res.end(JSON.stringify({ code: 404, errMsg: `未知路径 ${req.method} ${path}` }));
  });

  await new Promise((ready) => server.listen(0, '127.0.0.1', ready));
  const { port } = server.address();
  return {
    baseUrl: `http://127.0.0.1:${port}`,
    state,
    close: () =>
      new Promise((done) => {
        server.closeAllConnections?.();
        server.close(done);
      }),
  };
}

/** 拉起 dist 里的 `lx acp`，记录 stderr 与退出耗时；退出耗时用来卡「连接关闭后及时退出」。 */
function spawnBridge(baseUrl) {
  const started = Date.now();
  const child = spawn(process.execPath, [CLI_ENTRY, 'acp', '--url', baseUrl, '--token', 'test-token'], {
    stdio: ['pipe', 'pipe', 'pipe'],
  });
  const stderr = [];
  child.stderr.on('data', (chunk) => stderr.push(chunk.toString('utf8')));
  const exited = new Promise((done) => {
    child.on('exit', (code) => done({ code, elapsedMs: Date.now() - started }));
  });
  return { child, stderr, exited };
}

/** 用官方 SDK 客户端驱动 dist 里的 `lx acp`：客户端处理器与收集到的 session/update 都在这里。 */
async function withAcpClient(run) {
  const backend = await startBackend();
  const { child, stderr, exited } = spawnBridge(backend.baseUrl);
  try {
    await run({
      backend,
      stderr,
      open: (options) => {
        const updates = [];
        const app = client()
          .onNotification('session/update', async ({ params }) => {
            updates.push(params);
          })
          .onRequest('session/request_permission', async ({ params }) => {
            options?.onPermission?.(params);
            return { outcome: { outcome: 'selected', optionId: options?.optionId ?? 'allow-once' } };
          });
        const stream = ndJsonStream(Writable.toWeb(child.stdin), Readable.toWeb(child.stdout));
        return { app, stream, updates };
      },
    });
  } finally {
    child.stdin.end();
    const kill = setTimeout(() => child.kill(), 3_000);
    await exited;
    clearTimeout(kill);
    await backend.close();
  }
}

test('session/load 按倒序页正序回放历史，工具事件带绝对路径与差异内容', async () => {
  await withAcpClient(async ({ open }) => {
    const { app, stream, updates } = open();
    await app.connectWith(stream, async (ctx) => {
      const initialized = await ctx.request('initialize', {
        protocolVersion: PROTOCOL_VERSION,
        clientCapabilities: { elicitation: { form: {} } },
      });
      assert.equal(initialized.agentInfo?.name, 'LingXi');
      assert.equal(initialized.agentCapabilities?.loadSession, true);

      const loaded = await ctx.request('session/load', { sessionId: 's-1', cwd: CWD, mcpServers: [] });
      assert.equal(loaded.modes?.currentModeId, 'AUTO');

      const replay = updates.map(({ update }) => update);
      const sessionUpdates = replay.filter((update) => update.sessionUpdate !== 'available_commands_update');

      const order = sessionUpdates.map((update) => update.sessionUpdate);
      assert.deepEqual(order, [
        'user_message_chunk',
        'agent_thought_chunk',
        'agent_message_chunk',
        'tool_call',
        'tool_call_update',
        'agent_message_chunk',
      ]);

      const [user, thought, message, toolCall, toolUpdate, latest] = sessionUpdates;
      assert.equal(user.content.text, '请读取 README');
      assert.equal(thought.content.text, '先看文件');
      assert.equal(message.content.text, '读到了 hello-probe');
      assert.equal(toolCall.toolCallId, 'call-9');
      assert.equal(toolCall.kind, 'read');
      assert.equal(toolCall.status, 'in_progress');
      assert.equal(toolCall.locations[0].path, join(CWD, 'README.md'));
      assert.equal(toolCall.locations[0].line, 12);
      assert.equal(toolCall.content[0].path, join(CWD, 'README.md'));
      assert.equal(toolCall.content[0].newText, 'new');
      assert.equal(toolUpdate.toolCallId, 'call-9');
      assert.equal(toolUpdate.status, 'completed');
      assert.equal(latest.content.text, '最新一条回复');
    });
  });
});

test('审批往返：permission_request 走 request_permission 并把选择回填后端，工具事件随之推进', async () => {
  await withAcpClient(async ({ backend, open }) => {
    const permissionRequests = [];
    const { app, stream, updates } = open({ onPermission: (params) => permissionRequests.push(params) });

    await app.connectWith(stream, async (ctx) => {
      await ctx.request('initialize', {
        protocolVersion: PROTOCOL_VERSION,
        clientCapabilities: { elicitation: { form: {} } },
      });
      const created = await ctx.request('session/new', { cwd: CWD, mcpServers: [] });
      assert.equal(created.sessionId, 's-2');

      const response = await ctx.request('session/prompt', {
        sessionId: 's-2',
        prompt: [{ type: 'text', text: '读取 README 文件' }],
      });
      assert.equal(response.stopReason, 'end_turn');

      const sessionUpdates = updates.map(({ update }) => update);
      assert.deepEqual(
        sessionUpdates.map((update) => update.sessionUpdate),
        ['tool_call', 'tool_call_update', 'agent_message_chunk'],
      );
      assert.equal(sessionUpdates[0].toolCallId, 'call-1');
      assert.equal(sessionUpdates[0].locations[0].path, join(CWD, 'README.md'));
      assert.equal(sessionUpdates[1].status, 'completed');
      assert.equal(sessionUpdates[2].content.text, 'hello-probe');
    });

    assert.equal(permissionRequests.length, 1);
    assert.equal(permissionRequests[0].toolCall.toolCallId, 'call-1');
    assert.equal(permissionRequests[0].toolCall.title, '允许读取 README.md？');
    const [interaction] = backend.state.interactions;
    assert.equal(interaction.sessionId, 's-2');
    assert.equal(interaction.interactionId, 'call-1');
    assert.equal(interaction.body.action, 'APPROVE');
    assert.equal(interaction.body.expectedVersion, 2);
    assert.match(interaction.body.commandId, /^[0-9a-f-]{36}$/);
    assert.equal(interaction.body.text, undefined);
  });
});

test('连接关闭后桥进程及时退出，不遗留 SSE 订阅', async () => {
  const backend = await startBackend();
  const { child, stderr, exited } = spawnBridge(backend.baseUrl);
  try {
    const app = client().onNotification('session/update', async () => {});
    const stream = ndJsonStream(Writable.toWeb(child.stdin), Readable.toWeb(child.stdout));
    await app.connectWith(stream, async (ctx) => {
      await ctx.request('initialize', { protocolVersion: PROTOCOL_VERSION });
      // 建会话会挂上 SSE 订阅，这是进程退不出去的最大嫌疑。
      await ctx.request('session/new', { cwd: CWD, mcpServers: [] });
    });
    // 客户端收工：关掉桥进程的标准输入，等价于编辑器退出。
    child.stdin.end();
    const result = await Promise.race([
      exited,
      new Promise((ready) => setTimeout(() => ready(null), 2_000)),
    ]);
    assert.ok(result, `桥进程在连接关闭后 2s 内未退出，stderr:\n${stderr.join('')}`);
    assert.equal(result.code, 0);
    assert.match(stderr.join(''), /bridge stopped/);
  } finally {
    child.kill();
    await backend.close();
  }
});
