/**
 * 锚定在视口坐标上的右键菜单浮层：定位夹取与关闭手势的唯一实现。
 *
 * <p><b>为什么存在</b>：全站三套右键菜单外壳（全局 {@code common/ContextMenu.vue}、代码行菜单
 * {@code chat/CodeLineMenu.vue}、预览标签菜单 {@code chat/PreviewTabContextMenu.vue}）各抄了一遍
 * 「实测尺寸 → 夹进视口 → 监听 pointerdown / Esc / resize → 卸载时摘监听」。菜单项与渲染归各自组件，
 * 浮层几何与关闭手势收在这里，第四套菜单才不用再抄一遍，也不会再由某一家忘了摘 resize 监听。
 * 三套菜单仍是互斥的两套入口：谁在落点 `prevent.stop`，全局监听就看不到那次右键。</p>
 *
 * <p><b>为什么必须实测后再夹取</b>：菜单宽高由文案与语言决定，估不准，只能渲染后量
 * （{@link clampMenuPosition}）；测量前 `position` 先顶着锚点，避免首帧闪到视口左上角。</p>
 *
 * <p><b>关闭只有一个出口</b>：`onClose` 由调用方决定怎么关（全局菜单走 `closeTextMenu()`，
 * 独立菜单走 `emit('close')`）。浮层被 `v-if` 摘掉后 `menuRef` 为空，三个监听随即沉默，
 * 所以常驻挂载（全局菜单）与按需挂载（行菜单、标签菜单）共用同一份代码。</p>
 */
import {nextTick, onBeforeUnmount, onMounted, ref, type Ref} from 'vue';
import {clampMenuPosition} from '../utils/contextMenu';
import {resolveViewportSize} from '../utils/viewport';
import {correctMenuPosition} from '../components/common/actionMenuPosition';

/** 视口坐标下的落点。 */
export interface AnchoredMenuPoint {
  readonly x: number;
  readonly y: number;
}

/** 夹取落点时的实测快照：需要派生布局（如二级菜单翻转）的调用方只读这里，别再去量 DOM。 */
export interface AnchoredMenuMeasurement {
  readonly position: AnchoredMenuPoint;
  readonly width: number;
  readonly height: number;
  readonly viewport: {readonly width: number; readonly height: number};
}

export interface AnchoredMenuOptions {
  /** 模板 `ref="menuRef"` 的元素引用（`useTemplateRef`）：为空即菜单不在屏上 */
  readonly menuRef: Readonly<Ref<HTMLElement | null>>;
  /** 锚点：一次右键的视口坐标；菜单重新打开时由调用方刷新 */
  readonly anchor: () => AnchoredMenuPoint;
  /** 请求关闭 */
  readonly onClose: () => void;
  /** 每次夹完落点后回调（可选） */
  readonly onClamped?: (measured: AnchoredMenuMeasurement) => void;
}

export interface AnchoredMenuHandle {
  /** 当前落点；渲染前先用锚点顶着 */
  readonly position: Ref<AnchoredMenuPoint>;
  /** 重新夹取一次（落在带 `backdrop-filter` 的祖先里时，需在挂载后校一轮） */
  readonly settlePosition: () => Promise<void>;
}

export function useAnchoredMenu(options: AnchoredMenuOptions): AnchoredMenuHandle {
  const {menuRef} = options;
  const position = ref<AnchoredMenuPoint>(options.anchor());

  /** 按实测尺寸夹进视口，并把实测快照交给派生布局。 */
  const syncPosition = (): void => {
    const element = menuRef.value;
    if (!element) {
      return;
    }
    const rect = element.getBoundingClientRect();
    const viewport = resolveViewportSize();
    position.value = clampMenuPosition(
      options.anchor(),
      {width: rect.width, height: rect.height},
      viewport,
    );
    options.onClamped?.({
      position: position.value,
      width: rect.width,
      height: rect.height,
      viewport,
    });
  };

  /**
   * 落位后再校一轮。
   *
   * <p>浮层是 `position: fixed`，祖先一旦带 `backdrop-filter`（暗色设置弹窗的 `backdrop-blur-2xl`），
   * 包含块就变成那个祖先，视口坐标被当局部坐标用，菜单整体往右下飘。偏量是常量，实测一次补回去；
   * 挂在 body 上的浮层没有这个偏移，校正函数会原样返回。</p>
   */
  const settlePosition = async (): Promise<void> => {
    syncPosition();
    await nextTick();
    const element = menuRef.value;
    if (!element) {
      return;
    }
    const painted = element.getBoundingClientRect();
    const corrected = correctMenuPosition(
      {left: position.value.x, top: position.value.y},
      {left: painted.left, top: painted.top},
    );
    if (corrected.left !== position.value.x || corrected.top !== position.value.y) {
      position.value = {x: corrected.left, y: corrected.top};
    }
  };

  const handlePointerDown = (event: PointerEvent): void => {
    const element = menuRef.value;
    if (!element) {
      return;
    }
    // 捕获阶段：浮层内的按钮点击也会先关菜单，不必让每个菜单项自己 emit close
    if (event.target instanceof Node && element.contains(event.target)) {
      return;
    }
    options.onClose();
  };

  /**
   * 只认 Esc。
   *
   * <p>必须 `preventDefault`：菜单打开时焦点仍在原输入框，Esc 的默认行为会连带关掉
   * 它所在的模态 dialog（菜单开着，弹窗却被 Esc 顺手带走了）。</p>
   */
  const handleKeydown = (event: KeyboardEvent): void => {
    if (event.key !== 'Escape' || !menuRef.value) {
      return;
    }
    event.preventDefault();
    event.stopPropagation();
    options.onClose();
  };

  onMounted(async () => {
    window.addEventListener('pointerdown', handlePointerDown, true);
    window.addEventListener('keydown', handleKeydown, true);
    window.addEventListener('resize', syncPosition);
    // 首帧量不到尺寸：元素要等挂载后的下一拍才有包围盒
    await nextTick();
    syncPosition();
  });

  onBeforeUnmount(() => {
    window.removeEventListener('pointerdown', handlePointerDown, true);
    window.removeEventListener('keydown', handleKeydown, true);
    window.removeEventListener('resize', syncPosition);
  });

  return {position, settlePosition};
}
