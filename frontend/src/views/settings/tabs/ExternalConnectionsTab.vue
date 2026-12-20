<script setup lang="ts">
import {computed, onMounted, ref} from 'vue';
import {AcpPeerAPI, type AcpPeerPayload, type AcpPeerView} from '../../../services/acpPeers';
import {resolveBackendOrigin} from '../../../utils/apiConfig';
import LxInput from '../../../components/common/LxInput.vue';

type SubTab = 'outbound' | 'inbound';

const activeSubTab = ref<SubTab>('outbound');
const peers = ref<AcpPeerView[]>([]);
const loading = ref(false);
const errorMsg = ref('');
const busyId = ref<number | null>(null);
const showAddForm = ref(false);
const submitting = ref(false);
const formError = ref('');
const copiedKey = ref<string | null>(null);

const form = ref<AcpPeerPayload>({
  peerKey: '',
  name: '',
  baseUrl: '',
  description: '',
  authToken: '',
  enabled: true,
});

/** 后端真实 origin：统一走 apiConfig 解析，取不到时回落本机默认端口 8088。 */
const localOrigin = computed(() => resolveBackendOrigin() || 'http://127.0.0.1:8088');

const registerEndpoint = computed(() => `${localOrigin.value}/acp/peers/register`);
const sessionsEndpoint = computed(() => `${localOrigin.value}/sessions`);

/** 给第三方 Agent 复制的自登记提示词（让 LingXi 可以委派它）。 */
const outboundPrompt = computed(() => `请将你自身登记为 LingXi 的外部 ACP Agent，以便 LingXi 可以在会话中向你委派任务：

1. 本机自登记端点（幂等 upsert；全部接口走同一套 Bearer 鉴权，回环地址也不豁免）：
   POST ${registerEndpoint.value}
   Content-Type: application/json
   Authorization: Bearer <本机接入凭证>
   Body:
   {
     "peerKey": "<你的唯一英文标识，例如 claude-code>",
     "name": "<展示名称>",
     "baseUrl": "<你对外暴露的 ACP 服务基址>",
     "description": "<擅长领域与能力说明>"
   }

2. 你需要实现的最小 ACP 服务端契约（位于你的 baseUrl 下，响应统一包在 { "code": 0, "data": ... } 里）：
   - GET  /sessions?page=1&pageSize=1 返回 2xx 用于健康探活
   - POST /sessions             创建会话，返回 { "code": 0, "data": { "sessionId": "..." } }
   - GET  /sessions/{id}/events 推送 text/event-stream：event 为 envelope 的帧，data 为事件信封（agent_message_chunk / permission_request / turn_completed）
   - POST /sessions/{id}/prompt 接收 { "commandId", "prompt": [{"type":"text","text":"..."}] } 触发轮次
   - POST /sessions/{id}/interactions/{interactionId} 接收权限审批决策
   - POST /sessions/{id}/cancel 中断当前轮次`);

/** 给第三方 Agent/CLI 复制的入站接入提示词（让外部驱动 LingXi）。 */
const inboundPrompt = computed(() => `你可以通过本机 ACP 协议直接调用 LingXi 协助完成任务：

1. LingXi 本机 ACP 会话端点（所有请求需带 Authorization: Bearer <本机接入凭证>）：
   - 创建会话：POST ${sessionsEndpoint.value}
     Body: { "cwd": "<工作目录绝对路径>", "name": "<会话名>" }
   - 订阅流式事件：GET ${sessionsEndpoint.value}/{sessionId}/events （SSE: agent_message_chunk / tool_call / permission_request / turn_completed）
   - 发送任务轮次：POST ${sessionsEndpoint.value}/{sessionId}/prompt
     Body: { "commandId": "<唯一幂等键>", "prompt": [{"type": "text", "text": "<任务内容>"}] }
   - 响应审批交互：POST ${sessionsEndpoint.value}/{sessionId}/interactions/{interactionId}
     Body: { "commandId": "<唯一幂等键>", "action": "approve" | "reject", "text": "" }
   - 中断当前轮次：POST ${sessionsEndpoint.value}/{sessionId}/cancel

2. 若本机已安装 LingXi CLI，也可直接通过命令行调用（CLI 与接口同一套 Bearer 鉴权，凭证用 --token 或 LINGXI_TOKEN 传入）：
   lx run --cwd "<目录>" --url ${localOrigin.value} --token <本机接入凭证> "<任务>"
   lx acp --url ${localOrigin.value} --token <本机接入凭证>`);

const loadPeers = async () => {
  loading.value = true;
  errorMsg.value = '';
  try {
    const res = await AcpPeerAPI.list();
    peers.value = Array.isArray(res?.data) ? res.data : [];
  } catch (e: any) {
    errorMsg.value = e?.message || '加载外部连接列表失败';
  } finally {
    loading.value = false;
  }
};

const handleCreate = async () => {
  formError.value = '';
  if (!form.value.name?.trim() || !form.value.baseUrl?.trim()) {
    formError.value = '名称与服务地址不能为空';
    return;
  }
  submitting.value = true;
  try {
    await AcpPeerAPI.create({
      peerKey: form.value.peerKey?.trim() || undefined,
      name: form.value.name.trim(),
      baseUrl: form.value.baseUrl.trim(),
      description: form.value.description?.trim() || '',
      authToken: form.value.authToken?.trim() || undefined,
      enabled: true,
    });
    form.value = {peerKey: '', name: '', baseUrl: '', description: '', authToken: '', enabled: true};
    showAddForm.value = false;
    await loadPeers();
  } catch (e: any) {
    formError.value = e?.message || '添加失败';
  } finally {
    submitting.value = false;
  }
};

const handleToggle = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.toggleEnabled(peer.id, !peer.enabled);
    const updated = res?.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
    }
  } finally {
    busyId.value = null;
  }
};

const handleProbe = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    const res = await AcpPeerAPI.probe(peer.id);
    const updated = res?.data;
    if (updated) {
      peers.value = peers.value.map(item => (item.id === peer.id ? updated : item));
    }
  } finally {
    busyId.value = null;
  }
};

const handleDelete = async (peer: AcpPeerView) => {
  busyId.value = peer.id;
  try {
    await AcpPeerAPI.delete(peer.id);
    peers.value = peers.value.filter(item => item.id !== peer.id);
  } finally {
    busyId.value = null;
  }
};

const copyText = async (key: string, text: string) => {
  try {
    await navigator.clipboard.writeText(text);
    copiedKey.value = key;
    setTimeout(() => {
      if (copiedKey.value === key) copiedKey.value = null;
    }, 1800);
  } catch {
    // 忽略无剪贴板权限的环境
  }
};

const statusDotClass = (status: AcpPeerView['status']) => {
  if (status === 'ONLINE') return 'bg-emerald-500';
  if (status === 'DEGRADED') return 'bg-amber-500';
  return 'bg-lx-muted/50';
};

const statusLabel = (status: AcpPeerView['status']) => {
  if (status === 'ONLINE') return '在线';
  if (status === 'DEGRADED') return '波动重试中';
  if (status === 'OFFLINE') return '离线';
  return '待探测';
};

onMounted(() => {
  void loadPeers();
});
</script>

<template>
  <div class="space-y-4">
    <!-- 三级 Tab：出站（委派外部 Agent） / 入站（被外部调用） -->
    <div class="flex items-center gap-2 border-b border-lx-border-subtle pb-2">
      <button
        type="button"
        class="px-3 py-1.5 rounded-lg text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'outbound'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-accent-soft/60'"
        @click="activeSubTab = 'outbound'"
      >
        委派外部 Agent
      </button>
      <button
        type="button"
        class="px-3 py-1.5 rounded-lg text-xs font-medium cursor-pointer transition-colors"
        :class="activeSubTab === 'inbound'
          ? 'bg-lx-accent-soft text-lx-primary'
          : 'text-lx-muted hover:text-lx-primary hover:bg-lx-accent-soft/60'"
        @click="activeSubTab = 'inbound'"
      >
        被外部调用（ACP 契约）
      </button>
    </div>

    <!-- 三级 Tab 1：委派外部 Agent（登记册管理 + 自登记提示词） -->
    <div v-if="activeSubTab === 'outbound'" class="space-y-4">
      <div class="flex items-center justify-between">
        <div>
          <h5 class="text-sm font-semibold text-lx-primary">已登记外部 Agent</h5>
          <p class="text-xs text-lx-muted mt-0.5">
            外部 Agent 登记并探测在线后，主会话可通过 call_sub_agent（传 peerKey）委派任务并复用 SSE 心跳。
          </p>
        </div>
        <div class="flex items-center gap-2">
          <button
            type="button"
            class="px-2.5 py-1.5 rounded-lg border border-lx-border-subtle text-xs text-lx-primary hover:bg-lx-primary/5 cursor-pointer"
            @click="loadPeers"
          >
            刷新
          </button>
          <button
            type="button"
            class="px-3 py-1.5 rounded-lg bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer"
            @click="showAddForm = !showAddForm"
          >
            {{ showAddForm ? '取消添加' : '手动添加' }}
          </button>
        </div>
      </div>

      <!-- 手动添加表单 -->
      <div v-if="showAddForm" class="p-3 rounded-xl border border-lx-border-subtle bg-lx-surface-subtle/40 space-y-2.5">
        <div class="grid grid-cols-2 gap-2.5">
          <LxInput v-model="form.name" placeholder="名称（如 Claude Code）" size="sm" />
          <LxInput v-model="form.peerKey" placeholder="标识 peerKey（可选，默认按名称生成）" size="sm" />
        </div>
        <LxInput v-model="form.baseUrl" placeholder="远端 ACP 服务地址（含协议与端口）" size="sm" />
        <div class="grid grid-cols-2 gap-2.5">
          <LxInput v-model="form.description" placeholder="能力描述（可选）" size="sm" />
          <LxInput v-model="form.authToken" placeholder="Bearer Token（可选）" size="sm" />
        </div>
        <p v-if="formError" class="text-xs text-lx-danger">{{ formError }}</p>
        <div class="flex justify-end">
          <button
            type="button"
            :disabled="submitting"
            class="px-3 py-1.5 rounded-lg bg-lx-accent text-lx-on-accent text-xs font-medium cursor-pointer disabled:opacity-50"
            @click="handleCreate"
          >
            {{ submitting ? '保存中…' : '保存并探测' }}
          </button>
        </div>
      </div>

      <!-- 列表 -->
      <p v-if="errorMsg" class="text-xs text-lx-danger">{{ errorMsg }}</p>
      <div v-else-if="loading && !peers.length" class="py-4 text-center text-xs text-lx-muted">正在加载外部连接…</div>
      <div v-else-if="!peers.length" class="py-6 text-center text-xs text-lx-muted border border-dashed border-lx-border-subtle rounded-xl">
        暂无已登记外部 Agent，可点击右上角「手动添加」或复制下方提示词让第三方 Agent 自动登记。
      </div>
      <div v-else class="space-y-2">
        <div
          v-for="peer in peers"
          :key="peer.id"
          class="flex items-center justify-between gap-3 p-3 rounded-xl border border-lx-border-subtle bg-lx-surface"
        >
          <div class="min-w-0 flex-1 space-y-0.5">
            <div class="flex items-center gap-2">
              <span class="w-2 h-2 rounded-full shrink-0" :class="statusDotClass(peer.status)" />
              <span class="text-sm font-medium text-lx-primary truncate">{{ peer.name }}</span>
              <span class="text-[11px] px-1.5 py-0.5 rounded bg-lx-primary/8 text-lx-muted font-mono">{{ peer.peerKey }}</span>
              <span class="text-[11px] text-lx-muted">{{ statusLabel(peer.status) }}</span>
            </div>
            <p class="text-xs text-lx-muted truncate font-mono">{{ peer.baseUrl }}</p>
            <p v-if="peer.description" class="text-xs text-lx-muted truncate">{{ peer.description }}</p>
            <p v-if="peer.lastError && peer.status !== 'ONLINE'" class="text-[11px] text-lx-danger truncate">
              最近失败：{{ peer.lastError }}
            </p>
          </div>
          <div class="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              :disabled="busyId === peer.id"
              class="px-2 py-1 rounded-md text-xs bg-lx-primary/8 text-lx-primary hover:bg-lx-primary/14 cursor-pointer disabled:opacity-50"
              @click="handleProbe(peer)"
            >
              探活
            </button>
            <button
              type="button"
              :disabled="busyId === peer.id"
              class="px-2 py-1 rounded-md text-xs bg-lx-primary/8 text-lx-primary hover:bg-lx-primary/14 cursor-pointer disabled:opacity-50"
              @click="handleToggle(peer)"
            >
              {{ peer.enabled ? '停用' : '启用' }}
            </button>
            <button
              type="button"
              :disabled="busyId === peer.id"
              class="px-2 py-1 rounded-md text-xs text-lx-danger hover:bg-lx-danger/10 cursor-pointer disabled:opacity-50"
              @click="handleDelete(peer)"
            >
              删除
            </button>
          </div>
        </div>
      </div>

      <!-- 复制提示词给第三方 Agent 自登记 -->
      <div class="p-3 rounded-xl border border-lx-border-subtle bg-lx-surface-subtle/40 space-y-2">
        <div class="flex items-center justify-between">
          <div>
            <h6 class="text-xs font-semibold text-lx-primary">复制给第三方 Agent 的自登记提示词</h6>
            <p class="text-[11px] text-lx-muted">包含本机登记端点与外部 Agent 需满足的最小 ACP 协议契约。</p>
          </div>
          <button
            type="button"
            class="px-2.5 py-1 rounded-lg bg-lx-primary/10 hover:bg-lx-primary/16 text-xs text-lx-primary font-medium cursor-pointer"
            @click="copyText('outbound', outboundPrompt)"
          >
            {{ copiedKey === 'outbound' ? '已复制' : '复制提示词' }}
          </button>
        </div>
        <pre class="text-[11px] leading-relaxed font-mono text-lx-muted whitespace-pre-wrap break-all max-h-44 overflow-y-auto p-2.5 rounded-lg bg-lx-surface border border-lx-border-subtle">{{ outboundPrompt }}</pre>
      </div>
    </div>

    <!-- 三级 Tab 2：被外部调用（复制本机 ACP 接入提示词） -->
    <div v-else class="space-y-3">
      <div class="flex items-center justify-between">
        <div>
          <h5 class="text-sm font-semibold text-lx-primary">让第三方 Agent 调用本机 LingXi</h5>
          <p class="text-xs text-lx-muted mt-0.5">
            复制下方提示词发给第三方 Agent，即可通过标准 ACP HTTP + SSE 端点或 lx CLI 驱动 LingXi。
          </p>
        </div>
        <button
          type="button"
          class="px-3 py-1.5 rounded-lg bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent text-xs font-medium cursor-pointer"
          @click="copyText('inbound', inboundPrompt)"
        >
          {{ copiedKey === 'inbound' ? '已复制' : '复制提示词' }}
        </button>
      </div>
      <pre class="text-xs leading-relaxed font-mono text-lx-primary whitespace-pre-wrap break-all p-3 rounded-xl bg-lx-surface border border-lx-border-subtle">{{ inboundPrompt }}</pre>
    </div>
  </div>
</template>
