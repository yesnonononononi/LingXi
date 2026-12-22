<script setup lang="ts">
import {computed, onMounted, ref} from 'vue';
import ActionMenu from '../../../components/common/ActionMenu.vue';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
import LxInput from '../../../components/common/LxInput.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {useConfirm} from '../../../composables/useConfirm';
import {toast} from '../../../composables/useToast';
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

const AGENT_PRESETS: AgentPreset[] = [
  {
    peerKey: 'gemini-cli',
    name: 'Gemini CLI',
    command: 'gemini',
    args: ['--experimental-acp'],
    description: 'Google Gemini CLI（原生标准 ACP）',
  },
  {
    peerKey: 'antigravity',
    name: 'Google Antigravity',
    command: 'agy',
    args: ['acp'],
    description: 'Google Antigravity 代理（原生标准 ACP）',
  },
  {
    peerKey: 'claude-code',
    name: 'Claude Code',
    command: 'npx',
    args: ['-y', '@agentclientprotocol/claude-agent-acp'],
    description: 'Claude Code（官方 ACP 适配器）',
  },
  {
    peerKey: 'codex',
    name: 'OpenAI Codex',
    command: 'npx',
    args: ['-y', '@agentclientprotocol/codex-acp'],
    description: 'OpenAI Codex CLI（官方 ACP 适配器）',
  },
];

const PERMISSION_POLICY_OPTIONS = [
  {
    value: 'ASK_USER',
    label: '每次由我审批',
    desc: '外部 Agent 请求受控操作时，实时推送到主会话审批卡片等待确认',
  },
  {
    value: 'AUTO_APPROVE',
    label: '自动批准',
    desc: '自动选择允许（优先 allow_once），适合已信任的自动化委派',
  },
  {
    value: 'REJECT_ALL',
    label: '一律拒绝',
    desc: '拒绝所有需要审批的受控操作，仅允许只读或免审批步骤',
  },
];

const {confirm} = useConfirm();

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
      label: '跟随 Agent 默认',
      desc: formCurrentModel.value
        ? `当前默认：${formCurrentModel.value}`
        : '不覆盖，沿用外部 Agent 自身默认模型',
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
      desc: '当前已保存的模型标识',
    });
  }
  return opts;
});

/** 后端真实 origin：统一走 apiConfig 解析，取不到时回落本机默认端口 8088。 */
const localOrigin = computed(() => resolveBackendOrigin() || 'http://127.0.0.1:8088');
const sessionsEndpoint = computed(() => `${localOrigin.value}/sessions`);

/** 给第三方 Agent/CLI 复制的入站接入提示词（让外部驱动 LingXi）。 */
const inboundPrompt = computed(() => `你可以通过 lx CLI（推荐给命令行/脚本型 Agent）、标准 ACP 或本机 HTTP + SSE 控制面调用 LingXi。

【前提条件】
- 本机 LingXi 后端正在运行（当前地址：${localOrigin.value}）。
- 使用 lx CLI 前，确保 lx 可执行（已在 PATH 中，或使用仓库/安装目录的 bin/lx.cmd），且本机已通过 LingXi 桌面端登录或执行过 \`lx pair --code <接入码> --url ${localOrigin.value}\` 完成设备配对（配对后 lx 自动握手换凭证，无需手传 --token）。
- 直接调用 HTTP + SSE 控制面时，所有请求必须携带 \`Authorization: Bearer <token>\`（回环地址不豁免）。

【完整协议文档】
需要完整字段定义、错误码与多 Agent 协作规范（并发防冲突、幂等草稿语义）时，先读：
- 桌面安装版：<LingXi安装目录>/resources/docs/lx-cli-guide.md
- 源码仓库：packages/lx-cli/README.md

【快速参考】
1. lx CLI（命令行/脚本型 Agent 优先）：
   - 检查连接：lx status --url ${localOrigin.value}
   - 创建/复用会话：lx sessions new --cwd "<绝对路径>" --url ${localOrigin.value} [--mode AUTO|PLAN|ASK] [--permission APPROVAL_REQUIRED|DELEGATED_APPROVAL|FULL_ACCESS]
   - 执行任务（支持多轮复用）：lx run --session <sessionId> --url ${localOrigin.value} "<任务>"
   - 无人值守免审批可传 --permission FULL_ACCESS；否则遇到审批/提问会在 stderr 提示 interactionId 并等待处理。

2. 标准 ACP（仅适用于 Orca 等 ACP 宿主客户端，请勿在命令行 Agent 中直接运行阻塞 stdio）：
   lx acp --url ${localOrigin.value}

3. 本机 HTTP + SSE 控制面速查（REST 统一返回 { "code": 1, "data": ... }）：
   - 创建/复用会话：POST ${sessionsEndpoint.value}（会话 ID 在 data.sessionId）
   - 订阅事件流：GET ${sessionsEndpoint.value}/{sessionId}/events（先收到 event: READY 再发 prompt；业务事件在 event: envelope 的 data.event）
   - 发送轮次：POST ${sessionsEndpoint.value}/{sessionId}/prompt
   - 响应审批或提问：POST ${sessionsEndpoint.value}/{sessionId}/interactions/{interactionId}（action: "approve" | "reject" | "answer"）
   - 中断轮次：POST ${sessionsEndpoint.value}/{sessionId}/cancel`);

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
      errorMsg.value = res.errMsg || '加载外部连接列表失败';
      return;
    }
    peers.value = Array.isArray(res.data) ? res.data : [];
  } catch (e: unknown) {
    errorMsg.value = resolveUserFacingMessage(e, '加载外部连接列表失败');
  } finally {
    loading.value = false;
  }
};

const handleSave = async () => {
  formError.value = '';
  if (!form.value.name.trim() || !form.value.command.trim()) {
    formError.value = '名称与启动命令不能为空';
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
      formError.value = res.errMsg || (isEdit ? '保存修改失败' : '添加失败');
      return;
    }
    closeForm();
    toast(isEdit ? '已保存修改' : '已添加外部 Agent', 'success');
    await loadPeers();
  } catch (e: unknown) {
    formError.value = resolveUserFacingMessage(e, editingId.value != null ? '保存修改失败' : '添加失败');
  } finally {
    submitting.value = false;
  }
};

const handleToggle = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.toggleEnabled(peer.id, !peer.enabled);
    if (!isOk(res.code)) {
      toast(res.errMsg || '状态切换失败', 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, '状态切换失败'), 'danger');
  } finally {
    busyId.value = null;
  }
};

const handleProbe = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.probe(peer.id);
    if (!isOk(res.code)) {
      toast(res.errMsg || '握手测试失败', 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
      if (updated.probeStatus === 'READY') {
        const count = updated.availableModels?.length ?? 0;
        toast(count > 0 ? `${updated.name} 握手成功（发现 ${count} 个模型）` : `${updated.name} 握手成功`, 'success');
      } else if (updated.lastError) {
        toast(`握手失败：${updated.lastError}`, 'danger');
      }
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, '握手测试失败'), 'danger');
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
      toast(res.errMsg || '探测模型失败', 'danger');
      return;
    }
    const updated = res.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === updated.id ? updated : item));
      formAvailableModels.value = updated.availableModels || [];
      formCurrentModel.value = updated.currentModel || null;
      if (updated.probeStatus === 'READY') {
        const count = formAvailableModels.value.length;
        toast(count > 0 ? `已探测到 ${count} 个可选模型` : '握手成功，但该 Agent 未声明可选模型列表', count > 0 ? 'success' : 'info');
      } else if (updated.lastError) {
        toast(`探测失败：${updated.lastError}`, 'danger');
      }
    }
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, '探测模型失败'), 'danger');
  } finally {
    probingForm.value = false;
  }
};

const handleDelete = async (peer: AcpPeerView) => {
  const accepted = await confirm({
    title: '删除外部 Agent',
    content: `确认删除「${peer.name}」吗？`,
    warning: '删除后会立即关闭该 Agent 正在复用的子进程并取消在途审批。',
    type: 'danger',
    confirmText: '确认删除',
  });
  if (!accepted) return;

  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.delete(peer.id);
    if (!isOk(res.code)) {
      toast(res.errMsg || '删除失败', 'danger');
      return;
    }
    peers.value = peers.value.filter(item => item.id !== peer.id);
    toast(`已删除 ${peer.name}`, 'success');
  } catch (e: unknown) {
    toast(resolveUserFacingMessage(e, '删除失败'), 'danger');
  } finally {
    busyId.value = null;
  }
};

const inboundPromptExpanded = ref(false);

const copyInboundPrompt = async () => {
  try {
    await navigator.clipboard.writeText(inboundPrompt.value);
    copied.value = true;
    toast('已复制接入提示词', 'success');
    setTimeout(() => {
      copied.value = false;
    }, 1800);
  } catch {
    toast('复制失败，请手动复制文本', 'danger');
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
  if (!peer.enabled) return '已停用';
  if (peer.probeStatus === 'READY') return '握手就绪';
  if (peer.probeStatus === 'ERROR') return '握手失败';
  return '未测试';
};

const buildPeerMenuItems = (peer: AcpPeerView): ActionMenuItem[] => [
  {
    key: 'probe',
    label: busyId.value === peer.id ? '握手中…' : '测试握手',
    disabled: busyId.value === peer.id,
    onSelect: () => handleProbe(peer),
  },
  {
    key: 'edit',
    label: '编辑',
    disabled: busyId.value === peer.id,
    onSelect: () => startEdit(peer),
  },
  {
    key: 'remove',
    label: '删除',
    separatorBefore: true,
    disabled: busyId.value === peer.id,
    onSelect: () => handleDelete(peer),
  },
];

const policyLabel = (policy: string): string => {
  if (policy === 'AUTO_APPROVE') return '自动批准';
  if (policy === 'REJECT_ALL') return '一律拒绝';
  return '人工审批';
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
    list.push(`模型 ${resolveModelLabel(peer, peer.defaultModel)}`);
  } else if (peer.probeStatus === 'READY' && peer.currentModel) {
    list.push(`默认模型 ${resolveModelLabel(peer, peer.currentModel)}`);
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
        委派外部 Agent
      </button>
      <button
        type="button"
        class="rounded-md px-2.5 py-1 text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'inbound'
          ? 'bg-lx-surface-active text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover'"
        @click="activeSubTab = 'inbound'; closeForm()"
      >
        被外部调用
      </button>
    </div>

    <!-- 分栏 1：出站委派（标准 ACP / stdio） -->
    <template v-if="activeSubTab === 'outbound'">
      <!-- 列表视图：视口固定，顶部操作栏常驻，下侧列表独立滚动 -->
      <div v-if="!showForm" class="flex-1 min-h-0 flex flex-col overflow-hidden mt-4">
        <div class="shrink-0 flex items-center justify-between gap-4 pb-4 border-b border-lx-border-subtle">
          <p class="text-xs leading-relaxed text-lx-muted min-w-0">
            通过标准 ACP（stdio）按需拉起本机 CLI 并在同会话内复用，权限请求直接桥接到主会话审批卡片。
          </p>
          <div class="flex items-center gap-2 shrink-0">
            <button
              type="button"
              :disabled="loading"
              class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors disabled:opacity-50 whitespace-nowrap"
              @click="loadPeers"
            >
              刷新
            </button>
            <button
              type="button"
              class="inline-flex items-center gap-1.5 h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors whitespace-nowrap"
              @click="openCreateForm"
            >
              <span>+</span>
              <span>添加 Agent</span>
            </button>
          </div>
        </div>

        <section class="flex-1 min-h-0 flex flex-col overflow-hidden mt-5">
          <div class="shrink-0 mb-2 flex flex-wrap items-center justify-between gap-2">
            <div class="flex items-center gap-3">
              <span class="text-xs font-medium text-lx-muted">外部标准 ACP Agent</span>
              <span v-if="!loading && !errorMsg && peers.length > 0" class="text-xs tabular-nums text-lx-faint">
                {{ peerStats.enabled }} / {{ peerStats.total }} 已启用 · {{ peerStats.ready }} 握手就绪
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
                全部 ({{ peerStats.total }})
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="statusFilter === 'enabled'"
                @click="statusFilter = 'enabled'"
                class="h-6 rounded px-2.5 text-xs tabular-nums cursor-pointer transition-colors"
                :class="statusFilter === 'enabled' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
              >
                已启用 ({{ peerStats.enabled }})
              </button>
              <button
                type="button"
                role="tab"
                :aria-selected="statusFilter === 'disabled'"
                @click="statusFilter = 'disabled'"
                class="h-6 rounded px-2.5 text-xs tabular-nums cursor-pointer transition-colors"
                :class="statusFilter === 'disabled' ? 'bg-lx-surface-active text-lx-primary' : 'text-lx-muted hover:text-lx-primary'"
              >
                已停用 ({{ peerStats.disabled }})
              </button>
            </div>
          </div>

          <!-- 加载中 -->
          <LxSkeleton v-if="loading && !peers.length" variant="cards" :rows="3" label="正在加载外部连接…" />

          <!-- 加载失败 -->
          <div v-else-if="errorMsg" class="py-8 text-center text-xs text-lx-danger space-y-2 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas">
            <p>{{ errorMsg }}</p>
            <button
              type="button"
              class="px-3 py-1 text-xs border border-lx-danger-border text-lx-danger hover:bg-lx-danger-soft rounded-md cursor-pointer transition-colors"
              @click="loadPeers"
            >
              重试
            </button>
          </div>

          <!-- 空状态 -->
          <div
            v-else-if="!peers.length"
            class="py-12 text-center text-xs text-lx-faint border border-dashed rounded-xl border-lx-border-subtle"
          >
            暂无外部 ACP Agent，点击右上角「添加 Agent」配置本机 CLI 或选择内置预设。
          </div>

          <!-- 统一细线分隔滚动列表 -->
          <div
            v-else
            class="ext-scroll flex-1 min-h-0 overflow-y-auto overscroll-contain rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas divide-y divide-lx-border-subtle"
          >
            <div v-if="filteredPeers.length === 0" class="py-10 text-center text-xs text-lx-faint">
              当前筛选条件下没有外部 ACP Agent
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
                  握手失败：{{ peer.lastError }}
                </p>
              </div>

              <div class="flex shrink-0 items-center gap-2.5 pt-0.5">
                <button
                  type="button"
                  role="switch"
                  :aria-checked="peer.enabled"
                  :aria-label="`${peer.enabled ? '停用' : '启用'} ${peer.name}`"
                  :disabled="busyId === peer.id"
                  class="ext-switch"
                  @click="handleToggle(peer)"
                >
                  <span class="ext-switch__thumb" aria-hidden="true" />
                </button>

                <ActionMenu
                  :items="buildPeerMenuItems(peer)"
                  label="更多操作"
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
            {{ editingId != null ? '编辑外部 ACP Agent' : '添加外部 ACP Agent' }}
          </h4>
          <button
            type="button"
            class="px-3 py-1.5 rounded-md border border-lx-border text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition-colors"
            @click="closeForm"
          >
            返回列表
          </button>
        </div>

        <!-- 内置预设（仅新增模式显示） -->
        <div v-if="editingId == null" class="space-y-1.5">
          <label class="text-xs font-medium text-lx-secondary">从常用预设填充</label>
          <div class="grid grid-cols-2 sm:grid-cols-4 gap-2">
            <button
              v-for="preset in AGENT_PRESETS"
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
            <label class="text-xs font-medium text-lx-secondary">名称</label>
            <LxInput v-model="form.name" placeholder="例如 Gemini CLI" class="w-full" />
          </div>
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">标识 peerKey（可选）</label>
            <LxInput v-model="form.peerKey" placeholder="默认按名称生成，例如 gemini-cli" class="w-full" />
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">启动命令</label>
            <LxInput v-model="form.command" placeholder="例如 gemini / agy / npx" class="w-full" />
          </div>
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">启动参数（空格分隔）</label>
            <LxInput v-model="form.argsText" placeholder="例如 --experimental-acp" class="w-full" />
          </div>
        </div>

        <div class="grid grid-cols-1 sm:grid-cols-2 gap-4">
          <div class="space-y-1.5">
            <label class="text-xs font-medium text-lx-secondary">权限审批策略</label>
            <SettingsSelect
              id="acp-peer-permission-policy"
              label="权限审批策略"
              :model-value="form.permissionPolicy"
              :options="PERMISSION_POLICY_OPTIONS"
              @update:model-value="form.permissionPolicy = ($event as AcpPermissionPolicy)"
            />
          </div>
          <div class="space-y-1.5">
            <div class="flex items-center justify-between gap-2">
              <label class="text-xs font-medium text-lx-secondary">默认模型（可选）</label>
              <button
                v-if="editingId != null"
                type="button"
                :disabled="probingForm"
                class="text-lx-fs-xs font-medium text-lx-accent hover:underline cursor-pointer disabled:opacity-50"
                @click="handleProbeModelsInForm"
              >
                {{ probingForm ? '探测中…' : '探测模型' }}
              </button>
            </div>
            <SettingsSelect
              v-if="formAvailableModels.length > 0"
              id="acp-peer-default-model"
              label="默认模型"
              :model-value="form.defaultModel"
              :options="modelSelectOptions"
              @update:model-value="form.defaultModel = $event"
            />
            <LxInput
              v-else
              v-model="form.defaultModel"
              placeholder="留空沿用外部 Agent 默认；保存后可探测可选列表"
              class="w-full"
            />
          </div>
        </div>

        <div class="space-y-1.5">
          <label class="text-xs font-medium text-lx-secondary">能力描述（可选）</label>
          <LxInput v-model="form.description" placeholder="说明该外部 Agent 擅长的任务领域" class="w-full" />
        </div>

        <p v-if="formError" class="text-xs text-lx-danger">{{ formError }}</p>

        <div class="flex items-center justify-end gap-2 pt-2 border-t border-lx-border-subtle">
          <button
            type="button"
            class="px-3.5 py-1.5 rounded-xl border border-lx-border-strong text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition"
            @click="closeForm"
          >
            取消
          </button>
          <button
            type="button"
            :disabled="submitting"
            class="px-4 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition disabled:opacity-50"
            @click="handleSave"
          >
            {{ submitting ? '保存中…' : (editingId != null ? '保存修改' : '保存配置') }}
          </button>
        </div>
      </div>
    </template>

    <!-- 分栏 2：被外部调用（入站 ACP 接入说明） -->
    <div v-else class="flex-1 min-h-0 flex flex-col overflow-hidden mt-4">
      <div class="shrink-0 flex items-center justify-between gap-4 pb-4 border-b border-lx-border-subtle">
        <div class="min-w-0">
          <h4 class="text-sm font-medium text-lx-primary">让外部客户端调用本机 LingXi</h4>
          <p class="mt-0.5 text-xs leading-relaxed text-lx-muted">
            复制接入说明发给第三方 Agent，可通过标准 ACP（lx acp）或本机 HTTP 控制面驱动 LingXi。
          </p>
        </div>
        <div class="flex items-center gap-2 shrink-0">
          <button
            type="button"
            class="inline-flex items-center gap-1 h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors"
            :aria-expanded="inboundPromptExpanded"
            @click="inboundPromptExpanded = !inboundPromptExpanded"
          >
            <span>{{ inboundPromptExpanded ? '收起提示词' : '查看提示词' }}</span>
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
            {{ copied ? '已复制' : '复制提示词' }}
          </button>
        </div>
      </div>
      <div class="shrink-0 mt-4 rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas p-4">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <h5 class="text-xs font-medium text-lx-primary">lx CLI 前置依赖</h5>
            <p class="mt-1 text-xs leading-relaxed text-lx-muted">
              lx 命令需要一个 Node.js 运行时，由应用按需下载到本机数据目录，不随安装包分发。
            </p>
            <p class="mt-2 text-xs font-medium text-lx-primary-soft">{{ nodeSummary }}</p>
            <p v-if="nodeHint" class="mt-0.5 text-xs leading-relaxed text-lx-muted">{{ nodeHint }}</p>
            <progress
              v-if="nodeDownloading"
              class="ext-progress mt-2 h-1.5 w-56 max-w-full"
              :value="nodeRuntime?.percent ?? 0"
              max="100"
              aria-label="Node 运行时下载进度"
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
              取消下载
            </button>
            <button
              v-else-if="nodeRuntime?.status === 'INSTALLED'"
              type="button"
              :disabled="nodeBusy"
              class="inline-flex items-center h-8 px-3 rounded-md border border-lx-border-subtle bg-lx-surface hover:bg-lx-surface-hover text-lx-secondary text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
              @click="uninstallNodeRuntime"
            >
              卸载
            </button>
            <button
              v-else-if="nodeCanDownload"
              type="button"
              :disabled="nodeBusy"
              class="inline-flex items-center h-8 px-3.5 rounded-md bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition-colors disabled:cursor-not-allowed disabled:opacity-50"
              @click="downloadNodeRuntime"
            >
              {{ nodeRuntime?.status === 'FAILED' ? '重试下载' : '下载运行时' }}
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
