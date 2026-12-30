/**
 * 后端枚举值的规范化与判定。
 *
 * 收敛原因：后端下发的枚举存在大小写不规范、前后空格的情况，
 * 此前各页面各自 `as 强转 + trim().toUpperCase() + includes 白名单`，
 * 同一逻辑抄了 3 遍且白名单分散。
 */

/**
 * 把任意输入规范化为受信任的枚举值。
 * 匹配失败返回 fallback，绝不把非法值强转后写进状态。
 */
export function normalizeEnum<T extends string>(
  raw: unknown,
  allowed: readonly T[],
  fallback?: T
): T | undefined {
  if (typeof raw !== 'string') return fallback;
  const normalized = raw.trim().toUpperCase() as T;
  return allowed.includes(normalized) ? normalized : fallback;
}

/** 会话权限档位（四档全可选；只读访问排第一，`/plan` 只是单轮快捷指令，不是档位） */
export const AGENT_PERMISSION_MODES = ['READ_ONLY_REVIEW', 'APPROVAL_REQUIRED', 'DELEGATED_APPROVAL', 'FULL_ACCESS'] as const;
export type AgentPermissionMode = (typeof AGENT_PERMISSION_MODES)[number];

export function normalizePermissionMode(
  raw: unknown,
  fallback?: AgentPermissionMode
): AgentPermissionMode | undefined {
  return normalizeEnum(raw, AGENT_PERMISSION_MODES, fallback);
}

/** 工作空间运行环境（对齐后端 WorkspaceType 枚举名） */
export const WORKSPACE_ENV_TYPES = ['SAND_BOX', 'LOCAL', 'NONE'] as const;
export type WorkspaceEnvType = (typeof WORKSPACE_ENV_TYPES)[number];

/** 思考深度预设档位：对应后端 ReasoningEffortPreset（小写字面量） */
export const REASONING_EFFORTS = ['none', 'low', 'medium', 'high', 'xhigh', 'max'] as const;
export type ReasoningEffortPreset = (typeof REASONING_EFFORTS)[number];
/** 思考深度值：预设档位或透传给模型端点的自定义强度字符串。 */
export type ReasoningEffort = ReasoningEffortPreset | (string & {});
/** 自定义思考强度的长度上限，与后端 `ReasoningEffortPlan.MAX_STRENGTH_LENGTH` 一致。 */
export const REASONING_EFFORT_MAX_LENGTH = 32;
/** UI 下拉/菜单里的「自定义…」哨兵值，仅用于切换输入态，绝不落库。 */
export const CUSTOM_REASONING_EFFORT = '__custom__';

export type ReasoningEffortInvalidReason = 'empty' | 'tooLong' | 'whitespace';

/** 是否命中预设思考强度档位（忽略大小写）。 */
export function isPresetReasoningEffort(raw: unknown): raw is ReasoningEffortPreset {
  if (typeof raw !== 'string') return false;
  const normalized = raw.trim().toLowerCase();
  return (REASONING_EFFORTS as readonly string[]).includes(normalized);
}

/** 是否为非空且不在预设列表里的自定义思考强度值。 */
export function isCustomReasoningEffort(raw: unknown): boolean {
  if (typeof raw !== 'string') return false;
  const trimmed = raw.trim();
  return trimmed.length > 0 && !isPresetReasoningEffort(trimmed);
}

/** 校验思考强度值是否合法（与后端 `ReasoningEffortPlan.invalidValueReason` 对齐）。 */
export function validateReasoningEffort(raw: unknown): ReasoningEffortInvalidReason | null {
  if (typeof raw !== 'string') return 'empty';
  const trimmed = raw.trim();
  if (!trimmed) return 'empty';
  if (trimmed.length > REASONING_EFFORT_MAX_LENGTH) return 'tooLong';
  for (let i = 0; i < trimmed.length; i += 1) {
    const code = trimmed.charCodeAt(i);
    if (/\s/.test(trimmed[i]) || code <= 0x1f || (code >= 0x7f && code <= 0x9f)) {
      return 'whitespace';
    }
  }
  return null;
}

/** 归一化思考深度：预设档位统一转小写；合法自定义强度原样保留；非法值回落 fallback。 */
export function normalizeReasoningEffort(raw: unknown, fallback?: ReasoningEffort): ReasoningEffort | undefined {
  if (typeof raw !== 'string') return fallback;
  const trimmed = raw.trim();
  if (!trimmed || validateReasoningEffort(trimmed) !== null) return fallback;
  const lower = trimmed.toLowerCase();
  return (REASONING_EFFORTS as readonly string[]).includes(lower) ? lower : trimmed;
}

/**
 * 全局字号档位：对应后端 `user_configs.font_scale`（大写四档）。
 *
 * <p>这里是档位枚举的**唯一真源**：渲染层（useFontScale）与配置层（userConfigStore）共用它，
 * 否则「设置页能选的档位」与「能渲染成倍数的档位」会各写一份、慢慢错开。
 * 排列顺序即设置页下拉的展示顺序（小 → 大）。</p>
 */
export const FONT_SCALE_PRESETS = ['SMALL', 'MEDIUM', 'LARGE', 'X_LARGE'] as const;
export type FontScalePreset = (typeof FONT_SCALE_PRESETS)[number];

/** 归一化字号档位：后端理论上只下发白名单内的值，识别不了回落 MEDIUM（默认档）。 */
export function normalizeFontScale(raw: unknown, fallback?: FontScalePreset): FontScalePreset | undefined {
  return normalizeEnum(raw, FONT_SCALE_PRESETS, fallback);
}

/**
 * 上下文窗口档位：对应后端 `user_configs.context_window`（小写字面量：256k/300k/512k/1m）。
 *
 * <p>这里是档位与输入预算的**唯一真源**：选择器渲染、store 落库、用量环的分母换算都走它，
 * 与后端 `ContextWindowPreset` 一一对应（256K = 262144 token 等）。排列顺序即菜单展示顺序。</p>
 */
export const CONTEXT_WINDOW_PRESETS = ['256k', '300k', '512k', '1m'] as const;
export type ContextWindowPreset = (typeof CONTEXT_WINDOW_PRESETS)[number];

/** 档位 → 单次模型请求的输入预算（token）；与后端 `ContextWindowPreset#tokens` 同值。 */
export const CONTEXT_WINDOW_TOKENS: Readonly<Record<ContextWindowPreset, number>> = {
  '256k': 256 * 1024,
  '300k': 300 * 1024,
  '512k': 512 * 1024,
  '1m': 1024 * 1024,
};

/** 归一化上下文窗口档位：后端未设置时已归一为 256k，识别不了也回落该默认档。 */
export function normalizeContextWindow(raw: unknown, fallback: ContextWindowPreset = '256k'): ContextWindowPreset {
  if (typeof raw !== 'string') return fallback;
  const normalized = raw.trim().toLowerCase() as ContextWindowPreset;
  return CONTEXT_WINDOW_PRESETS.includes(normalized) ? normalized : fallback;
}

/** 语音运行模式（朗读与语音输入共用）：对应后端 {@code TranscriptionMode}（CLOUD / LOCAL）。 */
export const TRANSCRIPTION_MODES = ['CLOUD', 'LOCAL'] as const;
export type TranscriptionMode = (typeof TRANSCRIPTION_MODES)[number];

/** 归一化语音运行模式：缺省或未知值一律回落 CLOUD，保持与历史云端行为一致。 */
export function normalizeTranscriptionMode(
  raw: unknown,
  fallback: TranscriptionMode = 'CLOUD'
): TranscriptionMode {
  return normalizeEnum(raw, TRANSCRIPTION_MODES, fallback) ?? fallback;
}

/**
 * 归一化工作空间类型。
 *
 * 契约来源：docs/frontend-backend-contract.md §5。
 * 后端 `WorkspaceType` **无 `@JsonValue`**、全局未配 `WRITE_ENUMS_USING_TO_STRING`，
 * Jackson 按 `name()` 输出枚举名 —— 取值为 **`SAND_BOX` / `LOCAL` / `NONE`**（非小写 `sandbox`）。
 * 该字段来自 `UserConfigVO.type`（`WorkspaceVO` 里根本没有 `type`）。
 *
 * 解析宽容度：`WorkspaceType.fromCode` 大小写不敏感，接受 `sandbox`/`sand_box`/`local`，
 * 故保留宽容解析；但识别不了时返回 **`null`**（不再兜底 `sandbox`）——
 * 「未知」与「沙箱」语义不同，兜底会误导用户对安全边界的判断。
 */
export function normalizeWorkspaceEnvType(raw: unknown): 'SAND_BOX' | 'LOCAL' | 'NONE' | null {
  if (typeof raw !== 'string') return null;
  const normalized = raw.trim().toLowerCase().replace(/_/g, '');
  if (normalized === 'sandbox') return 'SAND_BOX';
  if (normalized === 'local') return 'LOCAL';
  if (normalized === 'none') return 'NONE';
  return null;
}

/** 设置弹窗 Tab */
export const SETTINGS_TABS = ['general', 'personalization', 'plugins', 'models', 'compaction', 'agents', 'mcp', 'skills', 'browser', 'git', 'teams', 'data', 'security', 'remote', 'about'] as const;
export type SettingsTabKey = (typeof SETTINGS_TABS)[number];

export function normalizeSettingsTab(raw: unknown, fallback: SettingsTabKey = 'general'): SettingsTabKey {
  if (typeof raw !== 'string') return fallback;
  const normalized = raw.trim().toLowerCase() as SettingsTabKey;
  return SETTINGS_TABS.includes(normalized) ? normalized : fallback;
}

/* ------------------------------------------------------------------ */
/* 计划状态                                                             */
/* ------------------------------------------------------------------ */

/** 计划书已被用户批准 */
const PLAN_APPROVED_STATUSES = ['APPROVED'] as const;

export function isPlanApproved(status?: string | null): boolean {
  if (!status) return false;
  const normalized = status.trim().toUpperCase();
  return (PLAN_APPROVED_STATUSES as readonly string[]).includes(normalized);
}

