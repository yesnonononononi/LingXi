import {type ComputedRef, ref, type Ref, watch} from 'vue';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import {isMainListSession} from '../../utils/sessionVisibility';
import {
  isDraftSession,
  sessionBelongsToWorkspace,
  sortPinnedFirst,
  type ProjectGroup,
} from './useSessionGrouping';

/**
 * 侧边栏工作空间展开态：`expandedWorkspaces`（折叠/展开）与 `fullyExpandedWorkspaces`
 * （超阈值时「展开显示」全量）以及驱动它们的两个 watch。
 *
 * <p>两个 ref 放在一起，是因为下面的 activeSessionId watch 会**同时**写它们；
 * 拆到两个 composable 会引入初始化顺序依赖（immediate watch 在 setup 期同步执行）。</p>
 *
 * <p><b>与实际渲染列表保持同一口径：</b>激活会话时优先直接查 {@code projectGroups}
 * （未传时按 {@link sessionBelongsToWorkspace}、{@link isMainListSession} 与 {@link sortPinnedFirst}
 * 推算同一份组内有序列表），避免把历史对话、草稿或隐藏来源会话混入组内下标，
 * 防止点击前 {@code sessionVisibleLimit} 条可见会话时误触发「展开显示」。</p>
 */

export interface WorkspaceExpansionOptions {
  workspaces: ComputedRef<WorkspaceVO[] | undefined>;
  activeSessionId: ComputedRef<string | null>;
  sessions: ComputedRef<ChatSession[]>;
  /** 每组默认展示条数，超过则该组需要「展开显示」；默认 5 */
  sessionVisibleLimit?: number;
  /** 可选：当前分组结果，用于判断工作区可见会话与组内真实渲染下标。 */
  projectGroups?: ComputedRef<ProjectGroup[]>;
}

export function useWorkspaceExpansion(options: WorkspaceExpansionOptions): {
  expandedWorkspaces: Ref<Record<string, boolean>>;
  fullyExpandedWorkspaces: Ref<Record<string, boolean>>;
  toggleWorkspaceExpand: (wsId: string | number) => void;
} {
  const { workspaces, activeSessionId, sessions, sessionVisibleLimit = 5, projectGroups } = options;

  const expandedWorkspaces = ref<Record<string, boolean>>({});
  const fullyExpandedWorkspaces = ref<Record<string, boolean>>({});

  const hasVisibleSessions = (wsKey: string): boolean => {
    if (!projectGroups) return true;
    const group = projectGroups.value.find(g => String(g.workspace.id) === wsKey);
    return (group?.sessions.length ?? 0) > 0;
  };

  const toggleWorkspaceExpand = (wsId: string | number) => {
    const key = String(wsId);
    const next = !expandedWorkspaces.value[key];
    // 工作区无可见会话时不触发展开；若之前残留展开态仍允许收起。
    if (next && !hasVisibleSessions(key)) return;
    expandedWorkspaces.value[key] = next;
  };

  /** 定位激活会话所属工作区及其实际渲染顺序列表（草稿与未归属会话返回 null）。 */
  const resolveTargetGroup = (sessionId: string): { key: string; sessions: ChatSession[] } | null => {
    const targetId = String(sessionId);
    if (projectGroups) {
      const group = projectGroups.value.find(
        g => g.workspace.id != null && g.sessions.some(s => String(s.id) === targetId)
      );
      if (!group || group.workspace.id == null) return null;
      return { key: String(group.workspace.id), sessions: group.sessions };
    }

    const session = sessions.value.find(s => String(s.id) === targetId);
    if (!session || isDraftSession(session)) return null;
    const wsList = workspaces.value ?? [];
    const ws = wsList.find(candidate => candidate.id != null && sessionBelongsToWorkspace(session, candidate, wsList));
    if (!ws || ws.id == null) return null;

    const visibleInGroup = sortPinnedFirst(
      sessions.value.filter(s => {
        if (isDraftSession(s)) return false;
        if (String(s.id) !== targetId && !isMainListSession(s)) return false;
        return sessionBelongsToWorkspace(s, ws, wsList);
      })
    );
    return { key: String(ws.id), sessions: visibleInGroup };
  };

  // 默认不展开所有工作空间
  watch(
    () => workspaces.value,
    (list) => {
      if (list) {
        for (const ws of list) {
          if (ws.id && expandedWorkspaces.value[String(ws.id)] === undefined) {
            expandedWorkspaces.value[String(ws.id)] = false;
          }
        }
      }
    },
    { immediate: true }
  );

  // 当激活某个会话时，自动展开对应的工作空间；若该会话在渲染列表里越过可见上限，再完整展开保证可见。
  watch(
    () => activeSessionId.value,
    (sessionId) => {
      if (!sessionId) return;
      const target = resolveTargetGroup(sessionId);
      if (!target) return;
      expandedWorkspaces.value[target.key] = true;
      const idx = target.sessions.findIndex(s => String(s.id) === String(sessionId));
      if (idx >= sessionVisibleLimit) {
        fullyExpandedWorkspaces.value[target.key] = true;
      }
    },
    { immediate: true }
  );

  return { expandedWorkspaces, fullyExpandedWorkspaces, toggleWorkspaceExpand };
}
