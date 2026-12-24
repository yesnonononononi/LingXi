import type {AxiosError, InternalAxiosRequestConfig} from 'axios';
import axios from 'axios';
import {isOk} from '../utils/api';
import {getApiBaseUrl} from '../utils/apiConfig';
import {loadApiToken, peekAuthFailure, refreshApiToken} from '../utils/apiToken';
import {requestRemotePairing} from '../composables/useRemotePairing';
import {t} from '../i18n';

/**
 * 可区分的 API 错误类型。
 *
 * 契约来源：docs/frontend-backend-contract.md §7。
 * - `forbidden`：HTTP 403 —— 越权 **或** 资源不存在（后端两者 code 同为 403，无法区分，不臆造细分）
 * - `unauthorized`：HTTP 401 —— 请求没有携带有效凭证（本机 token 未就绪或已被撤销）
 * - `notFound` ：HTTP 404 —— 端点不存在（已下线接口）
 * - `server`   ：HTTP 5xx —— 服务端故障
 * - `business` ：HTTP 200 + `Result.code` 非成功 —— 普通业务错误（后端无结构化业务码）
 * - `network`  ：无 HTTP 响应（连接失败 / 服务不可达）
 * - `timeout`  ：请求在预算内没有响应（axios `ECONNABORTED` / `ETIMEDOUT`）
 * - `unknown`  ：其余未分类的 HTTP 状态
 *
 * <p><b>为什么把 `timeout` 单列</b>：超时与服务不可达对用户是两件事。前者服务端**大概率还在干活**
 * （整树删除、整库清空这类成本随数据规模增长的写操作尤其如此），把它糊成「网络连接失败」
 * 会让用户以为什么都没发生，于是反复点。分类分开后文案才能说清事实。</p>
 *
 * 本地单实例部署：回环与局域网走同一套 Bearer 鉴权（见后端 `RemoteAuthFilter`），
 * 401 表示「这台设备没有有效凭证」，处置是重新配对或确认后端已启动，与 403 的「越权」分开呈现。
 */
export type ApiErrorKind = 'unauthorized' | 'forbidden' | 'notFound' | 'server' | 'business' | 'network' | 'timeout' | 'unknown';

export class ApiError extends Error {
  readonly kind: ApiErrorKind;
  readonly status?: number;
  readonly code?: number;
  /** 后端 `errMsg`：面向用户的错误文案，直接渲染；无 errMsg 的响应才回落分类文案。 */
  readonly rawMessage?: string;

  constructor(
    kind: ApiErrorKind,
    message: string,
    options: { status?: number; code?: number; rawMessage?: string } = {}
  ) {
    super(message);
    this.name = 'ApiError';
    this.kind = kind;
    this.status = options.status;
    this.code = options.code;
    this.rawMessage = options.rawMessage;
  }
}

/** 按真实 HTTP 状态码分类（不臆造后端未定义的细分）。 */
export function classifyHttpStatus(status?: number): ApiErrorKind {
  if (status === undefined) return 'network';
  if (status === 401) return 'unauthorized';
  if (status === 403) return 'forbidden';
  if (status === 404) return 'notFound';
  if (status >= 500) return 'server';
  return 'unknown';
}

/**
 * 按 `Result.code` 分类业务错误：仅当 code 非成功时返回 `business` 错误，否则返回 null。
 * 后端业务异常走 HTTP 200 + `Result.error(msg)`，错误文案在 `errMsg`（默认 code、无结构化业务码）。
 */
export function classifyResult(
  res: { code?: number | string | null; errMsg?: string } | null | undefined
): ApiError | null {
  if (!res || isOk(res.code)) return null;
  return new ApiError('business', describeKind('business'), {
    code: typeof res.code === 'number' ? res.code : undefined,
    // errMsg 即面向用户的文案，原样回传。
    rawMessage: res.errMsg?.trim() || undefined,
  });
}

/**
 * 按 HTTP 状态分类产出**面向用户的**兑底文案。
 *
 * <p>仅在响应没有 `errMsg` 时使用（框架默认错误体、网关 HTML、网络中断）。
 * 后端自己返回的 errMsg 一律优先原样渲染，不经过这里。</p>
 */
export function describeKind(kind: ApiErrorKind): string {
  switch (kind) {
    case 'unauthorized':
      return t('error.unauthorized');
    case 'forbidden':
      return t('error.noPermission');
    case 'notFound':
      return t('error.apiNotExist');
    case 'server':
      return t('error.serverBusy');
    case 'network':
      return t('error.networkFailed');
    case 'timeout':
      return t('error.requestTimeout');
    case 'business':
      return t('error.defaultUserFacing');
    default:
      return t('error.requestFailed');
  }
}

/**
 * 握手失败的具体原因文案。
 *
 * <p>主进程给出机器可读的 code，「后端身份已变化」与「尚未接入」的处置完全不同，
 * 不能糊成一句「设备未授权」：前者要先去删后端记录，后者要去填接入码。</p>
 */
export function describeAuthFailure(failure: {code: string; message?: string} | null): string | null {
  switch (failure?.code) {
    case 'IDENTITY_CHANGED':
      return t('error.backendIdentityChanged');
    case 'NOT_PAIRED':
      return t('error.backendNotPaired');
    case 'BACKEND_UNREACHABLE':
      return t('error.backendUnreachable');
    case 'BACKEND_ERROR':
      return failure.message?.trim() || t('error.serverBusy');
    default:
      return null;
  }
}

/**
 * 取「可以给用户看的失败文案」。
 *
 * <p><b>契约：`Result.errMsg` 就是面向用户的错误文案。</b>后端由全局 `ClientException` / `ModelException`
 * handler 按 `e.getMessage()` 赋值，所以前端一律原样渲染，不按语言、长度或格式做二次猜测：
 * 猜「含中文才展示」既会吞掉英文业务文案（`Model not found`），也会放过带 id 的中文内部细节，
 * 判据完全取决于文案措辞，改一句文案就静默改变行为。</p>
 *
 * <p>没有 `errMsg` 的响应（Spring 默认错误体、网关 HTML、网络中断）没有可展示文案，
 * 按 HTTP 状态分类兜底。</p>
 *
 * @param error 任意失败对象（通常是 {@link ApiError}）
 * @param fallback 没有可用文案时的兜底（调用方自己的场景文案）
 * @returns 面向用户的提示文案
 */
export function resolveUserFacingMessage(error: unknown, fallback: string): string {
  if (error instanceof ApiError) {
    return error.rawMessage?.trim() || describeKind(error.kind);
  }
  return fallback;
}

/** axios 在「预算内没有响应」时抛出的错误码（`timeout` 与 `transitional.clarifyTimeoutError` 两种形态）。 */
const TIMEOUT_ERROR_CODES = new Set(['ECONNABORTED', 'ETIMEDOUT']);

/** 是否属于「请求超时」而非「连不上」。axios 两种成因都无 `response`，只能靠错误码区分。 */
function isTimeoutError(error: unknown): boolean {
  const axiosError = error as AxiosError | undefined;
  if (axiosError?.code) return TIMEOUT_ERROR_CODES.has(axiosError.code);
  return error instanceof Error && /timeout/i.test(error.message);
}

/** 把 axios 抛出的错误归一为带分类的 ApiError。 */
export function toApiError(error: unknown): ApiError {
  const axiosError = error as AxiosError<{ errMsg?: string }> | undefined;
  const response = axiosError?.response;
  if (!response) {
    if (isTimeoutError(error)) {
      return new ApiError('timeout', describeKind('timeout'));
    }
    const message = error instanceof Error && error.message ? error.message : t('error.networkFailed');
    return new ApiError('network', message);
  }
  const kind = classifyHttpStatus(response.status);
  const errMsg = response.data?.errMsg;
  return new ApiError(kind, describeKind(kind), {
    status: response.status,
    // errMsg 即面向用户的文案；框架默认错误体没有该字段，由分类文案兑底。
    rawMessage: errMsg && errMsg.trim() ? errMsg.trim() : undefined,
  });
}

/**
 * 异步归一 axios 错误：`responseType: 'blob'` 端点返回非 2xx JSON 时，
 * axios 也会把响应体包成 Blob，需要先读出其中的 `errMsg` 再交回统一分类。
 */
async function toApiErrorAsync(error: unknown): Promise<ApiError> {
  const axiosError = error as AxiosError<unknown> | undefined;
  const response = axiosError?.response;
  if (response?.data instanceof Blob && response.data.type.includes('application/json')) {
    try {
      const parsed = JSON.parse(await response.data.text()) as { errMsg?: string };
      const errMsg = parsed.errMsg?.trim();
      if (errMsg) {
        const kind = classifyHttpStatus(response.status);
        return new ApiError(kind, describeKind(kind), {
          status: response.status,
          rawMessage: errMsg,
        });
      }
    } catch {
      // JSON 解不开则回退同步分类文案
    }
  }
  return toApiError(error);
}

/**
 * 交互式请求的默认预算（毫秒）。
 *
 * <p><b>这不是「所有请求」的预算</b>，而是「点一下就该有反应」的请求的预算：列表、详情、
 * 单行写操作。这里之所以要写明，是因为历史上一刀切的 10s 曾把整树删除 / 整库清空
 * （成本随数据规模线性增长）打成「删除失败，请重试」，而服务端其实已经删完了。</p>
 *
 * <p>成本会随数据规模增长的写操作，<b>必须</b>在 service 层按操作显式声明自己的预算
 * （例如 `session.ts` 的整树删除与整库清空、`agent.ts` 的上下文压缩、`mcp.ts` 的连接探测），
 * 并在注释里说明量级依据。判断标准：耗时是否取决于库里现有多少数据，而不是取决于用户这一次
 * 点了什么。</p>
 */
export const DEFAULT_REQUEST_TIMEOUT_MS = 10_000;

// 创建 axios 实例
// 本地单实例（HC-1）：支持动态服务地址寻址（桌面端直连、Web走配置或代理）。
// 不设默认 Content-Type：由 axios 按请求体类型自行判定。
// 若在此写死 application/json，axios 会把 FormData 拍平成 JSON 字符串（见其 transformRequest），
// 导致 chat 端点的 multipart 请求变成 application/json，命中后端的 consumes 断言失败。
// 同理，也不得手动指定 multipart/form-data：boundary 由浏览器生成，写死会丢 boundary。
const http = axios.create({
  baseURL: getApiBaseUrl(),
  timeout: DEFAULT_REQUEST_TIMEOUT_MS,
});

// 请求拦截器：保证每次请求动态匹配当前最新配置的 baseURL，并带上远程接入凭证。
// 凭证读取失败时不加头：让请求照常发出，由后端统一返回 401 —— 这比在客户端静默拦截更容易定位。
http.interceptors.request.use(async (config) => {
  config.baseURL = getApiBaseUrl();
  const token = await loadApiToken();
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`);
  }
  return config;
});

/** 已经被 401 自愈重放过一次的请求标记：凭证确实无效时不能无限重放。 */
const RETRIED_401 = '__lxRetried401';

/**
 * 401 自愈：后端重建密钥后旧凭证立刻全线失效，重取一次就能恢复，不必让用户重启应用。
 *
 * <p>只重放一次：{@link refreshApiToken} 只在拿到**与旧值不同**的新凭证时才返回 true，
 * 因此「这台设备本来就没有有效凭证」（尚未配对、已被撤销）不会被反复重放。</p>
 */
async function retryAfterTokenRefresh(config: InternalAxiosRequestConfig & Record<string, unknown>): Promise<unknown> {
  if (config[RETRIED_401] || !(await refreshApiToken())) {
    const failure = peekAuthFailure();
    // 自愈失败：桌面端就地要一次接入码，别让用户对着 401 猜该去哪里重新配对
    requestRemotePairing(failure?.code ?? null);
    throw new ApiError('unauthorized', describeAuthFailure(failure) ?? describeKind('unauthorized'), {status: 401});
  }
  config[RETRIED_401] = true;
  const token = await loadApiToken();
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`);
  }
  return http.request(config);
}

// 响应拦截器：统一解包，调用方拿到的直接是 {code, data, errMsg}；
// 失败统一 reject 一个带 `kind` 的 ApiError，调用方据此区分 403/404/500/网络。
http.interceptors.response.use(
  (response) => {
    return response.data;
  },
  async (error) => {
    const config = (error as AxiosError)?.config;
    if (config && (error as AxiosError).response?.status === 401) {
      return retryAfterTokenRefresh(config as InternalAxiosRequestConfig & Record<string, unknown>);
    }
    return Promise.reject(await toApiErrorAsync(error));
  }
);

export default http;
