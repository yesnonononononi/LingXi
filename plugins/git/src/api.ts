/**
 * Git 运行时接口封装与视图模型类型定义。
 *
 * <p>所有请求经宿主注入的 {@code ctx.api.request} 转发到本后端，
 * 插件不持有凭证、不直接发起 {@code fetch}、不接触 {@code window.desktopAPI}。</p>
 */

export interface PluginApiRequest {
  readonly method?: 'GET' | 'POST' | 'PUT' | 'DELETE';
  readonly path: string;
  readonly body?: unknown;
}

export interface PluginApiResult<T = unknown> {
  readonly ok: boolean;
  readonly status: number;
  readonly data?: T;
  readonly errMsg?: string;
}

export interface PluginBackendApi {
  request: <T = unknown>(req: PluginApiRequest) => Promise<PluginApiResult<T>>;
}

export type GitRuntimeStatus = 'NOT_INSTALLED' | 'DOWNLOADING' | 'INSTALLED' | 'FAILED';

/** 后端 {@code GitRuntimeVO} 对应的只读视图模型。 */
export interface GitRuntimeVO {
  readonly version: string | null;
  readonly platform: string;
  readonly status: GitRuntimeStatus;
  readonly percent: number;
  readonly downloadedBytes: number;
  readonly totalBytes: number;
  readonly diskBytes: number;
  readonly expectedSizeBytes: number | null;
  readonly downloadable: boolean;
  readonly unavailableReason: string | null;
  readonly error: string | null;
}

const RUNTIME_PATH = '/git/runtime';
const RUNTIME_DOWNLOAD_PATH = '/git/runtime/download';
const CONFIG_CURRENT_PATH = '/config/current';
const CONFIG_UPDATE_PATH = '/config/current/update';

/** 本插件消费的用户配置字段（对应后端 UserConfigVO.gitWorktreePath）。 */
export interface GitWorktreeSettings {
  readonly worktreePath: string | null;
}

function unavailableApiResult<T>(): PluginApiResult<T> {
  return {
    ok: false,
    status: 0,
    errMsg: '宿主未开放后端接口能力',
  };
}

/**
 * 统一请求入口：把缺失的接口桥、网络异常与失败回执归一成明确失败结果。
 *
 * @param api 宿主提供的后端接口桥
 * @param req 请求描述
 * @param fallbackError 后端未给出具体错误信息时的兜底文案
 */
async function requestJson<T>(
  api: PluginBackendApi | undefined,
  req: PluginApiRequest,
  fallbackError: string,
): Promise<PluginApiResult<T>> {
  if (!api) return unavailableApiResult<T>();
  try {
    const result = await api.request<T>(req);
    // 写接口（如 /config/current/update）成功时没有载荷，也按成功回执。
    if (result.ok) {
      return result;
    }
    return {
      ok: false,
      status: result.status,
      errMsg: result.errMsg || fallbackError,
    };
  } catch (error) {
    return {
      ok: false,
      status: 0,
      errMsg: error instanceof Error && error.message ? error.message : fallbackError,
    };
  }
}

/** 读取当前平台的 Git 运行时状态快照。 */
export function fetchGitRuntime(api: PluginBackendApi | undefined): Promise<PluginApiResult<GitRuntimeVO>> {
  return requestJson<GitRuntimeVO>(api, {method: 'GET', path: RUNTIME_PATH}, '读取 Git 运行时状态失败');
}

/** 启动当前平台的 Git 运行时下载（已安装或下载中为幂等操作）。 */
export function startGitRuntimeDownload(api: PluginBackendApi | undefined): Promise<PluginApiResult<GitRuntimeVO>> {
  return requestJson<GitRuntimeVO>(api, {method: 'POST', path: RUNTIME_DOWNLOAD_PATH}, '启动 Git 运行时下载失败');
}

/** 取消进行中的 Git 运行时下载。 */
export function cancelGitRuntimeDownload(api: PluginBackendApi | undefined): Promise<PluginApiResult<GitRuntimeVO>> {
  return requestJson<GitRuntimeVO>(api, {method: 'DELETE', path: RUNTIME_DOWNLOAD_PATH}, '取消 Git 运行时下载失败');
}

/** 卸载本机已安装的 Git 运行时。 */
export function uninstallGitRuntime(api: PluginBackendApi | undefined): Promise<PluginApiResult<GitRuntimeVO>> {
  return requestJson<GitRuntimeVO>(api, {method: 'DELETE', path: RUNTIME_PATH}, '卸载 Git 运行时失败');
}

/** 读取 Git 工作树根目录（生效值，未设置时后端已按默认目录归一）。 */
export async function fetchWorktreeSettings(
  api: PluginBackendApi | undefined,
): Promise<PluginApiResult<GitWorktreeSettings>> {
  const result = await requestJson<{gitWorktreePath?: string | null}>(
    api,
    {method: 'GET', path: CONFIG_CURRENT_PATH},
    '读取工作树目录失败',
  );
  if (!result.ok) {
    return {ok: false, status: result.status, errMsg: result.errMsg};
  }
  return {ok: true, status: result.status, data: {worktreePath: result.data?.gitWorktreePath ?? null}};
}

/** 保存 Git 工作树根目录；空串表示回到默认目录。 */
export function saveWorktreePath(
  api: PluginBackendApi | undefined,
  worktreePath: string,
): Promise<PluginApiResult<void>> {
  return requestJson<void>(
    api,
    {method: 'POST', path: CONFIG_UPDATE_PATH, body: {gitWorktreePath: worktreePath}},
    '保存工作树目录失败',
  );
}

/** 将字节数格式化为可读单位（B / KB / MB / GB）。 */
export function formatBytes(bytes: number | null | undefined): string {
  if (!bytes || bytes <= 0 || !Number.isFinite(bytes)) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  let value = bytes;
  let index = 0;
  while (value >= 1024 && index < units.length - 1) {
    value /= 1024;
    index += 1;
  }
  return `${value.toFixed(value >= 100 || index === 0 ? 0 : 1)} ${units[index]}`;
}
