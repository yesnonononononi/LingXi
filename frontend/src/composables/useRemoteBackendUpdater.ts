import {ref, watch, type Ref} from 'vue';
import {isOk} from '../utils/api';
import {isDesktopApp, isLocalBackend, resolveApiUrl, resolveBackendOrigin} from '../utils/apiConfig';
import {listRemoteBackends, switchRemoteBackend} from '../utils/remoteBackend';
import {
  deployRemoteViaLocalBackend,
  isRemoteVersionOutdated,
  savePendingSshUpgradeTarget,
} from '../utils/remoteBackendUpdate';
import {loadRecentSshHosts} from '../utils/sshRecentHosts';
import type {Result} from '../services/types';

export type RemoteUpdateStage = 'idle' | 'available' | 'upgrading' | 'error';

interface RemoteIdentityData {
  readonly instanceId?: string;
  readonly appVersion?: string;
}

interface SshSource {
  readonly target: string;
  readonly configPath: string | null;
  readonly profile: string | null;
}

const IDENTITY_TIMEOUT_MS = 5_000;

/**
 * 远端后端版本衔接状态机：连着旧版远端后端时自动提示可升级，
 * 并在主进程已记录 SSH 来源时经本机后端一键原地升级并重连新隧道。
 */
export function useRemoteBackendUpdater(options: {
  readonly localVersion: Ref<string>;
  readonly backendReady: Ref<boolean>;
}) {
  const stage = ref<RemoteUpdateStage>('idle');
  const remoteVersion = ref('');
  const instanceId = ref('');
  const hostLabel = ref('');
  const canDirectUpgrade = ref(false);
  const errorMessage = ref('');

  let checked = false;
  let activeSsh: SshSource | null = null;
  let fallbackSshTarget: string | null = null;

  async function detectOnce(): Promise<void> {
    if (checked) return;
    if (!isDesktopApp()) return;
    const localVer = options.localVersion.value.trim();
    if (!options.backendReady.value || !localVer) return;
    checked = true;

    if (await isLocalBackend()) {
      return;
    }

    const controller = new AbortController();
    const timer = window.setTimeout(() => controller.abort(), IDENTITY_TIMEOUT_MS);
    let identity: RemoteIdentityData | null = null;
    try {
      const response = await fetch(resolveApiUrl('/remote/identity'), {
        method: 'GET',
        signal: controller.signal,
      });
      if (!response.ok) return;
      const envelope = (await response.json()) as Result<RemoteIdentityData>;
      if (!isOk(envelope.code) || !envelope.data) return;
      identity = envelope.data;
    } catch {
      // 版本检测属于非阻塞提醒，网络异常静默跳过
      return;
    } finally {
      window.clearTimeout(timer);
    }

    const remoteVer = identity.appVersion?.trim() ?? '';
    const id = identity.instanceId?.trim() ?? '';
    if (!isRemoteVersionOutdated(remoteVer, localVer)) {
      return;
    }

    const known = await listRemoteBackends();
    const origin = resolveBackendOrigin();
    const matchedBackend = known.find(item => (id && item.instanceId === id) || item.baseUrl === origin);
    const alias = matchedBackend?.alias?.trim() ?? '';
    const sshTarget = matchedBackend?.sshTarget?.trim() ?? '';

    activeSsh = sshTarget
      ? {
          target: sshTarget,
          configPath: matchedBackend?.sshConfigPath?.trim() || null,
          profile: matchedBackend?.sshProfile?.trim() || null,
        }
      : null;
    fallbackSshTarget = null;
    if (!activeSsh && alias) {
      const recentMatch = loadRecentSshHosts().find(
        item => item.target.toLowerCase() === alias.toLowerCase(),
      );
      fallbackSshTarget = recentMatch?.target ?? null;
    }

    instanceId.value = id;
    remoteVersion.value = remoteVer;
    hostLabel.value = activeSsh?.target || alias || origin;
    canDirectUpgrade.value = Boolean(activeSsh);
    errorMessage.value = '';
    stage.value = 'available';
  }

  watch(
    [options.backendReady, options.localVersion],
    () => {
      void detectOnce();
    },
    {immediate: true},
  );

  async function upgrade(): Promise<boolean> {
    if (stage.value === 'upgrading') return false;
    if (!activeSsh) {
      const localOrigin = window.desktopAPI?.defaultBackendOrigin?.trim();
      if (!localOrigin) {
        errorMessage.value = '未获取到本机后端地址';
        stage.value = 'error';
        return false;
      }
      if (fallbackSshTarget) {
        savePendingSshUpgradeTarget(fallbackSshTarget);
      }
      void switchRemoteBackend(localOrigin);
      return true;
    }

    const source = activeSsh;
    stage.value = 'upgrading';
    errorMessage.value = '';
    try {
      const deployed = await deployRemoteViaLocalBackend({
        target: source.target,
        configPath: source.configPath,
        profile: source.profile,
        configSyncMode: 'NONE',
      });
      if (deployed.failure !== null) {
        errorMessage.value = deployed.failure.message || deployed.failure.code;
        stage.value = 'error';
        return false;
      }
      if (!deployed.baseUrl) {
        errorMessage.value = '升级完成但未返回新隧道地址';
        stage.value = 'error';
        return false;
      }
      void switchRemoteBackend(deployed.baseUrl);
      return true;
    } catch (error) {
      errorMessage.value = error instanceof Error ? error.message : '远端升级失败';
      stage.value = 'error';
      return false;
    }
  }

  return {
    stage,
    remoteVersion,
    instanceId,
    hostLabel,
    canDirectUpgrade,
    errorMessage,
    upgrade,
  };
}
