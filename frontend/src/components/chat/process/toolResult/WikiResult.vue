<script setup lang="ts">
/**
 * 记忆 wiki 结果渲染器。
 *
 * <p>这一族五个工具的回执**形状各不相同**（实测见 `.lingxi/design/tool-result-inventory.md`），
 * 所以按工具名做<b>显式子判别</b>，绝不靠"看一眼形状像什么"糊过去：</p>
 *
 * <ul>
 *   <li>{@code write_wiki} / {@code edit_wiki} → 同一份写入回执（增删行、token 水位、提醒）；</li>
 *   <li>{@code write_user_memory} → 用户级记忆的写入结果（没有 wikiName）；</li>
 *   <li>{@code load_memory} → 目录 JSON（`total` + 名称数组）<b>或</b>正文纯文本，后者退文本兜底；</li>
 *   <li>{@code search_wiki} → 命中列表（名称 + 摘要片段）。</li>
 * </ul>
 */
import {computed} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {resolveWikiShape} from '../../../../utils/toolResultShapes';
import {AgentToolName} from '../../../../utils/toolNames';
import {
  fieldArray,
  fieldBool,
  fieldInt,
  fieldText,
  fieldTextList,
} from '../../../../utils/toolResultFields';
import {t} from '../../../../i18n';
import MarkdownRenderer from '../../MarkdownRenderer.vue';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/** 分支判别交给判别层，组件只负责画（判别错了不报错，必须单独可测）。 */
const shape = computed(() => resolveWikiShape(props.payload.json, props.tool.toolName));

/** 可翻译的写入模式；其余（`edit_wiki` 的编辑类型）原样显示，不硬套一次错译。 */
const WIKI_MODES = new Set(['CREATE', 'OVERRIDE', 'APPEND']);

function modeLabel(mode: string | null): string {
  if (!mode) return t('chat.message.wikiMode.DEFAULT');
  return WIKI_MODES.has(mode) ? t(`chat.message.wikiMode.${mode}`) : mode;
}

/** 写入回执：`wikiName` 是这个形状的判别键。 */
const writeReceipt = computed(() => {
  if (shape.value !== 'write') return null;
  const json = props.payload.json;
  const wikiName = fieldText(json, 'wikiName');
  if (!wikiName) return null;
  return {
    wikiName,
    mode: modeLabel(fieldText(json, 'mode')),
    plusLines: fieldInt(json, 'plusLines'),
    minusLines: fieldInt(json, 'minusLines'),
    estimatedTokens: fieldInt(json, 'estimatedTokens'),
    maxTokens: fieldInt(json, 'maxTokens'),
    totalWikis: fieldInt(json, 'totalWikis'),
    warnings: fieldTextList(json, 'warnings'),
  };
});

/** 用户级记忆写入：没有 wikiName，靠单篇上限识别。 */
const userMemoryReceipt = computed(() => {
  if (shape.value !== 'user-memory') return null;
  const json = props.payload.json;
  const maxTokens = fieldInt(json, 'maxTokens');
  if (maxTokens == null) return null;
  return {
    mode: modeLabel(fieldText(json, 'mode')),
    lines: fieldInt(json, 'lines'),
    estimatedTokens: fieldInt(json, 'estimatedTokens'),
    maxTokens,
    autoCompacted: fieldBool(json, 'autoCompacted') === true,
    warnings: fieldTextList(json, 'warnings'),
  };
});

/** 目录：`total` 存在才算目录分支（正文分支没有该字段）。 */
const catalog = computed(() => {
  if (shape.value !== 'catalog') return null;
  const total = fieldInt(props.payload.json, 'total');
  if (total == null) return null;
  return {
    total,
    returned: fieldInt(props.payload.json, 'returned') ?? total,
    names: fieldTextList(props.payload.json, 'wikis'),
    mergeReminder: fieldText(props.payload.json, 'mergeReminder'),
  };
});

/** 搜索命中：`wikis[]` 是 `{wikiName, snippet}`。 */
const searchHits = computed(() => {
  if (shape.value !== 'search') return null;
  const entries = fieldArray(props.payload.json, 'wikis')
    .map(item => (item && typeof item === 'object' ? (item as Record<string, unknown>) : null))
    .map(item => ({name: fieldText(item, 'wikiName'), snippet: fieldText(item, 'snippet')}))
    .filter((entry): entry is {name: string; snippet: string | null} => !!entry.name);
  if (!entries.length) return null;
  return {
    keyword: fieldText(props.payload.json, 'keyword') ?? '',
    total: fieldInt(props.payload.json, 'total') ?? entries.length,
    entries,
  };
});

/** token 水位：超上限才强调，正常就是中性小字。 */
function tokenLine(used: number | null, max: number | null): string | null {
  return used == null || max == null ? null : t('chat.message.wikiTokenUsage', {used, max});
}

function overLimit(used: number | null, max: number | null): boolean {
  return used != null && max != null && used > max;
}

/** 带行号分段的行文法：后端给**每一行**都加 `N: ` 前缀（`MemoryWikiLoader.formatDetail`）。 */
const NUMBERED_LINE = /^\d+: /;

/** 分段被裁掉尾巴时的续读提示，独占一行、方括号包裹（同样来自 `formatDetail`）。 */
const EXCERPT_NOTE = /^\[[^\]]*\]$/;

/**
 * 可直接按 markdown 渲染的正文。
 *
 * <p>只有「完整原文」这一支能这么做：后端此时原样返回 `.md` 文件内容。
 * 另一支（传了行区间，或正文超过 4500 字符）逐行加 `N: ` 前缀后，标题/列表/代码围栏全被行号打断，
 * 硬套 markdown 只会渲染出一堆普通段落，所以它继续走等宽 `pre`。</p>
 *
 * <p>判据必须看**所有非空行**：只判首行的话，正文第一行恰好是 `2024: 年度总结` 就会误判。
 * 同时要放行续读提示行 —— 它是唯一不带行号前缀的一行，漏了它，被裁剪的分段会被当成原文渲染。</p>
 */
const markdownBody = computed(() => {
  if (props.tool.toolName !== AgentToolName.LoadMemory) return null;
  // 目录分支是 JSON；正文分支解析不出对象。
  if (props.payload.json) return null;
  const lines = props.payload.text.split('\n').filter(line => line.trim() !== '');
  if (!lines.length) return null;
  const numbered = lines.every(line => NUMBERED_LINE.test(line) || EXCERPT_NOTE.test(line));
  return numbered ? null : props.payload.text;
});
</script>

<template>
  <!-- 完整原文按 markdown 渲染：字号档覆盖到工具区的 12px 基准（markdown.css 的标题字号全是
       calc(var(--lx-font-size-xl) × 比例)，局部重设变量即整篇等比缩放，不动公共样式）。
       注意不能挂在 font-mono 容器里，否则正文会被等宽字体传染。 -->
  <div
    v-if="markdownBody"
    data-testid="wiki-markdown"
    class="wiki-markdown"
    :style="{'--lx-font-size-xl': 'var(--lx-font-size-md)'}"
  >
    <MarkdownRenderer :content="markdownBody" :is-dark="props.isDark" />
  </div>
  <div v-else class="font-mono text-lx-fs-md leading-relaxed select-text">
    <!-- 写入回执（write_wiki / edit_wiki） -->
    <template v-if="writeReceipt">
      <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'" class="break-all">{{ writeReceipt.wikiName }}</span>
        <span class="rounded px-1.5 py-0.5 text-xs text-lx-muted bg-lx-surface-sunken">{{ writeReceipt.mode }}</span>
        <span v-if="writeReceipt.plusLines" class="text-xs text-lx-success">+{{ writeReceipt.plusLines }}</span>
        <span v-if="writeReceipt.minusLines" class="text-xs text-lx-danger">-{{ writeReceipt.minusLines }}</span>
        <span v-if="writeReceipt.totalWikis != null" class="text-xs text-lx-muted">{{ writeReceipt.totalWikis }} wiki</span>
      </div>
      <div
        v-if="tokenLine(writeReceipt.estimatedTokens, writeReceipt.maxTokens)"
        class="mt-1 text-xs"
        :class="overLimit(writeReceipt.estimatedTokens, writeReceipt.maxTokens) ? 'text-lx-warning' : 'text-lx-muted'"
      >
        {{ tokenLine(writeReceipt.estimatedTokens, writeReceipt.maxTokens) }}
      </div>
      <ul v-if="writeReceipt.warnings.length" class="mt-1.5 space-y-0.5">
        <li v-for="(warning, index) in writeReceipt.warnings" :key="index" class="text-xs text-lx-warning break-all">{{ warning }}</li>
      </ul>
    </template>

    <!-- 用户级记忆写入 -->
    <template v-else-if="userMemoryReceipt">
      <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
        <span class="rounded px-1.5 py-0.5 text-xs text-lx-muted bg-lx-surface-sunken">{{ userMemoryReceipt.mode }}</span>
      </div>
      <div
        v-if="tokenLine(userMemoryReceipt.estimatedTokens, userMemoryReceipt.maxTokens)"
        class="mt-1 text-xs"
        :class="overLimit(userMemoryReceipt.estimatedTokens, userMemoryReceipt.maxTokens) ? 'text-lx-warning' : 'text-lx-muted'"
      >
        {{ tokenLine(userMemoryReceipt.estimatedTokens, userMemoryReceipt.maxTokens) }}
      </div>
      <div v-if="userMemoryReceipt.autoCompacted" class="mt-1 text-xs text-lx-muted">{{ t('chat.message.wikiAutoCompacted') }}</div>
      <ul v-if="userMemoryReceipt.warnings.length" class="mt-1.5 space-y-0.5">
        <li v-for="(warning, index) in userMemoryReceipt.warnings" :key="index" class="text-xs text-lx-warning break-all">{{ warning }}</li>
      </ul>
    </template>

    <!-- 搜索命中 -->
    <template v-else-if="searchHits">
      <div class="text-xs text-lx-muted">
        {{ t('chat.message.wikiSearchSummary', {keyword: searchHits.keyword, total: searchHits.total}) }}
      </div>
      <ul class="mt-1.5 max-h-[220px] space-y-1.5 overflow-y-auto scrollbar-thin">
        <li v-for="entry in searchHits.entries" :key="entry.name" class="min-w-0">
          <div :class="['break-all', props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft']">{{ entry.name }}</div>
          <div v-if="entry.snippet" class="text-xs text-lx-muted break-all">{{ entry.snippet }}</div>
        </li>
      </ul>
    </template>

    <!-- 目录 -->
    <template v-else-if="catalog">
      <div class="text-xs text-lx-muted">
        {{ t('chat.message.wikiCatalogSummary', {total: catalog.total, returned: catalog.returned}) }}
      </div>
      <ul class="mt-1.5 max-h-[220px] space-y-0.5 overflow-y-auto scrollbar-thin">
        <li
          v-for="name in catalog.names"
          :key="name"
          class="break-all text-xs"
          :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
        >{{ name }}</li>
      </ul>
      <div v-if="catalog.mergeReminder" class="mt-1.5 text-xs text-lx-warning break-all">{{ catalog.mergeReminder }}</div>
    </template>

    <TextResult v-else v-bind="props" />
  </div>
</template>
