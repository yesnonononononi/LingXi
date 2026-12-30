import {type Component, computed, markRaw, shallowReactive, watch} from 'vue';
import {t} from '../i18n';
import {saveUserFile} from '../utils/platform';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';
import type {ChatBackgroundSlots} from '../types/backgroundSlots';
import type {ChatInputSlotOverrides} from '../types/chatInputSlots';
import type {ChatMessageSlotOverrides} from '../types/chatMessageSlots';
import type {InteractionCardSlotOverrides} from '../types/interactionCardSlots';
import type {SidebarSlotOverrides} from '../types/sidebarSlots';
import type {TaskProgressSlotOverrides} from '../types/taskProgressSlots';
import {
    globalCommandRegistry,
    globalEventBus,
    globalSlotRegistry,
    globalThemeService,
    LEGACY_SLOT_MAPPINGS,
    resolveChainMatch,
    resolveLegacySlotName,
    resolveSingleEntry,
} from '../extensions';
import {addPluginStyle, clearPluginStyles, countPluginStyles, resetPluginStyles} from './pluginStyles';
import {declareShortcut, pluginShortcutId, revokeShortcutsOfOwner} from '../shortcuts/actionRegistry';
import {useContextMenu} from '../composables/useContextMenu';
import {registerShortcutHandler} from '../composables/useShortcuts';
import {buildPluginPreviewTabsApi, closePluginTabs, resetPluginTabs} from './pluginPreviewTabs';
import {buildPluginWorkspaceApi} from './pluginWorkspace';
import {buildPluginTerminalApi} from './pluginTerminal';
import {buildPluginMcpApi} from './pluginMcp';
import type {
    BeforeSendContext,
    Disposable,
    LingXiPlugin,
    PluginContext,
    PluginSlotDomain,
    PluginSlotsState,
    PluginStorage,
    PluginSystemApi,
    PluginWindowHandle,
    ProcessRendererContribution,
    RegisteredPluginInfo,
    RegisteredSettingsTab,
    RegisterPluginOptions,
    ScopedWindowsApi,
    SessionChangeEvent,
    SlashCommandContext,
    SlashCommandContribution,
    TurnFinishedEvent,
} from './types';

interface PluginEntry {
  readonly plugin: LingXiPlugin;
  readonly resolveAsset?: (relativePath: string) => Promise<string>;
  readonly sourceDir?: string;
  readonly sourceType?: 'dir' | 'zip' | '';
  readonly trusted: boolean;
  readonly builtin: boolean;
  /** 插件目录在用户插件目录里：决定设置页给不给「卸载」。 */
  readonly removable: boolean;
  readonly permissions: readonly string[];
  active: boolean;
  activating?: Promise<boolean>;
  error?: string;
  readonly disposables: Disposable[];
  commandCount: number;
  rendererCount: number;
  styleCount: number;
  slotCount: number;
  settingsTabCount: number;
  shortcutCount: number;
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

/** 解析插件设置页标题：支持静态文案或跟随当前语言变化的 getter。 */
export function resolveSettingsTabTitle(title: string | (() => string)): string {
  return typeof title === 'function' ? title() : title;
}

/** 过渡期投影：从 `globalSlotRegistry` 按 `single` 仲裁契约同步回旧 `pluginSlots` 6 域对象。 */
function rebuildPluginSlots(): void {
  const domains = Object.keys(pluginSlots) as PluginSlotDomain[];
  for (const domain of domains) {
    const target = pluginSlots[domain] as Record<string, unknown>;
    for (const key of Object.keys(target)) delete target[key];
  }
  for (const mapping of LEGACY_SLOT_MAPPINGS) {
    const resolved = resolveSingleEntry(
      globalSlotRegistry.listEntries(mapping.slot),
      persistedSingleSelections[mapping.slot],
    );
    if (resolved.status !== 'selected') continue;
    const target = pluginSlots[mapping.domain] as Record<string, unknown>;
    target[mapping.field] = markRaw(resolved.entry.component as object);
  }
}

// 槽位条目在渲染期崩溃退位后同步重算旧 6 域投影，避免 SlotOutlet fallback 再次挂载已崩溃组件
globalSlotRegistry.onEntryError((_record, abdicated) => {
  if (abdicated) rebuildPluginSlots();
});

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

let persistedActivePrefs: Record<string, boolean> = {};
let persistedSingleSelections: Record<string, string> = {};
let persistPrefsHandler: ((json: string) => void) | null = null;
let localPrefsRevision = 0;
let syncedPrefsRevision = 0;
let flushPrefsTimer: ReturnType<typeof setTimeout> | null = null;
const PREFS_FLUSH_DEBOUNCE_MS = 350;

function readActivationPrefs(): Record<string, boolean> {
  if (typeof localStorage === 'undefined') return {...persistedActivePrefs};
  try {
    const parsed: unknown = JSON.parse(localStorage.getItem(ACTIVATION_STORAGE_KEY) ?? '{}');
    if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return {...persistedActivePrefs};
    const result: Record<string, boolean> = {...persistedActivePrefs};
    for (const [id, value] of Object.entries(parsed as Record<string, unknown>)) {
      if (typeof value === 'boolean') result[id] = value;
    }
    return result;
  } catch {
    return {...persistedActivePrefs};
  }
}

interface PluginPrefsPayload {
  active?: Record<string, boolean>;
  singleSelections?: Record<string, string>;
}

/** 立即把待落库的插件偏好推送给持久化处理器（供测试与页面卸载前冲刷）。 */
export function flushPluginPrefsNow(): void {
  if (flushPrefsTimer !== null) {
    clearTimeout(flushPrefsTimer);
    flushPrefsTimer = null;
  }
  if (!persistPrefsHandler) return;
  const targetRevision = localPrefsRevision;
  const payload: PluginPrefsPayload = {
    active: readActivationPrefs(),
    singleSelections: {...persistedSingleSelections},
  };
  persistPrefsHandler(JSON.stringify(payload));
  syncedPrefsRevision = targetRevision;
}

function flushPluginPrefsToStore(): void {
  localPrefsRevision += 1;
  if (!persistPrefsHandler) return;
  if (flushPrefsTimer !== null) {
    clearTimeout(flushPrefsTimer);
  }
  flushPrefsTimer = setTimeout(() => {
    flushPrefsTimer = null;
    flushPluginPrefsNow();
  }, PREFS_FLUSH_DEBOUNCE_MS);
}

function writeActivationPref(id: string, active: boolean | undefined): void {
  if (active === undefined) delete persistedActivePrefs[id];
  else persistedActivePrefs[id] = active;

  if (typeof localStorage !== 'undefined') {
    try {
      const prefs = readActivationPrefs();
      if (active === undefined) delete prefs[id];
      else prefs[id] = active;
      localStorage.setItem(ACTIVATION_STORAGE_KEY, JSON.stringify(prefs));
    } catch {
      // 存储不可用时只影响本地缓存
    }
  }
  flushPluginPrefsToStore();
}

/** 从 user_configs 同步插件启停与 single 槽位仲裁偏好；首次空库时自动迁移 localStorage 历史。 */
export function syncPluginPrefsFromUserConfig(
  rawJson: string | null | undefined,
  onPersist?: (json: string) => void,
): void {
  persistPrefsHandler = onPersist ?? null;
  // 本地存在未落库或滞后回写的修改时，拒绝被旧的后端回读覆盖（防写-读回环）
  if (flushPrefsTimer !== null || localPrefsRevision > syncedPrefsRevision) {
    return;
  }
  let parsed: PluginPrefsPayload | null = null;
  if (typeof rawJson === 'string' && rawJson.trim().length > 0) {
    try {
      const obj = JSON.parse(rawJson);
      if (obj && typeof obj === 'object') parsed = obj as PluginPrefsPayload;
    } catch {
      parsed = null;
    }
  }

  if (parsed) {
    const nextActive = parsed.active && typeof parsed.active === 'object' ? parsed.active : {};
    persistedActivePrefs = {...nextActive};
    if (typeof localStorage !== 'undefined') {
      try {
        localStorage.setItem(ACTIVATION_STORAGE_KEY, JSON.stringify(nextActive));
      } catch {
        // 忽略缓存写入异常
      }
    }
    const nextSingles =
      parsed.singleSelections && typeof parsed.singleSelections === 'object'
        ? parsed.singleSelections
        : {};
    persistedSingleSelections = {...nextSingles};
    for (const [slot, key] of Object.entries(persistedSingleSelections)) {
      if (typeof key === 'string' && key.trim()) {
        globalSlotRegistry.selectSingle(slot, key);
      }
    }
    rebuildPluginSlots();
    return;
  }

  // 首次迁移：若 user_configs 尚无记录而 localStorage 有历史启停偏好，则一次性上收落库
  const legacyActive = readActivationPrefs();
  if (Object.keys(legacyActive).length > 0 && persistPrefsHandler) {
    persistPrefsHandler(
      JSON.stringify({
        active: legacyActive,
        singleSelections: {...persistedSingleSelections},
      }),
    );
  }
}

/** 设定并持久化 single 槽位仲裁选择键。 */
export function setSingleSlotSelection(slot: string, selectedKey: string | undefined): void {
  globalSlotRegistry.selectSingle(slot, selectedKey);
  if (selectedKey) {
    persistedSingleSelections[slot] = selectedKey;
  } else {
    delete persistedSingleSelections[slot];
  }
  rebuildPluginSlots();
  flushPluginPrefsToStore();
}

export interface PluginPrefsStoreAdapter {
  readonly loaded: boolean;
  readonly pluginPrefsJson: string | null;
  patch(
    field: 'pluginPrefsJson',
    value: string,
    payload: { pluginPrefsJson: string },
  ): Promise<boolean>;
}

/** 由宿主装配层绑定 userConfigStore，避免通用配置 store 反向依赖插件域。 */
export function bindPluginPrefsStore(store: PluginPrefsStoreAdapter): Disposable {
  return watch(
    () => [store.loaded, store.pluginPrefsJson] as const,
    ([isLoaded, rawJson]) => {
      if (!isLoaded) return;
      syncPluginPrefsFromUserConfig(rawJson, (nextJson) => {
        void store.patch('pluginPrefsJson', nextJson, { pluginPrefsJson: nextJson });
      });
    },
    { immediate: true },
  );
}

function resetEntryCounts(entry: PluginEntry): void {
  entry.commandCount = 0;
  entry.rendererCount = 0;
  entry.styleCount = 0;
  entry.slotCount = 0;
  entry.settingsTabCount = 0;
  entry.shortcutCount = 0;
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

function buildPluginSystemApi(): PluginSystemApi {
  return {
    async prefersReducedMotion(): Promise<boolean> {
      const api = typeof window !== 'undefined' ? window.desktopAPI?.plugins?.windows : undefined;
      if (!api) return false;
      return Boolean(await api.prefersReducedMotion());
    },
    saveFile(blob, suggestedName, kind) {
      return saveUserFile(blob, suggestedName, kind);
    },
  };
}

function buildPluginWindowsApi(pluginId: string): ScopedWindowsApi {
  const handles = new Map<string, PluginWindowHandle>();
  const resolveApi = () => {
    const api = typeof window !== 'undefined' ? window.desktopAPI?.plugins?.windows : undefined;
    if (!api) throw new Error('当前环境不支持插件窗口能力');
    return api;
  };
  const wrapHandle = (raw: { pluginId: string; id: string; visible: boolean }): PluginWindowHandle => {
    let visible = raw.visible;
    const handle: PluginWindowHandle = {
      id: raw.id,
      pluginId: raw.pluginId,
      get visible() {
        return visible;
      },
      async show() {
        const res = await resolveApi().show(pluginId, raw.id);
        if (!res.ok) throw new Error(res.error ?? '显示插件窗口失败');
        visible = res.visible ?? true;
        return visible;
      },
      async hide() {
        const res = await resolveApi().hide(pluginId, raw.id);
        if (!res.ok) throw new Error(res.error ?? '隐藏插件窗口失败');
        visible = res.visible ?? false;
        return visible;
      },
      async toggle() {
        const res = await resolveApi().toggle(pluginId, raw.id);
        if (!res.ok) throw new Error(res.error ?? '切换插件窗口显隐失败');
        visible = res.visible ?? !visible;
        return visible;
      },
      async sendCommand(command: string, payload?: unknown) {
        const res = await resolveApi().sendCommand(pluginId, raw.id, command, payload);
        if (!res.ok) throw new Error(res.error ?? '向插件窗口发送指令失败');
      },
    };
    handles.set(raw.id, handle);
    return handle;
  };

  return {
    async open(id: string) {
      const res = await resolveApi().open(pluginId, id);
      if (!res.ok || !res.handle) throw new Error(res.error ?? `打开插件窗口 ${id} 失败`);
      return wrapHandle(res.handle);
    },
    get(id: string) {
      return handles.get(id);
    },
    list() {
      return [...handles.values()];
    },
    async close(id: string) {
      const res = await resolveApi().close(pluginId, id);
      if (!res.ok) throw new Error(res.error ?? `关闭插件窗口 ${id} 失败`);
      handles.delete(id);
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
    terminal: entry.trusted && entry.permissions.includes('terminal') ? buildPluginTerminalApi(track) : undefined,
    previewTabs: buildPluginPreviewTabsApi(entry.plugin.id),
    contextMenu: {
      openTextCommands(event, commands, actions) {
        const {openCommandMenu} = useContextMenu();
        return openCommandMenu(
          event,
          commands.map(command => ({command})),
          actions ?? {},
        );
      },
    },
    windows: entry.permissions.includes('window') ? buildPluginWindowsApi(entry.plugin.id) : undefined,
    system: buildPluginSystemApi(),
    workspace: entry.trusted ? buildPluginWorkspaceApi(track) : undefined,
    // 工具通道按权限装配：声明了 mcp 但当前环境无桌面桥时返回显式抛错桩，而不是静默 undefined
    mcp: entry.permissions.includes('mcp')
      ? (window.desktopAPI?.pluginMcp
          ? buildPluginMcpApi(entry.plugin.id, track)
          : {
              publish() {
                throw new Error('插件 MCP 通道仅在桌面端可用');
              },
            })
      : undefined,
    styles: {
      add(css, options) {
        const dispose = addPluginStyle(entry.plugin.id, css, options);
        entry.styleCount = countPluginStyles(entry.plugin.id);
        return track(() => {
          dispose();
          entry.styleCount = countPluginStyles(entry.plugin.id);
        });
      },
    },
    slots: {
      contribute(name, item) {
        const dispose = globalSlotRegistry.contribute(name, item, entry.plugin.id);
        entry.slotCount += 1;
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
        const wrapped = (payload: unknown, next?: () => unknown) => {
          if (typeof next === 'function') {
            let nextCalled = false;
            const wrappedNext = () => {
              nextCalled = true;
              return next();
            };
            try {
              return (listener as (p: unknown, n: () => unknown) => unknown)(payload, wrappedNext);
            } catch (err) {
              console.error(`[pluginHost] 插件 ${entry.plugin.id} 事件监听异常: event=${event}`, err);
              return nextCalled ? undefined : wrappedNext();
            }
          }
          try {
            return (listener as (p: unknown) => unknown)(payload);
          } catch (err) {
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 事件监听异常: event=${event}`, err);
            return false;
          }
        };
        return track(globalEventBus.on(event, wrapped as typeof listener, options));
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
        const wrapped: typeof listener = snapshot => {
          try {
            listener(snapshot);
          } catch (err) {
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 主题监听异常:`, err);
          }
        };
        return track(globalThemeService.subscribe(wrapped));
      },
      getTokensCss: () => globalThemeService.getTokensCss(),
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
      removeWhere(settingsTabs, t => t.key === key);
      settingsTabs.push({ ...tab, component: markRaw(tab.component), key, pluginId: entry.plugin.id });
      settingsTabs.sort((a, b) => (a.order ?? 0) - (b.order ?? 0));
      entry.settingsTabCount += 1;
      return track(() => {
        removeWhere(settingsTabs, t => t.key === key);
        entry.settingsTabCount = Math.max(0, entry.settingsTabCount - 1);
      });
    },
    registerInputKeydown: handler =>
      track(
        globalEventBus.on('composer/keydown', ({event, ctx}) => {
          try {
            return handler(event, ctx) === true;
          } catch (err) {
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 输入框按键钩子异常:`, err);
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
          } catch (err) {
            // 单个发送前钩子异常不阻断发送主流程，但记录日志便于排查
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 发送前钩子异常:`, err);
          }
          if (!cancelledInHook) {
            next();
          }
        }),
      ),
    registerShortcut: contribution => {
      const actionId = pluginShortcutId(entry.plugin.id, contribution.id);
      // 默认组合非法时 declareShortcut 直接抛错：插件开发期就暴露，不要等用户按键没反应
      const disposeDeclaration = declareShortcut({
        id: actionId,
        label: contribution.label,
        owner: entry.plugin.id,
        ownerLabel: resolvePluginName(entry.plugin),
        scope: contribution.scope ?? 'global',
        defaultKeys: contribution.keys,
        system: contribution.system === true,
      });
      const disposeHandler = registerShortcutHandler(actionId, () => {
        try {
          Promise.resolve(contribution.run()).catch(err => {
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 快捷键执行异常: id=${contribution.id}`, err);
          });
        } catch (err) {
          console.error(`[pluginHost] 插件 ${entry.plugin.id} 快捷键执行异常: id=${contribution.id}`, err);
        }
      });
      entry.shortcutCount += 1;
      return track(() => {
        disposeHandler();
        disposeDeclaration();
        entry.shortcutCount = Math.max(0, entry.shortcutCount - 1);
      });
    },
    registerGlobalShortcut: handler =>
      track(
        globalEventBus.on('app/shortcut', event => {
          try {
            return handler(event) === true;
          } catch (err) {
            console.error(`[pluginHost] 插件 ${entry.plugin.id} 全局快捷键钩子异常:`, err);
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
    sourceType: options.sourceType,
    trusted: options.trusted === true || options.builtin === true,
    builtin: options.builtin === true,
    removable: options.removable !== false,
    permissions: options.permissions ?? [],
    active: false,
    disposables: [],
    commandCount: 0,
    rendererCount: 0,
    styleCount: 0,
    slotCount: 0,
    settingsTabCount: 0,
    shortcutCount: 0,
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
  // 兜底：插件漏掉的样式节点在这里按归属全清，避免停用后留下孤儿 <style>
  clearPluginStyles(id);
  // 同理：插件没关的预览标签一并回收，否则标签条留着点开一片空白
  closePluginTabs(id);
  // 快捷键动作按归属兜底回收：漏一个就会在设置页留一条永远点不动的死动作
  revokeShortcutsOfOwner(id);
  resetEntryCounts(entry);
  entry.active = false;
}

export function unregisterPlugin(id: string): void {
  deactivatePlugin(id);
  clearPluginStyles(id);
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
): (ProcessRendererContribution & {readonly matched?: unknown}) | undefined {
  const entries = globalSlotRegistry.listEntries('conversation.chat.node');
  if (entries.length > 0) {
    try {
      const matched = resolveChainMatch(entries, {item, ctx});
      if (matched) {
        return {
          id: matched.entry.key,
          priority: matched.entry.priority,
          match: () => true,
          component: matched.entry.component,
          matched: matched.matched,
        };
      }
    } catch (err) {
      // select 抛出异常时兜底回落内置，避免整条过程区白屏
      console.error('[pluginHost] conversation.chat.node 链式分发失败:', err);
    }
  }
  for (const spec of processRenderers) {
    try {
      if (spec.match(item, ctx)) return spec;
    } catch (err) {
      console.error(`[pluginHost] 过程渲染器匹配异常: id=${spec.id}`, err);
    }
  }
  return undefined;
}

export function runInputKeydownHooks(event: KeyboardEvent, ctx: SlashCommandContext): boolean {
  return globalEventBus.bail('composer/keydown', {event, ctx});
}

export function runGlobalShortcutHooks(event: KeyboardEvent): boolean {
  return globalEventBus.bail('app/shortcut', event);
}

/**
 * 输入区命令上下文提供者。
 *
 * <p>声明式快捷键（`contributes.keybindings`）触发的是命令，而命令要读当前输入框文本 ——
 * 这个上下文只有输入区组件知道。由 ChatInputArea 挂载时提供，卸载即摘。</p>
 *
 * <p><b>为什么是栈而不是单个变量</b>：输入区可以同时有好几个（主视图 + 各分屏）。
 * 单个变量被后挂载的分屏抢走后，分屏卸载又把它抖成 null，主视图的快捷键就永久失效了；
 * 栈顶即当前活跃输入区，分屏摘掉后主视图自然回到栈顶。</p>
 */
const inputCommandContextProviders: Array<() => SlashCommandContext> = [];

/** 当前活跃输入区的上下文（栈顶）：最后聚焦过的那个输入区优先，其次才是最后挂载的。 */
const activeInputCommandContext = (): (() => SlashCommandContext) | null =>
  inputCommandContextProviders[inputCommandContextProviders.length - 1] ?? null;

export function provideInputCommandContext(provider: (() => SlashCommandContext) | null): Disposable {
  if (!provider) return () => {};
  inputCommandContextProviders.push(provider);
  let disposed = false;
  return () => {
    if (disposed) return;
    disposed = true;
    const index = inputCommandContextProviders.lastIndexOf(provider);
    if (index >= 0) inputCommandContextProviders.splice(index, 1);
  };
}

/**
 * 把某个已登记的输入区提到栈顶。
 *
 * <p>由输入区获得焦点时调用：命令读的是「用户正在打字的那个输入框」，
 * 不能因為分屏后挂载就一直把上下文送给它。</p>
 */
export function activateInputCommandContext(provider: (() => SlashCommandContext) | null): void {
  if (!provider) return;
  const index = inputCommandContextProviders.lastIndexOf(provider);
  if (index < 0 || index === inputCommandContextProviders.length - 1) return;
  inputCommandContextProviders.splice(index, 1);
  inputCommandContextProviders.push(provider);
}

/** 执行一条已注册命令（key 为注册表里的归一 key）；没有活动输入区或命令不存在时返回 false。 */
export function runRegisteredCommand(commandKey: string): boolean {
  const command = globalCommandRegistry.list().find(item => item.key === commandKey);
  const context = activeInputCommandContext()?.();
  if (!command || !context) return false;
  try {
    Promise.resolve(command.run(context)).catch(err => {
      console.error(`[pluginHost] 命令执行异常: key=${commandKey}`, err);
    });
  } catch (err) {
    console.error(`[pluginHost] 命令执行异常: key=${commandKey}`, err);
  }
  return true;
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
  resetPluginStyles();
  resetPluginTabs();
  commands.splice(0, commands.length);
  processRenderers.splice(0, processRenderers.length);
  settingsTabs.splice(0, settingsTabs.length);
  legacySlotSeq = 0;
  if (flushPrefsTimer !== null) {
    clearTimeout(flushPrefsTimer);
    flushPrefsTimer = null;
  }
  localPrefsRevision = 0;
  syncedPrefsRevision = 0;
  persistedActivePrefs = {};
  persistedSingleSelections = {};
  persistPrefsHandler = null;
  globalSlotRegistry.reset();
  globalEventBus.reset();
  globalCommandRegistry.reset();
  globalThemeService.reset();
  rebuildPluginSlots();
}

/** 内置插件的国际化元数据键：未登记的插件沿用 manifest 原文。 */
const PLUGIN_I18N_KEYS: Readonly<Record<string, { readonly name: string; readonly description: string }>> = {
  'lingxi-terminal': {
    name: 'terminalPlugin.name',
    description: 'terminalPlugin.description',
  },
  'lingxi-3d-viewer': {
    name: 'model3dPlugin.name',
    description: 'model3dPlugin.description',
  },
};

function resolvePluginName(plugin: LingXiPlugin): string {
  const keys = PLUGIN_I18N_KEYS[plugin.id];
  return keys ? t(keys.name) : plugin.name;
}

function resolvePluginDescription(plugin: LingXiPlugin): string | undefined {
  const keys = PLUGIN_I18N_KEYS[plugin.id];
  return keys ? t(keys.description) : plugin.description;
}

const pluginList = computed<RegisteredPluginInfo[]>(() =>
  Array.from(entries.values()).map(entry => ({
    id: entry.plugin.id,
    name: resolvePluginName(entry.plugin),
    version: entry.plugin.version,
    description: resolvePluginDescription(entry.plugin),
    author: entry.plugin.author,
    active: entry.active,
    error: entry.error,
    sourceDir: entry.sourceDir,
    sourceType: entry.sourceType,
    builtin: entry.builtin,
    removable: entry.removable,
    commandCount: entry.commandCount,
    rendererCount: entry.rendererCount,
    styleCount: entry.styleCount,
    slotCount: entry.slotCount,
    settingsTabCount: entry.settingsTabCount,
    shortcutCount: entry.shortcutCount,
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
