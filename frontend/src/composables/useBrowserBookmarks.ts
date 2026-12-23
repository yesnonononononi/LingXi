import {computed} from 'vue';
import {useUserConfigStore} from '../stores/userConfigStore';
import {resolveCollectTitle} from '../types/collectUrl';
import type {CollectUrl} from '../types/collectUrl';

/**
 * 网址收藏：列表存在后端 {@code settings.json} 的 {@code browser.collectUrls}，
 * 经 {@link useUserConfigStore} 读写 —— 不再落 localStorage，收藏随设置一起备份、多窗口自动对齐。
 *
 * <p>每次收藏/取消收藏都算出完整列表整表提交：后端不做增量合并，本层也不维护第二份状态。</p>
 */
export function useBrowserBookmarks() {
  const store = useUserConfigStore();
  const bookmarks = computed<CollectUrl[]>(() => store.collectUrls);

  /** 乐观更新在 store 内同步完成，落库失败时 store 回滚到写前列表。 */
  const persist = (list: CollectUrl[]): void => {
    void store.saveCollectUrls(list);
  };

  const isBookmarked = (url: string): boolean => {
    const normalized = url.trim();
    if (!normalized) return false;
    return bookmarks.value.some(item => item.url === normalized);
  };

  const toggleBookmark = (entry: {url: string; title?: string; favicon?: string}): boolean => {
    const url = entry.url.trim();
    if (!url) return false;
    if (isBookmarked(url)) {
      persist(bookmarks.value.filter(item => item.url !== url));
      return false;
    }
    const favicon = entry.favicon?.trim();
    const next: CollectUrl = {
      url,
      title: resolveCollectTitle(url, entry.title),
      ...(favicon ? {favicon} : {}),
      createdAt: Date.now(),
    };
    persist([next, ...bookmarks.value]);
    return true;
  };

  const removeBookmark = (url: string): void => {
    if (!isBookmarked(url)) return;
    persist(bookmarks.value.filter(item => item.url !== url));
  };

  /** 页面加载出新标题/图标时补全已收藏的那条；内容没变就不发请求。 */
  const updateBookmarkMeta = (entry: {url: string; title?: string; favicon?: string}): void => {
    const url = entry.url.trim();
    if (!url) return;
    const index = bookmarks.value.findIndex(item => item.url === url);
    if (index < 0) return;
    const current = bookmarks.value[index];
    const nextFavicon = entry.favicon?.trim() || current.favicon;
    const nextTitle = entry.title?.trim() ? resolveCollectTitle(url, entry.title) : current.title;
    if (nextFavicon === current.favicon && nextTitle === current.title) return;
    const updated = [...bookmarks.value];
    updated[index] = {...current, title: nextTitle, favicon: nextFavicon};
    persist(updated);
  };

  return {
    bookmarks,
    isBookmarked,
    toggleBookmark,
    removeBookmark,
    updateBookmarkMeta,
  };
}
