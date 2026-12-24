import type {SshConfigHost} from '../services/sshHost';

/**
 * SSH 主机「最近使用」本地持久化与检索辅助。
 *
 * <p>远端后端自动安装与服务端历史表尚未接入前，最近使用记录先在前端按本机维度落
 * {@code localStorage}，按 {@code updatedAt} 倒序排列，便于后续无缝切换为后端字段。</p>
 */

export const SSH_RECENT_HOSTS_STORAGE_KEY = 'lx.ssh.recentHosts';
export const MAX_RECENT_SSH_HOSTS = 10;

export interface RecentSshHost {
  readonly target: string;
  readonly configPath?: string | null;
  readonly updatedAt: number;
}

type StorageReader = Pick<Storage, 'getItem'>;
type StorageReadWriter = Pick<Storage, 'getItem' | 'setItem'>;

function resolveStorage(): Storage | null {
  try {
    return typeof localStorage === 'undefined' ? null : localStorage;
  } catch {
    return null;
  }
}

function normalizeTargetKey(target: string): string {
  return target.trim().toLowerCase();
}

function isValidRecord(item: unknown): item is RecentSshHost {
  if (!item || typeof item !== 'object') return false;
  const candidate = item as Record<string, unknown>;
  return (
    typeof candidate.target === 'string' &&
    candidate.target.trim().length > 0 &&
    typeof candidate.updatedAt === 'number' &&
    Number.isFinite(candidate.updatedAt)
  );
}

/** 读取本地最近使用列表，按 updatedAt 倒序排列。 */
export function loadRecentSshHosts(storage: StorageReader | null = resolveStorage()): RecentSshHost[] {
  if (!storage) return [];
  try {
    const raw = storage.getItem(SSH_RECENT_HOSTS_STORAGE_KEY);
    if (!raw) return [];
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) return [];
    const deduped = new Map<string, RecentSshHost>();
    for (const item of parsed) {
      if (!isValidRecord(item)) continue;
      const target = item.target.trim();
      const key = normalizeTargetKey(target);
      const prev = deduped.get(key);
      if (!prev || item.updatedAt > prev.updatedAt) {
        deduped.set(key, {
          target,
          configPath: typeof item.configPath === 'string' && item.configPath.trim() ? item.configPath.trim() : null,
          updatedAt: item.updatedAt,
        });
      }
    }
    return [...deduped.values()]
      .sort((a, b) => b.updatedAt - a.updatedAt)
      .slice(0, MAX_RECENT_SSH_HOSTS);
  } catch {
    return [];
  }
}

/** 写入或刷新一条最近使用记录，按 target 忽略大小写去重并置顶。 */
export function recordRecentSshHost(
  target: string,
  configPath?: string | null,
  options?: {now?: number; storage?: StorageReadWriter | null},
): RecentSshHost[] {
  const cleaned = target.trim();
  const storage = options?.storage === undefined ? resolveStorage() : options.storage;
  const existing = loadRecentSshHosts(storage);
  if (!cleaned) return existing;

  const key = normalizeTargetKey(cleaned);
  const nextEntry: RecentSshHost = {
    target: cleaned,
    configPath: configPath?.trim() ? configPath.trim() : null,
    updatedAt: options?.now ?? Date.now(),
  };

  const next = [
    nextEntry,
    ...existing.filter(item => normalizeTargetKey(item.target) !== key),
  ]
    .sort((a, b) => b.updatedAt - a.updatedAt)
    .slice(0, MAX_RECENT_SSH_HOSTS);

  if (storage) {
    try {
      storage.setItem(SSH_RECENT_HOSTS_STORAGE_KEY, JSON.stringify(next));
    } catch {
      // 存储配额受限或隐私模式禁用时静默降级，不阻断主流程
    }
  }
  return next;
}

/** 格式化主机连接串：[user@]host[:port]，默认 22 端口省略。 */
export function formatSshEndpoint(host: Pick<SshConfigHost, 'hostName' | 'user' | 'port'>): string {
  const userPart = host.user?.trim() ? `${host.user.trim()}@` : '';
  const portPart = host.port && host.port !== 22 ? `:${host.port}` : '';
  return `${userPart}${host.hostName}${portPart}`;
}

/** 按别名、主机名或用户名过滤 ssh config 主机清单。 */
export function filterSshConfigHosts(hosts: readonly SshConfigHost[], query: string): SshConfigHost[] {
  const needle = query.trim().toLowerCase();
  if (!needle) return [...hosts];
  return hosts.filter(host =>
    host.alias.toLowerCase().includes(needle) ||
    host.hostName.toLowerCase().includes(needle) ||
    (host.user?.toLowerCase().includes(needle) ?? false),
  );
}
