import xtermCss from '@xterm/xterm/css/xterm.css?inline';
import {markRaw} from 'vue';
import type {Disposable, PluginCtx} from './contract';
import {bindHostContext, releaseHostContext} from './host';
import NewTabCard from './NewTabCard.vue';
import TerminalLayer from './TerminalLayer.vue';
import {openTerminal} from './terminals';

export {openTerminal} from './terminals';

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
    ctx.commands.register({
      key: 'lingxi-terminal.open',
      name: 'terminal',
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
