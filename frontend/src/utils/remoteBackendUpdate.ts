import type {RemoteDeployRequest, RemoteDeployResult} from '../services/sshHost';
import type {Result} from '../services/types';
import {isOk} from './api';
import {isDesktopApp} from './apiConfig';
import {authFetchFor} from './apiToken';

/**
 * 远端后端版本比对与经本机后端发起升级的纯逻辑辅助。
 *
 * <p>远端后端自身不拉取 GitHub Release，升级统一由桌面端驱动；
 * SSH 来源（{@code sshTarget} / {@code sshConfigPath} / {@code sshProfile}）以主进程
 * {@code backends.json} 为唯一真源，鉴权复用 {@link authFetchFor}。</p>
 */

const PENDING_UPGRADE_TARGET_KEY = 'lx.ssh.pendingUpgradeTarget';
const DEPLOY_TIMEOUT_MS = 600_000;

interface ParsedSemver {
  readonly major: number;
  readonly minor: number;
  readonly patch: number;
  readonly prerelease: string | null;
}

function getSessionStorage(): Storage | null {
  try {
    return typeof sessionStorage === 'undefined' ? null : sessionStorage;
  } catch {
    return null;
  }
}

function parseSemver(raw: string | null | undefined): ParsedSemver | null {
  if (!raw) return null;
  const trimmed = raw.trim();
  if (!trimmed || trimmed.toLowerCase() === 'dev') return null;
  const match = /^v?(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?(?:\+[0-9A-Za-z.-]+)?$/.exec(trimmed);
  if (!match) return null;
  return {
    major: Number(match[1]),
    minor: Number(match[2]),
    patch: Number(match[3]),
    prerelease: match[4] ?? null,
  };
}

function comparePrerelease(left: string, right: string): number {
  const leftParts = left.split('.');
  const rightParts = right.split('.');
  const len = Math.max(leftParts.length, rightParts.length);
  for (let i = 0; i < len; i += 1) {
    const a = leftParts[i];
    const b = rightParts[i];
    if (a === undefined) return -1;
    if (b === undefined) return 1;
    if (a === b) continue;
    const aNum = /^\d+$/.test(a);
    const bNum = /^\d+$/.test(b);
    if (aNum && bNum) return Number(a) - Number(b);
    if (aNum) return -1;
    if (bNum) return 1;
    return a.localeCompare(b);
  }
  return 0;
}

function compareSemver(left: ParsedSemver, right: ParsedSemver): number {
  if (left.major !== right.major) return left.major - right.major;
  if (left.minor !== right.minor) return left.minor - right.minor;
  if (left.patch !== right.patch) return left.patch - right.patch;
  if (left.prerelease === right.prerelease) return 0;
  // 同一主次修订号下，预发布版视为旧于正式版
  if (left.prerelease === null) return 1;
  if (right.prerelease === null) return -1;
  return comparePrerelease(left.prerelease, right.prerelease);
}

/**
 * 判断远端后端版本是否落后于当前桌面端版本。
 *
 * <p>任一侧为空、{@code dev} 或非 semver 格式时一律返回 {@code false}，避免开发态或非法值误报。</p>
 */
export function isRemoteVersionOutdated(
  remoteVersion: string | null | undefined,
  localVersion: string | null | undefined,
): boolean {
  const remote = parseSemver(remoteVersion);
  const local = parseSemver(localVersion);
  if (!remote || !local) return false;
  return compareSemver(remote, local) < 0;
}

/** 切回本机后端前暂存待升级的 SSH 目标（一次性跨重载接力）。 */
export function savePendingSshUpgradeTarget(target: string): void {
  const cleaned = target.trim();
  if (!cleaned) return;
  const storage = getSessionStorage();
  if (!storage) return;
  try {
    storage.setItem(PENDING_UPGRADE_TARGET_KEY, cleaned);
  } catch {
    // 忽略存储异常
  }
}

/** 取出并清除一次性待升级的 SSH 目标。 */
export function consumePendingSshUpgradeTarget(): string | null {
  const storage = getSessionStorage();
  if (!storage) return null;
  try {
    const value = storage.getItem(PENDING_UPGRADE_TARGET_KEY)?.trim() || null;
    storage.removeItem(PENDING_UPGRADE_TARGET_KEY);
    return value;
  } catch {
    return null;
  }
}

/**
 * 显式直连本机后端执行远端 SSH 升级。
 *
 * <p>默认固定 {@code configSyncMode: 'NONE'}，保证升级只替换载荷、不覆写远端已有配置。</p>
 */
export async function deployRemoteViaLocalBackend(request: RemoteDeployRequest): Promise<RemoteDeployResult> {
  if (!isDesktopApp()) {
    throw new Error('仅桌面端支持通过本机后端升级远端');
  }
  const localOrigin = window.desktopAPI?.defaultBackendOrigin?.trim().replace(/\/+$/, '');
  if (!localOrigin) {
    throw new Error('未获取到本机后端地址');
  }

  const trimmedConfig = request.configPath?.trim();
  const trimmedProfile = request.profile?.trim();
  const body = JSON.stringify({
    target: request.target.trim(),
    ...(trimmedConfig ? {configPath: trimmedConfig} : {}),
    ...(trimmedProfile ? {profile: trimmedProfile} : {}),
    configSyncMode: request.configSyncMode ?? 'NONE',
  });

  const controller = new AbortController();
  const timer = window.setTimeout(() => controller.abort(), DEPLOY_TIMEOUT_MS);
  try {
    const response = await authFetchFor(localOrigin, `${localOrigin}/ssh/remote/deploy`, {
      method: 'POST',
      headers: {'Content-Type': 'application/json'},
      body,
      signal: controller.signal,
    });
    if (!response.ok) {
      throw new Error(`本机后端请求失败（HTTP ${response.status}）`);
    }
    const envelope = (await response.json()) as Result<RemoteDeployResult>;
    if (!isOk(envelope.code) || !envelope.data) {
      throw new Error(envelope.errMsg?.trim() || '远端升级请求失败');
    }
    return envelope.data;
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw new Error('远端升级超时，请检查 SSH 连接后重试');
    }
    throw error;
  } finally {
    window.clearTimeout(timer);
  }
}
