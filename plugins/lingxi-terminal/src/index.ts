import xtermCss from '@xterm/xterm/css/xterm.css?inline';
import {markRaw} from 'vue';
import type {Disposable, PluginCtx} from './contract';
import {bindHostContext, releaseHostContext, TERMINAL_ICON} from './host';
import NewTabCard from './NewTabCard.vue';
import TerminalLayer from './TerminalLayer.vue';
import TerminalSettings from './TerminalSettings.vue';
import {openTerminal} from './terminals';

export {openTerminal} from './terminals';

/**
 * 终端插件入口。
 *
 * <p>终端是**可选插件**：不启用就没有 node 进程、没有原生模块，也不想用就别装。
 * 启用后它做四件事：在预览面板注册一层常驻终端、在新标签页放一张入口卡片（和「设计原型」并排）、
 * 在设置页加一个 shell 选择、注册一条「终端」命令（输入框里 `/终端` 或命令面板都能开）。</p>
 *
 * <p>这里刻意不在激活时自动开标签：每次启动都弹出一个终端会把预览面板占满，
 * 而用户此刻要看的很可能是文件或画布。</p>
 */
export function activate(ctx: PluginCtx): Disposable {
  bindHostContext(ctx);
  const disposables: Disposable[] = [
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
    ctx.registerSettingsTab({
      id: 'terminal',
      title: '终端',
      iconPath: TERMINAL_ICON,
      order: 60,
      component: markRaw(TerminalSettings),
    }),
    ctx.commands.register({
      key: 'lingxi-terminal.open',
      name: '终端',
      desc: '在右侧预览面板打开本机终端',
      run: () => {
        openTerminal(ctx);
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
