import {describe, it} from 'node:test';
import assert from 'node:assert/strict';
import {computed, ref} from 'vue';
import {chatApi} from '../src/services/chat';
import type {ChatSession, SubSessionVO} from '../src/types/chat';
import {findChildSessionById} from '../src/utils/sessionVisibility';
import {useChildSessionTranscript, type ChildSessionTranscriptSource} from '../src/views/chat/useChildSessionTranscript';

function makeSession(overrides: Partial<ChatSession> = {}): ChatSession {
  return {
    id: 'root-1',
    rootSessionId: '0',
    title: 'Root',
    messages: [],
    subSessions: [],
    historyRevision: 'rev-1',
    ...overrides,
  };
}

function makeSub(id: string, source: 'USER' | 'WORKFLOW'): SubSessionVO {
  return {
    id,
    rootSessionId: 'root-1',
    name: source === 'WORKFLOW' ? `节点-${id}` : `成员-${id}`,
    source,
    runStatus: 'IDLE',
    isPinned: false,
    messages: [],
  };
}

/** 把根会话当作数据源：团队委派线就是这么接进来的（`useChatSubSession` 同构）。 */
function chatSource(sessionRef: {value: ChatSession}): ChildSessionTranscriptSource {
  return {
    ownerId: computed(() => sessionRef.value.id),
    revisionKey: computed(() => sessionRef.value.historyRevision),
    findSubSession: subId => findChildSessionById(sessionRef.value.subSessions, subId),
  };
}

function makeMessagesPage(turnId: string, text: string, hasMore = false, nextCursor: string | null = null) {
  return {
    ok: true as const,
    data: {
      hasMore,
      nextCursor,
      turns: {
        [turnId]: {
          id: turnId,
          status: 'COMPLETED',
          execution: null,
        },
      },
      turnViews: {
        [turnId]: {
          sessionId: 'sub',
          turnId,
          status: 'COMPLETED',
          viewVersion: 1,
          userMessage: text,
          blocks: [],
        },
      },
      promptCards: [],
    },
  };
}

describe('useChildSessionTranscript shared engine', () => {
  it('reuses cache within same historyRevision and reloads on historyRevision change or termination', async () => {
    const origFetchMessages = chatApi.fetchSessionMessages;
    let messageCalls = 0;

    chatApi.fetchSessionMessages = (async (subId: string | number) => {
      messageCalls += 1;
      return makeMessagesPage(`turn-${messageCalls}`, `内容-${subId}-${messageCalls}`) as never;
    }) as typeof chatApi.fetchSessionMessages;

    try {
      const sessionRef = ref<ChatSession>(makeSession({
        subSessions: [makeSub('sub-team', 'USER')],
      }));
      const activeId = ref<string | number | null>(null);
      const engine = useChildSessionTranscript({
        source: chatSource(sessionRef),
        viewingSubSessionId: activeId,
      });

      await engine.load('sub-team');
      assert.equal(messageCalls, 1);
      assert.equal(engine.messages.value.some(m => m.content === '内容-sub-team-1'), true);

      // 同 historyRevision 下再次 load 命中缓存，不重复请求
      await engine.load('sub-team');
      assert.equal(messageCalls, 1);

      // historyRevision 变化（例如重发分叉）后失效缓存，重新拉取
      sessionRef.value = { ...sessionRef.value, historyRevision: 'rev-2' };
      await engine.load('sub-team');
      assert.equal(messageCalls, 2);

      // 终态通知触发定点失效与刷新
      await engine.handleTerminated('sub-team');
      assert.equal(messageCalls, 3);
      assert.equal(engine.messages.value.some(m => m.content === '内容-sub-team-3'), true);
    } finally {
      chatApi.fetchSessionMessages = origFetchMessages;
    }
  });

  it('keeps team and workflow transcripts isolated when they bind different sources', async () => {
    const origFetchMessages = chatApi.fetchSessionMessages;
    const origFetchTree = chatApi.fetchSessionTree;
    let treeCalls = 0;

    chatApi.fetchSessionTree = (async () => {
      treeCalls += 1;
      return {
        ok: true as const,
        data: {
          subSessions: [makeSub('team-1', 'USER'), makeSub('wf-node-1', 'WORKFLOW')],
        },
      } as never;
    }) as typeof chatApi.fetchSessionTree;

    chatApi.fetchSessionMessages = (async (subId: string | number) =>
      makeMessagesPage(`turn-${subId}`, `轨迹-${subId}`) as never
    ) as typeof chatApi.fetchSessionMessages;

    try {
      const sessionRef = ref<ChatSession>(makeSession({
        subSessions: [makeSub('team-1', 'USER')],
      }));

      const teamViewingId = ref<string | number | null>('team-1');
      const workflowViewingId = ref<string | number | null>(null);

      const teamEngine = useChildSessionTranscript({
        source: chatSource(sessionRef),
        viewingSubSessionId: teamViewingId,
      });

      // 工作流线：数据源是运行流自己的容器，缺元数据时按需补齐（不碰聊天会话树来源）
      const runContainers = new Map<string, SubSessionVO>();
      let ensureCalls = 0;
      const workflowEngine = useChildSessionTranscript({
        source: {
          ownerId: computed(() => 'run-1'),
          revisionKey: computed(() => '1'),
          findSubSession: subId => runContainers.get(String(subId)) ?? null,
          ensureSubSession: async subId => {
            ensureCalls += 1;
            const tree = await chatApi.fetchSessionTree(subId);
            if (!tree.ok) return null;
            for (const sub of tree.data.subSessions ?? []) {
              runContainers.set(String(sub.id), sub);
            }
            return runContainers.get(String(subId)) ?? null;
          },
        },
        viewingSubSessionId: workflowViewingId,
      });

      await teamEngine.load('team-1');
      await workflowEngine.load('wf-node-1');

      assert.equal(ensureCalls, 1);
      assert.equal(teamViewingId.value, 'team-1');
      assert.equal(workflowViewingId.value, 'wf-node-1');
      assert.equal(teamEngine.messages.value.some(m => m.content === '轨迹-team-1'), true);
      assert.equal(workflowEngine.messages.value.some(m => m.content === '轨迹-wf-node-1'), true);

      // 重置工作流侧轨迹，不影响团队侧当前选中的子会话
      workflowEngine.reset();
      assert.equal(workflowViewingId.value, null);
      assert.equal(teamViewingId.value, 'team-1');
      assert.equal(teamEngine.messages.value.some(m => m.content === '轨迹-team-1'), true);
      assert.equal(treeCalls, 1);
    } finally {
      chatApi.fetchSessionMessages = origFetchMessages;
      chatApi.fetchSessionTree = origFetchTree;
    }
  });
});
