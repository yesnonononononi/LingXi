/**
 * 插件悬浮窗口页的 Preload 桥。
 *
 * <p>仅向插件窗口暴露受控的窗口原语（显隐 / 点击穿透 / 位置 / 拖拽 / 动画 / 光标订阅 /
 * 右键菜单 / reduced-motion），不暴露主应用的 Node、文件系统或进程能力。</p>
 */
'use strict';

const { contextBridge, ipcRenderer } = require('electron');

function readArgValue(prefix) {
  const hit = process.argv.find(arg => typeof arg === 'string' && arg.startsWith(prefix));
  return hit ? hit.slice(prefix.length) : '';
}

const windowId = readArgValue('--lx-window-id=');
const pluginId = readArgValue('--lx-plugin-id=');

const cursorListeners = new Set();
let cursorSubscribed = false;

ipcRenderer.on('plugin-window:cursor', (_event, point) => {
  for (const listener of [...cursorListeners]) {
    try {
      listener(point);
    } catch {
      // 单个监听器异常不中断其他监听器
    }
  }
});

contextBridge.exposeInMainWorld('pluginWindowAPI', {
  id: windowId,
  pluginId,
  show: () => ipcRenderer.invoke('plugin-window:show'),
  hide: () => ipcRenderer.invoke('plugin-window:hide'),
  toggle: () => ipcRenderer.invoke('plugin-window:toggle'),
  isVisible: () => ipcRenderer.invoke('plugin-window:is-visible'),
  setClickThrough: (ignore, options) => ipcRenderer.invoke('plugin-window:set-click-through', { ignore, options }),
  setPosition: (x, y) => ipcRenderer.invoke('plugin-window:set-position', { x, y }),
  getBounds: () => ipcRenderer.invoke('plugin-window:get-bounds'),
  beginDrag: () => ipcRenderer.invoke('plugin-window:begin-drag'),
  endDrag: () => ipcRenderer.invoke('plugin-window:end-drag'),
  animateTo: (target, options) => ipcRenderer.invoke('plugin-window:animate-to', { target, options }),
  onCursor: (handler, options) => {
    if (typeof handler !== 'function') return () => {};
    cursorListeners.add(handler);
    if (!cursorSubscribed) {
      cursorSubscribed = true;
      void ipcRenderer.invoke('plugin-window:cursor-subscribe', options);
    }
    return () => {
      cursorListeners.delete(handler);
      if (cursorListeners.size === 0 && cursorSubscribed) {
        cursorSubscribed = false;
        void ipcRenderer.invoke('plugin-window:cursor-unsubscribe');
      }
    };
  },
  onCommand: (handler) => {
    if (typeof handler !== 'function') return () => {};
    const listener = (_event, data) => handler(data?.command, data?.payload);
    ipcRenderer.on('plugin-window:command', listener);
    return () => ipcRenderer.removeListener('plugin-window:command', listener);
  },
  onVisibilityChange: (handler) => {
    if (typeof handler !== 'function') return () => {};
    const listener = (_event, visible) => handler(Boolean(visible));
    ipcRenderer.on('plugin-window:visibility', listener);
    return () => ipcRenderer.removeListener('plugin-window:visibility', listener);
  },
  openContextMenu: (items) => ipcRenderer.send('plugin-window:context-menu', items),
  prefersReducedMotion: () => ipcRenderer.invoke('plugin-window:prefers-reduced-motion'),
});
