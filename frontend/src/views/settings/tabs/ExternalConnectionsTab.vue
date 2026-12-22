<script setup lang="ts">
import {computed, onMounted, ref} from 'vue';
import ActionMenu from '../../../components/common/ActionMenu.vue';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
import LxInput from '../../../components/common/LxInput.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {useConfirm} from '../../../composables/useConfirm';
import {toast} from '../../../composables/useToast';
import {useI18n} from '../../../i18n';
import {
  AcpPeerAPI,
  type AcpModelOption,
  type AcpPermissionPolicy,
  type AcpPeerView,
} from '../../../services/acpPeers';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';
import {resolveBackendOrigin} from '../../../utils/apiConfig';
import {useNodeRuntime} from './useNodeRuntime';

type SubTab = 'outbound' | 'inbound';
type PeerStatusFilter = 'all' | 'enabled' | 'disabled';

interface AgentPreset {
  peerKey: string;
  name: string;
  command: string;
  args: string[];
  description: string;
}

/** 内置预设：能力描述随当前语言切换，其余字段与协议无关。 */
const agentPresets = computed<AgentPreset[]>(() => [
  {
    peerKey: 'gemini-cli',
    name: 'Gemini CLI',
    command: 'gemini',
    args: ['--experimental-acp'],
    description: t('settings.externalConnections.presetGeminiDesc'),
  },
  {
    peerKey: 'antigravity',
    name: 'Google Antigravity',
    command: 'agy',
    args: ['acp'],
    description: t('settings.externalConnections.presetAntigravityDesc'),
  },
  {
    peerKey: 'claude-code',
    name: 'Claude Code',
    command: 'npx',
    args: ['-y', '@agentclientprotocol/claude-agent-acp'],
    description: t('settings.externalConnections.presetClaudeDesc'),
  },
  {
    peerKey: 'codex',
    name: 'OpenAI Codex',
    command: 'npx',
    args: ['-y', '@agentclientprotocol/codex-acp'],
    description: t('settings.externalConnections.presetCodexDesc'),
  },
]);

const permissionPolicyOptions = computed(() => [
  {
    value: 'ASK_USER',
    label: t('settings.externalConnections.policyAskLabel'),
    desc: t('settings.externalConnections.policyAskDesc'),
  },
  {
    value: 'AUTO_APPROVE',
    label: t('settings.externalConnections.policyAutoLabel'),
    desc: t('settings.externalConnections.policyAutoDesc'),
  },
  {
    value: 'REJECT_ALL',
    label: t('settings.externalConnections.policyRejectLabel'),
    desc: t('settings.externalConnections.policyRejectDesc'),
  },
]);

const {confirm} = useConfirm();
const {t} = useI18n();

/** lx CLI 前置 Node 依赖：宿主探测与按需下载的运行时装卸。 */
const {
  runtime: nodeRuntime,
  busy: nodeBusy,
  downloading: nodeDownloading,
  canDownload: nodeCanDownload,
  summaryText: nodeSummary,
  hintText: nodeHint,
  download: downloadNodeRuntime,
  cancelDownload: cancelNodeRuntimeDownload,
  uninstall: uninstallNodeRuntime,
} = useNodeRuntime();

const activeSubTab = ref<SubTab>('outbound');
const peers = ref<AcpPeerView[]>([]);
const loading = ref(false);
const errorMsg = ref('');
const busyId = ref<number | null>(null);
const showForm = ref(false);
const editingId = ref<number | null>(null);
const selectedPresetKey = ref<string | null>(null);
const submitting = ref(false);
const probingForm = ref(false);
const formError = ref('');
const copied = ref(false);
const formAvailableModels = ref<AcpModelOption[]>([]);
const formCurrentModel = ref<string | null>(null);

const form = ref({
  peerKey: '',
  name: '',
  command: '',
  argsText: '',
  description: '',
  defaultModel: '',
  permissionPolicy: 'ASK_USER' as AcpPermissionPolicy,
});

const modelSelectOptions = computed(() => {
  const opts: Array<{value: string; label: string; desc?: string}> = [
    {
      value: '',
      label: t('settings.externalConnections.modelFollowAgentDefault'),
      desc: formCurrentModel.value
        ? t('settings.externalConnections.modelCurrentDefault', {model: formCurrentModel.value})
        : t('settings.externalConnections.modelFollowAgentDesc'),
    },
  ];
  const seen = new Set<string>(['']);
  for (const item of formAvailableModels.value) {
    if (!item.value || seen.has(item.value)) continue;
    seen.add(item.value);
    opts.push({
      value: item.value,
      label: item.name || item.value,
      desc: item.description || (item.name && item.name !== item.value ? item.value : undefined),
    });
  }
  const currentVal = form.value.defaultModel.trim();
  if (currentVal && !seen.has(currentVal)) {
    opts.push({
      value: currentVal,
      label: currentVal,
      desc: t('settings.externalConnections.modelSavedIdDesc'),
    });
  }
  return opts;
});

/** 后端真实 origin：统一走 apiConfig 解析，取不到时回落本机默认端口 8088。 */
const localOrigin = computed(() => resolveBackendOrigin() || 'http://127.0.0.1:8088');
const sessionsEndpoint = computed(() => `${localOrigin.value}/sessions`);

/** 给第三方 Agent/CLI 复制的入站接入提示词（让外部驱动 LingXi）。 */
const inboundPrompt = computed(() => t('settings.externalConnections.inboundPrompt', {
  origin: localOrigin.value,
  sessions: sessionsEndpoint.value,
}));

const parseArgs = (raw: string): string[] => {
  const trimmed = raw.trim();
  if (!trimmed) return [];
  const matches = trimmed.match(/(?:[^\s"']+|"[^"]*"|'[^']*')+/g);
  return (matches ?? []).map(token => token.replace(/^(['"])(.*)\1$/, '$2'));
};

const resetForm = () => {
  editingId.value = null;
  selectedPresetKey.value = null;
  formError.value = '';
  formAvailableModels.value = [];
  formCurrentModel.value = null;
  form.value = {
    peerKey: '',
    name: '',
    command: '',
    argsText: '',
    description: '',
    defaultModel: '',
    permissionPolicy: 'ASK_USER',
  };
};

const openCreateForm = () => {
  resetForm();
  showForm.value = true;
};

const closeForm = () => {
  showForm.value = false;
  resetForm();
};

const startEdit = (peer: AcpPeerView) => {
  editingId.value = peer.id;
  selectedPresetKey.value = null;
  formError.value = '';
  formAvailableModels.value = peer.availableModels || [];
  formCurrentModel.value = peer.currentModel || null;
  form.value = {
    peerKey: peer.peerKey,
    name: peer.name,
    command: peer.command,
    argsText: (peer.args || []).join(' '),
    description: peer.description || '',
    defaultModel: peer.defaultModel || '',
    permissionPolicy: (peer.permissionPolicy as AcpPermissionPolicy) || 'ASK_USER',
  };
  showForm.value = true;
};

const applyPreset = (preset: AgentPreset) => {
  editingId.value = null;
  selectedPresetKey.value = preset.peerKey;
  formError.value = '';
  formAvailableModels.value = [];
  formCurrentModel.value = null;
  form.value = {
    peerKey: preset.peerKey,
    name: preset.name,
    command: preset.command,
    argsText: preset.args.join(' '),
    description: preset.description,
    defaultModel: '',
    permissionPolicy: form.value.permissionPolicy || 'ASK_USER',
  };
};

const loadPeers = async () => {
  loading.value = true;
  errorMsg.value = '';
  try {
    const res = await AcpPeerAPI.list();
    if (!isOk(res.code)) {
      errorMsg.value = res.errMsg || t('settings.externalConnections.loadFailed');
      return;
    }
    peers.value = Array.isArray(res.data) ? res.data : [];
  } catch (e: unknown) {
    errorMsg.value = resolveUserFacingMessage(e, t('settings.externalConnections.loadFailed'));
  } finally {
    loading.value = false;
  }
};

const handleSave = async () => {
  formError.value = '';
  if (!form.value.name.trim() || !form.value.command.trim()) {
    formError.value = t('settings.externalConnections.errNameCommandRequired');
    return;
  }
  submitting.value = true;
  try {
    const payload = {
      peerKey: form.value.peerKey.trim() || undefined,
      name: form.value.name.trim(),
      command: form.value.command.trim(),
      args: parseArgs(form.value.argsText),
      description: form.value.description.trim(),
      defaultModel: form.value.defaultModel.trim(),
      permissionPolicy: form.value.permissionPolicy,
    };
    const isEdit = editingId.value != null;
    const res = isEdit
      ? await AcpPeerAPI.update(editingId.value!, payload)
      : await AcpPeerAPI.create({...payload, enabled: true});
    if (!isOk(res.code)) {
      formError.value = res.errMsg || (isEdit
        ? t('settings.externalConnections.saveFailed')
        : t('settings.externalConnections.addFailed'));
      return;
    }
    closeForm();
    toast(isEdit ? t('settings.externalConnections.savedToast') : t('settings.externalConnections.addedToast'), 'success');
    await loadPeers();
  } catch (e: unknown) {
    formError.value = resolveUserFacingMessage(e, editingId.value != null
      ? t('settings.externalConnections.saveFailed')
      : t('settings.externalConnections.addFailed'));
  } finally {
    submitting.value = false;
  }
};

const handleToggle = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.toggleEnabled(peer.id, !peer.enabled);
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.externalConnections.toggleFailed'), 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, t('settings.externalConnections.toggleFailed')), 'danger');
  } finally {
    busyId.value = null;
  }
};

const handleProbe = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.probe(peer.id);
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.externalConnections.probeFailed'), 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
      if (updated.probeStatus === 'READY') {
        const count = updated.availableModels?.length ?? 0;
        toast(count > 0
          ? t('settings.externalConnections.probeOkWithModels', {name: updated.name, count})
          : t('settings.externalConnections.probeOk', {name: updated.name}), 'success');
      } else if (updated.lastError) {
        toast(t('settings.externalConnections.probeError', {error: updated.lastError}), 'danger');
      }
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, t('settings.externalConnections.probeFailed')), 'danger');
  } finally {
    busyId.value = null;
  }
};

const handleProbeModelsInForm = async () => {
  if (editingId.value == null) return;
  probingForm.value = true;
  try {
    const res = await AcpPeerAPI.probe(editingId.value);
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.externalConnections.probeModelsFailed'), 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === updated.id ? updated : item));
      formAvailableModels.value = updated.availableModels || [];
      formCurrentModel.value = updated.currentModel || null;
      if (updated.probeStatus === 'READY') {
        const count = formAvailableModels.value.length;
        toast(count > 0
          ? t('settings.externalConnections.probedModelsOk', {count})
          : t('settings.externalConnections.probedModelsNone'), count > 0 ? 'success' : 'info');
      } else if (updated.lastError) {
        toast(t('settings.externalConnections.probeModelsError', {error: updated.lastError}), 'danger');
      }
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, t('settings.externalConnections.probeModelsFailed')), 'danger');
  } finally {
    probingForm.value = false;
  }
};

const handleDelete = async (peer: AcpPeerView) => {
  const accepted = await confirm({
    title: t('settings.externalConnections.deleteTitle'),
    content: t('settings.externalConnections.deleteContent', {name: peer.name}),
    warning: t('settings.externalConnections.deleteWarning'),
    type: 'danger',
    confirmText: t('common.confirmDelete'),
  });
  if (!accepted) return;

  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.delete(peer.id);
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.externalConnections.deleteFailed'), 'danger');
      return;
    }
    peers.value = peers.value.filter(item => item.id !== peer.id);
    toast(t('settings.externalConnections.deletedToast', {name: peer.name}), 'success');
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, t('settings.externalConnections.deleteFailed')), 'danger');
  } finally {
    busyId.value = null;
  }
};

const inboundPromptExpanded = ref(false);

const copyInboundPrompt = async () => {
  try {
    await navigator.clipboard.writeText(inboundPrompt.value);
    copied.value = true;
    toast(t('settings.externalConnections.copiedPromptToast'), 'success');
    setTimeout(() => {
      copied.value = false;
    }, 1800);
  } catch {
    toast(t('settings.externalConnections.copyFailedToast'), 'danger');
  }
};

const statusFilter = ref<PeerStatusFilter>('all');

const peerStats = computed(() => {
  const total = peers.value.length;
  let enabled = 0;
  let ready = 0;
  for (const peer of peers.value) {
    if (peer.enabled) {
      enabled += 1;
      if (peer.probeStatus === 'READY') ready += 1;
    }
  }
  return { total, enabled, disabled: total - enabled, ready };
});

const filteredPeers = computed(() => {
  if (statusFilter.value === 'enabled') return peers.value.filter(peer => peer.enabled);
  if (statusFilter.value === 'disabled') return peers.value.filter(peer => !peer.enabled);
  return peers.value;
});

/** 状态圆点颜色：仅用 6px 圆点表达运行态，其余文字统一灰阶。 */
const statusDotClass = (peer: AcpPeerView): string => {
  if (!peer.enabled) return 'bg-lx-faint';
  if (peer.probeStatus === 'READY') return 'bg-lx-success';
  if (peer.probeStatus === 'ERROR') return 'bg-lx-danger';
  return 'bg-lx-faint';
};

const statusLabel = (peer: AcpPeerView): string => {
  if (!peer.enabled) return t('settings.externalConnections.statusDisabled');
  if (peer.probeStatus === 'READY') return t('settings.externalConnections.statusReady');
  if (peer.probeStatus === 'ERROR') return t('settings.externalConnections.statusError');
  return t('settings.externalConnections.statusUntested');
};

const buildPeerMenuItems = (peer: AcpPeerView): ActionMenuItem[] => [
  {
    key: 'probe',
    label: busyId.value === peer.id
      ? t('settings.externalConnections.menuProbing')
      : t('settings.externalConnections.menuProbe'),
    disabled: busyId.value === peer.id,
    onSelect: () => handleProbe(peer),
  },
  {
    key: 'edit',
    label: t('common.edit'),
    disabled: busyId.value === peer.id,
    onSelect: () => startEdit(peer),
  },
  {
    key: 'remove',
    label: t('common.remove'),
    separatorBefore: true,
    disabled: busyId.value === peer.id,
    onSelect: () => handleDelete(peer),
  },
];

const policyLabel = (policy: string): string => {
  if (policy === 'AUTO_APPROVE') return t('settings.externalConnections.policyAutoLabel');
  if (policy === 'REJECT_ALL') return t('settings.externalConnections.policyRejectLabel');
  return t('settings.externalConnections.policyManualLabel');
};

const formatCommandLine = (peer: AcpPeerView): string =>
  [peer.command, ...(peer.args || [])].filter(Boolean).join(' ');

const resolveModelLabel = (peer: AcpPeerView, modelValue: string): string => {
  const matched = (peer.availableModels || []).find(item => item.value === modelValue);
  return matched?.name || modelValue;
};

const peerMeta = (peer: AcpPeerView): string[] => {
  const list: string[] = [policyLabel(peer.permissionPolicy)];
  if (peer.defaultModel) {
    list.push(t('settings.externalConnections.metaModel', {model: resolveModelLabel(peer, peer.defaultModel)}));
  } else if (peer.probeStatus === 'READY' && peer.currentModel) {
    list.push(t('settings.externalConnections.metaDefaultModel', {model: resolveModelLabel(peer, peer.currentModel)}));
  }
  if (peer.probeStatus === 'READY') {
    if (peer.protocolVersion != null) {
      list.push(`ACP v${peer.protocolVersion}`);
    }
    const agentInfo = [peer.agentName, peer.agentVersion].filter(Boolean).join(' ');
    if (agentInfo) {
      list.push(agentInfo);
    }
  }
  return list;
};

onMounted(() => {
  void loadPeers();
});
</script>

<template>
  <div class="h-full min-h-0 flex flex-col">
    <!-- 页内分栏：出站（委派外部 Agent） / 入站（被外部调用） -->
    <div class="shrink-0 flex items-center gap-1.5 border-b border-lx-border-subtle pb-2.5">
      <button
        type="button"
        class="rounded-md px-2.5 py-1 text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'outbound'
          ? 'bg-lx-surface-active text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover'"
        @click="activeSubTab = 'outbound'"
      >
        {{ t('settings.externalConnections.subtabOutbound') }}
      </button>
      <button
        type="button"
        class="rounded-md px-2.5 py-1 text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'inbound'
          ? 'bg-lx-surface-active text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover'"
        @click="activeSubTab = 'inbound'; closeForm()"
      >
        {{ t('settings.externalConnections.subtabInbound') }}
      </button>
    </div>

    <!-- 分栏 1：出站委派（标准 ACP / stdio） -->
    <template v-if="activeSubTab === 'outbound'">
      <!-- 列表视图：视口固定，顶部操作栏常驻，下侧列表独立滚动 -->
      <div v-if="!showForm" class="flex-1 min-h-0 flex flex-col overflow-hidden mt-4">
        <div class="shrink-0 flex items-center justify-between gap-4 pb-4 border-b border-lx-border-subtle">
          <p class="text-xs leading-relaxed text-lx-muted min-w-0">
            {{ t('settings.externalConnections.outboundHint') }}
          </p>
          <div class="flex items-center gap-2 shrink-0">
            <button
              type="button"
              :disabled="loading"
              class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors disabled:opacity-50 whitespace-nowrap"
              @click="loadPeers"
            >
              {{ t('common.refresh') }}
            </button>
            <button
              type="button"
              class="inline-flex items-center gap-1.5 h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors whitespace-nowrap"
              @click="openCreateForm"
            >
              <span>+</span>
              <span>{{ t('settings.externalConnections.addAgent') }}</span>
            </button>
          </div>
        </div>

        <section class="flex-1 min-h-0 flex flex-col overflow-hidden mt-5">
          <div class="shrink-0 mb-2 flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-3">
              <span class="text-xs font-medium text-lx-muted">{{ t('settings.externalConnections.listTitle') }}</span>
              <span v-if="!loading && !errorMsg && peers.length > 0" class="text-xs tabular-nums text-lx-faint">
                {{ t('settings.externalConnections.statsLine', {enabled: peerStats.enabled, total: peerStats.total, ready: peerStats.ready}) }}
              </span>
            </div>
            <div
              v-if="!loading && !errorMsg && peers.length > 0"
              role="tablist"
              class="inline-flex items-center gap-0.5 rounded-md border border-lx-border-subtle bg-lx-surface p-0.5 dark:bg-lx-canvas"
            >
              <button
                type="button"
                role="tab"
                :aria-selected="statusFilter === 'all'"
                @click="statusFilter = 'all'"
                class="h-6 rounded px-2.5 text-xs tabular-nums cursor-pointer transition-colors"
                :class="statusFilter === 'all' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
              >
                {{ t('settings.externalConnections.filterAll', {total: peerStats.total}) }}
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="statusFilter === 'enabled'"
                @click="statusFilter = 'enabled'"
                class="h-6 rounded px-2.5 text-xs tabular-nums cursor-pointer transition-colors"
                :class="statusFilter === 'enabled' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
              >
                {{ t('settings.externalConnections.filterEnabled', {enabled: peerStats.enabled}) }}
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="statusFilter === 'disabled'"
                @click="statusFilter = 'disabled'"
                class="h-6 rounded px-2.5 text-xs tabular-nums cursor-pointer transition-colors"
                :class="statusFilter === 'disabled' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
              >
                {{ t('settings.externalConnections.filterDisabled', {disabled: peerStats.disabled}) }}
              </button>
            </div>
          </div>

          <!-- 加载中 -->
          <LxSkeleton v-if="loading && !peers.length" variant="cards" :rows="3" :label="t('settings.externalConnections.loading')" />

          <!-- 加载失败 -->
          <div v-else-if="errorMsg" class="py-8 text-center text-xs text-lx-danger space-y-2 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas">
            <p>{{ errorMsg }}</p>
            <button
              type="button"
              class="px-3 py-1 text-xs border border-lx-danger-border text-lx-danger hover:bg-lx-danger-soft rounded-md cursor-pointer transition-colors"
              @click="loadPeers"
            >
              {{ t('common.retry') }}
            </button>
          </div>

          <!-- 空状态 -->
          <div
            v-else-if="!peers.length"
            class="py-12 text-center text-xs text-lx-faint border border-dashed rounded-xl border-lx-border-subtle"
          >
            {{ t('settings.externalConnections.empty') }}
          </div>

          <!-- 统一细线分隔滚动列表 -->
          <div
            v-else
            class="ext-scroll flex-1 min-h-0 overflow-y-auto overscroll-contain rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas divide-y divide-lx-border-subtle"
          >
            <div v-if="filteredPeers.length === 0" class="py-10 text-center text-xs text-lx-faint">
              {{ t('settings.externalConnections.emptyFiltered') }}
            </div>
            <div
              v-for="peer in filteredPeers"
              :key="peer.id"
              class="flex items-start justify-between gap-4 px-4 py-3.5 transition-colors hover:bg-lx-surface-hover/70"
            >
              <div class="min-w-0 flex-1">
                <div class="flex flex-wrap items-center gap-x-2.5 gap-y-1">
                  <span
                    class="min-w-0 max-w-full truncate text-sm font-medium tracking-tight transition-colors"
                    :class="peer.enabled ? 'text-lx-primary' : 'text-lx-muted'"
                    :title="peer.name"
                  >
                    {{ peer.name }}
                  </span>
                  <span class="inline-flex shrink-0 items-center gap-1.5 text-xs tabular-nums text-lx-muted">
                    <span
                      v-if="busyId === peer.id"
                      class="h-1.5 w-1.5 animate-spin rounded-full border border-current border-t-transparent"
                      aria-hidden="true"
                    ></span>
                    <span
                      v-else
                      class="h-1.5 w-1.5 shrink-0 rounded-full transition-colors duration-200"
                      :class="statusDotClass(peer)"
                      aria-hidden="true"
                    ></span>
                    <span>{{ statusLabel(peer) }}</span>
                  </span>
                </div>

                <p
                  v-if="peer.description"
                  class="mt-1.5 text-xs leading-relaxed text-lx-muted line-clamp-2 break-words"
                >
                  {{ peer.description }}
                </p>

                <p
                  class="mt-1.5 truncate font-mono text-xs text-lx-tertiary"
                  :title="formatCommandLine(peer)"
                >
                  {{ formatCommandLine(peer) }}
                </p>

                <div class="mt-2 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs tabular-nums text-lx-faint">
                  <span class="inline-flex h-5 items-center rounded border border-lx-border-subtle bg-lx-surface-hover/60 px-1.5 font-mono text-[11px] leading-none text-lx-secondary">
                    {{ peer.peerKey }}
                  </span>
                  <template v-for="entry in peerMeta(peer)" :key="entry">
                    <span aria-hidden="true" class="opacity-40">·</span>
                    <span class="whitespace-nowrap">{{ entry }}</span>
                  </template>
                </div>

                <p
                  v-if="peer.enabled && peer.probeStatus === 'ERROR' && peer.lastError"
                  class="mt-2 rounded-md border border-lx-danger-border/40 bg-lx-danger-soft/60 px-2.5 py-1.5 text-xs leading-relaxed text-lx-danger break-all"
                >
                  {{ t('settings.externalConnections.probeError', {error: peer.lastError}) }}
                </p>
              </div>

              <div class="flex shrink-0 items-center gap-2.5 pt-0.5">
                <button
                  type="button"
                  role="switch"
                  :aria-checked="peer.enabled"
                  :aria-label="peer.enabled
                    ? t('settings.externalConnections.toggleDisableAria', {name: peer.name})
                    : t('settings.externalConnections.toggleEnableAria', {name: peer.name})"
                  :disabled="busyId === peer.id"
                  class="ext-switch"
                  @click="handleToggle(peer)"
                >
                  <span class="ext-switch__thumb" aria-hidden="true" />
                </button>

                <ActionMenu
                  :items="buildPeerMenuItems(peer)"
                  :label="t('settings.externalConnections.moreActions')"
                  align="end"
                  trigger-class="rounded-md"
                >
                  <template #trigger>
                    <svg width="14" height="14" viewBox="0 0 14 14" fill="currentColor" aria-hidden="true">
                      <circle cx="7" cy="2.5" r="1.2" />
                      <circle cx="7" cy="7" r="1.2" />
                      <circle cx="7" cy="11.5" r="1.2" />
                    </svg>
                  </template>
                </ActionMenu>
              </div>
            </div>
          </div>
        </section>
      </div>

      <!-- 新增 / 编辑表单视图（与 McpTab 表单结构一致） -->
      <div v-else class="ext-scroll flex-1 min-h-0 overflow-y-auto space-y-4 mt-4 pr-1 pb-4">
        <div class="flex items-center justify-between">
          <h4 class="text-base font-bold tracking-tight text-lx-primary">
            {{ editingId != null
              ? t('settings.externalConnections.formEditTitle')
              : t('settings.externalConnections.formCreateTitle') }}
          </h4>
          <button
            type="button"
            class="px-3 py-1.5 rounded-md border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors"
            @click="closeForm"
          >
            {{ t('common.backToList') }}
          </button>
        </div>

        <!-- 内置预设（仅新增模式显示） -->
        <div v-if="editingId == null" class="space-y-1.5">
          <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.presetLabel') }}</label>
          <div class="grid grid-cols-2 sm:grid-cols-4 gap-2">
            <button
              v-for="preset in agentPresets"
              :key="preset.peerKey"
              type="button"
              class="rounded-xl border px-3 py-2 text-left transition cursor-pointer"
              :class="selectedPresetKey === preset.peerKey
                ? 'border-lx-accent bg-lx-accent-soft/60 text-lx-primary'
                : 'border-lx-border bg-lx-surface text-lx-secondary hover:border-lx-border-strong dark:bg-lx-canvas dark:border-lx-border-subtle'"
              @click="applyPreset(preset)"
            >
              <div class="text-xs font-semibold text-lx-primary truncate">{{ preset.name }}</div>
              <div class="mt-0.5 font-mono text-lx-fs-xs text-lx-faint truncate">{{ preset.command }}</div>
            </button>
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.nameLabel') }}</label>
            <LxInput v-model="form.name" :placeholder="t('settings.externalConnections.namePlaceholder')" class="w-full" />
          </div>
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.peerKeyLabel') }}</label>
            <LxInput v-model="form.peerKey" :placeholder="t('settings.externalConnections.peerKeyPlaceholder')" class="w-full" />
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.commandLabel') }}</label>
            <LxInput v-model="form.command" :placeholder="t('settings.externalConnections.commandPlaceholder')" class="w-full" />
          </div>
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.argsLabel') }}</label>
            <LxInput v-model="form.argsText" :placeholder="t('settings.externalConnections.argsPlaceholder')" class="w-full" />
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.permissionPolicyLabel') }}</label>
            <SettingsSelect
              id="acp-peer-permission-policy"
              :label="t('settings.externalConnections.permissionPolicyLabel')"
              :model-value="form.permissionPolicy"
              :options="permissionPolicyOptions"
              @update:model-value="form.permissionPolicy = ($event as AcpPermissionPolicy)"
            />
          </div>
          <div class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.defaultModelLabel') }}</label>
              <button
                v-if="editingId != null"
                type="button"
                :disabled="probingForm"
                class="text-lx-fs-xs font-medium text-lx-accent hover:underline cursor-pointer disabled:opacity-50"
                @click="handleProbeModelsInForm"
              >
                {{ probingForm
                  ? t('settings.externalConnections.probingModels')
                  : t('settings.externalConnections.probeModels') }}
              </button>
            </div>
            <SettingsSelect
              v-if="formAvailableModels.length > 0"
              id="acp-peer-default-model"
              :label="t('settings.externalConnections.defaultModelSelectLabel')"
              :model-value="form.defaultModel"
              :options="modelSelectOptions"
              @update:model-value="form.defaultModel = $event"
            />
            <LxInput
              v-else
              v-model="form.defaultModel"
              :placeholder="t('settings.externalConnections.defaultModelPlaceholder')"
              class="w-full"
            />
          </div>
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium text-lx-secondary">{{ t('settings.externalConnections.descriptionLabel') }}</label>
          <LxInput v-model="form.description" :placeholder="t('settings.externalConnections.descriptionPlaceholder')" class="w-full" />
        </div>

        <p v-if="formError" class="text-xs text-lx-danger">{{ formError }}</p>

        <div class="flex items-center justify-end gap-2 pt-2 border-t border-lx-border-subtle">
          <button
            type="button"
            class="px-3.5 py-1.5 rounded-xl border border-lx-border-strong text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition"
            @click="closeForm"
          >
            {{ t('common.cancel') }}
          </button>
          <button
            type="button"
            :disabled="submitting"
            class="px-4 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition disabled:opacity-50"
            @click="handleSave"
          >
            {{ submitting
              ? t('settings.externalConnections.saving')
              : (editingId != null
                ? t('settings.externalConnections.saveChanges')
                : t('settings.externalConnections.saveConfig')) }}
          </button>
        </div>
      </div>
    </template>

    <!-- 分栏 2：被外部调用（入站 ACP 接入说明） -->
    <div v-else class="flex-1 min-h-0 flex flex-col overflow-hidden mt-4">
      <div class="shrink-0 flex items-center justify-between gap-4 pb-4 border-b border-lx-border-subtle">
        <div class="min-w-0">
          <h4 class="text-sm font-medium text-lx-primary">{{ t('settings.externalConnections.inboundTitle') }}</h4>
          <p class="mt-0.5 text-xs leading-relaxed text-lx-muted">
            {{ t('settings.externalConnections.inboundDesc') }}
          </p>
        </div>
        <div class="flex items-center gap-2 shrink-0">
          <button
            type="button"
            class="inline-flex items-center gap-1 h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors"
            :aria-expanded="inboundPromptExpanded"
            @click="inboundPromptExpanded = !inboundPromptExpanded"
          >
            <span>{{ inboundPromptExpanded
              ? t('settings.externalConnections.hidePrompt')
              : t('settings.externalConnections.showPrompt') }}</span>
            <svg
              class="w-3.5 h-3.5 transition-transform duration-150"
              :class="{ 'rotate-180': inboundPromptExpanded }"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="2"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="m6 9 6 6 6-6" />
            </svg>
          </button>
          <button
            type="button"
            class="inline-flex items-center h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors"
            @click="copyInboundPrompt"
          >
            {{ copied
              ? t('common.copied')
              : t('settings.externalConnections.copyPrompt') }}
          </button>
        </div>
      </div>
      <div class="shrink-0 mt-4 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas p-4">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <h5 class="text-xs font-medium text-lx-primary">{{ t('settings.externalConnections.nodeTitle') }}</h5>
            <p class="mt-1 text-xs leading-relaxed text-lx-muted">
              {{ t('settings.externalConnections.nodeDesc') }}
            </p>
            <p class="mt-2 text-xs font-medium text-lx-primary-soft">{{ nodeSummary }}</p>
            <p v-if="nodeHint" class="mt-0.5 text-xs leading-relaxed text-lx-muted">{{ nodeHint }}</p>
            <progress
              v-if="nodeDownloading"
              class="ext-progress mt-2 h-1.5 w-56 max-w-full"
              :value="nodeRuntime?.percent ?? 0"
              max="100"
              :aria-label="t('settings.externalConnections.nodeProgressAria')"
            />
          </div>
          <div class="flex items-center gap-2 shrink-0">
            <button
              v-if="nodeDownloading"
              type="button"
              :disabled="nodeBusy"
              class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
              @click="cancelNodeRuntimeDownload"
            >
              {{ t('settings.externalConnections.nodeCancel') }}
            </button>
            <button
              v-else-if="nodeRuntime?.status === 'INSTALLED'"
              type="button"
              :disabled="nodeBusy"
              class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
              @click="uninstallNodeRuntime"
            >
              {{ t('settings.externalConnections.nodeUninstall') }}
            </button>
            <button
              v-else-if="nodeCanDownload"
              type="button"
              :disabled="nodeBusy"
              class="inline-flex items-center h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
              @click="downloadNodeRuntime"
            >
              {{ nodeRuntime?.status === 'FAILED'
                ? t('settings.externalConnections.nodeRetry')
                : t('settings.externalConnections.nodeDownload') }}
            </button>
          </div>
        </div>
      </div>
      <pre
        v-if="inboundPromptExpanded"
        class="ext-scroll flex-1 min-h-0 overflow-y-auto mt-4 text-xs leading-relaxed font-mono text-lx-primary whitespace-pre-wrap break-all p-4 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas"
      >{{ inboundPrompt }}</pre>
    </div>
  </div>
</template>

<style scoped>
.ext-switch {
  position: relative;
  display: inline-flex;
  align-items: center;
  width: 34px;
  height: 20px;
  padding: 2px;
  border: 1px solid var(--lx-border-default);
  border-radius: 999px;
  background-color: var(--lx-surface-active);
  cursor: pointer;
  flex-shrink: 0;
  transition: background-color 0.22s cubic-bezier(0.22, 1, 0.36, 1),
              border-color 0.22s cubic-bezier(0.22, 1, 0.36, 1);
}

.ext-switch:hover:not(:disabled) {
  border-color: var(--lx-border-strong);
}

.ext-switch:disabled {
  opacity: 0.5;
  cursor: wait;
}

.ext-switch[aria-checked='true'] {
  background-color: var(--lx-accent);
  border-color: var(--lx-accent);
}

.ext-switch__thumb {
  width: 14px;
  height: 14px;
  border-radius: 999px;
  background-color: var(--lx-text-muted);
  transform: translateX(0);
  transition: transform 0.22s cubic-bezier(0.22, 1, 0.36, 1),
              background-color 0.22s cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.ext-switch:active:not(:disabled) .ext-switch__thumb {
  transform: translateX(0) scale(0.92);
}

.ext-switch[aria-checked='true'] .ext-switch__thumb {
  transform: translateX(14px);
  background-color: var(--lx-text-on-accent);
}

.ext-switch[aria-checked='true']:active:not(:disabled) .ext-switch__thumb {
  transform: translateX(14px) scale(0.92);
}

/* 原生 <progress> 自定义轨道与填充（WebKit/Firefox 分规则编写，遵循主题令牌） */
.ext-progress {
  appearance: none;
  border: 0 solid;
  border-radius: 9999px;
  overflow: clip;
  background: var(--lx-surface-active);
}

.ext-progress::-webkit-progress-bar {
  background: transparent;
}

.ext-progress::-webkit-progress-value {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}

.ext-progress::-moz-progress-bar {
  background: var(--lx-accent);
  border-radius: 9999px;
  transition: inline-size 0.3s;
}

.ext-scroll::-webkit-scrollbar {
  width: 6px;
}

.ext-scroll::-webkit-scrollbar-button {
  display: none;
  height: 0;
  width: 0;
}

.ext-scroll::-webkit-scrollbar-track {
  background: transparent;
}

.ext-scroll::-webkit-scrollbar-thumb {
  background-color: var(--lx-border-default);
  border-radius: 999px;
}

.ext-scroll::-webkit-scrollbar-thumb:hover {
  background-color: var(--lx-border-strong);
}
</style>
