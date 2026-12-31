import type {InjectionKey} from 'vue';
import type {PromptCardData} from './chat';
import type {BackgroundTasksState} from '../views/chat/useBackgroundTasks';

export type PreviewTabKind = 'file' | 'files' | 'page' | 'plan' | 'task' | 'review' | 'new' | 'plugin';

export interface UnifiedPreviewTab {
  /** 全局唯一 Tab 键：`<kind>:<targetId>`（plugin 为 `plugin:<pluginId>:<id>`） */
  key: string;
  kind: PreviewTabKind;
  targetId: string;
  title: string;
  /** 仅 page 类型可能携带 */
  url?: string;
  /**
   * 标签指向的地址：「复制地址」拷的就是它。
   *
   * <p>文件标签填真实文件路径（`targetId` 是 `abs:…` 这类内部标识，不是给人看的地址），
   * 页面标签填 URL；没有可复制地址的标签不填 —— 菜单据此决定出不出这一项，不再按 kind 猜。</p>
   */
  address?: string;
  favicon?: string;
  isLoading?: boolean;
  /** 是否为单标签复用的差异审查页（`file:review`），用于在标签栏展示审查图标与标题。 */
  isReview?: boolean;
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
  /** 所属会话 ID：区分主会话、侧栏会话等不同来源，避免拿错会话的 feed 去读任务。 */
  sessionId?: string;
  /**
   * 来源面板持有的实时任务流（经 markRaw 包装，避免被响应式代理拆包内部 Ref）。
   * 仅在该流仍存活且仍绑定 {@link sessionId} 时复用；面板关闭或切会话后预览框按需回落独立读取。
   */
  feed?: BackgroundTasksState;
}

/** 工作区 Diff 审查标签：面板内固定工作台（工具栏「审查」卡片入口）。 */
export interface ReviewPreviewTab {
  id: string;
  title: string;
}

/** 工作区文件预览标签：左树右内容固定工作台（工具栏「文件」卡片入口）。 */
export interface FilesPreviewTab {
  id: string;
  title: string;
}

export const PLAN_PREVIEW_KEY: InjectionKey<(tab: PlanPreviewTab) => void> = Symbol('planPreview');

