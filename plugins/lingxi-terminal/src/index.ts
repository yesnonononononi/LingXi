import xtermCss from '@xterm/xterm/css/xterm.css?inline';
import {markRaw} from 'vue';
import type {Disposable, PluginCtx} from './contract';
import {bindHostContext, releaseHostContext, TERMINAL_ICON} from './host';
import {t} from './i18n';
import NewTabCard from './NewTabCard.vue';
import TerminalLayer from './TerminalLayer.vue';
import TerminalSettingsTab from './TerminalSettingsTab.vue';
import {createTerminal, dispatchTerminalCommand, openTerminal} from './terminals';

export {createTerminal, openTerminal} from './terminals';

/**
 * 终端插件入口。
 *
 * <p>终端是**可选插件**：不启用就没有 node 进程、没有原生模块，也不想用就别装。
 * 启用后它做三件事：在预览面板注册一层常驻终端、在新标签页放一张入口卡片（和「设计原型」并排）、
 * 注册一条「终端」命令（输入框里 `/终端` 或命令面板都能开）。</p>
 *
 * <p>shell 选择在终端面板头部（那颗状态点旁边），不占一个设置页：设置页里只有一个下拉，
 * 用户要先翻设置才能换 shell，比直接在终端上换更远。</p>
 */
export function activate(ctx: PluginCtx): Disposable {
  bindHostContext(ctx);
  const onTerminalCommand = (event: Event): void => {
    const detail = (event as CustomEvent<{action?: string; command?: string}>).detail;
    if (!detail || typeof detail.command !== 'string') return;
    if (detail.action !== 'insert' && detail.action !== 'run') return;
    dispatchTerminalCommand(ctx, {action: detail.action, command: detail.command});
  };
  window.addEventListener('lx:terminal-command', onTerminalCommand);
  const disposables: Disposable[] = [
    () => window.removeEventListener('lx:terminal-command', onTerminalCommand),
    // xterm 的样式表走运行时注入，不进产物样式表：vendored CSS 全是 `.xterm` 这类裸类名，
    // 放进 dist/index.css 会被产物门禁 C-3 判成「CSS Modules 没生效」
    ctx.styles.add(xtermCss, {key: 'xterm'}),
    // 常驻层而非内容区：内容区切走即卸载，终端会跟着丢屏幕内容（pty 却还在跑）
    ctx.slots.contribute('preview.panel.overlay', {
      key: 'terminal-layer',
      priority: 10,
      component: markRaw(TerminalLayer),
    }),
    // 排在设计原型（priority 10）之后：卡片按优先级升序排，终端属于「顺手要用」的那类入口
    ctx.slots.contribute('preview.newTab.cards', {
      key: 'terminal-card',
      priority: 20,
      component: markRaw(NewTabCard),
    }),
    ctx.commands.register({
      key: 'lingxi-terminal.open',
      name: 'terminal',
      desc: t('terminalPlugin.commandDesc', undefined, '在右侧预览面板打开本机终端'),
      // 菜单图标：终端提示符形状（1024 视框），宿主按 currentColor 填充
      icon: ['M469.333333 512l-301.696 301.696-60.330666-60.330667L348.672 512 107.306667 270.634667 167.637333 210.346667 469.290667 512z m0 298.666667h426.666667v85.333333H469.333333v-85.333333z'],
      run: () => {
        openTerminal(ctx);
      },
    }),
    // 打开/切换终端：键位只是默认值，改键权在用户（设置 → 个性设置 → 快捷键 → terminal 分组）。
    // 走 openTerminal 而不是新建：已有终端标签时只做激活，连按不会叠出一串 pty。
    // 要多开就点到新标签页里的「终端」卡片 —— 那一路走 createTerminal。
    ctx.registerShortcut({
      id: 'open',
      label: t('terminalPlugin.shortcutToggle', undefined, '打开/切换终端'),
      keys: 'Mod+`',
      run: () => {
        openTerminal(ctx);
      },
    }),
    ctx.registerSettingsTab({
      id: 'settings',
      title: () => t('terminalPlugin.settings.tabTitle', undefined, '终端'),
      iconPath: TERMINAL_ICON,
      component: markRaw(TerminalSettingsTab),
    }),
  ];

  return () => {
    while (disposables.length > 0) disposables.pop()?.();
    ctx.previewTabs.closeAll();
    releaseHostContext();
  };
}

export default activate;
