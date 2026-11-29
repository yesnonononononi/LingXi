import {ref} from 'vue';
import type {
  Disposable,
  SlotContribution,
  SlotDeclaration,
  SlotKind,
  SlotMap,
  SlotName,
} from './contract';

/** 按 kind 提取 SlotMap 中的槽位名集合，用于批量声明的类型收口。 */
export type SlotNamesOfKind<K extends SlotKind> = {
  [P in SlotName]: SlotMap[P]['kind'] extends K ? P : never;
}[SlotName];
import {
  normalizeContributionKey,
  resolveSingleEntry,
  type SingleResolution,
  type StoredSlotEntry,
} from './dispatch';

interface InjectorRecord {
  readonly apply: () => void | Disposable;
  cleanup?: Disposable;
}

interface DeclaredSlotRecord {
  readonly kind: SlotKind;
  epoch: number;
}

export interface SlotErrorRecord {
  readonly slot: string;
  readonly key: string;
  readonly message: string;
}

export interface SlotAssemblySnapshot {
  readonly slot: string;
  readonly kind?: SlotKind;
  readonly selectedKey?: string;
  readonly entries: readonly StoredSlotEntry[];
  readonly singleResolution?: SingleResolution;
}

/**
 * 槽位注册表核心：管理槽位声明、五种 kind 贡献、冲突检测、`slots.inject` 生命周期及渲染崩溃退位。
 */
export class SlotRegistry {
  private readonly declarations = new Map<string, DeclaredSlotRecord>();
  private readonly entries = new Map<string, StoredSlotEntry[]>();
  private readonly injectors = new Map<string, InjectorRecord[]>();
  private readonly singleSelections = new Map<string, string>();
  private readonly errorRecords = new Map<string, SlotErrorRecord>();
  private readonly errorListeners = new Set<(record: SlotErrorRecord, abdicated: boolean) => void>();
  /** 正在执行 `inject` 回调的槽位集合，用于拦截同一槽位上的重入声明/移除。 */
  private readonly activeInjectSlots = new Set<string>();
  private readonly versionCounter = ref(0);
  private seqCounter = 0;

  private bumpVersion(): void {
    this.versionCounter.value += 1;
  }

  /** 在响应式上下文中读取版本号，供 `<SlotOutlet>` 与装配视图建立依赖。 */
  readVersion(): number {
    return this.versionCounter.value;
  }

  /** 声明槽位存在并触发对应 `inject` 回调；卸载声明时自动回收注入产物。 */
  declareSlot<K extends SlotName>(name: K, spec: SlotDeclaration<K>): Disposable {
    if (this.activeInjectSlots.has(name)) {
      throw new Error(`禁止在 slots.inject("${name}") 回调内重入声明同一槽位`);
    }
    const prev = this.declarations.get(name);
    const nextEpoch = (prev?.epoch ?? 0) + 1;
    this.declarations.set(name, { kind: spec.kind, epoch: nextEpoch });
    this.replayInjectors(name);
    this.bumpVersion();

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      if (this.activeInjectSlots.has(name)) {
        throw new Error(`禁止在 slots.inject("${name}") 回调内重入移除同一槽位`);
      }
      const current = this.declarations.get(name);
      if (current && current.epoch === nextEpoch) {
        this.declarations.delete(name);
        this.teardownInjectors(name);
        this.bumpVersion();
      }
    };
  }

  /** 批量声明 `single` 槽位（编译期校验全部名字在 SlotMap 中均为 `single`）。 */
  declareSingleSlots(names: readonly SlotNamesOfKind<'single'>[]): Disposable[] {
    return names.map(name => this.declareSlot(name, { kind: 'single' } as SlotDeclaration<typeof name>));
  }

  /** 注册槽位贡献：按 `kind` 执行装载期冲突校验，返回可撤销句柄。 */
  contribute<K extends SlotName>(
    name: K,
    item: SlotContribution<K>,
    pluginId = 'host',
  ): Disposable {
    const declared = this.declarations.get(name);
    const raw = item as unknown as {
      readonly key: string;
      readonly entryKey?: string;
      readonly label?: string;
      readonly iconPath?: string;
      readonly order?: number;
      readonly priority?: number;
      readonly select?: (owner: never) => unknown;
      readonly component: StoredSlotEntry['component'];
    };
    const normalizedKey = normalizeContributionKey(raw.key, pluginId);
    const kind: SlotKind = declared?.kind ?? this.inferKind(raw);
    const list = this.entries.get(name) ?? [];

    const duplicateKey = list.find(existing => existing.key === normalizedKey);
    if (duplicateKey) {
      throw new Error(`插件冲突: slot=${name}, key=${normalizedKey}, 已被 ${duplicateKey.key} 占用`);
    }
    if (kind === 'keyed') {
      if (!raw.entryKey) {
        throw new Error(`keyed 槽位贡献缺少 entryKey: slot=${name}, key=${normalizedKey}`);
      }
      const duplicateEntryKey = list.find(existing => existing.entryKey === raw.entryKey);
      if (duplicateEntryKey) {
        throw new Error(
          `插件冲突: slot=${name}, entryKey=${raw.entryKey}, 已被 ${duplicateEntryKey.key} 占用`,
        );
      }
    }

    const stored: StoredSlotEntry = {
      slot: name,
      kind,
      key: normalizedKey,
      pluginId,
      order: raw.order ?? 0,
      priority: raw.priority ?? 100,
      seq: ++this.seqCounter,
      entryKey: raw.entryKey,
      label: raw.label,
      iconPath: raw.iconPath,
      select: raw.select,
      component: raw.component,
      abdicated: false,
    };
    list.push(stored);
    this.entries.set(name, list);
    this.bumpVersion();

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      const current = this.entries.get(name);
      if (!current) return;
      const idx = current.indexOf(stored);
      if (idx >= 0) {
        current.splice(idx, 1);
      }
      if (current.length === 0) {
        this.entries.delete(name);
      }
      this.errorRecords.delete(`${name}::${normalizedKey}`);
      this.bumpVersion();
    };
  }

  /**
   * 声明驱动的贡献挂点：槽位已声明时立即执行，后续声明重放时先回收旧产物再执行。
   * 回调内向该槽位 `contribute` 是标准用法；禁止在回调内再次 `declareSlot` 同一槽位。
   */
  inject<K extends SlotName>(name: K, apply: () => void | Disposable): Disposable {
    const record: InjectorRecord = { apply };
    const list = this.injectors.get(name) ?? [];
    list.push(record);
    this.injectors.set(name, list);

    if (this.declarations.has(name)) {
      this.runInjector(name, record);
    }

    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      this.disposeRecord(record);
      const current = this.injectors.get(name);
      if (!current) return;
      const idx = current.indexOf(record);
      if (idx >= 0) {
        current.splice(idx, 1);
      }
      if (current.length === 0) {
        this.injectors.delete(name);
      }
    };
  }

  /** 设置 `single` 槽位的权威选择键（通常来自业务端配置）。 */
  selectSingle(name: string, key: string | undefined): void {
    if (key === undefined) {
      this.singleSelections.delete(name);
    } else {
      this.singleSelections.set(name, key);
    }
    this.bumpVersion();
  }

  /** 读取 `single` 槽位的权威选择键。 */
  readSingleSelection(name: string): string | undefined {
    return this.singleSelections.get(name);
  }

  /** 读取指定槽位的运行时规格。 */
  readDeclaration(name: string): DeclaredSlotRecord | undefined {
    return this.declarations.get(name);
  }

  /** 读取指定槽位当前全部已注册条目。 */
  listEntries(name: string): readonly StoredSlotEntry[] {
    this.readVersion();
    return this.entries.get(name) ?? [];
  }

  /** 订阅槽位条目渲染/选择器错误通知（用于宿主同步投影状态）。 */
  onEntryError(listener: (record: SlotErrorRecord, abdicated: boolean) => void): Disposable {
    this.errorListeners.add(listener);
    let disposed = false;
    return () => {
      if (disposed) return;
      disposed = true;
      this.errorListeners.delete(listener);
    };
  }

  /** 标记崩溃条目退位（`abdicate`）并记录诊断信息；未退位种类仅记录错误。 */
  reportEntryError(slot: string, key: string, error: unknown, abdicate: boolean): void {
    const message = error instanceof Error ? error.message : String(error);
    const record: SlotErrorRecord = { slot, key, message };
    this.errorRecords.set(`${slot}::${key}`, record);
    if (abdicate) {
      const list = this.entries.get(slot);
      const target = list?.find(entry => entry.key === key);
      if (target && !target.abdicated) {
        target.abdicated = true;
      }
    }
    for (const listener of [...this.errorListeners]) {
      try {
        listener(record, abdicate);
      } catch (listenerErr) {
        console.error('[SlotRegistry] errorListener 执行异常:', listenerErr);
      }
    }
    this.bumpVersion();
  }

  /** 列出当前已记录的槽位渲染错误。 */
  listErrors(): readonly SlotErrorRecord[] {
    this.readVersion();
    return [...this.errorRecords.values()];
  }

  /** 导出当前全部槽位的装配快照，供装配视图与诊断面板消费。 */
  listAssembly(): readonly SlotAssemblySnapshot[] {
    this.readVersion();
    const names = new Set<string>([
      ...this.declarations.keys(),
      ...this.entries.keys(),
    ]);
    const result: SlotAssemblySnapshot[] = [];
    for (const slot of [...names].sort()) {
      const decl = this.declarations.get(slot);
      const slotEntries = [...(this.entries.get(slot) ?? [])];
      const selectedKey = this.singleSelections.get(slot);
      const kind = decl?.kind ?? slotEntries[0]?.kind;
      result.push({
        slot,
        kind,
        selectedKey,
        entries: slotEntries,
        singleResolution: kind === 'single' ? resolveSingleEntry(slotEntries, selectedKey) : undefined,
      });
    }
    return result;
  }

  /** 清空全部状态，仅用于测试隔离。 */
  reset(): void {
    for (const name of [...this.injectors.keys()]) {
      this.teardownInjectors(name);
    }
    this.declarations.clear();
    this.entries.clear();
    this.injectors.clear();
    this.singleSelections.clear();
    this.errorRecords.clear();
    this.activeInjectSlots.clear();
    this.seqCounter = 0;
    this.bumpVersion();
  }

  private inferKind(raw: { entryKey?: string; select?: unknown }): SlotKind {
    if (raw.select) return 'chain';
    if (raw.entryKey) return 'keyed';
    return 'single';
  }

  private runInjector(name: string, record: InjectorRecord): void {
    this.disposeRecord(record);
    this.activeInjectSlots.add(name);
    try {
      const cleanup = record.apply();
      if (typeof cleanup === 'function') {
        record.cleanup = cleanup;
      }
    } finally {
      this.activeInjectSlots.delete(name);
    }
  }

  private replayInjectors(name: string): void {
    const list = this.injectors.get(name);
    if (!list) return;
    for (const record of [...list]) {
      this.runInjector(name, record);
    }
  }

  private teardownInjectors(name: string): void {
    const list = this.injectors.get(name);
    if (!list) return;
    for (const record of [...list].reverse()) {
      this.disposeRecord(record);
    }
  }

  private disposeRecord(record: InjectorRecord): void {
    const fn = record.cleanup;
    record.cleanup = undefined;
    if (fn) {
      try {
        fn();
      } catch {
        // 单个清理失败不阻断其余资源回收
      }
    }
  }
}

/** 默认全局槽位注册表实例。 */
export const globalSlotRegistry = new SlotRegistry();
