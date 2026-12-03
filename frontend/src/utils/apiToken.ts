/**
 * 渲染层的远程接入凭证缓存。
 *
 * <p>后端对包括回环在内的所有请求统一鉴权，因此每个请求都要带 Bearer。凭证由主进程从后端落盘的
 * `~/.lingxi/remote/desktop-token` 读出来（见 `electron/main.cjs` 的 `remote:auth-token`）。</p>
 *
 * <p>只缓存**成功读到**的结果：读失败不写缓存，否则后端晚于前端就绪时会被永久钉在「没有凭证」状态，
 * 只能重启应用才能恢复。</p>
 */

let cached: string | null = null;
let pending: Promise<string | null> | null = null;

/** 已经拿到手的凭证（同步取值，供构造请求头时使用）；未就绪返回空串。 */
export function peekApiToken(): string {
  return cached ?? '';
}

/** 取凭证；非 Electron 环境（纯浏览器调试）返回 null，由后端按匿名端点处理。 */
export function loadApiToken(): Promise<string | null> {
  if (cached) {
    return Promise.resolve(cached);
  }
  if (pending) {
    return pending;
  }
  const api = typeof window === 'undefined' ? undefined : window.electronAPI;
  if (!api?.authToken) {
    return Promise.resolve(null);
  }
  pending = Promise.resolve(api.authToken())
    .then((token) => {
      cached = token ?? null;
      return cached;
    })
    .catch(() => null)
    .finally(() => {
      pending = null;
    });
  return pending;
}

/** 为原生 fetch 拼请求头：先确保凭证已取到，再加 Authorization。 */
export async function withAuthHeaders(headers: Record<string, string> = {}): Promise<Record<string, string>> {
  const token = await loadApiToken();
  return token ? {...headers, Authorization: `Bearer ${token}`} : headers;
}

/** 为记录型/媒体型 URL 追加访问凭证：{@code <img src>} 无法自定义请求头，只能走查询参数。 */
export function appendAccessToken(url: string): string {
  const token = cached;
  if (!token) {
    return url;
  }
  const separator = url.includes('?') ? '&' : '?';
  return `${url}${separator}access_token=${encodeURIComponent(token)}`;
}

/** 丢弃缓存；仅在后端换了凭证（密钥被重建）后由调用方显式触发。 */
export function resetApiToken(): void {
  cached = null;
}
