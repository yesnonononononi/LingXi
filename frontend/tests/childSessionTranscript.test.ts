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

function makeSub(id: string): SubSessionVO {
  return {
    id,
    rootSessionId: 'root-1',
    name: `成员-${id}`,
    source: 'USER',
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
        subSessions: [makeSub('sub-team')],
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
});
