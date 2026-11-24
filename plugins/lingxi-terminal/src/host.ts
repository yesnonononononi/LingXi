import type {PluginCtx} from './contract';

/**
 * 插件内共用的宿主上下文。
 *
 * <p>槽位组件由宿主渲染、拿不到 `activate` 的闭包，所以上下文走模块级单例：
 * 激活时绑定，停用时释放。组件在 `setup` 里读它，读不到就抛错 ——
 * 停在半路的插件不该悄悄渲染一个「点了没反应」的面板。</p>
 */
export const PLUGIN_ID = 'lingxi-terminal';
export const TERMINAL_TAB_ID = 'main';
export const TERMINAL_ICON = 'M4 17l6-5-6-5M12 19h8';
/** 首选 shell 的存储键：空串表示「自动」（优先 PowerShell 7）。 */
export const SHELL_PREF_KEY = 'terminal.shell';

let current: PluginCtx | null = null;

export function bindHostContext(ctx: PluginCtx): void {
  current = ctx;
}

export function releaseHostContext(): void {
  current = null;
}

export function useHostContext(): PluginCtx {
  if (!current) throw new Error('终端插件尚未激活，宿主上下文不可用');
  return current;
}
