/**
 * 内置浏览器 / Design 画布 MCP 服务。
 *
 * <p>HTTP/JSON-RPC、鉴权、会话表与 content 组装由 {@code mcp/loopback-server.cjs} 统一承担，
 * 这里只提供工具表与分派：浏览器工具走 automation 门面，Design 工具走桥接器。
 * 工具清单来自 {@code mcp/registry.cjs}，不在这里另立一份。</p>
 */
const {BROWSER_TOOLS, DESIGN_TOOLS, findTool} = require('./mcp/registry.cjs');
const {createLoopbackMcpServer} = require('./mcp/loopback-server.cjs');

/** 对外暴露的工具定义：只要 name/description/inputSchema，执行函数不进协议。 */
const toDefinition = tool => ({name: tool.name, description: tool.description, inputSchema: tool.inputSchema});
const TOOL_DEFINITIONS = Object.freeze(BROWSER_TOOLS.map(toDefinition));
const DESIGN_TOOL_DEFINITIONS = Object.freeze(DESIGN_TOOLS.map(toDefinition));

/** 浏览器工具的 automation 方法名 → 工具声明里的 method 字段是唯一真源，这里只留 tabs 的多动作映射。 */
const TAB_ACTIONS = Object.freeze({list: 'listTabs', activate: 'activateTab', close: 'closeTab'});

/**
 * 建一个内置浏览器 MCP 服务实例。
 *
 * @param automation 由 project-page 组合根暴露的自动化门面（方法名与工具 method 对应）
 * @param designBridge Design 画布桥接器，未接线时为 null
 */
function createBrowserMcpServer({automation, designBridge = null}) {
  if (!automation) throw new Error('automation 依赖不能为空');

  const activeTools = Object.freeze(designBridge ? [...BROWSER_TOOLS, ...DESIGN_TOOLS] : BROWSER_TOOLS);

  /** 按工具名分派：tabs 的多个动作共用一个工具声明，method 缺省指向 listTabs。 */
  const invokeTool = (tool, args) => {
    if (tool.name === 'browser_tabs') {
      const action = String(args.action || 'list').toLowerCase();
      const method = TAB_ACTIONS[action] || 'listTabs';
      return method === 'listTabs'
        ? automation.listTabs({sessionId: args.sessionId})
        : automation[method](args);
    }
    if (tool.method) return automation[tool.method](args);
    return tool.run({designBridge}, args);
  };

  return createLoopbackMcpServer({
    serverName: 'lingxi-browser-mcp',
    serverVersion: '2.0.0',
    tools: () => activeTools,
    invoke: (name, args) => invokeTool(findTool(name), args),
  });
}

module.exports = {createBrowserMcpServer, TOOL_DEFINITIONS, DESIGN_TOOL_DEFINITIONS};
