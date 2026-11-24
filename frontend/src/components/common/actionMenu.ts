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
  readonly onSelect: () => void | Promise<void>;
}
