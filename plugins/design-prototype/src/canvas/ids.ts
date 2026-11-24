/**
 * 插件内的本地唯一 ID。
 *
 * <p>只用于纯前端实体（批注、版本快照的本地键）；会话 ID 一律来自宿主 `ensureSession`，
 * 插件**不许**自己拼会话 ID —— 后端不认识拼出来的雪花号。</p>
 */
let idSeed = 0;

export function createLocalId(prefix: string): string {
  idSeed += 1;
  return `${prefix}-${Date.now()}-${idSeed}`;
}
