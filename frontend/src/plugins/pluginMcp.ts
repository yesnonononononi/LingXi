/**
 * 插件 MCP 工具通道实现。
 *
 * <p>渲染层三件事：收集插件声明的工具、把工具表同步给主进程网关、把网关下发的调用转给插件 handler。
 * 后端记录（地址 + 令牌）也在这里落库，插件本身不接触端口、令牌与协议。</p>
 */
import type {ElectronPluginMcpAPI} from '../utils/platform';
import {isElectron} from '../utils/platform';
import {McpAPI} from '../services/mcp';
import {findHostMcpRecord, removeHostMcpRecord, upsertHostMcpRecord} from '../services/hostMcp';
import {isOk} from '../utils/api';
import type {Disposable, PluginMcpTool, ScopedMcpApi} from './types';

/** 记录名前缀：与主进程网关的 serverName 保持一致，后端据此生成 `mcp_lx_plugin_*` 前缀。 */
const SERVER_NAME_PREFIX = 'lx-plugin-';
/** 一个插件的工具太多会把提示词里的工具目录撑爆，这里只做提示，不拦。 */
const RECORD_PAGE_SIZE = 200;

/** pluginId → (工具名 → 定义)；回答调用时按它查 handler。 */
const registries = new Map<string, Map<string, PluginMcpTool>>();
let bridgeInstalled = false;

function channel(): ElectronPluginMcpAPI | undefined {
  if (!isElectron()) return undefined;
  return window.electronAPI?.pluginMcp;
}

const serverNameOf = (pluginId: string): string => `${SERVER_NAME_PREFIX}${pluginId}`;

/** 回答一次工具调用；插件已停用或工具已撤销时明确失败，让模型知道是工具没了而不是执行出错。 */
async function respondToolCall(
  api: ElectronPluginMcpAPI,
  payload: {requestId: string; pluginId: string; name: string; args: Record<string, unknown>},
): Promise<void> {
  const tool = registries.get(payload.pluginId)?.get(payload.name);
  if (!tool) {
    api.respond({requestId: payload.requestId, ok: false, error: `插件工具不可用：${payload.name}`});
    return;
  }
  try {
    const result = await tool.handler(payload.args ?? {});
    api.respond({requestId: payload.requestId, ok: true, result: result ?? null});
  } catch (error) {
    api.respond({
      requestId: payload.requestId,
      ok: false,
      error: error instanceof Error ? error.message : String(error),
    });
  }
}

/** 订阅主进程下发的调用；只在第一次发布工具时装一次。 */
function ensureBridge(api: ElectronPluginMcpAPI): void {
  if (bridgeInstalled) return;
  bridgeInstalled = true;
  api.onRequest(payload => {
    void respondToolCall(api, payload);
  });
}

/** 按名字取后端记录；列表是唯一入口（记录是用名字来找的）。 */
async function findRecord(name: string) {
  const list = await McpAPI.list(1, RECORD_PAGE_SIZE);
  if (!isOk(list.code)) throw new Error(list.errMsg || '读取 MCP 服务列表失败');
  return findHostMcpRecord(list.data?.records ?? [], name);
}

/**
 * 把插件当前工具表同步到网关与后端记录。
 *
 * <p>顺序是先起服务再写记录：拿不到地址就没必要动库；工具摘空则反过来先删记录再关服务，
 * 避免留下指向已关闭端口的记录。</p>
 */
async function syncTools(pluginId: string, api: ElectronPluginMcpAPI): Promise<void> {
  const tools = [...(registries.get(pluginId)?.values() ?? [])];
  const name = serverNameOf(pluginId);

  if (tools.length === 0) {
    await removeHostMcpRecord(await findRecord(name));
    // 记录删完再关服务：网关关掉后地址就失效了，顺序反了会让后端一直连死端口
    const cleared = await api.clear(pluginId);
    if (!cleared.ok) throw new Error(cleared.error || '关闭插件 MCP 服务失败');
    return;
  }

  const started = await api.sync(pluginId, tools.map(({name: toolName, description, inputSchema}) => ({
    name: toolName,
    description,
    inputSchema,
  })));
  if (!started.ok || !started.data?.url || !started.data.token) {
    throw new Error(started.ok ? '插件 MCP 服务启动返回空地址' : started.error);
  }

  const existing = await findRecord(name);
  const record = await upsertHostMcpRecord({
    name,
    description: `插件 ${pluginId} 向 Agent 提供的工具`,
    url: started.data.url,
    token: started.data.token,
  }, existing);
  // 端口与令牌每次都变：连一次让后端用新地址重建连接，否则工具目录永远停在旧端口上
  await McpAPI.reconnect(record).catch(() => undefined);
}

/** 同步失败只记日志：插件激活过程不该因为后端没起来就整体失败（工具只是暂时不可用）。 */
function scheduleSync(pluginId: string, api: ElectronPluginMcpAPI): void {
  void syncTools(pluginId, api).catch(error => {
    console.error(`[pluginMcp] 插件 ${pluginId} 工具同步失败`, error);
  });
}

/**
 * 建插件 MCP 通道。
 *
 * @param track 宿主的 dispose 跟踪器：插件停用时逐个撤销已发布工具
 */
export function buildPluginMcpApi(
  pluginId: string,
  track: (fn: Disposable) => Disposable,
): ScopedMcpApi {
  const api = channel();
  if (!api) throw new Error('插件 MCP 通道只在桌面端可用');
  ensureBridge(api);

  return {
    publish(tool: PluginMcpTool) {
      if (!tool || typeof tool.name !== 'string' || !tool.name.trim()) {
        throw new Error('插件工具必须有名字');
      }
      if (typeof tool.handler !== 'function') {
        throw new Error(`插件工具 ${tool.name} 缺少 handler`);
      }
      let registry = registries.get(pluginId);
      if (!registry) {
        registry = new Map();
        registries.set(pluginId, registry);
      }
      if (registry.has(tool.name)) {
        throw new Error(`插件 ${pluginId} 重复发布工具：${tool.name}`);
      }
      registry.set(tool.name, tool);
      scheduleSync(pluginId, api);

      return track(() => {
        const current = registries.get(pluginId);
        if (!current) return;
        current.delete(tool.name);
        if (current.size === 0) registries.delete(pluginId);
        scheduleSync(pluginId, api);
      });
    },
  };
}
