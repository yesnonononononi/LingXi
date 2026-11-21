import {registerPlugin, togglePluginInspector} from './pluginHost';
import type {LingXiPlugin} from './types';

function formatTimestamp(now: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())} ${pad(now.getHours())}:${pad(now.getMinutes())}`;
}

export const timestampCommandPlugin: LingXiPlugin = {
  id: 'builtin.timestamp',
  name: '快捷时间戳',
  version: '1.0.0',
  description: '提供 /now 斜杠命令，向输入框插入当前本地时间戳。',
  activate(ctx) {
    ctx.registerCommand({
      id: 'builtin.timestamp.now',
      name: 'now',
      desc: '插入当前日期时间 [YYYY-MM-DD HH:mm]',
      run(cmdCtx) {
        const stamp = `[${formatTimestamp(new Date())}] `;
        cmdCtx.appendText(stamp);
        cmdCtx.focusInput();
      },
    });
  },
};

export const harnessInspectorPlugin: LingXiPlugin = {
  id: 'builtin.harness-inspector',
  name: '插件控制台',
  version: '1.0.0',
  description: '提供 /plugins 斜杠命令，实时查看与热启停已注册插件。',
  activate(ctx) {
    ctx.registerCommand({
      id: 'builtin.harness-inspector.toggle',
      name: 'plugins',
      desc: '打开/关闭插件运行控制台（实时启停插件）',
      run() {
        togglePluginInspector();
      },
    });
  },
};

export const quickChordPlugin: LingXiPlugin = {
  id: 'builtin.quick-chord',
  name: '输入手势增强',
  version: '1.0.0',
  description: '双击 Esc（350ms 内）一键清空草稿；Alt+K 快速包裹 Markdown 代码块。',
  activate(ctx) {
    let lastEscAt = 0;
    ctx.registerInputKeydown((event, inputCtx) => {
      if (event.key === 'Escape') {
        const now = Date.now();
        if (inputCtx.getText().length > 0 && now - lastEscAt <= 350) {
          lastEscAt = 0;
          inputCtx.setText('');
          inputCtx.focusInput();
          return true;
        }
        lastEscAt = now;
        return false;
      }
      if (event.altKey && event.key.toLowerCase() === 'k') {
        const current = inputCtx.getText().trim();
        inputCtx.setText(current ? `\`\`\`\n${current}\n\`\`\`` : '```\n\n```');
        inputCtx.focusInput();
        return true;
      }
      return false;
    });
  },
};

export const smartSendPolishPlugin: LingXiPlugin = {
  id: 'builtin.smart-send-polish',
  name: '发送前智能净化',
  version: '1.0.0',
  description: '发送前自动折叠多余连续空行，并将行内 @now 展开为当前本地时间戳。',
  activate(ctx) {
    ctx.onBeforeSend(sendCtx => {
      const stamp = `[${formatTimestamp(new Date())}]`;
      const normalized = sendCtx.text
        .replace(/\n{3,}/g, '\n\n')
        .replace(/(^|\s)@now(?=\s|$)/g, `$1${stamp}`);
      if (normalized !== sendCtx.text) {
        sendCtx.setText(normalized);
      }
    });
  },
};

export const globalPaletteChordPlugin: LingXiPlugin = {
  id: 'builtin.global-palette-chord',
  name: '全局控制台热键',
  version: '1.0.0',
  description: '在应用任意位置按 Alt+P 快速呼出或收起插件运行控制台。',
  activate(ctx) {
    ctx.registerGlobalShortcut(event => {
      if (event.altKey && !event.ctrlKey && !event.metaKey && event.key.toLowerCase() === 'p') {
        togglePluginInspector();
        return true;
      }
      return false;
    });
  },
};

export const turnTitleBadgePlugin: LingXiPlugin = {
  id: 'builtin.turn-title-badge',
  name: '后台回合完成提醒',
  version: '1.0.0',
  description: '窗口处于后台时，对话回合结束会在标题栏添加 ✓ 提示，切回或切换会话后自动清除。',
  activate(ctx) {
    const TITLE_PREFIX = '✓ ';
    const clearBadge = () => {
      if (typeof document !== 'undefined' && document.title.startsWith(TITLE_PREFIX)) {
        document.title = document.title.slice(TITLE_PREFIX.length);
      }
    };
    const onVisibility = () => {
      if (typeof document !== 'undefined' && !document.hidden) clearBadge();
    };
    if (typeof document !== 'undefined') {
      document.addEventListener('visibilitychange', onVisibility);
      ctx.onDispose(() => {
        document.removeEventListener('visibilitychange', onVisibility);
        clearBadge();
      });
    }
    ctx.onTurnFinished(() => {
      if (typeof document !== 'undefined' && document.hidden && !document.title.startsWith(TITLE_PREFIX)) {
        document.title = `${TITLE_PREFIX}${document.title}`;
      }
    });
    ctx.onSessionChange(() => clearBadge());
  },
};

export const BUILTIN_PLUGINS: readonly LingXiPlugin[] = Object.freeze([
  timestampCommandPlugin,
  harnessInspectorPlugin,
  quickChordPlugin,
  smartSendPolishPlugin,
  globalPaletteChordPlugin,
  turnTitleBadgePlugin,
]);

let initialized = false;

/** 幂等初始化内置插件（启动时调用一次）。 */
export async function initBuiltinPlugins(): Promise<void> {
  if (initialized) return;
  initialized = true;
  for (const plugin of BUILTIN_PLUGINS) {
    await registerPlugin(plugin);
  }
}
