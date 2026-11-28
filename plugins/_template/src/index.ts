/**
 * 插件模板入口：演示「构建期样式 + 设置页 Tab」的最小形态。
 *
 * <p>四条硬约束（宿主用 Blob/data URL 执行本文件，越界就是白屏）：</p>
 * <ol>
 *   <li>产物必须是**单文件 ESM、无外部 import** —— 所以这里不能 `import vue from 'vue'`；</li>
 *   <li>Vue 只能从 `globalThis.LingXi.vue` 取，各自打包一份会让响应式与宿主分裂；</li>
 *   <li>样式通过 `manifest.frontend.styles` 声明，**宿主负责注入与清理**，插件不要自己
 *       `document.head.appendChild(<style>)`；</li>
 *   <li>CSS 用 `*.module.css`，类名构建期哈希，别写全局选择器。</li>
 * </ol>
 */
import styles from './template.module.css';

/** 宿主暴露的最小 Vue 面（真实类型由宿主声明合并提供，插件侧只取自己要用的两个函数）。 */
interface HostVue {
  defineComponent(options: Record<string, unknown>): unknown;
  h(tag: string, props?: Record<string, unknown> | null, children?: unknown): unknown;
}

/**
 * 设置页 Tab 的贡献形态（= 宿主的 `SettingsTabContribution`）。
 *
 * <p>`id` 只在本插件内唯一，宿主拼成 `<插件 id>/<id>` 当 Tab 键；导航条显示的是 `title`，
 * 图标画 `iconPath`（24x24 描边 path），`order` 决定排在内置 Tab 之后的先后。</p>
 */
interface SettingsTabContribution {
  readonly id: string;
  readonly title: string;
  readonly component: unknown;
  readonly iconPath?: string;
  readonly order?: number;
}

/** 插件上下文：只声明本模板真正用到的能力，其余按需增补。 */
interface PluginContext {
  registerSettingsTab(tab: SettingsTabContribution): () => void;
}

const TAB_ICON_PATH = 'M4 6h16M4 12h16M4 18h10';

function resolveHostVue(): HostVue {
  const host = (globalThis as unknown as {LingXi?: {vue?: HostVue}}).LingXi;
  if (!host?.vue) throw new Error('插件模板: 宿主没有暴露 globalThis.LingXi.vue');
  return host.vue;
}

export function apply(ctx: PluginContext): () => void {
  const {defineComponent, h} = resolveHostVue();

  const TemplateCard = defineComponent({
    name: 'TemplateCard',
    setup() {
      return () =>
        h('div', {class: styles.card}, [
          h('span', {class: styles.title}, '插件模板'),
          h('span', {class: styles.hint}, '样式由 manifest.frontend.styles 声明，宿主注入 dist/index.css'),
        ]);
    },
  });

  return ctx.registerSettingsTab({
    id: 'template',
    title: '插件模板',
    iconPath: TAB_ICON_PATH,
    order: 100,
    component: TemplateCard,
  });
}

export default apply;
