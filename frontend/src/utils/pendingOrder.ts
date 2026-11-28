/**
 * 拖拽排序的顺序计算：把 {@code oldIndex} 上的一项挪到 {@code newIndex}。
 *
 * <p>单独抽出来是因为这类下标运算最容易被「先删后插」的偏移骗过去：
 * 边界（挪到队首 / 队尾 / 相邻互换）在界面上很难一次点全，而错一位用户只会看到
 * 「拖了但顺序不对」，不会报错。</p>
 */
export function moveInOrder<T>(items: readonly T[], oldIndex: number, newIndex: number): T[] {
  if (oldIndex === newIndex || oldIndex < 0 || newIndex < 0) return [...items];
  if (oldIndex >= items.length || newIndex >= items.length) return [...items];
  const ordered = [...items];
  const [moved] = ordered.splice(oldIndex, 1);
  ordered.splice(newIndex, 0, moved);
  return ordered;
}
