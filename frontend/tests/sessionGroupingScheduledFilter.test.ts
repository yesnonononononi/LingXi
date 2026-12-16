/**
 * 侧栏分组过滤：定时任务的审计会话不进侧栏。
 *
 * 放在独立文件而不是塞进通知测试：这条约束属于「侧栏展示什么」，
 * 与通知队列的去重/过期毫无关系，混在一起会让人误以为改通知就得跑侧栏。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {ref} from 'vue';
import {useSessionGrouping} from '../src/composables/sidebar/useSessionGrouping';
import type {ChatSession} from '../src/types/chat';

test('useSessionGrouping 过滤掉定时任务审计会话', () => {
  const sessions = ref<ChatSession[]>([
    {
      id: '1',
      title: '普通对话',
      createdAt: 1,
      lastActivityAt: 1,
      modelId: '',
      activeTools: [],
      messages: [],
      source: 'USER',
    },
    {
      id: '2',
      title: '[定时] 巡检',
      createdAt: 2,
      lastActivityAt: 2,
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

test('正在打开的审计会话必须留在侧栏，否则用户点进去就找不到自己看的那条', () => {
  const sessions = ref<ChatSession[]>([
    {
      id: '1', title: '普通对话', createdAt: 1, lastActivityAt: 1, modelId: '', activeTools: [], messages: [],
      source: 'USER',
    },
    {
      id: '2', title: '[定时] 巡检', createdAt: 2, lastActivityAt: 2, modelId: '', activeTools: [], messages: [],
      source: 'SCHEDULED', scheduledTaskId: '99',
    },
  ]);

  const {unassignedSessions} = useSessionGrouping({
    sessions,
    workspaces: ref([]),
    filterQuery: ref(''),
    isSortAsc: ref(false),
    activeSessionId: ref<string | null>('2'),
  });

  assert.deepEqual(unassignedSessions.value.map(s => s.id), ['1', '2']);
});

test('侧栏聊天会话不进主列表：它只能从来源会话的入口找回', () => {
  const sessions = ref<ChatSession[]>([
    {
      id: '1', title: '主会话', createdAt: 1, lastActivityAt: 1, modelId: '', activeTools: [], messages: [],
      source: 'USER',
    },
    {
      id: '2', title: '主会话 · 旁路', createdAt: 2, lastActivityAt: 2, modelId: '', activeTools: [], messages: [],
      source: 'SIDE',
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
