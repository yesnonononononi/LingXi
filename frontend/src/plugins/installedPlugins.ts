import * as Vue from 'vue';
import {ref} from 'vue';
import {clearPluginCanvasImage, setPluginCanvasImage} from '../composables/useBackgroundPreference';
import {freezeHostComponents} from './hostComponents';
import {t} from '../i18n';
import {resolveDesktopProtocolUrl} from '../utils/tauriBridge';
import {pickDirectory} from '../composables/useDirectoryPicker';

import type {DesktopPluginsAPI, InstalledPluginManifest, PluginPackagePreview} from '../utils/platform';
import {
    forgetPluginActivation,
    registerPlugin,
    runRegisteredCommand,
    unregisterPlugin,
    usePluginHost
} from './pluginHost';
import type {Disposable, LingXiPlugin, PluginContext} from './types';

type PluginActivateFn = (ctx: PluginContext) => void | Disposable | Promise<void | Disposable>;

/** 插件入口模块的导出形态：`activate` / `apply` 命名导出或默认函数/对象导出。 */
interface PluginModule {
  readonly activate?: PluginActivateFn;
  readonly apply?: PluginActivateFn;
  readonly default?: PluginModule | PluginActivateFn;
}

/** 插件加载失败：id + 用户看得懂的原因。界面要显示它，不能只 console。 */
export interface PluginLoadFailure {
  readonly id: string;
  readonly name: string;
  readonly code: string;
  readonly message: string;
}

const HOST_API_VERSION = '3';
const installedError = ref<string | null>(null);
const installedLoading = ref(false);
const loadFailures = ref<PluginLoadFailure[]>([]);
let initialized = false;
let moduleLoadSeq = 0;

function resolvePluginsApi(): DesktopPluginsAPI | undefined {
  if (typeof window === 'undefined') return undefined;
  return window.desktopAPI?.plugins;
}

/**
 * 插件与宿主共用同一份 Vue 运行时。
 *
 * <p>插件是独立构建的单文件 ESM，`import 'vue'` 在 blob 模块里解析不到；若各自打包一份 Vue，
 * 响应式与组件实例会和宿主分裂，插件组件挂进宿主树就会失效。</p>
 *
 * <p>`components` 只放**已经稳定**的宿主通用组件：插件复用它们才能和宿主保持一致的
 * 主题、键盘与无障碍行为。放开一个组件等于承诺长期兼容，别按需往里塞业务组件。</p>
 *
 * <p>`i18n` 给插件复用宿主字典：内置插件可以复用宿主已有的稳定文案键，
 * 避免两边复制字典导致文案跑偏。代价是插件与宿主 key 绑死——宿主删 key，
 * 插件显示的就是 key，所以只许用稳定 key。</p>
 *
 * <p>`pickDirectory` 是宿主统一的目录选择入口：后端在本机时弹系统目录框，远端后端时弹目录浏览窗。
 * 「本机还是远端」的判据留在宿主，插件只管拿选中的路径，不要自己判本地/远端。</p>
 */
function exposeHostRuntime(): void {
  const hostFs = typeof window !== 'undefined' ? (window.desktopAPI?.hostFs ?? null) : null;
  const components = freezeHostComponents();
  Object.assign(globalThis, {
    LingXi: Object.freeze({hostApiVersion: HOST_API_VERSION, vue: Vue, hostFs, components, i18n: {t}, pickDirectory}),
  });
}

function resolveActivateFn(mod: PluginModule): PluginActivateFn | undefined {
  if (typeof mod.default === 'function') return mod.default;
  const target = mod.default && typeof mod.default === 'object' ? mod.default : mod;
  return target.activate ?? target.apply;
}

/**
 * 包形态入口：走 `lx-plugin://` 让浏览器自己解析相对 import。
 *
 * <p>不能再用 blob / data URL：那两种形态没有路径，产物里的 `import './chunk.js'`
 * 一律解析失败，而报错只说"模块找不到"，看不出是入口形态选错了。</p>
 */
/**
 * 包形态样式里的相对 `url()` 重写成 `lx-plugin://` 绝对地址。
 *
 * <p>样式是以文本注入 `<style>` 的，相对地址会按页面 origin 解析 —— 图标、字体全 404，
 * 而 404 不会让样式报错，表现就是"样式生效了但资源是空的"。绝对地址与 data URL 原样保留。</p>
 */
/** 归一化相对路径；越界（`..` 跑出根）时返回空串。渲染进程没有 node path，自己拼。 */
function normalizeRelativePath(raw: string): string {
  const out: string[] = [];
  for (const segment of raw.split('/')) {
    if (!segment || segment === '.') continue;
    if (segment === '..') {
      if (out.length === 0) return '';
      out.pop();
      continue;
    }
    out.push(segment);
  }
  return out.join('/');
}

function rewriteStyleUrls(css: string, pluginId: string, stylesPath: string | null | undefined): string {
  const normalized = (stylesPath ?? '').replace(/\\/g, '/');
  const slash = normalized.lastIndexOf('/');
  const baseDir = slash >= 0 ? normalized.slice(0, slash + 1) : '';
  return css.replace(/url\(\s*(['"]?)([^'")]+)\1\s*\)/g, (match, _quote, raw) => {
    const target = String(raw).trim();
    if (/^(?:[a-z][a-z0-9+.-]*:|\/\/|#)/i.test(target)) return match;
    const joined = target.startsWith('/') ? target.slice(1) : `${baseDir}${target}`;
    const resolved = normalizeRelativePath(joined);
    if (!resolved) return match;
    return `url("${resolveDesktopProtocolUrl('lx-plugin', pluginId, resolved)}")`;
  });
}

async function importPluginModuleFromScheme(id: string, main: string): Promise<PluginModule> {
  const relative = main.replace(/^\.?\//, '');
  const url = resolveDesktopProtocolUrl('lx-plugin', id, relative);
  return (await import(/* @vite-ignore */ url)) as PluginModule;
}

/**
 * 单文件入口：源码内联执行。
 *
 * <p>历史形态必须保留：现有手写插件都是单个 ESM 文本，没有目录结构可解析。</p>
 */
async function importPluginModule(source: string): Promise<PluginModule> {
  const stamped = `${source}\n//# sourceURL=lx-plugin-${++moduleLoadSeq}.mjs`;
  const dataUrl = `data:text/javascript;charset=utf-8,${encodeURIComponent(stamped)}`;
  if (typeof window === 'undefined' || typeof URL === 'undefined' || typeof URL.createObjectURL !== 'function') {
    return (await import(/* @vite-ignore */ dataUrl)) as PluginModule;
  }
  const blobUrl = URL.createObjectURL(new Blob([stamped], { type: 'text/javascript' }));
  try {
    return (await import(/* @vite-ignore */ blobUrl)) as PluginModule;
  } catch {
    // 打包态 file:// 下部分环境会拦截 blob 模块加载，此时回退 data URL
    return (await import(/* @vite-ignore */ dataUrl)) as PluginModule;
  } finally {
    URL.revokeObjectURL(blobUrl);
  }
}

/** 安装的插件先按清单注册；入口模块推迟到用户应用时才下载执行，未应用的插件不跑任何代码。 */
function toLazyPlugin(api: DesktopPluginsAPI, manifest: InstalledPluginManifest): LingXiPlugin {
  return {
    id: manifest.id,
    name: manifest.name,
    version: manifest.version,
    description: manifest.description,
    author: manifest.author || undefined,
    async activate(ctx) {
      const cleanup: Disposable[] = [];
      try {
        const declarativeThemes = manifest.contributes?.themes ?? [];
        for (const themeDef of declarativeThemes) {
          ctx.theme.register({
            id: `${manifest.id}/${themeDef.id}`,
            label: themeDef.label,
            variants: themeDef.variants ?? {},
          });
        }
        if (declarativeThemes.length > 0 && ctx.theme.getSnapshot().activeThemeId === null) {
          ctx.theme.selectTheme(`${manifest.id}/${declarativeThemes[0].id}`);
        }

        const declarativeCommands = manifest.contributes?.commands ?? [];
        for (const cmdDef of declarativeCommands) {
          const textToInsert = cmdDef.insertText;
          if (!cmdDef.id || !cmdDef.name || typeof textToInsert !== 'string' || textToInsert.length === 0) {
            continue;
          }
          cleanup.push(
            ctx.commands.register({
              key: cmdDef.id,
              name: cmdDef.name,
              desc: cmdDef.desc ?? cmdDef.name,
              run: actionCtx => {
                actionCtx.setText(textToInsert);
                actionCtx.focusInput();
              },
            }),
          );
        }

        // 声明式快捷键：只做「按键 → 执行已声明的命令」，键与动作分开声明，
        // 同一条命令既能从菜单点也能从键按，不存在第二套执行逻辑
        for (const binding of manifest.contributes?.keybindings ?? []) {
          if (!binding.id || !binding.label || !binding.keys || !binding.command) continue;
          const commandKey = binding.command.includes('/')
            ? binding.command
            : `${manifest.id}/${binding.command}`;
          cleanup.push(
            ctx.registerShortcut({
              id: binding.id,
              label: binding.label,
              keys: binding.keys,
              system: binding.system === true,
              run: () => {
                runRegisteredCommand(commandKey);
              },
            }),
          );
        }

        const declarativeImages = manifest.contributes?.canvasImage ?? [];        if (declarativeImages.length > 0) {
          const primary = declarativeImages[0];
          const resolvedUrl =
            primary.source.startsWith('data:') ||
            primary.source.startsWith('http://') ||
            primary.source.startsWith('https://')
              ? primary.source
              : await ctx.resolveAsset(primary.source);
          setPluginCanvasImage(manifest.id, resolvedUrl);
          cleanup.push(() => clearPluginCanvasImage(manifest.id));
        }

        const hasWindows = (manifest.contributes?.windows?.length ?? 0) > 0;
        const hasTray = (manifest.contributes?.tray?.length ?? 0) > 0;
        if (hasWindows || hasTray) {
          const regRes = await api.windows?.registerPlugin(manifest);
          if (regRes && !regRes.ok) {
            throw new Error(regRes.error ?? `注册插件 ${manifest.name} 的窗口/托盘贡献失败`);
          }
          cleanup.push(() => {
            void api.windows?.unregisterPlugin(manifest.id)?.catch(err => {
              console.error(`[installedPlugins] 注销插件 ${manifest.id} 窗口贡献失败:`, err);
            });
          });
        }

        // 清单声明的构建产物样式表：在入口模块之前注入，模块自己 add 的样式排在它后面
        const entry = manifest.main
          ? await api.readEntry(manifest.id)
          : {ok: true, styles: null, source: undefined, error: undefined};
        if (!entry.ok) throw new Error(entry.error ?? `读取插件 ${manifest.name} 的入口失败`);
        if (entry.styles) {
          const css =
            manifest.module === 'package' ? rewriteStyleUrls(entry.styles, manifest.id, manifest.styles) : entry.styles;
          cleanup.push(ctx.styles.add(css, {key: 'bundle'}));
        }

        if (!manifest.main) {
          return () => {
            while (cleanup.length > 0) cleanup.pop()?.();
          };
        }

        if (manifest.module === 'package') {
          const mod = await importPluginModuleFromScheme(manifest.id, manifest.main);
          const activate = resolveActivateFn(mod);
          if (typeof activate !== 'function') throw new Error(`插件 ${manifest.name} 没有导出 activate 或 apply 函数`);
          const mainCleanup = await activate(ctx);
          return () => {
            if (typeof mainCleanup === 'function') mainCleanup();
            while (cleanup.length > 0) cleanup.pop()?.();
          };
        }

        if (entry.source === undefined) throw new Error(entry.error ?? `读取插件 ${manifest.name} 的入口失败`);
        const mod = await importPluginModule(entry.source);
        const activate = resolveActivateFn(mod);
        if (typeof activate !== 'function') throw new Error(`插件 ${manifest.name} 没有导出 activate 或 apply 函数`);
        const mainCleanup = await activate(ctx);
        return () => {
          if (typeof mainCleanup === 'function') mainCleanup();
          while (cleanup.length > 0) cleanup.pop()?.();
        };
      } catch (err) {
        while (cleanup.length > 0) cleanup.pop()?.();
        throw err;
      }
    },
  };
}

function registerInstalled(api: DesktopPluginsAPI, manifest: InstalledPluginManifest): Promise<void> {
  return registerPlugin(toLazyPlugin(api, manifest), {
    sourceDir: manifest.sourceDir || undefined,
    sourceType: manifest.sourceType ?? '',
    // 内置插件随应用签名分发：默认启用，并继承写盘 / 文件监听 / 画布 MCP 这些受信能力
    // builtin 必须显式传：设置页靠它把插件分到「内置插件」Tab，trusted 只是同一来源的派生量
    builtin: manifest.builtin === true,
    // 内置插件随应用一起分发，删掉下次启动原样回来：不给卸载入口（主进程同样以「预置插件不能卸载」拒绝）
    removable: manifest.builtin !== true && manifest.removable !== false,
    trusted: manifest.builtin === true,
    autoActivate: manifest.builtin === true,
    permissions: manifest.permissions ?? [],
    async resolveAsset(relativePath) {
      const result = await api.readAsset({ id: manifest.id, path: relativePath });
      if (!result.ok || !result.dataUrl) throw new Error(result.error ?? `读取插件资源失败：${relativePath}`);
      return result.dataUrl;
    },
  });
}

/**
 * 用安装时记录的源目录重刷快照，然后重注册插件。
 *
 * <p><b>为什么「重注册」就等于热重载：</b>`registerPlugin` 遇到同 id 会先 `unregisterPlugin`
 * （停用 + 跑完所有 disposables + 删 entry），再按启停记录重新 activate。所以旧的 `<style>`、
 * 槽位、设置页 Tab 都会被真实回收，不会叠一层；原来处于「已应用」的插件会自动用新入口重跑。</p>
 */
export async function refreshPluginSnapshot(id: string): Promise<InstalledPluginManifest> {
  const api = resolvePluginsApi();
  if (!api) throw new Error('刷新插件快照仅在桌面端可用');
  const result = await api.refresh(id);
  if (!result.ok || !result.manifest) throw new Error(result.error ?? '刷新插件快照失败');
  await registerInstalled(api, result.manifest);
  return result.manifest;
}

/** 启动时加载已安装插件（幂等）；Web 端没有插件目录，直接跳过。 */
export async function initInstalledPlugins(): Promise<void> {
  if (initialized) return;
  initialized = true;
  exposeHostRuntime();
  await reloadInstalledPlugins();
}

/**
 * 加载一批插件：先逐个体检，再注册。
 *
 * <p>体检不过的整体跳过并记进 `loadFailures`：半注册的插件会抢到槽位却渲染不出内容,
 * 用户看到的是空白面板而不是「这个插件坏了」。同一 id 之前注册过的要先摘掉，别留半截能力。</p>
 */
export async function loadPlugins(manifests: InstalledPluginManifest[]): Promise<PluginLoadFailure[]> {
  const api = resolvePluginsApi();
  if (!api) return [];
  const failures: PluginLoadFailure[] = [];
  for (const manifest of manifests) {
    try {
      const inspected = await api.inspect(manifest.id);
      const detail = inspected.ok ? inspected.inspect : undefined;
      if (!detail || !detail.ok || !detail.manifest) {
        const first = detail?.errors?.[0];
        failures.push({
          id: manifest.id,
          name: manifest.name,
          code: first?.code ?? 'INSPECT_FAILED',
          message: first?.message ?? inspected.error ?? '插件体检失败',
        });
        unregisterPlugin(manifest.id);
        continue;
      }
      await registerInstalled(api, detail.manifest);
    } catch (err) {
      failures.push({
        id: manifest.id,
        name: manifest.name,
        code: 'LOAD_FAILED',
        message: err instanceof Error ? err.message : String(err),
      });
      unregisterPlugin(manifest.id);
    }
  }
  return failures;
}

/** 加载失败的插件清单（插件管理页要显示原因，不能只写日志）。 */
export function usePluginLoadFailures() {
  return loadFailures;
}

export async function reloadInstalledPlugins(): Promise<void> {
  const api = resolvePluginsApi();
  if (!api) return;
  installedLoading.value = true;
  installedError.value = null;
  try {
    const result = await api.list();
    if (!result.ok) throw new Error(result.error ?? '读取已安装插件失败');
    const list = result.plugins ?? [];
    const nextIds = new Set(list.map(item => item.id));
    for (const current of usePluginHost().plugins.value) {
      if (!nextIds.has(current.id)) {
        unregisterPlugin(current.id);
      }
    }
    loadFailures.value = await loadPlugins(list);
  } catch (err) {
    installedError.value = err instanceof Error ? err.message : String(err);
  } finally {
    installedLoading.value = false;
  }
}

/** 选目录安装；同 id 重装时先卸掉旧实例，再按用户原有启停记录恢复。 */
export async function installPluginFromDir(): Promise<InstalledPluginManifest | null> {
  const api = resolvePluginsApi();
  if (!api) throw new Error('插件安装仅在桌面端可用');
  const result = await api.installFromDir();
  if (result.canceled) return null;
  if (!result.ok || !result.manifest) throw new Error(result.error ?? '安装插件失败');
  await registerInstalled(api, result.manifest);
  return result.manifest;
}

/**
 * 选插件安装包：只返回摘要，不安装。
 *
 * <p>拆成两步是为了让用户在安装前先看到「这个包要 native 权限」。装完再问等于问晚了。</p>
 */
export async function pickPluginPackage(): Promise<PluginPackagePreview | null> {
  const api = resolvePluginsApi();
  if (!api) throw new Error('插件安装仅在桌面端可用');
  const result = await api.pickZip();
  if (result.canceled) return null;
  if (!result.ok || !result.preview) throw new Error(result.error ?? '读取插件安装包失败');
  return result.preview;
}

/** 安装已选中的包：按摘要里声明的能力全部确认后交给主进程。 */
export async function installPluginPackage(preview: PluginPackagePreview): Promise<InstalledPluginManifest> {
  const api = resolvePluginsApi();
  if (!api) throw new Error('插件安装仅在桌面端可用');
  const result = await api.installFromZip(preview.manifest.permissions ?? []);
  if (!result.ok || !result.manifest) throw new Error(result.error ?? '安装插件失败');
  await registerInstalled(api, result.manifest);
  return result.manifest;
}

export async function uninstallPlugin(id: string): Promise<void> {
  const api = resolvePluginsApi();
  if (!api) throw new Error('插件卸载仅在桌面端可用');
  unregisterPlugin(id);
  forgetPluginActivation(id);
  const result = await api.uninstall(id);
  if (!result.ok) throw new Error(result.error ?? '卸载插件失败');
}

export async function openPluginsDir(): Promise<void> {
  const result = await resolvePluginsApi()?.openDir();
  if (result && !result.ok) throw new Error(result.error ?? '打开插件目录失败');
}

export function useInstalledPlugins() {
  return {
    supported: !!resolvePluginsApi(),
    loading: installedLoading,
    error: installedError,
  };
}

/** 仅用于测试隔离，重置初始化标记与加载状态。 */
export function resetInstalledPluginsForTest(): void {
  initialized = false;
  installedLoading.value = false;
  installedError.value = null;
}
