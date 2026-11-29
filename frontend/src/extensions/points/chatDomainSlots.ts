/**
 * C2-A 对话主链路扩展点声明：
 * 覆盖欢迎页、顶栏、输入菜单/附件栏、过程分段、改动清单与工作区面板。
 */
declare module '../slots/contract' {
  interface SlotMap {
    /** 对话顶栏（标题、预览切换与用量审计入口）。 */
    'conversation.header.bar': {
      readonly kind: 'single';
      readonly owner: {
        readonly sessionId: string | number | undefined;
        readonly title: string;
        readonly isDark: boolean;
      };
    };
    /** 欢迎页主体。 */
    'conversation.welcome.view': {
      readonly kind: 'single';
      readonly owner: {readonly isDark: boolean};
    };
    /** 输入舱图片与附件 chips 栏。 */
    'conversation.input.attachmentRail': {
      readonly kind: 'single';
      readonly owner: {
        readonly count: number;
        readonly maxImages: number | undefined;
      };
    };
    /** 输入舱「+」分组菜单。 */
    'conversation.input.plusMenu': {
      readonly kind: 'single';
      readonly owner: {
        readonly isDark: boolean;
        readonly isPlanMode: boolean;
      };
    };
    /** 输入舱执行权限菜单。 */
    'conversation.input.accessMenu': {
      readonly kind: 'single';
      readonly owner: {
        readonly isDark: boolean;
        readonly accessMode: string;
        readonly envType: string;
      };
    };
    /** 输入舱思考强度控件（按钮 + 档位浮层 + 滑块），受控：档位与开合都由宿主裁决。 */
    'conversation.input.effort': {
      readonly kind: 'single';
      readonly owner: ChatInputEffortSlotProps;
    };
    /** 过程面板内的单段过程视图。 */
    'conversation.process.segment': {
      readonly kind: 'single';
      readonly owner: {
        readonly visible: boolean;
        readonly isDark: boolean;
        readonly sessionId: string | number | undefined;
      };
    };
    /** 轮次尾部改动文件清单卡片。 */
    'conversation.turn.fileChangeCard': {
      readonly kind: 'single';
      readonly owner: {
        readonly sessionId: string | number | undefined;
        readonly isDark: boolean;
        readonly count: number;
      };
    };
    /** 预览面板内的工作区文件树。 */
    'conversation.workspace.fileTree': {
      readonly kind: 'single';
      readonly owner: {
        readonly sessionId: string | number | undefined;
        readonly activePath: string;
      };
    };
    /** 工作空间新建/编辑弹窗。 */
    'conversation.workspace.modal': {
      readonly kind: 'single';
      readonly owner: {
        readonly isOpen: boolean;
        readonly isDark: boolean;
      };
    };
  }
}

export const CHAT_DOMAIN_SLOT_NAMES = [
  'conversation.header.bar',
  'conversation.welcome.view',
  'conversation.input.attachmentRail',
  'conversation.input.plusMenu',
  'conversation.input.accessMenu',
  'conversation.input.effort',
  'conversation.process.segment',
  'conversation.turn.fileChangeCard',
  'conversation.workspace.fileTree',
  'conversation.workspace.modal',
] as const;

import type {Disposable} from '../slots/contract';
import type {SlotRegistry} from '../slots/registry';
import type {ChatInputEffortSlotProps} from '../../types/chatInputSlots';

/** 声明对话主链路扩展槽位。 */
export function declareChatDomainSlots(registry: SlotRegistry): Disposable[] {
  return registry.declareSingleSlots(CHAT_DOMAIN_SLOT_NAMES);
}
