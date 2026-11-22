import {computed, nextTick, ref, watch} from 'vue';
import {bindThemeApplier, globalThemeService} from '../extensions';

export type ThemeMode = 'dark' | 'light';

/** 全局统一的主题持久化键，登录页 / 聊天页 / 模型页共用 */
export const THEME_STORAGE_KEY = 'lingxi-theme';

/** 读取初始主题： 1. 优先使用本地已保存的偏好； 2. 未保存时跟随系统 prefers-color-scheme； 3. 兜底为暗色。 */
const getInitialTheme = (): ThemeMode => {
  try {
    const saved = localStorage.getItem(THEME_STORAGE_KEY);
    if (saved === 'light') return 'light';
    if (saved === 'dark') return 'dark';
  } catch {
    /* ignore */
  }
  try {
    if (window.matchMedia && window.matchMedia('(prefers-color-scheme: light)').matches) {
      return 'light';
    }
  } catch {
    /* ignore */
  }
  return 'dark';
};

// 模块级单例状态：所有页面共享同一份主题，切换后全局一致
const theme = ref<ThemeMode>(getInitialTheme());

/** 将主题同步到文档根节点与 body，支持全局 CSS、Tailwind 暗色变体与原生控件配色 */
const syncDocumentTheme = (value: ThemeMode) => {
  if (typeof document === 'undefined') return;
  const isDark = value === 'dark';
  const root = document.documentElement;
  root.classList.toggle('dark', isDark);
  root.classList.toggle('light', !isDark);
  root.dataset.theme = value;
  root.style.colorScheme = value;

  if (document.body) {
    document.body.classList.toggle('dark', isDark);
    document.body.classList.toggle('light', !isDark);
  }
};

syncDocumentTheme(theme.value);
globalThemeService.setPreference(theme.value);
if (typeof document !== 'undefined') {
  bindThemeApplier(globalThemeService, document);
}

if (typeof window !== 'undefined' && typeof document !== 'undefined') {
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => {
      syncDocumentTheme(theme.value);
    });
  }
}

// 主题变化时：持久化 + 同步文档根节点与主题服务
watch(theme, (value) => {
  globalThemeService.setPreference(value);
  syncDocumentTheme(value);
  try {
    localStorage.setItem(THEME_STORAGE_KEY, value);
  } catch {
    /* ignore */
  }
});

export interface ThemeTransitionOrigin {
  x: number;
  y: number;
}

const THEME_FALLBACK_DURATION_MS = 380;
let fallbackTransitionTimer: number | undefined;

/** 圆形扩散时长。半径按 sqrt 采样铺满，帧间交给浏览器线性插值。 */
const THEME_REVEAL_DURATION_MS = 420;
/** sqrt 采样帧数：24 帧已让覆盖面积足够匀速，再加只会徒增每帧整屏重绘。 */
const THEME_REVEAL_FRAME_COUNT = 24;

/** 覆盖面积随半径平方增长，半径线性增长会让后半程覆盖量暴涨（末段像闪一下）。
 *  按 sqrt 取半径，覆盖面积的推进速度才是恒定的。 */
const buildThemeRevealFrames = (
  origin: ThemeTransitionOrigin,
  maxRadius: number,
): string[] => {
  const frames: string[] = [];
  for (let step = 0; step <= THEME_REVEAL_FRAME_COUNT; step += 1) {
    const radius = maxRadius * Math.sqrt(step / THEME_REVEAL_FRAME_COUNT);
    frames.push(`circle(${radius}px at ${origin.x}px ${origin.y}px)`);
  }
  return frames;
};

const prefersReducedMotion = (): boolean => {
  try {
    return !!window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;
  } catch {
    return false;
  }
};

const applyCssFallbackTransition = (value: ThemeMode) => {
  if (typeof document !== 'undefined' && !prefersReducedMotion()) {
    const root = document.documentElement;
    root.classList.add('theme-switching');
    if (fallbackTransitionTimer !== undefined) {
      window.clearTimeout(fallbackTransitionTimer);
    }
    fallbackTransitionTimer = window.setTimeout(() => {
      root.classList.remove('theme-switching');
      fallbackTransitionTimer = undefined;
    }, THEME_FALLBACK_DURATION_MS);
  }
  theme.value = value;
  syncDocumentTheme(value);
};

/** 主题组合式函数：返回响应式主题状态与切换方法。 */
export const useTheme = () => {
  const isDark = computed(() => theme.value === 'dark');

  const setTheme = (value: ThemeMode) => {
    theme.value = value;
  };

  /** 带平滑过渡动画切换主题（View Transitions 扩散/淡入，不支持时回落 CSS 过渡）。 */
  const transitionTheme = (value: ThemeMode, origin?: ThemeTransitionOrigin) => {
    if (theme.value === value) {
      setTheme(value);
      return;
    }
    if (
      typeof document === 'undefined' ||
      typeof document.startViewTransition !== 'function' ||
      prefersReducedMotion()
    ) {
      applyCssFallbackTransition(value);
      return;
    }

    const transition = document.startViewTransition(async () => {
      theme.value = value;
      syncDocumentTheme(value);
      await nextTick();
    });

    void transition.ready.then(() => {
      const hasValidOrigin =
        origin !== undefined &&
        Number.isFinite(origin.x) &&
        Number.isFinite(origin.y) &&
        (origin.x > 0 || origin.y > 0);

      if (hasValidOrigin) {
        const maxRadius = Math.hypot(
          Math.max(origin.x, window.innerWidth - origin.x),
          Math.max(origin.y, window.innerHeight - origin.y),
        );
        document.documentElement.animate(
          { clipPath: buildThemeRevealFrames(origin, maxRadius) },
          {
            duration: THEME_REVEAL_DURATION_MS,
            // 帧序列自身已按 sqrt 铺开覆盖面积，这里必须线性插值，加任何缓动都会重新引入加速度
            easing: 'linear',
            pseudoElement: '::view-transition-new(root)',
          },
        );
        return;
      }

      document.documentElement.animate(
        { opacity: [0, 1] },
        {
          duration: 360,
          easing: 'linear',
          pseudoElement: '::view-transition-new(root)',
        },
      );
    }).catch(() => {
      /* 连续快速点击导致旧过渡被跳过时，忽略 AbortError */
    });
  };

  const toggleTheme = (origin?: ThemeTransitionOrigin) => {
    transitionTheme(theme.value === 'dark' ? 'light' : 'dark', origin);
  };

  return { theme, isDark, setTheme, transitionTheme, toggleTheme };
};
