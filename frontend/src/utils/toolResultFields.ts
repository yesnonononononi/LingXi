/**
 * 工具结果对象的字段取值（渲染器共用的**类型收窄**层）。
 *
 * <p>载荷里的 `json` 是 `Record<string, unknown>` —— 形状由各后端工具决定，
 * 渲染器要画字段就必须先收窄。把这些收窄集中在一处，避免每个渲染器各写一份
 * `typeof x === 'string'` 然后慢慢漂移。</p>
 *
 * <p><b>只收窄类型，不做语义兜底</b>：类型对不上就返回 null，退到哪条分支由渲染器自己决定。</p>
 */

/** 取字符串字段。 */
export function fieldText(source: Record<string, unknown> | null | undefined, key: string): string | null {
  const value = source?.[key];
  return typeof value === 'string' ? value : null;
}

/**
 * 取数值字段。
 *
 * <p>雪花标识这类 `Long` 会被后端按字符串下发，所以文本形式的数字也算数。</p>
 */
export function fieldInt(source: Record<string, unknown> | null | undefined, key: string): number | null {
  const value = source?.[key];
  if (typeof value === 'number') return Number.isFinite(value) ? value : null;
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value);
    return Number.isFinite(parsed) ? parsed : null;
  }
  return null;
}

/** 取布尔字段。 */
export function fieldBool(source: Record<string, unknown> | null | undefined, key: string): boolean | null {
  const value = source?.[key];
  return typeof value === 'boolean' ? value : null;
}

/** 取嵌套对象字段。 */
export function fieldObject(
  source: Record<string, unknown> | null | undefined,
  key: string,
): Record<string, unknown> | null {
  const value = source?.[key];
  return value && typeof value === 'object' && !Array.isArray(value) ? (value as Record<string, unknown>) : null;
}

/** 取数组字段；非数组给空数组，省掉调用方每次再判一次。 */
export function fieldArray(source: Record<string, unknown> | null | undefined, key: string): unknown[] {
  const value = source?.[key];
  return Array.isArray(value) ? value : [];
}

/** 取字符串数组字段：剔掉非字符串元素，其余保持原序。 */
export function fieldTextList(source: Record<string, unknown> | null | undefined, key: string): string[] {
  return fieldArray(source, key).filter((item): item is string => typeof item === 'string');
}
