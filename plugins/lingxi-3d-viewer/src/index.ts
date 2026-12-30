import {markRaw} from 'vue';
import type {Disposable, PluginCtx, PreviewPanelContentOwner} from './contract';
import {bindHostContext, createModelTab, is3DModelPath, PLUGIN_ID, releaseHostContext} from './host';
import ModelContentClaim from './ModelContentClaim.vue';
import ModelViewerLayer from './ModelViewerLayer.vue';
import NewTabCard from './NewTabCard.vue';

/**
 * 3D 模型查看插件入口。
 *
 * <p>启用后提供：预览面板常驻 3D 视口、自动接管工作区/对话中的 3D 文件链接、
 * 新标签页入口卡片以及 `/3d` 快捷指令。</p>
 */
export function activate(ctx: PluginCtx): Disposable {
  bindHostContext(ctx);

  const disposables: Disposable[] = [
    ctx.slots.contribute('preview.panel.overlay', {
      key: 'model-3d-layer',
      priority: 15,
      component: markRaw(ModelViewerLayer),
    }),
    ctx.slots.contribute('preview.panel.content', {
      key: 'model-3d-claim',
      priority: 15,
      select: (owner: PreviewPanelContentOwner): Record<string, unknown> | null => {
        if (owner.kind === 'plugin' && owner.tab?.pluginId === PLUGIN_ID) return {};
        if (owner.kind === 'file' && is3DModelPath(owner.tab?.address || owner.tab?.title)) return {};
        return null;
      },
      component: markRaw(ModelContentClaim),
    }),
    ctx.slots.contribute('preview.newTab.cards', {
      key: 'model-3d-card',
      priority: 30,
      component: markRaw(NewTabCard),
    }),
    ctx.commands.register({
      key: 'lingxi-3d-viewer.open',
      name: '3d',
      desc: '在预览面板中打开 3D 模型查看器',
      run: () => {
        createModelTab(ctx);
      },
    }),
  ];

  return () => {
    while (disposables.length > 0) disposables.pop()?.();
    ctx.previewTabs.closeAll();
    releaseHostContext();
  };
}

export default activate;
