import type {CommandRegistry} from './commands/registry';
import type {EventBus} from './events/defineEvent';
import {declareChatDomainSlots} from './points/chatDomainSlots';
import {LEGACY_SLOT_MAPPINGS} from './points/legacySlots';
import {declarePreviewPanelSlots} from './points/previewPanelSlots';
import {declareSettingsAndModelSlots} from './points/settingsAndModelSlots';
import {declareStatsAndShellSlots} from './points/statsAndShellSlots';
import {STRUCTURE_SLOT_NAMES} from './points/structureSlots';
import type {Disposable, SlotName} from './slots/contract';
import type {SlotRegistry} from './slots/registry';
import type {ThemeService} from './theme/service';
import {
  globalCommandRegistry,
  globalEventBus,
  globalSlotRegistry,
  globalThemeService,
} from './index';

export interface ExtensionHostServices {
  readonly slots: SlotRegistry;
  readonly events: EventBus;
  readonly commands: CommandRegistry;
  readonly theme: ThemeService;
}

export interface BuiltinBundleEntry {
  readonly id: string;
  readonly name: string;
  readonly description: string;
  readonly apply?: (services: ExtensionHostServices) => Disposable | void;
}

export interface DevPatchConfig {
  readonly disabled?: readonly string[];
  readonly singleSelections?: Readonly<Record<string, string>>;
}

/**
 * 内置装配清单（对应 DSH `dsh-base` 概念）：按确定顺序声明内置结构点与基础服务。
 */
export const BUILTIN_BUNDLE: readonly BuiltinBundleEntry[] = Object.freeze([
  {
    id: 'host/theme',
    name: '内置主题服务',
    description: '持有令牌真源、主题快照折叠与 DOM 应用器',
  },
  {
    id: 'host/structure-slots',
    name: '内置结构点与业务槽位声明',
    description: '声明 19 个存量业务槽位、6 个结构点、常规设置项、全局浮层、预览面板与壁纸槽位',
    apply(services) {
      const disposers: Disposable[] = [];
      for (const mapping of LEGACY_SLOT_MAPPINGS) {
        disposers.push(services.slots.declareSlot(mapping.slot, {kind: 'single'} as never));
      }
      disposers.push(services.slots.declareSlot('settings.section', {kind: 'list'} as never));
      // 壁纸背景层是 SlotOutlet 直连槽位（`ChatBackground.vue` 里 kind="single"），
      // 没有对应旧 6 域字段，所以不走 LEGACY_SLOT_MAPPINGS 投影，必须在这里单独声明。
      disposers.push(services.slots.declareSlot('app.background.media', {kind: 'single'} as never));
      disposers.push(services.slots.declareSlot('conversation.chat.node', {kind: 'chain'} as never));
      for (const name of STRUCTURE_SLOT_NAMES) {
        const kind =
          name === 'conversation.input.ornament' || name === 'conversation.input.popoverShell' ? 'hoc'
          : name === 'settings.general.item' || name === 'shell.overlay' ? 'list'
          : 'single';
        disposers.push(services.slots.declareSlot(name as SlotName, {kind} as never));
      }
      disposers.push(...declareChatDomainSlots(services.slots));
      disposers.push(...declareSettingsAndModelSlots(services.slots));
      disposers.push(...declareStatsAndShellSlots(services.slots));
      disposers.push(...declarePreviewPanelSlots(services.slots));
      return () => {
        while (disposers.length > 0) {
          disposers.pop()?.();
        }
      };
    },
  },
]);

/**
 * 按「内置 bundle → 业务端 single 选择 → 开发态 patch」顺序完成装配，返回整体清理句柄。
 */
export function assembleExtensions(options?: {
  readonly bundle?: readonly BuiltinBundleEntry[];
  readonly singleSelections?: Readonly<Record<string, string>>;
  readonly patch?: DevPatchConfig;
  readonly services?: ExtensionHostServices;
}): Disposable {
  const services: ExtensionHostServices = options?.services ?? {
    slots: globalSlotRegistry,
    events: globalEventBus,
    commands: globalCommandRegistry,
    theme: globalThemeService,
  };
  const bundle = options?.bundle ?? BUILTIN_BUNDLE;
  const disabled = new Set(options?.patch?.disabled ?? []);
  const disposers: Disposable[] = [];

  for (const entry of bundle) {
    if (disabled.has(entry.id)) continue;
    const cleanup = entry.apply?.(services);
    if (typeof cleanup === 'function') {
      disposers.push(cleanup);
    }
  }

  const mergedSelections: Record<string, string> = {
    ...(options?.singleSelections ?? {}),
    ...(options?.patch?.singleSelections ?? {}),
  };
  for (const [slotName, key] of Object.entries(mergedSelections)) {
    services.slots.selectSingle(slotName, key);
  }

  let disposed = false;
  return () => {
    if (disposed) return;
    disposed = true;
    while (disposers.length > 0) {
      disposers.pop()?.();
    }
  };
}
