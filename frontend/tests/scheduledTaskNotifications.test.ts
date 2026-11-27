import test from 'node:test';
import assert from 'node:assert/strict';
import {effectScope} from 'vue';
import {
  DEFAULT_SCHEDULED_NOTICE_LIMIT,
  DEFAULT_SCHEDULED_NOTICE_TTL_MS,
  ScheduledTaskNoticeFeed,
  toScheduledTaskNoticeCard,
} from '../src/utils/scheduledTaskNotifications';
import type {ScheduledTaskNotificationEvent} from '../src/types/scheduledTask';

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

// 断言写死数值而不是引用被测常量：常量被改小成 1 时，"限长"这条用例要能红，
// 拿常量去比常量则永远自洽。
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
  assert.equal(feed.list().length, 3);
  assert.equal(feed.list()[0].id, '2:2:SUCCEEDED');

  feed.expire(2000 + DEFAULT_SCHEDULED_NOTICE_TTL_MS, DEFAULT_SCHEDULED_NOTICE_TTL_MS);
  assert.deepEqual(feed.list().map(c => c.id), ['3:3:SUCCEEDED', '4:4:SUCCEEDED']);

  feed.dismiss('3:3:SUCCEEDED');
  assert.deepEqual(feed.list().map(c => c.id), ['4:4:SUCCEEDED']);
});

// list() 必须交出副本：直接暴露内部数组时，调用方 push 会绕过 limit 与去重，
// 队列不变式就不再只由这个类负责。
test('ScheduledTaskNoticeFeed#list 返回副本，外部改动不影响队列', () => {
  const feed = new ScheduledTaskNoticeFeed(DEFAULT_SCHEDULED_NOTICE_LIMIT);
  const card = toScheduledTaskNoticeCard({
    eventId: '9:9:STARTED', taskId: '9', taskTitle: 'X', executionId: '9', phase: 'STARTED', summary: 's',
  }, 1)!;
  feed.push(card);

  const snapshot = feed.list();
  snapshot.push({...card, id: 'injected'});
  snapshot.length = 0;

  assert.deepEqual(feed.list().map(c => c.id), ['9:9:STARTED']);
});

function noticeEvent(overrides: Partial<ScheduledTaskNotificationEvent> = {}): ScheduledTaskNotificationEvent {
  return {
    eventId: '1:1:STARTED',
    taskId: '1',
    taskTitle: 'A',
    sessionId: null,
    executionId: '1',
    phase: 'STARTED',
    summary: 's',
    nextRunAt: null,
    timestamp: 1,
    ...overrides,
  } as ScheduledTaskNotificationEvent;
}

test('useScheduledTaskNotifications 去重、限长、按时过期并在作用域销毁时停表', async (t) => {
  const {createPinia, setActivePinia} = await import('pinia');
  setActivePinia(createPinia());
  const {useScheduledTaskNotifications} = await import('../src/composables/useScheduledTaskNotifications');

  // Date 一并 mock：过期判定用的是 Date.now()，只假 setTimeout 的话时钟没走，卡片永远不会过期。
  t.mock.timers.enable({apis: ['setTimeout', 'Date']});
  const scope = effectScope();
  const api = scope.run(() => useScheduledTaskNotifications())!;

  // 去重：同 eventId 第二次进来不再入队
  assert.equal(api.accept(noticeEvent()), true);
  assert.equal(api.accept(noticeEvent()), true);
  assert.equal(api.cards.value.length, 1);

  // 限长：超过 3 条淘汰最早的
  for (let i = 2; i <= 5; i++) {
    api.accept(noticeEvent({eventId: `${i}:${i}:SUCCEEDED`, executionId: String(i), phase: 'SUCCEEDED'}));
  }
  assert.equal(api.cards.value.length, 3);
  assert.deepEqual(api.cards.value.map(c => c.id), ['3:3:SUCCEEDED', '4:4:SUCCEEDED', '5:5:SUCCEEDED']);

  // 非法载荷不入队，accept 报 false（调用方据此判断这条事件没被采纳）
  assert.equal(api.accept(noticeEvent({phase: 'UNKNOWN' as any})), false);
  assert.equal(api.cards.value.length, 3);

  // TTL：推进到寿命边界后清空
  t.mock.timers.tick(DEFAULT_SCHEDULED_NOTICE_TTL_MS + 1);
  assert.equal(api.cards.value.length, 0);

  // 作用域销毁后不再有清理定时器在跑（onScopeDispose 必须停表）
  api.accept(noticeEvent({eventId: 'again:again:STARTED'}));
  assert.equal(api.cards.value.length, 1);
  scope.stop();
  t.mock.timers.tick(DEFAULT_SCHEDULED_NOTICE_TTL_MS + 1);
  assert.equal(api.cards.value.length, 1, '作用域销毁后旧卡片不应再被后台定时器清扫');
});
