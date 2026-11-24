import type {Component} from 'vue';

/**
 * 可被插件复用的宿主组件白名单。
 *
 * <p>插件不能 `import` 宿主的 `.vue`（产物必须单文件、无外部 import），
 * 而这些组件的主题、键盘与无障碍行为又不该让每个插件各写一份，所以由宿主装配阶段登记，
 * 经 `globalThis.LingXi.components` 以只读快照交给插件。</p>
 *
 * <p>登记只能在应用启动装配阶段做（`main.ts`），必须在插件激活之前完成；
 * 放开一个组件等于承诺长期兼容，别把业务组件塞进来。</p>
 */
const registry = new Map<string, Component>();

export function registerHostComponent(name: string, component: Component): void {
  registry.set(name, component);
}

/** 只读快照：插件拿到后不会因为宿主后来补登记而变化。 */
export function freezeHostComponents(): Readonly<Record<string, Component>> {
  return Object.freeze(Object.fromEntries(registry));
}

/** 仅测试隔离用。 */
export function resetHostComponents(): void {
  registry.clear();
}
