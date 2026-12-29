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
 *
 * <p>后端切换与 SSH 主机入口归同排的 `HostSwitcher`（搜索后端 / 勾选当前 / SSH 二级面板都在那边），
 * 不在这里再挂一份。</p>
 */
import type {ActionMenuItem} from './actionMenu';
import {t} from '../../i18n';

/** 一组菜单：一个页签 + 它下拉出来的动作。 */
export interface MenuBarGroup {
  readonly key: string;
  readonly label: string;
  readonly items: readonly ActionMenuItem[];
}

/** 菜单条的动作来源。回调由宿主（侧栏）注入，构建器不直接碰 IPC，用例才好替身。 */
export interface MenuBarHost {
  /** 侧栏当前是否收起：决定「收起侧栏 / 展开侧栏」的文案。 */
  readonly sidebarCollapsed: boolean;
  /** 当前是否深色：决定「切换到浅色 / 切换到深色」的文案。 */
  readonly isDark: boolean;
  openSettings(): void;
  /** 设置弹窗的「关于与更新」页签（检查更新、下载、安装都在那里）。 */
  openAbout(): void;
  toggleSidebar(): void;
  toggleTheme(): void;
  /** 重新加载主窗口页面（替代被禁用的 Ctrl+R 默认快捷键）。 */
  reloadPage(): void;
  relaunch(): void;
  quit(): void;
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
      items: [
        {key: 'settings', label: t('chat.menuBar.settings'), onSelect: host.openSettings},
        {key: 'about', label: t('chat.menuBar.about'), onSelect: host.openAbout},
        // 重启/退出会中断正在进行的一轮对话，与上面几个打开弹窗的动作分开一组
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
