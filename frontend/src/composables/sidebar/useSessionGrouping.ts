import {computed, type ComputedRef, type Ref} from 'vue';
import type {ChatSession, WorkspaceVO} from '../../types/chat';
import {isMainListSession} from '../../utils/sessionVisibility';

/**
 * 侧边栏会话分组逻辑（纯计算，不依赖 emit / 生命周期）。
 *
 * <p>职责单一：回答「哪些会话归属哪个 workspace」「哪些会话游离在外」「哪个 workspace 处于激活态」。
 * 只接收 {@link Ref} 而非 props 对象，便于脱离组件独立驱动与单测；
 * 调用方（Sidebar.vue）用 <code>computed(() => props.xxx)</code> 包一层以保持响应性。</p>
 *
 * <p><b>谓词语义说明（有意不统一，勿"顺手合并"）</b>：本 composable 中的
 * {@link sessionBelongsToWorkspace} 要求 workDir 在 workspaces 中唯一（sameDirCount === 1）。
 * 而 Sidebar.vue 的 watch(activeSessionId) 内联谓词<strong>不做</strong>唯一性判断，
 * 且把「既无 workspaceId 又无 workDir」的会话计入当前组 —— 两者是既有行为差异，
 * 由主理人裁决本阶段保持原样，统一语义须另开任务并先补可区分两种语义的用例。</p>
 */

/** 已按 workspace 归组的会话集合。 */
export interface ProjectGroup {
  workspace: WorkspaceVO;
  sessions: ChatSession[];
}

export const WORKFLOW_FOLDER_PREFIX = 'wf-folder:';
export const SESSION_LIST_FOLDER_PREFIX = 'chat-folder:';

/** 工作区下「工作流」二级文件夹的语义键。 */
export const workflowFolderKey = (wsId: string | number): string => `${WORKFLOW_FOLDER_PREFIX}${wsId}`;

/** 工作区下「会话列表」二级文件夹的语义键。 */
export const sessionListFolderKey = (wsId: string | number): string => `${SESSION_LIST_FOLDER_PREFIX}${wsId}`;

/** 判断键值是否属于工作区拆出的二级文件夹。 */
export const isWorkspaceSubFolderKey = (key: string): boolean =>
  key.startsWith(WORKFLOW_FOLDER_PREFIX) || key.startsWith(SESSION_LIST_FOLDER_PREFIX);

/** 是否为触发过工作流的主会话。 */
export const isWorkflowSession = (session: Pick<ChatSession, 'hasWorkflowRuns'>): boolean =>
  session.hasWorkflowRuns === true;

/** 工作区内部会话的分桶视图：存在工作流会话时拆成「工作流 / 会话列表」两桶。 */
export interface WorkspaceSessionBuckets {
  hasWorkflowFolder: boolean;
  workflowSessions: ChatSession[];
  regularSessions: ChatSession[];
}

/** 将一个工作区下的会话按是否触发过工作流分成两桶，同时保持各自既有排序。 */
export const partitionWorkspaceSessions = (sessions: readonly ChatSession[]): WorkspaceSessionBuckets => {
  const workflowSessions: ChatSession[] = [];
  const regularSessions: ChatSession[] = [];
  for (const session of sessions) {
    if (isWorkflowSession(session)) workflowSessions.push(session);
    else regularSessions.push(session);
  }
  return {
    hasWorkflowFolder: workflowSessions.length > 0,
    workflowSessions,
    regularSessions,
  };
};

export interface SessionGroupingSources {
  sessions: Ref<ChatSession[]>;
  workspaces: Ref<WorkspaceVO[] | undefined>;
  filterQuery: Ref<string>;
  isSortAsc: Ref<boolean>;
  /**
   * 当前打开的会话。被默认过滤的会话类型（定时任务审计会话）在它是当前会话时必须露出来：
   * 否则用户从定时任务入口点进去，侧栏里找不到自己正在看的这条，既没有高亮行也没有退回入口。
   */
  activeSessionId?: Ref<string | null | undefined>;
}

/** 会话行是否有显式 workspaceId（非 null / 非 undefined / 非 activeId 空白）。 */
const hasBoundWorkspace = (session: ChatSession): boolean =>
  session.workspaceId !== undefined &&
  session.workspaceId !== null &&
  String(session.workspaceId).trim() !== '';

/**
 * 置顶会话：**留在自己的工作区分组里**，只是排到该组最前面。
 *
 * <p>历史实现把置顶聚成侧栏顶部的独立分区，并把它们从工作区分组里剔除。那条路有两个坑：
 * 归属感丢失（置顶后不知道它属于哪个项目），以及折叠工作区时置顶会话跟着被藏或被搬走。
 * 现在 pin 只影响组内次序，归属永远跟着 folder 走。</p>
 */
export const isPinnedSession = (session: ChatSession): boolean => session.isPinned === true;

/**
 * 置顶优先的稳定排序：置顶的排前面，组内其余保持后端给的顺序。
 *
 * <p>必须是稳定分区而不是 sort —— 后端顺序是「最近活跃」序，全量排序会凭空打乱
 * 未置顶会话之间的相对次序。</p>
 */
export const sortPinnedFirst = (sessions: readonly ChatSession[]): ChatSession[] => {
  const pinned: ChatSession[] = [];
  const rest: ChatSession[] = [];
  for (const session of sessions) {
    if (isPinnedSession(session)) {
      pinned.push(session);
    } else {
      rest.push(session);
    }
  }
  return [...pinned, ...rest];
};

/**
 * 草稿会话：点「新会话」建出、还没发过首条消息的暂存位。
 *
 * <p>它**不进侧栏任何分区**。每工作空间常驻一条「新会话」既占位又容易让人误点是条历史记录；
 * 后端列表接口已按 {@code draft_key} 过滤，这里再拦一次是为了「刚点新会话、列表还没刷新」
 * 的那段时间不至于闪出一条幽灵行。转正（首条消息受理）后 {@code isDraft} 被置 false 才进树。</p>
 */
export const isDraftSession = (session: ChatSession): boolean => session.isDraft === true;

/** 计算 workDir 相同的 workspace 数量；未设置 workDir 时为 0。 */
const countSameDir = (workDir: string | null | undefined, wsList: WorkspaceVO[]): number =>
  workDir ? wsList.filter(w => w.workDir && w.workDir.trim() === workDir.trim()).length : 0;

/**
 * 唯一性感知的归属谓词：projectGroups / unassignedSessions / isWorkspaceActive 共用。
 *
 * <p>规则与会话视图现状一致（见 Sidebar.vue 原实现）：</p>
 * <ul>
 *   <li>有 workspaceId → 精确 String 相等；</li>
 *   <li>无 workspaceId → workDir 相等<strong>且</strong>该 workDir 在 wsList 中唯一。</li>
 * </ul>
 */
export const sessionBelongsToWorkspace = (
  session: ChatSession,
  ws: WorkspaceVO,
  wsList: WorkspaceVO[]
): boolean => {
  if (hasBoundWorkspace(session)) {
    return String(session.workspaceId) === String(ws.id);
  }
  if (session.workDir && ws.workDir && session.workDir.trim() === ws.workDir.trim()) {
    return countSameDir(session.workDir, wsList) === 1;
  }
  return false;
};

export function useSessionGrouping(sources: SessionGroupingSources): {
  projectGroups: ComputedRef<ProjectGroup[]>;
  unassignedSessions: ComputedRef<ChatSession[]>;
  isWorkspaceActive: (
    ws: WorkspaceVO,
    activeWorkspaceId: string | number | null | undefined,
    activeSessionId: string | null
  ) => boolean;
} {
  const { sessions, workspaces, filterQuery, isSortAsc, activeSessionId } = sources;

  /**
   * 侧栏可见会话（去掉草稿与定时任务审计会话）。
   *
   * <p>定时任务每次触发都会生成独立审计会话（{@code source === 'SCHEDULED'}），
   * 生命周期由用户在定时任务入口自行审计和删除，不混入普通交互侧栏。
   * 正在打开的那一条例外 —— 见 {@link SessionGroupingSources.activeSessionId}。
   * 两个分区都以它为底，`isWorkspaceActive` 仍读原 `sessions` —— 它要按 activeId 反查到
   * 当前这条会话所属的工作空间，藏起来不代表「不存在」。</p>
   */
  const visibleSessions = computed<ChatSession[]>(
    () => sessions.value.filter(s => {
      // 草稿会话任何情况下都不进分区，包括正在打开的那条（既有行为，勿合并进下面的判据）。
      if (isDraftSession(s)) return false;
      // 正在打开的那一条即便来源本应隐藏也要显示，否则「当前看的会话不在列表里」无从理解。
      if (activeSessionId?.value != null && String(activeSessionId.value) === String(s.id)) return true;
      return isMainListSession(s);
    })
  );

  // 按照后端 workspace 的 ID（及兼容 workDir）收敛会话；组内置顶会话排最前（见 sortPinnedFirst）。
  const projectGroups = computed<ProjectGroup[]>(() => {
    const wsList = [...(workspaces.value || [])];
    if (isSortAsc.value) {
      wsList.sort((a, b) => (a.name || a.workDir || '').localeCompare(b.name || b.workDir || ''));
    }
    const groups: ProjectGroup[] = [];

    for (const ws of wsList) {
      if (filterQuery.value.trim()) {
        const q = filterQuery.value.toLowerCase();
        const matchName = (ws.name || '').toLowerCase().includes(q);
        const matchDir = (ws.workDir || '').toLowerCase().includes(q);
        if (!matchName && !matchDir) continue;
      }

      const matchedSessions = sortPinnedFirst(
        visibleSessions.value.filter(s => sessionBelongsToWorkspace(s, ws, wsList))
      );
      groups.push({ workspace: ws, sessions: matchedSessions });
    }

    return groups;
  });

  // 未绑定到已注册工作空间的会话（置顶的同样排在最前）
  const unassignedSessions = computed<ChatSession[]>(() => {
    const wsList = workspaces.value || [];
    const loose = visibleSessions.value.filter(s => {
      if (hasBoundWorkspace(s)) {
        return !wsList.some(ws => String(ws.id) === String(s.workspaceId));
      }
      if (s.workDir) {
        // workDir 唯一时视为已归属，不算游离
        if (countSameDir(s.workDir, wsList) === 1) return false;
      }
      return true;
    });
    return sortPinnedFirst(loose);
  });

  /**
   * 判定 workspace 是否处于激活态：优先比 activeWorkspaceId；
   * 否则由 activeSessionId 反查会话，再按归属谓词判断。
   * 显式传值而非闭包读 props，纯函数可逐条断言。
   */
  const isWorkspaceActive = (
    ws: WorkspaceVO,
    activeWorkspaceId: string | number | null | undefined,
    activeSessionId: string | null
  ): boolean => {
    if (activeWorkspaceId !== undefined && activeWorkspaceId !== null && String(activeWorkspaceId) === String(ws.id)) {
      return true;
    }
    if (activeSessionId) {
      const session = sessions.value.find(s => s.id === activeSessionId);
      if (session) {
        if (hasBoundWorkspace(session)) {
          return String(session.workspaceId) === String(ws.id);
        }
        if (session.workDir && ws.workDir && session.workDir === ws.workDir) {
          return countSameDir(session.workDir, wsList(workspaces.value)) === 1;
        }
      }
    }
    return false;
  };

  return { projectGroups, unassignedSessions, isWorkspaceActive };
}

/** isWorkspaceActive 反查会话后按原实现比较 workDir 时的 workspace 列表来源。 */
function wsList(workspaces: WorkspaceVO[] | undefined): WorkspaceVO[] {
  return workspaces || [];
}
