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
 * <p>量高、锚定与窗口状态机都在 {@code useMessageVirtualScroll} 里（要真 DOM，未覆盖）；
 * 这里锁的是「算错了就会跳屏」的那几段算术：窗口切片、槽键、触顶前置段高度。
 * 变异表里的每一条都是这些算式真实会犯的错，用例必须能把它们判红。</p>
 */

const MODULE_PATH = 'src/views/chat/messageWindow.ts';

/** 槽键：重复 id 不做后缀 → 同 id 不同对象的两行共用一格行高。 */
const MUTATIONS: MutationTable = {
  'slot-key-duplicate-collapses': source =>
    source.replace('if (!taken.has(id)) {', 'if (true) {'),
  'slot-key-fixed-suffix': source =>
    source.replace('while (taken.has(`${id}#${suffix}`)) suffix++;', 'while (false) suffix++;'),
  'prepend-span-off-by-one': source =>
    source.replace('for (let index = 0; index < count; index++) {',
      'for (let index = 0; index < count - 1; index++) {'),
  'prepend-span-drops-measured': source =>
    source.replace('total += messageRowSlotHeight(keys[index], heights, fallback);',
      'total += fallback + MESSAGE_ROW_GAP_PX;'),
  'prepend-span-drops-gap': source =>
    source.replace('total += messageRowSlotHeight(keys[index], heights, fallback);',
      'total += heights.get(keys[index]) ?? fallback;'),
  'row-slot-drops-gap': source =>
    source.replace('(measured !== undefined && measured > 0 ? measured : fallback) + MESSAGE_ROW_GAP_PX;',
      '(measured !== undefined && measured > 0 ? measured : fallback);'),
};

const MUTATION = readMutationFlag();

const {
  DEFAULT_OVERSCAN_PX,
  MESSAGE_ROW_GAP_PX,
  messageSlotKeys,
  prependedSlotHeight,
  planMessageWindow,
} = await importMutantModule<typeof import('../src/views/chat/messageWindow')>(
  MODULE_PATH,
  MUTATION,
  MUTATIONS,
);

after(() => cleanupMutantTemp());

/** 兜底行高 100 + 行距 12：与下面每条用例的 expectations 一致，改常量必须同步。 */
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
  // 整列总高 = 9 行兜底槽 + 这一行 312，渲染到 760 为止，剩下 5 行全部落底。
  assert.deepEqual(plan, {start: 4, end: 5, topSpacer: 4 * SLOT, bottomSpacer: 5 * SLOT});
});

test('overscan 把窗口上下各撑出缓冲高度', () => {
  const plan = planMessageWindow(ids(10), noHeights, FALLBACK, 0, 100);
  assert.equal(DEFAULT_OVERSCAN_PX, 600);
  // 视口 0~100 加上 600 缓冲后补到 700，第 7 行（672~784）只被部分覆盖。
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
  assert.deepEqual(planMessageWindow(ids(0), noHeights, FALLBACK, 0, 600, 0),
    {start: 0, end: 0, topSpacer: 0, bottomSpacer: 0});
});

test('同 id 不同对象的气泡各拿一个槽键：重复项按出现次序补后缀，不再两行争一格', () => {
  // 聚合器给同一轮的助手气泡发稳定 id，跨页各聚合一次就会出现两条同 id 不同对象的气泡
  // （见 utils/session.ts 的键说明）：裸 id 当 key 时渲染 key 重复、行高表只剩一格。
  assert.deepEqual(
    messageSlotKeys([{id: 'a'}, {id: 'b'}, {id: 'a'}, {id: 'a'}]),
    ['a', 'b', 'a#2', 'a#3'],
  );
  assert.deepEqual(messageSlotKeys([{id: 'a'}, {id: 'b'}]), ['a', 'b'], '唯一的 id 必须原样返回');
  assert.deepEqual(messageSlotKeys([]), []);
});

test('触顶前置段的高度按槽高相加：实测优先、未测用兜底，两者都含行距', () => {
  const keys = ['p0', 'p1', 'p2'];
  const heights = new Map<string, number>([['p1', 300]]);
  assert.equal(
    prependedSlotHeight(keys, 3, heights, FALLBACK),
    SLOT + (300 + MESSAGE_ROW_GAP_PX) + SLOT,
    '前置段里既有未测行也有实测行，兜底与实测都要算，行距不能漏',
  );
  assert.equal(prependedSlotHeight(keys, 1, heights, FALLBACK), SLOT, '只算前置段，旧消息不计入位移');
  assert.equal(prependedSlotHeight(keys, 0, heights, FALLBACK), 0, '没有前置段时位移必须是 0');
});
