import {parseShortcut} from '../utils/shortcuts';

/**
 * 规范绑定文本 → Electron accelerator。
 *
 * <p>两套词表真的不同名的只有方向键与 Enter：Electron 认 `Up` / `Return`，
 * 我们的规范文本用 DOM 名（`ArrowUp` / `Enter`）。翻译不过来就返回 null，
 * 由调用方跳过而不是把一个必然失败的热键注册进去。</p>
 */
const NAMED_KEYS: Readonly<Record<string, string>> = {
  Enter: 'Return',
  Escape: 'Escape',
  Tab: 'Tab',
  Space: 'Space',
  Backspace: 'Backspace',
  Delete: 'Delete',
  Insert: 'Insert',
  ArrowUp: 'Up',
  ArrowDown: 'Down',
  ArrowLeft: 'Left',
  ArrowRight: 'Right',
  Home: 'Home',
  End: 'End',
  PageUp: 'PageUp',
  PageDown: 'PageDown',
};

export function toElectronAccelerator(text: string | null | undefined): string | null {
  const binding = parseShortcut(text);
  if (!binding) return null;
  const parts: string[] = [];
  if (binding.mod) parts.push('CommandOrControl');
  if (binding.alt) parts.push('Alt');
  if (binding.shift) parts.push('Shift');
  const key = NAMED_KEYS[binding.key] ?? (binding.key.length === 1 ? binding.key : null);
  if (!key) return null;
  parts.push(key);
  return parts.join('+');
}

export interface SystemShortcutEntry {
  readonly id: string;
  /** 已翻译成 Electron accelerator 的组合键。 */
  readonly accelerator: string;
}

/**
 * 把「应用失焦也生效」的动作同步给主进程。
 *
 * <p>整表覆盖式同步：主进程先注销自己登记过的全部热键再按这张表重注册，
 * 所以停用插件、改键、卸载都不需要单独的注销通道。注册失败（被别的应用占用）
 * 的动作 id 会回来，供设置页提示，不静默假装成功。</p>
 */
export async function syncSystemShortcuts(entries: readonly SystemShortcutEntry[]): Promise<readonly string[]> {
  const api = typeof window === 'undefined' ? undefined : window.electronAPI?.shortcuts;
  if (!api) return [];
  try {
    const result = await api.syncSystem([...entries]);
    return result?.failed ?? [];
  } catch {
    return entries.map(entry => entry.id);
  }
}

/** 订阅系统级热键触发；返回取消订阅函数。Web 端与不支持的环境返回 no-op。 */
export function onSystemShortcutTriggered(handler: (actionId: string) => void): () => void {
  const api = typeof window === 'undefined' ? undefined : window.electronAPI?.shortcuts;
  if (!api?.onTriggered) return () => undefined;
  return api.onTriggered(handler);
}
