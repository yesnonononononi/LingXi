import {isOk} from '../utils/api';
import {resolveApiUrl} from '../utils/apiConfig';
import {authFetch} from '../utils/apiToken';
import type {PluginApiRequest, PluginApiResult, PluginBackendApi} from './types';

/**
 * 受信插件的后端接口桥。
 *
 * <p>后端对包括回环在内的所有请求统一鉴权，凭证只下发到宿主内存槽位（见 `utils/apiToken`），
 * 插件拿不到也不该拿 —— 所以插件只能把「路径 + 方法 + 请求体」交给宿主，由宿主拼基址、
 * 注入 Bearer 并在 401 时换新凭证重放一次，最后只把解析后的响应体交回插件。</p>
 *
 * <p>只装配给受信（内置）插件：这个入口等于「以用户身份调用本后端」，不该对用户随手装的插件开放。</p>
 */
export function buildPluginBackendApi(): PluginBackendApi {
  return {
    async request<T = unknown>(request: PluginApiRequest): Promise<PluginApiResult<T>> {
      const path = request.path ?? '';
      if (!path.startsWith('/') || path.startsWith('//')) {
        throw new Error('接口路径必须以单个 / 开头：插件只能调用本后端的相对接口');
      }
      const method = (request.method ?? 'GET').toUpperCase();
      const headers: Record<string, string> = {};
      let body: string | undefined;
      if (request.body !== undefined) {
        headers['Content-Type'] = 'application/json';
        body = JSON.stringify(request.body);
      }
      let response: Response;
      try {
        response = await authFetch(resolveApiUrl(path), {method, headers, body});
      } catch (error) {
        return {ok: false, status: 0, errMsg: error instanceof Error ? error.message : String(error)};
      }
      const payload = await readJson(response);
      const result = payload as {code?: unknown; errMsg?: unknown; data?: T} | null;
      if (response.ok && isOk(typeof result?.code === 'number' ? result.code : null)) {
        return {ok: true, status: response.status, data: result?.data};
      }
      const errMsg = typeof result?.errMsg === 'string' && result.errMsg ? result.errMsg : '';
      return {
        ok: false,
        status: response.status,
        errMsg: errMsg || `后端接口调用失败（HTTP ${response.status}）`,
      };
    },
  };
}

/** 非 JSON 响应（网关错误页等）按空体处理，交由状态码兜底。 */
async function readJson(response: Response): Promise<unknown> {
  try {
    return await response.json();
  } catch {
    return null;
  }
}
