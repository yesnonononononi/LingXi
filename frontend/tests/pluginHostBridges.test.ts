import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {deactivatePlugin, registerPlugin, resetPluginHost} from '../src/plugins/pluginHost';
import type {PluginContext} from '../src/plugins/types';

/**
 * 宿主能力桥（工作区文件监听 / 终端通道）的契约守卫。
 *
 * <p>重点不是「能调用」，而是①只有受信插件拿得到 ②参数原样透传到主进程 IPC
 * ③插件停用或释放后 IPC 订阅必须被摘掉。</p>
 */

interface RecordedCall {
  readonly channel: string;
  readonly payload: unknown;
}

let calls: RecordedCall[] = [];
let fileChangedHandler: ((change: {watchId: string}) => void) | undefined;
let unwatched: string[] = [];
let previewContent = '<html>v1</html>';

function installDesktopStub(): void {
  calls = [];
  fileChangedHandler = undefined;
  unwatched = [];
  previewContent = '<html>v1</html>';
  (globalThis as unknown as {window: Record<string, unknown>}).window = {
    location: {origin: 'http://localhost'},
    desktopAPI: {
      previewFile: async (request: {path: string; watchKey: string}) => {
        calls.push({channel: 'file-preview:read', payload: request});
        return {
          ok: true,
          data: {content: previewContent, encoding: 'utf8', size: previewContent.length, truncated: false, watchId: 'w-1'},
        };
      },
      unwatchFile: async (watchId: string) => {
        unwatched.push(watchId);
        return {ok: true};
      },
      onFileChanged: (cb: (change: {watchId: string}) => void) => {
        fileChangedHandler = cb;
        return () => {
          fileChangedHandler = undefined;
        };
      },
    },
  };
}

beforeEach(() => {
  resetPluginHost();
  installDesktopStub();
});

async function activateCapturingPlugin(
  id: string,
  options: {trusted?: boolean; permissions?: readonly string[]} = {},
): Promise<PluginContext> {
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
    {autoActivate: true, trusted: options.trusted === true, permissions: options.permissions ?? []},
  );
  assert.ok(captured, '插件必须被激活');
  return captured;
}

test('受信插件才拿得到工作区通道，terminal 需同时受信且声明权限', async () => {
  const trusted = await activateCapturingPlugin('builtin.demo', {trusted: true});
  assert.ok(trusted.workspace, '内置插件必须能拿到工作区能力');
  assert.equal(trusted.terminal, undefined, '未声明 terminal 权限不应装配终端通道');

  const terminalPlugin = await activateCapturingPlugin('builtin.terminal', {trusted: true, permissions: ['terminal']});
  assert.ok(terminalPlugin.terminal, '受信且声明 terminal 权限的插件必须能拿到终端通道');

  const thirdParty = await activateCapturingPlugin('user.demo', {permissions: ['terminal']});
  assert.equal(thirdParty.workspace, undefined, '第三方插件不许拿到工作区监听能力');
  assert.equal(thirdParty.terminal, undefined, '非受信插件不许拿到终端通道');
});

test('文件监听：首读给内容，外部改动回调新内容，dispose 或停用后摘掉 watcher 不再回调', async () => {
  const ctx = await activateCapturingPlugin('builtin.watch', {trusted: true});
  const seen: string[] = [];
  const watch = await ctx.workspace!.watchFile({sessionId: 7, path: 'docs/demo.md'}, content => seen.push(content));
  assert.equal(watch.content, '<html>v1</html>');
  assert.equal(calls.filter(call => call.channel === 'file-preview:read').length, 1, '首读只该读一次');

  previewContent = '<html>agent 改过</html>';
  fileChangedHandler?.({watchId: 'w-1'});
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.deepEqual(seen, ['<html>agent 改过</html>']);

  watch.dispose();
  assert.deepEqual(unwatched, ['w-1'], 'dispose 必须释放主进程 watcher');
  previewContent = '<html>又变了</html>';
  fileChangedHandler?.({watchId: 'w-1'});
  await new Promise(resolve => setTimeout(resolve, 0));
  assert.deepEqual(seen, ['<html>agent 改过</html>'], 'dispose 之后不许再回调');

  // 停用插件时未手动 dispose 的 watcher 也会被宿主自动回收
  await ctx.workspace!.watchFile({sessionId: 7, path: 'docs/demo2.md'}, content => seen.push(content));
  deactivatePlugin('builtin.watch');
  assert.equal(unwatched.length, 2, '停用插件必须自动释放残留 watcher');
  assert.equal(fileChangedHandler, undefined, '释放所有 watcher 后必须摘掉底层事件监听');
});
