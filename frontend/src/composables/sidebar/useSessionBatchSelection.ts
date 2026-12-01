import {computed, type ComputedRef, ref, type Ref} from 'vue';

/**
 * 侧栏工作区的「批量操作」选择态。
 *
 * <p><b>作用域是单个工作区</b>：批量模式的入口在某个工作区行的三点菜单里，勾选对象也只能是
 * 「这个工作区下的会话」。跨工作区勾选会让确认文案与删除结果都说不清「删的是谁的东西」，
 * 所以进入时就把作用域钉死，切到别的组也不会把选择集带过去。</p>
 *
 * <p>「历史对话」（未归属会话）不参与：它没有工作区行，也就没有进入批量模式的入口。</p>
 *
 * <p>只吃纯状态，不碰组件生命周期，可脱离组件单测。</p>
 */
export interface SessionBatchSelection {
  /** 批量模式的作用域工作区 id（字符串）；null = 未进入批量模式。 */
  batchWorkspaceId: Ref<string | null>;
  /** 已勾选的会话 id。 */
  selectedIds: Ref<string[]>;
  isBatchMode: ComputedRef<boolean>;
  selectedCount: ComputedRef<number>;
  /**
   * 进入 / 退出批量模式。
   *
   * <p>同一工作区再点一次即退出（按钮本身是开关），切到别的工作区则换作用域并清空已选 ——
   * 上一组的选择在下一组里没有意义。</p>
   */
  toggleBatchMode: (workspaceId: string | number) => void;
  exit: () => void;
  /** 该行是否在当前作用域内（决定是否渲染 checkbox）。 */
  isInScope: (workspaceId: string | number | null | undefined) => boolean;
  isSelected: (sessionId: string | number) => boolean;
  toggle: (sessionId: string | number) => void;
  /** 全选：传入该作用域下所有**可选**会话 id；已全选时整体清空（按钮是开关）。 */
  toggleAll: (selectableIds: readonly string[]) => void;
}

export function useSessionBatchSelection(): SessionBatchSelection {
  const batchWorkspaceId = ref<string | null>(null);
  const selectedIds = ref<string[]>([]);

  const isBatchMode = computed(() => batchWorkspaceId.value !== null);
  const selectedCount = computed(() => selectedIds.value.length);

  const exit = (): void => {
    batchWorkspaceId.value = null;
    selectedIds.value = [];
  };

  const toggleBatchMode = (workspaceId: string | number): void => {
    const key = String(workspaceId);
    if (batchWorkspaceId.value === key) {
      exit();
      return;
    }
    batchWorkspaceId.value = key;
    // 换作用域必须清空：留着上一组的选择，删除时就会跨工作区误删。
    selectedIds.value = [];
  };

  const isInScope = (workspaceId: string | number | null | undefined): boolean =>
    workspaceId != null && batchWorkspaceId.value !== null && String(workspaceId) === batchWorkspaceId.value;

  const isSelected = (sessionId: string | number): boolean =>
    selectedIds.value.includes(String(sessionId));

  const toggle = (sessionId: string | number): void => {
    const id = String(sessionId);
    selectedIds.value = isSelected(id)
      ? selectedIds.value.filter(item => item !== id)
      : [...selectedIds.value, id];
  };

  const toggleAll = (selectableIds: readonly string[]): void => {
    if (selectableIds.length === 0) {
      selectedIds.value = [];
      return;
    }
    const allSelected = selectableIds.every(id => isSelected(id));
    selectedIds.value = allSelected ? [] : [...selectableIds];
  };

  return {
    batchWorkspaceId,
    selectedIds,
    isBatchMode,
    selectedCount,
    toggleBatchMode,
    exit,
    isInScope,
    isSelected,
    toggle,
    toggleAll
  };
}
