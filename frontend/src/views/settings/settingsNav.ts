import type {InjectionKey} from 'vue';
import {resolveSettingsTabTitle} from '../../plugins/pluginHost';
import type {RegisteredSettingsTab} from '../../plugins/types';

/** 设置页签进入详情/编辑子视图时通知外层隐藏顶层大标题，避免与子视图返回栏重复。 */
export const SETTINGS_SUBVIEW_ACTIVE_KEY: InjectionKey<(active: boolean) => void> = Symbol('settings-subview-active');

export interface SettingsNavItem {
  /** 唯一标识：单级 tab 为 tab key，二级分栏为 `${tab}:${section}` */
  readonly id: string;
  /** 所属顶层设置页签 key */
  readonly tab: string;
  /** 二级分栏 key（仅多子栏页签存在） */
  readonly section?: string;
  /** 是否为该顶层 tab 的主入口（承载 data-settings-tab 锚点） */
  readonly isPrimaryTabEntry: boolean;
  /** 导航项文案 */
  readonly label: string;
  /** 所属分组标题（面包屑与搜索复用；顶层独立项省略） */
  readonly groupLabel?: string;
  /** SVG 图标路径（1.8px 描边，24x24 viewBox） */
  readonly iconPaths: readonly string[];
  /** 实验功能标记（如远程接入） */
  readonly experimental?: boolean;
  /** 插件扩展 ID（仅插件页签） */
  readonly pluginId?: string;
  /** 搜索关键词（不区分大小写匹配） */
  readonly keywords: readonly string[];
}

export interface SettingsNavGroup {
  readonly id: string;
  readonly label?: string;
  readonly items: readonly SettingsNavItem[];
}

export const DEFAULT_PLUGIN_TAB_ICON =
  'M12 3l1.912 5.813a2 2 0 001.275 1.275L21 12l-5.813 1.912a2 2 0 00-1.275 1.275L12 21l-1.912-5.813a2 2 0 00-1.275-1.275L3 12l5.813-1.912a2 2 0 001.275-1.275L12 3z';

/** 多分栏页签的默认子分栏，保证通过 initialTab 直达时左侧高亮与内容一致。 */
export const DEFAULT_SECTION_BY_TAB: Readonly<Record<string, string>> = {
  personalization: 'identity',
  teams: 'teams',
  remote: 'backends',
  data: 'storage',
};

export interface BuildSettingsNavOptions {
  t: (key: string) => string;
  personalizationCopy: {
    page: string;
    tabIdentity: string;
    tabShortcuts: string;
    tabMemory: string;
    tabProfile: string;
  };
  securityCopy: {
    page: string;
  };
  pluginSettingsTabs: readonly RegisteredSettingsTab[];
}

/**
 * 构建全屏设置页左侧平铺导航分组。
 *
 * 按 tab 级数平铺展开：
 * - 顶部独立入口：通用设置、插件管理
 * - 个性设置分组：身份与风格 / 快捷键 / 记忆 / 用户资料
 * - 智能体分组：模型配置 / 其它模型配置 / 智能体库 / 团队列表 / 外部连接 / MCP 服务 / 技能
 * - 安全与连接分组：安全中心 / 后端 / 接入码 / 设备
 * - 数据管理分组：存储目录 / 数据清理 / 资料迁移
 * - 系统分组：版本控制
 * - 插件扩展分组（存在插件设置页时展示）
 */
export function buildSettingsNavGroups(options: BuildSettingsNavOptions): SettingsNavGroup[] {
  const {t, personalizationCopy, securityCopy, pluginSettingsTabs} = options;

  const personalizationGroupLabel = personalizationCopy.page;
  const agentsGroupLabel = t('settings.navGroups.agents');
  const connectionsGroupLabel = t('settings.navGroups.connections');
  const dataGroupLabel = t('settings.nav.data');
  const systemGroupLabel = t('settings.navGroups.system');

  const groups: SettingsNavGroup[] = [
    {
      id: 'primary',
      items: [
        {
          id: 'general',
          tab: 'general',
          isPrimaryTabEntry: true,
          label: t('settings.nav.general'),
          iconPaths: [
            'M10.325 4.317c.426-1.756 2.924-1.756 3.35 0a1.724 1.724 0 002.573 1.066c1.543-.94 3.31.826 2.37 2.37a1.724 1.724 0 001.065 2.572c1.756.426 1.756 2.924 0 3.35a1.724 1.724 0 00-1.066 2.573c.94 1.543-.826 3.31-2.37 2.37a1.724 1.724 0 00-2.572 1.065c-.426 1.756-2.924 1.756-3.35 0a1.724 1.724 0 00-2.573-1.066c-1.543.94-3.31-.826-2.37-2.37a1.724 1.724 0 00-1.065-2.572c-1.756-.426-1.756-2.924 0-3.35a1.724 1.724 0 001.066-2.573c-.94-1.543.826-3.31 2.37-2.37.996.608 2.296.07 2.572-1.065z',
            'M15 12a3 3 0 11-6 0 3 3 0 016 0z',
          ],
          keywords: ['general', 'update', 'about', 'version', 'theme', 'language', 'font', 'sound', 'background', '通用', '更新', '关于', '版本', '主题', '语言', '字号', '提示音', '背景'],
        },
        {
          id: 'plugins',
          tab: 'plugins',
          isPrimaryTabEntry: true,
          label: t('settings.nav.plugins'),
          iconPaths: [
            'M14 6V4a2 2 0 10-4 0v2H6a2 2 0 00-2 2v4h2a2 2 0 110 4H4v4a2 2 0 002 2h4v-2a2 2 0 114 0v2h4a2 2 0 002-2v-4h-2a2 2 0 110-4h2V8a2 2 0 00-2-2h-4z',
          ],
          keywords: ['plugins', 'extensions', '插件', '扩展'],
        },
      ],
    },
    {
      id: 'personalization',
      label: personalizationGroupLabel,
      items: [
        {
          id: 'personalization:identity',
          tab: 'personalization',
          section: 'identity',
          isPrimaryTabEntry: true,
          label: personalizationCopy.tabIdentity,
          groupLabel: personalizationGroupLabel,
          iconPaths: ['M12 8a3 3 0 110-6 3 3 0 010 6zM5 20v-2a7 7 0 0114 0v2M18 7l1 1 3-3'],
          keywords: ['personalization', 'identity', 'style', 'instruction', '个性', '称呼', '风格', '自定义指令'],
        },
        {
          id: 'personalization:shortcuts',
          tab: 'personalization',
          section: 'shortcuts',
          isPrimaryTabEntry: false,
          label: personalizationCopy.tabShortcuts,
          groupLabel: personalizationGroupLabel,
          iconPaths: ['M4 6h16a2 2 0 012 2v8a2 2 0 01-2 2H4a2 2 0 01-2-2V8a2 2 0 012-2zm3 4h.01M11 10h.01M15 10h.01M17 14H7'],
          keywords: ['shortcuts', 'hotkey', 'keyboard', '快捷键', '热键'],
        },
        {
          id: 'personalization:memory',
          tab: 'personalization',
          section: 'memory',
          isPrimaryTabEntry: false,
          label: personalizationCopy.tabMemory,
          groupLabel: personalizationGroupLabel,
          iconPaths: ['M12 6.253v13m0-13C10.832 5.477 9.246 5 7.5 5S4.168 5.477 3 6.253v13C4.168 18.477 5.754 18 7.5 18s3.332.477 4.5 1.253m0-13C13.168 5.477 14.754 5 16.5 5c1.747 0 3.332.477 4.5 1.253v13C19.832 18.477 18.247 18 16.5 18c-1.746 0-3.332.477-4.5 1.253'],
          keywords: ['memory', 'wiki', '记忆', '用户记忆'],
        },
        {
          id: 'personalization:profile',
          tab: 'personalization',
          section: 'profile',
          isPrimaryTabEntry: false,
          label: personalizationCopy.tabProfile,
          groupLabel: personalizationGroupLabel,
          iconPaths: ['M16 8v8m-4-5v5m-4-2v2m-2 4h12a2 2 0 002-2V6a2 2 0 00-2-2H6a2 2 0 00-2 2v12a2 2 0 002 2z'],
          keywords: ['usage', 'token', 'activity', 'heatmap', '用户资料', '用量', '活动'],
        },
      ],
    },
    {
      id: 'agents',
      label: agentsGroupLabel,
      items: [
        {
          id: 'models',
          tab: 'models',
          isPrimaryTabEntry: true,
          label: t('settings.nav.models'),
          groupLabel: agentsGroupLabel,
          iconPaths: [
            'M4 7c0 1.657 3.582 3 8 3s8-1.343 8-3-3.582-3-8-3-8 1.343-8 3z',
            'M4 7v10c0 1.657 3.582 3 8 3s8-1.343 8-3V7',
            'M4 12c0 1.657 3.582 3 8 3s8-1.343 8-3',
          ],
          keywords: ['models', 'provider', 'api', 'key', 'llm', '模型', '提供商', '密钥'],
        },
        {
          id: 'compaction',
          tab: 'compaction',
          isPrimaryTabEntry: true,
          label: t('settings.nav.compaction'),
          groupLabel: agentsGroupLabel,
          iconPaths: ['M4 6h16M4 12h10M4 18h14M18 10l2 2-2 2'],
          keywords: ['compaction', 'bypass', 'image', 'speech', 'audio', '其它模型', '旁路', '压缩', '生图', '语音'],
        },
        {
          id: 'agents',
          tab: 'agents',
          isPrimaryTabEntry: true,
          label: t('settings.nav.agents'),
          groupLabel: agentsGroupLabel,
          iconPaths: ['M9.75 17L9 20l-1 1h8l-1-1-.75-3M3 13h18M5 17h14a2 2 0 002-2V5a2 2 0 00-2-2H5a2 2 0 00-2 2v10a2 2 0 002 2z'],
          keywords: ['agents', 'prompt', '智能体', '角色'],
        },
        {
          id: 'teams:teams',
          tab: 'teams',
          section: 'teams',
          isPrimaryTabEntry: true,
          label: t('settings.teams.tabTeams'),
          groupLabel: agentsGroupLabel,
          iconPaths: ['M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0z'],
          keywords: ['teams', 'collab', '团队', '协同'],
        },
        {
          id: 'teams:external',
          tab: 'teams',
          section: 'external',
          isPrimaryTabEntry: false,
          label: t('settings.teams.tabExternal'),
          groupLabel: agentsGroupLabel,
          iconPaths: ['M13.828 10.172a4 4 0 00-5.656 0l-4 4a4 4 0 105.656 5.656l1.102-1.101m-.758-4.899a4 4 0 005.656 0l4-4a4 4 0 00-5.656-5.656l-1.1 1.1'],
          keywords: ['external', 'acp', 'a2a', '外部连接', '远程智能体'],
        },
        {
          id: 'mcp',
          tab: 'mcp',
          isPrimaryTabEntry: true,
          label: t('settings.nav.mcp'),
          groupLabel: agentsGroupLabel,
          iconPaths: ['M5 12h14M5 12a7 7 0 0114 0M5 12a7 7 0 0014 0M12 5V3m0 18v-2m7-7h2M3 12h2'],
          keywords: ['mcp', 'tools', 'server', '工具', '服务'],
        },
        {
          id: 'skills',
          tab: 'skills',
          isPrimaryTabEntry: true,
          label: t('settings.nav.skills'),
          groupLabel: agentsGroupLabel,
          iconPaths: [
            'M22 9l-10-5L2 9l10 5 10-5z',
            'M6 11.5V17c0 1.4 2.7 2.5 6 2.5s6-1.1 6-2.5v-5.5',
          ],
          keywords: ['skills', 'skill', 'skill.md', '技能'],
        },
        {
          id: 'browser',
          tab: 'browser',
          isPrimaryTabEntry: true,
          label: t('settings.nav.browser'),
          groupLabel: agentsGroupLabel,
          iconPaths: [
            'M12 21a9 9 0 100-18 9 9 0 000 18z',
            'M3.6 9h16.8M3.6 15h16.8M12 3a14.5 14.5 0 010 18M12 3a14.5 14.5 0 000 18',
          ],
          keywords: ['browser', 'automation', 'ua', 'user-agent', 'webview', '浏览器', '自动化', '清洗'],
        },
      ],
    },
    {
      id: 'connections',
      label: connectionsGroupLabel,
      items: [
        {
          id: 'security',
          tab: 'security',
          isPrimaryTabEntry: true,
          label: securityCopy.page,
          groupLabel: connectionsGroupLabel,
          iconPaths: ['M12 3l8 4v5c0 5-8 9-8 9s-8-4-8-9V7l8-4zM8 12l3 3 5-6'],
          keywords: ['security', 'sandbox', 'rules', 'permission', '安全', '沙箱', '权限', '规则'],
        },
        {
          id: 'remote:backends',
          tab: 'remote',
          section: 'backends',
          isPrimaryTabEntry: true,
          label: t('settings.remote.tabBackends'),
          groupLabel: connectionsGroupLabel,
          iconPaths: ['M5 12h14M5 12a2 2 0 01-2-2V6a2 2 0 012-2h14a2 2 0 012 2v4a2 2 0 01-2 2M5 12a2 2 0 00-2 2v4a2 2 0 002 2h14a2 2 0 002-2v-4a2 2 0 00-2-2'],
          experimental: true,
          keywords: ['remote', 'backends', 'server', '远程', '后端'],
        },
        {
          id: 'remote:code',
          tab: 'remote',
          section: 'code',
          isPrimaryTabEntry: false,
          label: t('settings.remote.tabCode'),
          groupLabel: connectionsGroupLabel,
          iconPaths: ['M15 7a2 2 0 012 2m4 0a6 6 0 01-7.743 5.743L11 17H9v2H7v2H4a1 1 0 01-1-1v-2.586a1 1 0 01.293-.707l5.964-5.964A6 6 0 1121 9z'],
          experimental: true,
          keywords: ['pairing', 'code', 'mobile', '配对码', '接入码', '手机'],
        },
        {
          id: 'remote:devices',
          tab: 'remote',
          section: 'devices',
          isPrimaryTabEntry: false,
          label: t('settings.remote.tabDevices'),
          groupLabel: connectionsGroupLabel,
          iconPaths: ['M8 3h8a2 2 0 012 2v14a2 2 0 01-2 2H8a2 2 0 01-2-2V5a2 2 0 012-2zM11 18h2'],
          experimental: true,
          keywords: ['devices', 'paired', 'revoke', '设备', '配对'],
        },
      ],
    },
    {
      id: 'data',
      label: dataGroupLabel,
      items: [
        {
          id: 'data:storage',
          tab: 'data',
          section: 'storage',
          isPrimaryTabEntry: true,
          label: t('settings.data.tabStorage'),
          groupLabel: dataGroupLabel,
          iconPaths: ['M3 7a2 2 0 012-2h4l2 2h8a2 2 0 012 2v8a2 2 0 01-2 2H5a2 2 0 01-2-2V7z'],
          keywords: ['data', 'storage', 'directory', 'skill', '数据', '存储', '目录'],
        },
        {
          id: 'data:cleanup',
          tab: 'data',
          section: 'cleanup',
          isPrimaryTabEntry: false,
          label: t('settings.data.tabCleanup'),
          groupLabel: dataGroupLabel,
          iconPaths: ['M19 7l-.867 12.142A2 2 0 0116.138 21H7.862a2 2 0 01-1.995-1.858L5 7m5 4v6m4-6v6m1-10V4a1 1 0 00-1-1h-4a1 1 0 00-1 1v3M4 7h16'],
          keywords: ['cleanup', 'clear', 'sessions', '清理', '清除'],
        },
        {
          id: 'data:transfer',
          tab: 'data',
          section: 'transfer',
          isPrimaryTabEntry: false,
          label: t('settings.data.tabTransfer'),
          groupLabel: dataGroupLabel,
          iconPaths: ['M8 7h12m0 0l-4-4m4 4l-4 4m0 6H4m0 0l4 4m-4-4l4-4'],
          keywords: ['transfer', 'import', 'export', 'migration', '迁移', '导入', '导出'],
        },
      ],
    },
    {
      id: 'system',
      label: systemGroupLabel,
      items: [
        {
          id: 'git',
          tab: 'git',
          isPrimaryTabEntry: true,
          label: t('settings.nav.git'),
          groupLabel: systemGroupLabel,
          iconPaths: ['M6 3v12M21 6a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM18 9a9 9 0 0 1-9 9'],
          keywords: ['git', 'version control', 'worktree', 'runtime', '版本控制', '工作树', '运行时'],
        },
      ],
    },
  ];

  if (pluginSettingsTabs.length > 0) {
    const extGroupLabel = t('settings.navGroups.extensions');
    groups.push({
      id: 'extensions',
      label: extGroupLabel,
      items: pluginSettingsTabs.map(tab => {
        const title = resolveSettingsTabTitle(tab.title);
        return {
          id: tab.key,
          tab: tab.key,
          isPrimaryTabEntry: true,
          label: title,
          groupLabel: extGroupLabel,
          iconPaths: [tab.iconPath || DEFAULT_PLUGIN_TAB_ICON],
          pluginId: tab.pluginId,
          keywords: [title, tab.key, tab.pluginId],
        };
      }),
    });
  }

  return groups;
}

export function filterSettingsNavGroups(
  groups: readonly SettingsNavGroup[],
  rawQuery: string,
): SettingsNavGroup[] {
  const query = rawQuery.trim().toLowerCase();
  if (!query) return [...groups];
  return groups
    .map(group => ({
      ...group,
      items: group.items.filter(item =>
        item.label.toLowerCase().includes(query)
        || (item.groupLabel?.toLowerCase().includes(query) ?? false)
        || item.keywords.some(keyword => keyword.toLowerCase().includes(query)),
      ),
    }))
    .filter(group => group.items.length > 0);
}
