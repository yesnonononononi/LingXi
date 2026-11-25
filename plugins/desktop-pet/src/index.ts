import type { PluginContext } from '../../../frontend/src/plugins/types';

/** 桌宠插件主窗口侧入口：主界面仅保留窗口声明与托盘贡献，核心逻辑全部运行在独立窗口页中。 */
export function activate(_ctx: PluginContext): void {
  // 窗口生命周期由宿主插件窗口池与托盘贡献驱动
}
