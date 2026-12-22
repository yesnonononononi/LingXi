import test from 'node:test';
import assert from 'node:assert/strict';
import {
  DEFAULT_OVERSCAN_PX,
  MESSAGE_ROW_GAP_PX,
  planMessageWindow,
} from '../src/views/chat/messageWindow';

/** 兜底行高 100 + 行距 12：与下面每条用例的 expectations.一致，改常量必须同步。 */
const SLOT = 100 + MESSAGE_ROW_GAP_PX;
const FALLBACK = 100;

const ids = (count: number): string[] => Array.from({length: count}, (_, index) => `m${index}`);
const noHeights = new Map<string, number>();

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
