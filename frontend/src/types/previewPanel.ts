import type {InjectionKey} from 'vue';
import type {PromptCardData} from './chat';

export type PreviewTabKind = 'file' | 'page' | 'plan' | 'task' | 'workflow' | 'new' | 'plugin';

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

/**
 * 后台任务输出标签：右侧面板里展示一条后台任务的命令与输出。
 *
 * <p>输出的空间归面板所有（宽度可拖、可最大化），任务列表只留一行摘要——窄条里塞 `<pre>`
 * 正是这次要收掉的东西。</p>
 */
export interface TaskPreviewTab {
  /** 任务标识，同时是标签键 `task:<id>` 的后半段 */
  id: string;
  title: string;
}

export const PLAN_PREVIEW_KEY: InjectionKey<(tab: PlanPreviewTab) => void> = Symbol('planPreview');

/**
 * 工作流标签：右侧面板里画一张工作流模板（编辑态）并看它在本会话的运行态。
 *
 * <p>标签身份就是一个模板，因此同一模板永远只有一张标签：再次打开只是把它激活。</p>
 */
export interface WorkflowPreviewTab {
  /** 模板 id，同时是标签键 `workflow:<id>` 的后半段；`new` 表示尚未落库的新模板 */
  id: string;
  title: string;
  /** 首次打开或外部点进运行卡片时默认落到编辑态还是运行态 */
  initialMode?: 'edit' | 'run';
  /** 切入运行态时优先选中的运行实例 id */
  initialRunId?: string;
  /** 外部重新聚焦递增信号：即便是同一模板标签，也能把运行视图同步到指定 runId */
  focusSeq?: number;
}

