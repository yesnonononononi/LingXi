import {shallowReactive} from 'vue';
import {
  HOST_SHORTCUT_DESCRIPTORS,
  HOST_SHORTCUT_OWNER,
  canonicalShortcutText,
  validateShortcutText,
  type ShortcutDescriptor,
  type ShortcutScope,
} from '../utils/shortcuts';

/** 插件动作 id 前缀：`plugin:<插件 id>:<动作 id>`，同时是归属判定的唯一依据。 */
export const PLUGIN_SHORTCUT_PREFIX = 'plugin:';

/** 组合插件动作 id；插件与宿主动作共用一张绑定表，靠这个前缀区分归属。 */
export function pluginShortcutId(pluginId: string, actionId: string): string {
  return `${PLUGIN_SHORTCUT_PREFIX}${pluginId}:${actionId}`;
}

/** 是否为插件声明的动作。 */
export function isPluginShortcut(actionId: string): boolean {
  return actionId.startsWith(PLUGIN_SHORTCUT_PREFIX);
}

/** 从动作 id 反查插件 id；内置动作返回 null。 */
export function pluginIdOfShortcut(actionId: string): string | null {
  if (!isPluginShortcut(actionId)) return null;
  const rest = actionId.slice(PLUGIN_SHORTCUT_PREFIX.length);
  const split = rest.indexOf(':');
  return split > 0 ? rest.slice(0, split) : null;
}

/**
 * 动作注册表：内置动作与插件动作共用的唯一动作真源。
 *
 * <p>响应式数组而不是普通 Map：设置页分组列表、冲突检测、窗口分发都直接读它，
 * 插件启停时三处同时跟着变 —— 不存在"注册了但设置页看不见"的中间态。</p>
 */
const descriptors = shallowReactive<ShortcutDescriptor[]>([...HOST_SHORTCUT_DESCRIPTORS]);

/** 当前全部动作（内置在前，插件按声明顺序追加）。 */
export function listShortcuts(): readonly ShortcutDescriptor[] {
  return descriptors;
}

/** 按 id 找动作。 */
export function findShortcutDescriptor(actionId: string): ShortcutDescriptor | undefined {
  return descriptors.find(descriptor => descriptor.id === actionId);
}

export interface DeclareShortcutSpec {
  readonly id: string;
  readonly label: string;
  /** 缺省 `global`：插件动作默认走窗口级分发。 */
  readonly scope?: ShortcutScope;
  readonly defaultKeys: string;
  /** 应用失焦时也触发；仅 `global` 范围支持。 */
  readonly system?: boolean;
  /** 归属插件 id；内置动作用 `host`。 */
  readonly owner?: string;
  readonly ownerLabel?: string;
}

/**
 * 声明一个动作。
 *
 * <p>默认绑定非法时**立即抛错**：这是插件开发期就能发现的错误，等到用户按键没反应再排查
 * 等于把问题推给用户。重复声明同 id 视为插件重装，替换旧描述符而不是并存。</p>
 */
export function declareShortcut(spec: DeclareShortcutSpec): () => void {
  const id = spec.id.trim();
  if (!id) throw new Error('快捷键动作 id 不能为空');
  const scope: ShortcutScope = spec.scope ?? 'global';
  if (scope !== 'global' && scope !== 'input') {
    throw new Error(`快捷键动作 ${id} 的 scope 非法: ${String(scope)}`);
  }
  if (spec.system === true && scope !== 'global') {
    throw new Error(`快捷键动作 ${id} 声明了 system，但输入框范围的动作只在输入框内生效`);
  }
  const defaultKeys = canonicalShortcutText(spec.defaultKeys);
  if (!defaultKeys) throw new Error(`快捷键动作 ${id} 的默认组合无法解析: ${spec.defaultKeys}`);
  const problem = validateShortcutText(defaultKeys, scope);
  if (problem) throw new Error(`快捷键动作 ${id} 的默认组合不合法（${problem}）: ${defaultKeys}`);

  const descriptor: ShortcutDescriptor = {
    id,
    label: spec.label.trim() || id,
    owner: spec.owner ?? HOST_SHORTCUT_OWNER,
    ownerLabel: spec.ownerLabel,
    scope,
    defaultKeys,
    system: spec.system === true,
  };

  const existing = descriptors.findIndex(item => item.id === id);
  if (existing >= 0) descriptors.splice(existing, 1);
  descriptors.push(descriptor);

  let disposed = false;
  return () => {
    if (disposed) return;
    disposed = true;
    const index = descriptors.findIndex(item => item.id === id);
    if (index >= 0) descriptors.splice(index, 1);
  };
}

/** 回收某个归属的全部动作（插件停用/卸载时的兜底，正常路径由 Disposable 完成）。 */
export function revokeShortcutsOfOwner(owner: string): void {
  for (let index = descriptors.length - 1; index >= 0; index--) {
    if (descriptors[index]?.owner === owner) descriptors.splice(index, 1);
  }
}

/** 仅用于测试隔离：把注册表恢复成只有内置动作的初始态。 */
export function resetShortcutRegistry(): void {
  descriptors.splice(0, descriptors.length, ...HOST_SHORTCUT_DESCRIPTORS);
}
