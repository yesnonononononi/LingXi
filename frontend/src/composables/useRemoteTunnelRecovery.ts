/**
 * 重载后的远端 SSH 隧道自愈。
 *
 * <p>临时 SSH 隧道的本地转发端口随会话生灭：会话断开后，台账 {@code backends.json} 与渲染层
 * {@code localStorage} 里记的仍是那个已经拒连的端口，而重载不会重开隧道。首屏请求于是全打向死地址，
 * 界面上只剩「后端服务不可用」，用户除了手动点一次「切换后端」没有别的出路。</p>
 *
 * <p>这里只补那一件事：当前后端不是本机默认后端、连不上、且台账里这条记录带 SSH 来源时，
 * 按指数退避重开隧道并切到新端口。本机默认后端由首屏门控负责拉起；手填地址与局域网后端没有
 * 隧道可开，重试也换不来可用地址，都不进入重试。</p>
 */

import {onMounted, onScopeDispose} from 'vue';
import {t} from '../i18n';
import {toast} from './useToast';
import type {RemoteBackendEntry} from '../utils/platform';
import {isDesktopApp, resolveBackendOrigin} from '../utils/apiConfig';
import {
  findCurrentBackend,
  isBackendReady,
  isLocalBackendOrigin,
  isSwitchingBackend,
  listRemoteBackends,
  switchRemoteBackend,
} from '../utils/remoteBackend';
import {
  closeRemoteTunnelsViaLocalBackend,
  openRemoteTunnelViaLocalBackend,
  type RemoteTunnelRequest,
  type RemoteTunnelResult,
} from '../utils/remoteTunnel';

/** 一次重载里最多重开多少次隧道。 */
export const TUNNEL_RECOVERY_MAX_ATTEMPTS = 20;
/** 首次退避间隔，此后每次翻倍。 */
const TUNNEL_RECOVERY_BASE_DELAY_MS = 500;
/** 单次退避上限。 */
const TUNNEL_RECOVERY_MAX_DELAY_MS = 10_000;
/** 自愈探针的超时：比切换路径宽松，慢隧道不该被当成断线而摘掉。 */
const RECOVERY_PROBE_TIMEOUT_MS = 5_000;

/**
 * 重试也修不好的失败码：主机 key 不认识/不一致、认证被拒、跳板机不支持、协议版本不兼容。
 * 继续重试只会白连 —— 认证失败连打 20 次还可能把本机 IP 送进远端封禁名单。
 */
const PERMANENT_FAILURE_CODES: ReadonlySet<string> = new Set([
  'HOST_KEY_UNKNOWN',
  'HOST_KEY_MISMATCH',
  'SSH_AUTH_FAILED',
  'PROXY_JUMP_UNSUPPORTED',
  'PROTOCOL_INCOMPATIBLE',
]);

/** 自愈依赖：默认走真实实现，测试注入假实现以观测退避节奏。 */
export interface TunnelRecoveryDeps {
  probeReady: (origin: string) => Promise<boolean>;
  listBackends: () => Promise<RemoteBackendEntry[]>;
  openTunnel: (request: RemoteTunnelRequest) => Promise<RemoteTunnelResult>;
  switchBackend: (baseUrl: string) => Promise<boolean>;
  closeTunnels: () => Promise<void>;
  sleep: (ms: number) => Promise<void>;
}

const DEFAULT_DEPS: TunnelRecoveryDeps = {
  probeReady: origin => isBackendReady(origin, RECOVERY_PROBE_TIMEOUT_MS),
  listBackends: listRemoteBackends,
  openTunnel: openRemoteTunnelViaLocalBackend,
  switchBackend: switchRemoteBackend,
  closeTunnels: closeRemoteTunnelsViaLocalBackend,
  sleep: ms => new Promise<void>(resolve => setTimeout(resolve, ms)),
};

/** 本模块正在跑的一轮自愈：同一时刻只允许一轮，避免并发重开互相掐死同一条隧道。 */
let inFlight = false;
/** 挂载代次：重新挂载或卸载都会推进它，上一轮的循环据此自行退出。 */
let recoveryGeneration = 0;

/**
 * 第 {@code retry} 次重试前的等待时长：500ms 起逐次翻倍，封顶 10 秒。
 *
 * @param retry 1 起的重试序号；第 1 次尝试立即开隧道，不等待
 */
function recoveryRetryDelayMs(retry: number): number {
  const doublings = Math.max(0, retry - 1);
  return Math.min(TUNNEL_RECOVERY_BASE_DELAY_MS * 2 ** doublings, TUNNEL_RECOVERY_MAX_DELAY_MS);
}

/** 再也修不好时把原因说出来：静默停手等于让用户对着不可用的后端猜。 */
function announceGiveUp(reason: string): void {
  toast(t('settings.remote.tunnelRecoveryStopped', {reason}), 'danger');
}

/** 新隧道后面那台后端是不是台账里记录的那台：身份字段缺失或任一项对不上都算不是。 */
function identityMismatch(result: RemoteTunnelResult, entry: RemoteBackendEntry): boolean {
  return result.instanceId !== entry.instanceId || result.fingerprint !== entry.fingerprint;
}

/**
 * 重载后接回远端隧道：当前后端不可用且带 SSH 来源时，按指数退避重开并切到新端口。
 *
 * @param deps      依赖注入（测试用）
 * @param shouldStop 调用方给的取消信号：重挂载或卸载后由它叫停
 * @returns 是否已恢复（已切到新隧道，或复探发现原地址重新可用）
 */
export async function recoverRemoteTunnelOnBoot(
  deps: TunnelRecoveryDeps = DEFAULT_DEPS,
  shouldStop: () => boolean = () => false,
): Promise<boolean> {
  if (inFlight || !isDesktopApp()) return false;
  const origin = resolveBackendOrigin();
  if (!origin || isLocalBackendOrigin(origin)) return false;

  inFlight = true;
  try {
    const entry = findCurrentBackend(await deps.listBackends(), null, origin);
    const target = entry?.sshTarget?.trim();
    // 手填地址与局域网后端没有隧道可开：重试也换不来一个能连上的地址
    if (!entry || !target) return false;
    if (await deps.probeReady(origin)) return false;

    const request: RemoteTunnelRequest = {
      target,
      configPath: entry.sshConfigPath ?? null,
      profile: entry.sshProfile ?? null,
    };
    let reason = '';
    for (let attempt = 1; attempt <= TUNNEL_RECOVERY_MAX_ATTEMPTS; attempt += 1) {
      if (attempt > 1) await deps.sleep(recoveryRetryDelayMs(attempt - 1));
      // 重试期间用户可能已经自己切了后端或改了地址：那就不再替他做决定
      if (shouldStop() || isSwitchingBackend() || resolveBackendOrigin() !== origin) return false;
      // 探测超时也可能只是慢：原地址若已恢复，就不再摘掉本来还能用的隧道
      if (attempt > 1 && (await deps.probeReady(origin))) return true;
      try {
        const result = await deps.openTunnel(request);
        // 开隧道要几秒到三十秒：这期间用户可能自己切了后端、改了地址或卸载了页面
        if (shouldStop() || isSwitchingBackend() || resolveBackendOrigin() !== origin) return false;
        if (result.failure !== null || !result.baseUrl) {
          reason = result.failure?.message || result.failure?.code || target;
          if (result.failure && PERMANENT_FAILURE_CODES.has(result.failure.code)) {
            announceGiveUp(reason);
            return false;
          }
          continue;
        }
        // 远端被重建、或 ssh 别名改指到别的主机：新端口后面不是台账记录的那台，不切也不留
        if (identityMismatch(result, entry)) {
          await deps.closeTunnels();
          toast(t('settings.remote.tunnelIdentityMismatch', {target}), 'danger');
          return false;
        }
        return await deps.switchBackend(result.baseUrl);
      } catch (error) {
        // 本机后端未就绪、开隧道超时这类失败按一次失败计，下一轮退避再试
        reason = error instanceof Error && error.message ? error.message : target;
      }
    }
    announceGiveUp(reason || target);
    return false;
  } finally {
    inFlight = false;
  }
}

/** 页面重载（含切换后端之后的同一次重载）挂载时接上远端隧道自愈。 */
export function useRemoteTunnelRecovery(): void {
  onMounted(() => {
    recoveryGeneration += 1;
    const mine = recoveryGeneration;
    void recoverRemoteTunnelOnBoot(DEFAULT_DEPS, () => mine !== recoveryGeneration);
  });
  onScopeDispose(() => {
    recoveryGeneration += 1;
  });
}
