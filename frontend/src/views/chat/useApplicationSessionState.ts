import {onScopeDispose, type Ref, watch} from 'vue';
import {useApplicationSessionStore} from '../../stores/applicationSessionStore';
import {SessionAPI} from '../../services/session';
import {isOk} from '../../utils/api';
import type {ChatSession, SessionVO, SubSessionVO} from '../../types/chat';
import {parseTimestampOr} from '../../utils/time';
import {isMainListSession} from '../../utils/sessionVisibility';

export function applySessionState(session: ChatSession | SubSessionVO, state: SessionVO): void {
  if (session.version !== undefined && BigInt(session.version) > BigInt(state.version)) return;

  session.version = state.version;
  session.isRead = state.isRead;
  session.isPinned = state.isPinned;

  session.renderStatus = state.renderStatus;
  session.runStatus = state.runStatus;
  session.lastOutcome = state.lastOutcome;
  if ('source' in session && state.source !== undefined) session.source = state.source;
  if ('scheduledTaskId' in session && state.scheduledTaskId !== undefined) {
    session.scheduledTaskId = state.scheduledTaskId;
  }
}

export interface ApplicationSessionStateOptions {
  /**
   * 会话列表快照是否已落地（请求结束即可，成败都算）。
   *
   * <p>状态流只表达「会话元数据的最新值」，不是列表来源；它给列表补行只在一种前提下成立：
   * 该会话确实不在列表里（例如别处新建的会话）。列表还没拿到时「找不到」只代表「不知道」，
   * 此时补行会先渲染出一批会话、而分区所需的另一份输入（工作区列表）还没到，
   * 结果就是会话整批闪进「历史对话」再搬走。故未落地前只缓存状态，不建行。</p>
   */
  listSettled?: Readonly<Ref<boolean>>;
}

/** 列表重载后也要重放已接收的新版本，避免旧详情覆盖实时已读值。 */
export function useApplicationSessionState(
  sessions: Ref<ChatSession[]>,
  activeId: Ref<string | null>,
  visibleSubId?: Readonly<Ref<string | number | null>>,
  options: ApplicationSessionStateOptions = {}
) {
  const application = useApplicationSessionStore();
  const { listSettled } = options;
  /** 没有传入落地信号时保持既有行为（调用方不在乎分区时序）。 */
  const canSynthesizeRows = (): boolean => listSettled === undefined || listSettled.value;
  const pendingReads = new Set<string>();
  const pageDocument = globalThis.document;
  let disposed = false;

  watch(() => [
    Array.from(application.states.values()),
    sessions.value.map(session => [session.id, session.version, session.isRead,
      session.subSessions?.map(sub => [sub.id, sub.version, sub.isRead])]),
    canSynthesizeRows(),
  ] as const, () => {
    for (const state of application.states.values()) {
      const id = String(state.id);
      const session = sessions.value.find(item => item.id === id);
      if (session) {
        applySessionState(session, state);
      } else if (String(state.rootSessionId) === '0' && isMainListSession(state)) {
        // 列表未落地前「找不到」不等于「不存在」，只缓存状态、不建行（见 listSettled 注释）。
        if (!canSynthesizeRows()) continue;
        sessions.value.push({
          id,
          title: state.name || '',
          workspaceId: state.workspaceId,
          cwd: state.cwd ?? null,
          projectDir: state.projectDir ?? null,
          workDir: state.workDir ?? state.cwd ?? undefined,
          teamId: state.teamId,
          source: state.source,
          scheduledTaskId: state.scheduledTaskId ?? null,
          createdAt: parseTimestampOr(state.createTime, 0),
          lastActivityAt: parseTimestampOr(state.lastActivityTime, 0),
          modelId: '',
          activeTools: [],
          messages: [],
          version: state.version,
          isRead: state.isRead,
          isPinned: state.isPinned,
          renderStatus: state.renderStatus,
          runStatus: state.runStatus,
          lastOutcome: state.lastOutcome,
        });
      }
    }
    // 先登记根会话，再挂载权威子会话，快照的返回顺序不影响归属。
    for (const state of application.states.values()) {
      if (String(state.rootSessionId) === '0') continue;
      const owner = sessions.value.find(item => item.id === String(state.rootSessionId));
      if (!owner) continue;
      const sub = owner.subSessions?.find(item => String(item.id) === String(state.id));
      if (sub) {
        applySessionState(sub, state);
      } else {
        (owner.subSessions ??= []).push({...state});
      }
    }
    // 聚合正在运行的侧栏会话（source=SIDE）：按 sideSourceSessionId 标记到来源会话（根或子），
    // 不把侧栏本身混入主列表。
    const runningSideSources = new Set<string>();
    for (const state of application.states.values()) {
      if (state.source !== 'SIDE' || state.sideSourceSessionId == null) continue;
      if (state.renderStatus === 'RUNNING' || state.runStatus === 'RUNNING') {
        runningSideSources.add(String(state.sideSourceSessionId));
      }
    }
    for (const session of sessions.value) {
      session.hasRunningSideChat = runningSideSources.has(String(session.id));
      if (!session.subSessions?.length) continue;
      for (const sub of session.subSessions) {
        sub.hasRunningSideChat = runningSideSources.has(String(sub.id));
      }
    }
  }, { immediate: true, deep: true });

  async function readSession(session: ChatSession | SubSessionVO | undefined): Promise<void> {
    if (!session || session.isRead !== false || !pageDocument || pageDocument.visibilityState === 'hidden') return;
    if (session.version === undefined) return;

    const key = `${session.id}:${session.version}`;
    if (pendingReads.has(key)) return;
    pendingReads.add(key);

    try {
      const result = await SessionAPI.read(String(session.id), session.version);
      if (disposed) return;
      if (!isOk(result.code) || !result.data) throw new Error(result.errMsg || '标记会话已读失败');

      application.accept(result.data);
    } catch (error) {
      console.warn('标记会话已读失败:', error);
    } finally {
      pendingReads.delete(key);
    }
  }

  const findVisibleSessions = () => {
    const root = sessions.value.find(item => item.id === activeId.value);
    const sub = visibleSubId?.value == null ? undefined
      : root?.subSessions?.find(item => String(item.id) === String(visibleSubId.value));
    return [root, sub];
  };
  const readVisibleSessions = () => { findVisibleSessions().forEach(session => void readSession(session)); };

  // 可见会话收到新版本也要确认，收起的分支和面板不能代替用户阅读。
  watch(() => findVisibleSessions().map(session => [session?.id, session?.version, session?.isRead]),
    readVisibleSessions, { immediate: true, flush: 'post' });

  const onVisible = readVisibleSessions;
  pageDocument?.addEventListener('visibilitychange', onVisible);
  onScopeDispose(() => {
    disposed = true;
    pageDocument?.removeEventListener('visibilitychange', onVisible);
  });
}
