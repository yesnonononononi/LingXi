import type {Disposable} from '../slots/contract';
import type {ThemeService, ThemeSnapshot} from './service';

export interface ThemeTargetDocument {
  readonly documentElement: {
    readonly classList: {toggle(token: string, force?: boolean): boolean};
    readonly dataset: Record<string, string | undefined>;
    readonly style: {
      colorScheme: string;
      setProperty(property: string, value: string): void;
      removeProperty(property: string): string;
    };
  };
  readonly body?: {
    readonly classList: {toggle(token: string, force?: boolean): boolean};
  } | null;
}

/**
 * 主题 DOM 应用器：只负责把 `ThemeSnapshot` 写入 document，不参与任何主题内容计算。
 * 记录上一次写入的 `--lx-*` 键集合，切换或卸载主题时精确擦除旧内联变量以恢复 `tokens.css` 默认值。
 */
export class ThemeApplier {
  private readonly doc: ThemeTargetDocument;
  private appliedKeys = new Set<string>();
  private lastRevision = -1;

  constructor(doc: ThemeTargetDocument) {
    this.doc = doc;
  }

  apply(snapshot: ThemeSnapshot): void {
    if (snapshot.revision === this.lastRevision) return;
    this.lastRevision = snapshot.revision;

    const root = this.doc.documentElement;
    const isDark = snapshot.scheme === 'dark';
    root.classList.toggle('dark', isDark);
    root.classList.toggle('light', !isDark);
    root.dataset.theme = snapshot.scheme;
    root.dataset.lxTheme = snapshot.activeThemeId ?? '';
    root.style.colorScheme = snapshot.scheme;

    if (this.doc.body) {
      this.doc.body.classList.toggle('dark', isDark);
      this.doc.body.classList.toggle('light', !isDark);
    }

    const nextKeys = new Set(Object.keys(snapshot.overrides));
    for (const prevKey of this.appliedKeys) {
      if (!nextKeys.has(prevKey)) {
        root.style.removeProperty(`--lx-${prevKey}`);
      }
    }
    for (const [key, value] of Object.entries(snapshot.overrides)) {
      root.style.setProperty(`--lx-${key}`, value);
    }
    this.appliedKeys = nextKeys;
  }
}

export function bindThemeApplier(service: ThemeService, doc: ThemeTargetDocument): Disposable {
  const applier = new ThemeApplier(doc);
  applier.apply(service.getSnapshot());
  return service.subscribe(snapshot => applier.apply(snapshot));
}
