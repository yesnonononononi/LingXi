import {computed, nextTick, ref, watch} from 'vue';
import {bindThemeApplier, globalThemeService} from '../extensions';
import {
    normalizeThemePreference,
    resolveTheme,
    THEME_STORAGE_KEY,
    type ThemeMode,
    type ThemePreference,
} from './themePreference';

export type {ThemeMode, ThemePreference};
export {THEME_STORAGE_KEY};

/**
 * 读取系统当前明暗。
 *
 * <p>Electron 里 `prefers-color-scheme` 会被主进程的 `nativeTheme.themeSource` 覆盖：
 * 只有 `themeSource` 交给系统（`'system'`）时它才是真实系统值。所以这里只是首帧回落，
 * 运行时真源是主进程推来的 `window:native-theme-changed`（见 `electron/main.cjs`）。</p>
 */
const readSystemDark = (): boolean => {
  try {
    return !window.matchMedia || !window.matchMedia('(prefers-color-scheme: light)').matches;
  } catch {
    return true;
  }
};

const readStoredPreference = (): ThemePreference => {
  try {
    return normalizeThemePreference(localStorage.getItem(THEME_STORAGE_KEY));
  } catch {
    return 'system';
  }
};

/** 系统当前明暗：跟随系统时由它决定实际主题。 */
const systemDark = ref<boolean>(readSystemDark());
/** 用户偏好（缓存里的那一份）：显式明暗或跟随系统。 */
const themePreference = ref<ThemePreference>(readStoredPreference());
/** 实际渲染的明暗：所有页面共享同一份。 */
const theme = computed<ThemeMode>(() => resolveTheme(themePreference.value, systemDark.value));

/** 将主题同步到文档根节点与 body，支持全局 CSS、Tailwind 暗色变体与原生控件配色。 */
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

/**
 * 把系统明暗变化落到状态与主题服务。
 *
 * <p>主题服务（插件/主题包取色用）自带 `'system'` 折叠，必须把系统值一起告诉它；
 * 它内部只在偏好为 `'system'` 时才重新发布，显式明暗不会被系统切换带跑。</p>
 */
const applySystemDark = (isDark: boolean) => {
  if (systemDark.value === isDark) return;
  systemDark.value = isDark;
  globalThemeService.setSystemDark(isDark);
};

/**
 * 把偏好同步给原生标题栏，并接住主进程回报的系统明暗。
 *
 * <p>「跟随系统」必须把 `'system'` 原样交给主进程：只有主进程 `nativeTheme.themeSource`
 * 也交还给系统，渲染层的 `prefers-color-scheme` 才反映真实系统值 —— 写死 dark/light 会让
 * 跟随系统读到的是自己刚写进去的值，变成自欺欺人。</p>
 *
 * <p>只有请求 `'system'` 时回报值才有意义（那是真系统明暗）；显式明暗时回报的是被我们
 * 钉住的 `themeSource`，拿它覆盖 {@link systemDark} 只会写入假信息。</p>
 */
const pushNativeTitleBarTheme = async (preference: ThemePreference): Promise<void> => {
  if (typeof window === 'undefined' || !window.electronAPI?.setTitleBarTheme) return;
  const request = window.electronAPI.setTitleBarTheme(preference === 'system' ? 'system' : preference === 'dark');
  try {
    const isDark = await request;
    if (preference === 'system' && typeof isDark === 'boolean') {
      applySystemDark(isDark);
    }
  } catch {
    /* 标题栏只是原生外观同步，失败时沿用缓存里的系统明暗 */
  }
};

syncDocumentTheme(theme.value);
globalThemeService.setPreference(themePreference.value);
globalThemeService.setSystemDark(systemDark.value);
if (typeof document !== 'undefined') {
  bindThemeApplier(globalThemeService, document);
}

let nativeThemeSubscribed = false;

/**
 * 同步当前主题偏好到原生宿主并订阅系统明暗变更。
 * 必须在 `installTauriMainBridge()` 之后调用一次（ES import 提升会导致模块顶层执行早于桥挂载）。
 */
export function syncNativeTheme(): void {
  if (typeof window === 'undefined' || !window.electronAPI) return;
  if (!nativeThemeSubscribed && typeof window.electronAPI.onNativeThemeChange === 'function') {
    nativeThemeSubscribed = true;
    // 主进程只在 themeSource 交还系统时才广播，所以这条通道上的值一定是真系统明暗
    window.electronAPI.onNativeThemeChange(applySystemDark);
  }
  void pushNativeTitleBarTheme(themePreference.value);
}

if (typeof window !== 'undefined') {
  try {
    // 显式明暗期间 matchMedia 反映的是我们钉住的 themeSource，拿它当真值会写脏状态
    window.matchMedia?.('(prefers-color-scheme: dark)')
      ?.addEventListener?.('change', (event) => {
        if (themePreference.value === 'system') {
          applySystemDark(event.matches);
        }
      });
  } catch {
    /* 无 matchMedia 的环境（极少）只靠主进程通道 */
  }
  syncNativeTheme();
}

if (typeof document !== 'undefined') {
  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', () => {
      syncDocumentTheme(theme.value);
    });
  }
}

// 偏好变化时：持久化 + 同步主题服务 + 原生标题栏
watch(themePreference, (value) => {
  globalThemeService.setPreference(value);
  void pushNativeTitleBarTheme(value);
  try {
    localStorage.setItem(THEME_STORAGE_KEY, value);
  } catch {
    /* ignore */
  }
});

// 实际明暗变化（含跟随系统时的系统切换）：写文档根节点
watch(theme, (value) => {
  syncDocumentTheme(value);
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

const applyCssFallbackTransition = (value: ThemePreference) => {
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
  themePreference.value = value;
  syncDocumentTheme(resolveTheme(value, systemDark.value));
};

/** 执行一次带视觉过渡的偏好切换（View Transitions 扩散/淡入，不支持时回落 CSS 过渡）。 */
const runTransition = (value: ThemePreference, origin?: ThemeTransitionOrigin) => {
  if (
    typeof document === 'undefined' ||
    typeof document.startViewTransition !== 'function' ||
    prefersReducedMotion()
  ) {
    applyCssFallbackTransition(value);
    return;
  }

  const transition = document.startViewTransition(async () => {
    themePreference.value = value;
    syncDocumentTheme(resolveTheme(value, systemDark.value));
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

/** 主题组合式函数：返回响应式主题状态与切换方法。 */
export const useTheme = () => {
  const isDark = computed(() => theme.value === 'dark');
  /** 系统当前明暗：落库、提示文案之类需要「此刻系统是什么色」的地方用它。 */
  const isSystemDark = computed(() => systemDark.value);

  /** 直接设定偏好，不走过渡动画（首次载入服务端偏好时用）。 */
  const setTheme = (value: ThemePreference) => {
    themePreference.value = value;
  };

  /** 带平滑过渡动画切换偏好（View Transitions 扩散/淡入，不支持时回落 CSS 过渡）。 */
  const transitionTheme = (value: ThemePreference, origin?: ThemeTransitionOrigin) => {
    // 偏好没变就没什么可切的：跟随系统下点了同一个按钮也算没变
    if (themePreference.value === value) {
      return;
    }
    if (value === 'system') {
      // 先向主进程要一次真系统明暗：显式明暗期间缓存的那份可能是旧值，
      // 否则扩散动画会把错的颜色先铺满整屏再跳回来
      void pushNativeTitleBarTheme('system').then(() => runTransition(value, origin));
      return;
    }
    runTransition(value, origin);
  };

  const toggleTheme = (origin?: ThemeTransitionOrigin) => {
    transitionTheme(theme.value === 'dark' ? 'light' : 'dark', origin);
  };

  return {theme, isDark, isSystemDark, themePreference, setTheme, transitionTheme, toggleTheme};
};
