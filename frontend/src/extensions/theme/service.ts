import {THEME_TOKEN_BY_NAME, type ThemeTokenMeta} from '../../theme/tokens';
import {THEME_TOKEN_SOURCE} from './tokens.source';
import {renderTokensCss} from './tokensCss';
import type {Disposable} from '../slots/contract';

export type ThemePreference = 'light' | 'dark' | 'system';
export type ColorScheme = 'light' | 'dark';
export type TokenOverrideMap = Readonly<Record<string, string>>;

/** 局部令牌叠层必须成对提供明暗两态，避免用户切换明暗后出现不可读对比度。 */
export interface ThemeTokenModes {
  readonly light: string;
  readonly dark: string;
}

export type ThemeTokenOverrides = Readonly<Record<string, ThemeTokenModes>>;

export interface ThemeDefinition {
  readonly id: string;
  readonly label: string;
  /** 支持双态（跟随 light/dark/system 切换），也可只提供单态（另一态回落内置默认）。 */
  readonly variants: {
    readonly light?: TokenOverrideMap;
    readonly dark?: TokenOverrideMap;
  };
  readonly icons?: Readonly<Record<string, string>>;
}

export interface ThemeSnapshot {
  readonly preference: ThemePreference;
  readonly scheme: ColorScheme;
  readonly activeThemeId: string | null;
  /** 经「内置默认 → 单一选中主题 → overrideTokens 叠层 → 用户偏好」折叠后的覆盖令牌。 */
  readonly overrides: Readonly<Record<string, string>>;
  readonly themes: readonly ThemeDefinition[];
  readonly revision: number;
}

const ALLOWED_VAR_REFS: ReadonlySet<string> = new Set([
  '--lx-blur-panel',
  '--lx-shadow-1',
  '--lx-shadow-2',
  '--lx-shadow-3',
  '--lx-radius-lg',
]);

function assertSafeCssValue(themeId: string, tokenName: string, meta: ThemeTokenMeta, raw: string): string {
  if (typeof raw !== 'string' || raw.trim().length === 0) {
    throw new Error(`主题 ${themeId} 的令牌 ${tokenName} 值不能为空`);
  }
  const value = raw.trim();
  if (/url\s*\(/i.test(value)) {
    throw new Error(`主题 ${themeId} 的令牌 ${tokenName} 不允许包含 url()`);
  }

  // 校验所有 var() 引用均在白名单内，拦截任意变量注入
  const varMatches = [...value.matchAll(/var\(\s*(--[a-z0-9-]+)\s*\)/gi)];
  for (const match of varMatches) {
    if (!ALLOWED_VAR_REFS.has(match[1])) {
      throw new Error(`主题 ${themeId} 的令牌 ${tokenName} 引用了未授权变量 ${match[1]}`);
    }
  }
  if (/var\(/i.test(value) && varMatches.length === 0) {
    throw new Error(`主题 ${themeId} 的令牌 ${tokenName} 包含非法 var() 语法`);
  }

  // 在浏览器环境使用原生 CSS.supports；Node 单测环境无 CSS 全局时跳过平台解析器调用
  if (typeof CSS !== 'undefined' && typeof CSS.supports === 'function') {
    const normalized = value
      .replace(/var\(\s*--lx-blur-panel\s*\)/gi, '12px')
      .replace(/var\(\s*--lx-shadow-[123]\s*\)/gi, '0 1px 2px rgba(0,0,0,0.4)')
      .replace(/var\(\s*--lx-radius-lg\s*\)/gi, '18px');

    const prop =
      meta.valueKind === 'color' ? 'color'
      : meta.valueKind === 'backdrop-filter' ? 'backdrop-filter'
      : meta.valueKind === 'box-shadow' ? 'box-shadow'
      : meta.valueKind === 'border-radius' ? 'border-radius'
      : 'width';

    if (!CSS.supports(prop, normalized)) {
      throw new Error(`主题 ${themeId} 的令牌 ${tokenName} 值不合法：${value}`);
    }
  }

  return value;
}

function validateVariantTokens(
  themeId: string,
  tokens: TokenOverrideMap | undefined,
): Readonly<Record<string, string>> {
  if (!tokens) return Object.freeze({});
  const validated: Record<string, string> = {};
  for (const [tokenName, rawValue] of Object.entries(tokens)) {
    const meta = THEME_TOKEN_BY_NAME[tokenName];
    if (!meta || !meta.overridable) {
      throw new Error(`主题 ${themeId} 覆盖了不允许的令牌：${tokenName}`);
    }
    validated[tokenName] = assertSafeCssValue(themeId, tokenName, meta, rawValue);
  }
  return Object.freeze(validated);
}

function validateLayeredTokens(
  source: string,
  tokens: ThemeTokenOverrides,
): Readonly<Record<string, ThemeTokenModes>> {
  const validated: Record<string, ThemeTokenModes> = {};
  for (const [tokenName, modes] of Object.entries(tokens)) {
    const meta = THEME_TOKEN_BY_NAME[tokenName];
    if (!meta || !meta.overridable) {
      throw new Error(`主题叠层 ${source} 覆盖了不允许的令牌：${tokenName}`);
    }
    if (!modes || typeof modes.light !== 'string' || typeof modes.dark !== 'string') {
      throw new Error(`主题叠层 ${source} 的令牌 ${tokenName} 必须同时提供 light 与 dark 两态值`);
    }
    validated[tokenName] = Object.freeze({
      light: assertSafeCssValue(source, tokenName, meta, modes.light),
      dark: assertSafeCssValue(source, tokenName, meta, modes.dark),
    });
  }
  return Object.freeze(validated);
}

interface OverrideLayer {
  readonly seq: number;
  readonly tokens: Readonly<Record<string, ThemeTokenModes>>;
}

/**
 * 主题注册与快照折叠服务：纯数据计算，不直接操作 DOM。
 * 折叠链：内置默认 → 当前选中单一活动主题 → overrideTokens 局部叠层 → 用户偏好。
 */
export class ThemeService {
  private readonly themes: ThemeDefinition[] = [];
  private readonly overrideLayers = new Map<string, OverrideLayer>();
  private readonly listeners = new Set<(snapshot: ThemeSnapshot) => void>();
  private preference: ThemePreference = 'dark';
  private systemDark = true;
  private activeThemeId: string | null = null;
  private userOverrides: Readonly<Record<string, string>> = Object.freeze({});
  private overrideSeq = 0;
  private revision = 0;
  private snapshot: ThemeSnapshot;

  constructor(initialPreference: ThemePreference = 'dark', systemDark = true) {
    this.preference = initialPreference;
    this.systemDark = systemDark;
    this.snapshot = this.buildSnapshot();
  }

  getSnapshot(): ThemeSnapshot {
    return this.snapshot;
  }

  /**
   * 令牌表的 CSS 原文（与 `theme/tokens.css` 同源同字节）。
   *
   * <p>给插件用：设计画布这类产物要把项目设计令牌整体注入自己的 HTML，光有 `overrides`
   * 折叠值不够（它只含被覆盖的项），也不能让插件去 import 宿主的 `?raw`。</p>
   */
  getTokensCss(): string {
    return renderTokensCss(THEME_TOKEN_SOURCE);
  }

  subscribe(listener: (snapshot: ThemeSnapshot) => void): Disposable {
    this.listeners.add(listener);
    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      this.listeners.delete(listener);
    };
  }

  setPreference(preference: ThemePreference): void {
    if (this.preference === preference) return;
    this.preference = preference;
    this.publish();
  }

  setSystemDark(isDark: boolean): void {
    if (this.systemDark === isDark) return;
    this.systemDark = isDark;
    if (this.preference === 'system') {
      this.publish();
    }
  }

  selectTheme(themeId: string | null): void {
    if (themeId !== null && !this.themes.some(t => t.id === themeId)) {
      throw new Error(`未找到已注册的主题：${themeId}`);
    }
    if (this.activeThemeId === themeId) return;
    this.activeThemeId = themeId;
    this.publish();
  }

  setUserPreferenceOverrides(tokens: TokenOverrideMap): void {
    this.userOverrides = validateVariantTokens('user-preference', tokens);
    this.publish();
  }

  register(definition: ThemeDefinition): Disposable {
    if (!definition.id || definition.id === 'system' || definition.id === 'default') {
      throw new Error(`非法主题 id：${definition.id}`);
    }
    if (this.themes.some(t => t.id === definition.id)) {
      throw new Error(`主题重复注册：${definition.id}`);
    }
    const normalized: ThemeDefinition = Object.freeze({
      id: definition.id,
      label: definition.label,
      variants: Object.freeze({
        light: validateVariantTokens(definition.id, definition.variants.light),
        dark: validateVariantTokens(definition.id, definition.variants.dark),
      }),
      icons: definition.icons,
    });
    this.themes.push(normalized);
    this.publish();

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      const idx = this.themes.indexOf(normalized);
      if (idx >= 0) {
        this.themes.splice(idx, 1);
      }
      if (this.activeThemeId === normalized.id) {
        this.activeThemeId = null;
      }
      this.publish();
    };
  }

  overrideTokens(source: string, tokens: ThemeTokenOverrides): Disposable {
    const layer: OverrideLayer = {
      seq: ++this.overrideSeq,
      tokens: validateLayeredTokens(source, tokens),
    };
    this.overrideLayers.set(source, layer);
    this.publish();

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      if (this.overrideLayers.get(source) !== layer) return;
      this.overrideLayers.delete(source);
      this.publish();
    };
  }

  reset(initialPreference: ThemePreference = 'dark', systemDark = true): void {
    this.themes.splice(0, this.themes.length);
    this.overrideLayers.clear();
    this.preference = initialPreference;
    this.systemDark = systemDark;
    this.activeThemeId = null;
    this.userOverrides = Object.freeze({});
    this.overrideSeq = 0;
    this.publish();
  }

  private resolveScheme(): ColorScheme {
    if (this.preference === 'system') {
      return this.systemDark ? 'dark' : 'light';
    }
    return this.preference;
  }

  private buildSnapshot(): ThemeSnapshot {
    const scheme = this.resolveScheme();
    const folded: Record<string, string> = {};

    if (this.activeThemeId !== null) {
      const active = this.themes.find(t => t.id === this.activeThemeId);
      const variant = active?.variants[scheme];
      if (variant) {
        Object.assign(folded, variant);
      }
    }

    const orderedLayers = [...this.overrideLayers.values()].sort((a, b) => a.seq - b.seq);
    for (const layer of orderedLayers) {
      for (const [tokenName, modes] of Object.entries(layer.tokens)) {
        folded[tokenName] = modes[scheme];
      }
    }

    Object.assign(folded, this.userOverrides);

    return Object.freeze({
      preference: this.preference,
      scheme,
      activeThemeId: this.activeThemeId,
      overrides: Object.freeze(folded),
      themes: Object.freeze([...this.themes]),
      revision: this.revision,
    });
  }

  private publish(): void {
    this.revision += 1;
    this.snapshot = this.buildSnapshot();
    for (const listener of [...this.listeners]) {
      listener(this.snapshot);
    }
  }
}

export const globalThemeService = new ThemeService();
