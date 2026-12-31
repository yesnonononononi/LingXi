/**
 * 重载后远端隧道自愈的策略单测。
 *
 * <p>守的契约：只在「当前后端不是本机默认后端 + 不可达 + 台账记录带 SSH 来源」时重开隧道；
 * 退避 500ms 起翻倍、封顶 10 秒、最多 20 次；开成功先核对后端身份再切到新端口；永久失败与
 * 身份不符立刻停手；同一时刻只跑一轮，用户插手或页面卸载后自行退出。</p>
 */

import assert from 'node:assert/strict';
import {test} from 'node:test';
import type {RemoteBackendEntry} from '../src/utils/platform';
import type {RemoteTunnelRequest, RemoteTunnelResult} from '../src/utils/remoteTunnel';
import {
  recoverRemoteTunnelOnBoot,
  TUNNEL_RECOVERY_MAX_ATTEMPTS,
  type TunnelRecoveryDeps,
} from '../src/composables/useRemoteTunnelRecovery';

const LOCAL_ORIGIN = 'http://localhost:8088';
/** 重载后 localStorage 里留着的隧道端口：会话断掉以后它是死地址。 */
const TUNNEL_ORIGIN = 'http://127.0.0.1:51234';
const NEW_ORIGIN = 'http://127.0.0.1:52000';

function backend(baseUrl: string, sshTarget?: string): RemoteBackendEntry {
  return {
    baseUrl,
    alias: '',
    instanceId: 'inst-a',
    fingerprint: 'SHA256:x',
    deviceId: 'dev-a',
    deviceName: 'dev',
    kind: 'DESKTOP',
    ...(sshTarget ? {sshTarget} : {}),
  };
}

/** 装最小桌面端环境：当前后端地址（localStorage）、本机默认 origin 与已知后端台账。 */
function stubDesktop(apiBaseUrl: string, entries: readonly RemoteBackendEntry[]): void {
  const storage = new Map<string, string>([['lingxi_api_base_url', apiBaseUrl]]);
  (globalThis as unknown as {localStorage: unknown}).localStorage = {
    getItem: (key: string) => storage.get(key) ?? null,
    setItem: (key: string, value: string) => storage.set(key, value),
    removeItem: (key: string) => storage.delete(key),
  };
  (globalThis as unknown as {window: unknown}).window = {
    setTimeout: globalThis.setTimeout,
    clearTimeout: globalThis.clearTimeout,
    desktopAPI: {
      defaultBackendOrigin: LOCAL_ORIGIN,
      listRemoteBackends: async () => entries,
    },
  };
}

type OpenOutcome =
  | {kind: 'ok'; baseUrl: string; instanceId?: string | null; fingerprint?: string | null}
  | {kind: 'failure'; code?: string; message?: string}
  | {kind: 'throw'};

interface Harness {
  deps: TunnelRecoveryDeps;
  /** 每次退避实际等了多少毫秒。 */
  sleeps: number[];
  opened: RemoteTunnelRequest[];
  switched: string[];
  probed: string[];
  /** 关掉刚开的隧道被调了几次。 */
  closed: number;
}

/**
 * 造一套可观测依赖：探针按序取 {@code ready}（末位复用），开隧道按序取 {@code outcomes}（末位复用）。
 */
function harness(
  entries: readonly RemoteBackendEntry[],
  ready: readonly boolean[],
  outcomes: readonly OpenOutcome[],
  switchOk = true,
): Harness {
  const sleeps: number[] = [];
  const opened: RemoteTunnelRequest[] = [];
  const switched: string[] = [];
  const probed: string[] = [];
  let probes = 0;
  let opens = 0;
  const state: Harness = {
    deps: null as unknown as TunnelRecoveryDeps,
    sleeps,
    opened,
    switched,
    probed,
    closed: 0,
  };
  state.deps = {
    probeReady: async origin => {
      probed.push(origin);
      const value = ready[Math.min(probes, ready.length - 1)];
      probes += 1;
      return value;
    },
    listBackends: async () => [...entries],
    openTunnel: async request => {
      opened.push(request);
      const outcome = outcomes[Math.min(opens, outcomes.length - 1)];
      opens += 1;
      return toTunnelResult(outcome);
    },
    switchBackend: async baseUrl => {
      switched.push(baseUrl);
      return switchOk;
    },
    closeTunnels: async () => {
      state.closed += 1;
    },
    sleep: async ms => {
      sleeps.push(ms);
    },
  };
  return state;
}

function toTunnelResult(outcome: OpenOutcome): RemoteTunnelResult {
  if (outcome.kind === 'throw') {
    throw new Error('本机后端不可达');
  }
  if (outcome.kind === 'failure') {
    return {
      target: 'u@host',
      baseUrl: null,
      instanceId: null,
      fingerprint: null,
      appVersion: null,
      protocolVersion: null,
      failure: {
        stage: 'TUNNEL',
        code: outcome.code ?? 'TUNNEL_FAILED',
        message: outcome.message ?? '建立 SSH 本地转发失败',
      },
    };
  }
  return {
    target: 'u@host',
    baseUrl: outcome.baseUrl,
    instanceId: outcome.instanceId === undefined ? 'inst-a' : outcome.instanceId,
    fingerprint: outcome.fingerprint === undefined ? 'SHA256:x' : outcome.fingerprint,
    appVersion: null,
    protocolVersion: null,
    failure: null,
  };
}

test('RT-1 本机默认后端不做任何事：探针与开隧道都不发生', async () => {
  stubDesktop(LOCAL_ORIGIN, [backend(LOCAL_ORIGIN)]);
  const h = harness([backend(LOCAL_ORIGIN)], [true], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.deepEqual(h.probed, []);
  assert.deepEqual(h.opened, []);
  assert.deepEqual(h.switched, []);
});

test('RT-2 远端后端本来就可用：只探一次，不重开隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [true], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.deepEqual(h.probed, [TUNNEL_ORIGIN]);
  assert.deepEqual(h.opened, []);
});

test('RT-3 不可达但记录没有 SSH 来源：没有隧道可开，连探针都不用打', async () => {
  const entry = backend(TUNNEL_ORIGIN);
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.deepEqual(h.probed, []);
  assert.deepEqual(h.opened, []);
  assert.deepEqual(h.switched, []);
});

test('RT-4 首次重开成功：不等待，按台账的 SSH 来源开隧道并切到新端口', async () => {
  const entry: RemoteBackendEntry = {
    ...backend(TUNNEL_ORIGIN, 'u@host'),
    sshConfigPath: 'C:/Users/me/.ssh/config',
    sshProfile: 'sandbox',
  };
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), true);
  assert.deepEqual(h.sleeps, []);
  assert.deepEqual(h.opened, [
    {target: 'u@host', configPath: 'C:/Users/me/.ssh/config', profile: 'sandbox'},
  ]);
  assert.deepEqual(h.switched, [NEW_ORIGIN]);
});

test('RT-5 连续失败：500ms 起翻倍、封顶 10 秒，最多 20 次就停手', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'failure'}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.equal(h.opened.length, TUNNEL_RECOVERY_MAX_ATTEMPTS);
  assert.equal(h.opened.length, 20);
  assert.equal(h.switched.length, 0);
  assert.equal(h.sleeps.length, 19, '第 1 次尝试不等待，20 次尝试共 19 段退避');
  assert.deepEqual(h.sleeps.slice(0, 7), [500, 1000, 2000, 4000, 8000, 10000, 10000]);
  assert.equal(h.sleeps.at(-1), 10000);
});

test('RT-6 开隧道抛错与返回 failure 同等计数，退避序列不跳档', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'throw'}, {kind: 'throw'}, {kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), true);
  assert.equal(h.opened.length, 3);
  assert.deepEqual(h.sleeps, [500, 1000]);
  assert.deepEqual(h.switched, [NEW_ORIGIN]);
});

test('RT-7 重开前复探发现原地址已恢复：不再摘掉还能用的隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false, true], [{kind: 'failure'}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), true);
  assert.equal(h.opened.length, 1, '第 2 轮复探已放行，不该再开第二条隧道');
  assert.deepEqual(h.switched, []);
});

test('RT-8 切换被并发闸拦下：不再继续重开隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN}], false);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.equal(h.opened.length, 1);
  assert.deepEqual(h.switched, [NEW_ORIGIN]);
});

test('RT-9 新隧道后面不是台账记录的那台后端：关掉它、不切地址、不再重试', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN, instanceId: 'inst-other'}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.deepEqual(h.switched, []);
  assert.equal(h.closed, 1);
  assert.equal(h.opened.length, 1, '身份不符不是抖一下就能好，不该继续重试');
});

test('RT-10 认证被拒这类永久失败不重试：一次就停手', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'failure', code: 'SSH_AUTH_FAILED', message: '公钥认证被拒'}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.equal(h.opened.length, 1);
  assert.deepEqual(h.sleeps, []);
});

test('RT-11 一轮在途时再次调用直接放弃：不会并发重开同一条隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  let release!: () => void;
  const blocked = new Promise<void>(resolve => {
    release = resolve;
  });
  const opened: RemoteTunnelRequest[] = [];
  const deps: TunnelRecoveryDeps = {
    probeReady: async () => false,
    listBackends: async () => [entry],
    openTunnel: async request => {
      opened.push(request);
      await blocked;
      return toTunnelResult({kind: 'ok', baseUrl: NEW_ORIGIN});
    },
    switchBackend: async () => true,
    closeTunnels: async () => {},
    sleep: async () => {},
  };

  const first = recoverRemoteTunnelOnBoot(deps);
  await new Promise(resolve => setTimeout(resolve, 0));
  const pending = Symbol('pending');
  const second = await Promise.race([
    recoverRemoteTunnelOnBoot(deps),
    new Promise<typeof pending>(resolve => setTimeout(() => resolve(pending), 300)),
  ]);
  assert.equal(second, false, '在途的那一轮没结束前不该再起一轮（超时即视为并发跑了第二轮）');

  release();
  assert.equal(await first, true);
  assert.equal(opened.length, 1);
});

test('RT-12 挂载代次变化（卸载或重挂载）后循环自行退出', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  let stop = false;
  const h = harness([entry], [false], [{kind: 'failure'}]);
  const deps: TunnelRecoveryDeps = {
    ...h.deps,
    sleep: async ms => {
      h.sleeps.push(ms);
      stop = true;
    },
  };

  assert.equal(await recoverRemoteTunnelOnBoot(deps, () => stop), false);
  assert.equal(h.opened.length, 1, '取消后不该再开第二轮');
});

test('RT-13 重试途中用户改了后端地址：停止重试，不再动旧后端的隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'failure'}]);
  const deps: TunnelRecoveryDeps = {
    ...h.deps,
    sleep: async ms => {
      h.sleeps.push(ms);
      (globalThis as unknown as {localStorage: {setItem: (key: string, value: string) => void}}).localStorage
        .setItem('lingxi_api_base_url', LOCAL_ORIGIN);
    },
  };

  assert.equal(await recoverRemoteTunnelOnBoot(deps), false);
  assert.equal(h.opened.length, 1, '地址已经换人，旧后端的隧道不该继续重开');
});

test('RT-14 开隧道期间用户改了后端地址：拿到结果也不再切换', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);
  const deps: TunnelRecoveryDeps = {
    ...h.deps,
    openTunnel: async () => {
      (globalThis as unknown as {localStorage: {setItem: (key: string, value: string) => void}}).localStorage
        .setItem('lingxi_api_base_url', LOCAL_ORIGIN);
      return toTunnelResult({kind: 'ok', baseUrl: NEW_ORIGIN});
    },
  };

  assert.equal(await recoverRemoteTunnelOnBoot(deps), false);
  assert.deepEqual(h.switched, [], '开完隧道才发现的让路不能变成抢切地址');
  assert.equal(h.closed, 0);
});

test('RT-15 身份字段缺失按不可信处理：不切地址、关掉隧道', async () => {
  const entry = backend(TUNNEL_ORIGIN, 'u@host');
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN, instanceId: null}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
  assert.deepEqual(h.switched, []);
  assert.equal(h.closed, 1);
});
