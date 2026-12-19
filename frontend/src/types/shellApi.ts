/**
 * 桌面宿主跨窗口桥接类型定义（统一收口 `window.notificationAPI` 与 `window.pluginWindowAPI`）。
 */

import type {PluginWindowApi} from '../plugins/types';

/** 通知类别：决定通知卡片的图标与配色。 */
export type NotifyKind = 'completed' | 'failed' | 'cancelled' | 'suspended';

/** 宿主主窗口文件拖放事件载荷（由 Tauri WindowEvent::DragDrop 派发）。 */
export interface FileDropEvent {
  readonly paths: readonly string[];
  readonly position: { readonly x: number; readonly y: number };
}

/** 宿主推给通知窗口的数据载荷。 */
export interface NotificationData {
  id: number;
  title?: string;
  body?: string;
  kind?: NotifyKind;
  /** 主应用当前主题；缺省时回退到 localStorage。 */
  theme?: 'dark' | 'light';
  /** 本条通知要播的提示音；缺省或非法值时不出声。 */
  sound?: string;
  duration?: number;
}

/** 通知窗口桥接接口。 */
export interface NotificationBridge {
  onData: (callback: (data: NotificationData) => void) => () => void;
  setHover: (hovered: boolean) => Promise<boolean>;
  activate: () => Promise<boolean>;
  dismiss: () => Promise<boolean>;
}

declare global {
  interface Window {
    notificationAPI?: NotificationBridge;
    pluginWindowAPI?: PluginWindowApi;
  }
}
