import type {PreviewPanelContentOwner} from './contract';
import {is3DModelPath, PLUGIN_ID} from './host';

/**
 * `preview.panel.content` 链式槽位的选择器。
 *
 * <p>命中返回认领标记，未命中返回 `null`：宿主把「非 null」一律视为命中，
 * 返回 `false` 会让所有非 3D 标签（markdown、图片、计划、新标签页）都被认领成空占位。</p>
 */
export function selectModelContent(owner: PreviewPanelContentOwner): 'model' | null {
  if (owner.kind === 'plugin' && owner.tab?.pluginId === PLUGIN_ID) return 'model';
  if (owner.kind === 'file' && is3DModelPath(owner.tab?.address || owner.tab?.title)) return 'model';
  return null;
}
