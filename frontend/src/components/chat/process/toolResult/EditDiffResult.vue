<script setup lang="ts">
/**
 * 文件编辑结果渲染器：行级 diff。
 *
 * <p>数据分两路，取决于这次调用能不能从入参自证：
 * <ul>
 *   <li>`edit_file` 与 `write_file(CREATE)`：两侧文本都在入参里（新建没有旧侧），本地比较即可，
 *       流式过程中零请求。</li>
 *   <li>`write_file(OVERRIDE / PREPEND / APPEND)`：旧内容从来不在入参里，本地渲染只能画出
 *       「整份文件全绿」—— 改一行、甚至内容原样写回都会铺满整份文件，与卡片头部由后端算出的
 *       `+N −M` 自相矛盾。改为按记录标识现取那一次改动的真实差异（后端登记时就算好了）。</li>
 * </ul>
 * 行号与增删口径全在 `utils/fileMutationDiff` 里做一次，正文与头部统计同源。</p>
 *
 * <p>取数在展开时发生，每个展开周期按记录标识取一次（watch 盯 `executionId/recordId` 字符串键，
 * 标识未到的流式帧不会重复触发）；取不到就只给说明，绝不画假正文。</p>
 *
 * <p><b>正文贴边，不画卡片框</b>：外层「工具详情卡」是唯一的画框者，也是唯一该给四周留白的人——
 * 差异表是例外：行条纹铺到卡片圆角内壁，行号列自带左留白，说明行自己补左右留白，
 * 非差异兑底（原始回执文本）也由这里补 `p-4`。否则就是卡片套盒子，两层圆角互相抢边、
 * 横向滚动也变双层。</p>
 */
import {computed, ref, watch} from 'vue';
import type {ToolResultRenderContext} from './toolResultRenderers';
import {isFileMutationTool} from '../../../../utils/toolMeta';
import {isMutationApplied} from '../../../../utils/toolRowUi';
import {
  buildMutationDiff,
  buildPatchDiff,
  needsPatchFetch,
  type MutationDiff,
} from '../../../../utils/fileMutationDiff';
import {FileEditDiffAPI} from '../../../../services/fileEditDiff';
import {t} from '../../../../i18n';
import TextResult from './TextResult.vue';

const props = defineProps<ToolResultRenderContext>();

/**
 * 这次调用的改动是否真的落盘。
 *
 * <p>正文与行号都是从**入参**推出来的，入参只说明「打算怎么改」，说明不了「改成了没有」：
 * 定位失败、类型缺失、越界拒绝、审批被驳回时一行都没写。此时照参数画 diff 等于告诉用户文件变了，
 * 与同一张卡片头部已清空的 `+N −M` 也自相矛盾 —— 头部按状态清了数字，正文必须按同一判据闭嘴。</p>
 */
const applied = computed(() => isMutationApplied(props.tool.status));

const local = computed(() => (applied.value && isFileMutationTool(props.tool.toolName)
  ? buildMutationDiff({
    toolName: props.tool.toolName,
    query: props.tool.query,
    oldStartLine: props.tool.oldStartLine,
    newStartLine: props.tool.newStartLine,
    editRanges: props.tool.editRanges,
    executionId: props.tool.executionId,
    recordId: props.tool.recordId,
  })
  : null));

/** 现取回来的真实差异：`undefined` 表示还在路上，`null` 表示取不到，`'empty'` 表示记录了但这次写入没有内容变化。 */
type FetchedDiff = MutationDiff | null | 'empty' | undefined;

const fetched = ref<FetchedDiff>(undefined);

const locator = computed(() => local.value?.patchTarget ?? null);

/** 该类型注定要现取，但此刻还没拿到记录标识，此时不适用「取不到」也不该先画正文。 */
const waiting = computed(() => applied.value && !locator.value
  && needsPatchFetch(props.tool.toolName, props.tool.query));

watch(() => locator.value ? `${locator.value.executionId}/${locator.value.recordId}` : '', async () => {
  const target = locator.value;
  if (!target) {
    fetched.value = undefined;
    return;
  }
  fetched.value = undefined;
  try {
    const result = await FileEditDiffAPI.patch(target.executionId, target.recordId);
    // 无 hunk 是「内容没变」（原样写回），不是读不到：两者必须分开。
    fetched.value = result.data ? (buildPatchDiff(result.data.unifiedDiff) ?? 'empty') : null;
  } catch {
    fetched.value = null;
  }
}, {immediate: true});

const diff = computed<MutationDiff | null>(() => {
  const self = local.value;
  if (!self) return null;
  if (!self.patchTarget) return self;
  return fetched.value && fetched.value !== 'empty' ? fetched.value : null;
});

const loading = computed(() => !!locator.value && fetched.value === undefined);

const note = computed(() => {
  if (loading.value) return '';
  if (locator.value && fetched.value === null) return t('chat.message.diffUnavailable');
  if (fetched.value === 'empty') return t('chat.message.diffNoChange');
  if (waiting.value) return '';
  switch (diff.value?.note) {
    case 'oversize':
      return t('chat.message.diffOversize');
    case 'full-rewrite':
      return t('chat.message.diffFullRewrite');
    default:
      return '';
  }
});

/** 行底色：增删各一档，分隔行用浅灰线隔开不连贯行号区间，未变动行不铺底色。 */
const rowClass = (kind: 'context' | 'add' | 'del' | 'separator'): string => {
  if (kind === 'add') return 'bg-lx-diff-add-bg';
  if (kind === 'del') return 'bg-lx-diff-del-bg';
  if (kind === 'separator') return 'border-y border-lx-border bg-lx-canvas-subtle/60 text-lx-faint select-none';
  return '';
};

const marker = (kind: 'context' | 'add' | 'del' | 'separator'): string => (kind === 'add' ? '+' : kind === 'del' ? '-' : '');
</script>

<template>
  <!-- 文件写入行级 diff：贴边铺满卡片（行条纹铺到圆角内壁），行号列自带左留白。
       文字统一走中性前景色，增删只靠淡色底纹区分 —— 整行染红绿会让代码难读，
       也让色弱用户分不出增删。 -->
  <div v-if="diff?.lines.length || note || loading">
    <p
      v-if="note || loading"
      class="px-4 pt-2 text-lx-fs-md text-lx-muted"
    >{{ loading ? t('chat.message.diffFetching') : note }}</p>
    <div
      v-if="diff?.lines.length"
      class="max-h-[19rem] overflow-auto py-1.5 font-lx-code text-lx-fs-md leading-5 select-text scrollbar-thin [tab-size:4]"
      :class="props.isDark ? 'text-lx-secondary' : 'text-lx-primary-soft'"
    >
      <div class="min-w-full w-max">
        <div
          v-for="(line, index) in diff.lines"
          :key="index"
          class="flex items-start pl-4 min-h-5"
          :class="rowClass(line.kind)"
        >
          <span class="w-12 shrink-0 select-none pr-2 text-right opacity-45 tabular-nums">{{ line.lineNumber ?? '' }}</span>
          <span class="w-4 shrink-0 select-none opacity-55">{{ marker(line.kind) }}</span>
          <span class="flex-1 whitespace-pre pr-3">{{ line.text }}</span>
        </div>
      </div>
    </div>
  </div>
  <div v-else class="p-4">
    <TextResult v-bind="props" />
  </div>
</template>
