<script setup lang="ts">
import {computed, nextTick, ref, watch} from 'vue';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import ProfileTab from './ProfileTab.vue';
import {usePersonalizationTab} from './usePersonalizationTab';
import {
  formatShortcutLabel,
  shortcutFromEvent,
  validateShortcutText,
  type ShortcutScope,
} from '../../../utils/shortcuts';
import {listShortcuts} from '../../../shortcuts/actionRegistry';
import LxInput from '../../../components/common/LxInput.vue';
import MarkdownRenderer from '../../../components/chat/MarkdownRenderer.vue';
import {useMemoryCapacity} from './useMemoryCapacity';
import {useUserMemory} from './useUserMemory';
import {openUserMemoryDir} from '../../../utils/platform';
import {toast} from '../../../composables/useToast';

const {
  copy, config, styles, draft, loading, saving, error, dirty,
  shortcutConflicts, shortcutsBlocked, shortcutGroups, shortcutLabel, shortcutDefaultKeys,
  systemShortcutFailures, load, save,
} = usePersonalizationTab();
/**
 * 记忆容量独立于本页表单：它是单字段即时保存，不参与上面的「保存更改」，
 * 因此也不受表单 saving/loading 的禁用影响。
 */
const {
  entriesDraft: memoryEntriesDraft, tokensDraft: memoryTokensDraft,
  entriesDisabled: memoryEntriesDisabled, tokensDisabled: memoryTokensDisabled,
  saveEntries: saveMemoryEntries, saveTokens: saveMemoryTokens,
} = useMemoryCapacity();
/**
 * 用户记忆正文只读展示：与容量上限各自独立，进页现取一次磁盘正文，不参与任何表单提交。
 */
const {
  content: userMemoryContent, loading: userMemoryLoading, error: userMemoryError,
  overLimit: userMemoryOverLimit, usageText: userMemoryUsage, load: loadUserMemory,
} = useUserMemory();
type PersonalizationSection = 'identity' | 'shortcuts' | 'memory' | 'profile';
const props = withDefaults(defineProps<{
  section?: PersonalizationSection;
  hideSectionTabs?: boolean;
}>(), {
  hideSectionTabs: false,
});

const emit = defineEmits<{
  /** 用户资料页的「资料迁移」只做入口：跳转由设置页完成。 */
  (e: 'openTransfer'): void;
}>();
const activeSection = ref<PersonalizationSection>(props.section ?? 'identity');
watch(() => props.section, (next) => {
  if (next) activeSection.value = next;
});
/** 分栏：标签就是这一屏的标题，字号不靠页内副标题堆。 */
const tabs = computed<{ key: PersonalizationSection; label: string }[]>(() => [
  { key: 'identity', label: copy.value.tabIdentity },
  { key: 'shortcuts', label: copy.value.tabShortcuts },
  { key: 'memory', label: copy.value.tabMemory },
  { key: 'profile', label: copy.value.tabProfile },
]);
const tabBtn = 'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer';

/** 打开用户级记忆目录（~/.lingxi/memory）：目录由主进程按主目录自己定位，Web 端没有这个能力。 */
const openMemoryDir = async (): Promise<void> => {
  if (!await openUserMemoryDir()) {
    toast(copy.value.memoryDirOpenFailed, 'danger');
  }
};

const CUSTOM_STYLE = '';
const customStyle = ref(false);
const stylePromptExpanded = ref(false);
const styleOptions = computed(() => [
  ...styles.value.map(style => ({ value: style.value, label: copy.value.styles[style.value] || style.label })),
  { value: CUSTOM_STYLE, label: copy.value.styleCustom },
]);
/** 预设下拉只是「套用模板」：选中即把模板正文填进输入框并立即保存；选自定义时自动展开输入框。 */
const presetValue = computed<string>({
  get() {
    if (customStyle.value) return CUSTOM_STYLE;
    const matched = styles.value.find(style => (style.content ?? '') === draft.replyStyle);
    return matched ? matched.value : CUSTOM_STYLE;
  },
  set(value) {
    const preset = styles.value.find(style => style.value === value);
    customStyle.value = !preset;
    if (preset) {
      draft.replyStyle = preset.content ?? '';
      void save({ silent: true });
    } else {
      stylePromptExpanded.value = true;
    }
  },
});
watch(() => draft.replyStyle, () => {
  customStyle.value = !styles.value.some(style => (style.content ?? '') === draft.replyStyle);
});
const editing = ref<'title' | 'commonAgentName' | null>(null);
const identityInput = ref<HTMLInputElement | null>(null);
const instructionInput = ref<{ inputEl: HTMLInputElement | HTMLTextAreaElement | null; focus: () => void } | null>(null);
const editingInstruction = ref(false);
let instructionBeforeEdit = '';
/** 展示用的平台名：macOS 走符号，其它平台走 Ctrl/Alt 全称。 */
const platform = typeof window === 'undefined' ? undefined : window.desktopAPI?.platform;
/** 正在录制的动作；null 表示没有在录制。 */
const recording = ref<string | null>(null);
/** 录制过程中按下的键不被接受时的提示（就地显示，不打断其它行的编辑）。 */
const recorderProblem = ref('');

const conflictText = computed<string>(() => shortcutConflicts.value
  .map(conflict => `${conflict.actions.map(action => shortcutLabel(action)).join(' / ')} → ${formatShortcutLabel(conflict.text, platform)}`)
  .join('；'));

/** 系统级热键被占用的动作名（桌面宿主注册失败，只在应用失焦场景失效）。 */
const systemFailureText = computed<string>(() => systemShortcutFailures.value
  .map(action => shortcutLabel(action))
  .join(' / '));

function syncInstructionHeight() {
  // 这里绑的是 multiline 版 LxInput，原生元素必定是 textarea。
  const element = instructionInput.value?.inputEl as HTMLTextAreaElement | null | undefined;
  if (!element) return;
  element.style.height = 'auto';
  const target = Math.min(Math.max(element.scrollHeight, 128), 320);
  element.style.height = `${target}px`;
}

watch(() => config.value, async (loaded) => {
  if (loaded) {
    await nextTick();
    syncInstructionHeight();
  }
}, { immediate: true });

async function editIdentity(field: 'title' | 'commonAgentName') {
  editing.value = field;
  await nextTick();
  identityInput.value?.focus();
}

function commitIdentity() {
  if (!editing.value) return;
  editing.value = null;
  void save({ silent: true });
}

async function editInstruction() {
  instructionBeforeEdit = draft.customInstruction ?? '';
  editingInstruction.value = true;
  await nextTick();
  instructionInput.value?.focus();
}

function cancelInstruction() {
  draft.customInstruction = instructionBeforeEdit;
  editingInstruction.value = false;
  nextTick(syncInstructionHeight);
}

async function saveInstruction() {
  if (!dirty.value) {
    editingInstruction.value = false;
    nextTick(syncInstructionHeight);
    return;
  }
  if (await save()) {
    editingInstruction.value = false;
    nextTick(syncInstructionHeight);
  }
}

function displayShortcut(action: string): string {
  return formatShortcutLabel(draft.shortcuts[action], platform);
}

function startRecording(action: string) {
  recorderProblem.value = '';
  recording.value = action;
}

function cancelRecording() {
  recording.value = null;
  recorderProblem.value = '';
}

/** 该动作的范围：内置动作查描述符，插件动作同样来自描述符（不存在第三处真源）。 */
function scopeOf(action: string): ShortcutScope {
  return listShortcuts().find(descriptor => descriptor.id === action)?.scope ?? 'global';
}

/**
 * 录制按键。
 *
 * <p>必须 `stopPropagation`：窗口级监听着同一份绑定，不拦住的话录制 Mod+B 会顺手把侧边栏收起来。
 * 只按下修饰键时返回 null，不当成一个组合键（否则第一次按 Ctrl 就被记成 Ctrl）。</p>
 */
function onRecorderKeydown(action: string, event: KeyboardEvent) {
  if (recording.value !== action) return;
  event.preventDefault();
  event.stopPropagation();
  const bare = !event.ctrlKey && !event.metaKey && !event.altKey && !event.shiftKey;
  if (bare && event.key === 'Escape') {
    cancelRecording();
    return;
  }
  const text = shortcutFromEvent(event);
  if (!text) return;
  const problem = validateShortcutText(text, scopeOf(action));
  if (problem) {
    recorderProblem.value = copy.value.shortcutProblems[problem];
    return;
  }
  draft.shortcuts[action] = text;
  cancelRecording();
  if (!shortcutsBlocked.value) void save({ silent: true });
}

function resetShortcut(action: string) {
  draft.shortcuts[action] = shortcutDefaultKeys(action);
  cancelRecording();
  if (!shortcutsBlocked.value) void save({ silent: true });
}

function resetAllShortcuts() {
  for (const descriptor of listShortcuts()) {
    draft.shortcuts[descriptor.id] = descriptor.defaultKeys;
  }
  cancelRecording();
  if (!shortcutsBlocked.value) void save({ silent: true });
}
</script>

<template>
  <div class="personalization space-y-4">
    <div v-if="error && activeSection !== 'profile'" role="alert" class="rounded-xl border border-lx-danger-soft/40 bg-lx-danger-soft p-3 text-xs text-lx-danger dark:bg-lx-danger/30 dark:text-lx-danger">
      <p>{{ error }}</p>
      <button v-if="!config" type="button" class="mt-2 underline cursor-pointer" :disabled="loading" @click="load">{{ copy.retry }}</button>
    </div>
    <LxSkeleton v-if="loading && !config && activeSection !== 'profile'" variant="settings" :label="copy.loading" />

    <!-- 分栏：标签即标题，一屏只承载一类设置（全屏设置页已将子分栏平铺在左侧导航，此处不再渲染） -->
    <div
      v-if="config && !hideSectionTabs"
      role="tablist"
      class="flex items-center gap-1 border-b border-lx-border-faint pb-2"
    >
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        role="tab"
        :aria-selected="activeSection === tab.key"
        :data-testid="`personalization-section-${tab.key}`"
        :class="[tabBtn, activeSection === tab.key
          ? 'bg-lx-surface-selected font-medium text-lx-primary'
          : 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-secondary']"
        @click="activeSection = tab.key"
      >{{ tab.label }}</button>
    </div>

    <form v-if="config" id="personalization-form" @submit.prevent>
      <fieldset :disabled="loading" class="min-w-0">
        <section v-show="activeSection === 'identity'" role="tabpanel" class="space-y-6">
          <div v-for="field in (['title', 'commonAgentName'] as const)" :key="field" class="identity-row">
            <label :for="editing === field ? `personalization-${field}` : undefined" class="text-xs font-semibold text-lx-primary-soft">{{ field === 'title' ? copy.title : copy.name }}</label>
            <LxInput v-if="editing === field" :id="`personalization-${field}`" :ref="inst => { identityInput = (inst as { inputEl?: HTMLInputElement | null } | null)?.inputEl ?? null; }" v-model="draft[field]" class="identity-control" :label="field === 'title' ? copy.title : copy.name" @blur="commitIdentity" @keydown.enter.prevent="commitIdentity" />
            <button v-else :id="`personalization-${field}`" type="button" class="identity-control personalization-input text-right cursor-pointer" @click="editIdentity(field)">
              <span :class="draft[field] ? 'text-lx-primary-soft' : 'text-lx-faint'">{{ draft[field] || copy.empty }}</span>
            </button>
          </div>

          <div class="personalization-block space-y-3">
            <div class="flex flex-wrap items-start justify-between gap-4">
              <div class="min-w-0">
                <span class="text-xs font-semibold text-lx-primary-soft">{{ copy.style }}</span>
                <p class="mt-1.5 text-xs leading-relaxed text-lx-muted">{{ copy.styleHint }}</p>
              </div>
              <div class="flex shrink-0 items-center gap-2">
                <button
                  type="button"
                  :aria-expanded="stylePromptExpanded"
                  class="personalization-input shrink-0 px-3 cursor-pointer"
                  @click="stylePromptExpanded = !stylePromptExpanded"
                >{{ stylePromptExpanded ? copy.stylePromptCollapse : copy.stylePromptExpand }}</button>
                <div class="w-36 shrink-0">
                  <SettingsSelect id="personalization-style" v-model="presetValue" :label="copy.stylePreset"
                    :options="styleOptions" :disabled="loading" />
                </div>
              </div>
            </div>
            <LxInput v-if="stylePromptExpanded" id="personalization-style-text" v-model="draft.replyStyle" multiline :disabled="loading"
              :label="copy.style" :placeholder="copy.stylePlaceholder"
              class="w-full min-h-32 max-h-80 leading-relaxed overflow-y-auto resize-y"
              @blur="save({ silent: true })" />
          </div>

          <div class="personalization-block">
            <div class="flex items-start justify-between gap-4">
              <div>
                <label for="personalization-instruction" class="text-xs font-semibold text-lx-primary-soft">{{ copy.instruction }}</label>
                <p class="mt-1.5 text-xs leading-relaxed text-lx-muted">{{ copy.instructionHint }}</p>
              </div>
              <div class="flex shrink-0 items-center gap-2">
                <button v-if="editingInstruction" type="button" class="personalization-input px-3 cursor-pointer" @click="cancelInstruction">{{ copy.cancel }}</button>
                <button
                  v-if="editingInstruction"
                  type="button"
                  :disabled="saving || loading"
                  class="rounded-xl bg-lx-surface px-3 py-2 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-active disabled:opacity-40 disabled:cursor-not-allowed cursor-pointer dark:bg-lx-surface-sunken dark:hover:bg-lx-surface"
                  @click="saveInstruction"
                >{{ saving ? copy.saving : copy.save }}</button>
                <button v-else type="button" class="personalization-input px-3 cursor-pointer" @click="editInstruction">{{ copy.edit }}</button>
              </div>
            </div>
            <LxInput
              id="personalization-instruction"
              ref="instructionInput"
              v-model="draft.customInstruction"
              multiline
              :readonly="!editingInstruction"
              :placeholder="copy.placeholder"
              :class="[
                'mt-4 w-full min-h-32 max-h-80 leading-relaxed overflow-y-auto',
                editingInstruction ? 'resize-y' : 'resize-none'
              ]"
            />
          </div>
        </section>

        <section v-show="activeSection === 'shortcuts'" role="tabpanel" class="space-y-3">
          <div class="flex items-start justify-between gap-4">
            <div>
              <span class="text-xs font-semibold text-lx-primary-soft">{{ copy.shortcuts }}</span>
              <p class="mt-1.5 text-xs leading-relaxed text-lx-muted">{{ copy.shortcutsHint }}</p>
            </div>
            <button type="button" data-testid="shortcut-reset-all" class="personalization-input shrink-0 px-3 cursor-pointer" @click="resetAllShortcuts">{{ copy.shortcutResetAll }}</button>
          </div>
          <div v-for="group in shortcutGroups" :key="group.owner" class="space-y-2">
            <p class="text-xs font-semibold text-lx-faint">{{ group.label }}</p>
            <div v-for="descriptor in group.items" :key="descriptor.id" class="identity-row">
              <span class="text-xs text-lx-primary-soft">
                {{ shortcutLabel(descriptor.id) }}
                <em class="ml-1.5 not-italic text-lx-faint">{{ copy.shortcutScopes[descriptor.scope] }}</em>
                <em v-if="descriptor.system" class="ml-1.5 not-italic text-lx-faint">{{ copy.shortcutSystem }}</em>
              </span>
              <div class="identity-control flex items-center gap-2">
                <button
                  type="button"
                  :data-testid="`shortcut-${descriptor.id}`"
                  :aria-label="shortcutLabel(descriptor.id)"
                  :aria-pressed="recording === descriptor.id"
                  :class="[
                    'personalization-input flex-1 min-w-0 cursor-pointer text-center tabular-nums',
                    recording === descriptor.id ? 'border-lx-accent ring-2 ring-lx-accent-soft/60 dark:border-lx-accent/70 dark:ring-lx-accent/20' : ''
                  ]"
                  @click="recording === descriptor.id ? cancelRecording() : startRecording(descriptor.id)"
                  @blur="recording === descriptor.id && cancelRecording()"
                  @keydown="onRecorderKeydown(descriptor.id, $event)"
                >{{ recording === descriptor.id ? copy.shortcutRecording : displayShortcut(descriptor.id) }}</button>
                <button type="button" :aria-label="`${copy.shortcutReset} ${shortcutLabel(descriptor.id)}`" class="shrink-0 text-xs text-lx-muted underline cursor-pointer" @click="resetShortcut(descriptor.id)">{{ copy.shortcutReset }}</button>
              </div>
            </div>
          </div>
          <p v-if="systemFailureText" role="alert" class="text-xs text-lx-danger dark:text-lx-danger">{{ copy.shortcutSystemOccupied }}：{{ systemFailureText }}</p>
          <p v-if="recorderProblem" role="alert" class="text-xs text-lx-danger dark:text-lx-danger">{{ recorderProblem }}</p>
          <p v-if="shortcutConflicts.length" role="alert" data-testid="shortcut-conflict" class="text-xs text-lx-danger dark:text-lx-danger">{{ copy.shortcutConflict }}：{{ conflictText }}</p>
        </section>
      </fieldset>
    </form>

    <!-- 记忆分栏：容量两项单字段即时保存，不参与表单提交，也不受其禁用状态影响；正文只读展示 -->
    <section
      v-if="!loading || config"
      v-show="activeSection === 'memory'"
      role="tabpanel"
      data-testid="personalization-panel-memory"
    >
      <div class="personalization-block space-y-3" data-testid="wiki-capacity-card">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <span class="text-xs font-semibold text-lx-primary-soft">{{ copy.memory }}</span>
            <p class="mt-1.5 text-xs leading-relaxed text-lx-muted">{{ copy.memoryHint }}</p>
          </div>
          <button
            type="button"
            data-testid="open-memory-dir"
            class="shrink-0 rounded-full border border-lx-border-strong px-3 py-1 text-xs text-lx-secondary transition cursor-pointer hover:bg-lx-surface-hover dark:hover:bg-lx-canvas-subtle"
            @click="openMemoryDir"
          >{{ copy.memoryDirLink }}</button>
        </div>
        <div class="identity-row items-start">
          <div class="min-w-0">
            <span class="text-xs text-lx-primary-soft">{{ copy.memoryEntries }}</span>
            <p class="mt-1 text-xs leading-relaxed text-lx-muted">{{ copy.memoryEntriesHint }}</p>
          </div>
          <LxInput
            id="personalization-wiki-max-entries"
            v-model="memoryEntriesDraft"
            type="number"
            min="1"
            max="200"
            step="1"
            :label="copy.memoryEntries"
            :disabled="memoryEntriesDisabled"
            data-testid="wiki-max-entries"
            align="right"
            class="identity-control tabular-nums"
            @change="saveMemoryEntries"
          />
        </div>
        <div class="identity-row items-start">
          <div class="min-w-0">
            <span class="text-xs text-lx-primary-soft">{{ copy.memoryTokens }}</span>
            <p class="mt-1 text-xs leading-relaxed text-lx-muted">{{ copy.memoryTokensHint }}</p>
          </div>
          <LxInput
            id="personalization-wiki-max-tokens"
            v-model="memoryTokensDraft"
            type="number"
            min="200"
            max="100000"
            step="1"
            :label="copy.memoryTokens"
            :disabled="memoryTokensDisabled"
            data-testid="wiki-max-tokens"
            align="right"
            class="identity-control tabular-nums"
            @change="saveMemoryTokens"
          />
        </div>
      </div>

      <!-- 用户记忆：磁盘正文按 Markdown 只读渲染，用量超上限时只把数字标红，不改写内容 -->
      <div class="personalization-block space-y-3" data-testid="user-memory-block">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <span class="text-xs font-semibold text-lx-primary-soft">{{ copy.userMemory }}</span>
            <p class="mt-1.5 text-xs leading-relaxed text-lx-muted">{{ copy.userMemoryHint }}</p>
          </div>
          <span
            v-if="!userMemoryError"
            data-testid="user-memory-usage"
            :class="['shrink-0 pt-0.5 text-xs tabular-nums', userMemoryOverLimit ? 'text-lx-danger dark:text-lx-danger' : 'text-lx-faint']"
          >{{ userMemoryUsage }}</span>
        </div>
        <p v-if="userMemoryError" role="alert" class="flex items-center gap-2 text-xs text-lx-danger dark:text-lx-danger">
          <span>{{ userMemoryError }}</span>
          <button
            type="button"
            class="underline cursor-pointer disabled:opacity-40 disabled:cursor-not-allowed"
            :disabled="userMemoryLoading"
            @click="loadUserMemory"
          >{{ copy.retry }}</button>
        </p>
        <div
          v-if="!userMemoryError"
          data-testid="user-memory-body"
          class="max-h-80 min-h-40 overflow-y-auto scrollbar-thin rounded-xl bg-lx-field-bg px-3 py-2 select-text"
          :style="{'--lx-font-size-xl': 'var(--lx-font-size-md)'}"
        >
          <MarkdownRenderer v-if="userMemoryContent" :content="userMemoryContent" />
          <p v-else class="m-0 text-xs leading-relaxed text-lx-muted">
            {{ userMemoryLoading ? copy.userMemoryLoading : copy.userMemoryEmpty }}
          </p>
        </div>
      </div>
    </section>

    <!-- 用户资料：收敛到个性设置子分栏下，沿用 v-if 避免打开身份/快捷键时额外发统计请求 -->
    <section
      v-if="activeSection === 'profile'"
      role="tabpanel"
      data-testid="personalization-panel-profile"
    >
      <ProfileTab @open-transfer="emit('openTransfer')" />
    </section>
  </div>
</template>

<style scoped>
@reference "../../../style.css";
.personalization-block { @apply space-y-3; }
.personalization-block + .personalization-block { @apply mt-6 border-t border-lx-border-faint pt-5; }
.identity-row { @apply flex items-center justify-between gap-4; }
.identity-control { @apply w-52 min-w-0 shrink-0; }
.personalization-input { @apply rounded-xl bg-lx-field-bg px-3 py-2 text-xs text-lx-primary-soft outline-none; }
@media (max-width: 640px) {
  .identity-row { @apply flex-col items-stretch gap-2.5; }
  .identity-control { @apply w-full; }
}
</style>
