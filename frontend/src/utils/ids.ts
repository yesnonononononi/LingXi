/**
 * 会话 ID 的持久态约定。
 *
 * <p>前端**不再存在「临时会话」**：会话 id 一律来自 {@code POST /session/create} 返回的
 * SessionVO（后端 ensureDraft 幂等，同一工作空间只回同一条草稿）。「还没有会话」用
 * 「无 activeId」表达，绝不本地拼 id —— 拼出来的 id 后端不认识，首条消息会落空。</p>
 */

/** 雪花 ID 必须保留字符串；已经不安全的数字无法恢复，拒绝继续传递。 */
export function toServerId(value: string | number | null | undefined): string | null {
  if (value == null || (typeof value === 'number' && !Number.isSafeInteger(value))) return null;
  const text = String(value).trim();
  return /^[1-9]\d*$/.test(text) ? text : null;
}

/**
 * 是否为后端已落库的会话 ID。
 *
 * 契约来源：docs/frontend-backend-contract.md §1。
 * 会话 ID **恒为雪花数字字符串**：`SessionVO.id` 标注 `@JsonSerialize(using = ToStringSerializer.class)`，
 * 且 `AgentEventListener` 注释「必须以字符串写入 —— 雪花 ID 以 JSON 数字下发到前端后，JS 解析即丢失精度，
 * 会话会被绑定到一个不存在的 ID 上」。故判定为纯数字字符串 `/^\d+$/`。
 * ⚠️ 后端若改为 UUID，需同步更新本契约与判定。
 */
export function isPersistedSessionId(id?: string | number | null): boolean {
  if (id === null || id === undefined) return false;
  const text = String(id).trim();
  return /^\d+$/.test(text) && text !== '0';
}

/** 传给后端的会话 ID：无效 ID 传 null，表示「本轮不绑定已落库会话」。 */
export function toServerSessionId(id?: string | number | null): string | number | null {
  if (id === null || id === undefined) return null;
  const text = String(id).trim();
  if (text === '0' || text === '') return null;
  return isPersistedSessionId(text) ? id : null;
}

/** 生成稳定的本地唯一 ID（用于消息、工具调用等纯前端实体） */
let idSeed = 0;
export function createLocalId(prefix: string): string {
  idSeed += 1;
  return `${prefix}-${Date.now()}-${idSeed}`;
}
