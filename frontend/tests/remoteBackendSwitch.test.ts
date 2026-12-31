/**
 * 后端切换的认领顺序单测。
 *
 * <p>守的契约：切后端时先让主进程认领地址（把 {@code backends.json} 里该后端记录的 baseUrl 刷成新隧道端口），
 * 再翻渲染层 localStorage 并重载。顺序反了，重载首帧读到的已知后端列表还是旧端口 —— 顶栏匹配落空会
 * 展示成「本机桌面端」，点回自己正在用的那台 SSH 后端还会再开一条隧道。</p>
 */

import assert from 'node:assert/strict';
import {test} from 'node:test';
import type {RemoteBackendEntry} from '../src/utils/platform';
import {findCurrentBackend, switchRemoteBackend, switchToBackendEntry} from '../src/utils/remoteBackend';
import {peekActiveBackendInstanceId, refreshActiveBackendInstanceId} from '../src/utils/activeBackend';

interface Trace {
  readonly events: string[];
}

interface DesktopBridgeOptions {
  /** 切换前已存的后端地址，即当前正在使用的那台。 */
  apiBaseUrl?: string;
  /** 本机后端凭证：关旧隧道要直连本机后端。 */
  authToken?: string;
}

/** 装一个最小桌面端桥：按调用顺序记录认领、地址落盘与重载。 */
function stubDesktop(
  claim: (baseUrl: string) => Promise<RemoteBackendEntry | null>,
  options: DesktopBridgeOptions = {},
): Trace {
  const events: string[] = [];
  const storage = new Map<string, string>();
  if (options.apiBaseUrl) {
    storage.set('lingxi_api_base_url', options.apiBaseUrl);
  }
  (globalThis as unknown as {localStorage: unknown}).localStorage = {
    getItem: (key: string) => storage.get(key) ?? null,
    setItem: (key: string, value: string) => {
      storage.set(key, value);
      events.push(`storage:${value}`);
    },
    removeItem: (key: string) => {
      storage.delete(key);
    },
  };
  (globalThis as unknown as {window: unknown}).window = {
    setTimeout: globalThis.setTimeout,
    clearTimeout: globalThis.clearTimeout,
    desktopAPI: {
      defaultBackendOrigin: 'http://localhost:8088',
      claimRemoteBackend: claim,
      authToken: async () => ({token: options.authToken ?? null, failure: null}),
      reloadPage: async () => {
        events.push('reload');
        return true;
      },
    },
  };
  return {events};
}

test('RB-1 先认领新地址，再翻地址并重载', async () => {
  const trace: Trace = stubDesktop(async baseUrl => {
    // 认领是跨进程往返：必须真的让出异步，丢了 await 的 fire-and-forget 才会把事件顺序暴露出来
    await new Promise(resolve => setTimeout(resolve, 0));
    trace.events.push(`claim:${baseUrl}`);
    return null;
  });
  await switchRemoteBackend('http://127.0.0.1:50001');
  assert.deepEqual(trace.events, [
    'claim:http://127.0.0.1:50001',
    'storage:http://127.0.0.1:50001',
    'reload',
  ]);
});

test('RB-2 认领失败不阻断切换：照常翻地址并重载', async () => {
  let attempts = 0;
  const trace = stubDesktop(async () => {
    attempts += 1;
    throw new Error('NOT_PAIRED');
  });
  await switchRemoteBackend('http://127.0.0.1:50002');
  assert.equal(attempts, 1);
  assert.deepEqual(trace.events, ['storage:http://127.0.0.1:50002', 'reload']);
});

/** 造一条最小已知后端记录；只校验身份相关的字段。 */
function backend(instanceId: string, baseUrl: string): RemoteBackendEntry {
  return {
    baseUrl,
    alias: '',
    instanceId,
    fingerprint: `SHA256:${instanceId}`,
    deviceId: `dev-${instanceId}`,
    deviceName: instanceId,
    kind: 'DESKTOP',
  };
}

test('RB-3 拿到 instanceId 时只认身份：端口被别的记录占着也不挂错主机', () => {
  const stale = backend('inst-a', 'http://127.0.0.1:51001');
  const current = backend('inst-b', 'http://127.0.0.1:51002');
  const entries = [stale, current];

  // 当前地址恰好等于旧记录 A 的残留端口，身份却是 B
  assert.equal(findCurrentBackend(entries, 'inst-b', 'http://127.0.0.1:51001'), current);
  assert.equal(findCurrentBackend(entries, 'inst-unknown', 'http://127.0.0.1:51001'), null);
});

test('RB-4 拿不到 instanceId 时退回按地址匹配', () => {
  const entries = [backend('inst-a', 'http://127.0.0.1:51001'), backend('inst-b', 'http://host-b:8088')];

  assert.equal(findCurrentBackend(entries, null, 'http://host-b:8088/'), entries[1]);
  assert.equal(findCurrentBackend(entries, null, 'http://nowhere:8088'), null);
});

test('RB-5 一次切换在途时忽略后续切换：认领不重复发起，地址不被连翻', async () => {
  const claims: string[] = [];
  const pending: Array<() => void> = [];
  const trace: Trace = stubDesktop(async baseUrl => {
    claims.push(baseUrl);
    await new Promise<void>(resolve => {
      pending.push(resolve);
    });
    return null;
  });
  const first = switchRemoteBackend('http://127.0.0.1:50011');
  const second = switchRemoteBackend('http://127.0.0.1:50012');
  await new Promise(resolve => setTimeout(resolve, 0));

  assert.deepEqual(claims, ['http://127.0.0.1:50011'], '第二次切换必须被并发判据拦住');
  pending.shift()?.();
  assert.deepEqual(await Promise.all([first, second]), [true, false], '并发闸要么真的切了、要么直接放弃');
  assert.deepEqual(trace.events, ['storage:http://127.0.0.1:50011', 'reload']);
});

test('RB-6 当前后端身份：地址在清单里命中就不问后端', async () => {
  const entries = [backend('inst-a', 'http://127.0.0.1:51001')];
  let probed = 0;
  (globalThis as unknown as {fetch: unknown}).fetch = async () => {
    probed += 1;
    throw new Error('清单已命中时不该再请求后端身份');
  };

  assert.equal(await refreshActiveBackendInstanceId(entries, 'http://127.0.0.1:51001/'), 'inst-a');
  assert.equal(peekActiveBackendInstanceId(), 'inst-a');
  assert.equal(probed, 0);
});

test('RB-7 地址不在清单里时按 /remote/identity 认回身份', async () => {
  const entries = [backend('inst-a', 'http://127.0.0.1:51001')];
  let probedUrl = '';
  (globalThis as unknown as {fetch: unknown}).fetch = async (url: string) => {
    probedUrl = url;
    return {ok: true, json: async () => ({code: 1, data: {instanceId: 'inst-b'}})};
  };

  assert.equal(await refreshActiveBackendInstanceId(entries, 'http://127.0.0.1:51099'), 'inst-b');
  assert.equal(peekActiveBackendInstanceId(), 'inst-b');
  assert.equal(probedUrl, 'http://127.0.0.1:51099/remote/identity');
});

test('RB-8 端口被别的记录占着时不算当前后端：早退按身份而不是地址', async () => {
  const trace = stubDesktop(
    async baseUrl => {
      trace.events.push(`claim:${baseUrl}`);
      return null;
    },
    {apiBaseUrl: 'http://127.0.0.1:51001'},
  );
  (globalThis as unknown as {fetch: unknown}).fetch = async () => ({
    ok: true,
    json: async () => ({code: 1, data: {instanceId: 'inst-b'}}),
  });
  await refreshActiveBackendInstanceId([], 'http://127.0.0.1:51001');

  // 台账里 inst-a 的残留端口恰好等于当前地址，后端身份却是 inst-b：点它必须真的切过去
  const result = await switchToBackendEntry({instanceId: 'inst-a', baseUrl: 'http://127.0.0.1:51001'});
  assert.equal(result.ok, true);
  assert.deepEqual(trace.events, [
    'claim:http://127.0.0.1:51001',
    'storage:http://127.0.0.1:51001',
    'reload',
  ]);
});

test('RB-9 切回本机默认后端时关掉旧临时 SSH 隧道', async () => {
  const trace = stubDesktop(async () => null, {
    apiBaseUrl: 'http://127.0.0.1:50001',
    authToken: 'tok',
  });
  const requests: string[] = [];
  (globalThis as unknown as {fetch: unknown}).fetch = async (url: string, init?: {method?: string}) => {
    requests.push(`${init?.method ?? 'GET'} ${url}`);
    return {ok: true, status: 200};
  };

  await switchRemoteBackend('');
  assert.deepEqual(requests, ['DELETE http://localhost:8088/ssh/remote/tunnel']);
  assert.deepEqual(trace.events, ['reload']);
});
