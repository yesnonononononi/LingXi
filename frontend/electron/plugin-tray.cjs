/**
 * 托盘菜单贡献注册表与模板构建器（纯函数，零 Electron 依赖）。
 *
 * <p>宿主托盘由「宿主固定项（显示界面 / 彻底退出）+ 已激活插件的 `contributes.tray`」拼装而成，
 * 插件停用或卸载时自动摘除对应菜单项，宿主本身不感知任何具体插件业务。</p>
 *
 * @module electron/plugin-tray
 */
'use strict';

const HOST_TRAY_LABELS = Object.freeze({
  showMain: '显示界面',
  quitApp: '彻底退出',
});

const HOST_TRAY_IDS = Object.freeze({
  SHOW_MAIN: 'host-tray:show-main',
  QUIT_APP: 'host-tray:quit-app',
});

class PluginTrayRegistry {
  constructor() {
    /** @type {Map<string, Array<object>>} */
    this.byPlugin = new Map();
  }

  /** 注册或替换单个插件的托盘贡献项。 */
  setPluginItems(pluginId, items) {
    if (typeof pluginId !== 'string' || !pluginId) return;
    const list = Array.isArray(items) ? items : [];
    if (list.length === 0) {
      this.byPlugin.delete(pluginId);
      return;
    }
    this.byPlugin.set(pluginId, list.map(item => ({ ...item })));
  }

  /** 摘除单个插件的托盘贡献项（停用或卸载时调用）。 */
  removePluginItems(pluginId) {
    return this.byPlugin.delete(pluginId);
  }

  listPluginIds() {
    return [...this.byPlugin.keys()];
  }

  /**
   * 构建可直接交给 `Menu.buildFromTemplate` 的模板数组。
   *
   * @param {object} deps
   * @param {() => void} [deps.onShowMain]
   * @param {() => void} [deps.onQuitApp]
   * @param {(pluginId: string, winId: string) => boolean} [deps.isWindowVisible]
   * @param {(pluginId: string, winId: string) => void} [deps.onToggleWindow]
   * @param {(pluginId: string, command: string) => void} [deps.onSendCommand]
   */
  buildTemplate(deps = {}) {
    const template = [
      {
        id: HOST_TRAY_IDS.SHOW_MAIN,
        label: HOST_TRAY_LABELS.showMain,
        click: () => deps.onShowMain?.(),
      },
    ];

    for (const [pluginId, items] of this.byPlugin.entries()) {
      if (!items.length) continue;
      template.push({ type: 'separator' });
      for (const item of items) {
        if (item.type === 'separator') {
          template.push({ type: 'separator' });
          continue;
        }
        const target = typeof item.target === 'string' ? item.target : '';
        const id = `plugin-tray:${pluginId}:${item.id}`;
        if (target.startsWith('window:')) {
          const winId = target.slice('window:'.length);
          const entry = {
            id,
            label: item.label,
            type: item.type === 'checkbox' ? 'checkbox' : 'normal',
            click: () => deps.onToggleWindow?.(pluginId, winId),
          };
          if (entry.type === 'checkbox') {
            entry.checked = Boolean(deps.isWindowVisible?.(pluginId, winId));
          }
          template.push(entry);
          continue;
        }
        if (target.startsWith('command:')) {
          const command = target.slice('command:'.length);
          template.push({
            id,
            label: item.label,
            type: item.type === 'checkbox' ? 'checkbox' : 'normal',
            click: () => deps.onSendCommand?.(pluginId, command),
          });
        }
      }
    }

    template.push(
      { type: 'separator' },
      {
        id: HOST_TRAY_IDS.QUIT_APP,
        label: HOST_TRAY_LABELS.quitApp,
        click: () => deps.onQuitApp?.(),
      },
    );
    return template;
  }
}

module.exports = {
  HOST_TRAY_LABELS,
  HOST_TRAY_IDS,
  PluginTrayRegistry,
};
