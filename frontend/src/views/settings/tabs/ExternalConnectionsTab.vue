<script setup lang="ts">
import {computed, onMounted, ref} from 'vue';
import LxInput from '../../../components/common/LxInput.vue';
import LxListCard from '../../../components/common/LxListCard.vue';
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
import {actionClass, chipClass, type ChipTone} from '../../../utils/listCardTone';

type SubTab = 'outbound' | 'inbound';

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
const inboundPrompt = computed(() => `你可以通过标准 ACP（stdio）或本机 HTTP 控制面调用 LingXi 协助完成任务：

1. 标准 ACP（推荐，适用于 Orca 等 ACP 客户端）：
   lx acp --url ${localOrigin.value} --token <本机接入凭证>

2. 本机 HTTP + SSE 控制面（所有请求需带 Authorization: Bearer <本机接入凭证>）：
   - 创建会话：POST ${sessionsEndpoint.value}
     Body: { "cwd": "<工作目录绝对路径>", "name": "<会话名>" }
   - 订阅流式事件：GET ${sessionsEndpoint.value}/{sessionId}/events （SSE: agent_message_chunk / tool_call / permission_request / turn_completed）
   - 发送任务轮次：POST ${sessionsEndpoint.value}/{sessionId}/prompt
     Body: { "commandId": "<唯一幂等键>", "prompt": [{"type": "text", "text": "<任务内容>"}] }
   - 响应审批交互：POST ${sessionsEndpoint.value}/{sessionId}/interactions/{interactionId}
     Body: { "commandId": "<唯一幂等键>", "action": "approve" | "reject", "text": "" }
   - 中断当前轮次：POST ${sessionsEndpoint.value}/{sessionId}/cancel

3. 命令行单轮调用：
   lx run --cwd "<目录>" --url ${localOrigin.value} --token <本机接入凭证> "<任务>"`);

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
    if (res.data) {
      peers.value = peers.value.map(item => (item.id === peer.id ? res.data : item));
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
        toast(count > 0 ? `已探测到 ${count} 个可选模型` : '握手成功，但该 Agent 未声明可选模型列表', count > 0 ? 'success' : 'warning');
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

const copyInboundPrompt = async () => {
  try {
    await navigator.clipboard.writeText(inboundPrompt.value);
    copied.value = true;
    toast('已复制接入提示词', 'success');
    setTimeout(() => {
      copied.value = false;
    }, 1800);
  } catch {
    toast('复制失败，请手动复制文本', 'warning');
  }
};

/** 状态唯一：停用优先（配置态），否则展示最近一次握手结果（运行态）。 */
const statusTone = (peer: AcpPeerView): ChipTone => {
  if (!peer.enabled) return 'muted';
  if (peer.probeStatus === 'READY') return 'ok';
  if (peer.probeStatus === 'ERROR') return 'danger';
  return 'muted';
};

const statusLabel = (peer: AcpPeerView): string => {
  if (!peer.enabled) return '已停用';
  if (peer.probeStatus === 'READY') return '握手就绪';
  if (peer.probeStatus === 'ERROR') return '握手失败';
  return '未测试';
};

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
  <div class="space-y-4">
    <!-- 页内分栏：出站（委派外部 Agent） / 入站（被外部调用） -->
    <div class="flex items-center gap-1.5 border-b border-lx-border-subtle pb-2.5">
      <button
        type="button"
        class="rounded-lg px-2.5 py-1 text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'outbound'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover'"
        @click="activeSubTab = 'outbound'"
      >
        委派外部 Agent
      </button>
      <button
        type="button"
        class="rounded-lg px-2.5 py-1 text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'inbound'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover'"
        @click="activeSubTab = 'inbound'; closeForm()"
      >
        被外部调用
      </button>
    </div>

    <!-- 分栏 1：出站委派（标准 ACP / stdio） -->
    <template v-if="activeSubTab === 'outbound'">
      <!-- 列表视图 -->
      <div v-if="!showForm" class="space-y-4">
        <div class="flex items-start justify-between gap-3">
          <div class="min-w-0">
            <h4 class="text-sm font-semibold text-lx-primary">外部标准 ACP Agent</h4>
            <p class="mt-0.5 text-lx-fs-sm leading-relaxed text-lx-muted">
              通过标准 ACP（stdio）按需拉起本机 CLI 并在同会话内复用，权限请求直接桥接到主会话审批卡片。
            </p>
          </div>
          <div class="flex items-center gap-2 shrink-0">
            <button
              type="button"
              :disabled="loading"
              class="px-3 py-1.5 rounded-xl border border-lx-border-strong text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition disabled:opacity-50"
              @click="loadPeers"
            >
              刷新
            </button>
            <button
              type="button"
              class="px-3 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition"
              @click="openCreateForm"
            >
              添加 Agent
            </button>
          </div>
        </div>

        <!-- 加载中 -->
        <LxSkeleton v-if="loading && !peers.length" variant="cards" :rows="3" label="正在加载外部连接…" />

        <!-- 加载失败 -->
        <div v-else-if="errorMsg" class="py-6 text-center text-xs text-lx-danger space-y-2">
          <p>{{ errorMsg }}</p>
          <button
            type="button"
            class="px-3 py-1 text-xs border border-lx-danger-border text-lx-danger hover:bg-lx-danger-soft rounded-lg cursor-pointer transition"
            @click="loadPeers"
          >
            重试
          </button>
        </div>

        <!-- 空状态 -->
        <div
          v-else-if="!peers.length"
          class="py-12 text-center text-xs text-lx-faint border border-dashed rounded-2xl border-lx-border-subtle"
        >
          暂无外部 ACP Agent，点击右上角「添加 Agent」配置本机 CLI 或选择内置预设。
        </div>

        <!-- 卡片列表：统一复用 LxListCard 与 listCardTone -->
        <div v-else class="space-y-3">
          <LxListCard v-for="peer in peers" :key="peer.id">
            <template #header>
              <div class="flex flex-wrap items-center gap-x-2 gap-y-1.5">
                <span
                  class="min-w-0 max-w-full truncate text-sm font-semibold text-lx-primary"
                  :title="peer.name"
                >
                  {{ peer.name }}
                </span>
                <span :class="chipClass(statusTone(peer))">
                  {{ statusLabel(peer) }}
                </span>
              </div>
            </template>

            <p v-if="peer.description" class="mt-1.5 text-xs leading-relaxed text-lx-tertiary line-clamp-2 break-words">
              {{ peer.description }}
            </p>

            <p
              class="mt-1 truncate font-mono text-xs text-lx-muted"
              :title="formatCommandLine(peer)"
            >
              {{ formatCommandLine(peer) }}
            </p>

            <div class="mt-2 flex flex-wrap items-center gap-x-1.5 gap-y-1 text-lx-fs-sm text-lx-faint">
              <span :class="chipClass('muted')" class="font-mono">{{ peer.peerKey }}</span>
              <template v-for="entry in peerMeta(peer)" :key="entry">
                <span aria-hidden="true" class="opacity-40">·</span>
                <span class="whitespace-nowrap">{{ entry }}</span>
              </template>
            </div>

            <p
              v-if="peer.enabled && peer.probeStatus === 'ERROR' && peer.lastError"
              class="mt-2 text-lx-fs-sm text-lx-danger break-words"
            >
              握手失败：{{ peer.lastError }}
            </p>

            <template #actions>
              <button
                type="button"
                :disabled="busyId === peer.id"
                :class="actionClass('primary')"
                @click="handleProbe(peer)"
              >
                测试握手
              </button>
              <button
                type="button"
                :disabled="busyId === peer.id"
                :class="actionClass('muted')"
                @click="startEdit(peer)"
              >
                编辑
              </button>
              <button
                type="button"
                :disabled="busyId === peer.id"
                :class="actionClass(peer.enabled ? 'warn' : 'ok')"
                @click="handleToggle(peer)"
              >
                {{ peer.enabled ? '停用' : '启用' }}
              </button>
              <button
                type="button"
                :disabled="busyId === peer.id"
                :class="actionClass('danger')"
                @click="handleDelete(peer)"
              >
                删除
              </button>
            </template>
          </LxListCard>
        </div>
      </div>

      <!-- 新增 / 编辑表单视图（与 McpTab 表单结构一致） -->
      <div v-else class="space-y-4">
        <div class="flex items-center justify-between">
          <h4 class="text-base font-bold tracking-tight text-lx-primary">
            {{ editingId != null ? '编辑外部 ACP Agent' : '添加外部 ACP Agent' }}
          </h4>
          <button
            type="button"
            class="px-3 py-1.5 rounded-xl border border-lx-border-strong text-xs font-medium text-lx-secondary hover:bg-lx-surface-hover cursor-pointer transition"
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
    <div v-else class="space-y-4">
      <div class="flex items-start justify-between gap-3">
        <div class="min-w-0">
          <h4 class="text-sm font-semibold text-lx-primary">让外部客户端调用本机 LingXi</h4>
          <p class="mt-0.5 text-lx-fs-sm leading-relaxed text-lx-muted">
            复制下方接入说明发给第三方 Agent，可通过标准 ACP（lx acp）或本机 HTTP 控制面驱动 LingXi。
          </p>
        </div>
        <button
          type="button"
          class="px-3 py-1.5 rounded-xl bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer transition shrink-0"
          @click="copyInboundPrompt"
        >
          {{ copied ? '已复制' : '复制提示词' }}
        </button>
      </div>
      <pre class="text-xs leading-relaxed font-mono text-lx-primary whitespace-pre-wrap break-all p-4 rounded-2xl border border-lx-border bg-lx-surface dark:bg-lx-canvas dark:border-lx-border-subtle">{{ inboundPrompt }}</pre>
    </div>
  </div>
</template>
