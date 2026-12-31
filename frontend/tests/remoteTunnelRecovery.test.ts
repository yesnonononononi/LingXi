/**
 * 重载后远端隧道自愈的策略单测。
 *
 * <p>守的契约：只在「当前后端不是本机默认后端 + 不可达 + 台账记录带 SSH 来源」时重开隧道；
 * 退避 500ms 起翻倍、封顶 10 秒、最多 20 次；开成功就切到新端口并停手；每轮重开前先复探，
 * 原地址已恢复就不再摘掉还能用的隧道。</p>
 */

import assert from 'node:assert/strict';
import {test} from 'node:test';
import type {RemoteBackendEntry} from '../src/utils/platform';
import type {RemoteTunnelRequest, RemoteTunnelResult} from '../src/utils/remoteTunnel';
import {
  recoverRemoteTunnelOnBoot,
  recoveryRetryDelayMs,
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

type OpenOutcome = {kind: 'ok'; baseUrl: string} | {kind: 'failure'} | {kind: 'throw'};

interface Harness {
  deps: TunnelRecoveryDeps;
  /** 每次退避实际等了多少毫秒。 */
  sleeps: number[];
  opened: RemoteTunnelRequest[];
  switched: string[];
  probed: string[];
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
  const deps: TunnelRecoveryDeps = {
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
    sleep: async ms => {
      sleeps.push(ms);
    },
  };
  return {deps, sleeps, opened, switched, probed};
}

function toTunnelResult(outcome: OpenOutcome): RemoteTunnelResult {
  if (outcome.kind === 'throw') {
    throw new Error('本机后端不可达');
  }
  const ok = outcome.kind === 'ok';
  return {
    target: 'u@host',
    baseUrl: ok ? outcome.baseUrl : null,
    instanceId: ok ? 'inst-a' : null,
    fingerprint: ok ? 'SHA256:x' : null,
    appVersion: null,
    protocolVersion: null,
    failure: ok ? null : {stage: 'TUNNEL', code: 'TUNNEL_FAILED', message: '建立 SSH 本地转发失败'},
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

test('RT-3 不可达但记录没有 SSH 来源：没有隧道可开，不进入重试', async () => {
  const entry = backend(TUNNEL_ORIGIN);
  stubDesktop(TUNNEL_ORIGIN, [entry]);
  const h = harness([entry], [false], [{kind: 'ok', baseUrl: NEW_ORIGIN}]);

  assert.equal(await recoverRemoteTunnelOnBoot(h.deps), false);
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

test('RT-9 退避时长：500ms 起翻倍，封顶 10 秒', () => {
  assert.deepEqual(
    [1, 2, 3, 4, 5, 6, 19].map(recoveryRetryDelayMs),
    [500, 1000, 2000, 4000, 8000, 10000, 10000],
  );
});
