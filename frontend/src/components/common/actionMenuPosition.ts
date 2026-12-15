/**
 * 「更多操作」菜单的定位算法（纯函数，不碰 DOM）。
 *
 * <p>抽出来的原因不只是整洁：这里踩过一个只在暗色出现的坑 —— 面板是 `position: fixed`，
 * 但只要**祖先**带了 `filter` / `backdrop-filter` / `transform`，fixed 的包含块就变成那个祖先，
 * 视口坐标被当成它的局部坐标解释，菜单整体飘走。设置弹窗的 `backdrop-blur-2xl` 只在暗色分支
 * 才挂上，于是「亮色好好的、暗色一开就漂」。偏量是常量，实测一轮再补一次就归位，
 * 但这段补偿逻辑必须能被单独测，所以留在这里而不是埋在组件里。</p>
 */

/** 触发器在视口里的矩形（只需要右边缘与下沿）。 */
export interface MenuAnchorRect {
  readonly left: number;
  readonly right: number;
  readonly bottom: number;
}

/** 子菜单触发项在视口里的矩形（需要上下左右四边，便于左右翻转和与行顶端对齐）。 */
export interface SubmenuAnchorRect {
  readonly left: number;
  readonly right: number;
  readonly top: number;
  readonly bottom: number;
}

/** 面板实测尺寸：宽高由文案决定，只能渲染后量，不能估。 */
export interface MenuBox {
  readonly width: number;
  readonly height: number;
}

/** 视口尺寸。 */
export interface MenuViewport {
  readonly width: number;
  readonly height: number;
}

/** 视口坐标下的落点。 */
export interface MenuPosition {
  readonly top: number;
  readonly left: number;
}

/** 面板与触发器下沿的间距。 */
export const MENU_GAP = 6;
/** 子菜单面板与父菜单项左右边缘的间距。 */
export const SUBMENU_GAP = 4;
/** 面板与视口边缘的最小留白。 */
export const MENU_EDGE_MARGIN = 8;

export interface ResolveMenuPositionInput {
  readonly anchor: MenuAnchorRect;
  readonly box: MenuBox;
  readonly viewport: MenuViewport;
  readonly align: 'start' | 'end';
}

export interface ResolveSubmenuPositionInput {
  readonly anchor: SubmenuAnchorRect;
  readonly box: MenuBox;
  readonly viewport: MenuViewport;
}

/**
 * 算出面板该落在视口的哪个坐标。
 *
 * <p>`end` 右对齐到触发器右边缘（图标按钮在行尾时的默认），`start` 左对齐（标题栏页签）；
 * 两侧都夹进视口留 8px，免得贴边露头。纵向优先挂在触发器下方，下方放不下就往上抬。</p>
 */
export function resolveMenuPosition(input: ResolveMenuPositionInput): MenuPosition {
  const {anchor, box, viewport, align} = input;
  const preferredLeft = align === 'start' ? anchor.left : anchor.right - box.width;
  const left = Math.min(
    Math.max(MENU_EDGE_MARGIN, preferredLeft),
    Math.max(MENU_EDGE_MARGIN, viewport.width - box.width - MENU_EDGE_MARGIN),
  );
  const top = Math.min(
    anchor.bottom + MENU_GAP,
    Math.max(MENU_EDGE_MARGIN, viewport.height - box.height - MENU_EDGE_MARGIN),
  );
  return {top, left};
}

/**
 * 算出二级子菜单该落在视口的哪个坐标。
 *
 * <p>默认铺在父级触发项右侧，右侧放不下时自动翻到左侧，两侧都夹进视口留 8px；
 * 纵向与触发项顶端对齐（扣掉 4px 面板内边距使首项文字齐平），下方放不下时往上抬。</p>
 */
export function resolveSubmenuPosition(input: ResolveSubmenuPositionInput): MenuPosition {
  const {anchor, box, viewport} = input;
  const rightSide = anchor.right + SUBMENU_GAP;
  const leftSide = anchor.left - box.width - SUBMENU_GAP;
  const preferredLeft = rightSide + box.width + MENU_EDGE_MARGIN <= viewport.width ? rightSide : leftSide;
  const maxLeft = Math.max(MENU_EDGE_MARGIN, viewport.width - box.width - MENU_EDGE_MARGIN);
  const left = Math.min(Math.max(MENU_EDGE_MARGIN, preferredLeft), maxLeft);
  const maxTop = Math.max(MENU_EDGE_MARGIN, viewport.height - box.height - MENU_EDGE_MARGIN);
  const top = Math.min(Math.max(MENU_EDGE_MARGIN, anchor.top - 4), maxTop);
  return {top, left};
}

/**
 * 按「实际画出来的位置」校正一次落点。
 *
 * <p>只用于修包含块偏移：期望视口坐标与实际包围盒的差就是祖先偏移量，补掉它即可。
 * 差值小于半像素视为已经对位，原样返回，避免来回微抖动。</p>
 */
export function correctMenuPosition(desired: MenuPosition, painted: MenuPosition): MenuPosition {
  const deltaLeft = desired.left - painted.left;
  const deltaTop = desired.top - painted.top;
  if (Math.abs(deltaLeft) < 0.5 && Math.abs(deltaTop) < 0.5) return desired;
  return {top: desired.top + deltaTop, left: desired.left + deltaLeft};
}
