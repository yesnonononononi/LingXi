/**
 * 「更多操作」菜单的菜单项契约。
 *
 * <p>单独放一个模块而不是写在 SFC 里：`<script setup>` 不允许 ES 模块导出，
 * 消费方（设置页等）需要这个类型。</p>
 */
export interface ActionMenuItem {
  readonly key: string;
  readonly label: string;
  /** 悬停/读屏补充说明，写清这一步会改动什么。 */
  readonly hint?: string;
  readonly disabled?: boolean;
  /**
   * 在该项之前画一条分隔线。
   *
   * <p>只在视觉上分组，不进键盘/读屏的导航序列（`role="separator"` 不参与 menuitem 循环），
   * 否则上下键会停在一个按不动的元素上。</p>
   */
  readonly separatorBefore?: boolean;
  readonly onSelect: () => void | Promise<void>;
}
