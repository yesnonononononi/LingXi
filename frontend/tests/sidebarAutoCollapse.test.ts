import test from 'node:test';
import assert from 'node:assert/strict';
import {effectScope, ref} from 'vue';
import {
  nextSidebarAutoCollapse,
  SIDEBAR_AUTO_COLLAPSE_WIDTH,
  SIDEBAR_RESIZE_SETTLE_MS,
  useSidebarAutoCollapse,
  type SidebarAutoCollapseState,
  type SidebarViewport,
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

test('最小化后的退化视口宽度不构成判定输入，还原时不触发侧栏弹开', () => {
  // 实测：窗口最小化后 WebView2 报的视口是 144×18（document 仍是 visible），远小于窗口最小宽度。
  assert.equal(nextSidebarAutoCollapse(expandedWide, 144), expandedWide);
  assert.equal(nextSidebarAutoCollapse(expandedWide, 0), expandedWide);
  assert.equal(nextSidebarAutoCollapse(expandedWide, -1), expandedWide);
  assert.equal(nextSidebarAutoCollapse(expandedWide, Number.NaN), expandedWide);
  assert.equal(nextSidebarAutoCollapse(expandedWide, SIDEBAR_AUTO_COLLAPSE_WIDTH - 400), expandedWide);

  const afterMinimize = nextSidebarAutoCollapse(expandedWide, 144);
  assert.equal(nextSidebarAutoCollapse(afterMinimize, WIDE), expandedWide);

  const userCollapsedWide: SidebarAutoCollapseState = {narrow: false, collapsed: true, autoCollapsed: false};
  assert.equal(nextSidebarAutoCollapse(userCollapsedWide, 144), userCollapsedWide);

  // 真窗口的窄区间仍然照常收起：下限之上、阈值之内的宽度不作废。
  assert.equal(nextSidebarAutoCollapse(expandedWide, SIDEBAR_AUTO_COLLAPSE_WIDTH).collapsed, true);
});

/**
 * 下面三条盯的是同一类事故：窗口最小化 / 隐藏到托盘、以及还原途中的宽度是**瞬态值**，
 * 拿它判定会自动收起侧栏，还原时整列再从 0 缓动撑开 —— 整页弹性偏移、内嵌网页视图追不上。
 */

/** 可控视口桩：宽度、可见性与事件全由用例推进。 */
function controllableWidthViewport(initialWidth: number) {
  const listeners = new Set<() => void>();
  const state = {width: initialWidth, visible: true};
  const viewport: SidebarViewport = {
    width: () => state.width,
    visible: () => state.visible,
    onResize: listener => {
      listeners.add(listener);
      return () => { listeners.delete(listener); };
    },
  };
  const emit = (width: number, visible: boolean) => {
    state.width = width;
    state.visible = visible;
    for (const listener of [...listeners]) listener();
  };
  return {viewport, emit};
}

test('不可见期间的窄宽度不作数：窗口还原后侧栏留在原位', (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const host = controllableWidthViewport(WIDE);
  const collapsed = ref(false);
  const scope = effectScope();
  scope.run(() => useSidebarAutoCollapse(collapsed, host.viewport));

  host.emit(0, false);
  host.emit(NARROW, false);
  t.mock.timers.tick(SIDEBAR_RESIZE_SETTLE_MS + 1);
  assert.equal(collapsed.value, false, '窗口不可见时宽度不作数');

  host.emit(WIDE, true);
  t.mock.timers.tick(SIDEBAR_RESIZE_SETTLE_MS + 1);
  assert.equal(collapsed.value, false, '还原后不许先收再弹');
  scope.stop();
});

test('还原途中的连帧瞬态宽度只按落定值判定', (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const host = controllableWidthViewport(WIDE);
  const collapsed = ref(false);
  const scope = effectScope();
  scope.run(() => useSidebarAutoCollapse(collapsed, host.viewport));

  host.emit(1, true);
  host.emit(NARROW, true);
  assert.equal(collapsed.value, false, '瞬态帧不得写状态');
  host.emit(WIDE, true);
  t.mock.timers.tick(SIDEBAR_RESIZE_SETTLE_MS + 1);
  assert.equal(collapsed.value, false);
  scope.stop();
});

test('可见窗口真的缩窄：落定后照常收起，放大后照常展开', (t) => {
  t.mock.timers.enable({apis: ['setTimeout']});
  const host = controllableWidthViewport(WIDE);
  const collapsed = ref(false);
  const scope = effectScope();
  scope.run(() => useSidebarAutoCollapse(collapsed, host.viewport));

  host.emit(NARROW, true);
  t.mock.timers.tick(SIDEBAR_RESIZE_SETTLE_MS + 1);
  assert.equal(collapsed.value, true);

  host.emit(WIDE, true);
  t.mock.timers.tick(SIDEBAR_RESIZE_SETTLE_MS + 1);
  assert.equal(collapsed.value, false);
  scope.stop();
});
