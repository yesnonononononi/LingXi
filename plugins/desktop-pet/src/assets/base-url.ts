/**
 * 桌宠插件资产 URL 的唯一基址真源。
 *
 * <p>全插件源码中仅此处允许出现 `lx-plugin://` 协议前缀，
 * 其它模块一律通过 {@link resolveAssetUrl} 解析资产地址。</p>
 */

const PLUGIN_ASSET_BASE = 'lx-plugin://desktop-pet/assets/live2d/';

/**
 * 将相对资产路径或旧协议路径归一化为插件运行期可加载的资产 URL。
 */
export function resolveAssetUrl(raw: string): string {
  const trimmed = String(raw ?? '').trim();
  if (!trimmed) return '';
  const withoutScheme = trimmed.replace(/^[a-z][a-z0-9+.-]*:\/\/(?:desktop-pet\/(?:assets\/)?)?/i, '');
  const normalized = withoutScheme.replace(/^\/+/, '').replace(/^assets\/live2d\//, '').replace(/^live2d\//, '');
  if (!normalized) return '';
  return `${PLUGIN_ASSET_BASE}${normalized}`;
}

/**
 * 返回指定子目录的资产前缀（如 `pet-v3/`、`pet-poses/`）。
 */
export function resolveAssetBase(subdir: string): string {
  const clean = String(subdir ?? '').replace(/^\/+|\/+$/g, '');
  return clean ? `${PLUGIN_ASSET_BASE}${clean}/` : PLUGIN_ASSET_BASE;
}
