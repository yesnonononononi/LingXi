/**
 * 宿主通用下拉：从 `globalThis.LingXi.components` 取，与全站下拉风格、键盘导航及无障碍保持一致。
 */
interface HostComponents {
  readonly LxSelect?: unknown;
}

function resolveHostSelect(): unknown {
  const host = (globalThis as unknown as {LingXi?: {components?: HostComponents}}).LingXi;
  const component = host?.components?.LxSelect;
  if (!component) throw new Error('3D 模型插件需要宿主 LxSelect：globalThis.LingXi.components 里没有');
  return component;
}

export const LxSelect = resolveHostSelect() as never;
export default LxSelect;
