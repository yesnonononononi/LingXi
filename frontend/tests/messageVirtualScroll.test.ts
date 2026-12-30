import test from 'node:test';
import assert from 'node:assert/strict';
import {createRenderer, nextTick, ref, shallowRef} from 'vue';
import type {ChatMessage} from '../src/types/chat';
import {DEFAULT_ROW_HEIGHT_PX, MESSAGE_ROW_GAP_PX} from '../src/views/chat/messageWindow';
import {useVirtualScroll} from '../src/composables/useVirtualScroll';
import {useMessageVirtualScroll, type VirtualMessageScrollOptions} from '../src/views/chat/useMessageVirtualScroll';

function makeMessage(id: string): ChatMessage {
  return {
    id,
    role: 'assistant',
    content: id,
    timestamp: 1,
  };
}

interface FakeSlotConfig {
  key: string;
  height: number;
}

/**
 * 轻量假滚动容器：按当前 plan 的 topSpacer + 已渲染行槽 + bottomSpacer 实时推导
 * getBoundingClientRect() 与 scrollHeight，用来验证真实的状态机补偿行为。
 */
function createFakeScrollWorld(initialHeight = 400) {
  const rowHeights = new Map<string, number>();
  let planRef: {value: {start: number; end: number; topSpacer: number; bottomSpacer: number}} | null = null;
  let keysRef: {value: string[]} | null = null;
  let scrollTopValue = 0;

  const clientHeight = initialHeight;
  const listWidth = 720;

  const getSlotConfigs = (): FakeSlotConfig[] => {
    if (!planRef || !keysRef) return [];
    const keys = keysRef.value;
    const {start, end} = planRef.value;
    const out: FakeSlotConfig[] = [];
    for (let i = start; i < end && i < keys.length; i++) {
      const key = keys[i];
      out.push({key, height: rowHeights.get(key) ?? DEFAULT_ROW_HEIGHT_PX});
    }
    return out;
  };

  const computeListHeight = (): number => {
    if (!planRef) return 0;
    let total = planRef.value.topSpacer + planRef.value.bottomSpacer;
    for (const slot of getSlotConfigs()) {
      total += slot.height + MESSAGE_ROW_GAP_PX;
    }
    return total;
  };

  const listEl = {
    get clientWidth() {
      return listWidth;
    },
    getBoundingClientRect() {
      const top = -scrollTopValue;
      const height = computeListHeight();
      return {top, bottom: top + height, height, left: 0, right: listWidth, width: listWidth};
    },
    querySelectorAll() {
      if (!planRef) return [];
      let cursor = -scrollTopValue + planRef.value.topSpacer;
      return getSlotConfigs().map(slot => {
        const top = cursor;
        const bottom = top + slot.height;
        cursor += slot.height + MESSAGE_ROW_GAP_PX;
        return {
          dataset: {messageId: slot.key},
          getBoundingClientRect() {
            return {top, bottom, height: slot.height, left: 0, right: listWidth, width: listWidth};
          },
        };
      });
    },
  };

  const containerEl = {
    clientHeight,
    clientWidth: listWidth,
    get scrollTop() {
      return scrollTopValue;
    },
    set scrollTop(value: number) {
      const maxScroll = Math.max(0, computeListHeight() - clientHeight);
      scrollTopValue = Math.max(0, Math.min(maxScroll, value));
    },
    get scrollHeight() {
      return computeListHeight();
    },
    getBoundingClientRect() {
      return {top: 0, bottom: clientHeight, height: clientHeight, left: 0, right: listWidth, width: listWidth};
    },
  };

  const getSlotRectTop = (key: string): number | null => {
    const node = listEl.querySelectorAll().find(item => item.dataset.messageId === key);
    return node ? node.getBoundingClientRect().top : null;
  };

  return {
    rowHeights,
    containerEl,
    listEl,
    bind(plan: {value: {start: number; end: number; topSpacer: number; bottomSpacer: number}}, keys: {value: string[]}) {
      planRef = plan;
      keysRef = keys;
    },
    setRawScrollTop(value: number) {
      scrollTopValue = value;
    },
    getSlotRectTop,
  };
}

function mountVirtualScroll(
  t: test.TestContext,
  initialMessages: ChatMessage[],
  opts?: {
    containerHeight?: number;
    followBottom?: boolean | undefined;
    suspended?: boolean;
  },
) {
  const observers: Array<{callback: () => void; targets: Set<unknown>}> = [];
  const frames = new Map<number, () => void>();
  let frameId = 0;

  const savedKeys = ['ResizeObserver', 'requestAnimationFrame', 'cancelAnimationFrame'] as const;
  const savedDescriptors = savedKeys.map(key => Object.getOwnPropertyDescriptor(globalThis, key));
  (globalThis as Record<string, unknown>).requestAnimationFrame = (cb: () => void) => {
    frames.set(++frameId, cb);
    return frameId;
  };
  (globalThis as Record<string, unknown>).cancelAnimationFrame = (id: number) => {
    frames.delete(id);
  };
  (globalThis as Record<string, unknown>).ResizeObserver = class {
    targets = new Set<unknown>();
    callback: () => void;
    constructor(callback: () => void) {
      this.callback = callback;
      observers.push(this);
    }
    observe(target: unknown) {
      this.targets.add(target);
    }
    disconnect() {
      this.targets.clear();
    }
  };

  const world = createFakeScrollWorld(opts?.containerHeight ?? 400);
  const messages = ref<ChatMessage[]>(initialMessages);
  const sessionId = ref<string>('s1');
  const suspended = ref<boolean>(opts?.suspended ?? false);
  const followBottom = ref<boolean | undefined>(opts?.followBottom);
  const containerRef = shallowRef<HTMLElement | null>(world.containerEl as unknown as HTMLElement);
  const listRef = shallowRef<HTMLElement | null>(world.listEl as unknown as HTMLElement);

  let api!: ReturnType<typeof useMessageVirtualScroll>;
  const renderer = createRenderer({
    createComment: () => ({}),
    insert() {},
    remove() {},
    parentNode: () => null,
    nextSibling: () => null,
    createElement: () => ({}),
    createText: () => ({}),
    setText() {},
    setElementText() {},
    patchProp() {},
  });

  const app = renderer.createApp({
    setup() {
      const options: VirtualMessageScrollOptions = {
        messages: () => messages.value,
        sessionId: () => sessionId.value,
        container: () => containerRef.value,
        list: () => listRef.value,
        suspended: () => suspended.value,
        followBottom: () => followBottom.value,
      };
      api = useMessageVirtualScroll(options);
      world.bind(api.plan, api.slotKeys);
      return () => null;
    },
  });
  app.mount({});

  t.after(() => {
    app.unmount();
    savedKeys.forEach((key, index) => {
      const desc = savedDescriptors[index];
      if (desc) Object.defineProperty(globalThis, key, desc);
      else delete (globalThis as Record<string, unknown>)[key];
    });
  });

  const flushFrames = async (rounds = 10) => {
    for (let i = 0; i < rounds; i++) {
      await nextTick();
      if (frames.size === 0) break;
      const pending = [...frames.values()];
      frames.clear();
      pending.forEach(cb => cb());
    }
    await nextTick();
  };

  const triggerResize = () => {
    for (const observer of observers) {
      observer.callback();
    }
  };

  return {
    api,
    world,
    messages,
    sessionId,
    suspended,
    followBottom,
    frames,
    flushFrames,
    triggerResize,
  };
}

test('前置插入历史时即使前置行实测高度远大于估算值，锚点仍被精确钉回原视口坐标', async t => {
  const initial = Array.from({length: 20}, (_, i) => makeMessage(`old-${i}`));
  const ctx = mountVirtualScroll(t, initial, {followBottom: false});
  await ctx.flushFrames();

  // 将视口停在 old-2（距离视口顶约 24px）
  const old2Offset = 2 * (DEFAULT_ROW_HEIGHT_PX + MESSAGE_ROW_GAP_PX);
  ctx.world.containerEl.scrollTop = old2Offset - 24;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  const anchorTopBefore = ctx.world.getSlotRectTop('old-2');
  assert.equal(anchorTopBefore, 24);

  // 前置插入 5 条历史，且它们实际高度都是 300px（远高于兜底 120px）
  const prepended = Array.from({length: 5}, (_, i) => makeMessage(`new-${i}`));
  for (const msg of prepended) ctx.world.rowHeights.set(msg.id, 300);
  ctx.messages.value = [...prepended, ...initial];
  await ctx.flushFrames();

  // 再经历一次真实对账（量到前置行真实高度后），old-2 必须仍停在视口顶 24px
  ctx.api.sync();
  await ctx.flushFrames();
  assert.equal(ctx.world.getSlotRectTop('old-2'), anchorTopBefore, '前置行真实高度变化后原锚点不得漂移');
});

test('短页前置插入历史时不会被 sticky 误踢回底部', async t => {
  // 2 条消息总高 264px，视口 200px：用户滚动到顶部 scrollTop=0 时距底 64px <= 96px
  // （旧实现会命中 nearBottom 误判为 sticky 并踢到 maxScroll），但 m0 后仍有足够内容钉在 0px。
  const initial = [makeMessage('m0'), makeMessage('m1')];
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 200});
  await ctx.flushFrames();
  ctx.world.containerEl.scrollTop = 0;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.equal(ctx.world.containerEl.scrollTop, 0);

  // 前置插入 10 条历史后用户仍在读 m0，绝不能被 sticky 踢到 maxScroll
  const prepended = Array.from({length: 10}, (_, i) => makeMessage(`p-${i}`));
  ctx.messages.value = [...prepended, ...initial];
  await ctx.flushFrames();

  const maxScroll = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  assert.ok(ctx.world.containerEl.scrollTop < maxScroll, '短页前置加载历史绝不能把用户踢到最底部');
  assert.equal(ctx.world.getSlotRectTop('m0'), 0, '原首条消息 m0 应仍钉在视口顶部');
});

test('followBottom 为 false 时即使距底小于 96px，窗口变动也不把用户拽回底部', async t => {
  const initial = Array.from({length: 20}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {followBottom: false});
  await ctx.flushFrames();

  // 停在距底 40px（<= 96px 阈值），但宿主已关闭自动吸底
  const maxScroll = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  ctx.world.containerEl.scrollTop = maxScroll - 40;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  const scrollTopBefore = ctx.world.containerEl.scrollTop;

  // 追加一条新消息，不能被强制滚到底部
  ctx.messages.value = [...initial, makeMessage('m-20')];
  await ctx.flushFrames();
  assert.equal(ctx.world.containerEl.scrollTop, scrollTopBefore, '宿主关闭跟随时不能擅自贴底');
});

test('captureAnchor 忽略视口下方空白占位外的远处消息', async t => {
  const initial = Array.from({length: 40}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: false});
  await ctx.flushFrames();

  // 先切到底部窗口（此时渲染的是末尾几条，m-0..m-20 不在 DOM 中）
  ctx.world.containerEl.scrollTop = ctx.world.containerEl.scrollHeight - 400;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.ok(ctx.api.plan.value.start > 10);

  // 直接瞬移回 scrollTop = 0（此时旧 DOM 消息全部落在视口下方数千像素之外）
  ctx.world.setRawScrollTop(0);
  ctx.api.handleScroll();
  await ctx.flushFrames();

  assert.equal(ctx.api.plan.value.start, 0, '跳回顶部空白占位区后不得锚住下方远处节点，应切回顶部窗口');
  assert.equal(ctx.world.containerEl.scrollTop, 0);
});

test('自身补偿写入 scrollTop 触发 handleScroll 返回 true，不冒泡宿主且不绕过补算上限', async t => {
  const initial = Array.from({length: 20}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {followBottom: true});
  await ctx.flushFrames();

  // 触发贴底补偿：构造底部估算偏差，让 writeScrollTop 写入新位置
  ctx.world.containerEl.scrollTop = 0;
  ctx.world.rowHeights.set('m-19', 400);
  ctx.api.sync();
  await nextTick();
  assert.ok(ctx.world.containerEl.scrollTop > 0, '自身补偿应已更新 scrollTop');

  // 模拟紧随其后的自身 scroll 事件：必须返回 true（拦截冒泡）
  assert.equal(ctx.api.handleScroll(), true, '自身补偿触发的 scroll 事件必须被识别并拦截');

  // 模拟用户真实滚回顶部：必须返回 false（正常冒泡）
  ctx.world.containerEl.scrollTop = 0;
  assert.equal(ctx.api.handleScroll(), false, '真实用户滚动必须返回 false 透传给宿主');

  // 模拟 ResizeObserver 连续触发：不会无限重置 passes，最多调度一轮（帧队列有界）
  for (let i = 0; i < 20; i++) {
    ctx.world.rowHeights.set('m-19', 400 + (i % 2 === 0 ? 50 : 0));
    ctx.triggerResize();
    await ctx.flushFrames(1);
  }
  // 没有死循环挂死且队列为空说明收敛可控
  assert.equal(ctx.frames.size, 0);
});

test('suspended 期间不算窗口，解除后若 followBottom 为 true 直接切出底部窗口不闪现顶部', async t => {
  const initial = Array.from({length: 30}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {
    containerHeight: 400,
    followBottom: true,
    suspended: true,
  });
  await ctx.flushFrames();

  // 加载遮蔽期间窗口保持零窗口，不会算出 [0..10]
  assert.deepEqual(ctx.api.plan.value, {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0});

  // 解除遮蔽后直接切到底部窗口
  ctx.suspended.value = false;
  await ctx.flushFrames();
  assert.equal(ctx.api.plan.value.end, 30, '解除加载后应直接切出包含末条消息的底部窗口');
  assert.ok(ctx.api.plan.value.start > 0, '长会话贴底加载不应闪现顶部第 0 条');
});

test('followBottom 为 true 时，用户贴底轻微上滑触发 handleScroll 不得被拉回最底', async t => {
  const initial = Array.from({length: 20}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: true});
  await ctx.flushFrames();

  const maxScroll = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  assert.equal(ctx.world.containerEl.scrollTop, maxScroll);

  // 模拟正文已结束但 followBottom 仍为 true 时，用户贴底轻微向上滚 24px（未越过 96px 阈值）
  const targetTop = maxScroll - 24;
  ctx.world.containerEl.scrollTop = targetTop;
  assert.equal(ctx.api.handleScroll(), false);
  await ctx.flushFrames();

  assert.equal(ctx.world.containerEl.scrollTop, targetTop, '用户轻微上滑不得被虚拟滚动的贴底逻辑弹回最底');
});

test('流式增长期间经 scrollToBottom 程序吸底后，handleScroll 识别为自身滚动且不得反向拉低 scrollTop', async t => {
  const initial = Array.from({length: 25}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: true});
  await ctx.flushFrames();

  let prevScrollTop = ctx.world.containerEl.scrollTop;
  // 模拟流式正文连续多拍增高（跨越窗口边界推进 start / topSpacer）
  for (let step = 1; step <= 8; step++) {
    ctx.world.rowHeights.set('m-24', 120 + step * 36);
    ctx.api.scrollToBottom();
    // 紧随其后的原生 scroll 事件必须被识别为程序自身写入，不走 sync(true) + restoreAnchor
    assert.equal(ctx.api.handleScroll(), true, 'scrollToBottom 触发的 scroll 事件必须识别为程序滚动');
    await ctx.flushFrames();
    assert.ok(
      ctx.world.containerEl.scrollTop >= prevScrollTop,
      `流式持续增高期间 scrollTop 不得反向回落（step=${step}, prev=${prevScrollTop}, curr=${ctx.world.containerEl.scrollTop}）`,
    );
    prevScrollTop = ctx.world.containerEl.scrollTop;
  }
});

test('scrollToMessage 把视口外的目标消息切进窗口并对齐到视口 25% 处', async t => {
  const initial = Array.from({length: 60}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: true});
  await ctx.flushFrames();
  assert.ok(ctx.api.plan.value.start > 10, '初始停在底部窗口时目标消息尚未挂载');

  assert.equal(ctx.api.scrollToMessage('m-10'), true, '命中消息存在时必须返回 true');
  await ctx.flushFrames();
  await nextTick();
  await nextTick();

  assert.ok(
    ctx.api.plan.value.start <= 10 && ctx.api.plan.value.end > 10,
    '定位后目标槽必须落在渲染窗口内，否则两拍对齐无从收敛',
  );
  assert.equal(ctx.world.getSlotRectTop('m-10'), 100, '目标消息应对齐到视口顶 25%（400px * 0.25）');

  assert.equal(ctx.api.scrollToMessage('不存在的消息'), false, '不在消息序列里的 ID 必须明确返回 false');
});

test('视口上方已挂载行异步增高且窗口计划不变时，ResizeObserver 仍能把锚点精确钉回原视口坐标', async t => {
  const initial = Array.from({length: 40}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: false});
  await ctx.flushFrames();

  // 将 m-20 滚到视口顶部（top = 0），此时 m-19 已挂载在视口上方缓冲区内
  const m20Offset = 20 * (DEFAULT_ROW_HEIGHT_PX + MESSAGE_ROW_GAP_PX);
  ctx.world.containerEl.scrollTop = m20Offset;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.equal(ctx.world.getSlotRectTop('m-20'), 0);
  const planBefore = {...ctx.api.plan.value};
  assert.ok(planBefore.start <= 19 && planBefore.end > 20, 'm-19 与 m-20 应均处于已挂载区间内');

  // 模拟视口上方已挂载行 m-19 异步增高：增量刻意压到窗口边界不动（40px < 行距量级），
  // 这时窗口计划不变，补偿只能由「锚点上方行高变化」这一条驱动。
  const grownPx = 40;
  ctx.world.rowHeights.set('m-19', DEFAULT_ROW_HEIGHT_PX + grownPx);
  ctx.triggerResize();
  await ctx.flushFrames();

  assert.deepEqual(ctx.api.plan.value, planBefore, '该用例必须停在窗口计划不变的分支上，否则测不到锚点上方行高变化');
  assert.equal(ctx.world.getSlotRectTop('m-20'), 0, '上方已挂载行异步增高后，当前阅读锚点 m-20 不得被推偏');
  assert.equal(ctx.world.containerEl.scrollTop, m20Offset + grownPx, 'scrollTop 必须按上方增量精确补偿');

  // 对照：视口下方已挂载行 m-22 异步增高，不应改变 scrollTop 或推偏 m-20
  const scrollTopBeforeBelow = ctx.world.containerEl.scrollTop;
  ctx.world.rowHeights.set('m-22', DEFAULT_ROW_HEIGHT_PX + 400);
  ctx.triggerResize();
  await ctx.flushFrames();

  assert.equal(ctx.world.getSlotRectTop('m-20'), 0, '视口下方行增高不得影响当前锚点位置');
  assert.equal(ctx.world.containerEl.scrollTop, scrollTopBeforeBelow, '视口下方行增高不得改写 scrollTop');
});

test('进入 sticky 吸底后清除旧 lastAnchor，避免后续退出吸底时把视口拽回历史位置', async t => {
  const initial = Array.from({length: 30}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: false});
  await ctx.flushFrames();

  // 先上翻停在 m-5，记录旧 lastAnchor
  const m5Offset = 5 * (DEFAULT_ROW_HEIGHT_PX + MESSAGE_ROW_GAP_PX);
  ctx.world.containerEl.scrollTop = m5Offset;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.equal(ctx.world.getSlotRectTop('m-5'), 0);

  // 恢复吸底跟随并滚到底部
  ctx.followBottom.value = true;
  ctx.api.scrollToBottom();
  await ctx.flushFrames();
  const bottomScrollTop = ctx.world.containerEl.scrollTop;
  assert.ok(bottomScrollTop > m5Offset + 1000, '应已停在底部区域');

  // 退出吸底（无用户滚动）后触发一次 ResizeObserver，不得被旧的 m-5 锚点拽回顶部
  ctx.followBottom.value = false;
  ctx.triggerResize();
  await ctx.flushFrames();
  assert.equal(ctx.world.containerEl.scrollTop, bottomScrollTop, '退出吸底后不得沿用吸底前的旧锚点把视口拽回历史位置');
});

test('useVirtualScroll 低于 minVirtualizeCount 阈值时保持 ready=false 直出全部条目', async t => {
  const items = shallowRef(Array.from({length: 12}, (_, i) => ({id: `r-${i}`})));
  let api!: ReturnType<typeof useVirtualScroll<{id: string}>>;

  const renderer = createRenderer({
    createElement: () => ({}),
    createText: () => ({}),
    createComment: () => ({}),
    setText() {},
    setElementText() {},
    parentNode: () => null,
    nextSibling: () => null,
    patchProp() {},
    insert() {},
    remove() {},
  });
  const app = renderer.createApp({
    setup() {
      api = useVirtualScroll({
        items: () => items.value,
        getKey: item => item.id,
        container: () => null,
        list: () => null,
        minVirtualizeCount: 30,
        initialViewHeight: 480,
        fallbackRowHeight: 28,
        rowGap: 4,
        overscan: 240,
      });
      return () => null;
    },
  });
  app.mount({});
  t.after(() => app.unmount());

  assert.equal(api.ready.value, false, '小于阈值 30 时必须保持直出，避免小列表多余包裹');
  assert.equal(api.visibleEntries.value.length, 12);
});

test('useVirtualScroll 达到阈值且容器 clientHeight=0 时按 initialViewHeight 首帧同步切片', async t => {
  const items = shallowRef(Array.from({length: 100}, (_, i) => ({id: `r-${i}`})));
  let api!: ReturnType<typeof useVirtualScroll<{id: string}>>;

  const renderer = createRenderer({
    createElement: () => ({}),
    createText: () => ({}),
    createComment: () => ({}),
    setText() {},
    setElementText() {},
    parentNode: () => null,
    nextSibling: () => null,
    patchProp() {},
    insert() {},
    remove() {},
  });
  const app = renderer.createApp({
    setup() {
      api = useVirtualScroll({
        items: () => items.value,
        getKey: item => item.id,
        // 模拟 CollapseTransition 展开第 0 帧：容器已挂但 clientHeight 仍为 0
        container: () => ({clientHeight: 0, scrollHeight: 0, scrollTop: 0} as unknown as HTMLElement),
        list: () => ({clientWidth: 640} as unknown as HTMLElement),
        minVirtualizeCount: 30,
        initialViewHeight: 480,
        fallbackRowHeight: 28,
        rowGap: 4,
        overscan: 240,
      });
      return () => null;
    },
  });
  app.mount({});
  t.after(() => app.unmount());

  assert.equal(api.ready.value, true, '大列表首帧必须立刻进入窗口化，不能全量挂载 100 行');
  assert.ok(
    api.visibleEntries.value.length > 0 && api.visibleEntries.value.length < 30,
    `首帧仅应挂载视口 + overscan 行数，实际挂载 ${api.visibleEntries.value.length}`,
  );
  assert.ok(api.plan.value.bottomSpacer > 0, '剩余未挂载行必须由 bottomSpacer 撑起总高');
});

test('贴底流式跟随期间末条消息轻微回缩被浏览器钳制 scrollTop，不误判为用户上滑（scroll 先于或晚于 scrollToBottom）', async t => {
  const initial = Array.from({length: 25}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: true});
  await ctx.flushFrames();

  // 先让末条消息流式增高并完成吸底
  ctx.world.rowHeights.set('m-24', 260);
  ctx.api.scrollToBottom();
  assert.equal(ctx.api.handleScroll(), true);
  await ctx.flushFrames();
  const peakMaxScroll = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  assert.equal(ctx.world.containerEl.scrollTop, peakMaxScroll);

  // 场景 A：语法闭合导致末条消息回缩 24px，浏览器同步把 scrollTop 钳制到新底边并先派发 scroll
  ctx.world.rowHeights.set('m-24', 236);
  const clampedA = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  ctx.world.setRawScrollTop(clampedA);
  assert.equal(
    ctx.api.handleScroll(),
    true,
    '贴底布局回缩引起的 scrollTop 钳制必须识别并拦截，不得误判为用户上滑或透传宿主切断吸底',
  );
  await ctx.flushFrames();
  assert.equal(ctx.world.containerEl.scrollTop, clampedA, '收缩后仍应贴在新底边');

  // 场景 B：再次增高后回缩 24px，但 ResizeObserver / scrollToBottom 先于原生 scroll 执行
  ctx.world.rowHeights.set('m-24', 280);
  ctx.api.scrollToBottom();
  assert.equal(ctx.api.handleScroll(), true);
  await ctx.flushFrames();

  ctx.world.rowHeights.set('m-24', 256);
  const clampedB = ctx.world.containerEl.scrollHeight - ctx.world.containerEl.clientHeight;
  ctx.world.setRawScrollTop(clampedB);
  ctx.api.scrollToBottom();
  assert.equal(
    ctx.api.handleScroll(),
    true,
    'scrollToBottom 先于钳制 scroll 到达时，随后的原生 scroll 仍必须识别为程序/布局自身滚动',
  );
  await ctx.flushFrames();

  // 对照：随后用户真正向上滚动 24px，绝不能被吞掉
  const userTarget = clampedB - 24;
  ctx.world.containerEl.scrollTop = userTarget;
  assert.equal(ctx.api.handleScroll(), false, '用户真实上滑必须返回 false 透传给宿主');
  await ctx.flushFrames();
  assert.equal(ctx.world.containerEl.scrollTop, userTarget, '用户真实上滑后不得被拉回底部');
});

test('上方已挂载行异步增高时 ResizeObserver 在绘制前同步补齐 scrollTop，不留单帧错位闪烁', async t => {
  const initial = Array.from({length: 40}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: false});
  await ctx.flushFrames();

  const m20Offset = 20 * (DEFAULT_ROW_HEIGHT_PX + MESSAGE_ROW_GAP_PX);
  ctx.world.containerEl.scrollTop = m20Offset;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.equal(ctx.world.getSlotRectTop('m-20'), 0);

  // 模拟 m-19 内部 Mermaid / 本地图片异步渲染完成增高 480px
  const grownPx = 480;
  ctx.world.rowHeights.set('m-19', DEFAULT_ROW_HEIGHT_PX + grownPx);
  assert.equal(ctx.world.getSlotRectTop('m-20'), grownPx, '前置条件：ResizeObserver 触发前锚点被顶偏');

  // 关键断言：仅触发 ResizeObserver + 同帧微任务（不冲刷 requestAnimationFrame），
  // 锚点须在当前帧绘制前归位，不暴露单帧错位闪烁。
  ctx.triggerResize();
  await nextTick();
  assert.equal(
    ctx.world.getSlotRectTop('m-20'),
    0,
    'ResizeObserver 必须在当前帧绘制前补偿 scrollTop，不得推迟到下一帧 rAF 暴露单帧闪烁',
  );
  assert.equal(ctx.world.containerEl.scrollTop, m20Offset + grownPx);
});

test('连续上滑时原生 scroll 抢在 ResizeObserver 之前到达，仍能扣除上方异步增高不丢失补偿', async t => {
  const initial = Array.from({length: 40}, (_, i) => makeMessage(`m-${i}`));
  const ctx = mountVirtualScroll(t, initial, {containerHeight: 400, followBottom: false});
  await ctx.flushFrames();

  const m20Offset = 20 * (DEFAULT_ROW_HEIGHT_PX + MESSAGE_ROW_GAP_PX);
  ctx.world.containerEl.scrollTop = m20Offset;
  ctx.api.handleScroll();
  await ctx.flushFrames();
  assert.equal(ctx.world.getSlotRectTop('m-20'), 0);

  // 模拟两件事落在同一帧：m-19 异步增高 480px，同时用户滚轮向上滚动 40px，且原生 scroll 先于 ResizeObserver 触发
  const grownPx = 480;
  const wheelUpPx = 40;
  ctx.world.rowHeights.set('m-19', DEFAULT_ROW_HEIGHT_PX + grownPx);
  ctx.world.containerEl.scrollTop = m20Offset - wheelUpPx;

  // 不触发 ResizeObserver，直接进入 handleScroll
  ctx.api.handleScroll();
  await nextTick();

  // m-20 应只体现用户上滑的 +40px，不能混入 m-19 增高导致的 +480px 跳动
  assert.equal(
    ctx.world.getSlotRectTop('m-20'),
    wheelUpPx,
    '原生 scroll 抢在 ResizeObserver 之前到达时，必须扣除上方已测行的高度增量，不得被错位坐标覆盖 lastAnchor',
  );
  assert.equal(ctx.world.containerEl.scrollTop, m20Offset - wheelUpPx + grownPx);
});

test('在末条助手气泡前插入补充要求时，窗口在渲染前同步更新，不卸载既有气泡也不丢失其展开状态', async t => {
  const {defineComponent, h, onBeforeUnmount, onMounted} = await import('vue');

  const observers: Array<{callback: () => void; targets: Set<unknown>}> = [];
  const frames = new Map<number, () => void>();
  let frameId = 0;

  const savedKeys = ['ResizeObserver', 'requestAnimationFrame', 'cancelAnimationFrame'] as const;
  const savedDescriptors = savedKeys.map(key => Object.getOwnPropertyDescriptor(globalThis, key));
  (globalThis as Record<string, unknown>).requestAnimationFrame = (cb: () => void) => {
    frames.set(++frameId, cb);
    return frameId;
  };
  (globalThis as Record<string, unknown>).cancelAnimationFrame = (id: number) => {
    frames.delete(id);
  };
  (globalThis as Record<string, unknown>).ResizeObserver = class {
    targets = new Set<unknown>();
    callback: () => void;
    constructor(callback: () => void) {
      this.callback = callback;
      observers.push(this);
    }
    observe(target: unknown) {
      this.targets.add(target);
    }
    disconnect() {
      this.targets.clear();
    }
  };

  const world = createFakeScrollWorld(400);
  const messages = ref<ChatMessage[]>([
    {id: 'user-s1-turn-1', role: 'user', content: '原提问', timestamp: 1, turnId: '1'},
    {id: 'bubble-s1-1', role: 'assistant', content: '', timestamp: 2, turnId: '1'},
  ]);
  const sessionId = ref<string>('s1');
  const containerRef = shallowRef<HTMLElement | null>(world.containerEl as unknown as HTMLElement);
  const listRef = shallowRef<HTMLElement | null>(world.listEl as unknown as HTMLElement);

  const mountedCounts = new Map<string, number>();
  const unmountedCounts = new Map<string, number>();
  const expandedState = new Map<string, ReturnType<typeof ref<boolean>>>();

  // 模拟带本地折叠状态的 ChatMessageItem + ChatProcessSegment
  const StatefulRow = defineComponent({
    props: {messageId: {type: String, required: true}},
    setup(props) {
      const expanded = ref(false);
      expandedState.set(props.messageId, expanded);
      onMounted(() => {
        mountedCounts.set(props.messageId, (mountedCounts.get(props.messageId) ?? 0) + 1);
      });
      onBeforeUnmount(() => {
        unmountedCounts.set(props.messageId, (unmountedCounts.get(props.messageId) ?? 0) + 1);
      });
      return () => h('div', {'data-row': props.messageId, 'data-expanded': String(expanded.value)});
    },
  });

  let api!: ReturnType<typeof useMessageVirtualScroll>;
  const renderer = createRenderer({
    createComment: () => ({}),
    insert() {},
    remove() {},
    parentNode: () => null,
    nextSibling: () => null,
    createElement: () => ({}),
    createText: () => ({}),
    setText() {},
    setElementText() {},
    patchProp() {},
  });

  const app = renderer.createApp({
    setup() {
      api = useMessageVirtualScroll({
        messages: () => messages.value,
        sessionId: () => sessionId.value,
        container: () => containerRef.value,
        list: () => listRef.value,
        followBottom: () => true,
      });
      world.bind(api.plan, api.slotKeys);
      return () => {
        const list = messages.value;
        const keys = api.slotKeys.value;
        const visible = !api.ready.value
          ? list.map((message, index) => ({message, index, key: keys[index]}))
          : list.slice(
            Math.min(Math.max(api.plan.value.start, 0), list.length),
            Math.min(Math.max(api.plan.value.end, Math.min(Math.max(api.plan.value.start, 0), list.length)), list.length),
          ).map((message, offset) => {
            const start = Math.min(Math.max(api.plan.value.start, 0), list.length);
            return {message, index: start + offset, key: keys[start + offset]};
          });
        return h('div', visible.map(entry => h(StatefulRow, {key: entry.key, messageId: entry.key})));
      };
    },
  });
  app.mount({});

  t.after(() => {
    app.unmount();
    savedKeys.forEach((key, index) => {
      const desc = savedDescriptors[index];
      if (desc) Object.defineProperty(globalThis, key, desc);
      else delete (globalThis as Record<string, unknown>)[key];
    });
  });

  await nextTick();
  await nextTick();
  assert.equal(api.ready.value, true);
  assert.deepEqual({start: api.plan.value.start, end: api.plan.value.end}, {start: 0, end: 2});

  // 用户手动展开助手气泡内的过程段
  expandedState.get('bubble-s1-1')!.value = true;
  assert.equal(mountedCounts.get('bubble-s1-1'), 1);
  assert.equal(unmountedCounts.get('bubble-s1-1') ?? 0, 0);

  // 发送补充要求：upsertResumeSupplements 在助手气泡前原地 splice 一条补充消息
  messages.value.splice(1, 0, {
    id: 'user-s1-message-999',
    serverMessageId: '999',
    role: 'user',
    turnId: '1',
    content: '直接按系统提示词中的语法输出就行了',
    isResumeSupplement: true,
    timestamp: 3,
  });
  await nextTick();
  await nextTick();

  assert.equal(
    unmountedCounts.get('bubble-s1-1') ?? 0,
    0,
    '在助手气泡前插入补充要求时，不得因旧渲染窗口越界而短暂卸载助手气泡',
  );
  assert.equal(mountedCounts.get('bubble-s1-1'), 1, '助手气泡应保持同一组件实例');
  assert.equal(
    expandedState.get('bubble-s1-1')?.value,
    true,
    '助手气泡内的过程展开态在插入补充要求后必须保留',
  );
  assert.equal(api.plan.value.end, 3);

  // 切换会话（resetKey 变化）时，仍必须干净卸载旧会话节点并切到新会话窗口
  sessionId.value = 's2';
  messages.value = [
    {id: 'user-s2-turn-2', role: 'user', content: '新会话', timestamp: 4, turnId: '2'},
  ];
  await nextTick();
  await nextTick();
  assert.equal(unmountedCounts.get('bubble-s1-1'), 1, '切换会话后旧气泡应正常卸载');
  assert.equal(mountedCounts.get('user-s2-turn-2'), 1, '新会话气泡应正常挂载');
});
