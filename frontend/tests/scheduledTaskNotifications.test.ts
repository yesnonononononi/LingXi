import test from 'node:test';
import assert from 'node:assert/strict';
import {ref} from 'vue';
import {
  DEFAULT_SCHEDULED_NOTICE_LIMIT,
  DEFAULT_SCHEDULED_NOTICE_TTL_MS,
  ScheduledTaskNoticeFeed,
  toScheduledTaskNoticeCard,
} from '../src/utils/scheduledTaskNotifications';
import {useSessionGrouping} from '../src/composables/sidebar/useSessionGrouping';
import type {ChatSession} from '../src/types/chat';

test('toScheduledTaskNoticeCard 解析有效事件并拒绝非法载荷', () => {
  const card = toScheduledTaskNoticeCard({
    eventId: '100:200:SUCCEEDED',
    taskId: '100',
    taskTitle: '每日巡检',
    sessionId: '300',
    executionId: '200',
    phase: 'SUCCEEDED',
    summary: '执行成功（累计成功 1 次）',
    timestamp: 123456,
  }, 999);

  assert.ok(card);
  assert.equal(card.id, '100:200:SUCCEEDED');
  assert.equal(card.taskId, '100');
  assert.equal(card.sessionId, '300');
  assert.equal(card.phase, 'SUCCEEDED');
  assert.equal(card.createdAt, 999);

  assert.equal(toScheduledTaskNoticeCard(null), null);
  assert.equal(toScheduledTaskNoticeCard({taskId: '100', phase: 'UNKNOWN' as any}), null);
});

test('ScheduledTaskNoticeFeed 按 eventId 去重、限长淘汰与 TTL 过期', () => {
  const feed = new ScheduledTaskNoticeFeed(DEFAULT_SCHEDULED_NOTICE_LIMIT);
  const base = toScheduledTaskNoticeCard({
    eventId: '1:1:STARTED',
    taskId: '1',
    taskTitle: 'A',
    executionId: '1',
    phase: 'STARTED',
    summary: 's',
    timestamp: 100,
  }, 100)!;

  assert.equal(feed.push(base), true);
  assert.equal(feed.push({...base}), false);

  for (let i = 2; i <= 4; i++) {
    feed.push(toScheduledTaskNoticeCard({
      eventId: `${i}:${i}:SUCCEEDED`,
      taskId: String(i),
      taskTitle: `T${i}`,
      executionId: String(i),
      phase: 'SUCCEEDED',
      summary: 'ok',
      timestamp: i * 1000,
    }, i * 1000)!);
  }
  assert.equal(feed.list().length, DEFAULT_SCHEDULED_NOTICE_LIMIT);
  assert.equal(feed.list()[0].id, '2:2:SUCCEEDED');

  feed.expire(2000 + DEFAULT_SCHEDULED_NOTICE_TTL_MS, DEFAULT_SCHEDULED_NOTICE_TTL_MS);
  assert.deepEqual(feed.list().map(c => c.id), ['3:3:SUCCEEDED', '4:4:SUCCEEDED']);

  feed.dismiss('3:3:SUCCEEDED');
  assert.deepEqual(feed.list().map(c => c.id), ['4:4:SUCCEEDED']);
});

test('useSessionGrouping 过滤掉定时任务审计会话', () => {
  const sessions = ref<ChatSession[]>([
    {
      id: '1',
      title: '普通对话',
      createdAt: 1,
      updatedAt: 1,
      modelId: '',
      activeTools: [],
      messages: [],
      source: 'USER',
    },
    {
      id: '2',
      title: '[定时] 巡检',
      createdAt: 2,
      updatedAt: 2,
      modelId: '',
      activeTools: [],
      messages: [],
      source: 'SCHEDULED',
      scheduledTaskId: '99',
    },
  ]);

  const {unassignedSessions} = useSessionGrouping({
    sessions,
    workspaces: ref([]),
    filterQuery: ref(''),
    isSortAsc: ref(false),
  });

  assert.deepEqual(unassignedSessions.value.map(s => s.id), ['1']);
});
