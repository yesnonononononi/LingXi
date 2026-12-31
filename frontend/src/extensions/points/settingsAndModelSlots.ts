import type {Disposable} from '../slots/contract';
import type {SlotRegistry} from '../slots/registry';

/**
 * C2-B 设置页与模型管理扩展点声明：
 * 覆盖设置弹窗顶栏、导航栏、各内置 Tab 页签以及独立模型管理视图。
 */
declare module '../slots/contract' {
  interface SlotMap {
    /** 设置弹窗外层面板容器（承载背景材质与圆角边框）。 */
    'settings.modal.shell': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean; readonly activeTab: string; readonly panelClass: string};
    };
    /** 设置弹窗顶栏。 */
    'settings.modal.header': {
      readonly kind: 'single';
      readonly owner: {readonly activeTab: string; readonly isDark: boolean};
    };
    /** 设置弹窗左侧导航栏。 */
    'settings.modal.nav': {
      readonly kind: 'single';
      readonly owner: {readonly activeTab: string; readonly isDark: boolean};
    };
    /** 「常规」设置页。 */
    'settings.tab.general': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「个性设置」设置页。 */
    'settings.tab.personalization': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「插件」设置页。 */
    'settings.tab.plugins': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「模型」设置页。 */
    'settings.tab.models': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「上下文压缩」设置页。 */
    'settings.tab.compaction': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「智能体」设置页。 */
    'settings.tab.agents': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「团队」设置页。 */
    'settings.tab.teams': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「MCP」设置页。 */
    'settings.tab.mcp': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「技能」设置页。 */
    'settings.tab.skills': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「数据管理」设置页。 */
    'settings.tab.data': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「安全」设置页。 */
    'settings.tab.security': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「远程接入」设置页。 */
    'settings.tab.remote': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「关于」设置页。 */
    'settings.tab.about': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「版本控制」设置页。 */
    'settings.tab.git': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 「浏览器」设置页。 */
    'settings.tab.browser': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 独立模型列表视图。 */
    'model.list.view': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean; readonly total: number};
    };
    /** 独立模型新建/编辑表单视图。 */
    'model.form.view': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean; readonly isEdit: boolean};
    };
  }
}

export const SETTINGS_AND_MODEL_SLOT_NAMES = [
  'settings.modal.shell',
  'settings.modal.header',
  'settings.modal.nav',
  'settings.tab.general',
  'settings.tab.personalization',
  'settings.tab.plugins',
  'settings.tab.models',
  'settings.tab.compaction',
  'settings.tab.agents',
  'settings.tab.teams',
  'settings.tab.mcp',
  'settings.tab.skills',
  'settings.tab.data',
  'settings.tab.security',
  'settings.tab.remote',
  'settings.tab.about',
  'settings.tab.git',
  'settings.tab.browser',
  'model.list.view',
  'model.form.view',
] as const;

/** 声明设置与模型管理扩展槽位。 */
export function declareSettingsAndModelSlots(registry: SlotRegistry): Disposable[] {
  return registry.declareSingleSlots(SETTINGS_AND_MODEL_SLOT_NAMES);
}
