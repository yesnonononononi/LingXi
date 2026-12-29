import test, {after} from 'node:test';
import assert from 'node:assert/strict';
import {
  cleanupMutantTemp,
  importMutantModule,
  readMutationFlag,
  type MutationTable,
} from './support/mutantSource';

/**
 * 消息列表窗口化的纯几何用例。
 *
 * <p>这里锁的是「算错了就会跳屏」的核心算术：窗口切片、槽键稳定分配、新坐标系锚定与贴底切片。
 * 变异表里的每一条都是这些算式真实会犯的错，用例必须能把它们判红。</p>
 */

import {MESSAGE_ROW_GAP_PX, messageSlotKeys as adapterMessageSlotKeys, computeWindowPlan as adapterComputeWindowPlan} from '../src/views/chat/messageWindow';

const MODULE_PATH = 'src/utils/virtualWindow.ts';

const MUTATIONS: MutationTable = {
  'slot-key-duplicate-collapses': source =>
    source.replace('if (!taken.has(id)) {', 'if (true) {'),
  'slot-key-fixed-suffix': source =>
    source.replace('while (taken.has(`${id}#${suffix}`)) suffix++;', 'while (false) suffix++;'),
  'slot-key-ignores-identities': source =>
    source.replace('if (!identities) {', 'if (true) {'),
  'row-slot-drops-gap': source =>
    source.replace('(measured !== undefined && measured > 0 ? measured : fallback) + rowGap;',
      '(measured !== undefined && measured > 0 ? measured : fallback);'),
  'window-ignores-anchor': source =>
    source.replace('resolvedViewTop = offsets[anchorIndex] - anchor.top;',
      'resolvedViewTop = viewTop;'),
  'window-ignores-stick-to-bottom': source =>
    source.replace('if (stickToBottom) {', 'if (false) {'),
  'window-drops-anchor-pin': source =>
    source.replace('if (anchorIndex >= 0) {', 'if (false) {'),
};

const MUTATION = readMutationFlag();

const {
  DEFAULT_VIRTUAL_OVERSCAN_PX: DEFAULT_OVERSCAN_PX,
  allocateSlotKeys,
  computeVirtualWindowPlan,
} = await importMutantModule<typeof import('../src/utils/virtualWindow')>(
  MODULE_PATH,
  MUTATION,
  MUTATIONS,
);

const messageSlotKeys = <T extends {id: string}>(
  messages: readonly T[],
  identities?: WeakMap<object, string>,
) => allocateSlotKeys(messages, message => message.id, identities);

const computeWindowPlan = (input: Parameters<typeof adapterComputeWindowPlan>[0]) =>
  computeVirtualWindowPlan({...input, rowGap: MESSAGE_ROW_GAP_PX});

const planMessageWindow = (
  keys: readonly string[],
  heights: ReadonlyMap<string, number>,
  fallback: number,
  viewTop: number,
  viewBottom: number,
  overscan: number = DEFAULT_OVERSCAN_PX,
) => {
  const result = computeWindowPlan({
    keys,
    heights,
    fallback,
    viewHeight: Math.max(0, viewBottom - viewTop),
    viewTop,
    overscan,
  });
  return {
    start: result.start,
    end: result.end,
    topSpacer: result.topSpacer,
    bottomSpacer: result.bottomSpacer,
  };
};

after(() => cleanupMutantTemp());

/** 兜底行高 100 + 行距 12：与下面每条用例的期望一致，改常量必须同步。 */
const SLOT = 100 + MESSAGE_ROW_GAP_PX;
const FALLBACK = 100;

const ids = (count: number): string[] => Array.from({length: count}, (_, index) => `m${index}`);
const noHeights = new Map<string, number>();

test('变异开关必须落在变异表内（打错名字会静默失效，等于没有变异测试）', () => {
  assert.ok(MUTATION === '' || MUTATION in MUTATIONS, `未知变异名：${MUTATION}`);
});

test('视口在顶部：只渲染覆盖视口的行，其余全部落进底部占位', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 0, 200, 0);
  assert.deepEqual(plan, {start: 0, end: 2, topSpacer: 0, bottomSpacer: 10 * SLOT - 2 * SLOT});
});

test('视口滚到中段：两端占位分别等于已滚过与未滚到的高度', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 500, 700, 0);
  assert.deepEqual(plan, {start: 4, end: 7, topSpacer: 4 * SLOT, bottomSpacer: 10 * SLOT - 7 * SLOT});
});

test('实测行高优先于兜底值：更高的行收窄渲染窗口', () => {
  const heights = new Map<string, number>([['m4', 300]]);
  const plan = planMessageWindow(ids(10), heights, FALLBACK, 500, 700, 0);
  // 第 5 行（m4）实测 300 + 行距 12 = 312，独自覆盖 448~760，视口 500~700 落在它里面。
  assert.deepEqual(plan, {start: 4, end: 5, topSpacer: 4 * SLOT, bottomSpacer: 5 * SLOT});
});

test('overscan 把窗口上下各撑出缓冲高度', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 0, 100);
  assert.equal(DEFAULT_OVERSCAN_PX, 600);
  assert.deepEqual(plan, {start: 0, end: 7, topSpacer: 0, bottomSpacer: 10 * SLOT - 7 * SLOT});
});

test('视口比整列还高时全部渲染，两端无占位', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 0, 99_999, 0);
  assert.deepEqual(plan, {start: 0, end: 10, topSpacer: 0, bottomSpacer: 0});
});

test('视口越过最后一行时仍渲染最后一行，不会交出空白面板', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 5_000, 5_100, 0);
  assert.deepEqual(plan, {start: 9, end: 10, topSpacer: 9 * SLOT, bottomSpacer: 0});
});

test('橡皮筋上溢（视口顶为负）与单行列表都不会算出空窗口', () => {
  assert.deepEqual(planMessageWindow(ids(10), noHeights, FALLBACK, -50, 50, 0),
    {start: 0, end: 1, topSpacer: 0, bottomSpacer: 10 * SLOT - SLOT});
  assert.deepEqual(planMessageWindow(ids(1), noHeights, FALLBACK, 0, 600, 0),
    {start: 0, end: 1, topSpacer: 0, bottomSpacer: 0});
});

test('空列表返回零窗口', () => {
  assert.deepEqual(computeWindowPlan({
    keys: [],
    heights: noHeights,
    fallback: FALLBACK,
    viewHeight: 600,
    viewTop: 0,
    overscan: 0,
  }), {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0, totalHeight: 0, resolvedViewTop: 0});
});

test('同 id 不同对象的气泡各拿一个槽键：重复项按出现次序补后缀，不再两行争一格', () => {
  assert.deepEqual(
    messageSlotKeys([{id: 'a'}, {id: 'b'}, {id: 'a'}, {id: 'a'}]),
    ['a', 'b', 'a#2', 'a#3'],
  );
  assert.deepEqual(messageSlotKeys([{id: 'a'}, {id: 'b'}]), ['a', 'b'], '唯一的 id 必须原样返回');
  assert.deepEqual(messageSlotKeys([]), []);
});

test('传入 identities 时跨页前置插入同 id 气泡，既有对象的槽键绝不漂移', () => {
  const identities = new WeakMap<object, string>();
  const oldFirst = {id: 'dup'};
  const oldSecond = {id: 'dup'};
  assert.deepEqual(messageSlotKeys([oldFirst, oldSecond], identities), ['dup', 'dup#2']);

  const prepended = {id: 'dup'};
  assert.deepEqual(
    messageSlotKeys([prepended, oldFirst, oldSecond], identities),
    ['dup#3', 'dup', 'dup#2'],
    '前置新对象只能拿到空余后缀，不能抢走旧气泡的槽键',
  );
});

test('anchor 在新坐标系反推视口：上方高度剧变也不会把锚点切出窗口', () => {
  const keys = ids(10);
  // m0..m4 全部变为 500px 高，旧 viewTop=0 仍指向顶部，但锚点 m8 必须被完整保留在窗口内。
  const heights = new Map<string, number>([
    ['m0', 500], ['m1', 500], ['m2', 500], ['m3', 500], ['m4', 500],
  ]);
  const result = computeWindowPlan({
    keys,
    heights,
    fallback: FALLBACK,
    viewHeight: 200,
    viewTop: 0,
    anchor: {key: 'm8', top: 20},
    overscan: 0,
  });
  const m8Offset = 5 * (500 + MESSAGE_ROW_GAP_PX) + 3 * SLOT;
  assert.equal(result.resolvedViewTop, m8Offset - 20);
  assert.ok(result.start <= 8 && result.end > 8, `锚点 m8 必须留在窗口内，实际 [${result.start}, ${result.end})`);
});

test('anchor 偏移落在自身下方或极端小 overscan 下也必须钉住锚点行', () => {
  const result = computeWindowPlan({
    keys: ids(10),
    heights: noHeights,
    fallback: FALLBACK,
    viewHeight: 100,
    viewTop: 0,
    anchor: {key: 'm5', top: -150},
    overscan: 0,
  });
  assert.ok(result.start <= 5 && result.end > 5, `极端偏移下锚点 m5 仍必须留在窗口内，实际 [${result.start}, ${result.end})`);
});

test('stickToBottom 直接以 totalHeight - viewHeight 切出底部窗口', () => {
  const keys = ids(20);
  const result = computeWindowPlan({
    keys,
    heights: noHeights,
    fallback: FALLBACK,
    viewHeight: 300,
    viewTop: 0,
    stickToBottom: true,
    overscan: 0,
  });
  assert.equal(result.totalHeight, 20 * SLOT);
  assert.equal(result.resolvedViewTop, 20 * SLOT - 300);
  assert.equal(result.end, 20, '贴底切片必须覆盖最后一行');
  assert.equal(result.bottomSpacer, 0, '贴底切片的底部占位必须为 0');
});

test('messageWindow 适配器委托给公共 virtualWindow 并固定使用 MESSAGE_ROW_GAP_PX', () => {
  assert.deepEqual(adapterMessageSlotKeys([{id: 'x'}, {id: 'x'}]), ['x', 'x#2']);
  const plan = adapterComputeWindowPlan({
    keys: ids(4),
    heights: noHeights,
    fallback: FALLBACK,
    viewHeight: 200,
    viewTop: 0,
    overscan: 0,
  });
  assert.equal(plan.totalHeight, 4 * SLOT);
});
