/**
 * 「更多操作」菜单的菜单项契约。
 *
 * <p>单独放一个模块而不是写在 SFC 里：`<script setup>` 不允许 ES 模块导出，
 * 消费方（设置页等）需要这个类型。</p>
 */
import type {IconArray} from '@hugeicons/vue';

export interface ActionMenuItem {
  readonly key: string;
  readonly label: string;
  /** 行首图标：有它时菜单项是「图标 + 文案」的单行陈列，不传就只有文案。 */
  readonly icon?: IconArray;
  /** 悬停/读屏补充说明，写清这一步会改动什么。 */
  readonly hint?: string;
  readonly disabled?: boolean;
  /** 单选/勾选态：用于「切换后端」等需要标出当前生效项的菜单条目。 */
  readonly checked?: boolean;
  /**
   * 在该项之前画一条分隔线。
   *
   * <p>只在视觉上分组，不进键盘/读屏的导航序列（`role="separator"` 不参与 menuitem 循环），
   * 否则上下键会停在一个按不动的元素上。</p>
   */
  readonly separatorBefore?: boolean;
  /** 一级子菜单条目；存在时该项作为子菜单触发器，不再直接触发 onSelect。 */
  readonly children?: readonly ActionMenuItem[];
  readonly onSelect?: () => void | Promise<void>;
}
