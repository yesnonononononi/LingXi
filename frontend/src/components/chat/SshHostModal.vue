<script setup lang="ts">
/**
 * 连接 SSH 主机弹窗：读取本机 ssh config、过滤/选择主机并对目标执行一次 SSH 探测。
 *
 * <p>复用了全局 {@code LxModal}（统一遮罩与 Esc 关闭策略）和 {@code LxInput}（全站统一输入框外观）。
 * 远端后端自动安装尚未接入：探测通过后将目标记入本地「最近使用」（按 updatedAt 倒序），
 * 并清晰呈现下一阶段待接入状态，不伪造已切换后端。</p>
 */
import {computed, nextTick, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import LxInput from '../common/LxInput.vue';
import {useI18n} from '../../i18n';
import {
  SshHostAPI,
  type ConfigSyncMode,
  type RemoteDeployResult,
  type RemoteDeployStage,
  type SshConfigHost,
  type SshConfigView,
  type SshHostKeyStatus,
  type SshProbeFailureCode,
  type SshProbeResult,
} from '../../services/sshHost';
import {describeBackendIpcError} from '../../composables/useRemotePairing';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {isDesktopApp} from '../../utils/apiConfig';
import {isDesktop, openFilePicker} from '../../utils/platform';
import {listRemoteBackends, switchRemoteBackend} from '../../utils/remoteBackend';
import {
  filterSshConfigHosts,
  formatSshEndpoint,
  loadRecentSshHosts,
  recordRecentSshHost,
  type RecentSshHost,
} from '../../utils/sshRecentHosts';

const props = withDefaults(defineProps<{
  readonly open: boolean;
  readonly initialTarget?: string;
  readonly autoProbe?: boolean;
}>(), {
  initialTarget: '',
  autoProbe: false,
});

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'openRemoteAccess'): void;
  (e: 'recentUpdated'): void;
}>();

const {t} = useI18n();

const targetInputRef = ref<{focus: () => void} | null>(null);

type SshModalSubTab = 'connect' | 'options';
const activeSubTab = ref<SshModalSubTab>('connect');

const targetInput = ref('');
/** 接入远端后端时上报的设备展示名；留空时由宿主用本机主机名补。 */
const deviceNameInput = ref('');
const customConfigPath = ref('');
const pickingConfigFile = ref(false);
const canPickConfigFile = computed(() => isDesktop());

const loadingHosts = ref(false);
const configView = ref<SshConfigView | null>(null);
const listError = ref<string | null>(null);
const recentHosts = ref<RecentSshHost[]>([]);

const probing = ref(false);
const probeTargetLabel = ref('');
const probeResult = ref<SshProbeResult | null>(null);
const probeError = ref<string | null>(null);

const deploying = ref(false);
const deployResult = ref<RemoteDeployResult | null>(null);
const deployError = ref<string | null>(null);
const syncConfigEnabled = ref(true);
const overwriteRemoteConfig = ref(false);

const effectiveConfigSyncMode = computed<ConfigSyncMode>(() => {
  if (!syncConfigEnabled.value) return 'NONE';
  return overwriteRemoteConfig.value ? 'OVERWRITE' : 'SEED_IF_EMPTY';
});

watch(syncConfigEnabled, (enabled) => {
  if (!enabled) overwriteRemoteConfig.value = false;
});

const busy = computed(() => probing.value || deploying.value);

const deployHasFailure = computed(() => Boolean(deployError.value || deployResult.value?.failure));
const deployNeedsManualPairing = computed(() =>
  Boolean(deployResult.value && !deployResult.value.failure && deployResult.value.baseUrl && !deployError.value),
);

const deployBadgeText = computed(() => {
  if (deploying.value) return t('chat.ssh.deployingBadge');
  if (deployHasFailure.value) return t('chat.ssh.deployFailedBadge');
  if (deployNeedsManualPairing.value) return t('chat.ssh.deployManualPairBadge');
  return t('chat.ssh.deployReadyBadge');
});

const deployBadgeClass = computed(() => {
  if (deployHasFailure.value) return 'text-lx-danger';
  if (deployNeedsManualPairing.value) return 'text-lx-warning';
  return 'text-lx-muted';
});

function deployStageLabel(stage: RemoteDeployStage): string {
  return t(`chat.ssh.deployStage.${stage}`);
}

function clearDeployState(): void {
  deployResult.value = null;
  deployError.value = null;
}

const hostByAlias = computed(() => {
  const map = new Map<string, SshConfigHost>();
  for (const host of configView.value?.hosts ?? []) {
    map.set(host.alias.toLowerCase(), host);
  }
  return map;
});

const filteredRecentHosts = computed(() => {
  const needle = targetInput.value.trim().toLowerCase();
  return recentHosts.value
    .map(item => ({
      recent: item,
      matchedConfig: hostByAlias.value.get(item.target.toLowerCase()) ?? null,
    }))
    .filter(({recent, matchedConfig}) => {
      if (!needle) return true;
      if (recent.target.toLowerCase().includes(needle)) return true;
      if (!matchedConfig) return false;
      return (
        matchedConfig.hostName.toLowerCase().includes(needle) ||
        (matchedConfig.user?.toLowerCase().includes(needle) ?? false)
      );
    });
});

const recentKeySet = computed(
  () => new Set(recentHosts.value.map(item => item.target.toLowerCase())),
);

const filteredConfigHosts = computed(() =>
  filterSshConfigHosts(configView.value?.hosts ?? [], targetInput.value)
    .filter(host => !recentKeySet.value.has(host.alias.toLowerCase())),
);

const showHostListSection = computed(
  () =>
    loadingHosts.value ||
    filteredRecentHosts.value.length > 0 ||
    filteredConfigHosts.value.length > 0 ||
    Boolean(targetInput.value.trim()) ||
    !listError.value,
);

const displayedConfigPath = computed(() => {
  if (customConfigPath.value.trim()) {
    return customConfigPath.value.trim();
  }
  const serverPath = configView.value?.configPath?.trim();
  return serverPath
    ? `${serverPath}${t('chat.ssh.configDefaultSuffix')}`
    : t('chat.ssh.configDefault');
});

const resolvedTargetText = computed(() => {
  const target = probeResult.value?.target;
  if (!target) return '';
  return formatSshEndpoint({
    hostName: target.host,
    user: target.user,
    port: target.port,
  });
});

function knownHostsStatusText(status: SshHostKeyStatus): string {
  switch (status) {
    case 'MATCHED':
      return t('chat.ssh.knownHostsMatched');
    case 'UNKNOWN':
      return t('chat.ssh.knownHostsUnknown');
    case 'MISMATCH':
      return t('chat.ssh.knownHostsMismatch');
    default:
      return t('chat.ssh.knownHostsNotReached');
  }
}

function failureTitle(code: SshProbeFailureCode): string {
  return t(`chat.ssh.failureTitle.${code}`);
}

function failureHint(code: SshProbeFailureCode): string {
  return t(`chat.ssh.failureHint.${code}`);
}

async function fetchConfigHosts(): Promise<void> {
  loadingHosts.value = true;
  listError.value = null;
  try {
    const res = await SshHostAPI.list(customConfigPath.value || null);
    if (!isOk(res.code)) {
      configView.value = null;
      listError.value = (res.errMsg ?? '').trim() || t('chat.ssh.listRequestFailed');
      return;
    }
    configView.value = res.data ?? null;
  } catch (err) {
    configView.value = null;
    listError.value = resolveUserFacingMessage(err, t('chat.ssh.listRequestFailed'));
  } finally {
    loadingHosts.value = false;
  }
}

async function runProbe(rawTarget: string): Promise<void> {
  const cleaned = rawTarget.trim();
  if (!cleaned || busy.value) {
    targetInputRef.value?.focus();
    return;
  }
  targetInput.value = cleaned;
  probeTargetLabel.value = cleaned;
  probing.value = true;
  probeResult.value = null;
  probeError.value = null;
  clearDeployState();

  try {
    const res = await SshHostAPI.probe({
      target: cleaned,
      configPath: customConfigPath.value || null,
    });
    if (!isOk(res.code) || !res.data) {
      probeError.value = (res.errMsg ?? '').trim() || t('chat.ssh.probeRequestFailed');
      return;
    }
    probeResult.value = res.data;
    if (res.data.failure === null) {
      recentHosts.value = recordRecentSshHost(cleaned, customConfigPath.value || null);
      emit('recentUpdated');
    }
  } catch (err) {
    probeError.value = resolveUserFacingMessage(err, t('chat.ssh.probeRequestFailed'));
  } finally {
    probing.value = false;
  }
}

async function runDeploy(): Promise<void> {
  const target = (probeTargetLabel.value || targetInput.value).trim();
  if (!target || busy.value) return;

  deploying.value = true;
  clearDeployState();
  try {
    const res = await SshHostAPI.deploy({
      target,
      configPath: customConfigPath.value || null,
      configSyncMode: effectiveConfigSyncMode.value,
    });
    if (!isOk(res.code) || !res.data) {
      deployError.value = (res.errMsg ?? '').trim() || t('chat.ssh.deployRequestFailed');
      return;
    }
    const deployed = res.data;
    deployResult.value = deployed;
    if (deployed.failure !== null) return;
    if (!deployed.baseUrl) {
      deployError.value = t('chat.ssh.deployRequestFailed');
      return;
    }

    recentHosts.value = recordRecentSshHost(target, customConfigPath.value || null);
    emit('recentUpdated');

    const desktopApi = isDesktopApp() ? window.desktopAPI : undefined;
    if (desktopApi?.bootstrapRemote) {
      if (deployed.bootstrapCode) {
        try {
          await desktopApi.bootstrapRemote({
            baseUrl: deployed.baseUrl,
            code: deployed.bootstrapCode,
            deviceName: deviceNameInput.value.trim() || undefined,
            alias: target,
            kind: 'DESKTOP',
            sshTarget: target,
            sshConfigPath: customConfigPath.value.trim() || undefined,
          });
        } catch (err) {
          deployError.value = t('chat.ssh.deployPairFailed', {
            reason: describeBackendIpcError(err, t('chat.ssh.deployRequestFailed')),
          });
          return;
        }
        await switchRemoteBackend(deployed.baseUrl);
        emit('close');
        return;
      }

      // 启动期接入码已消费：若本机记录过该 instanceId 则直接切换，由宿主按指纹认领新隧道端口
      const known = await listRemoteBackends();
      const matched = deployed.instanceId
        ? known.find(item => item.instanceId === deployed.instanceId)
        : null;
      if (matched) {
        await switchRemoteBackend(deployed.baseUrl);
        emit('close');
      }
      return;
    }

    await switchRemoteBackend(deployed.baseUrl);
    emit('close');
  } catch (err) {
    deployError.value = resolveUserFacingMessage(err, t('chat.ssh.deployRequestFailed'));
  } finally {
    deploying.value = false;
  }
}

async function handleSwitchDeployedBackend(): Promise<void> {
  const baseUrl = deployResult.value?.baseUrl;
  if (!baseUrl) return;
  deploying.value = true;
  try {
    await switchRemoteBackend(baseUrl);
  } finally {
    deploying.value = false;
  }
  emit('close');
}

function handleFormSubmit(): void {
  void runProbe(targetInput.value);
}

async function handlePickConfigFile(): Promise<void> {
  if (pickingConfigFile.value || busy.value) return;
  pickingConfigFile.value = true;
  try {
    const picked = await openFilePicker();
    if (!picked) return;
    customConfigPath.value = picked.trim();
    probeResult.value = null;
    probeError.value = null;
    clearDeployState();
    await fetchConfigHosts();
  } finally {
    pickingConfigFile.value = false;
  }
}

function resetConfigPath(): void {
  customConfigPath.value = '';
  probeResult.value = null;
  probeError.value = null;
  clearDeployState();
  void fetchConfigHosts();
}

function handleOpenManageBackends(): void {
  emit('close');
  emit('openRemoteAccess');
}

function handlePickHostFromList(target: string): void {
  activeSubTab.value = 'connect';
  void runProbe(target);
}

watch(
  () => props.open,
  async (isOpen) => {
    if (!isOpen) return;
    activeSubTab.value = 'connect';
    recentHosts.value = loadRecentSshHosts();
    probeResult.value = null;
    probeError.value = null;
    clearDeployState();
    overwriteRemoteConfig.value = false;
    deviceNameInput.value = '';
    targetInput.value = props.initialTarget.trim();
    await fetchConfigHosts();
    await nextTick();
    targetInputRef.value?.focus();
    if (props.autoProbe && props.initialTarget.trim()) {
      void runProbe(props.initialTarget.trim());
    }
  },
);

const panelClass =
  'w-full max-w-[540px] bg-lx-surface dark:bg-lx-panel-surface rounded-2xl shadow-lx-2 border border-lx-border-faint dark:border-lx-border-subtle p-5 flex flex-col gap-4';
const underlineTabBase =
  'relative inline-flex items-center gap-1.5 pb-2.5 text-xs transition cursor-pointer';
const primaryBtn =
  'shrink-0 rounded-xl bg-lx-accent px-4 py-2 text-xs font-medium text-lx-on-accent transition hover:bg-lx-accent-hover cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
const secondaryBtn =
  'shrink-0 rounded-lg border border-lx-border-subtle bg-lx-surface px-2.5 py-1 text-xs text-lx-secondary transition hover:bg-lx-surface-hover hover:text-lx-primary cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';
</script>

<template>
  <LxModal
    :open="open"
    :close-on-backdrop="false"
    :close-on-esc="!busy"
    overlay-class="z-[99990] bg-lx-surface-hover backdrop-blur-sm transition-all duration-200 select-none"
    :panel-class="panelClass"
    :aria-label="t('chat.ssh.modalTitle')"
    transition-name="lx-modal"
    @close="emit('close')"
  >
    <!-- 标题栏 -->
    <div class="flex items-start justify-between gap-3">
      <h3 class="text-base font-semibold text-lx-primary dark:text-lx-primary-soft">
        {{ t('chat.ssh.modalTitle') }}
      </h3>
      <button
        type="button"
        class="p-1 rounded-md text-lx-muted transition-colors hover:text-lx-secondary cursor-pointer disabled:opacity-50"
        :aria-label="t('common.close')"
        :disabled="busy"
        @click="emit('close')"
      >
        <svg class="w-4 h-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
          <path d="M18 6 6 18M6 6l12 12" />
        </svg>
      </button>
    </div>

    <!-- 二级 Tab：连接 / 主机与选项 -->
    <div role="tablist" class="shrink-0 flex items-center gap-5 border-b border-lx-border-faint -mt-1">
      <button
        type="button"
        role="tab"
        :aria-selected="activeSubTab === 'connect'"
        data-testid="ssh-modal-tab-connect"
        :class="[underlineTabBase, activeSubTab === 'connect' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
        @click="activeSubTab = 'connect'"
      >
        <span>{{ t('chat.ssh.tabConnect') }}</span>
        <span v-if="activeSubTab === 'connect'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
      </button>
      <button
        type="button"
        role="tab"
        :aria-selected="activeSubTab === 'options'"
        data-testid="ssh-modal-tab-options"
        :class="[underlineTabBase, activeSubTab === 'options' ? 'font-medium text-lx-primary' : 'text-lx-muted hover:text-lx-primary']"
        @click="activeSubTab = 'options'"
      >
        <span>{{ t('chat.ssh.tabOptions') }}</span>
        <span v-if="activeSubTab === 'options'" class="absolute inset-x-0 -bottom-px h-0.5 rounded-full bg-lx-primary" />
      </button>
    </div>

    <!-- Tab 1：连接（目标输入 + 探测与远端后端部署） -->
    <div v-show="activeSubTab === 'connect'" role="tabpanel" class="flex flex-col gap-3.5">
      <p class="text-xs text-lx-muted leading-relaxed">
        {{ t('chat.ssh.modalSubtitle') }}
      </p>

      <!-- 输入与探测提交 -->
      <form class="flex items-center gap-2" @submit.prevent="handleFormSubmit">
        <LxInput
          ref="targetInputRef"
          v-model="targetInput"
          variant="field"
          size="md"
          class="flex-1 min-w-0 font-mono"
          :placeholder="t('chat.ssh.targetPlaceholder')"
          :label="t('chat.ssh.targetAria')"
          :disabled="busy"
        />
        <button
          type="submit"
          :class="primaryBtn"
          :disabled="busy || !targetInput.trim()"
        >
          {{ probing ? t('chat.ssh.probingAction') : t('chat.ssh.probeAction') }}
        </button>
      </form>

      <!-- 探测状态与结果面板 -->
      <div
        v-if="probing || probeError || probeResult"
        class="rounded-xl border border-lx-border-subtle p-3.5 flex flex-col gap-2.5"
      >
        <div v-if="probing" class="text-xs text-lx-muted">
          {{ t('chat.ssh.probingStatus', {target: probeTargetLabel}) }}
        </div>

        <template v-else-if="probeError">
          <div role="alert" class="text-xs text-lx-danger leading-relaxed">
            {{ probeError }}
          </div>
          <div class="flex items-center gap-2">
            <button type="button" :class="secondaryBtn" @click="runProbe(probeTargetLabel)">
              {{ t('chat.ssh.retryProbe') }}
            </button>
          </div>
        </template>

        <template v-else-if="probeResult">
          <div class="flex items-center justify-between gap-2">
            <div class="flex items-center gap-2 min-w-0">
              <span
                class="text-xs font-medium"
                :class="probeResult.failure ? 'text-lx-danger' : 'text-lx-secondary'"
              >
                {{ probeResult.failure ? failureTitle(probeResult.failure.code) : t('chat.ssh.probeReady') }}
              </span>
              <span class="font-mono text-xs text-lx-muted truncate">{{ probeTargetLabel }}</span>
            </div>
            <span class="font-mono text-xs text-lx-muted shrink-0">{{ probeResult.elapsedMillis }} ms</span>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-4 gap-y-1.5 pt-2 border-t border-lx-border-faint text-xs">
            <div class="flex items-center justify-between gap-2">
              <span class="text-lx-muted shrink-0">{{ t('chat.ssh.probeTarget') }}</span>
              <span class="font-mono text-lx-primary truncate">{{ resolvedTargetText }}</span>
            </div>
            <div class="flex items-center justify-between gap-2">
              <span class="text-lx-muted shrink-0">{{ t('chat.ssh.probeKnownHosts') }}</span>
              <span class="text-lx-secondary">{{ knownHostsStatusText(probeResult.hostKeyStatus) }}</span>
            </div>
            <div v-if="probeResult.banner" class="flex items-center justify-between gap-2 sm:col-span-2">
              <span class="text-lx-muted shrink-0">{{ t('chat.ssh.probeBanner') }}</span>
              <span class="font-mono text-lx-secondary truncate" :title="probeResult.banner">
                {{ probeResult.banner }}
              </span>
            </div>
            <div v-if="probeResult.hostKeyFingerprint" class="flex items-center justify-between gap-2 sm:col-span-2">
              <span class="text-lx-muted shrink-0">{{ t('chat.ssh.probeFingerprint') }}</span>
              <span class="font-mono text-lx-secondary truncate" :title="probeResult.hostKeyFingerprint">
                {{ probeResult.hostKeyFingerprint }}
              </span>
            </div>
          </div>

          <div v-if="probeResult.failure" class="pt-2 border-t border-lx-border-faint flex flex-col gap-1.5">
            <p class="text-xs text-lx-danger leading-relaxed">{{ probeResult.failure.message }}</p>
            <p class="text-xs text-lx-muted leading-relaxed">{{ failureHint(probeResult.failure.code) }}</p>
            <div class="pt-1 flex items-center gap-2">
              <button type="button" :class="secondaryBtn" @click="runProbe(probeTargetLabel)">
                {{ t('chat.ssh.retryProbe') }}
              </button>
            </div>
          </div>

          <div v-else class="pt-2 border-t border-lx-border-faint flex flex-col gap-2">
            <div class="flex items-center justify-between gap-2 text-xs">
              <span class="font-medium text-lx-primary">{{ t('chat.ssh.deployTitle') }}</span>
              <span :class="deployBadgeClass">{{ deployBadgeText }}</span>
            </div>

            <p v-if="deploying" class="text-xs text-lx-muted leading-relaxed">
              {{ t('chat.ssh.deployingStatus', {target: probeTargetLabel}) }}
            </p>

            <template v-else-if="deployError">
              <p role="alert" class="text-xs text-lx-danger leading-relaxed">{{ deployError }}</p>
            </template>

            <template v-else-if="deployResult?.failure">
              <p class="text-xs text-lx-muted">
                {{ t('chat.ssh.deployStagePrefix', {stage: deployStageLabel(deployResult.failure.stage)}) }}
                <span class="font-mono ml-1">({{ deployResult.failure.code }})</span>
              </p>
              <p role="alert" class="text-xs text-lx-danger leading-relaxed">
                {{ deployResult.failure.message }}
              </p>
            </template>

            <template v-else-if="deployNeedsManualPairing && deployResult">
              <div class="flex flex-col gap-1 text-xs">
                <div class="flex items-center justify-between gap-2">
                  <span class="text-lx-muted shrink-0">{{ t('chat.ssh.deployTunnelLabel') }}</span>
                  <span class="font-mono text-lx-primary truncate">{{ deployResult.baseUrl }}</span>
                </div>
                <div v-if="deployResult.appVersion" class="flex items-center justify-between gap-2">
                  <span class="text-lx-muted shrink-0">{{ t('chat.ssh.deployVersionLabel') }}</span>
                  <span class="font-mono text-lx-secondary truncate">{{ deployResult.appVersion }}</span>
                </div>
              </div>
              <p class="text-xs text-lx-muted leading-relaxed">
                {{ t('chat.ssh.deployConsumedDesc', {root: deployResult.remoteRoot}) }}
              </p>
            </template>

            <p v-else class="text-xs text-lx-muted leading-relaxed">
              {{ t('chat.ssh.deployReadyDesc') }}
            </p>

            <div class="pt-0.5 flex flex-wrap items-center gap-2">
              <button
                v-if="deployNeedsManualPairing"
                type="button"
                :class="primaryBtn"
                :disabled="busy"
                @click="handleSwitchDeployedBackend"
              >
                {{ t('chat.ssh.deploySwitchAndPairAction') }}
              </button>
              <button
                v-else
                type="button"
                :class="primaryBtn"
                :disabled="busy"
                @click="runDeploy"
              >
                {{
                  deploying
                    ? t('chat.ssh.deployingAction')
                    : deployHasFailure
                      ? t('chat.ssh.retryDeployAction')
                      : t('chat.ssh.deployAction')
                }}
              </button>
              <button type="button" :class="secondaryBtn" :disabled="busy" @click="runProbe(probeTargetLabel)">
                {{ t('chat.ssh.retryProbe') }}
              </button>
              <button type="button" :class="secondaryBtn" :disabled="busy" @click="handleOpenManageBackends">
                {{ t('chat.ssh.openManageBackends') }}
              </button>
            </div>
          </div>
        </template>
      </div>
    </div>

    <!-- Tab 2：主机与选项（SSH 配置文件、主机列表、部署配置同步） -->
    <div v-show="activeSubTab === 'options'" role="tabpanel" class="flex flex-col gap-4">
      <!-- SSH 配置文件行 -->
      <div class="flex flex-col gap-2">
        <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
          <div class="flex items-center gap-1 min-w-0">
            <span class="text-lx-muted shrink-0">{{ t('chat.ssh.configLabel') }}</span>
            <span class="font-mono text-lx-secondary truncate" :title="displayedConfigPath">
              {{ displayedConfigPath }}
            </span>
          </div>
          <div class="flex items-center gap-2.5 shrink-0">
            <button
              v-if="customConfigPath"
              type="button"
              class="text-xs text-lx-muted hover:text-lx-primary transition-colors cursor-pointer disabled:opacity-50"
              :disabled="busy || pickingConfigFile"
              @click="resetConfigPath"
            >
              {{ t('chat.ssh.resetConfigAction') }}
            </button>
            <button
              v-if="canPickConfigFile"
              type="button"
              class="text-xs text-lx-secondary hover:text-lx-primary transition-colors cursor-pointer disabled:opacity-50"
              :disabled="busy || pickingConfigFile"
              @click="handlePickConfigFile"
            >
              {{ t('chat.ssh.changeConfigAction') }}
            </button>
          </div>
        </div>

        <div
          v-if="listError"
          role="alert"
          class="rounded-xl border border-lx-danger/30 bg-lx-danger/10 px-3 py-2 text-xs text-lx-danger leading-relaxed"
        >
          {{ listError }}
        </div>
        <div
          v-else-if="configView && configView.warnings.length > 0"
          class="rounded-xl border border-lx-warning/40 bg-lx-warning-soft px-3 py-2 text-xs text-lx-warning leading-relaxed"
        >
          {{ t('chat.ssh.configWarningPrefix') }}{{ configView.warnings.join('；') }}
        </div>
      </div>

      <!-- 主机列表（最近使用 + SSH 配置，点击后切回连接并探测） -->
      <div
        v-if="showHostListSection"
        class="border-t border-lx-border-faint pt-3 flex flex-col gap-3 max-h-[220px] overflow-y-auto scrollbar-thin"
      >
        <div v-if="loadingHosts" class="text-xs text-lx-muted py-1">
          {{ t('chat.ssh.loadingHosts') }}
        </div>

        <template v-else-if="filteredRecentHosts.length > 0 || filteredConfigHosts.length > 0">
          <div v-if="filteredRecentHosts.length > 0" class="flex flex-col gap-0.5">
            <div class="px-2 pb-1 text-[11px] text-lx-muted">{{ t('chat.ssh.recentSection') }}</div>
            <button
              v-for="{recent, matchedConfig} in filteredRecentHosts"
              :key="`recent-${recent.target}`"
              type="button"
              class="w-full flex items-center justify-between gap-3 px-2.5 py-2 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
              :disabled="busy"
              @click="handlePickHostFromList(recent.target)"
            >
              <div class="flex items-center gap-2 min-w-0">
                <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <circle cx="12" cy="12" r="9" />
                  <path d="M12 7v5l3 2" />
                </svg>
                <span class="text-xs font-medium text-lx-primary truncate">{{ recent.target }}</span>
                <span
                  v-if="matchedConfig?.proxyJump"
                  class="text-[11px] text-lx-muted shrink-0"
                >
                  {{ t('chat.ssh.proxyJumpTag', {jump: matchedConfig.proxyJump}) }}
                </span>
              </div>
              <span v-if="matchedConfig" class="font-mono text-[11px] text-lx-muted shrink-0">
                {{ formatSshEndpoint(matchedConfig) }}
              </span>
            </button>
          </div>

          <div v-if="filteredConfigHosts.length > 0" class="flex flex-col gap-0.5">
            <div class="px-2 pb-1 text-[11px] text-lx-muted">{{ t('chat.ssh.configSection') }}</div>
            <button
              v-for="host in filteredConfigHosts"
              :key="`config-${host.alias}`"
              type="button"
              class="w-full flex items-center justify-between gap-3 px-2.5 py-2 rounded-lg text-left transition-colors hover:bg-lx-surface-hover cursor-pointer"
              :disabled="busy"
              @click="handlePickHostFromList(host.alias)"
            >
              <div class="flex items-center gap-2 min-w-0">
                <svg class="w-3.5 h-3.5 shrink-0 text-lx-muted" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8">
                  <rect x="3" y="4" width="18" height="16" rx="2" />
                  <path d="M7 10l3 2.5L7 15" />
                  <line x1="13" y1="15" x2="17" y2="15" />
                </svg>
                <span class="text-xs font-medium text-lx-primary truncate">{{ host.alias }}</span>
                <span v-if="host.proxyJump" class="text-[11px] text-lx-muted shrink-0">
                  {{ t('chat.ssh.proxyJumpTag', {jump: host.proxyJump}) }}
                </span>
              </div>
              <span class="font-mono text-[11px] text-lx-muted shrink-0">
                {{ formatSshEndpoint(host) }}
              </span>
            </button>
          </div>
        </template>

        <div v-else-if="targetInput.trim()" class="text-xs text-lx-muted leading-relaxed py-1">
          {{ t('chat.ssh.noMatchDirectProbe', {target: targetInput.trim()}) }}
        </div>
        <div v-else-if="!listError" class="text-xs text-lx-muted leading-relaxed py-1">
          {{ t('chat.ssh.emptyConfigHint') }}
        </div>
      </div>

      <!-- 设备名：接入远端后端时上报的展示名 -->
      <div class="border-t border-lx-border-faint pt-3 flex flex-col gap-1.5">
        <div class="text-[11px] text-lx-muted pb-0.5">{{ t('chat.ssh.deviceNameLabel') }}</div>
        <LxInput
          v-model="deviceNameInput"
          size="sm"
          class="w-full"
          :label="t('chat.ssh.deviceNameLabel')"
          :placeholder="t('chat.ssh.deviceNamePlaceholder')"
          :disabled="busy"
        />
        <p class="text-[11px] text-lx-muted leading-relaxed">{{ t('chat.ssh.deviceNameHint') }}</p>
      </div>

      <!-- 部署配置同步选项 -->
      <div class="border-t border-lx-border-faint pt-3 flex flex-col gap-1.5 text-xs text-lx-secondary">
        <div class="text-[11px] text-lx-muted pb-0.5">{{ t('chat.ssh.syncConfigSection') }}</div>
        <label class="inline-flex items-center gap-2 cursor-pointer select-none">
          <input
            v-model="syncConfigEnabled"
            type="checkbox"
            class="accent-lx-accent rounded"
            :disabled="busy"
          />
          <span>{{ t('chat.ssh.syncConfigCheckbox') }}</span>
        </label>
        <label
          v-if="syncConfigEnabled"
          class="inline-flex items-center gap-2 pl-5 cursor-pointer select-none text-lx-muted"
        >
          <input
            v-model="overwriteRemoteConfig"
            type="checkbox"
            class="accent-lx-accent rounded"
            :disabled="busy"
          />
          <span>{{ t('chat.ssh.syncConfigOverwriteCheckbox') }}</span>
        </label>
        <p v-if="syncConfigEnabled" class="pl-5 text-[11px] text-lx-muted leading-relaxed">
          {{ t('chat.ssh.syncConfigHint') }}
        </p>
      </div>
    </div>
  </LxModal>
</template>
