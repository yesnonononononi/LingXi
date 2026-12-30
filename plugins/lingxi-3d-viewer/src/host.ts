import type {PluginCtx} from './contract';
import {t} from './i18n';

export const PLUGIN_ID = 'lingxi-3d-viewer';

/** 24x24 描边立方体图标路径，供标签栏与新标签卡片复用。 */
export const MODEL_3D_ICON =
  'M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3zm0 9l8-4.5M12 12v9M12 12L4 7.5';

export const SUPPORTED_3D_EXTENSIONS = ['.glb', '.gltf', '.fbx', '.obj', '.stl'] as const;

let currentHostContext: PluginCtx | null = null;
let tabSequence = 0;

export function bindHostContext(ctx: PluginCtx): void {
  currentHostContext = ctx;
}

export function releaseHostContext(): void {
  currentHostContext = null;
}

export function useHostContext(): PluginCtx {
  if (!currentHostContext) {
    throw new Error('lingxi-3d-viewer 插件尚未激活');
  }
  return currentHostContext;
}

export function getFileName(path: string): string {
  const normalized = path.replace(/\\/g, '/').replace(/\/+$/, '');
  const idx = normalized.lastIndexOf('/');
  return idx >= 0 ? normalized.slice(idx + 1) : normalized;
}

export function getFileExtension(nameOrPath: string): string {
  const clean = nameOrPath.split(/[?#]/, 1)[0] ?? '';
  const dot = clean.lastIndexOf('.');
  return dot >= 0 ? clean.slice(dot).toLowerCase() : '';
}

export function is3DModelPath(path?: string | null): boolean {
  if (!path) return false;
  const ext = getFileExtension(path);
  return (SUPPORTED_3D_EXTENSIONS as readonly string[]).includes(ext);
}

/** 在预览面板新建一页 3D 查看/编辑标签。 */
export function createModelTab(
  ctx: PluginCtx,
  options?: {readonly replaceKey?: string; readonly title?: string; readonly filePath?: string},
): string {
  tabSequence += 1;
  const id = `scene-${tabSequence}`;
  const title = options?.title || (options?.filePath ? getFileName(options.filePath) : t('model3dPlugin.defaultTabTitle'));
  return ctx.previewTabs.open({
    id,
    title,
    iconPath: MODEL_3D_ICON,
    data: options?.filePath ? {filePath: options.filePath} : undefined,
    replaceKey: options?.replaceKey,
  });
}
