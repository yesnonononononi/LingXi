import {computed, onBeforeUnmount, onMounted, ref, watch} from 'vue';
import {PersonalizationAPI} from '../services/personalization';
import {isOk} from '../utils/api';
import {
    formatShortcutLabel,
    matchesShortcut,
    normalizeShortcutMap,
    type ShortcutDescriptor,
    type ShortcutKeyEvent,
    type ShortcutMap,
} from '../utils/shortcuts';
import {listShortcuts} from '../shortcuts/actionRegistry';
import {onSystemShortcutTriggered, syncSystemShortcuts, toSystemShortcutAccelerator} from '../shortcuts/systemShortcuts';

/**
 * 运行时快捷键绑定：模块级单例。
 *
 * <p>为什么不是组件内的 ref：窗口级监听、输入框的发送判定、设置页的展示要读**同一份**绑定，
 * 三处各持一份就会出现「设置页显示 Ctrl+B，实际按的还是 Enter」。真源在后端个性化配置
 * （`personalization.json`），这里只是它在本窗口的镜像：{@link loadShortcutBindings} 拉一次，
 * 设置页保存后 {@link applyShortcutBindings} 立刻覆盖。</p>
 */

/** 后端下发的原文：只存原始映射，动作表变化（插件启停）时重新收敛，不用回读后端。 */
const rawBindings = ref<Record<string, string>>({});
/** 是否已从后端读过一次（失败也置 true：回落默认值必须可用，不能卡在未知态）。 */
const ready = ref(false);
let loading: Promise<void> | null = null;

/**
 * 当前生效的完整绑定表。
 *
 * <p>从 {@link rawBindings} + 动作注册表派生：插件启用时它的动作立刻带默认值出现，
 * 停用时对应键退回「未声明键」被原样保留，重新启用即复原用户改过的键。</p>
 */
const bindings = computed<ShortcutMap>(() => normalizeShortcutMap(rawBindings.value, listShortcuts()));

/** 用一份后端配置覆盖当前绑定；未配置或非法的项回落默认值。 */
export function applyShortcutBindings(raw: Partial<Record<string, string>> | null | undefined): void {
  const next: Record<string, string> = {};
  for (const [actionId, text] of Object.entries(raw ?? {})) {
    if (typeof text === 'string') next[actionId] = text;
  }
  rawBindings.value = next;
  ready.value = true;
}

/** 从后端拉一次绑定；多处调用只发一个请求。 */
export function loadShortcutBindings(): Promise<void> {
  if (loading) return loading;
  loading = PersonalizationAPI.current()
    .then(result => {
      // 读失败不打扰用户：快捷键回落默认值仍然可用，设置页会各自显示加载失败。
      applyShortcutBindings(isOk(result.code) ? result.data?.shortcuts : null);
    })
    .catch(() => {
      applyShortcutBindings(null);
    });
  return loading;
}

/** 只读视图：`matches` / `label` 按调用时刻的绑定计算，读到的一定是最新值。 */
export function useShortcuts() {
  const matches = (action: string, event: ShortcutKeyEvent): boolean =>
    matchesShortcut(event, bindings.value[action]);
  const label = (action: string, platform?: string): string =>
    formatShortcutLabel(bindings.value[action], platform);
  /** 当前生效的一套描述符（设置页分组、冲突检测共用）。 */
  const descriptors = (): readonly ShortcutDescriptor[] => listShortcuts();
  return { bindings, ready, matches, label, descriptors };
}

/** 动作处理器：插件动作由插件注册，内置动作由对应组件（如 ChatView）登记。 */
const actionHandlers = new Map<string, () => void>();

/**
 * 登记某个动作的处理器；返回回收函数。
 *
 * <p>插件动作的处理器跟着插件启停回收，内置动作的处理器跟着持有它的组件卸载回收 ——
 * 分发器本身不关心谁实现，也就没有「宿主动作优先」这种隐形规则。</p>
 */
export function registerShortcutHandler(actionId: string, handler: () => void): () => void {
  actionHandlers.set(actionId, handler);
  let disposed = false;
  return () => {
    if (disposed) return;
    disposed = true;
    if (actionHandlers.get(actionId) === handler) actionHandlers.delete(actionId);
  };
}

/** 宿主组件（ChatView）登记的处理器表；插件动作不走这里，避免被组件卸载连带清掉。 */
let hostHandlers: (() => Record<string, (() => void) | undefined>) | null = null;

/**
 * 未命中注册表动作时交给插件的原始按键钩子（`app/shortcut`）。
 *
 * <p>由 App 注入而不是在这里 import pluginHost：分发器不依赖插件域，插件域反过来可以依赖它。</p>
 */
let fallbackHandler: ((event: KeyboardEvent) => boolean | void) | null = null;

export function setShortcutFallbackHandler(handler: ((event: KeyboardEvent) => boolean | void) | null): void {
  fallbackHandler = handler;
}

function findMatchingAction(event: KeyboardEvent, scope: 'global' | 'input'): string | null {
  const current = bindings.value;
  for (const descriptor of listShortcuts()) {
    if (descriptor.scope !== scope) continue;
    // 系统级热键由主进程统一触发（聚焦时它也会回调），这里不能再分发一次，否则同一次按键执行两遍
    if (descriptor.system === true) continue;
    if (matchesShortcut(event, current[descriptor.id])) return descriptor.id;
  }
  return null;
}

function invokeAction(actionId: string): boolean {
  const handler = actionHandlers.get(actionId) ?? hostHandlers?.()[actionId];
  if (!handler) return false;
  handler();
  return true;
}

/** 判定是否为浏览器默认刷新快捷键（Ctrl/Cmd+R、Ctrl/Cmd+Shift+R、F5）。 */
function isBrowserReloadShortcut(event: KeyboardEvent): boolean {
  if (event.altKey) return false;
  if (event.key === 'F5' || event.code === 'F5') return true;
  if (event.ctrlKey || event.metaKey) {
    return event.code === 'KeyR' || event.key.toLowerCase() === 'r';
  }
  return false;
}

/**
 * 窗口级按键分发。
 *
 * <p>命中即执行并阻断默认行为 —— 一次按键只触发第一个动作。两个动作绑到同一个键时
 * 设置页会拦下；这里是万一存进脏数据时的运行时兜底。</p>
 */
function onWindowKeydown(event: KeyboardEvent): void {
  const isReload = isBrowserReloadShortcut(event);
  if (event.defaultPrevented || event.repeat || event.isComposing) {
    if (isReload) event.preventDefault();
    return;
  }
  const actionId = findMatchingAction(event, 'global');
  if (actionId && invokeAction(actionId)) {
    event.preventDefault();
    return;
  }
  // 注册表里没这么个动作（或暂时没有处理器）才降级到插件原始钩子
  if (fallbackHandler?.(event)) {
    event.preventDefault();
    return;
  }
  // 禁用浏览器默认刷新快捷键（重载统一走菜单栏「视图 → 重载页面」）
  if (isReload) {
    event.preventDefault();
  }
}

let dispatcherRefs = 0;
let stopSystemSync: (() => void) | null = null;
let disposeSystemTrigger: (() => void) | null = null;

/**
 * 系统级热键注册失败的动作 id。
 *
 * <p>被别的应用占用的组合键，桌面宿主注册会失败 —— 那不是"设置保存失败"，而是
 * 「这个键在应用失焦时不管用」，必须让用户在设置页看见，不能静默吞掉。</p>
 */
export const systemShortcutFailures = ref<readonly string[]>([]);

/** 系统级热键整表同步：只送「global + system」的动作，翻译不出 accelerator 的跳过。 */
function syncSystemHotkeys(): void {
  const descriptors = listShortcuts().filter(descriptor => descriptor.system === true && descriptor.scope === 'global');
  const entries = descriptors
    .map(descriptor => ({ id: descriptor.id, accelerator: toSystemShortcutAccelerator(bindings.value[descriptor.id]) }))
    .filter((entry): entry is { id: string; accelerator: string } => entry.accelerator !== null);
  void syncSystemShortcuts(entries).then(failed => {
    systemShortcutFailures.value = failed;
  });
}

function installDispatcher(): void {
  dispatcherRefs += 1;
  if (dispatcherRefs > 1) return;
  if (typeof window !== 'undefined') {
    window.addEventListener('keydown', onWindowKeydown);
  }
  // 绑定表或动作表变化都要重同步：改键、插件启停都会改变系统热键集合
  stopSystemSync = watch([bindings, () => listShortcuts().length], syncSystemHotkeys, { immediate: true });
  disposeSystemTrigger = onSystemShortcutTriggered(actionId => {
    invokeAction(actionId);
  });
}

function uninstallDispatcher(): void {
  if (dispatcherRefs === 0) return;
  dispatcherRefs -= 1;
  if (dispatcherRefs > 0) return;
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', onWindowKeydown);
  }
  stopSystemSync?.();
  stopSystemSync = null;
  disposeSystemTrigger?.();
  disposeSystemTrigger = null;
}

/** 应用级挂载点（App.vue）调用：即使当前页面没有聊天视图，插件快捷键也要能分发。 */
export function installShortcutDispatcher(): void {
  installDispatcher();
}

export function uninstallShortcutDispatcher(): void {
  uninstallDispatcher();
}

/**
 * 登记宿主处理器表并确保分发器已挂载。
 *
 * <p>处理器表由持有动作实现的组件提供（现在只有 ChatView），绑定表仍来自模块级真源 ——
 * 所以设置页改键后不需要重挂监听。</p>
 */
export function useGlobalShortcuts(handlers: () => Record<string, (() => void) | undefined>): void {
  onMounted(() => {
    hostHandlers = handlers;
    installDispatcher();
  });
  onBeforeUnmount(() => {
    if (hostHandlers === handlers) hostHandlers = null;
    uninstallDispatcher();
  });
}

/**
 * 输入框范围的动作分发（插件动作专用）。
 *
 * <p>内置的发送/换行判定留在输入框里（它要读空态、模式之类只有输入框知道的状态），
 * 插件动作没有这些语义，统一由这里分发给插件自己的处理器。</p>
 */
export function runInputShortcut(event: KeyboardEvent): boolean {
  const actionId = findMatchingAction(event, 'input');
  if (!actionId) return false;
  const descriptor = listShortcuts().find(item => item.id === actionId);
  // 内置动作的处理器不在 Map 里，交给输入框自己的判定，不在这里抢
  if (!descriptor || descriptor.owner === 'host') return false;
  if (!invokeAction(actionId)) return false;
  event.preventDefault();
  return true;
}

/** 仅用于测试隔离：清空处理器与绑定原文。 */
export function resetShortcutRuntime(): void {
  actionHandlers.clear();
  hostHandlers = null;
  rawBindings.value = {};
  ready.value = false;
  loading = null;
}
