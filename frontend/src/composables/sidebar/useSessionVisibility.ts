import {computed, type ComputedRef, ref, type Ref} from 'vue';
import {Comment01Icon} from '@hugeicons/core-free-icons';
import type {BranchedMenuChild, BranchedMenuItem} from '../../components/common/BranchedMenu.vue';
import type {ChatSession} from '../../types/chat';
import {t} from '../../i18n';
import {partitionSubSessions} from '../../utils/sessionVisibility';
import {
  partitionWorkspaceSessions,
  sessionListFolderKey,
  workflowFolderKey,
  type ProjectGroup,
} from './useSessionGrouping';

/**
 * 侧边栏会话可见性逻辑：截断阈值、展开态、BranchedMenu 树形数据。
 *
 * <p>与 {@link useSessionGrouping} 一样只吃 {@link Ref}，可脱离组件单测。
 * 唯一的外部耦合是 i18n {@link t}（模块级响应式单例，语言切换时会重算）。</p>
 */

/** 每组默认直接展示的会话条数；超出走「展开显示」。 */
export const SESSION_VISIBLE_LIMIT = 5;

export interface SessionVisibilitySources {
  projectGroups: ComputedRef<ProjectGroup[]>;
  unassignedSessions: ComputedRef<ChatSession[]>;
  expandedWorkspaces: Ref<Record<string, boolean>>;
  /** 由 {@link useWorkspaceExpansion} 提供（activeSessionId watch 也会写它，故不由本 composable 创建） */
  fullyExpandedWorkspaces: Ref<Record<string, boolean>>;
}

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
  const { projectGroups, unassignedSessions, expandedWorkspaces, fullyExpandedWorkspaces } = sources;

  const isFullyExpanded = (key: string) => fullyExpandedWorkspaces.value[key] === true;

  const toggleFullyExpanded = (key: string) => {
    fullyExpandedWorkspaces.value[key] = !fullyExpandedWorkspaces.value[key];
  };

  // 按限制截断会话列表；超出时返回前 5 条，由「展开显示」控制全量。
  // 置顶会话排在自己组的最前面（见 useSessionGrouping 的 sortPinnedFirst），因此不会被截掉。
  const limitSessions = (key: string, sessions: ChatSession[]): ChatSession[] => {
    if (sessions.length <= SESSION_VISIBLE_LIMIT || isFullyExpanded(key)) return sessions;
    return sessions.slice(0, SESSION_VISIBLE_LIMIT);
  };

  /**
   * 「历史对话」分区（唯一没有 workspace.id 的一块）的展开态。
   *
   * <p>工作区的展开态另有一处真源 `expandedWorkspaces`：激活会话时它会被自动展开逻辑写入，
   * 所以不能在这里再存一份。历史分组没有 id，早前**干脆没有状态**，派生索引就把它
   * 恒报为展开 —— 用户折叠后只要点到任意 folder，索引数组重算并回灌 BranchedMenu 的内部集合，
   * 这块就自己弹开（报障的「点 folder，另外两个分区同步展开」）。</p>
   */
  const sectionOpen = ref<Record<string, boolean>>({});

  /** 历史对话不按工作区 id 键控，展开态只认本文件的 `sectionOpen`。 */
  const isIdlessSection = (key: string): boolean => key === UNASSIGNED_GROUP_KEY;

  /** 语义键 `ws-<id>` → `expandedWorkspaces` 的键（工作区 id）。 */
  const toWorkspaceKey = (key: string): string => key.replace(/^ws-/, '');

  /** 分区是否存在可见会话：空工作区不允许置为展开，也不进入展开索引。 */
  const sectionHasSessions = (key: string): boolean => {
    if (isIdlessSection(key)) return unassignedSessions.value.length > 0;
    const wsKey = toWorkspaceKey(key);
    const group = projectGroups.value.find(g => String(g.workspace.id) === wsKey);
    return (group?.sessions.length ?? 0) > 0;
  };

  // 展开态只有一个真源，对外一律按键读写，调用方不要自己拼索引。
  const isSectionOpen = (key: string): boolean => {
    if (!sectionHasSessions(key)) return false;
    if (isIdlessSection(key)) return sectionOpen.value[key] !== false;
    return expandedWorkspaces.value[toWorkspaceKey(key)] === true;
  };

  const setSectionOpen = (key: string, open: boolean): void => {
    if (open && !sectionHasSessions(key)) return;
    if (isIdlessSection(key)) {
      sectionOpen.value[key] = open;
      return;
    }
    expandedWorkspaces.value[toWorkspaceKey(key)] = open;
  };

  const toggleSection = (key: string): void => setSectionOpen(key, !isSectionOpen(key));

  const toBranchedSessionChild = (s: ChatSession): BranchedMenuChild => ({
    value: String(s.id),
    label: s.title || t('session.newConversation'),
    icon: Comment01Icon,
    raw: s,
    children: partitionSubSessions(s.subSessions).teamSubSessions.filter(sub => String(sub.id) !== String(s.id)).map(sub => ({
      value: String(sub.id),
      label: sub.name || (sub.agentId ? `Agent #${sub.agentId}` : t('chat.subSessions.fallbackName')),
      icon: Comment01Icon,
      raw: sub,
      ownerSessionId: String(s.id),
    }))
  });

  const buildSessionChildren = (limitKey: string, list: ChatSession[]): BranchedMenuChild[] => {
    const children: BranchedMenuChild[] = limitSessions(limitKey, list).map(toBranchedSessionChild);
    if (list.length > SESSION_VISIBLE_LIMIT) {
      children.push({
        value: `more-${limitKey}`,
        label: isFullyExpanded(limitKey)
          ? t('chat.sidebar.collapseDisplay')
          : t('chat.sidebar.expandDisplay', { count: list.length }),
        icon: undefined,
        raw: null
      });
    }
    return children;
  };

  // 计算供 BranchedMenu 消费的孩子列表：存在工作流会话的工作区拆成「工作流 / 会话列表」二级文件夹
  const buildBranchedChildren = (key: string, sessions: ChatSession[]): BranchedMenuChild[] => {
    if (key !== UNASSIGNED_GROUP_KEY) {
      const buckets = partitionWorkspaceSessions(sessions);
      if (buckets.hasWorkflowFolder) {
        const wfKey = workflowFolderKey(key);
        const chatKey = sessionListFolderKey(key);
        return [
          {
            value: wfKey,
            label: t('chat.sidebar.workflowFolder'),
            icon: Comment01Icon,
            isGroup: true,
            badgeCount: buckets.workflowSessions.length,
            raw: null,
            children: buildSessionChildren(wfKey, buckets.workflowSessions),
          },
          {
            value: chatKey,
            label: t('chat.sidebar.sessionListFolder'),
            icon: Comment01Icon,
            isGroup: true,
            badgeCount: buckets.regularSessions.length,
            raw: null,
            children: buildSessionChildren(chatKey, buckets.regularSessions),
          },
        ];
      }
    }
    return buildSessionChildren(key, sessions);
  };

  // 构造供 BranchedMenu 树形组件消费的分支数据
  const branchedMenuItems = computed<BranchedMenuItem[]>(() => {
    const items: BranchedMenuItem[] = [];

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

  // 展开态的唯一真源是语义键（ws-<id> / ws-unassigned），索引只是一层投影：
  // 任何一个分区变化只影响它自己那一项，不会波及其它分区。
  const branchedOpenIndices = computed<number[]>(() => {
    const indices: number[] = [];
    branchedMenuItems.value.forEach((item, idx) => {
      if (!item.children?.length) return;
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
