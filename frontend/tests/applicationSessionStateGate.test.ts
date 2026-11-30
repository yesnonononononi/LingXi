/**
 * 侧栏会话行的两个来源必须分先后：列表快照（`fetchSessions`）与状态流合成（`useApplicationSessionState`）。
 *
 * <p>回归的缺陷：应用级状态流（`/application/sessions` 全量同步）在列表快照之前就把 26 条会话
 * push 进 `localSessions`，而分区所需的另一份输入（工作区列表）还没到 ⇒ 这批会话整批被判成游离，
 * 闪进「历史对话」，等列表/工作区到齐后再搬回各自 folder。实测时序（dev server）：
 * `/application/sessions` 160→203ms，`/session/list` 482→531ms。</p>
 *
 * <p>判据：列表未落地时「找不到」不等于「不存在」，状态流只能缓存状态，不能建行。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {effectScope, nextTick, ref} from 'vue';
import {createPinia, setActivePinia} from 'pinia';
import type {ChatSession, SessionVO} from '../src/types/chat';
import {useApplicationSessionStore} from '../src/stores/applicationSessionStore';
import {useApplicationSessionState} from '../src/views/chat/useApplicationSessionState';

const SESSION_STATE: SessionVO = {
  id: '101',
  name: '归属工作区的会话',
  workspaceId: '7',
  rootSessionId: '0',
  version: '1',
  isRead: true,
  isPinned: false,
  renderStatus: 'COMPLETED',
  runStatus: 'IDLE',
  lastOutcome: 'COMPLETED',
  source: 'USER',
};

test('列表未落地前，状态流只缓存状态、不补会话行', async () => {
  setActivePinia(createPinia());
  const application = useApplicationSessionStore();
  application.accept(SESSION_STATE);

  const sessions = ref<ChatSession[]>([]);
  const listSettled = ref(false);
  const scope = effectScope();
  try {
    scope.run(() => useApplicationSessionState(sessions, ref<string | null>(null), undefined, {listSettled}));
    await nextTick();
    assert.deepEqual(sessions.value.map(s => s.id), [], '列表没到齐前不许凭状态流建行');

    // 列表落地后（含确实为空的情况）同一个状态才可以补行：此时「找不到」才是权威结论。
    listSettled.value = true;
    await nextTick();
    assert.deepEqual(sessions.value.map(s => s.id), ['101']);
    assert.equal(String(sessions.value[0].workspaceId), '7', '补出来的行必须带 workspaceId，否则分区必然判成游离');
  } finally {
    scope.stop();
  }
});

test('未传落地信号时保持既有行为：状态流照旧补行', async () => {
  setActivePinia(createPinia());
  const application = useApplicationSessionStore();
  application.accept(SESSION_STATE);

  const sessions = ref<ChatSession[]>([]);
  const scope = effectScope();
  try {
    scope.run(() => useApplicationSessionState(sessions, ref<string | null>(null)));
    await nextTick();
    assert.deepEqual(sessions.value.map(s => s.id), ['101']);
  } finally {
    scope.stop();
  }
});
