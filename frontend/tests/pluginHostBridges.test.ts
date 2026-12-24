import assert from 'node:assert/strict';
import {beforeEach, test} from 'node:test';
import {deactivatePlugin, registerPlugin, resetPluginHost} from '../src/plugins/pluginHost';
import type {PluginContext} from '../src/plugins/types';

/**
 * 三个宿主缺口（工作区写盘 / 文件监听 / 设计画布 MCP）的契约守卫。
 *
 * <p>重点不是「能调用」，而是①只有受信插件拿得到 ②参数原样透传到主进程 IPC
 * ③插件停用后 IPC 订阅必须被摘掉（否则停用的插件还在回答 Agent 请求）。</p>
 */

interface RecordedCall {
  readonly channel: string;
  readonly payload: unknown;
}

let calls: RecordedCall[] = [];
let mcpRequestHandler: ((payload: {requestId: string; action: string}) => void) | undefined;
let fileChangedHandler: ((change: {watchId: string}) => void) | undefined;
let unwatched: string[] = [];
let previewContent = '<html>v1</html>';
let writeSucceeds = true;

function installDesktopStub(): void {
  calls = [];
  mcpRequestHandler = undefined;
  fileChangedHandler = undefined;
  unwatched = [];
  previewContent = '<html>v1</html>';
  writeSucceeds = true;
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
      writeDesignDocument: async (request: unknown) => {
        calls.push({channel: 'design-doc:write', payload: request});
        return writeSucceeds
          ? {ok: true, data: {path: '.lingxi/design/a.html', size: 10}}
          : {ok: false, error: '设计原型只能保存到 .lingxi/design/ 下的 .html 文件'};
      },
      designMcp: {
        onRequest: (cb: (payload: {requestId: string; action: string}) => void) => {
          mcpRequestHandler = cb;
          return () => {
            mcpRequestHandler = undefined;
          };
        },
        respond: (payload: unknown) => calls.push({channel: 'design-mcp:response', payload}),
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

test('受信插件才拿得到工作区与设计画布通道，terminal 需同时受信且声明权限', async () => {
  const trusted = await activateCapturingPlugin('builtin.demo', {trusted: true});
  assert.ok(trusted.workspace, '内置插件必须能拿到工作区能力');
  assert.ok(trusted.designCanvas, '内置插件必须能拿到设计画布 MCP 通道');
  assert.equal(trusted.terminal, undefined, '未声明 terminal 权限不应装配终端通道');

  const terminalPlugin = await activateCapturingPlugin('builtin.terminal', {trusted: true, permissions: ['terminal']});
  assert.ok(terminalPlugin.terminal, '受信且声明 terminal 权限的插件必须能拿到终端通道');

  const thirdParty = await activateCapturingPlugin('user.demo', {permissions: ['terminal']});
  assert.equal(thirdParty.workspace, undefined, '第三方插件不许拿到写盘与监听');
  assert.equal(thirdParty.designCanvas, undefined, '第三方插件不许接到 Agent 的 MCP 请求');
  assert.equal(thirdParty.terminal, undefined, '非受信插件不许拿到终端通道');
});

test('写盘透传：路径与内容原样交给主进程，失败时把主进程文案抛给插件', async () => {
  const ctx = await activateCapturingPlugin('builtin.write', {trusted: true});
  const result = await ctx.workspace!.writeDesignDocument({
    sessionId: 42,
    path: '.lingxi/design/a.html',
    content: '<html/>',
  });
  assert.deepEqual(result, {path: '.lingxi/design/a.html', size: 10});
  const write = calls.find(call => call.channel === 'design-doc:write');
  assert.deepEqual(write?.payload, {
    sessionId: '42',
    baseUrl: 'http://localhost:8088',
    path: '.lingxi/design/a.html',
    content: '<html/>',
  });

  writeSucceeds = false;
  await assert.rejects(
    () => ctx.workspace!.writeDesignDocument({sessionId: 42, path: '.lingxi/design/a.html', content: '<html/>'}),
    /设计原型只能保存到/,
  );
});

test('文件监听：首读给内容，外部改动回调新内容，dispose 后摘掉 watcher 不再回调', async () => {
  const ctx = await activateCapturingPlugin('builtin.watch', {trusted: true});
  const seen: string[] = [];
  const watch = await ctx.workspace!.watchFile({sessionId: 7, path: '.lingxi/design/a.html'}, content => seen.push(content));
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
});

test('设计画布 MCP：请求转到插件，应答回主进程；插件停用后不再接请求', async () => {
  const ctx = await activateCapturingPlugin('builtin.canvas', {trusted: true});
  let received = '';
  ctx.designCanvas!.onRequest(request => {
    received = request.action;
    ctx.designCanvas!.respond({requestId: request.requestId, ok: true, data: {active: true}});
  });

  mcpRequestHandler?.({requestId: 'r-1', action: 'get_state'});
  assert.equal(received, 'get_state');
  assert.deepEqual(calls.find(call => call.channel === 'design-mcp:response')?.payload, {
    requestId: 'r-1',
    ok: true,
    data: {active: true},
  });

  deactivatePlugin('builtin.canvas');
  assert.equal(mcpRequestHandler, undefined, '停用必须摘掉 MCP 订阅，不能留下还在抢答的插件');
});
