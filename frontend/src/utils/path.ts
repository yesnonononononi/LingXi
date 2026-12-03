/**
 * 路径相关的纯展示派生逻辑。
 *
 * 收敛原因：多处需要"从绝对路径取末段作为展示名"（工作空间名、工作目录名、工具行的作用文件），
 * 此前在 WorkspaceModal / chat service / 过程摘要 / 工具行里各写一份 split 逻辑。
 */

/**
 * 从路径中提取末段名（文件名或末级目录名）。
 *
 * <p>同时容忍 Windows 与 POSIX 分隔符；末尾多余分隔符与空白不计入末段。</p>
 */
export function extractLastSegment(path?: string | null): string {
  if (!path) return '';
  const normalized = String(path).trim().replace(/\\/g, '/');
  const parts = normalized.split('/').filter(Boolean);
  return parts.length > 0 ? parts[parts.length - 1] : '';
}
