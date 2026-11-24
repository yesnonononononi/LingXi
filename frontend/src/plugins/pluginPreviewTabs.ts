import {ref, shallowReactive} from 'vue';
import type {PluginPreviewTabPatch, PluginPreviewTabSpec, ScopedPreviewTabsApi} from './types';

/**
 * 插件标签页的宿主侧登记表。
 *
 * <p>插件只能增改关自己的标签，标签在标签条里的顺序与激活归预览面板宿主
 * （{@code useUnifiedPreviewTabs} 监听本表把键合进 {@code tabOrder}）。
 * 内容由插件自己往 {@code preview.panel.content} 抢，宿主不认领任务渲染。</p>
 */
export interface PluginPanelTab extends PluginPreviewTabSpec {
  /** 标签条里的全局唯一键：`plugin:<pluginId>:<id>`。 */
  readonly key: string;
  readonly pluginId: string;
}

/** 请求宿主展开面板并激活某标签；`seq` 让「重复打开同一个标签」也能再次被激活。 */
export interface PluginTabReveal {
  readonly key: string;
  readonly seq: number;
  /** 本次打开要顶掉的标签键（多为 `new:<id>`），只在这一次生效。 */
  readonly replaceKey?: string;
}

const tabs = shallowReactive<PluginPanelTab[]>([]);
const reveal = ref<PluginTabReveal>({key: '', seq: 0});
let revealSeq = 0;

/** 只读视图：面板组合函数与测试读它，写入一律走下面的函数。 */
export const pluginPanelTabs: readonly PluginPanelTab[] = tabs;
export const pluginTabReveal = reveal;

export function resolvePluginTabKey(pluginId: string, id: string): string {
  return `plugin:${pluginId}:${id}`;
}

/** 打开（或就地更新）一个插件标签并请求激活；返回标签键，插件可直接交给面板动作切回来。 */
export function openPluginTab(pluginId: string, spec: PluginPreviewTabSpec): string {
  const key = resolvePluginTabKey(pluginId, spec.id);
  // replaceKey 只属于「这次打开」的请求，不落进标签本身（否则后续 update 会带着它到处跑）
  const next: PluginPanelTab = {
    id: spec.id,
    title: spec.title,
    iconPath: spec.iconPath,
    data: spec.data,
    key,
    pluginId,
  };
  const index = tabs.findIndex(tab => tab.key === key);
  if (index >= 0) {
    tabs.splice(index, 1, next);
  } else {
    tabs.push(next);
  }
  revealSeq += 1;
  reveal.value = {key, seq: revealSeq, replaceKey: spec.replaceKey};
  return key;
}

/** 就地更新标题/图标/数据：位置不动，也不重新激活（区别于 `open`）。 */
export function updatePluginTab(pluginId: string, id: string, patch: PluginPreviewTabPatch): void {
  const index = tabs.findIndex(tab => tab.key === resolvePluginTabKey(pluginId, id));
  if (index < 0) return;
  const current = tabs[index];
  if (!current) return;
  tabs.splice(index, 1, {...current, ...patch});
}

export function closePluginTab(pluginId: string, id: string): void {
  const index = tabs.findIndex(tab => tab.key === resolvePluginTabKey(pluginId, id));
  if (index >= 0) tabs.splice(index, 1);
}

/** 插件停用/卸载时兜底回收：插件漏掉 dispose 也不会留下点开就一片空白的标签。 */
export function closePluginTabs(pluginId: string): void {
  for (let i = tabs.length - 1; i >= 0; i--) {
    if (tabs[i]?.pluginId === pluginId) tabs.splice(i, 1);
  }
}

/** 测试隔离用：清空全部插件标签与未消费的激活请求。 */
export function resetPluginTabs(): void {
  tabs.splice(0, tabs.length);
  reveal.value = {key: '', seq: 0};
  revealSeq = 0;
}

/** 组装按插件 id 收口的标签 API，注入 {@code PluginContext.previewTabs}。 */
export function buildPluginPreviewTabsApi(pluginId: string): ScopedPreviewTabsApi {
  return {
    open: spec => openPluginTab(pluginId, spec),
    update: (id, patch) => updatePluginTab(pluginId, id, patch),
    close: id => closePluginTab(pluginId, id),
    closeAll: () => closePluginTabs(pluginId),
  };
}
