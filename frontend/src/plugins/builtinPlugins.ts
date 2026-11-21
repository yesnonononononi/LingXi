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

export const BUILTIN_PLUGINS: readonly LingXiPlugin[] = Object.freeze([
  timestampCommandPlugin,
  harnessInspectorPlugin,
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
