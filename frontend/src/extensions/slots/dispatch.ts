import type {Component} from 'vue';
import type {SlotKind} from './contract';

/** 注册表内部保存的标准化槽位条目。 */
export interface StoredSlotEntry {
  readonly slot: string;
  readonly kind: SlotKind;
  /** 规范化唯一键，格式为 `pluginId/localId`（内置为 `host/localId`）。 */
  readonly key: string;
  readonly pluginId: string;
  readonly order: number;
  readonly priority: number;
  /** 单调递增注册序号，保证同 order/priority 时按注册顺序稳定排序。 */
  readonly seq: number;
  readonly entryKey?: string;
  readonly label?: string;
  readonly iconPath?: string;
  readonly select?: (owner: never) => unknown;
  readonly component: Component;
  /** 渲染期抛错退位标记；退位后保留记录用于诊断，但不再参与渲染。 */
  abdicated: boolean;
}

/** `single` 槽位的解析结果。 */
export type SingleResolution =
  | { readonly status: 'default' }
  | { readonly status: 'selected'; readonly entry: StoredSlotEntry }
  | { readonly status: 'conflict'; readonly candidates: readonly StoredSlotEntry[] };

/** `chain` 槽位的匹配结果。 */
export interface ChainMatchResult {
  readonly entry: StoredSlotEntry;
  readonly matched: unknown;
}

/** 规范化贡献键为 `pluginId/localId`。 */
export function normalizeContributionKey(rawKey: string, pluginId: string): string {
  const trimmed = rawKey.trim();
  if (!trimmed) {
    throw new Error(`插件贡献缺少有效 key: pluginId=${pluginId}`);
  }
  return trimmed.includes('/') ? trimmed : `${pluginId}/${trimmed}`;
}

/**
 * 解析 `single` 槽位生效项：
 * 1. 缺省或全部退位时回落内置默认（`default`）；
 * 2. 存在多个外部候选且未指定权威选择时暴露 `conflict` 并回落内置，禁止静默后写覆盖。
 */
export function resolveSingleEntry(
  entries: readonly StoredSlotEntry[],
  selectedKey?: string,
): SingleResolution {
  const live = entries.filter(entry => !entry.abdicated);
  if (live.length === 0 || selectedKey === 'host/default') {
    return { status: 'default' };
  }
  if (selectedKey) {
    const chosen = live.find(entry => entry.key === selectedKey);
    if (chosen) {
      return { status: 'selected', entry: chosen };
    }
  }
  if (live.length === 1) {
    return { status: 'selected', entry: live[0] };
  }
  return { status: 'conflict', candidates: live };
}

/** 解析 `list` 槽位：按 `order` 升序 + 注册序稳定排列。 */
export function resolveListEntries(entries: readonly StoredSlotEntry[]): readonly StoredSlotEntry[] {
  return entries
    .filter(entry => !entry.abdicated)
    .sort((a, b) => a.order - b.order || a.seq - b.seq);
}

/** 解析 `keyed` 槽位：按 `entryKey` 精确分派。 */
export function resolveKeyedEntry(
  entries: readonly StoredSlotEntry[],
  entryKey: string,
): StoredSlotEntry | undefined {
  return entries.find(entry => !entry.abdicated && entry.entryKey === entryKey);
}

/** `chain` 命中判定：`null` / `undefined` / `false` 都是「没抢」，其余（含空字符串与对象）算命中。 */
function isChainMatch(matched: unknown): boolean {
  return matched !== null && matched !== undefined && matched !== false;
}

/** 解析 `chain` 槽位：按 `priority` 降序（越大越先）执行纯选择器，首个命中者胜出。 */
export function resolveChainMatch<Owner extends object>(
  entries: readonly StoredSlotEntry[],
  owner: Owner,
  onSelectError?: (entry: StoredSlotEntry, error: unknown) => void,
): ChainMatchResult | undefined {
  const ordered = [...entries]
    .filter(entry => !entry.abdicated)
    .sort((a, b) => b.priority - a.priority || a.seq - b.seq);

  for (const entry of ordered) {
    if (!entry.select) continue;
    try {
      const matched = entry.select(owner as never);
      if (isChainMatch(matched)) {
        return { entry, matched };
      }
    } catch (err) {
      if (onSelectError) {
        onSelectError(entry, err);
      } else {
        console.error(`[slots] chain 选择器异常: slot=${entry.slot}, key=${entry.key}`, err);
      }
    }
  }
  return undefined;
}

/** 解析 `hoc` 槽位：过滤匹配 `entryKey` 的包裹层并按 `order` 升序排列（最先注册的包在最外层）。 */
export function resolveHocEntries(
  entries: readonly StoredSlotEntry[],
  entryKey?: string,
): readonly StoredSlotEntry[] {
  return entries
    .filter(entry => !entry.abdicated && (!entry.entryKey || entry.entryKey === entryKey))
    .sort((a, b) => a.order - b.order || a.seq - b.seq);
}
