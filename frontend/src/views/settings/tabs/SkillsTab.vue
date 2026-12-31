<script setup lang="ts">
import {computed, inject, onMounted, onUnmounted, ref, watch} from 'vue';
import {SETTINGS_SUBVIEW_ACTIVE_KEY} from '../settingsNav';
import LxInput from '../../../components/common/LxInput.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
import LxSwitch from '../../../components/common/LxSwitch.vue';
import MarkdownRenderer from '../../../components/chat/MarkdownRenderer.vue';
import {t} from '../../../i18n';
import {useToast} from '../../../composables/useToast';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {revealFileInFolder} from '../../../utils/platform';
import {useSkillsTab} from './useSkillsTab';

const store = useUserConfigStore();
const {toast} = useToast();

const {
  skills,
  isLoading,
  loadError,
  searchQuery,
  visibleSkills,
  selectedName,
  detail,
  detailLoading,
  detailError,
  refresh,
  selectSkill,
  clearSelection,
  retryDetail,
} = useSkillsTab();

const setSubViewActive = inject(SETTINGS_SUBVIEW_ACTIVE_KEY, () => {});
watch(() => Boolean(selectedName.value), (active) => { setSubViewActive(active); }, { immediate: true });

const viewMode = ref<'preview' | 'raw'>('preview');

/** 技能目录取自设置真源（含 yaml 缺省），与 SkillRootResolver 读的是同一个值。 */
const skillDir = computed(() => store.skillDir);

/** 全局技能清单开关：未载入完成或正在保存时不可交互，避开在未知真值上操作。 */
const globalSkillsPending = computed(() => !store.loaded || store.savingKeys.has('loadGlobalSkills'));

/** 切换全局技能清单：它直接改变根清单，保存成功后重拉一次，否则列表与开关会对不上。 */
const toggleGlobalSkills = async (next: boolean): Promise<void> => {
  const ok = await store.patch('loadGlobalSkills', next, {loadGlobalSkills: next});
  if (!ok) {
    toast(t('settings.skills.errGlobalSkillsSave'), 'danger');
    return;
  }
  await refresh();
};

/** 预览模式下剥离顶部 YAML frontmatter，避免与标题和描述重复展示。 */
const previewContent = computed(() => {
  const raw = detail.value?.content ?? '';
  return raw.replace(/^---\r?\n[\s\S]*?\r?\n---\r?\n*/, '');
});

const handleOpenDir = async (): Promise<void> => {
  if (!skillDir.value) return;
  if (!await revealFileInFolder(skillDir.value)) {
    toast(t('settings.skills.errOpenDir'), 'danger');
  }
};

const handleRevealFile = async (): Promise<void> => {
  const filePath = detail.value?.path;
  if (!filePath) return;
  if (!await revealFileInFolder(filePath)) {
    toast(t('settings.skills.errRevealFile'), 'danger');
  }
};

const handleCopyFilePath = async (): Promise<void> => {
  const filePath = detail.value?.path;
  if (!filePath || !navigator.clipboard?.writeText) return;
  try {
    await navigator.clipboard.writeText(filePath);
    toast(t('common.copied'), 'success');
  } catch {
    // 剪贴板不可用时保持静默，路径已在页面可见。
  }
};

const handleSelectSkill = (name: string): void => {
  viewMode.value = 'preview';
  selectSkill(name);
};

const handleKeydown = (event: KeyboardEvent): void => {
  if (event.key === 'Escape' && selectedName.value) {
    clearSelection();
  }
};

/** 工具栏按钮：同一语义只写一份样式。 */
const actionBtn = 'shrink-0 rounded-lg border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50';

onMounted(() => {
  void store.load();
  void refresh();
  window.addEventListener('keydown', handleKeydown);
});

onUnmounted(() => {
  window.removeEventListener('keydown', handleKeydown);
});
</script>

<template>
  <div data-testid="skills-settings-tab" class="h-full min-h-0 flex flex-col">
    <!-- 详情钻取视图：头部常驻，正文在剩余视口内独立滚动 -->
    <section v-if="selectedName" class="h-full min-h-0 flex flex-col gap-4" data-testid="skill-detail-view">
      <button
        type="button"
        class="inline-flex shrink-0 self-start cursor-pointer items-center gap-1.5 text-xs text-lx-secondary transition-colors hover:text-lx-primary"
        @click="clearSelection"
      >
        <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 20 20" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.7" d="M12.5 5l-5 5 5 5" />
        </svg>
        <span>{{ t('settings.skills.backToList') }}</span>
      </button>

      <template v-if="detail">
        <header class="shrink-0 space-y-2.5 border-b border-lx-border-faint pb-4">
          <div class="flex flex-wrap items-start justify-between gap-3">
            <h3 class="min-w-0 break-words text-base font-semibold tracking-tight text-lx-primary">
              {{ detail.name }}
            </h3>
            <div class="flex shrink-0 items-center gap-2">
              <div
                role="group"
                :aria-label="t('settings.skills.detailContent')"
                class="inline-flex items-center rounded-lg border border-lx-border-subtle bg-lx-canvas-subtle p-0.5"
              >
                <button
                  type="button"
                  class="cursor-pointer rounded-md px-2.5 py-1 text-xs transition-colors"
                  :class="viewMode === 'preview'
                    ? 'bg-lx-surface font-medium text-lx-primary shadow-xs'
                    : 'text-lx-muted hover:text-lx-primary'"
                  @click="viewMode = 'preview'"
                >
                  {{ t('settings.skills.viewPreview') }}
                </button>
                <button
                  type="button"
                  class="cursor-pointer rounded-md px-2.5 py-1 text-xs transition-colors"
                  :class="viewMode === 'raw'
                    ? 'bg-lx-surface font-medium text-lx-primary shadow-xs'
                    : 'text-lx-muted hover:text-lx-primary'"
                  @click="viewMode = 'raw'"
                >
                  {{ t('settings.skills.viewRaw') }}
                </button>
              </div>
              <button type="button" :class="actionBtn" @click="handleRevealFile">
                {{ t('settings.skills.revealFile') }}
              </button>
            </div>
          </div>

          <p v-if="detail.description" class="text-xs leading-relaxed text-lx-secondary">
            {{ detail.description }}
          </p>

          <div class="flex items-center justify-between gap-3">
            <p class="min-w-0 truncate font-mono text-[11px] text-lx-muted" :title="detail.path">
              {{ detail.path }}
            </p>
            <button
              type="button"
              class="shrink-0 cursor-pointer text-xs text-lx-secondary transition-colors hover:text-lx-primary hover:underline"
              @click="handleCopyFilePath"
            >
              {{ t('settings.skills.copyPath') }}
            </button>
          </div>
        </header>

        <div class="flex-1 min-h-0 overflow-y-auto overscroll-contain pr-1 pb-2 [scrollbar-gutter:stable]">
          <div v-if="viewMode === 'preview'" class="min-w-0">
            <MarkdownRenderer :content="previewContent" :status-placeholder="false" />
          </div>
          <pre
            v-else
            class="whitespace-pre-wrap break-words rounded-lg border border-lx-border-faint bg-lx-surface-card p-4 font-mono text-xs leading-relaxed text-lx-secondary"
          >{{ detail.content }}</pre>
        </div>
      </template>

      <div v-else-if="detailLoading" class="shrink-0 py-2">
        <LxSkeleton variant="list" :rows="5" :label="t('settings.skills.detailLoading')" />
      </div>

      <div v-else-if="detailError" class="shrink-0 space-y-2 py-8 text-center text-xs text-lx-danger">
        <p>{{ t('settings.skills.detailFailed') }}</p>
        <p>{{ detailError }}</p>
        <button type="button" :class="actionBtn" @click="retryDetail">{{ t('common.retry') }}</button>
      </div>
    </section>

    <!-- 列表主视图：视口固定，顶部说明与搜索条常驻，技能列表在固定高度框内独立滚动 -->
    <div v-else class="h-full min-h-0 flex flex-col gap-4">
      <div class="shrink-0 flex flex-wrap items-center justify-between gap-3">
        <p class="min-w-0 text-xs leading-relaxed text-lx-muted">
          {{ t('settings.skills.description') }}
        </p>
        <div class="flex shrink-0 items-center gap-2">
          <button type="button" :class="actionBtn" :disabled="isLoading" @click="refresh">
            {{ t('settings.skills.refresh') }}
          </button>
          <button
            type="button"
            data-testid="open-skill-dir"
            :class="actionBtn"
            :disabled="!skillDir"
            :title="skillDir ? undefined : t('settings.skills.dirDisabled')"
            @click="handleOpenDir"
          >
            {{ t('settings.skills.openDir') }}
          </button>
        </div>
      </div>

      <!-- 全局技能清单开关：真源在设置行，关掉后第三方目录不进根清单，清单与对话上下文都随之变化 -->
      <div
        class="flex shrink-0 items-center justify-between gap-4 rounded-xl border border-lx-border-subtle bg-lx-surface-card px-4 py-3"
      >
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary">{{ t('settings.skills.globalSkillsTitle') }}</h5>
          <p class="mt-0.5 text-lx-fs-sm leading-relaxed text-lx-muted">
            {{ t('settings.skills.globalSkillsDesc') }}
          </p>
        </div>
        <LxSwitch
          data-testid="global-skills-switch"
          :model-value="store.loadGlobalSkills"
          :label="t('settings.skills.globalSkillsToggleLabel')"
          :disabled="globalSkillsPending"
          @update:model-value="toggleGlobalSkills($event)"
        />
      </div>

      <LxSkeleton
        v-if="isLoading && skills.length === 0"
        variant="cards"
        :rows="3"
        :label="t('settings.skills.loadingLabel')"
      />

      <div v-else-if="loadError" class="shrink-0 space-y-2 py-8 text-center text-xs text-lx-danger">
        <p>{{ t('settings.skills.loadFailed') }}</p>
        <p>{{ loadError }}</p>
        <button type="button" :class="actionBtn" @click="refresh">{{ t('common.retry') }}</button>
      </div>

      <p
        v-else-if="skills.length === 0"
        class="shrink-0 rounded-xl border border-dashed border-lx-border-subtle px-4 py-12 text-center text-xs text-lx-faint"
      >
        {{ skillDir ? t('settings.skills.empty') : t('settings.skills.emptyDisabled') }}
      </p>

      <div v-else class="flex-1 min-h-0 flex flex-col gap-3 overflow-hidden">
        <div class="shrink-0 flex items-center justify-between gap-3">
          <div class="relative w-full max-w-xs">
            <svg
              class="pointer-events-none absolute left-2.5 top-1/2 h-3.5 w-3.5 -translate-y-1/2 text-lx-faint"
              fill="none"
              stroke="currentColor"
              viewBox="0 0 24 24"
              aria-hidden="true"
            >
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M21 21l-4.35-4.35M17 11a6 6 0 11-12 0 6 6 0 0112 0z" />
            </svg>
            <LxInput
              v-model="searchQuery"
              type="text"
              size="sm"
              class="h-8 w-full pl-8 pr-7"
              :placeholder="t('settings.skills.searchPlaceholder')"
              :label="t('settings.skills.searchLabel')"
            />
            <button
              v-if="searchQuery"
              type="button"
              :aria-label="t('settings.skills.clearSearch')"
              class="absolute right-1.5 top-1/2 -translate-y-1/2 cursor-pointer rounded p-1 text-lx-faint transition-colors hover:text-lx-primary"
              @click="searchQuery = ''"
            >
              <svg class="h-3 w-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
              </svg>
            </button>
          </div>
          <span class="shrink-0 text-xs tabular-nums text-lx-muted">
            {{ t('settings.skills.countSummary', {visible: visibleSkills.length, total: skills.length}) }}
          </span>
        </div>

        <ul
          class="flex-1 min-h-0 overflow-y-auto overscroll-contain rounded-xl border border-lx-border-subtle bg-lx-surface dark:bg-lx-canvas divide-y divide-lx-border-faint [scrollbar-gutter:stable]"
          :aria-label="t('settings.skills.listLabel')"
        >
          <li v-if="visibleSkills.length === 0" class="px-4 py-10 text-center text-xs text-lx-faint">
            {{ t('settings.skills.searchNoMatch', {query: searchQuery.trim()}) }}
          </li>
          <li v-for="skill in visibleSkills" :key="skill.name">
            <button
              type="button"
              class="group flex w-full min-w-0 cursor-pointer items-center justify-between gap-4 px-4 py-3.5 text-left transition-colors hover:bg-lx-surface-hover"
              @click="handleSelectSkill(skill.name)"
            >
              <div class="min-w-0 flex-1">
                <span class="block truncate text-[13.5px] font-medium text-lx-primary">{{ skill.name }}</span>
                <p
                  v-if="skill.description"
                  class="mt-1 line-clamp-2 text-xs leading-relaxed text-lx-muted"
                >
                  {{ skill.description }}
                </p>
              </div>
              <svg
                class="h-4 w-4 shrink-0 text-lx-faint transition-transform group-hover:translate-x-0.5 group-hover:text-lx-secondary"
                fill="none"
                stroke="currentColor"
                viewBox="0 0 20 20"
                aria-hidden="true"
              >
                <path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.6" d="m7.5 5 5 5-5 5" />
              </svg>
            </button>
          </li>
        </ul>
      </div>
    </div>
  </div>
</template>
