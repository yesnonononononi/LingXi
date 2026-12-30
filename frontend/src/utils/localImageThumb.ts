/**
 * 正文里本地图片的缩略地址。
 *
 * <p>图片字节只能由主进程读盘（渲染进程拿不到 `file://`），所以每张图都是一次
 * `file-preview:read`。正文重渲染很频繁，每次都现读会把流式渲染拖垮，因此在路径上做一层
 * blob URL 缓存；上限见 {@link MAX_CACHED}，淘汰时立刻 revoke —— URL 的主人只有这个缓存，
 * 组件不持有，谁建谁撤的账才对得上。</p>
 *
 * <p>失败不缓存：图片可能是刚被写出来的，下一次渲染重试比永久记住一次失败更符合预期。</p>
 */
import {createLocalId} from './ids';

/** 缓存的图片上限：正文里同时存在的图通常个位数，12 够用且内存可控。 */
const MAX_CACHED = 12;

/** path → blob URL（Map 的插入顺序就是 LRU 顺序，命中时重排）。 */
const urls = new Map<string, string>();

/** path → 进行中的读取：同一张图在一屏里出现多次只读一次盘。 */
const pending = new Map<string, Promise<string | undefined>>();

/**
 * 同步读取已缓存的本地图片 blob URL；命中时刷新 LRU 顺序，避免虚拟滚动重挂历史消息时
 * 还要经过一次微任务才回填 src 导致 `img:not([src])` 先塌陷为 0px 再撑高。
 */
export function getCachedLocalImageUrl(path: string): string | undefined {
  const cached = urls.get(path);
  if (cached) {
    urls.delete(path);
    urls.set(path, cached);
  }
  return cached;
}

/**
 * 取一张本地图片的可显示地址。
 *
 * @param path 本机绝对路径（来自渲染期写入的 `data-local-file-path`）
 * @returns blob URL；读不到或不是图片时为 undefined（调用方据此显示占位）
 */
export async function resolveLocalImageUrl(path: string): Promise<string | undefined> {
  const cached = getCachedLocalImageUrl(path);
  if (cached) return cached;
  const inflight = pending.get(path);
  if (inflight) return inflight;
  const task = load(path).finally(() => pending.delete(path));
  pending.set(path, task);
  return task;
}

/** 真正读盘并建 URL。 */
async function load(path: string): Promise<string | undefined> {
  const previewFile = window.desktopAPI?.previewFile;
  if (!previewFile) return undefined;
  try {
    const result = await previewFile({path, watchKey: createLocalId('chat-image'), watch: false});
    if (!result.ok || result.data.kind !== 'image') return undefined;
    const raw = result.data.bytes;
    const bytes = raw instanceof Uint8Array ? raw : new Uint8Array(raw as unknown as ArrayLike<number>);
    const url = URL.createObjectURL(new Blob([bytes.slice()], {type: result.data.mime}));
    remember(path, url);
    return url;
  } catch {
    return undefined;
  }
}

/** 写入缓存并守住上限：最久未用的先撤 URL 再丢键。 */
function remember(path: string, url: string): void {
  urls.set(path, url);
  while (urls.size > MAX_CACHED) {
    const oldest = urls.keys().next().value;
    if (oldest === undefined) break;
    const stale = urls.get(oldest);
    urls.delete(oldest);
    if (stale) URL.revokeObjectURL(stale);
  }
}
