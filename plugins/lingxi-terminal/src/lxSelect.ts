/**
 * 宿主通用下拉：从 `globalThis.LingXi.components` 取，插件不重写一份。
 *
 * <p>重写一份的代价是主题、键盘与无障碍各走一套，用户会看到两个风格不同的下拉。
 * 宿主在 `main.ts` 里先 `registerHostComponent('LxSelect', ...)` 再加载插件，取不到说明装配顺序被改了，直接抛错更快暴露。</p>
 */
interface HostComponents {
  readonly LxSelect?: unknown;
}

function resolveHostSelect(): unknown {
  const host = (globalThis as unknown as {LingXi?: {components?: HostComponents}}).LingXi;
  const component = host?.components?.LxSelect;
  if (!component) throw new Error('终端插件需要宿主 LxSelect：globalThis.LingXi.components 里没有');
  return component;
}

export const LxSelect = resolveHostSelect() as never;
export default LxSelect;
