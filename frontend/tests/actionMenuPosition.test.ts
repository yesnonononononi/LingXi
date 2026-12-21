/**
 * 「更多操作」菜单落位的回归用例。
 *
 * <p>钉住的是一个**只在暗色出现**的真实缺陷：面板 `position: fixed`，而设置弹窗的面板
 * 在暗色分支才挂 `backdrop-blur-2xl`；祖先带 `backdrop-filter` 后 fixed 的包含块变成该祖先，
 * 算出来的视口坐标被当成局部坐标解释，菜单整体飘到卡片右侧外面去。偏量是常量，
 * 实测一轮补一次即可归位 —— 下面第二个用例就是这个补偿的可执行说明书。</p>
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import {correctMenuPosition, resolveMenuPosition, resolveSubmenuPosition} from '../src/components/common/actionMenuPosition';

const viewport = {width: 1600, height: 1000};

test('AM-1 右对齐（默认）：面板右边缘贴触发器右边缘', () => {
  const pos = resolveMenuPosition({
    anchor: {left: 1128, right: 1152, bottom: 210},
    box: {width: 200, height: 180},
    viewport,
    align: 'end'
  });

  assert.equal(pos.left, 1152 - 200);
  assert.equal(pos.top, 210 + 6);
});

test('AM-2 左对齐（标题栏页签）：面板顺着文字往右铺', () => {
  const pos = resolveMenuPosition({
    anchor: {left: 60, right: 96, bottom: 28},
    box: {width: 240, height: 160},
    viewport,
    align: 'start'
  });

  assert.equal(pos.left, 60);
  assert.equal(pos.top, 34);
});

test('AM-3 靠右边缘时夹进视口，不露头', () => {
  const pos = resolveMenuPosition({
    anchor: {left: 1570, right: 1596, bottom: 120},
    box: {width: 240, height: 160},
    viewport,
    align: 'end'
  });

  assert.equal(pos.left, viewport.width - 240 - 8);
});

test('AM-4 下方放不下时往上抬，不越过上边缘', () => {
  const pos = resolveMenuPosition({
    anchor: {left: 400, right: 424, bottom: 980},
    box: {width: 200, height: 300},
    viewport,
    align: 'end'
  });

  assert.equal(pos.top, viewport.height - 300 - 8);
});

test('AM-5 祖先建立包含块导致偏移时，一轮校正就精确归位（暗色 backdrop-blur 场景）', () => {
  // 设置弹窗面板：视口坐标 (104, 112)，带 backdrop-blur ⇒ fixed 子孙按它的局部坐标解释
  const containerOrigin = {left: 104, top: 112};
  const desired = resolveMenuPosition({
    anchor: {left: 1128, right: 1152, bottom: 210},
    box: {width: 200, height: 180},
    viewport,
    align: 'end'
  });

  // 实际画出来 = 期望坐标 + 祖先原点（这就是用户看到的「往右下漂」）
  const painted = {left: desired.left + containerOrigin.left, top: desired.top + containerOrigin.top};
  const corrected = correctMenuPosition(desired, painted);

  assert.deepEqual(corrected, {top: desired.top - containerOrigin.top, left: desired.left - containerOrigin.left});

  // 把校正值写回去后，面板落点应当正好等于期望的视口坐标
  const paintedAfterFix = {left: corrected.left + containerOrigin.left, top: corrected.top + containerOrigin.top};
  assert.equal(paintedAfterFix.left, desired.left);
  assert.equal(paintedAfterFix.top, desired.top);
});

test('AM-6 已经对位时不抖动：亚像素误差原样返回', () => {
  const desired = {top: 100, left: 200};
  assert.equal(correctMenuPosition(desired, {top: 100.2, left: 199.9}), desired);
});

test('AM-7 没有包含块偏移也没有祖先滤镜时（亮色），校正不改变结果', () => {
  const desired = resolveMenuPosition({
    anchor: {left: 500, right: 524, bottom: 300},
    box: {width: 180, height: 140},
    viewport,
    align: 'end'
  });

  assert.equal(correctMenuPosition(desired, desired), desired);
});

test('AM-8 浮层都必须走校正：ActionMenu 自带一份，右键菜单三件套统一走 useAnchoredMenu', () => {
  const read = (relative: string): string => readFileSync(new URL(relative, import.meta.url), 'utf8');
  const menu = read('../src/components/common/ActionMenu.vue');

  assert.ok(menu.includes('correctMenuPosition'), 'ActionMenu 没接校正函数，祖先一带 backdrop-filter 就会漂');
  assert.ok(
    /await settlePosition\(\)/.test(menu),
    'ActionMenu 打开时没有等落位校正完成（少这一次 await 会先画在错误位置再跳一下）'
  );

  // 三套右键菜单外壳只许共用这一份：定位、夹取、校正各自抄一遍就会有人漏
  assert.ok(
    read('../src/composables/useAnchoredMenu.ts').includes('correctMenuPosition'),
    'useAnchoredMenu 没接校正函数，祖先一带 backdrop-filter 就会漂'
  );
  for (const file of [
    '../src/components/common/ContextMenu.vue',
    '../src/components/chat/CodeLineMenu.vue',
    '../src/components/chat/PreviewTabContextMenu.vue',
  ]) {
    assert.ok(read(file).includes('useAnchoredMenu'), `${file} 必须走 useAnchoredMenu，不许自己量 DOM 夹取`);
  }
  assert.ok(
    /await settlePosition\(\)/.test(read('../src/components/common/ContextMenu.vue')),
    'ContextMenu 打开时没有等落位校正完成（少这一次 await 会先画在错误位置再跳一下）'
  );
});

test('AM-9 子菜单默认落在触发项右侧并对齐顶端；右侧放不下时翻到左侧，底部夹进视口', () => {
  const rightSide = resolveSubmenuPosition({
    anchor: {left: 40, right: 208, top: 84, bottom: 112},
    box: {width: 220, height: 140},
    viewport,
  });
  assert.equal(rightSide.left, 208 + 4);
  assert.equal(rightSide.top, 80);

  const flippedLeft = resolveSubmenuPosition({
    anchor: {left: 1380, right: 1560, top: 920, bottom: 948},
    box: {width: 220, height: 140},
    viewport,
  });
  assert.equal(flippedLeft.left, 1380 - 220 - 4);
  assert.equal(flippedLeft.top, viewport.height - 140 - 8);
});
