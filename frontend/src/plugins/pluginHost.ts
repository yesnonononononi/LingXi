import {computed, ref, shallowReactive} from 'vue';
import type {ImageProcessItem} from '../utils/readImageTools';
import type {RendererContext} from '../components/chat/process/processRenderers';
import type {
  Disposable,
  LingXiPlugin,
  PluginContext,
  ProcessRendererContribution,
  RegisteredPluginInfo,
  SlashCommandContribution,
} from './types';

interface PluginEntry {
  readonly plugin: LingXiPlugin;
  active: boolean;
  error?: string;
  readonly disposables: Disposable[];
  commandCount: number;
  rendererCount: number;
}

const entries = shallowReactive<Map<string, PluginEntry>>(new Map());
const commands = shallowReactive<SlashCommandContribution[]>([]);
const processRenderers = shallowReactive<ProcessRendererContribution[]>([]);
const isInspectorOpen = ref(false);

function removeWhere<T>(list: T[], predicate: (item: T) => boolean): void {
  for (let i = list.length - 1; i >= 0; i--) {
    if (predicate(list[i])) list.splice(i, 1);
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

function buildContext(entry: PluginEntry): PluginContext {
  const track = (fn: Disposable): Disposable => {
    entry.disposables.push(fn);
    return fn;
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
    onDispose(fn) {
      track(fn);
    },
  };
}

/** 注册插件并默认立即激活；同 id 重复注册时先停用旧实例。 */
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
  });
  entries.set(plugin.id, entry);
  if (autoActivate) {
    await activatePlugin(plugin.id);
  }
}

export async function activatePlugin(id: string): Promise<boolean> {
  const entry = entries.get(id);
  if (!entry || entry.active) return !!entry?.active;
  entry.error = undefined;
  try {
    await entry.plugin.activate(buildContext(entry));
    entry.active = true;
    return true;
  } catch (err) {
    runDisposables(entry.disposables);
    entry.commandCount = 0;
    entry.rendererCount = 0;
    entry.active = false;
    entry.error = err instanceof Error ? err.message : String(err);
    return false;
  }
}

export function deactivatePlugin(id: string): void {
  const entry = entries.get(id);
  if (!entry || !entry.active) return;
  runDisposables(entry.disposables);
  entry.commandCount = 0;
  entry.rendererCount = 0;
  entry.active = false;
}

export async function togglePlugin(id: string): Promise<void> {
  const entry = entries.get(id);
  if (!entry) return;
  if (entry.active) {
    deactivatePlugin(id);
  } else {
    await activatePlugin(id);
  }
}

export function resolvePluginProcessRenderer(
  item: ImageProcessItem,
  ctx: RendererContext,
): ProcessRendererContribution | undefined {
  return processRenderers.find(spec => spec.match(item, ctx));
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
  isInspectorOpen.value = false;
}

const pluginList = computed<RegisteredPluginInfo[]>(() =>
  Array.from(entries.values()).map(entry => ({
    id: entry.plugin.id,
    name: entry.plugin.name,
    version: entry.plugin.version,
    description: entry.plugin.description,
    active: entry.active,
    error: entry.error,
    commandCount: entry.commandCount,
    rendererCount: entry.rendererCount,
  })),
);

export function usePluginHost() {
  return {
    plugins: pluginList,
    commands,
    processRenderers,
    isInspectorOpen,
    registerPlugin,
    activatePlugin,
    deactivatePlugin,
    togglePlugin,
    setPluginInspectorOpen,
    togglePluginInspector,
  };
}
