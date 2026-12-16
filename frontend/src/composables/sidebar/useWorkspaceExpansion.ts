import {type ComputedRef, ref, type Ref, watch} from 'vue';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import {
  isDraftSession,
  isPinnedSession,
  partitionWorkspaceSessions,
  sessionListFolderKey,
  workflowFolderKey,
  type ProjectGroup,
} from './useSessionGrouping';

/**
 * 侧边栏工作空间展开态：`expandedWorkspaces`（折叠/展开）与 `fullyExpandedWorkspaces`
 * （超阈值时「展开显示」全量）以及驱动它们的两个 watch。
 *
 * <p>两个 ref 放在一起，是因为下面的 activeSessionId watch 会**同时**写它们；
 * 拆到两个 composable 会引入初始化顺序依赖（immediate watch 在 setup 期同步执行）。
 * <b>注意：watch 内两个内联谓词（isMatch 与 sessions.filter）语义不同，禁止合并</b>——
 * 前者要求 workspaceId/workDir 严格相等，后者对 workspaceId 做 trim 且把「无 workspaceId 且无 workDir」
 * 的会话视为通用。合并会改变归属行为（见 .lingxi/plan/plugin-frontend-milestones.md 裁决 R4）。</p>
 *
 * <p><b>激活草稿/置顶会话不展开分组：</b>这两类都不渲染在任何工作区分组里，
 * 为它们展开分组纯属噪声（「点新会话，侧栏自己扒开历史」就是这样来的，2026-11 修）。</p>
 */

export interface WorkspaceExpansionOptions {
  workspaces: ComputedRef<WorkspaceVO[] | undefined>;
  activeSessionId: ComputedRef<string | null>;
  sessions: ComputedRef<ChatSession[]>;
  /** 每组默认展示条数，超过则该组需要「展开显示」；默认 5 */
  sessionVisibleLimit?: number;
  /** 可选：当前分组结果，用于阻止对无可见会话的工作区触发展开。 */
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

  // 当激活某个会话时，自动展开对应的工作空间
  watch(
    () => activeSessionId.value,
    (sessionId) => {
      if (!sessionId) return;
      const session = sessions.value.find(s => s.id === sessionId);
      if (!session) return;
      // 草稿会话（点「新会话」建出的暂存位）和置顶会话都不渲染在任何工作区分组里：
      // 为它们展开分组，用户看到的就是「点了个新会话，侧栏自己扒开一堆历史」——纯噪声。
      if (isDraftSession(session) || isPinnedSession(session)) return;
      if (workspaces.value) {
        for (const ws of workspaces.value) {
          const isMatch = (session.workspaceId !== undefined && session.workspaceId !== null && String(session.workspaceId) === String(ws.id)) ||
            (!session.workspaceId && session.workDir && ws.workDir && session.workDir === ws.workDir);
          if (isMatch && ws.id) {
            expandedWorkspaces.value[String(ws.id)] = true;
            // 激活会话可能排在第 5 条之后，完整展开保证可见。
            // 这里的 inGroup 要跟模板实际渲染的行对齐：草稿与置顶不进工作区分组，
            // 把它们算进来会把下标整体往后推，误触发「展开显示」。
            const key = String(ws.id);
            const inGroup = sessions.value.filter(s => {
              if (isDraftSession(s) || isPinnedSession(s)) return false;
              if (s.workspaceId !== undefined && s.workspaceId !== null && String(s.workspaceId).trim() !== '') {
                return String(s.workspaceId) === String(ws.id);
              }
              return !s.workspaceId && !s.workDir ? true : s.workDir && ws.workDir && s.workDir.trim() === ws.workDir.trim();
            });
            const buckets = partitionWorkspaceSessions(inGroup);
            if (buckets.hasWorkflowFolder) {
              const wfIdx = buckets.workflowSessions.findIndex(s => s.id === sessionId);
              if (wfIdx >= sessionVisibleLimit) {
                fullyExpandedWorkspaces.value[workflowFolderKey(key)] = true;
              }
              const regularIdx = buckets.regularSessions.findIndex(s => s.id === sessionId);
              if (regularIdx >= sessionVisibleLimit) {
                fullyExpandedWorkspaces.value[sessionListFolderKey(key)] = true;
              }
            } else {
              const idx = inGroup.findIndex(s => s.id === sessionId);
              if (idx >= sessionVisibleLimit) {
                fullyExpandedWorkspaces.value[key] = true;
              }
            }
            break;
          }
        }
      }
    },
    { immediate: true }
  );

  return { expandedWorkspaces, fullyExpandedWorkspaces, toggleWorkspaceExpand };
}
