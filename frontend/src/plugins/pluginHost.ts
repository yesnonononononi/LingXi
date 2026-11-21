import {computed, markRaw, ref, shallowReactive} from 'vue';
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
  PluginSource,
  PluginStorage,
  ProcessRendererContribution,
  RegisteredPluginInfo,
  RegisteredSettingsTab,
  RegisterPluginOptions,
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
  readonly source: PluginSource;
  readonly resolveAsset?: (relativePath: string) => Promise<string>;
  active: boolean;
  activating?: Promise<boolean>;
  error?: string;
  readonly disposables: Disposable[];
  commandCount: number;
  rendererCount: number;
  styleCount: number;
  slotCount: number;
  settingsTabCount: number;
}

/** 用户显式选择的启停状态；没有记录时内置插件默认启用、安装的插件默认不启用。 */
const ACTIVATION_STORAGE_KEY = 'lx_plugin_activation';
const entries = shallowReactive<Map<string, PluginEntry>>(new Map());
const commands = shallowReactive<SlashCommandContribution[]>([]);
const processRenderers = shallowReactive<ProcessRendererContribution[]>([]);
const inputKeydownHooks: InputKeydownHook[] = [];
const beforeSendHooks: BeforeSendHook[] = [];
const globalShortcutHooks: GlobalShortcutHook[] = [];
const turnFinishedHooks: TurnFinishedHook[] = [];
const sessionChangeHooks: SessionChangeHook[] = [];
const slotRegistrations: SlotRegistration[] = [];
const settingsTabs = shallowReactive<RegisteredSettingsTab[]>([]);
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
    const target = pluginSlots[reg.domain] as Record<string, unknown>;
    for (const [key, value] of Object.entries(reg.overrides)) {
      if (value !== undefined) target[key] = value;
    }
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

function readActivationPrefs(): Record<string, boolean> {
  if (typeof localStorage === 'undefined') return {};
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(ACTIVATION_STORAGE_KEY) ?? '{}');
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {};
    const result: Record<string, boolean> = {};
    for (const [id, value] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof value === 'boolean') result[id] = value;
    }
    return result;
  } catch {
    return {};
  }
}

function writeActivationPref(id: string, active: boolean | undefined): void {
  if (typeof localStorage === 'undefined') return;
  try {
    const prefs = readActivationPrefs();
    if (active === undefined) delete prefs[id];
    else prefs[id] = active;
    localStorage.setItem(ACTIVATION_STORAGE_KEY, JSON.stringify(prefs));
  } catch {
    // 存储不可用时只影响下次启动的启停记忆
  }
}

function resetEntryCounts(entry: PluginEntry): void {
  entry.commandCount = 0;
  entry.rendererCount = 0;
  entry.styleCount = 0;
  entry.slotCount = 0;
  entry.settingsTabCount = 0;
}

function buildPluginStorage(pluginId: string): PluginStorage {
  const prefix = `lx_plugin_data:${pluginId}:`;
  return {
    get<T>(key: string, fallback: T): T {
      if (typeof localStorage === 'undefined') return fallback;
      try {
        const raw = localStorage.getItem(`${prefix}${key}`);
        return raw === null ? fallback : (JSON.parse(raw) as T);
      } catch {
        return fallback;
      }
    },
    set(key: string, value: unknown): void {
      if (typeof localStorage === 'undefined') return;
      try {
        localStorage.setItem(`${prefix}${key}`, JSON.stringify(value));
      } catch {
        // 存储不可用或超出配额时忽略写入
      }
    },
    remove(key: string): void {
      if (typeof localStorage === 'undefined') return;
      try {
        localStorage.removeItem(`${prefix}${key}`);
      } catch {
        // 存储不可用时忽略
      }
    },
  };
}

function buildContext(entry: PluginEntry): PluginContext {
  const track = (fn: Disposable): Disposable => {
    let disposed = false;
    const dispose: Disposable = () => {
      if (disposed) return;
      disposed = true;
      removeWhere(entry.disposables, item => item === dispose);
      fn();
    };
    entry.disposables.push(dispose);
    return dispose;
  };

  const trackHook = <T>(list: T[], handler: T): Disposable => {
    list.push(handler);
    return track(() => removeWhere(list, item => item === handler));
  };

  return {
    pluginId: entry.plugin.id,
    storage: buildPluginStorage(entry.plugin.id),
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
      const attrValue = options?.attrValue ?? `${entry.plugin.id}:${id}`;
      let styleEl: HTMLStyleElement | null = null;
      if (doc?.head && cssText) {
        for (const node of Array.from(doc.head.querySelectorAll('style'))) {
          if (node.getAttribute(attrName) === attrValue) node.remove();
        }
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
    registerSettingsTab(tab) {
      const key = `plugin:${entry.plugin.id}:${tab.id}`;
      removeWhere(settingsTabs, t => t.key === key);
      settingsTabs.push({ ...tab, component: markRaw(tab.component), key, pluginId: entry.plugin.id });
      settingsTabs.sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
      entry.settingsTabCount += 1;
      return track(() => {
        removeWhere(settingsTabs, t => t.key === key);
        entry.settingsTabCount = Math.max(0, entry.settingsTabCount - 1);
      });
    },
    registerInputKeydown: handler => trackHook(inputKeydownHooks, handler),
    onBeforeSend: handler => trackHook(beforeSendHooks, handler),
    registerGlobalShortcut: handler => trackHook(globalShortcutHooks, handler),
    onTurnFinished: handler => trackHook(turnFinishedHooks, handler),
    onSessionChange: handler => trackHook(sessionChangeHooks, handler),
    resolveAsset(relativePath) {
      if (!entry.resolveAsset) return Promise.reject(new Error(`插件 ${entry.plugin.id} 没有资源目录，无法读取 ${relativePath}`));
      return entry.resolveAsset(relativePath);
    },
    onDispose(fn) {
      track(fn);
    },
  };
}

/** 注册插件；用户有启停记录按记录，否则内置插件立即启用、安装的插件等用户手动应用。 */
export async function registerPlugin(plugin: LingXiPlugin, options: RegisterPluginOptions = {}): Promise<void> {
  if (entries.has(plugin.id)) {
    unregisterPlugin(plugin.id);
  }
  const source = options.source ?? 'builtin';
  const entry: PluginEntry = shallowReactive({
    plugin,
    source,
    resolveAsset: options.resolveAsset,
    active: false,
    disposables: [],
    commandCount: 0,
    rendererCount: 0,
    styleCount: 0,
    slotCount: 0,
    settingsTabCount: 0,
  });
  entries.set(plugin.id, entry);
  const pref = readActivationPrefs()[plugin.id];
  if (pref ?? source === 'builtin') {
    await activatePlugin(plugin.id);
  }
}

export function activatePlugin(id: string): Promise<boolean> {
  const entry = entries.get(id);
  if (!entry) return Promise.resolve(false);
  if (entry.active) return Promise.resolve(true);
  if (entry.activating) return entry.activating;

  entry.error = undefined;
  const run = (async (): Promise<boolean> => {
    try {
      const cleanup = await entry.plugin.activate(buildContext(entry));
      if (typeof cleanup === 'function') {
        entry.disposables.push(cleanup);
      }
      // 激活期间若插件已被卸载或重装替换，立刻回收本次产生的全部副作用
      if (entries.get(id) !== entry) {
        runDisposables(entry.disposables);
        resetEntryCounts(entry);
        entry.active = false;
        return false;
      }
      entry.active = true;
      return true;
    } catch (err) {
      runDisposables(entry.disposables);
      resetEntryCounts(entry);
      entry.active = false;
      entry.error = err instanceof Error ? err.message : String(err);
      return false;
    } finally {
      entry.activating = undefined;
    }
  })();

  entry.activating = run;
  return run;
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

/** 用户手动启停：结果写入启停记录，下次启动按记录恢复。 */
export async function togglePlugin(id: string): Promise<void> {
  const entry = entries.get(id);
  if (!entry) return;
  if (entry.active) {
    deactivatePlugin(id);
    writeActivationPref(id, false);
  } else {
    const ok = await activatePlugin(id);
    if (ok) writeActivationPref(id, true);
  }
}

/** 卸载插件时连同启停记录一起清掉，重新安装后回到默认的未应用状态。 */
export function forgetPluginActivation(id: string): void {
  writeActivationPref(id, undefined);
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
  settingsTabs.splice(0, settingsTabs.length);
  rebuildPluginSlots();
  isInspectorOpen.value = false;
}

const pluginList = computed<RegisteredPluginInfo[]>(() =>
  Array.from(entries.values()).map(entry => ({
    id: entry.plugin.id,
    name: entry.plugin.name,
    version: entry.plugin.version,
    description: entry.plugin.description,
    source: entry.source,
    active: entry.active,
    error: entry.error,
    commandCount: entry.commandCount,
    rendererCount: entry.rendererCount,
    styleCount: entry.styleCount,
    slotCount: entry.slotCount,
    settingsTabCount: entry.settingsTabCount,
  })),
);

export function usePluginHost() {
  return {
    plugins: pluginList,
    commands,
    processRenderers,
    pluginSlots,
    settingsTabs,
    isInspectorOpen,
    registerPlugin,
    unregisterPlugin,
    activatePlugin,
    deactivatePlugin,
    togglePlugin,
    forgetPluginActivation,
    setPluginInspectorOpen,
    togglePluginInspector,
  };
}
