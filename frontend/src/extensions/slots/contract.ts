import type {Component} from 'vue';

/** 统一的可撤销清理句柄：调用即回收对应的注册、监听或声明。 */
export type Disposable = () => void;

/**
 * 槽位契约表（空接口，由各业务域通过 `declare module` 扩充）。
 * 中央内核文件严禁出现任何具体业务槽位名。
 */
export interface SlotMap {}

/** 已声明的槽位名称联合类型。 */
export type SlotName = keyof SlotMap & string;

/** 五种槽位分派语义，对应 DSH `SlotKind`。 */
export type SlotKind = 'single' | 'list' | 'keyed' | 'chain' | 'hoc';

/** 单条 `SlotMap` 声明结构。 */
export interface SlotEntryDef<
  Owner extends object = object,
  EntryKey extends string = string,
  Matched = unknown,
> {
  readonly kind: SlotKind;
  readonly owner?: Owner;
  readonly entryKey?: EntryKey;
  readonly matched?: Matched;
}

/** 提取槽位的宿主入参类型（未声明 owner 时退化为 `object`）。 */
export type SlotOwner<K extends SlotName> =
  SlotMap[K] extends { readonly owner: infer O extends object } ? O : object;

/** 提取槽位的分派模式。 */
export type SlotKindValue<K extends SlotName> =
  SlotMap[K] extends { readonly kind: infer Kind extends SlotKind } ? Kind : SlotKind;

/** 提取 `keyed` 槽位的分派键域。 */
export type SlotEntryKey<K extends SlotName> =
  SlotMap[K] extends { readonly entryKey: infer EK extends string } ? EK : string;

/** 提取 `chain` 槽位选择器产出的匹配数据类型。 */
export type SlotMatched<K extends SlotName> =
  SlotMap[K] extends { readonly matched: infer M } ? M : unknown;

/** `single` 槽位贡献项。 */
export interface SingleContribution<Owner extends object = object> {
  readonly key: string;
  readonly component: Component<Owner>;
  readonly order?: number;
}

/** `list` 槽位贡献项。 */
export interface ListContribution<Owner extends object = object> {
  readonly key: string;
  readonly component: Component<Owner>;
  readonly order?: number;
  readonly label?: string;
  readonly iconPath?: string;
}

/** `keyed` 槽位贡献项。 */
export interface KeyedContribution<Owner extends object = object, EntryKey extends string = string> {
  readonly key: string;
  readonly entryKey: EntryKey;
  readonly component: Component<Owner>;
  readonly order?: number;
}

/**
 * `chain` 槽位贡献项：`select` 必须为纯函数，返回值直接作为组件的 `matched` prop。
 *
 * <p>不抢时必须返回 `null`（运行期把 `false` 也当未命中，但别依赖那层宽容）：
 * 命中后宿主内置视图会被整块替掉，误命中等于把面板变空白。</p>
 */
export interface ChainContribution<Owner extends object = object, Matched = unknown> {
  readonly key: string;
  readonly priority?: number;
  readonly select: (owner: Owner) => Matched | null;
  readonly component: Component<Owner & { readonly matched: Matched }>;
}

/** `hoc` 槽位贡献项：通过 Vue 默认插槽包裹内层组件或宿主默认实现。 */
export interface HocContribution<Owner extends object = object> {
  readonly key: string;
  readonly order?: number;
  readonly entryKey?: string;
  readonly component: Component<Owner>;
}

/** 按槽位 `kind` 自动收窄贡献项类型。 */
export type SlotContribution<K extends SlotName> =
  SlotKindValue<K> extends 'single' ? SingleContribution<SlotOwner<K>>
  : SlotKindValue<K> extends 'list' ? ListContribution<SlotOwner<K>>
  : SlotKindValue<K> extends 'keyed' ? KeyedContribution<SlotOwner<K>, SlotEntryKey<K>>
  : SlotKindValue<K> extends 'chain' ? ChainContribution<SlotOwner<K>, SlotMatched<K>>
  : SlotKindValue<K> extends 'hoc' ? HocContribution<SlotOwner<K>>
  : never;

/** 宿主声明槽位时传入的运行时规格。 */
export interface SlotDeclaration<K extends SlotName = SlotName> {
  readonly kind: SlotKindValue<K>;
}
