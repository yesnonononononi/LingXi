/**
 * 终端插件内的 i18n 出口：直接复用宿主 `globalThis.LingXi.i18n.t()`。
 *
 * <p>单测环境未挂载 `globalThis.LingXi` 时回退到传入的默认文案（无默认文案则原样返回 key），
 * 避免纯逻辑单测必须伪造宿主全局对象。</p>
 */
export type TranslateParams = Record<string, string | number>;

interface HostI18n {
  readonly t: (key: string, params?: TranslateParams) => string;
}

function interpolate(template: string, params?: TranslateParams): string {
  if (!params) return template;
  return template.replace(/\{(\w+)\}/g, (_match, name: string) =>
    Object.prototype.hasOwnProperty.call(params, name) ? String(params[name]) : `{${name}}`,
  );
}

export function t(key: string, params?: TranslateParams, fallback?: string): string {
  const host = (globalThis as unknown as {LingXi?: {i18n?: HostI18n}}).LingXi;
  if (host?.i18n?.t) return host.i18n.t(key, params);
  return fallback !== undefined ? interpolate(fallback, params) : key;
}
