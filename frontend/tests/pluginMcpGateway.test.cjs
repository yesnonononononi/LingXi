/**
 * 插件贡献工具的契约测试：一个最简工具从发布到被 MCP 客户端调用的完整往返。
 *
 * 只跑真实网关与回环 HTTP，不碰后端、不碰渲染层——那两层由集成验证覆盖。
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const {createPluginMcpGateway} = require('../electron/plugin-mcp-gateway.cjs');

/** 最简工具定义：插件侧 ctx.mcp.publish 收到的就是这几项（handler 留在渲染层，这里用替身）。 */
const DEMO_WAVE = {
  name: 'demo_wave',
  description: '让插件挥手',
  inputSchema: {type: 'object', properties: {times: {type: 'number'}}},
};

function rpc(port, token, payload, sessionId) {
  return new Promise((resolve, reject) => {
    const body = JSON.stringify(payload);
    const req = http.request({
      host: '127.0.0.1',
      port,
      path: '/mcp',
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Content-Length': Buffer.byteLength(body),
        Authorization: `Bearer ${token}`,
        ...(sessionId ? {'Mcp-Session-Id': sessionId} : {}),
      },
    }, res => {
      const chunks = [];
      res.on('data', chunk => chunks.push(chunk));
      res.on('end', () => resolve({
        status: res.statusCode,
        headers: res.headers,
        body: Buffer.concat(chunks).toString('utf8'),
      }));
    });
    req.on('error', reject);
    req.end(body);
  });
}

/** 握手并返回会话 id：除 tools/list 与 tools/call 外，协议还要求先 initialize（这里一并验）。 */
async function handshake(port, token) {
  const res = await rpc(port, token, {jsonrpc: '2.0', id: 1, method: 'initialize', params: {}});
  assert.equal(res.status, 200);
  const sessionId = res.headers['mcp-session-id'];
  assert.ok(sessionId, '握手必须下发会话 id');
  return sessionId;
}

test('插件发布一个工具：模型能看到它、调用能回到插件', async () => {
  const invoked = [];
  const gateway = createPluginMcpGateway({
    dispatch: async (pluginId, name, args) => {
      invoked.push({pluginId, name, args});
      return {waved: args.times ?? 1};
    },
  });

  try {
    const server = await gateway.sync('demo-plugin', [DEMO_WAVE]);
    assert.ok(server.url.startsWith('http://127.0.0.1:'), '服务只监听回环地址');

    const sessionId = await handshake(server.port, server.token);

    const listed = await rpc(server.port, server.token,
      {jsonrpc: '2.0', id: 2, method: 'tools/list', params: {}}, sessionId);
    const tools = JSON.parse(listed.body).result.tools;
    assert.equal(tools.length, 1);
    assert.equal(tools[0].name, DEMO_WAVE.name);
    assert.equal(tools[0].description, DEMO_WAVE.description);
    assert.deepEqual(tools[0].inputSchema, DEMO_WAVE.inputSchema, 'inputSchema 原样下发，不改写');

    const called = await rpc(server.port, server.token, {
      jsonrpc: '2.0', id: 3, method: 'tools/call',
      params: {name: DEMO_WAVE.name, arguments: {times: 3, sessionId: '42'}},
    }, sessionId);
    const result = JSON.parse(called.body).result;
    assert.equal(result.isError, false);
    assert.deepEqual(JSON.parse(result.content[0].text), {waved: 3});

    assert.equal(invoked.length, 1);
    assert.equal(invoked[0].pluginId, 'demo-plugin');
    assert.equal(invoked[0].name, DEMO_WAVE.name);
    assert.equal(invoked[0].args.sessionId, '42', '宿主注入的会话标识要原样送到插件');
  } finally {
    await gateway.stopAll();
  }
});

test('工具摘空即关服务；重复摘除幂等', async () => {
  const gateway = createPluginMcpGateway({dispatch: async () => ({ok: true})});
  try {
    const first = await gateway.sync('demo-plugin', [DEMO_WAVE]);

    const cleared = await gateway.sync('demo-plugin', []);
    assert.equal(cleared.running, false, '没有工具就不该留着监听端口');
    assert.equal((await gateway.status('demo-plugin')).running, false);

    await assert.rejects(
      () => rpc(first.port, first.token, {jsonrpc: '2.0', id: 1, method: 'initialize', params: {}}),
      /ECONNREFUSED/,
      '关掉之后端口必须真的不可连',
    );

    const again = await gateway.sync('demo-plugin', []);
    assert.equal(again.running, false);
  } finally {
    await gateway.stopAll();
  }
});

test('同一插件内重名工具被拒，避免模型看到重名目录', async () => {
  const gateway = createPluginMcpGateway({dispatch: async () => ({ok: true})});
  try {
    await assert.rejects(
      () => gateway.sync('demo-plugin', [DEMO_WAVE, {...DEMO_WAVE}]),
      /工具名重复/,
    );
  } finally {
    await gateway.stopAll();
  }
});

test('两个插件同名的工具互不干扰：各自端口、各自 provider', async () => {
  const gateway = createPluginMcpGateway({
    dispatch: async pluginId => ({from: pluginId}),
  });
  try {
    const wave = await gateway.sync('demo-plugin', [DEMO_WAVE]);
    const term = await gateway.sync('lingxi-terminal', [DEMO_WAVE]);
    assert.notEqual(wave.port, term.port, '一个插件一条服务');

    const waveSession = await handshake(wave.port, wave.token);
    const termSession = await handshake(term.port, term.token);

    const waveResult = await rpc(wave.port, wave.token, {
      jsonrpc: '2.0', id: 2, method: 'tools/call',
      params: {name: DEMO_WAVE.name, arguments: {}},
    }, waveSession);
    const termResult = await rpc(term.port, term.token, {
      jsonrpc: '2.0', id: 2, method: 'tools/call',
      params: {name: DEMO_WAVE.name, arguments: {}},
    }, termSession);

    assert.deepEqual(JSON.parse(JSON.parse(waveResult.body).result.content[0].text), {from: 'demo-plugin'});
    assert.deepEqual(JSON.parse(JSON.parse(termResult.body).result.content[0].text), {from: 'lingxi-terminal'});

    // 令牌不通用：拿桌面宠的令牌打终端的端口必须 401
    const crossToken = await rpc(term.port, wave.token, {jsonrpc: '2.0', id: 3, method: 'initialize', params: {}});
    assert.equal(crossToken.status, 401);
  } finally {
    await gateway.stopAll();
  }
});

test('handler 抛错与未发布工具都变成给模型看的错误文本，而不是协议层炸掉', async () => {
  const gateway = createPluginMcpGateway({
    dispatch: async (_pluginId, name) => {
      if (name === 'demo_wave') throw new Error('手太多，挥不过来');
      return {ok: true};
    },
  });
  try {
    const server = await gateway.sync('demo-plugin', [DEMO_WAVE]);
    const sessionId = await handshake(server.port, server.token);

    const thrown = await rpc(server.port, server.token, {
      jsonrpc: '2.0', id: 2, method: 'tools/call',
      params: {name: 'demo_wave', arguments: {}},
    }, sessionId);
    const thrownResult = JSON.parse(thrown.body).result;
    assert.equal(thrownResult.isError, true);
    assert.match(thrownResult.content[0].text, /挥不过来/);

    const missing = await rpc(server.port, server.token, {
      jsonrpc: '2.0', id: 3, method: 'tools/call',
      params: {name: 'demo_jump', arguments: {}},
    }, sessionId);
    assert.equal(JSON.parse(missing.body).result.isError, true);
  } finally {
    await gateway.stopAll();
  }
});
