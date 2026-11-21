import {computed, ref, shallowReactive} from 'vue';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';
import type {ChatBackgroundSlots} from '../types/backgroundSlots';
import type {ChatInputSlotOverrides} from '../types/chatInputSlots';
import type {ChatMessageSlotOverrides} from '../types/chatMessageSlots';
import type {InteractionCardSlotOverrides} from '../types/interactionCardSlots';
import type {SidebarSlotOverrides} from '../types/sidebarSlots';
import type {TaskProgressSlotOverrides} from '../types/taskProgressSlots';
import type {
  BeforeSendHook,
  Disposable,
  GlobalShortcutHook,
  InputKeydownHook,
  LingXiPlugin,
  PluginContext,
  PluginSlotDomain,
  PluginSlotsState,
  ProcessRendererContribution,
  RegisteredPluginInfo,
  SessionChangeEvent,
  SessionChangeHook,
  SlashCommandContext,
  SlashCommandContribution,
  TurnFinishedEvent,
  TurnFinishedHook,
} from './types';

interface SlotRegistration {
  readonly pluginId: string;
  readonly domain: PluginSlotDomain;
  readonly overrides: Record<string, unknown>;
  readonly priority: number;
}

interface PluginEntry {
  readonly plugin: LingXiPlugin;
  active: boolean;
  error?: string;
  readonly disposables: Disposable[];
  commandCount: number;
  rendererCount: number;
  styleCount: number;
  slotCount: number;
}

const DISABLED_STORAGE_KEY = 'lx_disabled_plugins';
const entries = shallowReactive<Map<string, PluginEntry>>(new Map());
const commands = shallowReactive<SlashCommandContribution[]>([]);
const processRenderers = shallowReactive<ProcessRendererContribution[]>([]);
const inputKeydownHooks: InputKeydownHook[] = [];
const beforeSendHooks: BeforeSendHook[] = [];
const globalShortcutHooks: GlobalShortcutHook[] = [];
const turnFinishedHooks: TurnFinishedHook[] = [];
const sessionChangeHooks: SessionChangeHook[] = [];
const slotRegistrations: SlotRegistration[] = [];
const isInspectorOpen = ref(false);

export const pluginSlots: PluginSlotsState = {
  background: shallowReactive<ChatBackgroundSlots>({}),
  chatInput: shallowReactive<ChatInputSlotOverrides>({}),
  chatMessage: shallowReactive<ChatMessageSlotOverrides>({}),
  interactionCard: shallowReactive<InteractionCardSlotOverrides>({}),
  sidebar: shallowReactive<SidebarSlotOverrides>({}),
  taskProgress: shallowReactive<TaskProgressSlotOverrides>({}),
};

function removeWhere<T>(list: T[], predicate: (item: T) => boolean): void {
  for (let i = list.length - 1; i >= 0; i--) {
    if (predicate(list[i])) list.splice(i, 1);
  }
}

function rebuildPluginSlots(): void {
  const domains = Object.keys(pluginSlots) as PluginSlotDomain[];
  for (const domain of domains) {
    const target = pluginSlots[domain] as Record<string, unknown>;
    for (const key of Object.keys(target)) delete target[key];
  }
  const ordered = [...slotRegistrations].sort((a, b) => a.priority - b.priority);
  for (const reg of ordered) {
    Object.assign(pluginSlots[reg.domain] as Record<string, unknown>, reg.overrides);
  }
}

function runDisposables(disposables: Disposable[]): void {
  while (disposables.length > 0) {
    const fn = disposables.pop();
    try {
      fn?.();
    } catch {
      // 单个清理失败不阻断其余资源回收
    }
  }
}

function readDisabledSet(): Set<string> {
  if (typeof localStorage === 'undefined') return new Set();
  try {
    const raw = localStorage.getItem(DISABLED_STORAGE_KEY);
    if (!raw) return new Set();
    const parsed = JSON.parse(raw);
    return Array.isArray(parsed) ? new Set(parsed.filter((v): v is string => typeof v === 'string')) : new Set();
  } catch {
    return new Set();
  }
}

function syncDisabledStorage(id: string, active: boolean): void {
  if (typeof localStorage === 'undefined') return;
  try {
    const set = readDisabledSet();
    if (active) set.delete(id);
    else set.add(id);
    if (set.size > 0) localStorage.setItem(DISABLED_STORAGE_KEY, JSON.stringify([...set]));
    else localStorage.removeItem(DISABLED_STORAGE_KEY);
  } catch {
    // 存储不可用时静默降级
  }
}

function resetEntryCounts(entry: PluginEntry): void {
  entry.commandCount = 0;
  entry.rendererCount = 0;
  entry.styleCount = 0;
  entry.slotCount = 0;
}

function buildContext(entry: PluginEntry): PluginContext {
  const track = (fn: Disposable): Disposable => {
    entry.disposables.push(fn);
    return fn;
  };

  const trackHook = <T>(list: T[], handler: T): Disposable => {
    list.push(handler);
    return track(() => removeWhere(list, item => item === handler));
  };

  return {
    pluginId: entry.plugin.id,
    registerCommand(cmd) {
      removeWhere(commands, c => c.id === cmd.id);
      commands.push(cmd);
      entry.commandCount += 1;
      return track(() => {
        removeWhere(commands, c => c.id === cmd.id);
        entry.commandCount = Math.max(0, entry.commandCount - 1);
      });
    },
    registerProcessRenderer(spec) {
      removeWhere(processRenderers, r => r.id === spec.id);
      processRenderers.push(spec);
      processRenderers.sort((a, b) => (b.priority ?? 100) - (a.priority ?? 100));
      entry.rendererCount += 1;
      return track(() => {
        removeWhere(processRenderers, r => r.id === spec.id);
        entry.rendererCount = Math.max(0, entry.rendererCount - 1);
      });
    },
    registerStyle(id, cssText, options) {
      const doc = options?.doc ?? (typeof document !== 'undefined' ? document : undefined);
      const attrName = options?.attrName ?? 'data-lx-plugin';
      const attrValue = options?.attrValue ?? id;
      let styleEl: HTMLStyleElement | null = null;
      if (doc?.head && cssText) {
        doc.head.querySelectorAll(`style[${attrName}="${attrValue}"]`).forEach(n => n.remove());
        styleEl = doc.createElement('style');
        styleEl.setAttribute(attrName, attrValue);
        styleEl.setAttribute('data-lx-plugin-id', entry.plugin.id);
        styleEl.textContent = cssText;
        doc.head.appendChild(styleEl);
      }
      entry.styleCount += 1;
      return track(() => {
        styleEl?.remove();
        entry.styleCount = Math.max(0, entry.styleCount - 1);
      });
    },
    registerSlot(domain, overrides, priority = 100) {
      const reg: SlotRegistration = {
        pluginId: entry.plugin.id,
        domain,
        overrides: overrides as Record<string, unknown>,
        priority,
      };
      slotRegistrations.push(reg);
      rebuildPluginSlots();
      entry.slotCount += 1;
      return track(() => {
        removeWhere(slotRegistrations, r => r === reg);
        rebuildPluginSlots();
        entry.slotCount = Math.max(0, entry.slotCount - 1);
      });
    },
    registerInputKeydown: handler => trackHook(inputKeydownHooks, handler),
    onBeforeSend: handler => trackHook(beforeSendHooks, handler),
    registerGlobalShortcut: handler => trackHook(globalShortcutHooks, handler),
    onTurnFinished: handler => trackHook(turnFinishedHooks, handler),
    onSessionChange: handler => trackHook(sessionChangeHooks, handler),
    onDispose(fn) {
      track(fn);
    },
  };
}

/** 注册插件并默认立即激活；未设互斥组且被用户持久化停用的插件保持未激活。 */
export async function registerPlugin(plugin: LingXiPlugin, autoActivate = true): Promise<void> {
  if (entries.has(plugin.id)) {
    deactivatePlugin(plugin.id);
  }
  const entry: PluginEntry = shallowReactive({
    plugin,
    active: false,
    disposables: [],
    commandCount: 0,
    rendererCount: 0,
    styleCount: 0,
    slotCount: 0,
  });
  entries.set(plugin.id, entry);
  const disabledByPref = !plugin.exclusiveGroup && readDisabledSet().has(plugin.id);
  if (autoActivate && !disabledByPref) {
    await activatePlugin(plugin.id);
  }
}

export async function activatePlugin(id: string): Promise<boolean> {
  const entry = entries.get(id);
  if (!entry || entry.active) return !!entry?.active;

  // 同互斥组内只保留一个激活插件
  const group = entry.plugin.exclusiveGroup;
  if (group) {
    for (const [otherId, other] of entries.entries()) {
      if (otherId !== id && other.active && other.plugin.exclusiveGroup === group) {
        deactivatePlugin(otherId);
      }
    }
  }

  entry.error = undefined;
  try {
    await entry.plugin.activate(buildContext(entry));
    entry.active = true;
    return true;
  } catch (err) {
    runDisposables(entry.disposables);
    resetEntryCounts(entry);
    entry.active = false;
    entry.error = err instanceof Error ? err.message : String(err);
    return false;
  }
}

export function deactivatePlugin(id: string): void {
  const entry = entries.get(id);
  if (!entry || !entry.active) return;
  runDisposables(entry.disposables);
  resetEntryCounts(entry);
  entry.active = false;
}

export function unregisterPlugin(id: string): void {
  deactivatePlugin(id);
  entries.delete(id);
}

export async function togglePlugin(id: string): Promise<void> {
  const entry = entries.get(id);
  if (!entry) return;
  if (entry.active) {
    deactivatePlugin(id);
    if (!entry.plugin.exclusiveGroup) syncDisabledStorage(id, false);
  } else {
    const ok = await activatePlugin(id);
    if (ok && !entry.plugin.exclusiveGroup) syncDisabledStorage(id, true);
  }
}

export function resolvePluginProcessRenderer(
  item: ImageProcessItem,
  ctx: RendererContext,
): ProcessRendererContribution | undefined {
  return processRenderers.find(spec => spec.match(item, ctx));
}

export function runInputKeydownHooks(event: KeyboardEvent, ctx: SlashCommandContext): boolean {
  for (const hook of inputKeydownHooks) {
    try {
      if (hook(event, ctx) === true) return true;
    } catch {
      // 单个按键钩子异常不阻断正常输入
    }
  }
  return false;
}

function runVoidHooks<T>(hooks: readonly ((payload: T) => void)[], payload: T): void {
  for (const hook of hooks) {
    try {
      hook(payload);
    } catch {
      // 单个生命周期钩子异常不阻断主流程
    }
  }
}

export function runGlobalShortcutHooks(event: KeyboardEvent): boolean {
  for (const hook of globalShortcutHooks) {
    try {
      if (hook(event) === true) return true;
    } catch {
      // 单个全局快捷键钩子异常不阻断其它快捷键
    }
  }
  return false;
}

export function runTurnFinishedHooks(event: TurnFinishedEvent): void {
  runVoidHooks(turnFinishedHooks, event);
}

export function runSessionChangeHooks(event: SessionChangeEvent): void {
  runVoidHooks(sessionChangeHooks, event);
}

export function runBeforeSendHooks(initialText: string): { cancelled: boolean; text: string } {
  let text = initialText;
  let cancelled = false;
  for (const hook of beforeSendHooks) {
    try {
      hook({
        get text() { return text; },
        setText(next: string) { text = next; },
        cancel() { cancelled = true; },
      });
      if (cancelled) break;
    } catch {
      // 单个发送前钩子异常不阻断发送主流程
    }
  }
  return { cancelled, text };
}

export function setPluginInspectorOpen(open: boolean): void {
  isInspectorOpen.value = open;
}

export function togglePluginInspector(): void {
  isInspectorOpen.value = !isInspectorOpen.value;
}

/** 仅用于测试隔离，清空全部已注册插件与贡献点。 */
export function resetPluginHost(): void {
  for (const id of Array.from(entries.keys())) {
    deactivatePlugin(id);
  }
  entries.clear();
  commands.splice(0, commands.length);
  processRenderers.splice(0, processRenderers.length);
  inputKeydownHooks.splice(0, inputKeydownHooks.length);
  beforeSendHooks.splice(0, beforeSendHooks.length);
  globalShortcutHooks.splice(0, globalShortcutHooks.length);
  turnFinishedHooks.splice(0, turnFinishedHooks.length);
  sessionChangeHooks.splice(0, sessionChangeHooks.length);
  slotRegistrations.splice(0, slotRegistrations.length);
  rebuildPluginSlots();
  isInspectorOpen.value = false;
}

const pluginList = computed<RegisteredPluginInfo[]>(() =>
  Array.from(entries.values()).map(entry => ({
    id: entry.plugin.id,
    name: entry.plugin.name,
    version: entry.plugin.version,
    description: entry.plugin.description,
    exclusiveGroup: entry.plugin.exclusiveGroup,
    active: entry.active,
    error: entry.error,
    commandCount: entry.commandCount,
    rendererCount: entry.rendererCount,
    styleCount: entry.styleCount,
    slotCount: entry.slotCount,
  })),
);

export function usePluginHost() {
  return {
    plugins: pluginList,
    commands,
    processRenderers,
    pluginSlots,
    isInspectorOpen,
    registerPlugin,
    unregisterPlugin,
    activatePlugin,
    deactivatePlugin,
    togglePlugin,
    setPluginInspectorOpen,
    togglePluginInspector,
  };
}
