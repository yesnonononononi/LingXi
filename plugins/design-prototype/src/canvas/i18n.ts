/**
 * 插件内的 i18n 出口：直接借宿主的 `t()`。
 *
 * <p>这份画布有上百处文案，复制一份字典只会让两边慢慢跑偏；宿主在 `LingXi.i18n` 上暴露了
 * 同一个翻译函数，key 体系与宿主字典保持一致。</p>
 */
type TranslateParams = Record<string, string | number>;

interface HostI18n {
  readonly t: (key: string, params?: TranslateParams) => string;
}

function hostI18n(): HostI18n {
  const host = (globalThis as unknown as {LingXi?: {i18n?: HostI18n}}).LingXi;
  if (!host?.i18n) throw new Error('设计原型插件需要宿主 i18n：globalThis.LingXi.i18n 不可用');
  return host.i18n;
}

export const t = (key: string, params?: TranslateParams): string => hostI18n().t(key, params);
