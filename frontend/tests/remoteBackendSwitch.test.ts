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
import {switchRemoteBackend} from '../src/utils/remoteBackend';

interface Trace {
  readonly events: string[];
}

/** 装一个最小桌面端桥：按调用顺序记录认领、地址落盘与重载。 */
function stubDesktop(claim: (baseUrl: string) => Promise<RemoteBackendEntry | null>): Trace {
  const events: string[] = [];
  const storage = new Map<string, string>();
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
    desktopAPI: {
      defaultBackendOrigin: 'http://localhost:8088',
      claimRemoteBackend: claim,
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
