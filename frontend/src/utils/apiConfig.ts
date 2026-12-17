/**
 * API 服务地址配置中心。
 *
 * 解决桌面客户端 (Electron) 与 Web 端在生产环境下的接口寻址问题：
 * - 桌面客户端或生产构建中没有 Vite 开发代理，需直连后端服务 (默认 http://localhost:8088)。
 * - 支持用户在通用设置中自定义后端地址 (例如连接局域网/远程服务器)，开发页面同样生效。
 * - Web 开发环境未配置时才走 Vite 代理 (空相对路径)。
 */

const STORAGE_KEY_API_BASE_URL = 'lingxi_api_base_url';

/** 检测当前是否运行在桌面客户端环境 (Electron) */
export function isDesktopApp(): boolean {
  // electronAPI 的类型见 utils/platform.ts 的 declare global 块，无需类型逃逸
  return typeof window !== 'undefined' && Boolean(window.electronAPI);
}

/** 获取当前生效的 API Base URL */
export function getApiBaseUrl(): string {
  if (typeof window === 'undefined') return '';

  // 1. 用户自定义配置优先（开发页面同样尊重）
  //
  // 显式保存的地址就是用户的意图：开发调试经常要连局域网或隧道后端，此时再把请求压回
  // Vite 代理会让设置项形同虚设。开发页面与安装版不同源，两者的 localStorage 不共享，
  // 不存在「旧桌面地址把开发页面的请求送回安装版」这条路径。
  //
  // 只判断 `typeof window` 不够：测试 harness 与某些嵌入环境会提供 window 却没有 localStorage，
  // 那样守卫形同虚设，模块一加载就 ReferenceError（import 链经过 services/interceptor 时尤其致命）。
  // 存储缺失等价于「没有自定义配置」，直接走后面的默认规则。
  const storage = typeof localStorage === 'undefined' ? null : localStorage;
  const userConfigured = storage?.getItem(STORAGE_KEY_API_BASE_URL)?.trim();
  if (userConfigured) {
    return userConfigured.replace(/\/+$/, '');
  }

  // 2. 环境变量 (VITE_API_BASE_URL)
  const envUrl = (typeof import.meta !== 'undefined' && import.meta.env?.VITE_API_BASE_URL)?.trim();
  if (envUrl) {
    return envUrl.replace(/\/+$/, '');
  }

  // 3. Web 开发环境未配置：走 Vite 代理（请求保持相对路径）
  if (typeof import.meta !== 'undefined' && import.meta.env?.DEV) return '';

  // 4. 桌面端模式或生产静态构建：默认直连本地后端 8088
  if (isDesktopApp() || (typeof import.meta !== 'undefined' && import.meta.env?.PROD)) {
    return 'http://localhost:8088';
  }

  return '';
}

/** 设置并持久化自定义 API Base URL */
export function setApiBaseUrl(url: string): void {
  const cleanUrl = url.trim().replace(/\/+$/, '');
  if (!cleanUrl) {
    localStorage.removeItem(STORAGE_KEY_API_BASE_URL);
  } else {
    localStorage.setItem(STORAGE_KEY_API_BASE_URL, cleanUrl);
  }
}

/** 重置为默认后端地址 */
export function resetApiBaseUrl(): void {
  localStorage.removeItem(STORAGE_KEY_API_BASE_URL);
}

/**
 * 后端真实 origin —— 凭证寻址、「当前后端」判定与主进程直连请求都按它记账。
 *
 * <p><b>与 {@link getApiBaseUrl} 不是一个概念</b>：开发态请求走 Vite 代理，请求基址是空串；
 * 后端真实 origin 由主进程按当前档位给出（{@code electronAPI.defaultBackendOrigin}）。
 * 拿请求基址去查凭证必然查不到 —— 那正是「开发环境全站 401」的根因。</p>
 */
export function resolveBackendOrigin(): string {
  const configured = getApiBaseUrl();
  if (configured) {
    return configured;
  }
  const desktopDefault = typeof window === 'undefined' ? undefined : window.electronAPI?.defaultBackendOrigin;
  if (desktopDefault) {
    return desktopDefault;
  }
  // 纯浏览器调试：没有桌面端桥，也就没有「真实后端 origin」可言，回落当前页面 origin。
  return typeof window === 'undefined' ? '' : window.location.origin;
}

/**
 * 当前后端是否运行在本机。
 *
 * <p>判据在主进程：后端与客户端各自算出的机器标识相等。这里只转发，不自己拿地址猜 ——
 * 回环地址会被隧道骗，hostname 会被改名骗，都不算证据。</p>
 *
 * <p>浏览器没有本机身份，一律返回 false（云端模式：目录由后端接口提供）。</p>
 */
export async function isLocalBackend(): Promise<boolean> {
  if (!isDesktopApp() || typeof window.electronAPI?.isLocalBackend !== 'function') {
    return false;
  }
  try {
    return Boolean(await window.electronAPI.isLocalBackend(resolveBackendOrigin()));
  } catch {
    return false;
  }
}

/** 将相对路径拼接为完整 API 请求地址 */
export function resolveApiUrl(path: string): string {
  if (!path) return '';
  if (/^https?:\/\//i.test(path)) {
    return path;
  }
  const base = getApiBaseUrl();
  const normalizedPath = path.startsWith('/') ? path : `/${path}`;
  return base ? `${base}${normalizedPath}` : normalizedPath;
}
