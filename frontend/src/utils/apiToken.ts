/**
 * 渲染层的远程接入凭证缓存。
 *
 * <p>后端对包括回环在内的所有请求统一鉴权，因此每个请求都要带 Bearer。凭证由主进程从后端落盘的
 * `~/.lingxi/remote/desktop-token` 读出来（见 `electron/main.cjs` 的 `remote:auth-token`）。</p>
 *
 * <p>只缓存**成功读到**的结果：读失败不写缓存，否则后端晚于前端就绪时会被永久钉在「没有凭证」状态，
 * 只能重启应用才能恢复。</p>
 *
 * <p>凭证按当前后端地址取：桌面端可能同时记着多台后端（本机与云端沙箱），每台的凭证互不通用。</p>
 *
 * <p>缓存放在响应式容器里而不是普通变量：媒体地址（{@code <img src>}）只能把凭证写进查询串，
 * 凭证一旦换掉，已经渲染的图必须跟着换地址重取 —— 否则换密钥后整屏图裂，要刷新页面才恢复。</p>
 */

import {shallowRef} from 'vue';
import {getApiBaseUrl, resolveApiUrl} from './apiConfig';

const token = shallowRef<string | null>(null);
let pending: Promise<string | null> | null = null;
/** 首次启动只尝试自举一次：失败后交给 401 分支，不在每个请求上反复发握手。 */
let bootstrapAttempted = false;

/** 已经拿到手的凭证（同步取值，供构造请求头时使用）；未就绪返回空串。 */
export function peekApiToken(): string {
  return token.value ?? '';
}

/** 取凭证；非 Electron 环境（纯浏览器调试）返回 null，由后端按匿名端点处理。 */
export function loadApiToken(): Promise<string | null> {
  if (token.value) {
    return Promise.resolve(token.value);
  }
  if (pending) {
    return pending;
  }
  const api = typeof window === 'undefined' ? undefined : window.electronAPI;
  if (!api?.authToken) {
    return Promise.resolve(null);
  }
  pending = Promise.resolve(api.authToken(getApiBaseUrl()))
    .then(async (value) => {
      if (value) {
        token.value = value;
        return token.value;
      }
      // 首次启动没有凭证：本机后端可直接用状态目录里的接入码自举，
      // 远端后端会在此抛错（尚未接入），等待用户填写接入码。
      if (!bootstrapAttempted && api.renewRemoteToken) {
        bootstrapAttempted = true;
        token.value = (await api.renewRemoteToken(getApiBaseUrl()).catch(() => null)) ?? null;
        return token.value;
      }
      token.value = null;
      return null;
    })
    .catch(() => null)
    .finally(() => {
      pending = null;
    });
  return pending;
}

/** 为原生 fetch 拼请求头：先确保凭证已取到，再加 Authorization。 */
export async function withAuthHeaders(headers: Record<string, string> = {}): Promise<Record<string, string>> {
  const value = await loadApiToken();
  return value ? {...headers, Authorization: `Bearer ${value}`} : headers;
}

/**
 * 原生 fetch 的鉴权通道：同一套请求头，401 时换新凭证重放一次。
 *
 * <p>为什么必须与 axios 各有一条通道却共用判据：{@code fetch} 拿不到 axios 拦截器，
 * 但两类请求面对的是同一台后端、同一个凭证。是否值得重放完全由 {@link refreshApiToken}
 * 决定，本函数只管重发。</p>
 *
 * @param input 请求地址
 * @param init  请求初始化（覆盖 headers 之外还可传 signal / body 等）
 * @returns 可用的响应：重放到 401 时不再重试，由调用方按既有分支处理
 */
export async function authFetch(input: string, init: Omit<RequestInit, 'headers'> & { headers?: Record<string, string> } = {}): Promise<Response> {
  const response = await fetch(input, {...init, headers: await withAuthHeaders(init.headers ?? {})});
  if (response.status !== 401 || !(await refreshApiToken())) {
    return response;
  }
  // 上一张响应的连接已经没用，先收掉再重发，避免连接池里堆着半开的空响应。
  void response.body?.cancel();
  return fetch(input, {...init, headers: await withAuthHeaders(init.headers ?? {})});
}

/** 丢弃缓存；仅在后端换了凭证（密钥被重建）后由调用方显式触发。 */
export function resetApiToken(): void {
  token.value = null;
}

/**
 * 401 之后的凭证换新。
 *
 * <p>凭证有短期有效期，过期后必须重新握手：主进程核对后端指纹、领一次性挑战串、用设备私钥签名，
 * 换回一张新凭证。凭证没变说明这台后端本来就没接入过（或者设备已在后端被撤销），
 * 此时重放只会再收一张 401。</p>
 *
 * <p>本函数是 axios 与原生 fetch 两条通道共用的唯一判据：<b>要不要重放由它说了算</b>，
 * 通道各自只负责「拿新头重发一次」，不另立条件。</p>
 *
 * @returns 已拿到与旧值不同的新凭证时为 true，值得重放
 */
export async function refreshApiToken(): Promise<boolean> {
  const previous = token.value;
  resetApiToken();
  const api = typeof window === 'undefined' ? undefined : window.electronAPI;
  if (api?.renewRemoteToken) {
    // 握手失败（未接入、后端身份变化、后端不可达）不改变结果：调用方按既有的 401 分支处理。
    await api.renewRemoteToken(getApiBaseUrl()).catch(() => null);
  }
  const fresh = await loadApiToken();
  return Boolean(fresh) && fresh !== previous;
}

/** 地址里已有的凭证参数：数据层拼过一次后渲染层再拼，必须替换而不是叠加第二个。 */
const ACCESS_TOKEN_PARAM = /([?&])access_token=[^&]*/;

/**
 * 媒体地址：拼好基址与凭证的完整 URL，专供 {@code <img src>} 使用。
 *
 * <p>{@code <img>} 无法自定义请求头，而后端对媒体接口同样要求鉴权，查询参数是浏览器语义下
 * 唯一的传递方式。这类地址一旦由各组件手写「拼基址 + 拼凭证」，漏一处就是一片裂图，
 * 因此只在 service 层产出，组件只负责渲染。</p>
 *
 * <p>只有指向本后端的地址才处理：{@code data:} 内联图、{@code blob:} 本地预览与外部图床
 * 都不是本后端接口，附加参数既无意义，拼基址还会直接毁掉地址。</p>
 *
 * <p>返回值随凭证变化重新计算：模板里直接调用即可在凭证换新后自动取图。</p>
 *
 * @param path 相对路径或完整地址
 * @returns 可直接交给 {@code <img src>} 的地址；入参为空时返回空串
 */
export function mediaUrl(path: string): string {
  if (!path) {
    return '';
  }
  const base = getApiBaseUrl();
  // 判据只看入参形态，不看拼好的结果：resolveApiUrl 会把任何字符串都当成相对路径拼基址。
  const backendOwned = path.startsWith('/') || (Boolean(base) && path.startsWith(`${base}/`));
  if (!backendOwned) {
    return path;
  }
  const url = resolveApiUrl(path);
  const value = token.value;
  if (!value) {
    return url;
  }
  const encoded = encodeURIComponent(value);
  if (ACCESS_TOKEN_PARAM.test(url)) {
    return url.replace(ACCESS_TOKEN_PARAM, `$1access_token=${encoded}`);
  }
  return `${url}${url.includes('?') ? '&' : '?'}access_token=${encoded}`;
}
