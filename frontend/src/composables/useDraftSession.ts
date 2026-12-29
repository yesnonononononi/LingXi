import type {Ref} from 'vue';
import {ref} from 'vue';
import type {ChatSession, SessionVO, WorkspaceVO} from '../types/chat';
import {SessionAPI} from '../services/session';
import {isOk} from '../utils/api';
import {parseTimestampOr} from '../utils/time';
import {t} from '../i18n';
import {resolveUserFacingMessage} from '../services/interceptor';

export interface DraftSessionOptions {
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  localActiveWorkspaceId: Ref<string | number | null>;
  localWorkspaces: Ref<WorkspaceVO[]>;
}

/** 建草稿会话时的目录覆写（工作树会话需把物理 cwd 与逻辑归属 projectDir 分开传递）。 */
export interface EnsureDraftOverrides {
  cwd?: string | null;
  projectDir?: string | null;
}

/** 建/取草稿会话的结果：`ok=false` 时 `message` 可直接展示给用户。 */
export interface DraftSessionResult {
  ok: boolean;
  sessionId: string;
  message: string;
}

/**
 * 草稿会话的唯一建法：{@code POST /session/create}（后端 ensureDraft，按 draft_key 幂等）。
 *
 * <p>为什么必须幂等：同一个工作目录只该有一条草稿会话。前端在「新建会话 / 切换工作空间 /
 * 首次发送」三处都要拿到它，任何一处各自 new 一个都会造出空会话行。</p>
 *
 * <p>前端**不做**临时 id、不做本地替代实体：拿到 SessionVO 才切过去，失败就留在原地。</p>
 */
export function useDraftSession(options: DraftSessionOptions) {
  const {localSessions, localActiveId, localActiveWorkspaceId, localWorkspaces} = options;

  const creating = ref(false);
  /** 请求在途期间复用同一个 Promise：双击/连点只发一次请求。 */
  let inflight: Promise<DraftSessionResult> | null = null;

  /** SessionVO → 会话实体：正文等后续由详情接口补齐，这里只落元数据。 */
  const toChatSession = (vo: SessionVO): ChatSession => ({
    id: String(vo.id),
    title: vo.name?.trim() || t('session.newConversation'),
    createdAt: parseTimestampOr(vo.createTime, Date.now()),
    lastActivityAt: parseTimestampOr(vo.lastActivityTime ?? vo.createTime, Date.now()),
    modelId: vo.agentId ?? '',
    activeTools: [],
    messages: [],
    workspaceId: vo.workspaceId,
    cwd: vo.cwd ?? null,
    projectDir: vo.projectDir ?? null,
    workDir: vo.workDir ?? vo.cwd ?? undefined,
    teamId: vo.teamId ?? null,
    executorAgentId: vo.executorAgentId ?? null,
    executorAgentName: vo.executorAgentName ?? null,
    externalPeerKey: vo.externalPeerKey ?? null,
    agentId: vo.agentId,
    rootSessionId: vo.rootSessionId,
    runStatus: vo.runStatus,
    lastOutcome: vo.lastOutcome,
    isRead: vo.isRead,
    isPinned: vo.isPinned,
    isDraft: vo.isDraft === true,
    renderStatus: vo.renderStatus,
    version: vo.version,
  });

  /** 同一 id 只保留一行：后端幂等返回同一条草稿时不能长出重复行。 */
  const upsertSession = (session: ChatSession): void => {
    const index = localSessions.value.findIndex(item => item.id === session.id);
    if (index === -1) {
      localSessions.value.unshift(session);
      return;
    }
    localSessions.value[index] = {...localSessions.value[index], ...session};
  };

  /** 将桌面端工作空间书签 id 解析为归一化工作目录（cwd）。 */
  const resolveWorkspaceCwd = (workspaceId: string | number | null | undefined): string | null => {
    if (workspaceId === null || workspaceId === undefined || workspaceId === '') {
      return null;
    }
    const matched = localWorkspaces.value.find(w => String(w.id) === String(workspaceId));
    return matched?.hostDir?.trim() || null;
  };

  /**
   * 确保目标工作空间有草稿会话并拿到它的权威 id。
   *
   * @param workspaceId 指定工作空间；缺省用当前选中的工作空间
   * @param activate    是否切到它（用户主动新建/切换时为 true）
   * @param overrides   显式目录覆写（如工作树路径作为 cwd、原项目路径作为 projectDir）
   */
  const ensureDraftSession = (
    workspaceId?: string | number | null,
    activate = true,
    overrides?: EnsureDraftOverrides,
  ): Promise<DraftSessionResult> => {
    if (inflight) {
      return inflight;
    }
    const targetWorkspaceId = workspaceId === undefined ? localActiveWorkspaceId.value : workspaceId;
    const workspaceCwd = resolveWorkspaceCwd(targetWorkspaceId);
    const cwd = overrides?.cwd !== undefined ? overrides.cwd : workspaceCwd;
    const projectDir = overrides?.projectDir !== undefined ? overrides.projectDir : workspaceCwd;
    const task = (async (): Promise<DraftSessionResult> => {
      creating.value = true;
      try {
        const result = await SessionAPI.create({
          name: '',
          cwd,
          projectDir,
        });
        const vo = result.data;
        if (!isOk(result.code) || !vo || vo.id === undefined || vo.id === null) {
          return {ok: false, sessionId: '', message: resolveUserFacingMessage(result, t('chat.view.createSessionFailed'))};
        }
        const session = toChatSession(vo);
        upsertSession(session);
        if (activate) {
          localActiveId.value = session.id;
        }
        return {ok: true, sessionId: session.id, message: ''};
      } catch (error) {
        console.error('创建草稿会话失败:', error);
        return {ok: false, sessionId: '', message: resolveUserFacingMessage(error, t('chat.view.createSessionFailed'))};
      } finally {
        creating.value = false;
      }
    })();
    inflight = task;
    void task.finally(() => {
      if (inflight === task) inflight = null;
    });
    return task;
  };

  return {creating, ensureDraftSession};
}
