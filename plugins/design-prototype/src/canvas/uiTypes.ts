/** 宿主 `types/ui.ts` 里 SelectOption 的插件副本（只搬画布用到的字段形状）。 */
export interface SelectOption<T extends string | number = string> {
  label: string;
  value: T;
  description?: string;
  avatar?: string;
  disabled?: boolean;
  group?: string;
  groupIcon?: string;
  groupCount?: number;
}
