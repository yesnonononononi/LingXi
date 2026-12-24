/**
 * 渲染层的远程接入凭证缓存。
 *
 * <p>后端对包括回环在内的所有请求统一鉴权，因此每个请求都要带 Bearer。凭证由主进程用本机设备私钥换出
 * （见 `src-tauri/src/remote_identity.rs`），渲染层只能经 IPC 取用。</p>
 *
 * <p><b>寻址用的是「后端真实 origin」而不是请求基址</b>：开发态请求走 Vite 代理，请求基址是空串，
 * 而凭证按后端 origin 记账 —— 拿空串去查凭证必然查不到，表现就是全站 401。</p>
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
import {getApiBaseUrl, resolveApiUrl, resolveBackendOrigin} from './apiConfig';
import type {RemoteAuthRenewal} from './platform';
import {requestRemotePairing} from '../composables/useRemotePairing';

const token = shallowRef<string | null>(null);
let pending: Promise<string | null> | null = null;
/** 首次启动只尝试自举一次：失败后交给 401 分支，不在每个请求上反复发握手。 */
let bootstrapAttempted = false;

/**
 * 一次握手的失败原因：code 机器可读，message 是主进程给的说明。
 *
 * <p>跨 IPC 抛错会丢掉 code，失败原因因此随结果回传，「后端身份已变化」才不会被吞成笼统 401。</p>
 */
export interface AuthFailure {
  code: string;
  message: string;
}

const authFailure = shallowRef<AuthFailure | null>(null);

/** 已经拿到手的凭证（同步取值，供构造请求头时使用）；未就绪返回空串。 */
export function peekApiToken(): string {
  return token.value ?? '';
}

/** 最近一次握手失败的原因；尚未握手或刚成功时为 null。 */
export function peekAuthFailure(): AuthFailure | null {
  return authFailure.value;
}

/** 消费一次握手结果：成功就更新凭证并清掉失败态，失败就记下原因。 */
function absorbRenewal(renewal: RemoteAuthRenewal | null): string | null {
  if (renewal?.token) {
    token.value = renewal.token;
    authFailure.value = null;
    return renewal.token;
  }
  authFailure.value = renewal?.failure ?? null;
  token.value = null;
  return null;
}


/** 取凭证；非桌面端环境（纯浏览器调试）返回 null，由后端按匿名端点处理。 */
export function loadApiToken(): Promise<string | null> {
  if (token.value) {
    return Promise.resolve(token.value);
  }
  if (pending) {
    return pending;
  }
  const api = typeof window === 'undefined' ? undefined : window.desktopAPI;
  const readToken = api?.authToken;
  if (!readToken) {
    return Promise.resolve(null);
  }
  // 凭证按后端真实 origin 寻址：开发态请求走 Vite 代理，请求基址是空串。
  const baseUrl = resolveBackendOrigin();
  const renew = api?.renewRemoteToken;
  pending = (async () => {
    const value = await readToken(baseUrl).catch(() => null);
    if (value) {
      token.value = value;
      authFailure.value = null;
      return value;
    }
    // 首次启动没有凭证：本机后端可直接用状态目录里的接入码自举，
    // 远端后端会在此报 NOT_PAIRED，等待用户填写接入码。
    if (!bootstrapAttempted && renew) {
      bootstrapAttempted = true;
      return absorbRenewal(await renew(baseUrl).catch(() => null));
    }
    token.value = null;
    return null;
  })().finally(() => {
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
  if (response.status !== 401) {
    return response;
  }
  if (!(await refreshApiToken())) {
    // 自愈失败：与 axios 的 401 分支共用同一个「重新接入」弹窗
    requestRemotePairing(peekAuthFailure()?.code ?? null);
    return response;
  }
  // 上一张响应的连接已经没用，先收掉再重发，避免连接池里堆着半开的空响应。
  void response.body?.cancel();
  return fetch(input, {...init, headers: await withAuthHeaders(init.headers ?? {})});
}

/**
 * 面向指定后端 origin 的原生 fetch 鉴权通道（与 {@link authFetch} 共享 401 刷新重放语义）。
 *
 * <p><b>刻意不读写模块级 {@code token} / {@code authFailure} 缓存，也不触发 {@code requestRemotePairing}</b>：
 * 典型场景是当前会话连着远端隧道 A，却需要向本机后端发起控制请求（如按需开 SSH 隧道）。
 * 把本机凭证写进全局槽位会把远端 A 的业务请求与媒体地址全部打成 401。</p>
 */
export async function authFetchFor(
  origin: string,
  input: string,
  init: Omit<RequestInit, 'headers'> & { headers?: Record<string, string> } = {},
): Promise<Response> {
  const api = typeof window === 'undefined' ? undefined : window.desktopAPI;
  const resolveToken = async (forceRefresh: boolean): Promise<string | null> => {
    if (!api) return null;
    if (!forceRefresh && api.authToken) {
      const cached = await api.authToken(origin).catch(() => null);
      if (cached) return cached;
    }
    if (api.renewRemoteToken) {
      const renewed = await api.renewRemoteToken(origin).catch(() => null);
      return renewed?.token ?? null;
    }
    return null;
  };

  let bearer = await resolveToken(false);
  const send = (value: string | null) => fetch(input, {
    ...init,
    headers: value ? {...(init.headers ?? {}), Authorization: `Bearer ${value}`} : (init.headers ?? {}),
  });

  const response = await send(bearer);
  if (response.status !== 401) {
    return response;
  }
  const previous = bearer;
  bearer = await resolveToken(true);
  if (!bearer || bearer === previous) {
    return response;
  }
  void response.body?.cancel();
  return send(bearer);
}

/** 丢弃缓存；仅在后端换了凭证（密钥被重建）后由调用方显式触发。 */
export function resetApiToken(): void {
  token.value = null;
  authFailure.value = null;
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
  const api = typeof window === 'undefined' ? undefined : window.desktopAPI;
  const renew = api?.renewRemoteToken;
  if (renew) {
    // 握手失败（未接入、后端身份变化、后端不可达）不改变结果：调用方按既有的 401 分支处理。
    absorbRenewal(await renew(resolveBackendOrigin()).catch(() => null));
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
