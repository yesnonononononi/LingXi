/**
 * 插件与宿主上下文的唯一持有处。
 *
 * <p>组件的 props 只带预览面板的 owner（会话、动作），工作区写盘与设计画布 MCP 是
 * `activate(ctx)` 时才拿到的受信能力，只能经这里传下去。绑定点在 `activate`，早于任何组件挂载。</p>
 */
import type {PluginCtx} from './contract';

let bound: PluginCtx | null = null;

export function bindHostContext(ctx: PluginCtx): void {
  bound = ctx;
}

export function hostContext(): PluginCtx {
  if (!bound) throw new Error('设计原型插件还没激活：hostContext 取不到工作区能力');
  return bound;
}

export function releaseHostContext(): void {
  bound = null;
}
