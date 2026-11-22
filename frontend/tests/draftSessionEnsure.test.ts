import test from 'node:test';
import assert from 'node:assert/strict';
import {createRequire} from 'node:module';
import {ref} from 'vue';
import type {Ref} from 'vue';
import type {ChatSession} from '../src/types/chat';

/**
 * `useDraftSession#ensureDraftSession` 的契约：失败不切页、成功切页、连点只发一次请求。
 *
 * <p>这三条是「前端不做假会话」这条硬约束的落地点：任何一条松掉，用户要么被切到一个
 * 不存在的会话上，要么侧栏里多出一堆重复的空会话。</p>
 *
 * <p>被测模块的 `SessionAPI` 与错误文案都换成桩：单测不该真的发请求，也不该被 i18n 文案绑架。</p>
 */

const requireCjs = createRequire(import.meta.url);

interface ModuleStub {
  test: RegExp;
  exports: Record<string, unknown>;
}

interface Harness {
  loadFromSrc: (relative: string, options?: {moduleStubs?: ModuleStub[]}) => Record<string, unknown>;
}

const harness = requireCjs('./support/chatProcessHarness.cjs') as Harness;

interface CreateBody {
  name?: string;
  workspaceId?: unknown;
  teamId?: unknown;
}

interface DraftSessionResult {
  ok: boolean;
  sessionId: string;
  message: string;
}

interface DraftSessionOptions {
  localSessions: Ref<ChatSession[]>;
  localActiveId: Ref<string | null>;
  localActiveWorkspaceId: Ref<string | number | null>;
  localSelectedTeamId: Ref<string | number | null>;
}

interface DraftSessionApi {
  creating: Ref<boolean>;
  ensureDraftSession: (workspaceId?: string | number | null, activate?: boolean) => Promise<DraftSessionResult>;
}

/** 装配被测模块：可编程的 create 桩 + 固定错误文案（文案值本身不是本用例的关注点）。 */
function loadUseDraftSession(create: (body: CreateBody) => Promise<unknown>): (options: DraftSessionOptions) => DraftSessionApi {
  const module = harness.loadFromSrc('composables/useDraftSession.ts', {
    moduleStubs: [
      {test: /services[\\/]session$/, exports: {SessionAPI: {create}}},
      {
        test: /services[\\/]interceptor$/,
        exports: {resolveUserFacingMessage: (_result: unknown, fallback: string) => fallback},
      },
    ],
  });
  return module.useDraftSession as (options: DraftSessionOptions) => DraftSessionApi;
}

/** 三个用例共用的夹具：空会话表 + 可指定的当前会话 / 工作空间 / 团队。 */
function fixture() {
  return {
    localSessions: ref<ChatSession[]>([]),
    localActiveId: ref<string | null>(null),
    localActiveWorkspaceId: ref<string | number | null>(null),
    localSelectedTeamId: ref<string | number | null>(null),
  };
}

test('ensureDraftSession：后端失败时留在原地并回传可展示的 message', async () => {
  let calls = 0;
  const useDraftSession = loadUseDraftSession(async () => {
    calls += 1;
    return {code: 500, errMsg: '系统繁忙'};
  });
  const options = fixture();
  options.localActiveId.value = '7';
  const {ensureDraftSession} = useDraftSession(options);

  const result = await ensureDraftSession();

  assert.equal(calls, 1, '应当真的请求了一次');
  assert.equal(result.ok, false, '后端没给 SessionVO 就不能算成功');
  assert.equal(result.sessionId, '', '失败时不该编造会话 id');
  assert.ok(result.message.length > 0, '失败必须回一句可展示的 message');
  assert.equal(options.localActiveId.value, '7', '失败**不得**切换当前会话（前端不做降级假实体）');
  assert.equal(options.localSessions.value.length, 0, '失败不得往侧栏塞本地会话实体');
});

test('ensureDraftSession：请求抛异常（断网）时同样不切页', async () => {
  const useDraftSession = loadUseDraftSession(async () => {
    throw new Error('network down');
  });
  const options = fixture();
  options.localActiveId.value = '9';
  const {ensureDraftSession} = useDraftSession(options);

  const result = await ensureDraftSession();

  assert.equal(result.ok, false, '异常必须被收敛成可展示的失败，而不是冒泡');
  assert.equal(options.localActiveId.value, '9', '异常时也不得切换当前会话');
  assert.equal(options.localSessions.value.length, 0);
});

test('ensureDraftSession：成功时切到服务端返回的权威 id', async () => {
  const bodies: CreateBody[] = [];
  const useDraftSession = loadUseDraftSession(async body => {
    bodies.push(body);
    return {code: 1, data: {id: 42, name: '', createTime: '2026-01-01T00:00:00Z', workspaceId: 3}};
  });
  const options = fixture();
  options.localActiveWorkspaceId.value = 3;
  const {ensureDraftSession} = useDraftSession(options);

  const result = await ensureDraftSession();

  assert.equal(result.ok, true, '拿到 SessionVO 就是成功');
  assert.equal(result.sessionId, '42', 'id 必须来自服务端返回（雪花 id 不允许前端造）');
  assert.equal(options.localActiveId.value, '42', '成功后才切页');
  assert.equal(options.localSessions.value.length, 1, '同一个 id 只保留一行');
  assert.equal(options.localSessions.value[0].id, '42');
  assert.equal(bodies.length, 1);

  // 同一个会话再取一次（后端幂等返回同一条）：库里不能长出重复行。
  const again = await ensureDraftSession();
  assert.equal(again.sessionId, '42');
  assert.equal(options.localSessions.value.length, 1, '幂等返回同一条时只能保留一行');
});

test('ensureDraftSession：连点两次只发一次请求，两个调用方拿到同一结果', async () => {
  let calls = 0;
  let release: (value: unknown) => void = () => {};
  const gate = new Promise(resolve => {
    release = resolve;
  });
  const useDraftSession = loadUseDraftSession(async () => {
    calls += 1;
    return gate;
  });
  const options = fixture();
  const {ensureDraftSession} = useDraftSession(options);

  const first = ensureDraftSession();
  const second = ensureDraftSession();
  assert.equal(calls, 1, '在途请求必须复用，连点不得发第二次请求');

  release({code: 1, data: {id: 88, name: '新会话', createTime: '2026-01-01T00:00:00Z'}});
  const [firstResult, secondResult] = await Promise.all([first, second]);

  assert.equal(calls, 1, '回包之后也不该补发请求');
  assert.deepEqual(firstResult, secondResult, '两个调用方必须拿到同一个结果');
  assert.equal(firstResult.sessionId, '88');
  assert.equal(options.localActiveId.value, '88');
});
