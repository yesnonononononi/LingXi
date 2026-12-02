/**
 * 宿主自建 MCP 服务记录的通用读写。
 *
 * <p>内置浏览器与插件 MCP 网关都是「宿主在本机起一条回环 MCP 服务，再把地址与令牌写进后端记录」，
 * 差别只有记录名与描述。这里收口这条链路：谁再起第三条服务，不必抄一遍字段、回读与错误文案。</p>
 */
import {McpAPI} from './mcp';
import type {McpRequest, McpVO} from '../types/chat';
import {isOk} from '../utils/api';

/** 宿主自建记录的归属标记，与后端 {@code Mcp.SOURCE_HOST} 对齐：后端据此注入会话上下文。 */
export const HOST_MCP_SOURCE = 'HOST';

/** 宿主自建服务的端点信息：名字决定模型看到的工具前缀，令牌每次启动都会换。 */
export interface HostMcpEndpoint {
  readonly name: string;
  readonly description: string;
  readonly url: string;
  readonly token: string;
}

/**
 * 宿主自建服务的记录形态。
 *
 * <p>固定 streamable-http、关闭自动健康检查、钉协议版本：本地服务端口随进程变，
 * 健康检查只会制造无意义的失败日志；协议版本钉住可以省掉一次探测往返。</p>
 */
export function buildHostMcpRequest(endpoint: HostMcpEndpoint, existing?: McpVO): McpRequest {
  const payload: McpRequest = {
    name: endpoint.name,
    transport: 'streamable-http',
    url: endpoint.url,
    headers: {Authorization: `Bearer ${endpoint.token}`},
    description: endpoint.description,
    status: 1,
    protocolVersion: '2025-11-25',
    autoHealthCheck: false,
    source: HOST_MCP_SOURCE,
  };
  if (existing?.id !== undefined) {
    payload.id = existing.id;
  }
  return payload;
}

/** 回读服务端权威记录：令牌存储与脱敏口径以服务端为准，不用前端拼的视图对象。 */
async function readBack(id: number | string, name: string): Promise<McpVO> {
  const res = await McpAPI.findById(id);
  if (!isOk(res.code) || !res.data) {
    throw new Error(res.errMsg || `同步后读取 ${name} 配置失败`);
  }
  return res.data;
}

/** 按服务名从列表里找记录；找不到返回 undefined。 */
export function findHostMcpRecord(list: McpVO[], name: string): McpVO | undefined {
  return list.find(item => item.name === name);
}

/**
 * 启用路径：没有记录就新增，有就更新。
 *
 * <p>新增后要回读一次才能拿到 id（保存接口不返回主键），这次列表查询只在首次启用时发生。</p>
 */
export async function upsertHostMcpRecord(endpoint: HostMcpEndpoint, existing?: McpVO): Promise<McpVO> {
  const payload = buildHostMcpRequest(endpoint, existing);
  if (existing) {
    const updated = await McpAPI.update(payload);
    if (!isOk(updated.code)) throw new Error(updated.errMsg || `同步 ${endpoint.name} 配置失败`);
    return readBack(existing.id, endpoint.name);
  }
  const added = await McpAPI.add(payload);
  if (!isOk(added.code)) throw new Error(added.errMsg || `注册 ${endpoint.name} 失败`);
  const list = await McpAPI.list(1, 200);
  if (!isOk(list.code)) throw new Error(list.errMsg || '读取 MCP 服务列表失败');
  const created = findHostMcpRecord(list.data?.records ?? [], endpoint.name);
  if (!created) throw new Error(`新增 ${endpoint.name} 后未在服务列表中找到该记录`);
  return created;
}

/** 启动/重连路径：记录必须已存在，只刷新地址与令牌（新端口不写进去，后端只会连到死端口）。 */
export async function refreshHostMcpRecord(endpoint: HostMcpEndpoint, existing: McpVO): Promise<McpVO> {
  const updated = await McpAPI.update(buildHostMcpRequest(endpoint, existing));
  if (!isOk(updated.code)) throw new Error(updated.errMsg || `同步 ${endpoint.name} 配置失败`);
  return readBack(existing.id, endpoint.name);
}

/** 删除记录；不存在时静默成功（停用流程可能重复执行）。 */
export async function removeHostMcpRecord(existing?: McpVO): Promise<void> {
  if (!existing) return;
  const res = await McpAPI.delById(existing.id);
  if (!isOk(res.code)) throw new Error(res.errMsg || `移除 ${existing.name} 失败`);
}
