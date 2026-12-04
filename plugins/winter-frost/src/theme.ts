/**
 * 冬日霜雪（Winter Frost）宿主契约与明暗双态主题变量。
 */

export type Dict = Record<string, string>;

export interface HostVue {
  defineComponent(options: Record<string, unknown>): unknown;
  h(tag: unknown, props?: Record<string, unknown> | null, children?: unknown): unknown;
  ref<T>(value: T): {value: T};
  computed<T>(getter: () => T): {readonly value: T};
  watch(source: unknown, handler: (value: never) => void, options?: Record<string, unknown>): () => void;
}

export interface ThemeSnapshot {
  readonly scheme: string;
}

export interface PluginContext {
  readonly storage?: {
    get<T>(key: string, fallback: T): T;
    set(key: string, value: unknown): void;
  };
  readonly slots: {
    contribute(name: string, item: {readonly key: string; readonly component: unknown}): () => void;
  };
  readonly theme?: {
    getSnapshot(): ThemeSnapshot;
    subscribe(listener: (snapshot: ThemeSnapshot) => void): () => void;
  };
  readonly system?: {
    prefersReducedMotion?: () => Promise<boolean>;
  };
}

export function resolveHostVue(): HostVue {
  const host = (globalThis as unknown as {LingXi?: {vue?: HostVue}}).LingXi;
  if (!host?.vue) throw new Error('冬日霜雪插件: 宿主没有暴露 globalThis.LingXi.vue');
  return host.vue;
}

/**
 * 按宿主明暗态生成全区域共用的 `--wf-*` CSS 变量。
 *
 * <p>暗色态走 `screen` 冰蓝冷白柔光，亮色态主体走 `multiply` 冰川蓝灰，
 * 而受光亮棱与菱星晶芒独立于混合层之外保持 `normal` 合成，确保明暗双态都有通透切面反光。</p>
 */
export function buildStyleVars(isDark: boolean): Dict {
  if (isDark) {
    return {
      '--wf-flake-color': 'rgba(240, 248, 255, 0.90)',
      '--wf-flake-glow': 'rgba(196, 232, 255, 0.44)',
      '--wf-cap-crest': 'rgba(255, 255, 255, 0.96)',
      '--wf-cap-top': 'rgba(244, 250, 255, 0.92)',
      '--wf-cap-mid': 'rgba(216, 235, 255, 0.68)',
      '--wf-cap-shadow': 'rgba(186, 222, 252, 0.62)',
      '--wf-cap-base': 'rgba(168, 206, 240, 0.36)',
      '--wf-cap-glow': 'rgba(192, 224, 255, 0.24)',
      '--wf-frost-blend': 'screen',
      '--wf-frost-haze': 'rgba(186, 224, 255, 0.13)',
      '--wf-frost-haze-mid': 'rgba(156, 204, 246, 0.045)',
      '--wf-shard-fill': 'rgba(196, 232, 255, 0.65)',
      '--wf-crack-glow': 'rgba(128, 198, 255, 0.09)',
      '--wf-crack-main': 'rgba(202, 232, 255, 0.30)',
      '--wf-crack-sub': 'rgba(182, 218, 248, 0.17)',
      '--wf-crack-hairline': 'rgba(170, 210, 244, 0.10)',
      '--wf-crack-specular': 'rgba(244, 250, 255, 0.38)',
      '--wf-sparkle-fill': 'rgba(240, 249, 255, 0.68)',
      '--wf-frost-dust': 'rgba(220, 240, 255, 0.46)',
      '--wf-rim-glow': 'rgba(212, 238, 255, 0.24)',
      '--wf-rim-line': 'rgba(192, 230, 255, 0.16)',
      '--wf-rim-line-mid': 'rgba(220, 243, 255, 0.32)',
      '--wf-rim-bright': 'rgba(240, 250, 255, 0.64)',
      '--wf-rim-inner-glow': 'rgba(166, 218, 255, 0.075)',
      '--wf-aurora-top': 'rgba(148, 212, 255, 0.11)',
      '--wf-aurora-top-alt': 'rgba(182, 226, 255, 0.08)',
      '--wf-aurora-side': 'rgba(186, 226, 255, 0.065)',
      '--wf-sidebar-top-wash': 'rgba(168, 218, 255, 0.055)',
      '--wf-sidebar-bottom-wash': 'rgba(186, 226, 255, 0.06)',
      '--wf-sidebar-mist': 'rgba(202, 234, 255, 0.11)',
      '--wf-sidebar-crystal-opacity': '0.32',
      '--wf-flank-edge-mist': 'rgba(186, 226, 255, 0.075)',
      '--wf-crystal-stroke': 'rgba(222, 242, 255, 0.36)',
      '--wf-crystal-glow': 'rgba(186, 228, 255, 0.18)',
      '--wf-modal-sheen': 'rgba(240, 248, 255, 0.34)',
    };
  }
  return {
    '--wf-flake-color': 'rgba(128, 174, 214, 0.86)',
    '--wf-flake-glow': 'rgba(148, 196, 236, 0.38)',
    '--wf-cap-crest': 'rgba(255, 255, 255, 0.98)',
    '--wf-cap-top': 'rgba(232, 244, 255, 0.94)',
    '--wf-cap-mid': 'rgba(192, 220, 246, 0.74)',
    '--wf-cap-shadow': 'rgba(168, 206, 238, 0.72)',
    '--wf-cap-base': 'rgba(148, 192, 228, 0.44)',
    '--wf-cap-glow': 'rgba(120, 174, 224, 0.24)',
    '--wf-frost-blend': 'multiply',
    '--wf-frost-haze': 'rgba(140, 188, 228, 0.15)',
    '--wf-frost-haze-mid': 'rgba(170, 208, 238, 0.06)',
    '--wf-shard-fill': 'rgba(126, 178, 220, 0.58)',
    '--wf-crack-glow': 'rgba(116, 174, 222, 0.11)',
    '--wf-crack-main': 'rgba(68, 122, 172, 0.36)',
    '--wf-crack-sub': 'rgba(92, 146, 194, 0.21)',
    '--wf-crack-hairline': 'rgba(114, 166, 210, 0.13)',
    '--wf-crack-specular': 'rgba(255, 255, 255, 0.64)',
    '--wf-sparkle-fill': 'rgba(255, 255, 255, 0.76)',
    '--wf-frost-dust': 'rgba(96, 152, 200, 0.48)',
    '--wf-rim-glow': 'rgba(120, 174, 224, 0.26)',
    '--wf-rim-line': 'rgba(110, 166, 216, 0.20)',
    '--wf-rim-line-mid': 'rgba(84, 146, 206, 0.36)',
    '--wf-rim-bright': 'rgba(255, 255, 255, 0.84)',
    '--wf-rim-inner-glow': 'rgba(124, 180, 228, 0.10)',
    '--wf-aurora-top': 'rgba(126, 184, 242, 0.15)',
    '--wf-aurora-top-alt': 'rgba(156, 206, 250, 0.10)',
    '--wf-aurora-side': 'rgba(165, 210, 248, 0.10)',
    '--wf-sidebar-top-wash': 'rgba(132, 188, 240, 0.075)',
    '--wf-sidebar-bottom-wash': 'rgba(132, 188, 240, 0.08)',
    '--wf-sidebar-mist': 'rgba(132, 188, 242, 0.14)',
    '--wf-sidebar-crystal-opacity': '0.30',
    '--wf-flank-edge-mist': 'rgba(147, 197, 253, 0.10)',
    '--wf-crystal-stroke': 'rgba(104, 154, 198, 0.36)',
    '--wf-crystal-glow': 'rgba(147, 197, 253, 0.22)',
    '--wf-modal-sheen': 'rgba(148, 192, 228, 0.34)',
  };
}
