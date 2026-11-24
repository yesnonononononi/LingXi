/**
 * 设计原型插件入口（P1 精简版）。
 *
 * <p>三件事：①把画布挂进 `preview.panel.content` 并按自己的 pluginId 认领标签；
 * ②提供打开命令；③接住新标签页「设计原型」卡片，用 `replaceKey` 顶掉空白新标签页。</p>
 *
 * <p>认领判定只认 `owner.tab.pluginId === 自己`：`preview.panel.content` 是 chain 槽，
 * 抢错了别的插件的标签就是白屏。</p>
 */
import {markRaw} from 'vue';
import DesignPrototypeView from './DesignPrototypeView.vue';
import {bindHostContext, releaseHostContext} from './host';
import type {Disposable, PluginCtx, PreviewPanelOwner} from './contract';

export const PLUGIN_ID = 'design-prototype';
const TAB_ID = 'canvas';
const TAB_KEY = `plugin:${PLUGIN_ID}:${TAB_ID}`;
const ICON_PATH = 'M4 4h16v12H4z M8 20h8 M12 16v4';

/** chain 槽的 `select` 必须返回稳定值，每次新建对象会让组件重复重挂。 */
const CLAIMED = Object.freeze({pluginId: PLUGIN_ID});
const UNCLAIMED = null;

function claimsTab(owner: PreviewPanelOwner): boolean {
  return owner.tab?.kind === 'plugin' && owner.tab.pluginId === PLUGIN_ID;
}

/** 打开（或就地激活）画布标签；`replaceKey` 让「新标签页」卡片原地变成画布而不是多开一张。 */
export function openCanvas(ctx: PluginCtx, options: {replaceKey?: string; fileName?: string} = {}): string {
  return ctx.previewTabs.open({
    id: TAB_ID,
    title: options.fileName ? `设计原型 · ${options.fileName}` : '设计原型',
    iconPath: ICON_PATH,
    data: {fileName: options.fileName},
    replaceKey: options.replaceKey,
  });
}

export function activate(ctx: PluginCtx): Disposable {
  bindHostContext(ctx);
  const disposables: Disposable[] = [
    ctx.slots.contribute('preview.panel.content', {
      key: 'design-prototype-canvas',
      priority: 10,
      select: owner => (claimsTab(owner) ? CLAIMED : UNCLAIMED),
      component: markRaw(DesignPrototypeView),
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

  // 新标签页卡片：抢到就跑自己的画布，返回 true 让宿主不再走内置画布
  const disposeTabAction = ctx.events?.on('preview/new-tab', payload => {
    if (payload.type !== 'design') return false;
    openCanvas(ctx, {replaceKey: payload.tabId ? `new:${payload.tabId}` : undefined});
    return true;
  });
  if (disposeTabAction) disposables.push(disposeTabAction);

  return () => {
    while (disposables.length > 0) disposables.pop()?.();
    ctx.previewTabs.close(TAB_ID);
    releaseHostContext();
  };
}

export default activate;
export {TAB_KEY};
