import {computed, onBeforeUnmount, onMounted, ref} from 'vue';
import {THEME_STORAGE_KEY, type ThemeMode, type ThemePreference, useTheme} from '../../../composables/useTheme';
import {toRenderTheme} from '../../../composables/themePreference';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {isDesktopApp, resolveBackendOrigin} from '../../../utils/apiConfig';
import {switchRemoteBackend} from '../../../utils/remoteBackend';
import type {FontScalePreset} from '../../../utils/enum';
import {FONT_SCALE_PRESETS, normalizeFontScale} from '../../../utils/enum';
import type {LocalePreference} from '../../../i18n';
import {useI18n} from '../../../i18n';
import {
    DEFAULT_SOUND_ID,
    playNotificationSound,
    readSoundPreference,
    type SoundId,
    writeSoundPreference,
} from '../../../notification/sound';
import {
    type BackgroundFit,
    DEFAULT_BACKGROUND_SCRIM,
    MAX_BACKGROUND_SCRIM,
    MIN_BACKGROUND_SCRIM,
    useBackgroundPreference,
} from '../../../composables/useBackgroundPreference';
import {type ToolRowMotion, useToolRowMotion} from '../../../composables/useToolRowMotion';
import {toast} from '../../../composables/useToast';

/** 主页背景填充方式选项；顺序即设置页里的展示顺序。 */
const BACKGROUND_FIT_OPTIONS: { value: BackgroundFit; labelKey: string }[] = [
  { value: 'cover', labelKey: 'settings.general.backgroundFitCover' },
  { value: 'contain', labelKey: 'settings.general.backgroundFitContain' },
];

/** 音效 id 与文案键的映射；顺序即设置页里的展示顺序（静音在最前）。 */
const SOUND_LABEL_KEYS: { id: SoundId; labelKey: string }[] = [
  { id: 'none', labelKey: 'settings.general.soundNone' },
  { id: 'chime', labelKey: 'settings.general.soundChime' },
  { id: 'marimba', labelKey: 'settings.general.soundMarimba' },
  { id: 'bell', labelKey: 'settings.general.soundBell' },
  { id: 'pop', labelKey: 'settings.general.soundPop' },
];

/**
 * 字号档位与文案键的映射。
 *
 * <p>档位顺序直接取 {@link FONT_SCALE_PRESETS}（枚举的单一真源），这里只补文案键，
 * 避免「设置页有四档、渲染层只认三档」这类静默错位。</p>
 */
const FONT_SCALE_LABEL_KEYS: Readonly<Record<FontScalePreset, string>> = Object.freeze({
  SMALL: 'settings.general.fontScaleSmall',
  MEDIUM: 'settings.general.fontScaleMedium',
  LARGE: 'settings.general.fontScaleLarge',
  X_LARGE: 'settings.general.fontScaleXLarge',
});

/**
 * 通用设置页。
 *
 * <p>沙箱相关设置（执行环境、沙箱服务、工作空间权限、工具权限）已迁到安全中心，
 * 见 `useSandboxSettings` —— 它们的语义是隔离策略，不属于「通用」。</p>
 */
export function useGeneralTab() {
  const userConfig = useUserConfigStore();
  const { t, preference, setPreference } = useI18n();

  // 主题设置：偏好（含跟随系统）就是 useTheme 里那一份，本页不再另存镜像；
  // 落库走 userConfigStore（后端只有 DARK/LIGHT，跟前端偏好不是同一套语义）
  const {themePreference, isSystemDark, setTheme, transitionTheme} = useTheme();
  const themeMode = themePreference;

  // 语言设置：偏好与持久化在 i18n 单例，此处仅提供下拉所需的响应式选项
  const isLanguageOpen = ref(false);
  // 提示音下拉的展开态与语言下拉同层管理，点空白处一起收起
  const isSoundOpen = ref(false);
  // 字号下拉的展开态同上（四个下拉互斥展开，避免叠成一坨）
  const isFontScaleOpen = ref(false);
  const languageOptions = computed<{ value: LocalePreference; label: string }[]>(() => [
    { value: 'system', label: t('settings.general.langSystem') },
    { value: 'zh-CN', label: t('settings.general.langZh') },
    { value: 'en-US', label: t('settings.general.langEn') },
  ]);
  const currentLanguageLabel = computed(
    () => languageOptions.value.find(o => o.value === preference.value)?.label
      ?? t('settings.general.langSystem'),
  );

  const handleSelectLanguage = (value: LocalePreference) => {
    isLanguageOpen.value = false;
    setPreference(value);
  };

  const toggleLanguageDropdown = (e?: Event) => {
    e?.stopPropagation();
    isLanguageOpen.value = !isLanguageOpen.value;
    if (isLanguageOpen.value) isSoundOpen.value = false;
  };

  const closeGeneralDropdowns = () => {
    isLanguageOpen.value = false;
    isSoundOpen.value = false;
    isBackgroundOpen.value = false;
    isFontScaleOpen.value = false;
  };

  const handleDocumentClick = (e: MouseEvent) => {
    const target = e.target as HTMLElement | null;
    // 本页的下拉都挂这个类名：点在任一触发器/面板内就不收起，点别处统一关掉
    if (!target?.closest('.general-dropdown-container')) {
      closeGeneralDropdowns();
    }
  };

  /**
   * 选择主题偏好。
   *
   * <p>「跟随系统」是一份**持续生效**的偏好（缓存里存字符串 `system`），不再当场折算成某个
   * 明暗值 —— 折算会让它变成「点一次跟随一次」，系统之后切明暗就不跟了。</p>
   */
  const handleSelectTheme = (mode: ThemePreference, event?: MouseEvent) => {
    const origin = event ? { x: event.clientX, y: event.clientY } : undefined;
    transitionTheme(mode, origin);
    // 后端只有 DARK/LIGHT 两档：存「此刻实际生效的那个」，跟随系统不落库成 SYSTEM
    const persisted = toRenderTheme(mode, isSystemDark.value);
    void userConfig.patch('renderTheme', persisted, { renderTheme: persisted });
  };

  // 字号设置：store 是后端真源，渲染应用在 store 内部单向驱动（useFontScale），
  // 本页只负责「把用户选的档位交给 store」，不自己写 --lx-font-scale（否则回滚路径会漏）。
  const fontScaleOptions = computed<{ value: FontScalePreset; label: string }[]>(() =>
    FONT_SCALE_PRESETS.map(preset => ({ value: preset, label: t(FONT_SCALE_LABEL_KEYS[preset]) })),
  );
  const fontScaleValue = computed<FontScalePreset>(() => userConfig.fontScale);
  const currentFontScaleLabel = computed(
    () => fontScaleOptions.value.find(option => option.value === fontScaleValue.value)?.label
      ?? t(FONT_SCALE_LABEL_KEYS.MEDIUM),
  );
  /** 未载入完成或正在保存时禁用下拉（连点会打出并发请求）。 */
  const fontScaleDisabled = computed(() => userConfig.fontScalePending);

  const toggleFontScaleDropdown = (e?: Event) => {
    e?.stopPropagation();
    isFontScaleOpen.value = !isFontScaleOpen.value;
    if (isFontScaleOpen.value) {
      isLanguageOpen.value = false;
      isSoundOpen.value = false;
      isBackgroundOpen.value = false;
    }
  };

  /**
   * 选择字号档位：乐观更新 + 落库 + 失败回滚全部在 store.patch 内完成，
   * 渲染由 store 驱动（成功与回滚都会立即反映到 --lx-font-scale）。
   * @param preset 目标档位
   */
  const handleSelectFontScale = async (preset: FontScalePreset): Promise<void> => {
    isFontScaleOpen.value = false;
    const normalized = normalizeFontScale(preset, 'MEDIUM') ?? 'MEDIUM';
    await userConfig.patch('fontScale', normalized, { fontScale: normalized });
  };

  // 桌面宿主行为：设置页只负责把用户选的值交给 store，宿主同步在 store 内单向驱动。
  const isDesktop = isDesktopApp();
  const keepAwake = computed<boolean>(() => userConfig.keepAwake);
  const hideOnClose = computed<boolean>(() => userConfig.hideOnClose);
  const keepAwakePending = computed<boolean>(() => userConfig.keepAwakePending);
  const hideOnClosePending = computed<boolean>(() => userConfig.hideOnClosePending);

  const handleToggleKeepAwake = async (value: boolean): Promise<void> => {
    const ok = await userConfig.patch('keepAwake', value, {keepAwake: value});
    if (!ok) toast(t('config.saveFailed'), 'danger');
  };

  const handleToggleHideOnClose = async (value: boolean): Promise<void> => {
    const ok = await userConfig.patch('hideOnClose', value, {hideOnClose: value});
    if (!ok) toast(t('config.saveFailed'), 'danger');
  };

  onMounted(async () => {
    // 配置真值统一由 store 载入；本机没表过态才采纳服务端偏好（首屏已经按本地偏好渲染过了）。
    // 存了 'system' 也算表过态：跟随系统是件持续生效的事，不能被服务端的固定明暗覆盖。
    const savedLocally = localStorage.getItem(THEME_STORAGE_KEY);
    if (await userConfig.load()) {
      const remote: ThemeMode = userConfig.renderTheme === 'DARK' ? 'dark' : 'light';
      if (!savedLocally) {
        setTheme(remote);
      }
    }

    window.addEventListener('click', handleDocumentClick);
  });

  onBeforeUnmount(() => {
    window.removeEventListener('click', handleDocumentClick);
  });

  // 后端服务地址配置 (桌面客户端 / 局域网 / 远程直连)
  // 改址与顶栏切换走同一条链路：认领地址 → 写地址 → 清内存凭证 → 重载。
  // 只写 localStorage 的话，顶栏的当前后端、内存凭证与既有连接都还停在旧地址上。
  const apiBaseUrl = ref(resolveBackendOrigin());

  const handleSaveApiUrl = (): void => {
    void switchRemoteBackend(apiBaseUrl.value);
  };

  // 重置即回到本档位默认后端：地址留空，重载后由 resolveBackendOrigin 落到 defaultBackendOrigin。
  const handleResetApiUrl = (): void => {
    void switchRemoteBackend('');
  };

  // 通知提示音：偏好只在本机，不进后端配置（与主题、语言同属「这台机器的听感」）
  const soundPref = ref<SoundId>(readSoundPreference());
  const soundOptions = SOUND_LABEL_KEYS;
  const currentSoundLabel = computed(
    () => t(SOUND_LABEL_KEYS.find(o => o.id === soundPref.value)?.labelKey
      ?? SOUND_LABEL_KEYS.find(o => o.id === DEFAULT_SOUND_ID)!.labelKey),
  );

  const toggleSoundDropdown = (e?: Event) => {
    e?.stopPropagation();
    isSoundOpen.value = !isSoundOpen.value;
    if (isSoundOpen.value) isLanguageOpen.value = false;
  };

  const handleSelectSound = (id: SoundId) => {
    soundPref.value = id;
    isSoundOpen.value = false;
    writeSoundPreference(id);
    // 选中即试听：改完不用等到真的跑一轮任务才知道是什么声
    playNotificationSound(id);
  };

  // 流式工具行入场动效：本机视觉偏好（与主题 / 提示音同类），即时同步到根元素 data-tool-row-motion。
  const {motion: toolRowMotion, options: toolRowMotionOptions, setMotion: setToolRowMotion} = useToolRowMotion();
  const handleSelectToolRowMotion = (mode: ToolRowMotion): void => {
    setToolRowMotion(mode);
  };

  // 主页背景：外观偏好，只在本机（与主题 / 语言 / 提示音同属「这台机器长什么样」）。
  // 状态与 DOM 写入全部在 useBackgroundPreference 里，本页只做控件绑定。
  const {
    preference: backgroundPreference,
    imageUrl: backgroundImageUrl,
    hasBackground,
    pickImage: pickBackgroundImage,
    clear: clearBackground,
    setFit: setBackgroundFit,
    setScrim: setBackgroundScrim,
  } = useBackgroundPreference();
  const isBackgroundPicking = ref(false);
  /** 背景选择器下拉的展开态（与语言/提示音同层管理，点空白处一起收起）。 */
  const isBackgroundOpen = ref(false);
  const backgroundFitOptions = BACKGROUND_FIT_OPTIONS;
  /** 选择器上显示的当前值：无背景 = 默认背景，有背景 = 文件名（由模板截断）。 */
  const backgroundCurrentLabel = computed<string>(() =>
    hasBackground.value && backgroundPreference.value
      ? backgroundPreference.value.fileName
      : t('settings.general.backgroundDefault'),
  );

  const toggleBackgroundDropdown = (e?: Event): void => {
    e?.stopPropagation();
    isBackgroundOpen.value = !isBackgroundOpen.value;
    if (isBackgroundOpen.value) {
      isLanguageOpen.value = false;
      isSoundOpen.value = false;
    }
  };
  /** 滑杆用百分数（0–100），内部状态是 0–1。 */
  const backgroundScrimPercent = computed<number>(() => {
    const scrim = backgroundPreference.value?.scrim ?? DEFAULT_BACKGROUND_SCRIM;
    return Math.round(scrim * 100);
  });

  const handlePickBackground = async (): Promise<void> => {
    if (isBackgroundPicking.value) return;
    isBackgroundPicking.value = true;
    isBackgroundOpen.value = false;
    try {
      await pickBackgroundImage();
    } finally {
      isBackgroundPicking.value = false;
    }
  };

  const handleClearBackground = async (): Promise<void> => {
    isBackgroundOpen.value = false;
    await clearBackground();
  };

  /** 选择器里的「默认背景」项：等价于清除当前背景。 */
  const handleSelectDefaultBackground = async (): Promise<void> => {
    await handleClearBackground();
  };

  const handleSelectBackgroundFit = (fit: BackgroundFit): void => {
    setBackgroundFit(fit);
  };

  const handleBackgroundScrimInput = (event: Event): void => {
    const target = event.target as HTMLInputElement | null;
    if (!target) return;
    const percent = Number(target.value);
    if (!Number.isFinite(percent)) return;
    const clampedPercent = Math.min(MAX_BACKGROUND_SCRIM * 100, Math.max(MIN_BACKGROUND_SCRIM * 100, percent));
    setBackgroundScrim(clampedPercent / 100);
  };

  return {
    themeMode,
    isLanguageOpen,
    languageOptions,
    currentLanguageLabel,
    handleSelectLanguage,
    isFontScaleOpen,
    fontScaleOptions,
    fontScaleValue,
    currentFontScaleLabel,
    fontScaleDisabled,
    toggleFontScaleDropdown,
    handleSelectFontScale,
    isDesktop,
    keepAwake,
    hideOnClose,
    keepAwakePending,
    hideOnClosePending,
    handleToggleKeepAwake,
    handleToggleHideOnClose,
    apiBaseUrl,
    handleSaveApiUrl,
    handleResetApiUrl,
    toggleLanguageDropdown,
    closeGeneralDropdowns,
    handleSelectTheme,
    soundPref,
    soundOptions,
    currentSoundLabel,
    isSoundOpen,
    toggleSoundDropdown,
    handleSelectSound,
    toolRowMotion,
    toolRowMotionOptions,
    handleSelectToolRowMotion,
    backgroundPreference,
    backgroundImageUrl,
    hasBackground,
    isBackgroundPicking,
    isBackgroundOpen,
    backgroundCurrentLabel,
    toggleBackgroundDropdown,
    handleSelectDefaultBackground,
    backgroundFitOptions,
    backgroundScrimPercent,
    handlePickBackground,
    handleClearBackground,
    handleSelectBackgroundFit,
    handleBackgroundScrimInput,
  };
}
