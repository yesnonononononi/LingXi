/**
 * S5 结构点与功能/玩法扩展点声明合并：
 * 将宿主原本靠 CSS 硬改的 6 个结构点、常规设置单行项与全局浮层正名为标准槽位。
 *
 * <p>壁纸不在这里：它由偏好服务作为唯一写者落 `--lx-canvas-image`，
 * 插件侧只经 `contributes.canvasImage` 登记（见 plugins/installedPlugins）。</p>
 */
import type {ChatMessageUserBubbleSlotProps} from '../../types/chatMessageSlots';

declare module '../slots/contract' {
  interface SlotMap {
    /** 输入舱外壳（材质、圆角、边框载体），默认实现为内置外壳容器。 */
    'conversation.input.shell': {
      readonly kind: 'single';
      readonly owner: {
        readonly isDark: boolean;
        readonly isSending: boolean;
        readonly maxed: boolean;
      };
    };
    /** 包裹输入舱的装饰层（如液态玻璃气泡）。 */
    'conversation.input.ornament': {
      readonly kind: 'hoc';
      readonly owner: {
        readonly isDark: boolean;
        readonly isSending: boolean;
        readonly maxed: boolean;
        /** 当前会话上下文用量占比（范围 `[0, 1]`，未采集时为 `0`）。 */
        readonly contextUsageRatio?: number;
      };
    };
    /** 输入区弹出浮层与提示外壳（快捷指令/权限档位/分支选择/加号菜单/用量提示等独立材质隔离点）。 */
    'conversation.input.popoverShell': {
      readonly kind: 'hoc';
      readonly owner: {
        readonly kind: 'command' | 'agent' | 'effort' | 'access' | 'branch' | 'plus' | 'usageTip';
      };
    };
    /** 用户提问气泡外壳（hoc 装饰点：插件可包裹而不必重画气泡；缺省时渲染宿主内置气泡）。 */
    'conversation.message.bubble': {
      readonly kind: 'hoc';
      readonly owner: ChatMessageUserBubbleSlotProps;
    };
    /** 侧栏表面容器。 */
    'conversation.sidebar.surface': {
      readonly kind: 'single';
      readonly owner: {
        readonly isCollapsed: boolean;
        readonly isDark: boolean;
      };
    };
    /** 桌面端标题栏表面。 */
    'shell.titlebar': {
      readonly kind: 'single';
      readonly owner: Record<string, never>;
    };
    /** 过程面板容器。 */
    'conversation.process.panel': {
      readonly kind: 'single';
      readonly owner: {
        readonly messageId: string | number;
        readonly isExploring: boolean;
      };
    };
    /** 设置页「常规」Tab 内的单行偏好扩展点。 */
    'settings.general.item': {
      readonly kind: 'list';
      readonly owner: {readonly isDark: boolean};
    };
    /** 应用顶层浮层（容器默认 pointer-events: none，仅交互元素开启 pointer-events-auto）。 */
    'shell.overlay': {
      readonly kind: 'list';
      readonly owner: Record<string, never>;
    };
  }
}

export const STRUCTURE_SLOT_NAMES = [
  'conversation.input.shell',
  'conversation.input.ornament',
  'conversation.input.popoverShell',
  'conversation.message.bubble',
  'conversation.sidebar.surface',
  'shell.titlebar',
  'conversation.process.panel',
  'settings.general.item',
  'shell.overlay',
] as const;
