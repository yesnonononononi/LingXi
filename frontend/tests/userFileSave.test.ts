/**
 * `utils/platform.ts` 用户文件保存通道单测：桌面端走主进程对话框，Web 端才退回浏览器下载。
 *
 * <p>回归的那条缺陷：会话导出自己拼 `<a download>` + 同步释放 blob URL，桌面端没人接管
 * WebView 的下载，文件被悄悄写进系统下载目录，界面既无保存对话框也无结果提示，
 * 用户点完以为没反应。所以这里守三条：桌面端必须走主进程、三态结局不许谎报成功、
 * Web 兜底必须挂节点且延后释放 URL。</p>
 */

import assert from 'node:assert/strict';
import {test} from 'node:test';
import {saveUserFile} from '../src/utils/platform';

/** 一次浏览器下载留下的痕迹。 */
interface DownloadAnchor {
  href: string;
  download: string;
  clicked: boolean;
  removed: boolean;
  attached: boolean;
}

/** DOM 与平台 API 的最小桩句柄。 */
interface StubHandle {
  /** 被创建的下载节点（桌面端必须为 0 个） */
  anchors: DownloadAnchor[];
  /** 已释放的 blob URL */
  revoked: string[];
  /** 挂起未执行的定时器回调 */
  pendingTimers: Array<() => void>;
}

const originalCreateObjectUrl = URL.createObjectURL;
const originalRevokeObjectUrl = URL.revokeObjectURL;
const originalSetTimeout = globalThis.setTimeout;

/**
 * 装上最小 DOM 桩。
 *
 * @param desktopBridge 桌面桥对象；不传表示 Web 环境
 * @returns 观测句柄
 */
function installStubs(desktopBridge?: Record<string, unknown>): StubHandle {
  const handle: StubHandle = {anchors: [], revoked: [], pendingTimers: []};
  (globalThis as unknown as {window: unknown}).window = {desktopAPI: desktopBridge};
  (globalThis as unknown as {document: unknown}).document = {
    createElement: (tag: string): DownloadAnchor => {
      assert.equal(tag, 'a', '保存通道只该创建下载用的 a 节点');
      const anchor: DownloadAnchor = {
        href: '',
        download: '',
        clicked: false,
        removed: false,
        attached: false,
        click() {
          anchor.clicked = true;
        },
        remove() {
          anchor.removed = true;
        },
      } as DownloadAnchor;
      handle.anchors.push(anchor);
      return anchor;
    },
    body: {appendChild: (node: DownloadAnchor) => {
      node.attached = true;
    }},
  };
  let seq = 0;
  URL.createObjectURL = () => `blob:test/${++seq}`;
  URL.revokeObjectURL = (url: string) => handle.revoked.push(String(url));
  globalThis.setTimeout = ((fn: () => void) => {
    handle.pendingTimers.push(fn);
    return 0;
  }) as unknown as typeof setTimeout;
  return handle;
}

/** 还原桩，避免污染同进程的其它用例。 */
function restoreStubs(): void {
  delete (globalThis as unknown as {window?: unknown}).window;
  delete (globalThis as unknown as {document?: unknown}).document;
  URL.createObjectURL = originalCreateObjectUrl;
  URL.revokeObjectURL = originalRevokeObjectUrl;
  globalThis.setTimeout = originalSetTimeout;
}

test('UFS-1 桌面端保存走主进程对话框：透传类别与建议名，不创建下载节点', async () => {
  const calls: Array<{size: number; name: string; kind: string}> = [];
  const stub = installStubs({
    saveArtifact: async (bytes: ArrayBuffer, name: string, kind: string) => {
      calls.push({size: bytes.byteLength, name, kind});
      return {ok: true, path: 'D:/out/会话.md'};
    },
  });
  try {
    const outcome = await saveUserFile(new Blob(['# 标题'], {type: 'text/markdown;charset=utf-8'}), '会话.md', 'markdown');
    assert.deepEqual(outcome, {outcome: 'saved', path: 'D:/out/会话.md'});
    assert.equal(calls.length, 1, '一次保存只该发一次主进程调用');
    assert.equal(calls[0].kind, 'markdown');
    assert.equal(calls[0].name, '会话.md');
    assert.ok(calls[0].size > 0, '字节必须随调用交出去');
    assert.equal(stub.anchors.length, 0, '桌面端不许再退回 <a download>');
  } finally {
    restoreStubs();
  }
});

test('UFS-2 取消与失败按原样回传，不谎报成功', async () => {
  const stub = installStubs({saveArtifact: async () => ({ok: false, canceled: true})});
  try {
    assert.deepEqual(await saveUserFile(new Blob(['x']), 'a.md', 'markdown'), {outcome: 'canceled'});
    (globalThis as unknown as {window: {desktopAPI: {saveArtifact: unknown}}}).window.desktopAPI.saveArtifact =
      async () => ({ok: false, error: '保存路径无效'});
    assert.deepEqual(await saveUserFile(new Blob(['x']), 'a.md', 'markdown'), {
      outcome: 'failed',
      error: '保存路径无效',
    });
    assert.equal(stub.anchors.length, 0, '主进程给了结局就不该再落回浏览器下载');
  } finally {
    restoreStubs();
  }
});

test('UFS-3 无桌面桥时退回浏览器下载：节点挂进文档，blob URL 延后释放', async () => {
  const stub = installStubs();
  try {
    const outcome = await saveUserFile(new Blob(['# 标题']), '会话.md', 'markdown');
    assert.equal(outcome.outcome, 'saved');
    assert.equal(stub.anchors.length, 1);
    const anchor = stub.anchors[0];
    assert.equal(anchor.download, '会话.md');
    assert.ok(anchor.href.startsWith('blob:'), '下载地址必须是本次创建的 blob URL');
    assert.equal(anchor.attached, true, '节点不挂进文档，部分浏览器不会触发下载');
    assert.equal(anchor.clicked, true);
    assert.equal(anchor.removed, true, '用完要摘掉，别在文档里留垃圾');
    assert.deepEqual(stub.revoked, [], '点击后立即释放会让浏览器读到空地址');
    stub.pendingTimers.forEach(run => run());
    assert.deepEqual(stub.revoked, ['blob:test/1'], 'URL 必须最终释放，只是要晚于下载开始');
  } finally {
    restoreStubs();
  }
});
