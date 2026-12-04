/**
 * 确定性伪随机与数值取整工具，供雪花分布与裂纹生长共用。
 */

/** 线性同余伪随机数生成器：同一种子必定产出同一序列，保证装饰每次渲染完全一致。 */
export function createSeededRandom(seed: number): () => number {
  let state = seed >>> 0;
  return () => {
    state = (Math.imul(1664525, state) + 1013904223) >>> 0;
    return state / 0x100000000;
  };
}

/** 保留两位小数，避免产物里出现超长浮点串。 */
export function round2(value: number): number {
  return Number(value.toFixed(2));
}
