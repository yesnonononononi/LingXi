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
  readonly storage: {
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
 * <p>暗色态走 `screen` 冰白柔光，亮色态走 `multiply` 冰川蓝灰霜纹，
 * 并收敛输入框冰裂不透明度使其更通透克制。</p>
 */
export function buildStyleVars(isDark: boolean): Dict {
  if (isDark) {
    return {
      '--wf-flake-color': 'rgba(240, 248, 255, 0.90)',
      '--wf-flake-glow': 'rgba(196, 232, 255, 0.44)',
      '--wf-cap-top': 'rgba(244, 250, 255, 0.92)',
      '--wf-cap-mid': 'rgba(216, 235, 255, 0.68)',
      '--wf-cap-glow': 'rgba(192, 224, 255, 0.24)',
      '--wf-frost-blend': 'screen',
      '--wf-frost-haze': 'rgba(214, 236, 255, 0.19)',
      '--wf-frost-haze-mid': 'rgba(190, 222, 250, 0.07)',
      '--wf-crack-main': 'rgba(206, 234, 255, 0.34)',
      '--wf-crack-sub': 'rgba(196, 226, 252, 0.18)',
      '--wf-crack-specular': 'rgba(255, 255, 255, 0.34)',
      '--wf-frost-dust': 'rgba(230, 244, 255, 0.60)',
      '--wf-rim-glow': 'rgba(212, 238, 255, 0.22)',
      '--wf-aurora-top': 'rgba(165, 214, 255, 0.09)',
      '--wf-aurora-side': 'rgba(186, 226, 255, 0.065)',
      '--wf-sidebar-mist': 'rgba(206, 234, 255, 0.09)',
      '--wf-flank-edge-mist': 'rgba(186, 226, 255, 0.075)',
      '--wf-crystal-stroke': 'rgba(222, 242, 255, 0.34)',
      '--wf-crystal-glow': 'rgba(186, 228, 255, 0.18)',
      '--wf-modal-sheen': 'rgba(240, 248, 255, 0.34)',
      '--wf-toggle-bg': 'rgba(20, 23, 30, 0.76)',
      '--wf-toggle-bg-hover': 'rgba(32, 37, 48, 0.92)',
      '--wf-toggle-border': 'rgba(255, 255, 255, 0.14)',
      '--wf-toggle-border-hover': 'rgba(255, 255, 255, 0.26)',
      '--wf-toggle-text': 'rgba(241, 245, 249, 0.88)',
      '--wf-toggle-text-hover': '#ffffff',
      '--wf-toggle-focus': 'rgba(147, 197, 253, 0.88)',
    };
  }
  return {
    '--wf-flake-color': 'rgba(128, 174, 214, 0.86)',
    '--wf-flake-glow': 'rgba(148, 196, 236, 0.38)',
    '--wf-cap-top': 'rgba(232, 244, 255, 0.94)',
    '--wf-cap-mid': 'rgba(192, 220, 246, 0.74)',
    '--wf-cap-glow': 'rgba(120, 174, 224, 0.24)',
    '--wf-frost-blend': 'multiply',
    '--wf-frost-haze': 'rgba(148, 192, 228, 0.20)',
    '--wf-frost-haze-mid': 'rgba(176, 210, 238, 0.08)',
    '--wf-crack-main': 'rgba(92, 138, 178, 0.33)',
    '--wf-crack-sub': 'rgba(116, 160, 196, 0.19)',
    '--wf-crack-specular': 'rgba(255, 255, 255, 0.62)',
    '--wf-frost-dust': 'rgba(112, 160, 202, 0.54)',
    '--wf-rim-glow': 'rgba(120, 174, 224, 0.24)',
    '--wf-aurora-top': 'rgba(147, 197, 253, 0.12)',
    '--wf-aurora-side': 'rgba(165, 210, 248, 0.10)',
    '--wf-sidebar-mist': 'rgba(147, 197, 253, 0.12)',
    '--wf-flank-edge-mist': 'rgba(147, 197, 253, 0.10)',
    '--wf-crystal-stroke': 'rgba(104, 154, 198, 0.34)',
    '--wf-crystal-glow': 'rgba(147, 197, 253, 0.22)',
    '--wf-modal-sheen': 'rgba(148, 192, 228, 0.34)',
    '--wf-toggle-bg': 'rgba(255, 255, 255, 0.84)',
    '--wf-toggle-bg-hover': 'rgba(241, 245, 249, 0.98)',
    '--wf-toggle-border': 'rgba(15, 23, 42, 0.12)',
    '--wf-toggle-border-hover': 'rgba(15, 23, 42, 0.24)',
    '--wf-toggle-text': 'rgba(30, 41, 59, 0.86)',
    '--wf-toggle-text-hover': '#0f172a',
    '--wf-toggle-focus': 'rgba(37, 99, 235, 0.72)',
  };
}
