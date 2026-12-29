/**
 * 左上角标题栏菜单条的分组与动作（纯构建，不碰任何组件状态）。
 *
 * <p>为什么单独一个模块：菜单条出现在侧栏顶部的标题栏条带里，但菜单项承载的是**应用级**动作
 * （设置、关于与更新、重启、退出、视图开关），跟会话列表没有关系。放在 SFC 里既没法给用例
 * 直接断言文案，也会让 `Sidebar.vue` 再长一截。</p>
 *
 * <p>只收录本项目真实存在的能力：设置弹窗、关于/更新页（`settings` 的 about 页签）、
 * 主进程重启与退出、侧栏折叠、明暗切换、重载页面。参考资料里「管理命令」「云同步」这类入口本项目
 * 没有对应实现，不在这里编。</p>
 */
import type {ActionMenuItem} from './actionMenu';
import {t} from '../../i18n';
import {isCurrentBackend, resolveBackendDisplayName} from '../../utils/remoteBackend';

/** 菜单条展示的一条已知后端记录（只取展示与切换所需字段）。 */
export interface MenuBarBackendEntry {
  readonly instanceId: string;
  readonly alias: string;
  readonly baseUrl: string;
  readonly sshTarget?: string;
  readonly sshConfigPath?: string;
  readonly sshProfile?: string;
}

/** 一组菜单：一个页签 + 它下拉出来的动作。 */
export interface MenuBarGroup {
  readonly key: string;
  readonly label: string;
  readonly items: readonly ActionMenuItem[];
  readonly onOpen?: () => void | Promise<void>;
}

/** 菜单条的动作来源。回调由宿主（侧栏）注入，构建器不直接碰 IPC，用例才好替身。 */
export interface MenuBarHost {
  /** 侧栏当前是否收起：决定「收起侧栏 / 展开侧栏」的文案。 */
  readonly sidebarCollapsed: boolean;
  /** 当前是否深色：决定「切换到浅色 / 切换到深色」的文案。 */
  readonly isDark: boolean;
  /** 主进程记着的已知后端列表。 */
  readonly backends: readonly MenuBarBackendEntry[];
  /** 当前生效的后端地址，用于标注正在使用的项。 */
  readonly currentBackendUrl: string;
  openSettings(): void;
  /** 设置弹窗的「关于与更新」页签（检查更新、下载、安装都在那里）。 */
  openAbout(): void;
  /** 切换到选定的后端（复用远程接入页的切换链路）。 */
  switchBackend(entry: MenuBarBackendEntry): void;
  /** 打开「设置 → 远程接入」以新增或移除后端。 */
  openRemoteAccess(): void;
  /** 点开应用菜单时顺带刷新已知后端清单，避免设置页刚接入后菜单还是旧列表。 */
  refreshBackends?: () => void | Promise<void>;
  toggleSidebar(): void;
  toggleTheme(): void;
  /** 重新加载主窗口页面（替代被禁用的 Ctrl+R 默认快捷键）。 */
  reloadPage(): void;
  relaunch(): void;
  quit(): void;
}

function buildBackendSwitchItems(host: MenuBarHost): ActionMenuItem[] {
  const entries: ActionMenuItem[] = host.backends.length > 0
    ? host.backends.map((entry) => {
        const current = isCurrentBackend(entry, host.currentBackendUrl);
        return {
          key: `backend-${entry.instanceId}`,
          label: resolveBackendDisplayName(entry, t('settings.remote.backendLocalName')),
          hint: entry.baseUrl,
          checked: current,
          onSelect: () => host.switchBackend(entry),
        };
      })
    : [{
        key: 'backend-empty',
        label: t('settings.remote.backendsEmpty'),
        disabled: true,
      }];

  entries.push({
    key: 'manageBackends',
    label: t('chat.menuBar.manageBackends'),
    separatorBefore: true,
    onSelect: host.openRemoteAccess,
  });
  return entries;
}

/**
 * 构建菜单条的分组。
 *
 * <p>文案按「点了会变成什么」写（展开侧栏 / 切换到浅色），而不是复述当前状态，
 * 否则用户还得自己反推这一项到底会做什么。</p>
 */
export function buildMenuBarGroups(host: MenuBarHost): MenuBarGroup[] {
  return [
    {
      key: 'app',
      label: t('chat.menuBar.app'),
      onOpen: host.refreshBackends,
      items: [
        {key: 'settings', label: t('chat.menuBar.settings'), onSelect: host.openSettings},
        {key: 'about', label: t('chat.menuBar.about'), onSelect: host.openAbout},
        {
          key: 'switchBackend',
          label: t('chat.menuBar.switchBackend'),
          children: buildBackendSwitchItems(host),
        },
        // 重启/退出会中断正在进行的一轮对话，与上面几个打开弹窗或切换入口的动作分开一组
        {key: 'relaunch', label: t('chat.menuBar.relaunch'), separatorBefore: true, onSelect: host.relaunch},
        {key: 'quit', label: t('chat.menuBar.quit'), onSelect: host.quit},
      ],
    },
    {
      key: 'view',
      label: t('chat.menuBar.view'),
      items: [
        {
          key: 'toggleSidebar',
          label: host.sidebarCollapsed ? t('chat.menuBar.expandSidebar') : t('chat.menuBar.collapseSidebar'),
          onSelect: host.toggleSidebar,
        },
        {
          key: 'toggleTheme',
          label: host.isDark ? t('chat.menuBar.toLight') : t('chat.menuBar.toDark'),
          onSelect: host.toggleTheme,
        },
        {
          key: 'reloadPage',
          label: t('chat.menuBar.reloadPage'),
          separatorBefore: true,
          onSelect: host.reloadPage,
        },
      ],
    },
  ];
}
