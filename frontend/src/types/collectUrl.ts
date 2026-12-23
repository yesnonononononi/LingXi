/**
 * 网址收藏条目：对应后端 {@code settings.json} 的 {@code browser.collectUrls} 与
 * {@code UserConfigVO.collectUrls}，即右侧栏网页面板的书签。
 */
export interface CollectUrl {
  url: string;
  title: string;
  favicon?: string;
  /** 收藏时间（epoch 毫秒）；只作展示，不参与排序。 */
  createdAt: number;
}

/** 旧版把书签放在 localStorage 的键；迁移进设置行后清掉，避免重复导入。 */
const LEGACY_STORAGE_KEY = 'lingxi-browser-bookmarks';

function trimToEmpty(raw: unknown): string {
  return typeof raw === 'string' ? raw.trim() : '';
}

/** 标题缺失时回退到主机名：列表里只显示一串地址，比显示站点名难认得多。 */
export function resolveCollectTitle(url: string, title?: string): string {
  const trimmed = trimToEmpty(title);
  if (trimmed) return trimmed;
  try {
    return new URL(url).host || url;
  } catch {
    return url;
  }
}

/** 归一后端下发的列表：空地址剔除、按 url 去重（保留先出现的一条）、补齐标题回退。 */
export function normalizeCollectUrls(raw?: Partial<CollectUrl>[] | null): CollectUrl[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const cleaned: CollectUrl[] = [];
  for (const item of raw) {
    const url = trimToEmpty(item?.url);
    if (!url || seen.has(url)) continue;
    seen.add(url);
    const favicon = trimToEmpty(item?.favicon);
    cleaned.push({
      url,
      title: resolveCollectTitle(url, item?.title),
      ...(favicon ? {favicon} : {}),
      createdAt: typeof item?.createdAt === 'number' && Number.isFinite(item.createdAt) ? item.createdAt : 0,
    });
  }
  return cleaned;
}

/** 读旧版 localStorage 里的书签（仅供一次性迁移）；环境不支持或数据损坏时返回空列表。 */
export function readLegacyCollectUrls(): CollectUrl[] {
  try {
    if (typeof localStorage === 'undefined') return [];
    const raw = localStorage.getItem(LEGACY_STORAGE_KEY);
    if (!raw) return [];
    return normalizeCollectUrls(JSON.parse(raw) as Partial<CollectUrl>[]);
  } catch {
    return [];
  }
}

/** 迁移成功后清掉旧键；删不掉时留着也不会覆盖用户之后的改动（迁移只在设置行为空时触发）。 */
export function clearLegacyCollectUrls(): void {
  try {
    if (typeof localStorage === 'undefined') return;
    localStorage.removeItem(LEGACY_STORAGE_KEY);
  } catch {
    // localStorage 不可用的场景（隐私模式等）本就写不进数据，忽略
  }
}
