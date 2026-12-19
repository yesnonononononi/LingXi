/**
 * 插件 MCP 工具通道实现。
 *
 * <p>渲染层三件事：收集插件声明的工具、把工具表同步给主进程网关、把网关下发的调用转给插件 handler。
 * 后端记录（地址 + 令牌）也在这里落库，插件本身不接触端口、令牌与协议。</p>
 *
 * <p>同一插件的同步任务按 key 串行并合并：插件常在 `activate()` 里连续 publish 多个工具，
 * 宿主停用时也是同步遍历 dispose，逐次并发同步会出现「并发新增撞名」「旧快照覆盖新快照」
 * 「停用时的删除被更早的写入复活」——详见 {@code serialTaskQueue}。</p>
 */
import type {ElectronPluginMcpAPI} from '../utils/platform';
import {isElectron} from '../utils/platform';
import {McpAPI} from '../services/mcp';
import {findHostMcpRecord, removeHostMcpRecord, upsertHostMcpRecord} from '../services/hostMcp';
import {isOk} from '../utils/api';
import type {Disposable, PluginMcpTool, ScopedMcpApi} from './types';
import {createSerialTaskQueue} from './serialTaskQueue';

/** 记录是按名字找的，列表必须拉全；单个插件声明的工具不会撑爆这个规模。 */
const RECORD_PAGE_SIZE = 200;
/** 首次同步就失败通常是后端还没起来（开发态 IDE 单独启停）：按退避再试两次，仍失败就等下次 publish。 */
const SYNC_RETRY_DELAYS_MS = [0, 1_500, 3_000];

/** pluginId → (工具名 → 定义)；回答调用时按它查 handler。 */
const registries = new Map<string, Map<string, PluginMcpTool>>();
let bridgeUnlisten: Disposable | undefined;

const queue = createSerialTaskQueue(error => {
  console.error('[pluginMcp] 插件工具同步失败', error);
});

const sleep = (ms: number): Promise<void> => new Promise(resolve => setTimeout(resolve, ms));

function channel(): ElectronPluginMcpAPI | undefined {
  if (!isElectron()) return undefined;
  return window.electronAPI?.pluginMcp;
}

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

/** 订阅主进程下发的调用；有活跃工具时挂载，全部卸载后释放。 */
function ensureBridge(api: ElectronPluginMcpAPI): void {
  if (bridgeUnlisten) return;
  bridgeUnlisten = api.onRequest(payload => {
    void respondToolCall(api, payload);
  });
}

function releaseBridgeWhenIdle(): void {
  if (registries.size > 0 || !bridgeUnlisten) return;
  bridgeUnlisten();
  bridgeUnlisten = undefined;
}

/** 按名字取后端记录；名字由主进程统一给（超长插件 id 会被压缩成稳定短名）。 */
async function findRecord(name: string) {
  const list = await McpAPI.list(1, RECORD_PAGE_SIZE);
  if (!isOk(list.code)) throw new Error(list.errMsg || '读取 MCP 服务列表失败');
  return findHostMcpRecord(list.data?.records ?? [], name);
}

/**
 * 把插件当前工具表同步到网关与后端记录。
 *
 * <p>空工具表也走同一条 sync：主进程据此关闭服务并回报记录名，这里再删记录。
 * 两个入口维护同一份状态只会多出一处「谁先谁后」的坑。</p>
 */
async function syncTools(pluginId: string, api: ElectronPluginMcpAPI): Promise<void> {
  const tools = [...(registries.get(pluginId)?.values() ?? [])];
  const synced = await api.sync(pluginId, tools.map(({name, description, inputSchema}) => ({
    name,
    description,
    inputSchema,
  })));
  if (!synced.ok || !synced.data) {
    throw new Error(synced.ok ? '插件 MCP 服务同步返回空结果' : synced.error);
  }

  const name = synced.data.serverName;
  if (tools.length === 0) {
    await removeHostMcpRecord(await findRecord(name));
    return;
  }
  if (!synced.data.url || !synced.data.token) throw new Error('插件 MCP 服务启动返回空地址');

  const existing = await findRecord(name);
  const record = await upsertHostMcpRecord({
    name,
    description: `插件 ${pluginId} 向 Agent 提供的工具`,
    url: synced.data.url,
    token: synced.data.token,
  }, existing);
  // 端口与令牌每次都变：连一次让后端用新地址重建连接，否则工具目录永远停在旧端口上
  await McpAPI.reconnect(record).catch(() => undefined);
}

/** 退避重试：后端未就绪是常态（开发态尤其），但别无限重试——失败就等下一次发布或页面重载。 */
async function syncToolsWithRetry(pluginId: string, api: ElectronPluginMcpAPI): Promise<void> {
  for (let attempt = 0; attempt < SYNC_RETRY_DELAYS_MS.length; attempt += 1) {
    const delay = SYNC_RETRY_DELAYS_MS[attempt] ?? 0;
    if (delay > 0) await sleep(delay);
    try {
      await syncTools(pluginId, api);
      return;
    } catch (error) {
      if (attempt === SYNC_RETRY_DELAYS_MS.length - 1) throw error;
    }
  }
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

  const scheduleSync = (): void => {
    queue.schedule(pluginId, () => syncToolsWithRetry(pluginId, api));
  };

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
      scheduleSync();

      return track(() => {
        const current = registries.get(pluginId);
        if (!current) return;
        current.delete(tool.name);
        if (current.size === 0) {
          registries.delete(pluginId);
          releaseBridgeWhenIdle();
        }
        scheduleSync();
      });
    },
  };
}
