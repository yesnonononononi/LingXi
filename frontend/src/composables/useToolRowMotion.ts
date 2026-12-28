import {ref} from 'vue';

export type ToolRowMotion = 'expand' | 'blur' | 'slide' | 'none';

export const TOOL_ROW_MOTION_STORAGE_KEY = 'lingxi.toolRowMotion';
export const DEFAULT_TOOL_ROW_MOTION: ToolRowMotion = 'expand';

/** 工具行入场动效选项；顺序即通用设置页下拉框里的展示顺序。 */
export const TOOL_ROW_MOTION_OPTIONS: readonly { value: ToolRowMotion; labelKey: string }[] = Object.freeze([
  { value: 'expand', labelKey: 'settings.general.toolRowMotionExpand' },
  { value: 'blur', labelKey: 'settings.general.toolRowMotionBlur' },
  { value: 'slide', labelKey: 'settings.general.toolRowMotionSlide' },
  { value: 'none', labelKey: 'settings.general.toolRowMotionNone' },
]);

const VALID_MOTIONS = new Set<string>(TOOL_ROW_MOTION_OPTIONS.map(option => option.value));

export function normalizeToolRowMotion(raw: unknown): ToolRowMotion {
  return typeof raw === 'string' && VALID_MOTIONS.has(raw)
    ? (raw as ToolRowMotion)
    : DEFAULT_TOOL_ROW_MOTION;
}

export function readToolRowMotion(): ToolRowMotion {
  try {
    if (typeof localStorage === 'undefined') return DEFAULT_TOOL_ROW_MOTION;
    return normalizeToolRowMotion(localStorage.getItem(TOOL_ROW_MOTION_STORAGE_KEY));
  } catch {
    return DEFAULT_TOOL_ROW_MOTION;
  }
}

export function applyToolRowMotion(mode: ToolRowMotion): void {
  if (typeof document === 'undefined' || !document.documentElement) return;
  document.documentElement.dataset.toolRowMotion = mode;
}

const currentMotion = ref<ToolRowMotion>(readToolRowMotion());

export function writeToolRowMotion(mode: ToolRowMotion): ToolRowMotion {
  const normalized = normalizeToolRowMotion(mode);
  currentMotion.value = normalized;
  applyToolRowMotion(normalized);
  try {
    if (typeof localStorage !== 'undefined') {
      localStorage.setItem(TOOL_ROW_MOTION_STORAGE_KEY, normalized);
    }
  } catch {
    // 隐私模式或存储受限时静默忽略，保留内存态与 DOM 属性生效。
  }
  return normalized;
}

export function initToolRowMotion(): ToolRowMotion {
  const mode = readToolRowMotion();
  currentMotion.value = mode;
  applyToolRowMotion(mode);
  return mode;
}

export function useToolRowMotion() {
  return {
    motion: currentMotion,
    options: TOOL_ROW_MOTION_OPTIONS,
    setMotion: writeToolRowMotion,
  };
}
