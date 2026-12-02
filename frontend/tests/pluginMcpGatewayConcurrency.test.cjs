/**
 * 并发与命名边界：这两个点是「发布多个工具」时最容易炸的地方。
 */
const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const {
  createPluginMcpGateway,
  pluginMcpServerName,
  MAX_SERVER_NAME,
} = require('../electron/plugin-mcp-gateway.cjs');

// 兜底：端口泄漏时事件循环不会自己退，别让一条断言失败变成挂满整个测试进程
setTimeout(() => {
  console.error('FAIL: 测试进程未退出（大概率有监听端口没关）');
  process.exit(1);
}, 10_000).unref();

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
      res.on('end', () => resolve({status: res.statusCode, headers: res.headers, body: Buffer.concat(chunks).toString('utf8')}));
    });
    req.on('error', reject);
    req.end(body);
  });
}

test('并发 sync 同一插件：复用同一条服务，不丢端口', async () => {
  const gateway = createPluginMcpGateway({dispatch: async () => ({ok: true})});
  try {
    // 插件在 activate() 里连着 publish 两个工具，第一发还没落地就发第二发
    const [first, second] = await Promise.all([
      gateway.sync('demo-plugin', [{name: 'demo_wave', description: 'wave', inputSchema: {type: 'object'}}]),
      gateway.sync('demo-plugin', [
        {name: 'demo_wave', description: 'wave', inputSchema: {type: 'object'}},
        {name: 'demo_jump', description: 'jump', inputSchema: {type: 'object'}},
      ]),
    ]);

    assert.equal(first.port, second.port, '并发启动必须落到同一个端口');
    assert.equal(first.token, second.token, '并发启动不能互相覆盖令牌');

    const init = await rpc(first.port, first.token, {jsonrpc: '2.0', id: 1, method: 'initialize', params: {}});
    assert.equal(init.status, 200, '服务必须真的可用');
    const sessionId = init.headers['mcp-session-id'];
    const listed = await rpc(first.port, first.token, {jsonrpc: '2.0', id: 2, method: 'tools/list', params: {}}, sessionId);
    const names = JSON.parse(listed.body).result.tools.map(tool => tool.name);
    assert.deepEqual(names, ['demo_wave', 'demo_jump'], '工具表是最新快照');

    await gateway.clear('demo-plugin');
    // Windows 上连接刚关闭的监听端口可能回 RESET 而不是 REFUSED，两种都算「端口已不可用」
    await assert.rejects(
      () => rpc(first.port, first.token, {jsonrpc: '2.0', id: 3, method: 'initialize', params: {}}),
      error => ['ECONNREFUSED', 'ECONNRESET'].includes(error.code),
      '关掉后不该有第二个实例偷偷占着端口',
    );
  } finally {
    await gateway.stopAll();
  }
});

test('插件 id 超过服务名上限时压缩成稳定短名', async () => {
  const longId = 'plugin-' + 'x'.repeat(56);
  const name = pluginMcpServerName(longId);

  assert.ok(name.startsWith('lx-plugin-'));
  assert.ok(name.length <= MAX_SERVER_NAME, `记录名 ${name.length} 超过后端 ${MAX_SERVER_NAME} 上限`);
  assert.equal(pluginMcpServerName(longId), name, '同一个插件每次算出的名字必须一致');

  const gateway = createPluginMcpGateway({dispatch: async () => ({ok: true})});
  try {
    const server = await gateway.sync(longId, [{name: 'tool', description: 'd', inputSchema: {type: 'object'}}]);
    assert.equal(server.serverName, name, '网关回报的记录名与命名函数一致');

    const init = await rpc(server.port, server.token, {jsonrpc: '2.0', id: 1, method: 'initialize', params: {}});
    assert.equal(JSON.parse(init.body).result.serverInfo.name, name);
  } finally {
    await gateway.stopAll();
  }
});

test('短 id 不做任何压缩：记录名就是前缀 + id', () => {
  assert.equal(pluginMcpServerName('demo-plugin'), 'lx-plugin-demo-plugin');
});
