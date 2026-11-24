import {computed, type ComputedRef, ref, type Ref} from 'vue';
import {Comment01Icon} from '@hugeicons/core-free-icons';
import type {BranchedMenuChild, BranchedMenuItem} from '../../components/common/BranchedMenu.vue';
import type {ChatSession} from '../../types/chat';
import {t} from '../../i18n';
import type {ProjectGroup} from './useSessionGrouping';

/**
 * 侧边栏会话可见性逻辑：截断阈值、展开态、BranchedMenu 树形数据。
 *
 * <p>与 {@link useSessionGrouping} 一样只吃 {@link Ref}，可脱离组件单测。
 * 唯一的外部耦合是 i18n {@link t}（模块级响应式单例，语言切换时会重算）。</p>
 */

/** 每组默认直接展示的会话条数；超出走「展开显示」。 */
export const SESSION_VISIBLE_LIMIT = 5;

export interface SessionVisibilitySources {
  /** 置顶分区（跨工作区，恒在最顶且恒展开）。 */
  pinnedSessions: ComputedRef<ChatSession[]>;
  projectGroups: ComputedRef<ProjectGroup[]>;
  unassignedSessions: ComputedRef<ChatSession[]>;
  expandedWorkspaces: Ref<Record<string, boolean>>;
  /** 由 {@link useWorkspaceExpansion} 提供（activeSessionId watch 也会写它，故不由本 composable 创建） */
  fullyExpandedWorkspaces: Ref<Record<string, boolean>>;
}

/** 置顶分区的分组键：不参与截断，也不需要「展开显示」。 */
export const PINNED_GROUP_KEY = 'ws-pinned';

/** 历史对话分区的分组键：没有 workspace.id 可键控展开态。 */
export const UNASSIGNED_GROUP_KEY = 'ws-unassigned';

export function useSessionVisibility(sources: SessionVisibilitySources): {
  isFullyExpanded: (key: string) => boolean;
  toggleFullyExpanded: (key: string) => void;
  limitSessions: (key: string, sessions: ChatSession[]) => ChatSession[];
  buildBranchedChildren: (key: string, sessions: ChatSession[]) => BranchedMenuChild[];
  isSectionOpen: (key: string) => boolean;
  setSectionOpen: (key: string, open: boolean) => void;
  toggleSection: (key: string) => void;
  branchedMenuItems: ComputedRef<BranchedMenuItem[]>;
  branchedOpenIndices: ComputedRef<number[]>;
} {
  const { pinnedSessions, projectGroups, unassignedSessions, expandedWorkspaces, fullyExpandedWorkspaces } = sources;

  const isFullyExpanded = (key: string) => fullyExpandedWorkspaces.value[key] === true;

  const toggleFullyExpanded = (key: string) => {
    fullyExpandedWorkspaces.value[key] = !fullyExpandedWorkspaces.value[key];
  };

  // 按限制截断会话列表；超出时返回前 5 条，由「展开显示」控制全量。
  // 置顶分区是用户亲手挑出来的，截断它就等于让第 6 个置顶会话要再点一次「展开显示」。
  const limitSessions = (key: string, sessions: ChatSession[]): ChatSession[] => {
    if (key === PINNED_GROUP_KEY) return sessions;
    if (sessions.length <= SESSION_VISIBLE_LIMIT || isFullyExpanded(key)) return sessions;
    return sessions.slice(0, SESSION_VISIBLE_LIMIT);
  };

  /**
   * 置顶 / 历史对话分区（没有 workspace.id 的两块）的展开态。
   *
   * <p>工作区的展开态另有一处真源 `expandedWorkspaces`：激活会话时它会被自动展开逻辑写入，
   * 所以不能在这里再存一份。而置顶与历史没有 id，早前**干脆没有状态**，派生索引就把它们
   * 恒报为展开 —— 用户折叠后只要点到任意 folder，索引数组重算并回灌 BranchedMenu 的内部集合，
   * 这两块就自己弹开（报障的「点 folder，另外两个分区同步展开」）。</p>
   */
  const sectionOpen = ref<Record<string, boolean>>({});

  /** 置顶与历史不按工作区 id 键控，展开态只认本文件的 `sectionOpen`。 */
  const isIdlessSection = (key: string): boolean => key === PINNED_GROUP_KEY || key === UNASSIGNED_GROUP_KEY;

  /** 语义键 `ws-<id>` → `expandedWorkspaces` 的键（工作区 id）。 */
  const toWorkspaceKey = (key: string): string => key.replace(/^ws-/, '');

  // 展开态只有一个真源，对外一律按键读写，调用方不要自己拼索引。
  const isSectionOpen = (key: string): boolean => {
    if (isIdlessSection(key)) return sectionOpen.value[key] !== false;
    return expandedWorkspaces.value[toWorkspaceKey(key)] === true;
  };

  const setSectionOpen = (key: string, open: boolean): void => {
    if (isIdlessSection(key)) {
      sectionOpen.value[key] = open;
      return;
    }
    expandedWorkspaces.value[toWorkspaceKey(key)] = open;
  };

  const toggleSection = (key: string): void => setSectionOpen(key, !isSectionOpen(key));

  // 计算供 BranchedMenu 消费的孩子列表：截断 + 「展开显示」伪条目
  const buildBranchedChildren = (key: string, sessions: ChatSession[]): BranchedMenuChild[] => {
    const children: BranchedMenuChild[] = limitSessions(key, sessions).map(s => ({
      value: String(s.id),
      label: s.title || t('session.newConversation'),
      icon: Comment01Icon,
      raw: s,
      children: (s.subSessions ?? []).filter(sub => String(sub.id) !== String(s.id)).map(sub => ({
        value: String(sub.id),
        label: sub.name || (sub.agentId ? `Agent #${sub.agentId}` : t('chat.subSessions.fallbackName')),
        icon: Comment01Icon,
        raw: sub,
        ownerSessionId: String(s.id),
      }))
    }));
    if (sessions.length > SESSION_VISIBLE_LIMIT) {
      children.push({
        value: `more-${key}`,
        label: isFullyExpanded(key)
          ? t('chat.sidebar.collapseDisplay')
          : t('chat.sidebar.expandDisplay', { count: sessions.length }),
        icon: undefined,
        raw: null
      });
    }
    return children;
  };

  // 构造供 BranchedMenu 树形组件消费的分支数据
  const branchedMenuItems = computed<BranchedMenuItem[]>(() => {
    const items: BranchedMenuItem[] = [];

    // 置顶分区恒在最顶；raw 为 null ⇒ 展开态走 sectionOpen（默认展开）。
    if (pinnedSessions.value.length > 0) {
      items.push({
        label: t('chat.sidebar.pinned'),
        value: PINNED_GROUP_KEY,
        raw: null,
        children: buildBranchedChildren(PINNED_GROUP_KEY, pinnedSessions.value)
      });
    }

    for (const group of projectGroups.value) {
      items.push({
        label: group.workspace.name || group.workspace.workDir || t('session.workspace'),
        value: `ws-${group.workspace.id}`,
        raw: group.workspace,
        children: buildBranchedChildren(String(group.workspace.id), group.sessions)
      });
    }

    if (unassignedSessions.value.length > 0) {
      items.push({
        label: t('chat.sidebar.history'),
        value: UNASSIGNED_GROUP_KEY,
        raw: null,
        children: buildBranchedChildren(UNASSIGNED_GROUP_KEY, unassignedSessions.value)
      });
    }

    return items;
  });

  // 展开态的唯一真源是语义键（ws-pinned / ws-<id> / ws-unassigned），索引只是一层投影：
  // 任何一个分区变化只影响它自己那一项，不会波及其它分区。
  const branchedOpenIndices = computed<number[]>(() => {
    const indices: number[] = [];
    branchedMenuItems.value.forEach((item, idx) => {
      // 没有 id 的工作区分组无法键控展开态（也没有对应的展开态条目），保持恒展开。
      if (item.raw && !item.raw.id) {
        indices.push(idx);
        return;
      }
      if (isSectionOpen(item.value ?? '')) indices.push(idx);
    });
    return indices;
  });

  return {
    isFullyExpanded,
    toggleFullyExpanded,
    limitSessions,
    buildBranchedChildren,
    isSectionOpen,
    setSectionOpen,
    toggleSection,
    branchedMenuItems,
    branchedOpenIndices
  };
}
