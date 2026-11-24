import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {deactivatePlugin, registerPlugin, resetPluginHost} from '../src/plugins/pluginHost';
import {resetPluginRuntimeForTest} from '../src/plugins/pluginRuntime';
import type {PluginContext} from '../src/plugins/types';
import type {PluginRuntimeEvent} from '../src/utils/platform';

/**
 * 插件 node 运行时渲染层桥的契约守卫。
 *
 * <p>守三件事：①调用按插件 id 透传，失败把主进程文案抛给插件（不吞错）
 * ②事件只投给订阅它的插件 ③停用与页面卸载两条回收路径都会真的停进程 ——
 * 进程是用户级权限，留在后台比插件坏掉更糟。</p>
 */

interface RecordedCall {
  readonly channel: string;
  readonly payload?: unknown;
}

let calls: RecordedCall[] = [];
let runtimeEventHandler: ((event: PluginRuntimeEvent) => void) | undefined;
let pagehideHandler: (() => void) | undefined;
let callResult: {ok: boolean; result?: unknown; error?: string} = {ok: true, result: {pid: 7}};

function installElectronStub(): void {
  calls = [];
  runtimeEventHandler = undefined;
  pagehideHandler = undefined;
  callResult = {ok: true, result: {pid: 7}};
  (globalThis as unknown as {window: Record<string, unknown>}).window = {
    location: {origin: 'http://localhost'},
    addEventListener: (name: string, handler: () => void) => {
      if (name === 'pagehide') pagehideHandler = handler;
    },
    electronAPI: {
      plugins: {
        runtimeStart: async (pluginId: string) => {
          calls.push({channel: 'runtime-start', payload: pluginId});
          return {ok: true, result: {status: 'running', pid: 4321}};
        },
        runtimeStop: async (pluginId: string) => {
          calls.push({channel: 'runtime-stop', payload: pluginId});
          return {ok: true, result: {status: 'stopped'}};
        },
        runtimeCall: async (request: Record<string, unknown>) => {
          calls.push({channel: 'runtime-call', payload: request});
          return callResult;
        },
        runtimeStatus: async (pluginId: string) => {
          calls.push({channel: 'runtime-status', payload: pluginId});
          return {
            ok: true,
            result: {pluginId, status: 'crashed', pid: null, startedAt: 1, exit: {code: 3, at: 2}, diagnostics: ['boom']},
          };
        },
        runtimeStopAll: async () => {
          calls.push({channel: 'runtime-stop-all'});
          return {ok: true, result: {stopped: 1}};
        },
        onRuntimeEvent: (callback: (event: PluginRuntimeEvent) => void) => {
          runtimeEventHandler = callback;
          return () => {
            runtimeEventHandler = undefined;
          };
        },
      },
    },
  };
}

beforeEach(() => {
  resetPluginHost();
  resetPluginRuntimeForTest();
  installElectronStub();
});

async function activateCapturingPlugin(id: string): Promise<PluginContext> {
  let captured: PluginContext | undefined;
  await registerPlugin(
    {
      id,
      name: id,
      version: '1.0.0',
      activate(ctx) {
        captured = ctx;
      },
    },
    {autoActivate: true},
  );
  assert.ok(captured, '插件必须被激活');
  return captured!;
}

test('调用透传 pluginId 与参数，失败时把主进程文案抛给插件', async () => {
  const ctx = await activateCapturingPlugin('demo.term');
  assert.deepEqual(await ctx.runtime.request('pty.spawn', {shell: 'pwsh'}), {pid: 7});
  assert.deepEqual(calls.find(call => call.channel === 'runtime-call')?.payload, {
    pluginId: 'demo.term',
    method: 'pty.spawn',
    params: {shell: 'pwsh'},
  });

  callResult = {ok: false, error: '插件 demo.term 的 node 运行时未启动'};
  await assert.rejects(() => ctx.runtime.request('pty.spawn'), /运行时未启动/);
});

test('start 与 status：状态原样给出，退出码拍平成 exitCode', async () => {
  const ctx = await activateCapturingPlugin('demo.term');
  assert.deepEqual(await ctx.runtime.start(), {status: 'running', pid: 4321});
  const snapshot = await ctx.runtime.status();
  assert.deepEqual(snapshot, {status: 'crashed', pid: null, exitCode: 3, diagnostics: ['boom']});
});

test('事件只投给订阅它的插件，事件名不匹配不投', async () => {
  const first = await activateCapturingPlugin('demo.a');
  const second = await activateCapturingPlugin('demo.b');
  const seenA: unknown[] = [];
  const seenB: unknown[] = [];
  first.runtime.on('pty.data', payload => seenA.push(payload));
  second.runtime.on('pty.data', payload => seenB.push(payload));

  runtimeEventHandler?.({pluginId: 'demo.a', kind: 'event', event: 'pty.data', payload: 'ls\r\n'});
  runtimeEventHandler?.({pluginId: 'demo.a', kind: 'event', event: 'pty.exit', payload: 1});
  assert.deepEqual(seenA, ['ls\r\n']);
  assert.deepEqual(seenB, []);
});

test('onExit 收到退出码与 stderr 尾部', async () => {
  const ctx = await activateCapturingPlugin('demo.term');
  const exits: Array<{code: number; starting: boolean; stderrTail: readonly string[]}> = [];
  ctx.runtime.onExit(info => exits.push(info));

  runtimeEventHandler?.({pluginId: 'demo.term', kind: 'exit', code: 3, starting: false, stderrTail: ['boom']});
  assert.deepEqual(exits, [{code: 3, starting: false, stderrTail: ['boom']}]);
});

test('插件停用：退订并停掉进程', async () => {
  const ctx = await activateCapturingPlugin('demo.term');
  const seen: unknown[] = [];
  ctx.runtime.on('pty.data', payload => seen.push(payload));

  deactivatePlugin('demo.term');
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.deepEqual(calls.filter(call => call.channel === 'runtime-stop'), [{channel: 'runtime-stop', payload: 'demo.term'}]);

  runtimeEventHandler?.({pluginId: 'demo.term', kind: 'event', event: 'pty.data', payload: 'late'});
  assert.deepEqual(seen, [], '停用后不许再往已卸载的组件里写状态');
});

test('页面卸载（重载不销毁 webContents）时收掉本页名下的进程', async () => {
  const ctx = await activateCapturingPlugin('demo.term');
  ctx.runtime.on('pty.data', () => {});
  pagehideHandler?.();
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.ok(calls.some(call => call.channel === 'runtime-stop-all'), 'pagehide 必须主动收进程');
});
