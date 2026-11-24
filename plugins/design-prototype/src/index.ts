/**
 * 设计原型插件入口（P2：整块画布已搬进插件）。
 *
 * <p>装配三件事：①内容区认领自己的标签（真正的画布挂常驻层，切标签不卸载）；
 * ②常驻层里按 `activeTabKey` 显隐多张画布；③提供打开命令与新标签页入口卡片。</p>
 *
 * <p>认领判定只认 `owner.tab.pluginId === 自己`：`preview.panel.content` 是 chain 槽，
 * 抢错了别的插件的标签就是白屏。</p>
 */
import {markRaw} from 'vue';
import DesignCanvasLayer from './DesignCanvasLayer.vue';
import DesignCanvasStage from './DesignCanvasStage.vue';
import NewTabCard from './NewTabCard.vue';
import {bindHostContext, releaseHostContext} from './host';
import {CARD_SLOT_KEY, CONTENT_SLOT_KEY, OVERLAY_SLOT_KEY, PLUGIN_ID, openDesignCanvas} from './designTabs';
import type {Disposable, PluginCtx, PreviewPanelOwner} from './contract';

export {PLUGIN_ID};

/**
 * 纯逻辑搬运件的对外出口：插件目录没有 `node_modules`（见 plugins/README），
 * `frontend/tests` 无法单独 import 这些模块，只能从构建产物取；产物是单文件 ESM，
 * 多出这几个导出不影响宿主加载。
 */
export {
  buildDesignAiPrompt,
  buildDesignAnimationCss,
  buildDesignCommentsAiPrompt,
  buildDesignHandoffPrompt,
  buildDesignVariantPaths,
  buildDesignVariantsPrompt,
  DESIGN_ANIMATION_PRESETS,
  DESIGN_QUICK_BLOCKS,
  DESIGN_STARTER_TEMPLATES,
  collectDesignOutlineNodes,
  extractDesignSystemTokens,
  extractElementStyleSummary,
  formatStyleSummary,
  parseDesignTweakVars,
  resolveAnimationCssValue,
  resolveElementBreadcrumb,
  resolveElementLabel,
  resolveElementSelector,
} from './canvas/designCanvasHelpers';
export {buildDesignDocumentPath, DESIGN_DOCUMENT_DIR, useDesignDocument} from './canvas/useDesignDocument';
export {computeDesignVersionDiff, useDesignVersions} from './canvas/useDesignVersions';
export {useDesignComments} from './canvas/useDesignComments';

/** chain 槽的 `select` 必须返回稳定值，每次新建对象会让组件重复重挂。 */
const CLAIMED = Object.freeze({pluginId: PLUGIN_ID});
const UNCLAIMED = null;

function claimsTab(owner: PreviewPanelOwner): boolean {
  return owner.tab?.kind === 'plugin' && owner.tab.pluginId === PLUGIN_ID;
}

/** 打开一张新画布标签；`replaceKey` 让「新标签页」卡片原地变成画布而不是多开一张。 */
export function openCanvas(ctx: PluginCtx, options: {replaceKey?: string; fileName?: string; initialContent?: string} = {}): string {
  return openDesignCanvas(ctx, options);
}

export function activate(ctx: PluginCtx): Disposable {
  bindHostContext(ctx);
  const disposables: Disposable[] = [
    ctx.slots.contribute('preview.panel.content', {
      key: CONTENT_SLOT_KEY,
      priority: 10,
      select: owner => (claimsTab(owner) ? CLAIMED : UNCLAIMED),
      component: markRaw(DesignCanvasStage),
    }),
    // 画布本体挂常驻层：内容区切走就卸载，未保存画稿与撤销栈会跟着丢
    ctx.slots.contribute('preview.panel.overlay', {
      key: OVERLAY_SLOT_KEY,
      priority: 10,
      component: markRaw(DesignCanvasLayer),
    }),
    ctx.slots.contribute('preview.newTab.cards', {
      key: CARD_SLOT_KEY,
      priority: 10,
      component: markRaw(NewTabCard),
    }),
    ctx.commands.register({
      key: 'design-prototype.open',
      name: '设计原型（插件）',
      desc: '在右侧预览面板打开设计原型画布',
      run: () => {
        openCanvas(ctx);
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
