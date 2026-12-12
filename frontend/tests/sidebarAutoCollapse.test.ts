import test from 'node:test';
import assert from 'node:assert/strict';
import {
  nextSidebarAutoCollapse,
  SIDEBAR_AUTO_COLLAPSE_WIDTH,
  type SidebarAutoCollapseState,
} from '../src/composables/useSidebarAutoCollapse';

/**
 * 窄窗口侧栏自动让位的判定护栏。
 *
 * <p>四条用例钉的是同一条语义：**跨阈值才判定、手动优先**。真实缺陷风险在两边 ——
 * 每次 resize 都重收（用户在窄窗里怎么点都弹不住），或者离开窄区间一律展开
 * （把用户自己的收起决定冲掉）。</p>
 */

const WIDE = SIDEBAR_AUTO_COLLAPSE_WIDTH + 100;
const NARROW = SIDEBAR_AUTO_COLLAPSE_WIDTH - 100;

const expandedWide: SidebarAutoCollapseState = {narrow: false, collapsed: false, autoCollapsed: false};

test('宽 → 窄：自动收起并记住「这次是自动收的」', () => {
  assert.deepEqual(
    nextSidebarAutoCollapse(expandedWide, NARROW),
    {narrow: true, collapsed: true, autoCollapsed: true}
  );
});

test('窄区间内连续 resize：不再写状态，手动展开的侧栏不会被收回', () => {
  // 窄区间里用户手动展开（autoCollapsed 已被手动入口清掉）
  const manuallyExpanded: SidebarAutoCollapseState = {narrow: true, collapsed: false, autoCollapsed: false};
  assert.equal(nextSidebarAutoCollapse(manuallyExpanded, NARROW - 40), manuallyExpanded);
});

test('窄 → 宽：只恢复自动收起的侧栏', () => {
  assert.deepEqual(
    nextSidebarAutoCollapse({narrow: true, collapsed: true, autoCollapsed: true}, WIDE),
    {narrow: false, collapsed: false, autoCollapsed: false}
  );
});

test('窄 → 宽：用户自己收起过的侧栏保持收起', () => {
  const userCollapsed: SidebarAutoCollapseState = {narrow: true, collapsed: true, autoCollapsed: false};
  assert.deepEqual(nextSidebarAutoCollapse(userCollapsed, WIDE), {narrow: false, collapsed: true, autoCollapsed: false});
});

test('阈值本身算窄区间（<= 1100 收起）', () => {
  assert.equal(
    nextSidebarAutoCollapse(expandedWide, SIDEBAR_AUTO_COLLAPSE_WIDTH).collapsed,
    true
  );
});
