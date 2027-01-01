<script setup lang="ts">
/**
 * `list_mcp_tools` 结果渲染器。
 *
 * <p>回执是固定结构化对象（实测见 `.lingxi/design/tool-result-inventory.md`）：
 * `{mcpName, total, start, end, hasMore, tools[{name, description}], servers?}`。</p>
 *
 * <p>`servers` 只在「没给服务名」或「服务名写错」时出现 —— 第二种情况 `tools` 为空，
 * 这行就是用户唯一的线索，不能省。失败走 `err` 纯文本，解析不出对象时退文本兜底。</p>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {fieldArray, fieldBool, fieldInt, fieldText, fieldTextList} from '../../../../utils/toolResultFields';
import {t} from '../../../../i18n';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/** `total` 是这个形状的判别键：没有它就不是本工具的结构化回执。 */
const view = computed(() => {
  const json = props.payload.json;
  const total = fieldInt(json, 'total');
  if (total == null) return null;
  const tools = fieldArray(json, 'tools')
    .map(item => (item && typeof item === 'object' ? (item as Record<string, unknown>) : null))
    .map(item => ({name: fieldText(item, 'name') ?? '', description: fieldText(item, 'description') ?? ''}))
    .filter(tool => tool.name !== '');
  return {
    mcpName: fieldText(json, 'mcpName') ?? '',
    total,
    shownCount: tools.length,
    hasMore: fieldBool(json, 'hasMore') === true,
    tools,
    servers: fieldTextList(json, 'servers'),
  };
});
</script>

<template>
  <div v-if="view" class="font-mono text-lx-fs-md leading-relaxed select-text">
    <div class="flex flex-wrap items-center gap-x-2 gap-y-1 text-xs">
      <span
        v-if="view.mcpName"
        class="font-medium break-all"
        :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
      >{{ view.mcpName }}</span>
      <span class="rounded px-1.5 py-0.5 text-lx-muted bg-lx-surface-sunken">
        {{ t('chat.message.mcpToolsTotal', {total: view.total}) }}
      </span>
      <span
        v-if="view.shownCount < view.total"
        class="rounded px-1.5 py-0.5 text-lx-muted bg-lx-surface-sunken"
      >{{ t('chat.message.mcpToolsShown', {count: view.shownCount}) }}</span>
      <span v-if="view.hasMore" class="rounded px-1.5 py-0.5 text-lx-muted bg-lx-surface-sunken">
        {{ t('chat.message.mcpToolsHasMore') }}
      </span>
    </div>

    <ul v-if="view.tools.length" class="mt-1.5 max-h-[220px] space-y-1 overflow-y-auto scrollbar-thin">
      <li v-for="tool in view.tools" :key="tool.name" class="min-w-0">
        <div class="break-all" :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'">{{ tool.name }}</div>
        <div v-if="tool.description" class="text-xs text-lx-muted break-all">{{ tool.description }}</div>
      </li>
    </ul>

    <div v-if="view.servers.length" class="mt-1 text-xs text-lx-muted break-all">
      {{ t('chat.message.mcpToolsServers', {servers: view.servers.join(', ')}) }}
    </div>
  </div>
  <TextResult v-else v-bind="props" />
</template>
