<script setup lang="ts">
import {computed} from 'vue';
import ActionMenu from '../../../components/common/ActionMenu.vue';
import type {ActionMenuItem} from '../../../components/common/actionMenu';
import {isMcpAuthorizationRequired} from '../../../utils/mcpStatus';
import type {McpConnectionStateVO, McpVO} from '../../../types/chat';
import {useI18n} from '../../../i18n';

/**
 * 单个 MCP 服务列表行。
 *
 * 展示契约：
 * - 克制的单色暗/浅灰阶体系：仅用 6px 状态圆点表达实时运行态，不铺满彩色胶囊与多色底栏。
 * - 高频启停动作前置为平滑过渡开关；测试连接、重新连接、编辑、删除收纳进垂直三点 ActionMenu。
 * - OAuth「需要授权」时在开关左侧显式展示单色「去授权」按钮，确保授权入口一步可达。
 */
const props = withDefaults(
  defineProps<{
    item: McpVO;
    /** 共享连接表的实时状态；停用服务不会有状态行 */
    state?: McpConnectionStateVO | null;
    /** 状态表请求在途：此时 state 为空只代表「还不知道」，不代表未连接 */
    statesLoading?: boolean;
    /** 本行「测试连接」按钮的独立状态 */
    rowConnection?: { loading?: boolean; success?: boolean; error?: string | null } | null;
    /** 「重新连接」进行中 */
    reconnecting?: boolean;
    /** 「去授权」进行中：等待浏览器回调期间保持 busy */
    authorizing?: boolean;
  }>(),
  {state: null, statesLoading: false, rowConnection: null, reconnecting: false, authorizing: false}
);

const emit = defineEmits<{
  reconnect: [McpVO];
  authorize: [McpVO];
  toggle: [McpVO];
  edit: [McpVO];
  remove: [McpVO];
  test: [McpVO];
}>();

const {t} = useI18n();

const isEnabled = computed(() => props.item.status !== 0);

/** 状态机：停用优先（配置态），否则按连接表（运行态）；状态表未回时是「不知道自己是谁」。 */
const statusKind = computed<'DISABLED' | 'PENDING' | 'CONNECTED' | 'FAILED' | 'AUTHORIZATION_REQUIRED' | 'DISCONNECTED'>(() => {
  if (props.item.status === 0) return 'DISABLED';
  if (props.state?.state === 'CONNECTED') return 'CONNECTED';
  if (props.state?.state === 'FAILED') return 'FAILED';
  if (isMcpAuthorizationRequired(props.state?.state)) return 'AUTHORIZATION_REQUIRED';
  if (!props.state && props.statesLoading) return 'PENDING';
  return 'DISCONNECTED';
});

const statusDotClass = computed(() => {
  switch (statusKind.value) {
    case 'CONNECTED': return 'bg-lx-success';
    case 'FAILED': return 'bg-lx-danger';
    case 'AUTHORIZATION_REQUIRED': return 'bg-lx-warning';
    default: return 'bg-lx-faint';
  }
});

const statusLabel = computed(() => {
  switch (statusKind.value) {
    case 'CONNECTED': return t('settings.mcp.stateConnected', {count: props.state?.toolCount ?? 0});
    case 'FAILED': return t('settings.mcp.stateFailed');
    case 'AUTHORIZATION_REQUIRED': return t('settings.mcp.stateAuthorizationRequired');
    case 'DISABLED': return t('settings.mcp.disabled');
    case 'PENDING': return t('settings.mcp.stateChecking');
    default: return t('settings.mcp.stateDisconnected');
  }
});

/** http 系显示端点，stdio 显示启动命令。 */
const connectionLabel = computed(() => (
  props.item.transport === 'stdio' ? (props.item.command || []).join(' ') : props.item.url || ''
));

const countHeaders = () => Object.keys(props.item.headers || {}).length;
const countEnvVars = () => Object.keys(props.item.env || {}).length;

/** 元信息顺序固定：请求头 → 环境变量 → 执行超时 → 输出上限，只列非空项。 */
const meta = computed(() => {
  const list: string[] = [];
  const headers = countHeaders();
  const env = countEnvVars();
  if (headers > 0) list.push(t('settings.mcp.headersCount', {count: headers}));
  if (env > 0) list.push(t('settings.mcp.envCount', {count: env}));
  if (props.item.executionTimeout) {
    list.push(t('settings.mcp.timeoutSeconds', {seconds: Math.round(props.item.executionTimeout / 1000)}));
  }
  if (props.item.maxOutput) list.push(t('settings.mcp.maxOutputValue', {value: props.item.maxOutput}));
  return list;
});

const failureReason = computed(() => (
  statusKind.value === 'FAILED' ? props.state?.error ?? '' : ''
));

const menuItems = computed<ActionMenuItem[]>(() => [
  {
    key: 'test',
    label: props.rowConnection?.loading
      ? t('settings.mcp.connecting')
      : props.rowConnection?.success
        ? t('settings.mcp.connected')
        : t('settings.mcp.testConnection'),
    disabled: Boolean(props.rowConnection?.loading),
    onSelect: () => emit('test', props.item),
  },
  {
    key: 'reconnect',
    label: props.reconnecting ? t('settings.mcp.reconnecting') : t('settings.mcp.reconnect'),
    disabled: !isEnabled.value || props.reconnecting,
    onSelect: () => emit('reconnect', props.item),
  },
  {
    key: 'edit',
    label: t('common.edit'),
    onSelect: () => emit('edit', props.item),
  },
  {
    key: 'remove',
    label: t('common.remove'),
    separatorBefore: true,
    onSelect: () => emit('remove', props.item),
  },
]);
</script>

<template>
  <div
    data-testid="mcp-service-card"
    class="mcp-row flex items-start justify-between gap-4 px-4 py-3.5 transition-colors hover:bg-lx-surface-hover/70"
    :class="{ 'is-disabled': !isEnabled }"
  >
    <div class="min-w-0 flex-1">
      <div class="flex flex-wrap items-center gap-x-2.5 gap-y-1">
        <span
          class="min-w-0 max-w-full truncate text-sm font-medium tracking-tight transition-colors"
          :class="isEnabled ? 'text-lx-primary' : 'text-lx-muted'"
          :title="item.name"
        >
          {{ item.name }}
        </span>
        <span
          data-testid="mcp-connection-state"
          class="inline-flex shrink-0 items-center gap-1.5 text-xs tabular-nums text-lx-muted"
        >
          <span
            v-if="statusKind === 'PENDING' || rowConnection?.loading || reconnecting"
            class="h-1.5 w-1.5 animate-spin rounded-full border border-current border-t-transparent"
            :aria-label="t('settings.mcp.stateChecking')"
          ></span>
          <span
            v-else
            class="h-1.5 w-1.5 shrink-0 rounded-full transition-colors duration-200"
            :class="statusDotClass"
            aria-hidden="true"
          ></span>
          <span>{{ statusLabel }}</span>
        </span>
      </div>

      <!-- 服务描述：随提示词下发给模型，供模型判断相关性 -->
      <p
        v-if="item.description"
        class="mt-1.5 text-xs leading-relaxed text-lx-muted line-clamp-2 break-words"
      >
        {{ item.description }}
      </p>

      <!-- 端点 / 启动命令 -->
      <p
        v-if="connectionLabel"
        class="mt-1.5 truncate font-mono text-xs text-lx-tertiary"
        :title="connectionLabel"
      >
        {{ connectionLabel }}
      </p>

      <!-- 元信息行：单色传输标签 + 灰阶只读参数 -->
      <div class="mt-2 flex flex-wrap items-center gap-x-2 gap-y-1 text-xs tabular-nums text-lx-faint">
        <span class="inline-flex h-5 items-center rounded border border-lx-border-subtle bg-lx-surface-hover/60 px-1.5 font-mono text-[11px] leading-none text-lx-secondary">
          {{ item.transport || 'streamable-http' }}
        </span>
        <template v-if="item.transport === 'stdio'">
          <span aria-hidden="true" class="opacity-40">·</span>
          <span
            class="cursor-help text-lx-muted"
            :title="t('settings.mcp.stdioHintTitle')"
          >
            {{ t('settings.mcp.stdioLocalProcess') }}
          </span>
        </template>
        <template v-for="entry in meta" :key="entry">
          <span aria-hidden="true" class="opacity-40">·</span>
          <span class="whitespace-nowrap">{{ entry }}</span>
        </template>
      </div>

      <!-- 行内连接测试结果反馈 -->
      <p
        v-if="rowConnection?.success && !rowConnection?.loading"
        class="mt-2 font-mono text-xs text-lx-secondary"
      >
        {{ t('settings.mcp.connected') }}
      </p>

      <!-- 错误区 -->
      <p
        v-if="failureReason"
        class="mt-2 rounded-md border border-lx-danger-border/40 bg-lx-danger-soft/60 px-2.5 py-1.5 text-xs leading-relaxed text-lx-danger break-all"
      >{{ t('settings.mcp.stateFailedReason', {reason: failureReason}) }}</p>
      <p
        v-if="rowConnection?.error"
        role="alert"
        class="mt-2 rounded-md border border-lx-danger-border/40 bg-lx-danger-soft/60 px-2.5 py-1.5 text-xs leading-relaxed text-lx-danger break-all"
      >{{ rowConnection.error }}</p>
    </div>

    <!-- 右侧操作区：按需授权按钮 + 单色平滑开关 + 垂直三点菜单 -->
    <div class="flex shrink-0 items-center gap-2.5 pt-0.5">
      <button
        v-if="item.status !== 0 && statusKind === 'AUTHORIZATION_REQUIRED'"
        type="button"
        data-testid="mcp-authorize"
        :disabled="authorizing"
        :aria-busy="authorizing || false"
        @click="emit('authorize', item)"
        class="inline-flex h-7 shrink-0 cursor-pointer items-center gap-1.5 rounded-md border border-lx-border bg-lx-surface-hover px-2.5 text-xs font-medium text-lx-primary transition-colors hover:border-lx-border-strong disabled:cursor-wait disabled:opacity-60"
      >
        <span
          v-if="authorizing"
          class="h-3 w-3 animate-spin rounded-full border-2 border-current border-t-transparent"
          aria-hidden="true"
        ></span>
        {{ authorizing ? t('settings.mcp.authorizing') : t('settings.mcp.authorize') }}
      </button>

      <button
        type="button"
        role="switch"
        data-testid="mcp-toggle-switch"
        :aria-checked="isEnabled"
        :aria-label="`${isEnabled ? t('settings.mcp.disable') : t('settings.mcp.enable')} ${item.name}`"
        class="mcp-switch"
        @click="emit('toggle', item)"
      >
        <span class="mcp-switch__thumb" aria-hidden="true" />
      </button>

      <ActionMenu
        :items="menuItems"
        :label="t('settings.mcp.moreActions')"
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
</template>

<style scoped>
.mcp-switch {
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

.mcp-switch:hover {
  border-color: var(--lx-border-strong);
}

.mcp-switch[aria-checked='true'] {
  background-color: var(--lx-accent);
  border-color: var(--lx-accent);
}

.mcp-switch__thumb {
  width: 14px;
  height: 14px;
  border-radius: 999px;
  background-color: var(--lx-text-muted);
  transform: translateX(0);
  transition: transform 0.22s cubic-bezier(0.22, 1, 0.36, 1),
              background-color 0.22s cubic-bezier(0.22, 1, 0.36, 1);
  will-change: transform;
}

.mcp-switch:active .mcp-switch__thumb {
  transform: translateX(0) scale(0.92);
}

.mcp-switch[aria-checked='true'] .mcp-switch__thumb {
  transform: translateX(14px);
  background-color: var(--lx-text-on-accent);
}

.mcp-switch[aria-checked='true']:active .mcp-switch__thumb {
  transform: translateX(14px) scale(0.92);
}
</style>
