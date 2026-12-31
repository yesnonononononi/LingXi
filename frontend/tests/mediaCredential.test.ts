/**
 * `utils/apiToken.ts` 的媒体地址单测。
 *
 * <p>守的是一条契约：<b>媒体地址只有一个出口</b>，凭证由它附加、随凭证换新而重算。
 * 这类判据一旦散回各组件手写，漏一处就是一片裂图，因此这里把边界值钉死。</p>
 *
 * <p>凭证缓存在模块里，所以每个用例结束都要 {@code resetApiToken}，
 * 否则前一个用例的凭证会串到下一个。</p>
 */

import assert from 'node:assert/strict';
import {test} from 'node:test';
import {loadApiToken, mediaUrl, peekAuthFailure, refreshApiToken, resetApiToken} from '../src/utils/apiToken';

/** 造一个桌面端桥接：`authToken` 每次返回当前值，模拟主进程按需读盘。 */
function stubBridge(initial: string): {set: (next: string) => void} {
  let current = initial;
  (globalThis as unknown as {window: unknown}).window = {
    desktopAPI: {authToken: async () => ({token: current, failure: null})},
  };
  return {set: (next: string) => { current = next; }};
}

test('MT-1 非本后端地址原样返回：内联图、blob 预览、外部图床都不加参数也不拼基址', () => {
  stubBridge('t1');
  resetApiToken();
  for (const raw of [
    'data:image/png;base64,YQ==',
    'blob:http://localhost:5173/8b1c',
    'https://cdn.example.com/a.png',
    '',
  ]) {
    assert.equal(mediaUrl(raw), raw);
  }
});

test('MT-2 取到凭证后，相对路径拼基址并附加 access_token', async () => {
  stubBridge('tok');
  resetApiToken();
  await loadApiToken();

  const url = mediaUrl('/a/images/42/abc.png');
  assert.ok(url.startsWith('http://localhost:8088/a/images/42/abc.png'), url);
  assert.match(url, /[?&]access_token=tok$/);
});

test('MT-3 已有 access_token 的地址只替换不放第二个，其余查询参数保留', async () => {
  stubBridge('fresh');
  resetApiToken();
  await loadApiToken();

  const url = mediaUrl('http://localhost:8088/a/images/1/a.png?access_token=stale&size=2');
  assert.equal((url.match(/access_token=/g) ?? []).length, 1, url);
  assert.match(url, /access_token=fresh/);
  assert.match(url, /size=2/, '其余查询参数必须保留');
});

test('MT-4 握手失败原因被保留：后端身份变化不会被吞成笼统 401', async () => {
  (globalThis as unknown as {window: unknown}).window = {
    desktopAPI: {
      authToken: async () => ({token: null, failure: null}),
      renewRemoteToken: async () => ({token: null, failure: {code: 'IDENTITY_CHANGED', message: '后端身份已变化'}}),
    },
  };
  resetApiToken();
  assert.equal(await refreshApiToken(), false);
  assert.equal(peekAuthFailure()?.code, 'IDENTITY_CHANGED');
  resetApiToken();
  assert.equal(peekAuthFailure(), null);
});

test('MT-5 同一波 401 只换一次凭证：并发刷新合并成一轮握手', async () => {
  let renewCalls = 0;
  let release!: (value: {token: string | null; failure: null}) => void;
  const pendingRenew = new Promise<{token: string | null; failure: null}>(resolve => {
    release = resolve;
  });
  (globalThis as unknown as {window: unknown}).window = {
    desktopAPI: {
      authToken: async () => ({token: null, failure: null}),
      renewRemoteToken: () => {
        renewCalls += 1;
        return pendingRenew;
      },
    },
  };
  resetApiToken();

  const first = refreshApiToken();
  const second = refreshApiToken();
  release({token: 'fresh', failure: null});

  assert.deepEqual(await Promise.all([first, second]), [true, true]);
  assert.equal(renewCalls, 1, '并发的 401 不得各发一轮握手（后端单设备只放 3 个挑战）');
});
