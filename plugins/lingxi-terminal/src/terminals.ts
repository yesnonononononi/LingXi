import type {PluginCtx} from './contract';
import {SHELL_PREF_KEY, TERMINAL_ICON, TERMINAL_TAB_ID} from './host';

/**
 * 打开终端标签。
 *
 * <p>三个入口（新标签页卡片、命令、设置页）都走这里：终端标签的 id、图标、读取的 shell 偏好
 * 只有一份真源，免得某处漏带 `data.shell` 就静默退化成「自动挑第一个」。</p>
 */
export function openTerminal(ctx: PluginCtx, options: {replaceKey?: string} = {}): string {
  return ctx.previewTabs.open({
    id: TERMINAL_TAB_ID,
    title: '终端',
    iconPath: TERMINAL_ICON,
    data: {shell: ctx.storage.get<string>(SHELL_PREF_KEY, '')},
    replaceKey: options.replaceKey,
  });
}
