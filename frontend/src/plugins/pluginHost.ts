import {computed, markRaw, shallowReactive, type Component} from 'vue';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';
import type {ChatBackgroundSlots} from '../types/backgroundSlots';
import type {ChatInputSlotOverrides} from '../types/chatInputSlots';
import type {ChatMessageSlotOverrides} from '../types/chatMessageSlots';
import type {InteractionCardSlotOverrides} from '../types/interactionCardSlots';
import type {SidebarSlotOverrides} from '../types/sidebarSlots';
import type {TaskProgressSlotOverrides} from '../types/taskProgressSlots';
import {
  LEGACY_SLOT_MAPPINGS,
  globalCommandRegistry,
  globalEventBus,
  globalSlotRegistry,
  globalThemeService,
  resolveLegacySlotName,
} from '../extensions';
import type {
  BeforeSendContext,
  Disposable,
  LingXiPlugin,
  PluginContext,
  PluginSlotDomain,
  PluginSlotsState,
  PluginStorage,
  ProcessRendererContribution,
  RegisteredPluginInfo,
  RegisteredSettingsTab,
  RegisterPluginOptions,
  SessionChangeEvent,
  SlashCommandContext,
  SlashCommandContribution,
  TurnFinishedEvent,
} from './types';

interface PluginEntry {
  readonly plugin: LingXiPlugin;
  readonly resolveAsset?: (relativePath: string) => Promise<string>;
  readonly sourceDir?: string;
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

/** 用户显式选择的启停状态；没有记录时默认不启用，等用户手动应用。 */
const ACTIVATION_STORAGE_KEY = 'lx_plugin_activation';
const entries = shallowReactive<Map<string, PluginEntry>>(new Map());
const commands = shallowReactive<SlashCommandContribution[]>([]);
const processRenderers = shallowReactive<ProcessRendererContribution[]>([]);
const settingsTabs = shallowReactive<RegisteredSettingsTab[]>([]);
let legacySlotSeq = 0;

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

/** 过渡期投影：从 `globalSlotRegistry` 同步回旧 `pluginSlots` 6 域对象，保证现存消费组件零改动。 */
function rebuildPluginSlots(): void {
  const domains = Object.keys(pluginSlots) as PluginSlotDomain[];
  for (const domain of domains) {
    const target = pluginSlots[domain] as Record<string, unknown>;
    for (const key of Object.keys(target)) delete target[key];
  }
  for (const mapping of LEGACY_SLOT_MAPPINGS) {
    const entriesForSlot = [...globalSlotRegistry.listEntries(mapping.slot)]
      .filter(item => !item.abdicated)
      .sort((a, b) => a.order - b.order || a.seq - b.seq);
    if (entriesForSlot.length === 0) continue;
    const winner = entriesForSlot[entriesForSlot.length - 1];
    const target = pluginSlots[mapping.domain] as Record<string, unknown>;
    target[mapping.field] = markRaw(winner.component as object);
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

  return {
    pluginId: entry.plugin.id,
    storage: buildPluginStorage(entry.plugin.id),
    slots: {
      contribute(name, item) {
        const dispose = globalSlotRegistry.contribute(name, item, entry.plugin.id);
        entry.slotCount += 1;
        if (name === 'settings.section') {
          const rawItem = item as unknown as {
            readonly key: string;
            readonly label?: string;
            readonly iconPath?: string;
            readonly order?: number;
            readonly component: Component;
          };
          const tabKey = `plugin:${entry.plugin.id}:${rawItem.key}`;
          removeWhere(settingsTabs, t => t.key === tabKey);
          settingsTabs.push({
            id: rawItem.key,
            title: rawItem.label ?? rawItem.key,
            iconPath: rawItem.iconPath,
            order: rawItem.order ?? 0,
            component: markRaw(rawItem.component),
            key: tabKey,
            pluginId: entry.plugin.id,
          });
          settingsTabs.sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
          entry.settingsTabCount += 1;
          return track(() => {
            dispose();
            removeWhere(settingsTabs, t => t.key === tabKey);
            entry.slotCount = Math.max(0, entry.slotCount - 1);
            entry.settingsTabCount = Math.max(0, entry.settingsTabCount - 1);
          });
        }
        rebuildPluginSlots();
        return track(() => {
          dispose();
          rebuildPluginSlots();
          entry.slotCount = Math.max(0, entry.slotCount - 1);
        });
      },
      inject(name, apply) {
        return track(globalSlotRegistry.inject(name, apply));
      },
    },
    events: {
      on(event, listener, options) {
        return track(globalEventBus.on(event, listener, options));
      },
    },
    commands: {
      register(cmd) {
        const dispose = globalCommandRegistry.register(cmd, entry.plugin.id);
        entry.commandCount += 1;
        return track(() => {
          dispose();
          entry.commandCount = Math.max(0, entry.commandCount - 1);
        });
      },
    },
    theme: {
      getSnapshot: () => globalThemeService.getSnapshot(),
      register(def) {
        return track(globalThemeService.register(def));
      },
      selectTheme: (themeId) => globalThemeService.selectTheme(themeId),
      overrideTokens(tokens, layerKey) {
        const source = layerKey ? `${entry.plugin.id}:${layerKey}` : entry.plugin.id;
        return track(globalThemeService.overrideTokens(source, tokens));
      },
      subscribe(listener) {
        return track(globalThemeService.subscribe(listener));
      },
    },
    registerCommand(cmd) {
      const disposeCmd = globalCommandRegistry.register(
        {key: cmd.id, name: cmd.name, desc: cmd.desc, run: cmd.run as (ctx: unknown) => void | Promise<void>},
        entry.plugin.id,
      );
      const compatKey = `${entry.plugin.id}/${cmd.id}`;
      commands.push({...cmd, id: compatKey});
      entry.commandCount += 1;
      return track(() => {
        disposeCmd();
        removeWhere(commands, c => c.id === compatKey);
        entry.commandCount = Math.max(0, entry.commandCount - 1);
      });
    },
    registerProcessRenderer(spec) {
      const disposeSlot = globalSlotRegistry.contribute(
        'conversation.chat.node',
        {
          key: spec.id,
          priority: spec.priority ?? 100,
          select: owner => (spec.match(owner.item, owner.ctx) ? owner.item : null),
          component: markRaw(spec.component) as Component,
        },
        entry.plugin.id,
      );
      const compatKey = `${entry.plugin.id}/${spec.id}`;
      const compatSpec: ProcessRendererContribution = {...spec, id: compatKey};
      processRenderers.push(compatSpec);
      processRenderers.sort((a, b) => (b.priority ?? 100) - (a.priority ?? 100));
      entry.rendererCount += 1;
      return track(() => {
        disposeSlot();
        removeWhere(processRenderers, r => r.id === compatKey);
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
      const slotDisposers: Disposable[] = [];
      for (const [field, value] of Object.entries(overrides as Record<string, unknown>)) {
        if (value === undefined) continue;
        const slotName = resolveLegacySlotName(domain, field);
        if (!slotName) continue;
        const dispose = globalSlotRegistry.contribute(
          slotName,
          {
            key: `${field}-${++legacySlotSeq}`,
            order: priority,
            component: markRaw(value as object) as Component,
          } as never,
          entry.plugin.id,
        );
        slotDisposers.push(dispose);
      }
      rebuildPluginSlots();
      entry.slotCount += 1;
      return track(() => {
        runDisposables(slotDisposers);
        rebuildPluginSlots();
        entry.slotCount = Math.max(0, entry.slotCount - 1);
      });
    },
    registerSettingsTab(tab) {
      const key = `plugin:${entry.plugin.id}:${tab.id}`;
      const disposeSlot = globalSlotRegistry.contribute(
        'settings.section',
        {
          key: tab.id,
          order: tab.order ?? 0,
          component: markRaw(tab.component) as Component,
        },
        entry.plugin.id,
      );
      removeWhere(settingsTabs, t => t.key === key);
      settingsTabs.push({ ...tab, component: markRaw(tab.component), key, pluginId: entry.plugin.id });
      settingsTabs.sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
      entry.settingsTabCount += 1;
      return track(() => {
        disposeSlot();
        removeWhere(settingsTabs, t => t.key === key);
        entry.settingsTabCount = Math.max(0, entry.settingsTabCount - 1);
      });
    },
    registerInputKeydown: handler =>
      track(
        globalEventBus.on('composer/keydown', ({event, ctx}) => {
          try {
            return handler(event, ctx) === true;
          } catch {
            return false;
          }
        }),
      ),
    onBeforeSend: handler =>
      track(
        globalEventBus.on('composer/before-send', (ctx, next) => {
          let cancelledInHook = false;
          const wrappedCtx: BeforeSendContext = {
            get text() { return ctx.text; },
            setText: nextText => ctx.setText(nextText),
            cancel() {
              cancelledInHook = true;
              ctx.cancel();
            },
          };
          try {
            handler(wrappedCtx);
          } catch {
            // 单个发送前钩子异常不阻断发送主流程
          }
          if (!cancelledInHook) {
            next();
          }
        }),
      ),
    registerGlobalShortcut: handler =>
      track(
        globalEventBus.on('app/shortcut', event => {
          try {
            return handler(event) === true;
          } catch {
            return false;
          }
        }),
      ),
    onTurnFinished: handler => track(globalEventBus.on('turn/finished', handler)),
    onSessionChange: handler => track(globalEventBus.on('session/changed', handler)),
    resolveAsset(relativePath) {
      if (!entry.resolveAsset) return Promise.reject(new Error(`插件 ${entry.plugin.id} 没有资源目录，无法读取 ${relativePath}`));
      return entry.resolveAsset(relativePath);
    },
    onDispose(fn) {
      track(fn);
    },
  };
}

/** 注册插件；用户有启停记录按记录，否则按 options.autoActivate（默认 false，等用户手动应用）。 */
export async function registerPlugin(plugin: LingXiPlugin, options: RegisterPluginOptions = {}): Promise<void> {
  if (entries.has(plugin.id)) {
    unregisterPlugin(plugin.id);
  }
  const entry: PluginEntry = shallowReactive({
    plugin,
    resolveAsset: options.resolveAsset,
    sourceDir: options.sourceDir,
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
  if (pref ?? options.autoActivate ?? false) {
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
  return globalEventBus.bail('composer/keydown', {event, ctx});
}

export function runGlobalShortcutHooks(event: KeyboardEvent): boolean {
  return globalEventBus.bail('app/shortcut', event);
}

export function runTurnFinishedHooks(event: TurnFinishedEvent): void {
  globalEventBus.emit('turn/finished', event);
}

export function runSessionChangeHooks(event: SessionChangeEvent): void {
  globalEventBus.emit('session/changed', event);
}

export function runBeforeSendHooks(initialText: string): { cancelled: boolean; text: string } {
  let text = initialText;
  let cancelled = false;
  globalEventBus.waterfall(
    'composer/before-send',
    {
      get text() { return text; },
      setText(next: string) { text = next; },
      cancel() { cancelled = true; },
    },
    () => undefined,
  );
  return { cancelled, text };
}

/** 仅用于测试隔离，清空全部已注册插件与贡献点。 */
export function resetPluginHost(): void {
  for (const id of Array.from(entries.keys())) {
    deactivatePlugin(id);
  }
  entries.clear();
  commands.splice(0, commands.length);
  processRenderers.splice(0, processRenderers.length);
  settingsTabs.splice(0, settingsTabs.length);
  legacySlotSeq = 0;
  globalSlotRegistry.reset();
  globalEventBus.reset();
  globalCommandRegistry.reset();
  globalThemeService.reset();
  rebuildPluginSlots();
}

const pluginList = computed<RegisteredPluginInfo[]>(() =>
  Array.from(entries.values()).map(entry => ({
    id: entry.plugin.id,
    name: entry.plugin.name,
    version: entry.plugin.version,
    description: entry.plugin.description,
    author: entry.plugin.author,
    active: entry.active,
    error: entry.error,
    sourceDir: entry.sourceDir,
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
    registerPlugin,
    unregisterPlugin,
    activatePlugin,
    deactivatePlugin,
    togglePlugin,
    forgetPluginActivation,
  };
}
