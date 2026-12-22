<script setup lang="ts">
import {computed, onMounted} from 'vue';
import LxInput from '../../../components/common/LxInput.vue';
import LxSkeleton from '../../../components/common/LxSkeleton.vue';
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
  retryDetail,
} = useSkillsTab();

/** 技能目录取自设置真源（含 yaml 缺省），与 SkillRootResolver 读的是同一个值。 */
const skillDir = computed(() => store.skillDir);

const handleOpenDir = async (): Promise<void> => {
  if (!skillDir.value) return;
  if (!await revealFileInFolder(skillDir.value)) {
    toast(t('settings.skills.errOpenDir'), 'danger');
  }
};

/** 工具栏按钮：同一语义只写一份样式。 */
const actionBtn = 'shrink-0 rounded-xl border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition hover:bg-lx-surface-hover cursor-pointer disabled:cursor-not-allowed disabled:opacity-50';

onMounted(() => {
  void store.load();
  void refresh();
});
</script>

<template>
  <div class="space-y-5" data-testid="skills-settings-tab">
    <!-- 顶部：说明 + 技能目录位置 + 打开目录 -->
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div class="min-w-0">
        <p class="text-xs leading-relaxed text-lx-muted">{{ t('settings.skills.description') }}</p>
        <p class="mt-1 truncate font-mono text-lx-fs-sm text-lx-tertiary" :title="skillDir || undefined">
          {{ t('settings.skills.dirLine', {dir: skillDir || t('settings.skills.dirDisabled')}) }}
        </p>
      </div>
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

    <LxSkeleton
      v-if="isLoading && skills.length === 0"
      variant="cards"
      :rows="3"
      :label="t('settings.skills.loadingLabel')"
    />

    <div v-else-if="loadError" class="space-y-2 py-6 text-center text-xs text-lx-danger">
      <p>{{ t('settings.skills.loadFailed') }}</p>
      <p>{{ loadError }}</p>
      <button type="button" :class="actionBtn" @click="refresh">{{ t('common.retry') }}</button>
    </div>

    <p
      v-else-if="skills.length === 0"
      class="rounded-2xl border border-dashed px-4 py-10 text-center text-xs border-lx-border-subtle text-lx-faint"
    >
      {{ skillDir ? t('settings.skills.empty') : t('settings.skills.emptyDisabled') }}
    </p>

    <!-- 列表 + 详情：左列选技能，右列读正文 -->
    <div v-else class="grid h-[26rem] min-h-0 grid-cols-[minmax(0,16rem)_minmax(0,1fr)] gap-4">
      <div class="flex min-h-0 min-w-0 flex-col gap-2">
        <div class="relative shrink-0">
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

        <ul
          class="scrollbar-thin min-h-0 flex-1 space-y-1 overflow-y-auto rounded-2xl border border-lx-border-subtle bg-lx-surface-card p-1.5"
          :aria-label="t('settings.skills.listLabel')"
        >
          <li v-if="visibleSkills.length === 0" class="px-3 py-6 text-center text-xs text-lx-faint">
            {{ t('settings.skills.searchNoMatch', {query: searchQuery.trim()}) }}
          </li>
          <li v-for="skill in visibleSkills" :key="skill.name">
            <button
              type="button"
              class="w-full min-w-0 cursor-pointer rounded-xl px-3 py-2 text-left transition-colors"
              :class="skill.name === selectedName
                ? 'bg-lx-surface-active text-lx-primary'
                : 'text-lx-secondary hover:bg-lx-surface-hover'"
              @click="selectSkill(skill.name)"
            >
              <span class="block truncate text-xs font-medium">{{ skill.name }}</span>
              <span v-if="skill.description" class="mt-0.5 block truncate text-[11px] text-lx-tertiary">
                {{ skill.description }}
              </span>
            </button>
          </li>
        </ul>
      </div>

      <section class="flex min-h-0 min-w-0 flex-col overflow-hidden rounded-2xl border border-lx-border-subtle bg-lx-surface-card">
        <template v-if="detail">
          <header class="shrink-0 border-b border-lx-border-faint px-4 py-3">
            <h3 class="truncate text-sm font-semibold text-lx-primary">{{ detail.name }}</h3>
            <p class="mt-1 truncate font-mono text-[11px] text-lx-tertiary" :title="detail.path">{{ detail.path }}</p>
          </header>
          <div class="scrollbar-thin min-h-0 flex-1 space-y-3 overflow-y-auto px-4 py-3">
            <div v-if="detail.description">
              <h4 class="text-[11px] font-medium text-lx-tertiary">{{ t('settings.skills.detailDescription') }}</h4>
              <p class="mt-1 text-xs leading-relaxed text-lx-secondary">{{ detail.description }}</p>
            </div>
            <div>
              <h4 class="text-[11px] font-medium text-lx-tertiary">{{ t('settings.skills.detailContent') }}</h4>
              <pre class="mt-1 whitespace-pre-wrap break-words font-mono text-[11px] leading-relaxed text-lx-secondary">{{ detail.content }}</pre>
            </div>
          </div>
        </template>
        <div v-else-if="detailLoading" class="min-h-0 flex-1 p-4">
          <LxSkeleton variant="list" :rows="4" compact :label="t('settings.skills.detailLoading')" />
        </div>
        <div v-else-if="detailError" class="space-y-2 p-6 text-center text-xs text-lx-danger">
          <p>{{ t('settings.skills.detailFailed') }}</p>
          <p>{{ detailError }}</p>
          <button type="button" :class="actionBtn" @click="retryDetail">{{ t('common.retry') }}</button>
        </div>
        <p v-else class="p-6 text-center text-xs text-lx-faint">{{ t('settings.skills.detailEmpty') }}</p>
      </section>
    </div>
  </div>
</template>
