/**
 * 主题偏好的纯判定逻辑。
 *
 * <p>只放能脱离 DOM 与 Electron 单测的转换：读写缓存、同步文档、跨进程通知都在
 * {@link ./useTheme.ts}。分开的原因是「跟随系统」最容易被写错的一步就是这里的解析。</p>
 */

/** 实际渲染用的明暗值。 */
export type ThemeMode = 'dark' | 'light';

/** 用户偏好：显式明暗，或跟随系统。 */
export type ThemePreference = ThemeMode | 'system';

/** 主题偏好的持久化键，登录页 / 聊天页 / 通知窗口共用。 */
export const THEME_STORAGE_KEY = 'lingxi-theme';

/**
 * 归一化缓存里读到的偏好。
 *
 * <p>没存过、存了脏值都按「跟随系统」处理：没存过说明用户没表过态，此刻应当跟随系统，
 * 与 `index.html` 首帧脚本的口径必须一致，否则首次渲染会先按暗色再跳到系统色。</p>
 */
export function normalizeThemePreference(raw: string | null | undefined): ThemePreference {
  if (raw === 'light' || raw === 'dark') {
    return raw;
  }
  return 'system';
}

/** 偏好 + 系统明暗 → 实际渲染的明暗。 */
export function resolveTheme(preference: ThemePreference, systemDark: boolean): ThemeMode {
  if (preference === 'system') {
    return systemDark ? 'dark' : 'light';
  }
  return preference;
}

/**
 * 偏好 → 后端 `renderTheme` 的落库值。
 *
 * <p>后端只有 DARK/LIGHT 两档：跟随系统时存「此刻实际生效的那个」，不能反过来逼后端
 * 加一个 SYSTEM —— 那需要服务端枚举一起改，而库里这份只是跨设备基线，不是本机实时偏好。</p>
 */
export function toRenderTheme(preference: ThemePreference, systemDark: boolean): 'DARK' | 'LIGHT' {
  return resolveTheme(preference, systemDark) === 'dark' ? 'DARK' : 'LIGHT';
}
