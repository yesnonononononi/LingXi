import http from './interceptor';
import type {Result} from './types';

/**
 * SSH 主机控制面接口层。
 *
 * <p>对齐后端 {@code SshHostController}（{@code /ssh/hosts}）：读取本机 ssh config 主机清单，
 * 并对指定目标执行连通性、known_hosts 指纹与公钥认证探测。</p>
 */

export interface SshConfigHost {
  readonly alias: string;
  readonly hostName: string;
  readonly user: string | null;
  readonly port: number;
  readonly identityFiles: readonly string[];
  readonly proxyJump: string | null;
}

export interface SshConfigView {
  readonly configPath: string;
  readonly exists: boolean;
  readonly hosts: readonly SshConfigHost[];
  readonly warnings: readonly string[];
}

export interface SshTarget {
  readonly host: string;
  readonly port: number;
  readonly user: string | null;
  readonly identityFiles: readonly string[];
  readonly proxyJump: string | null;
}

export type SshHostKeyStatus = 'NOT_REACHED' | 'MATCHED' | 'UNKNOWN' | 'MISMATCH';

export type SshProbeFailureCode =
  | 'PROXY_JUMP_UNSUPPORTED'
  | 'DNS_FAILED'
  | 'CONNECT_TIMEOUT'
  | 'CONNECT_REFUSED'
  | 'CONNECT_FAILED'
  | 'HANDSHAKE_TIMEOUT'
  | 'HANDSHAKE_FAILED'
  | 'HOST_KEY_UNKNOWN'
  | 'HOST_KEY_MISMATCH'
  | 'NO_IDENTITY'
  | 'AUTH_TIMEOUT'
  | 'AUTH_FAILED';

export interface SshProbeFailure {
  readonly code: SshProbeFailureCode;
  readonly message: string;
}

export interface SshProbeResult {
  readonly target: SshTarget;
  readonly banner: string | null;
  readonly hostKeyFingerprint: string | null;
  readonly hostKeyStatus: SshHostKeyStatus;
  readonly failure: SshProbeFailure | null;
  readonly elapsedMillis: number;
}

export interface SshProbeRequest {
  readonly target: string;
  readonly configPath?: string | null;
}

export type RemoteDeployStage =
  | 'PROBE'
  | 'PLATFORM_CHECK'
  | 'BUNDLE_RESOLVE'
  | 'UPLOAD'
  | 'SYNC_CONFIG'
  | 'START'
  | 'TUNNEL'
  | 'WAIT_READY'
  | 'BOOTSTRAP';

export type RemoteDeployFailureCode =
  | 'HOST_KEY_UNKNOWN'
  | 'HOST_KEY_MISMATCH'
  | 'SSH_AUTH_FAILED'
  | 'PROXY_JUMP_UNSUPPORTED'
  | 'UNSUPPORTED_PLATFORM'
  | 'UNSUPPORTED_LIBC'
  | 'MISSING_TAR'
  | 'BUNDLE_UNAVAILABLE'
  | 'RUNTIME_UNAVAILABLE'
  | 'BUNDLE_VERIFY_FAILED'
  | 'BUNDLE_DOWNLOAD_FAILED'
  | 'UPLOAD_FAILED'
  | 'CONFIG_SYNC_FAILED'
  | 'START_FAILED'
  | 'READY_TIMEOUT'
  | 'TUNNEL_FAILED'
  | 'IDENTITY_UNAVAILABLE'
  | 'PROTOCOL_INCOMPATIBLE';

export type ConfigSyncMode = 'NONE' | 'SEED_IF_EMPTY' | 'OVERWRITE';

export type ConfigSyncStatus =
  | 'SKIPPED_DISABLED'
  | 'SKIPPED_EXISTING'
  | 'SKIPPED_EMPTY_LOCAL'
  | 'SYNCED'
  | 'OVERWRITTEN';

export interface ConfigSyncReport {
  readonly status: ConfigSyncStatus;
  readonly syncedCounts: Readonly<Record<string, number>>;
  readonly clearedFields: readonly string[];
  readonly backupPath: string | null;
}

export interface RemoteDeployFailure {
  readonly stage: RemoteDeployStage;
  readonly code: RemoteDeployFailureCode;
  readonly message: string;
}

export interface RemoteDeployResult {
  readonly target: string;
  readonly remoteRoot: string;
  readonly baseUrl: string | null;
  readonly instanceId: string | null;
  readonly fingerprint: string | null;
  readonly appVersion: string | null;
  readonly protocolVersion: number | null;
  readonly bootstrapCode: string | null;
  readonly configSync: ConfigSyncReport | null;
  readonly failure: RemoteDeployFailure | null;
}

export interface RemoteDeployRequest {
  readonly target: string;
  readonly configPath?: string | null;
  readonly profile?: string | null;
  readonly configSyncMode?: ConfigSyncMode;
}

/** 探测包含 TCP/握手/认证三段，宽于默认 10s 交互预算。 */
const PROBE_TIMEOUT_MS = 30_000;
/** 首次部署含分层 tar.gz 上传与远端 Spring 启动等待，需显式给足超时预算。 */
const DEPLOY_TIMEOUT_MS = 600_000;

export const SshHostAPI = {
  /** 列出 ssh config 中声明的 Host；configPath 留空时后端默认读取 ~/.ssh/config。 */
  list(configPath?: string | null): Promise<Result<SshConfigView>> {
    const trimmed = configPath?.trim();
    return http.get<unknown, Result<SshConfigView>>('/ssh/hosts', {
      params: trimmed ? {configPath: trimmed} : undefined,
    });
  },

  /** 探测一台 SSH 主机：target 可为 config 别名或 [user@]host[:port]。 */
  probe(request: SshProbeRequest): Promise<Result<SshProbeResult>> {
    const trimmedConfig = request.configPath?.trim();
    return http.post<unknown, Result<SshProbeResult>>(
      '/ssh/hosts/probe',
      {
        target: request.target.trim(),
        ...(trimmedConfig ? {configPath: trimmedConfig} : {}),
      },
      {timeout: PROBE_TIMEOUT_MS},
    );
  },

  /** 部署或复用远端后端，并建立本地 SSH 端口转发隧道。 */
  deploy(request: RemoteDeployRequest): Promise<Result<RemoteDeployResult>> {
    const trimmedConfig = request.configPath?.trim();
    const trimmedProfile = request.profile?.trim();
    return http.post<unknown, Result<RemoteDeployResult>>(
      '/ssh/remote/deploy',
      {
        target: request.target.trim(),
        ...(trimmedConfig ? {configPath: trimmedConfig} : {}),
        ...(trimmedProfile ? {profile: trimmedProfile} : {}),
        ...(request.configSyncMode ? {configSyncMode: request.configSyncMode} : {}),
      },
      {timeout: DEPLOY_TIMEOUT_MS},
    );
  },
};
