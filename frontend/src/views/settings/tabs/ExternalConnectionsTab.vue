<script setup lang="ts">
import {computed, inject, onMounted, ref, watch, type Ref} from 'vue';
import {SETTINGS_SUBVIEW_ACTIVE_KEY} from '../settingsNav';
import ActionMenu from '../../../components/common/ActionMenu.vue';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
import LxCheckbox from '../../../components/common/LxCheckbox.vue';
import LxInput from '../../../components/common/LxInput.vue';
import LxSwitch from '../../../components/common/LxSwitch.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {useConfirm} from '../../../composables/useConfirm';
import {toast} from '../../../composables/useToast';
import {useI18n} from '../../../i18n';
import {
  AcpPeerAPI,
  type AcpDiscoveredPeer,
  type AcpModelOption,
  type AcpPermissionPolicy,
  type AcpPeerView,
} from '../../../services/acpPeers';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';
import {renderStaticMarkdown} from '../../../utils/staticMarkdown';
import inboundDoc from '../../../../../docs/lx-cli-acp-mechanism.md?raw';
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
/** 行忙标记：开关、删除等非探测动作在途。 */
const busyIds = ref<Set<number>>(new Set());
/** 握手探测在途：与行忙分开记，避免开关/删除在途时被状态文案误报成「握手中」。 */
const probingIds = ref<Set<number>>(new Set());
const scanPanelOpen = ref(false);
const scanning = ref(false);
const scanError = ref('');
const discoveredPeers = ref<AcpDiscoveredPeer[]>([]);
const selectedScanKeys = ref<string[]>([]);
const batchAdding = ref(false);
const showForm = ref(false);
const editingId = ref<number | null>(null);
const selectedPresetKey = ref<string | null>(null);
const submitting = ref(false);
const probingForm = ref(false);
const formError = ref('');
const formAvailableModels = ref<AcpModelOption[]>([]);
const formCurrentModel = ref<string | null>(null);

/** 忙标记集合的统一增删，避免多处重复复制 Set。 */
const updateFlagSet = (target: Ref<Set<number>>, id: number, active: boolean) => {
  const next = new Set(target.value);
  if (active) {
    next.add(id);
  } else {
    next.delete(id);
  }
  target.value = next;
};

/** 行级忙：握手探测、开关、删除任一在途，行内控件一律禁用。 */
const isPeerBusy = (id: number): boolean => busyIds.value.has(id) || probingIds.value.has(id);

/** 仅握手探测在途：状态文案据此显示「握手中」。 */
const isPeerProbing = (id: number): boolean => probingIds.value.has(id);

const setPeerBusy = (id: number, busy: boolean) => updateFlagSet(busyIds, id, busy);

const setPeerProbing = (id: number, probing: boolean) => updateFlagSet(probingIds, id, probing);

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

/** 入站接入文档：正文真源是仓库 docs 下的机制文档，以原文打进前端包，安装态也能直接展示。 */
const inboundDocHtml = computed(() => renderStaticMarkdown(inboundDoc));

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

const setSubViewActive = inject(SETTINGS_SUBVIEW_ACTIVE_KEY, () => {});
watch(() => showForm.value, (active) => { setSubViewActive(active); }, { immediate: true });

const openCreateForm = () => {
  scanPanelOpen.value = false;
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
  setPeerBusy(peer.id, true);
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
    setPeerBusy(peer.id, false);
  }
};

const handleProbe = async (peer: AcpPeerView) => {
  setPeerProbing(peer.id, true);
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
    setPeerProbing(peer.id, false);
  }
};

/** 把指定行就地标为探测失败：只改本地展示，后端记录不动，用户可从行菜单重试。 */
const markRowProbeFailed = (id: number, lastError: string) => {
  peers.value = peers.value.map(item => (item.id === id
    ? {...item, probeStatus: 'ERROR' as const, lastError}
    : item));
};

/** 批量添加后的静默异步探测：不弹 Toast，结果直接回填到对应行卡片。 */
const probePeerSilently = async (peer: AcpPeerView) => {
  setPeerProbing(peer.id, true);
  try {
    const res = await AcpPeerAPI.probe(peer.id);
    if (!isOk(res.code)) {
      markRowProbeFailed(peer.id, res.errMsg || t('settings.externalConnections.probeFailed'));
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === updated.id ? updated : item));
    }
  } catch (e: unknown) {
    markRowProbeFailed(peer.id, resolveUserFacingMessage(e, t('settings.externalConnections.probeFailed')));
  } finally {
    setPeerProbing(peer.id, false);
  }
};

const visibleDiscovered = computed(() =>
  discoveredPeers.value.filter(item => item.detected || Boolean(item.missingPrerequisite))
);

const addableDiscovered = computed(() =>
  visibleDiscovered.value.filter(item => item.detected && !item.alreadyAdded)
);

const addedDiscoveredCount = computed(() =>
  visibleDiscovered.value.filter(item => item.detected && item.alreadyAdded).length
);

const allAddableSelected = computed(() =>
  addableDiscovered.value.length > 0
  && addableDiscovered.value.every(item => selectedScanKeys.value.includes(item.peerKey))
);

const someAddableSelected = computed(() =>
  selectedScanKeys.value.length > 0 && !allAddableSelected.value
);

const scanSummaryText = computed(() => {
  const available = addableDiscovered.value.length;
  const added = addedDiscoveredCount.value;
  if (available > 0 && added > 0) {
    return t('settings.externalConnections.scanSummaryWithAdded', {available, added});
  }
  if (available > 0) {
    return t('settings.externalConnections.scanSummaryAvailable', {available});
  }
  if (added > 0) {
    return t('settings.externalConnections.scanSummaryAllAdded', {added});
  }
  return t('settings.externalConnections.scanSummaryNone');
});

/** 扫描项的能力描述取自前端语言预设；无匹配预设时留空串。 */
const resolveDiscoveredDescription = (item: AcpDiscoveredPeer): string => {
  const matched = agentPresets.value.find(preset => preset.peerKey === item.peerKey);
  return matched?.description || '';
};

const formatDiscoveredCommand = (item: AcpDiscoveredPeer): string =>
  [item.command, ...(item.args || [])].filter(Boolean).join(' ');

const toggleSelectAllDiscovered = (checked: boolean | Array<string | number>) => {
  // 多选数组模式下也会回调数组：空数组是真值，必须按长度判，否则「取消全选」会翻成全选。
  const selectAll = Array.isArray(checked) ? checked.length > 0 : checked;
  selectedScanKeys.value = selectAll ? addableDiscovered.value.map(item => item.peerKey) : [];
};

/**
 * 执行一次本机扫描。
 *
 * @param keptSelection 非 null 时只保留其中的可添加项勾选；null 表示按默认全选可添加项
 */
const runScan = async (keptSelection: Set<string> | null) => {
  scanPanelOpen.value = true;
  scanning.value = true;
  scanError.value = '';
  try {
    const res = await AcpPeerAPI.discover();
    if (!isOk(res.code)) {
      scanError.value = res.errMsg || t('settings.externalConnections.scanFailed');
      return;
    }
    const items = Array.isArray(res.data) ? res.data : [];
    discoveredPeers.value = items;
    const addableKeys = items
      .filter(item => item.detected && !item.alreadyAdded)
      .map(item => item.peerKey);
    selectedScanKeys.value = keptSelection === null
      ? addableKeys
      : addableKeys.filter(key => keptSelection.has(key));
  } catch (e: unknown) {
    scanError.value = resolveUserFacingMessage(e, t('settings.externalConnections.scanFailed'));
  } finally {
    scanning.value = false;
  }
};

const handleScan = async () => {
  await runScan(null);
};

/** 删除后重扫：只保留原勾选与新可添加项的交集，不把勾选重置成全选。 */
const rescanKeepingSelection = async () => {
  await runScan(new Set(selectedScanKeys.value));
};

const closeScanPanel = () => {
  scanPanelOpen.value = false;
};

const handleBatchAdd = async () => {
  const targets = addableDiscovered.value.filter(item => selectedScanKeys.value.includes(item.peerKey));
  if (targets.length === 0) return;

  batchAdding.value = true;
  const createdPeers: AcpPeerView[] = [];
  const createdKeys = new Set<string>();
  const failedNames: string[] = [];

  try {
    for (const item of targets) {
      try {
        const res = await AcpPeerAPI.create({
          peerKey: item.peerKey,
          name: item.name,
          command: item.command,
          args: item.args,
          description: resolveDiscoveredDescription(item),
          permissionPolicy: 'ASK_USER',
          enabled: true,
        });
        if (isOk(res.code) && res.data) {
          createdPeers.push(res.data);
          createdKeys.add(item.peerKey);
        } else {
          failedNames.push(item.name);
        }
      } catch {
        failedNames.push(item.name);
      }
    }

    if (createdPeers.length > 0) {
      discoveredPeers.value = discoveredPeers.value.map(item =>
        createdKeys.has(item.peerKey) ? {...item, alreadyAdded: true} : item
      );
      selectedScanKeys.value = selectedScanKeys.value.filter(key => !createdKeys.has(key));
      await loadPeers();

      if (failedNames.length === 0 && addableDiscovered.value.length === 0) {
        scanPanelOpen.value = false;
      }

      if (failedNames.length > 0) {
        toast(t('settings.externalConnections.scanAddPartial', {
          added: createdPeers.length,
          failed: failedNames.length,
          names: failedNames.join(t('common.listSeparator')),
        }), 'danger');
      } else {
        toast(t('settings.externalConnections.scanAddedProbing', {count: createdPeers.length}), 'success');
      }

      for (const created of createdPeers) {
        void probePeerSilently(created);
      }
    } else if (failedNames.length > 0) {
      toast(t('settings.externalConnections.scanAddFailed'), 'danger');
    }
  } finally {
    batchAdding.value = false;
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

  setPeerBusy(peer.id, true);
  try {
    const res = await AcpPeerAPI.delete(peer.id);
    if (!isOk(res.code)) {
      toast(res.errMsg || t('settings.externalConnections.deleteFailed'), 'danger');
      return;
    }
    peers.value = peers.value.filter(item => item.id !== peer.id);
    toast(t('settings.externalConnections.deletedToast', {name: peer.name}), 'success');
    if (scanPanelOpen.value) {
      void rescanKeepingSelection();
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, t('settings.externalConnections.deleteFailed')), 'danger');
  } finally {
    setPeerBusy(peer.id, false);
  }
};

const inboundDocExpanded = ref(false);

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
  if (isPeerProbing(peer.id) && peer.probeStatus === 'UNKNOWN') {
    return t('settings.externalConnections.menuProbing');
  }
  if (peer.probeStatus === 'READY') return t('settings.externalConnections.statusReady');
  if (peer.probeStatus === 'ERROR') return t('settings.externalConnections.statusError');
  return t('settings.externalConnections.statusUntested');
};

const buildPeerMenuItems = (peer: AcpPeerView): ActionMenuItem[] => [
  {
    key: 'probe',
    label: isPeerProbing(peer.id)
      ? t('settings.externalConnections.menuProbing')
      : t('settings.externalConnections.menuProbe'),
    disabled: isPeerBusy(peer.id),
    onSelect: () => handleProbe(peer),
  },
  {
    key: 'edit',
    label: t('common.edit'),
    disabled: isPeerBusy(peer.id),
    onSelect: () => startEdit(peer),
  },
  {
    key: 'remove',
    label: t('common.remove'),
    separatorBefore: true,
    disabled: isPeerBusy(peer.id),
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
        @click="activeSubTab = 'inbound'; scanPanelOpen = false; closeForm()"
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
              :disabled="scanning || batchAdding"
              class="inline-flex items-center gap-1.5 h-8 px-3 rounded-md border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors disabled:opacity-50 whitespace-nowrap"
              @click="handleScan"
            >
              <span
                v-if="scanning"
                class="h-3 w-3 animate-spin rounded-full border border-current border-t-transparent"
                aria-hidden="true"
              ></span>
              <span>{{ scanning ? t('settings.externalConnections.scanningLocal') : t('settings.externalConnections.scanLocal') }}</span>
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

        <!-- 本机自动扫描结果面板 -->
        <section
          v-if="scanPanelOpen"
          class="shrink-0 mt-4 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas overflow-hidden"
        >
          <div class="flex flex-wrap items-center justify-between gap-2 px-4 py-2.5 border-b border-lx-border-subtle">
            <div class="flex flex-wrap items-center gap-2.5 min-w-0">
              <span class="text-xs font-semibold text-lx-primary">{{ t('settings.externalConnections.scanTitle') }}</span>
              <span v-if="!scanning && !scanError" class="text-xs tabular-nums text-lx-faint">
                {{ scanSummaryText }}
              </span>
            </div>
            <div class="flex items-center gap-2 shrink-0">
              <button
                type="button"
                :disabled="scanning || batchAdding"
                class="h-7 px-2.5 rounded-md border border-lx-border text-xs text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors disabled:opacity-50"
                @click="handleScan"
              >
                {{ t('settings.externalConnections.scanRescan') }}
              </button>
              <button
                type="button"
                :disabled="batchAdding"
                class="h-7 px-2.5 rounded-md text-xs text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer transition-colors disabled:opacity-50"
                @click="closeScanPanel"
              >
                {{ t('settings.externalConnections.scanClose') }}
              </button>
            </div>
          </div>

          <div v-if="scanning" class="px-4 py-6 text-center text-xs text-lx-muted">
            {{ t('settings.externalConnections.scanningLocal') }}
          </div>

          <div v-else-if="scanError" class="px-4 py-5 text-center text-xs text-lx-danger space-y-2">
            <p>{{ scanError }}</p>
            <button
              type="button"
              class="px-3 py-1 text-xs border border-lx-danger-border text-lx-danger hover:bg-lx-danger-soft rounded-md cursor-pointer transition-colors"
              @click="handleScan"
            >
              {{ t('common.retry') }}
            </button>
          </div>

          <div v-else-if="visibleDiscovered.length === 0" class="px-4 py-6 text-center text-xs text-lx-faint">
            {{ t('settings.externalConnections.scanEmpty') }}
          </div>

          <template v-else>
            <div class="divide-y divide-lx-border-subtle max-h-60 overflow-y-auto ext-scroll">
              <label
                v-for="item in visibleDiscovered"
                :key="item.peerKey"
                class="flex items-start gap-3 px-4 py-3 transition-colors"
                :class="item.detected && !item.alreadyAdded && !batchAdding
                  ? 'cursor-pointer hover:bg-lx-surface-hover/70'
                  : 'opacity-75 cursor-default'"
              >
                <div class="pt-0.5">
                  <LxCheckbox
                    v-model="selectedScanKeys"
                    :value="item.peerKey"
                    :disabled="!item.detected || item.alreadyAdded || batchAdding"
                    :label="item.name"
                  />
                </div>
                <div class="min-w-0 flex-1">
                  <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
                    <span class="text-xs font-semibold text-lx-primary">{{ item.name }}</span>
                    <span
                      v-if="item.alreadyAdded"
                      class="inline-flex h-5 items-center rounded border border-lx-border-subtle bg-lx-surface-hover px-1.5 text-[11px] leading-none text-lx-muted"
                    >
                      {{ t('settings.externalConnections.scanStatusAdded') }}
                    </span>
                    <span
                      v-else-if="item.detected"
                      class="inline-flex h-5 items-center rounded border border-lx-border-subtle bg-lx-surface-hover px-1.5 text-[11px] leading-none text-lx-secondary"
                    >
                      {{ t('settings.externalConnections.scanStatusAvailable') }}
                    </span>
                    <span
                      v-else-if="item.missingPrerequisite"
                      class="text-xs text-lx-danger"
                    >
                      {{ t('settings.externalConnections.scanMissingRuntime', {runtime: item.missingPrerequisite}) }}
                    </span>
                  </div>
                  <p v-if="resolveDiscoveredDescription(item)" class="mt-0.5 text-xs text-lx-muted">
                    {{ resolveDiscoveredDescription(item) }}
                  </p>
                  <div class="mt-1 flex flex-wrap items-center gap-x-2 gap-y-0.5 font-mono text-[11px] text-lx-faint">
                    <span class="text-lx-tertiary truncate max-w-full" :title="formatDiscoveredCommand(item)">
                      {{ formatDiscoveredCommand(item) }}
                    </span>
                    <template v-if="item.commandPath">
                      <span aria-hidden="true" class="opacity-40">·</span>
                      <span class="truncate max-w-full" :title="item.commandPath">
                        {{ t('settings.externalConnections.scanCommandPath', {path: item.commandPath}) }}
                      </span>
                    </template>
                  </div>
                </div>
              </label>
            </div>

            <div
              v-if="addableDiscovered.length > 0"
              class="flex flex-wrap items-center justify-between gap-3 px-4 py-2.5 border-t border-lx-border-subtle bg-lx-surface-sunken/40"
            >
              <div class="inline-flex items-center gap-2.5">
                <label class="inline-flex items-center gap-2 text-xs text-lx-secondary cursor-pointer select-none">
                  <LxCheckbox
                    :model-value="allAddableSelected"
                    :indeterminate="someAddableSelected"
                    :disabled="batchAdding"
                    @update:model-value="toggleSelectAllDiscovered"
                  />
                  <span>{{ t('settings.externalConnections.scanSelectAll') }}</span>
                </label>
                <span class="text-xs text-lx-faint tabular-nums">
                  {{ t('settings.externalConnections.scanSelectedCount', {selected: selectedScanKeys.length, total: addableDiscovered.length}) }}
                </span>
              </div>
              <button
                type="button"
                :disabled="selectedScanKeys.length === 0 || batchAdding"
                class="inline-flex items-center gap-1.5 h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors disabled:opacity-50 whitespace-nowrap"
                @click="handleBatchAdd"
              >
                <span
                  v-if="batchAdding"
                  class="h-3 w-3 animate-spin rounded-full border border-current border-t-transparent"
                  aria-hidden="true"
                ></span>
                <span>{{ batchAdding
                  ? t('settings.externalConnections.scanAdding')
                  : t('settings.externalConnections.scanAddSelected', {count: selectedScanKeys.length}) }}</span>
              </button>
            </div>
          </template>
        </section>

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
                      v-if="isPeerBusy(peer.id)"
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
                <LxSwitch
                  :model-value="peer.enabled"
                  :label="peer.enabled
                    ? t('settings.externalConnections.toggleDisableAria', {name: peer.name})
                    : t('settings.externalConnections.toggleEnableAria', {name: peer.name})"
                  :disabled="isPeerBusy(peer.id)"
                  @update:model-value="handleToggle(peer)"
                />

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
            class="inline-flex items-center gap-1 h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors"
            :aria-expanded="inboundDocExpanded"
            @click="inboundDocExpanded = !inboundDocExpanded"
          >
            <span>{{ inboundDocExpanded
              ? t('settings.externalConnections.collapseDoc')
              : t('settings.externalConnections.openDoc') }}</span>
            <svg
              class="w-3.5 h-3.5 transition-transform duration-150"
              :class="{ 'rotate-180': inboundDocExpanded }"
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
      <div
        v-if="inboundDocExpanded"
        class="ext-scroll inbound-doc flex-1 min-h-0 overflow-y-auto overscroll-contain mt-4 px-5 py-4 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas"
        v-html="inboundDocHtml"
      ></div>
    </div>
  </div>
</template>

<style scoped>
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

/* 入站机制文档：正文基准取设置页字号，标题只靠字号与上边距分层 */
.inbound-doc {
  font-size: var(--lx-font-size-md);
  line-height: 1.75;
  color: var(--lx-text-secondary);
}

.inbound-doc :deep(h1) {
  font-size: var(--lx-font-size-xl);
  font-weight: 600;
  color: var(--lx-text-primary);
}

.inbound-doc :deep(h2) {
  margin-top: 1.75rem;
  margin-bottom: 0.5rem;
  font-size: var(--lx-font-size-lg);
  font-weight: 600;
  color: var(--lx-text-primary);
}

.inbound-doc :deep(h3) {
  margin-top: 1.25rem;
  margin-bottom: 0.4rem;
  font-size: var(--lx-font-size-md);
  font-weight: 600;
  color: var(--lx-text-primary);
}

.inbound-doc :deep(p),
.inbound-doc :deep(ul),
.inbound-doc :deep(ol),
.inbound-doc :deep(blockquote),
.inbound-doc :deep(pre),
.inbound-doc :deep(table) {
  margin-top: 0.6rem;
}

.inbound-doc :deep(ul) {
  padding-left: 1.25rem;
  list-style-type: disc;
}

.inbound-doc :deep(ol) {
  padding-left: 1.25rem;
  list-style-type: decimal;
}

.inbound-doc :deep(li) {
  margin-top: 0.25rem;
}

.inbound-doc :deep(strong) {
  font-weight: 600;
  color: var(--lx-text-primary);
}

.inbound-doc :deep(code) {
  padding: 0.1rem 0.3rem;
  border-radius: 0.35rem;
  font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, "Liberation Mono", "Courier New", monospace;
  font-size: 0.92em;
  background-color: var(--lx-inline-code-bg);
  color: var(--lx-text-primary-soft);
}

.inbound-doc :deep(pre) {
  padding: 0.75rem 0.9rem;
  border: 1px solid var(--lx-code-block-border);
  border-radius: 0.75rem;
  background-color: var(--lx-code-block-bg);
  overflow-x: auto;
  line-height: 1.55;
}

.inbound-doc :deep(pre code) {
  padding: 0;
  background-color: transparent;
  color: var(--lx-code-text);
  font-size: 0.92em;
}

.inbound-doc :deep(table) {
  display: block;
  width: 100%;
  border-collapse: collapse;
  overflow-x: auto;
  font-size: var(--lx-font-size-sm);
}

.inbound-doc :deep(th),
.inbound-doc :deep(td) {
  padding: 0.4rem 0.6rem;
  border: 1px solid var(--lx-border-subtle);
  text-align: left;
  vertical-align: top;
}

.inbound-doc :deep(th) {
  font-weight: 600;
  color: var(--lx-text-primary);
  background-color: var(--lx-surface-sunken);
}

.inbound-doc :deep(blockquote) {
  padding-left: 0.85rem;
  border-left: 2px solid var(--lx-border-strong);
  color: var(--lx-text-muted);
}

.inbound-doc :deep(hr) {
  height: 1px;
  margin: 1.25rem 0;
  border: none;
  background-color: var(--lx-border-subtle);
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
