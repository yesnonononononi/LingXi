import type {InjectionKey} from 'vue';
import type {PromptCardData} from './chat';

export type PreviewTabKind = 'file' | 'page' | 'design' | 'plan' | 'new' | 'plugin';

export interface UnifiedPreviewTab {
  /** 全局唯一 Tab 键：`<kind>:<targetId>`（plugin 为 `plugin:<pluginId>:<id>`） */
  key: string;
  kind: PreviewTabKind;
  targetId: string;
  title: string;
  /** 仅 page 类型可能携带 */
  url?: string;
  favicon?: string;
  isLoading?: boolean;
  /** 仅 plugin 类型携带：标签归属的插件 id，内容渲染器据此认领（`targetId` 是插件内的标签 id）。 */
  pluginId?: string;
  /** 仅 plugin 类型携带：插件给标签的 24x24 SVG path 图标。 */
  iconPath?: string;
  /** 仅 plugin 类型携带：插件自己塞的业务数据，渲染器按需取。 */
  data?: unknown;
}

export interface DesignPreviewTab {
  id: string;
  title: string;
  initialContent?: string;
  initialFileName?: string;
}

export interface PlanPreviewTab {
  id: string;
  title: string;
  promptCard: PromptCardData;
  sessionId?: string | number;
}

export interface NewPreviewTab {
  id: string;
  title: string;
}

export const PLAN_PREVIEW_KEY: InjectionKey<(tab: PlanPreviewTab) => void> = Symbol('planPreview');

