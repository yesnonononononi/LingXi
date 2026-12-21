import type {PluginStorage} from './contract';

/** 新建/重连终端时是否自动进入当前工作区目录的存储键。 */
export const AUTO_CD_WORKSPACE_KEY = 'terminal.autoCdWorkspace';
export const DEFAULT_AUTO_CD_WORKSPACE = true;

/** 读取「自动导航到工作区」开关；缺省开启。 */
export function readAutoCdWorkspace(storage: Pick<PluginStorage, 'get'>): boolean {
  return storage.get<boolean>(AUTO_CD_WORKSPACE_KEY, DEFAULT_AUTO_CD_WORKSPACE) !== false;
}

/** 持久化「自动导航到工作区」开关。 */
export function writeAutoCdWorkspace(storage: Pick<PluginStorage, 'set'>, enabled: boolean): void {
  storage.set(AUTO_CD_WORKSPACE_KEY, Boolean(enabled));
}

/**
 * 解析传给 `pty.spawn` 的工作目录。
 *
 * <p>关闭开关或当前未绑定工作区目录时返回 `undefined`，让 node 运行时直接落到用户家目录；
 * 已打开的终端不监听工作区变化，只在新建、重连或切换 shell 时调用。</p>
 */
export function resolveSpawnCwd(
  workspaceDir: string | null | undefined,
  autoCdWorkspace: boolean,
): string | undefined {
  if (!autoCdWorkspace) return undefined;
  const trimmed = typeof workspaceDir === 'string' ? workspaceDir.trim() : '';
  return trimmed || undefined;
}
