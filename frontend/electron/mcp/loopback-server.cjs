/**
 * 本机回环 MCP 服务底座（Streamable HTTP）。
 *
 * <p>只监听 127.0.0.1，使用一次性随机 Bearer Token 鉴权，负责 HTTP/JSON-RPC、会话表与
 * content 组装。工具表与分派由调用方注入：内置浏览器服务与插件 MCP 网关都复用它，
 * 谁也不必再抄一遍鉴权与协议细节。</p>
 */
const http = require('node:http');
const {randomBytes, randomUUID, timingSafeEqual} = require('node:crypto');
const {describeForModel} = require('./errors.cjs');

const SUPPORTED_PROTOCOL_VERSIONS = new Set(['2025-11-25', '2025-03-26', '2024-11-05']);
const DEFAULT_PROTOCOL_VERSION = '2025-11-25';
const MAX_BODY_BYTES = 1024 * 1024;
/** 会话表上限：SDK 不一定发 DELETE，不加限制就是无上限增长。 */
const MAX_SESSIONS = 64;

function safeTokenEquals(actual, expected) {
  if (typeof actual !== 'string' || typeof expected !== 'string') return false;
  const a = Buffer.from(actual, 'utf8');
  const b = Buffer.from(expected, 'utf8');
  if (a.length !== b.length) return false;
  return timingSafeEqual(a, b);
}

function isAllowedLoopbackHost(hostHeader, port) {
  if (typeof hostHeader !== 'string' || !port) return false;
  const normalized = hostHeader.trim().toLowerCase();
  return normalized === `127.0.0.1:${port}` || normalized === `localhost:${port}`;
}

/**
 * 读 JSON 请求体。
 *
 * <p>超限时不 destroy 连接：连接断了响应就写不回去，调用方只会看到「连接被重置」而不是 413。</p>
 */
function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let totalBytes = 0;
    let settled = false;
    req.on('data', chunk => {
      if (settled) return;
      totalBytes += chunk.length;
      if (totalBytes > MAX_BODY_BYTES) {
        settled = true;
        const error = new Error('请求体超出 1MB 限制');
        error.code = 'BODY_TOO_LARGE';
        reject(error);
        req.resume();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (settled) return;
      settled = true;
      try {
        const text = Buffer.concat(chunks).toString('utf8').trim();
        resolve(text ? JSON.parse(text) : {});
      } catch {
        reject(new Error('JSON 请求体格式不正确'));
      }
    });
    req.on('error', error => {
      if (settled) return;
      settled = true;
      reject(error);
    });
  });
}

/**
 * 工具返回值 → MCP content blocks。
 *
 * <p>工具用 `images: [{data, mimeType}]` 声明图片块，其余字段序列化成一个文本块，
 * 图片块排在前面（模型先看图，再看元信息）。</p>
 */
function toContent(result) {
  if (!result || !Array.isArray(result.images) || result.images.length === 0) {
    return [{type: 'text', text: JSON.stringify(result)}];
  }
  const rest = {...result};
  const images = rest.images;
  delete rest.images;
  return [
    ...images.map(image => ({type: 'image', data: image.data, mimeType: image.mimeType || 'image/png'})),
    {type: 'text', text: JSON.stringify(rest)},
  ];
}

/**
 * 建一个回环 MCP 服务实例。
 *
 * @param serverName 握手时回报的服务名（决定后端日志与工具前缀来源之外的展示）
 * @param tools 返回当前工具定义数组的函数；每次 `tools/list` 都重新读取，工具集变化无需重启服务
 * @param invoke 工具执行入口 `(name, args) => Promise<unknown>`，异常会被转成给模型看的错误文本
 */
function createLoopbackMcpServer({serverName, serverVersion = '1.0.0', tools, invoke}) {
  if (typeof tools !== 'function') throw new Error('tools 必须是无参函数');
  if (typeof invoke !== 'function') throw new Error('invoke 必须是函数');

  let server = null;
  let port = 0;
  let token = '';
  const sessions = new Set();

  /** 记住会话并淘汰最旧的，避免 SDK 漏发 DELETE 时无限增长。 */
  const rememberSession = sessionId => {
    sessions.add(sessionId);
    if (sessions.size > MAX_SESSIONS) {
      const oldest = sessions.values().next().value;
      sessions.delete(oldest);
    }
  };

  /** 工具定义只暴露 name/description/inputSchema，执行函数与内部字段不进协议。 */
  const listDefinitions = () => tools().map(tool => ({
    name: tool.name,
    description: tool.description,
    inputSchema: tool.inputSchema,
  }));

  const callTool = async (name, args) => {
    if (!tools().some(tool => tool.name === name)) {
      return {content: [{type: 'text', text: `未知工具: ${name}`}], isError: true};
    }
    try {
      return {content: toContent(await invoke(name, args)), isError: false};
    } catch (error) {
      return {content: [{type: 'text', text: describeForModel(error)}], isError: true};
    }
  };

  const handleRpc = async (payload, res) => {
    if (!payload || typeof payload !== 'object' || payload.jsonrpc !== '2.0' || typeof payload.method !== 'string') {
      return {status: 400, body: {jsonrpc: '2.0', id: payload?.id ?? null, error: {code: -32600, message: 'Invalid JSON-RPC request'}}};
    }

    const {id, method, params} = payload;
    // 通知类消息（无 id）按 MCP Streamable HTTP 规范返回 202
    if (id === undefined || id === null) {
      return {status: 202, body: null};
    }

    if (method === 'initialize') {
      const requested = params?.protocolVersion;
      const negotiated = SUPPORTED_PROTOCOL_VERSIONS.has(requested) ? requested : DEFAULT_PROTOCOL_VERSION;
      const sessionId = randomUUID();
      rememberSession(sessionId);
      res.setHeader('Mcp-Session-Id', sessionId);
      return {
        status: 200,
        body: {
          jsonrpc: '2.0',
          id,
          result: {
            protocolVersion: negotiated,
            capabilities: {tools: {}},
            serverInfo: {name: serverName, version: serverVersion},
          },
        },
      };
    }

    if (method === 'ping') {
      return {status: 200, body: {jsonrpc: '2.0', id, result: {}}};
    }

    if (method === 'tools/list') {
      return {status: 200, body: {jsonrpc: '2.0', id, result: {tools: listDefinitions()}}};
    }

    if (method === 'tools/call') {
      const toolArgs = params?.arguments && typeof params.arguments === 'object' ? params.arguments : {};
      return {status: 200, body: {jsonrpc: '2.0', id, result: await callTool(params?.name, toolArgs)}};
    }

    return {status: 200, body: {jsonrpc: '2.0', id, error: {code: -32601, message: `Method not found: ${method}`}}};
  };

  const handleRequest = async (req, res) => {
    if (!isAllowedLoopbackHost(req.headers.host, port)) {
      res.writeHead(403, {'Content-Type': 'application/json'});
      res.end(JSON.stringify({error: 'Forbidden host'}));
      return;
    }

    const auth = req.headers.authorization || '';
    const bearer = auth.startsWith('Bearer ') ? auth.slice(7).trim() : '';
    if (!safeTokenEquals(bearer, token)) {
      res.writeHead(401, {'Content-Type': 'application/json'});
      res.end(JSON.stringify({error: 'Unauthorized'}));
      return;
    }

    const reqUrl = new URL(req.url || '/', `http://127.0.0.1:${port}`);
    if (reqUrl.pathname !== '/mcp') {
      res.writeHead(404, {'Content-Type': 'application/json'});
      res.end(JSON.stringify({error: 'Not found'}));
      return;
    }

    const sessionId = req.headers['mcp-session-id'];
    if (req.method === 'DELETE') {
      if (typeof sessionId === 'string') sessions.delete(sessionId);
      res.writeHead(204);
      res.end();
      return;
    }

    if (req.method !== 'POST') {
      res.writeHead(405, {'Content-Type': 'application/json', Allow: 'POST, DELETE'});
      res.end(JSON.stringify({error: 'Method not allowed'}));
      return;
    }

    let payload;
    try {
      payload = await readJsonBody(req);
    } catch (error) {
      const tooLarge = error && error.code === 'BODY_TOO_LARGE';
      res.writeHead(tooLarge ? 413 : 400, {'Content-Type': 'application/json'});
      res.end(JSON.stringify({
        jsonrpc: '2.0',
        id: null,
        error: {code: -32700, message: tooLarge ? 'Payload too large' : (error instanceof Error ? error.message : String(error))},
      }));
      return;
    }

    // 会话校验：带上来的 session id 必须是本进程发过的，否则按规范回 404
    if (payload?.method !== 'initialize' && typeof sessionId === 'string' && sessionId && !sessions.has(sessionId)) {
      res.writeHead(404, {'Content-Type': 'application/json'});
      res.end(JSON.stringify({error: 'Session not found'}));
      return;
    }

    const {status, body} = await handleRpc(payload, res);
    if (status === 202 || body === null) {
      res.writeHead(202);
      res.end();
      return;
    }
    res.writeHead(status, {'Content-Type': 'application/json'});
    res.end(JSON.stringify(body));
  };

  const getStatus = () => ({
    running: Boolean(server && server.listening && port > 0),
    port,
    url: server && server.listening && port > 0 ? `http://127.0.0.1:${port}/mcp` : '',
    token: server && server.listening ? token : '',
  });

  /**
   * 启动服务。
   *
   * <p>{@code server.listening} 要等 listen 回调才变 true，所以并发重入不能靠它挡：并用一次在飞的
   * start promise，否则第二个调用会新建一个 http.Server 覆盖引用，第一个实例的端口就永久泄漏。</p>
   */
  let starting = null;
  const start = async () => {
    if (server && server.listening) return getStatus();
    if (starting) return starting;
    starting = (async () => {
      token = randomBytes(24).toString('hex');
      const next = http.createServer((req, res) => {
        void handleRequest(req, res);
      });
      // 放宽 keep-alive 与请求超时：避免 Java HTTP 连接池复用超过默认 5s 的长连接时触发 ClosedChannelException，
      // 也防止人工接管或长耗时工具调用被 Node 提前断开。
      next.keepAliveTimeout = 65_000;
      next.headersTimeout = 66_000;
      next.requestTimeout = 0;
      server = next;
      await new Promise((resolve, reject) => {
        next.once('error', reject);
        next.listen(0, '127.0.0.1', () => {
          next.removeListener('error', reject);
          const addr = next.address();
          port = typeof addr === 'object' && addr ? addr.port : 0;
          resolve();
        });
      });
      return getStatus();
    })();
    try {
      return await starting;
    } finally {
      starting = null;
    }
  };

  const stop = async () => {
    // 启动还在飞就先等它落地，否则关掉的是 null，起来之后没人认领这个端口
    if (starting) await starting.catch(() => undefined);
    sessions.clear();
    const closing = server;
    server = null;
    port = 0;
    token = '';
    if (!closing) return getStatus();
    await new Promise(resolve => {
      closing.close(() => resolve());
      // keep-alive 连接不会自己断，长耗时的 tools/call 也在飞：直接掐掉，否则 close 回调永远不来
      if (typeof closing.closeAllConnections === 'function') closing.closeAllConnections();
    });
    return getStatus();
  };

  return {start, stop, getStatus};
}

module.exports = {createLoopbackMcpServer, isAllowedLoopbackHost, safeTokenEquals, toContent};
