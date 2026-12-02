/**
 * 插件 MCP 网关：把插件声明的工具发布成独立的回环 MCP 服务。
 *
 * <p><b>一个插件一条服务</b>（各自端口与一次性令牌）：工具集变化只影响自己那条连接，
 * 后端按记录名给工具加前缀，插件之间不可能撞名；插件停用就把这条服务关掉，
 * 不留指向死端口的记录。</p>
 *
 * <p>工具执行不在主进程：网关把调用交给 {@code dispatch}，由渲染层插件代码应答。
 * 协议、鉴权与会话表全部复用 {@code mcp/loopback-server.cjs}。</p>
 */
const {createLoopbackMcpServer} = require('./mcp/loopback-server.cjs');

/** 记录名前缀：后端据此生成工具前缀（`lx-plugin-desktop-pet` → `mcp_lx_plugin_desktop_pet_*`）。 */
const SERVER_NAME_PREFIX = 'lx-plugin-';

/** 归一工具定义：空名与重名在这里就拒绝，不要留到模型看到一个重复的工具目录。 */
function normalizeTools(tools) {
  if (!Array.isArray(tools)) throw new Error('工具定义必须是数组');
  const seen = new Set();
  return tools.map(tool => {
    const name = typeof tool?.name === 'string' ? tool.name.trim() : '';
    if (!name) throw new Error('工具名不能为空');
    if (seen.has(name)) throw new Error(`工具名重复：${name}`);
    seen.add(name);
    return {
      name,
      description: typeof tool.description === 'string' ? tool.description : '',
      inputSchema: tool.inputSchema && typeof tool.inputSchema === 'object'
        ? tool.inputSchema
        : {type: 'object'},
    };
  });
}

/**
 * @param dispatch 工具执行入口 `(pluginId, name, args) => Promise<unknown>`，由主进程注入渲染层往返
 */
function createPluginMcpGateway({dispatch}) {
  if (typeof dispatch !== 'function') throw new Error('dispatch 必须注入');

  /** pluginId → {server, holder}；holder.tools 是 tools/list 每次重读的当前工具表 */
  const entries = new Map();

  const serverName = pluginId => `${SERVER_NAME_PREFIX}${pluginId}`;
  const emptyStatus = {running: false, port: 0, url: '', token: ''};

  const sync = async (pluginId, tools) => {
    if (!pluginId || typeof pluginId !== 'string') throw new Error('插件标识不能为空');
    const definitions = normalizeTools(tools);
    if (definitions.length === 0) {
      await clear(pluginId);
      return emptyStatus;
    }
    let entry = entries.get(pluginId);
    if (!entry) {
      const holder = {tools: definitions};
      const server = createLoopbackMcpServer({
        serverName: serverName(pluginId),
        tools: () => holder.tools,
        invoke: (name, args) => dispatch(pluginId, name, args),
      });
      entry = {server, holder};
      entries.set(pluginId, entry);
    }
    entry.holder.tools = definitions;
    return entry.server.start();
  };

  const clear = async pluginId => {
    const entry = entries.get(pluginId);
    if (!entry) return;
    entries.delete(pluginId);
    await entry.server.stop();
  };

  const stopAll = async () => {
    await Promise.all([...entries.keys()].map(pluginId => clear(pluginId)));
  };

  const status = pluginId => entries.get(pluginId)?.server.getStatus() ?? emptyStatus;

  return {sync, clear, stopAll, status, serverName};
}

module.exports = {createPluginMcpGateway, PLUGIN_MCP_SERVER_PREFIX: SERVER_NAME_PREFIX};
