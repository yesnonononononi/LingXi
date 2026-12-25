import test from 'node:test';
import assert from 'node:assert/strict';
import {createRenderer, nextTick, ref} from 'vue';
import {useStreamStickyScroll} from '../src/composables/useStreamStickyScroll';

/**
 * 过程段滚动框的「用户接管」契约。
 *
 * <p>场景来源：流式正文之间的过程区里点开某个工具详情，框停在最下方，刚展开的卡片开头被顶出视野。
 * 根因是高度变化一律被当成流式增量贴底 —— 判定必须只认流式签名，用户手势（展开/折叠）另行暂停跟随。</p>
 *
 * <p>这里断言的是 composable 的真实实现，因此 `pauseFollowing` 被改成空实现、或者被误实现成
 * 「顺手贴一次底」，下面的用例都会失败。</p>
 */

interface FakeBox {
  scrollTop: number;
  scrollHeight: number;
  clientHeight: number;
  clientWidth?: number;
  style?: { overflowAnchor: string };
  firstElementChild?: FakeContent | null;
}

interface FakeContent {
  style: { minHeight: string };
  firstElementChild?: FakeInner | null;
}

interface FakeInner {
  style: Record<string, string>;
  lastElementChild: null;
  getBoundingClientRect: () => { height: number };
}

function mountHost(
  t: test.TestContext,
  extraOptions: Partial<Parameters<typeof useStreamStickyScroll>[0]> = {}
) {
  const frames = new Map<number, FrameRequestCallback>();
  let frameId = 0;
  const previousRaf = Object.getOwnPropertyDescriptor(globalThis, 'requestAnimationFrame');
  const previousCancel = Object.getOwnPropertyDescriptor(globalThis, 'cancelAnimationFrame');
  (globalThis as unknown as {requestAnimationFrame: unknown}).requestAnimationFrame = (callback: FrameRequestCallback) => {
    frames.set(++frameId, callback);
    return frameId;
  };
  (globalThis as unknown as {cancelAnimationFrame: unknown}).cancelAnimationFrame = (id: number) => {
    frames.delete(id);
  };

  const signature = ref('0');
  let scroll!: ReturnType<typeof useStreamStickyScroll>;
  const renderer = createRenderer({
    createComment: () => ({}), insert() {}, remove() {}, parentNode: () => null,
    nextSibling: () => null, createElement: () => ({}), createText: () => ({}),
    setText() {}, setElementText() {}, patchProp() {},
  });
  const app = renderer.createApp({
    setup() {
      scroll = useStreamStickyScroll({
        streamSignature: () => signature.value,
        boxIds: () => ['details'],
        ...extraOptions,
      });
      return () => null;
    },
  });
  app.mount({});

  t.after(() => {
    app.unmount();
    if (previousRaf) Object.defineProperty(globalThis, 'requestAnimationFrame', previousRaf);
    else delete (globalThis as unknown as Record<string, unknown>).requestAnimationFrame;
    if (previousCancel) Object.defineProperty(globalThis, 'cancelAnimationFrame', previousCancel);
    else delete (globalThis as unknown as Record<string, unknown>).cancelAnimationFrame;
  });

  return {
    api: () => scroll,
    signature,
    /** 跑完一轮 watch(flush: 'post') + 一帧 rAF 的贴底调度。 */
    async flush() {
      await nextTick();
      const pending = [...frames.values()];
      frames.clear();
      pending.forEach(callback => callback(0));
      await nextTick();
    },
  };
}

test('流式增量继续贴底，用户展开详情后暂停跟随，滚回底部恢复', async t => {
  const host = mountHost(t);
  const box: FakeBox = {scrollTop: 0, scrollHeight: 900, clientHeight: 300};
  host.api().setBoxRef('details', box);
  await host.flush();
  assert.equal(box.scrollTop, 600, '首次挂载必须贴底（首个分片落地时 scrollTop 还是 0）');

  box.scrollHeight = 1300;
  host.signature.value = '1';
  await host.flush();
  assert.equal(box.scrollTop, 1000, '跟随状态下流式增量继续贴底');

  // 用户点开工具详情：内容变高了，但这是手势不是增量。
  host.api().pauseFollowing('details');
  assert.equal(host.api().isFollowing('details'), false);
  assert.equal(box.scrollTop, 1000, '暂停跟随不能顺手改动当前位置');
  box.scrollHeight = 1700;
  host.signature.value = '2';
  await host.flush();
  assert.equal(box.scrollTop, 1000, '刚展开的详情开头必须留在视野里');

  // 用户自己滚回底部 → 恢复跟随。
  box.scrollTop = 1400;
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), true, '滚回底部即恢复跟随');
  box.scrollHeight = 2000;
  host.signature.value = '3';
  await host.flush();
  assert.equal(box.scrollTop, 1700, '恢复跟随后新增量再次贴底');
});

test('暂停跟随不影响已经贴底的历史内容被重新展开时的定位', async t => {
  const host = mountHost(t);
  const box: FakeBox = {scrollTop: 0, scrollHeight: 500, clientHeight: 500};
  host.api().setBoxRef('details', box);
  await host.flush();
  assert.equal(box.scrollTop, 0, '内容不溢出时不该产生滚动位移');
  host.api().pauseFollowing('details');
  box.scrollHeight = 800;
  host.signature.value = '1';
  await host.flush();
  assert.equal(box.scrollTop, 0, '从顶部开始读的位置不能被抢占');
});

test('HiDPI 亚像素钳制与内容回缩后大段增长，不会误判为用户上滑断开跟随', async t => {
  const host = mountHost(t);
  let clampedTop = 0;
  const box = {
    clientHeight: 300,
    scrollHeight: 900,
    get scrollTop() {
      return clampedTop;
    },
    set scrollTop(value: number) {
      // 模拟 Windows 125% 缩放下浏览器将 scrollTop 亚像素钳制为略小于整数差的值
      clampedTop = Math.min(value, this.scrollHeight - this.clientHeight - 0.8);
    },
  } as FakeBox;

  host.api().setBoxRef('details', box);
  await host.flush();
  assert.equal(box.scrollTop, 599.2);
  assert.equal(host.api().isFollowing('details'), true);

  // 即使在下一帧前收到一次 scroll 事件，亚像素偏差绝不能误断跟随
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), true, '亚像素钳制偏差不应断开跟随');

  // 模拟内容先回缩 40px（scrollTop 随之被钳制到 559.2，仍处于底部附近），随后一次性增长超过 24px 阈值
  box.scrollHeight = 860;
  clampedTop = 559.2;
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), true);

  box.scrollHeight = 940;
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), true, '回缩后 syncTarget 已同步，后续 >24px 增量前触发 scroll 也不得误断跟随');
});

test('lockMinHeight 在流式期间保持内容最小高度底线并屏蔽锚定，结束后释放且宽度变化重置', async t => {
  const live = ref(true);
  const host = mountHost(t, {lockMinHeight: () => live.value});
  let naturalHeight = 520;
  const inner: FakeInner = {
    style: {},
    lastElementChild: null,
    getBoundingClientRect: () => ({height: naturalHeight}),
  };
  const content: FakeContent = {
    style: {minHeight: ''},
    firstElementChild: inner,
  };
  const box: FakeBox = {
    scrollTop: 0,
    scrollHeight: 520,
    clientHeight: 288,
    clientWidth: 600,
    style: {overflowAnchor: ''},
    firstElementChild: content,
  };

  host.api().setBoxRef('details', box);
  await host.flush();
  assert.equal(content.style.minHeight, '520px');
  assert.equal(box.style!.overflowAnchor, 'none');

  // 模拟 Markdown 闭合导致自然高度回缩 30px：minHeight 底线必须保持在 520px
  naturalHeight = 490;
  host.signature.value = '1';
  await host.flush();
  assert.equal(content.style.minHeight, '520px', '流式期间高度回缩不能拉低 minHeight 底线');

  // 暂停跟随后交还原生 overflowAnchor
  host.api().pauseFollowing('details');
  assert.equal(box.style!.overflowAnchor, '', '暂停跟随后必须恢复原生 overflowAnchor');

  // 恢复跟随后再次随新高点抬高底线
  host.api().scrollToBottom('details');
  assert.equal(box.style!.overflowAnchor, 'none');
  naturalHeight = 580;
  host.signature.value = '2';
  await host.flush();
  assert.equal(content.style.minHeight, '580px');

  // 容器宽度变化时底线必须按当前自然高度重算，不被旧窄列宽锁死
  box.clientWidth = 720;
  naturalHeight = 500;
  host.signature.value = '3';
  await host.flush();
  assert.equal(content.style.minHeight, '500px', '容器宽度变化时高度底线必须重置');

  // 流式结束后（即使内容长度不再变）必须立即释放 minHeight 与 overflowAnchor
  live.value = false;
  host.signature.value = 'done';
  await host.flush();
  assert.equal(content.style.minHeight, '', '流式结束后必须清空 minHeight');
  assert.equal(box.style!.overflowAnchor, '', '流式结束后必须清空 overflowAnchor');
});

test('贴底后在 24px 阈值内轻微上滑立即退出跟随，不再被后续更新拉回最底，滑回底后恢复', async t => {
  const host = mountHost(t);
  const box: FakeBox = {scrollTop: 0, scrollHeight: 900, clientHeight: 300};
  host.api().setBoxRef('details', box);
  await host.flush();
  assert.equal(box.scrollTop, 600);
  assert.equal(host.api().isFollowing('details'), true);

  // 轻微上滑 10px（距底 10px <= 24px 阈值）也必须立刻退出跟随
  box.scrollTop = 590;
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), false, '24px 阈值内轻微上滑必须退出跟随');

  // 后续内容变化不得把它拉回最底
  box.scrollHeight = 1100;
  host.signature.value = '1';
  await host.flush();
  assert.equal(box.scrollTop, 590, '退出跟随后新增量不得强行贴底回正');

  // 用户手动滚回底部后再恢复跟随
  box.scrollTop = 800;
  host.api().handleScroll('details', {target: box} as unknown as Event);
  assert.equal(host.api().isFollowing('details'), true, '滑回底部后应恢复跟随');
});
