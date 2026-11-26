<script setup lang="ts">
import {t} from '../../../i18n';
import {TEAM_SIZE_MAX, TEAM_SIZE_MIN} from './useTeamsTab';
import {useTeamsAdvancedSettings} from './useTeamsAdvancedSettings';

/**
 * 团队页底部的高级设置区：团队规模上限与通用子代理委派模式。
 *
 * <p>两项都是全局配置，却都不常改：规模上限只在建团队时约束，委派开关只在
 * 「不建团队也想拆活」时才用得上。默认折叠，别让它们抢走团队列表的视觉权重。</p>
 */
const {
  store,
  teamSizeDraft,
  error,
  saved,
  savingTeamSize,
  subAgentModeDisabled,
  saveTeamSize,
  toggleSubAgentMode,
} = useTeamsAdvancedSettings();

/** 表单控件底色用 field-bg 令牌：亮色是白底、暗色是近黑半透明，随主题切换而不是写死灰底。 */
const fieldClass =
  'h-9 px-3 rounded-xl text-xs border border-lx-border bg-lx-field-bg text-lx-primary placeholder:text-lx-field-placeholder outline-none focus:border-lx-field-border-focus focus:ring-2 focus:ring-lx-surface-active transition disabled:opacity-50';
</script>

<template>
  <details
    class="teams-advanced group/teams-advanced rounded-2xl border border-lx-border-subtle overflow-hidden transition-colors"
    data-testid="teams-advanced-settings"
  >
    <summary
      class="flex cursor-pointer list-none items-center gap-3 px-4 py-3 text-xs hover:bg-lx-surface-hover transition-colors"
    >
      <span class="font-medium text-lx-primary-soft">{{ t('settings.teams.advancedTitle') }}</span>
      <span class="ml-auto text-lx-muted">{{ t('settings.teams.advancedSummary') }}</span>
      <svg
        class="h-3.5 w-3.5 shrink-0 text-lx-muted transition-transform group-open/teams-advanced:rotate-180"
        viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true"
      >
        <path d="m6 9 6 6 6-6" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" />
      </svg>
    </summary>

    <div class="border-t border-lx-border-faint px-4 py-3.5 space-y-4">
      <!-- 团队规模上限：真值在设置行（team_size），改完即时生效，不需要重启 -->
      <div class="flex items-center justify-between gap-4">
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary-soft">
            {{ t('settings.teams.maxMemberSizeLabel') }}
          </h5>
          <p class="text-lx-fs-sm leading-relaxed mt-0.5 text-lx-muted">
            {{ t('settings.teams.maxMemberSizeDesc', {min: TEAM_SIZE_MIN, max: TEAM_SIZE_MAX}) }}
          </p>
        </div>
        <div class="flex shrink-0 items-center gap-2">
          <input
            id="team-size-input"
            v-model.number="teamSizeDraft"
            data-testid="team-size-input"
            type="number"
            :min="TEAM_SIZE_MIN"
            :max="TEAM_SIZE_MAX"
            :disabled="savingTeamSize"
            :aria-label="t('settings.teams.maxMemberSizeLabel')"
            :class="[fieldClass, 'w-20 text-center tabular-nums']"
            @change="saveTeamSize()"
          />
          <span v-if="savingTeamSize" class="text-lx-fs-sm text-lx-muted">
            {{ t('common.saving') }}
          </span>
        </div>
      </div>

      <!-- 通用子代理委派模式：团队会话不受影响，只在没有团队时开放委派目录 -->
      <div class="flex items-center justify-between gap-4">
        <div class="min-w-0">
          <h5 class="text-xs font-medium text-lx-primary-soft">
            {{ t('settings.teams.subAgentModeTitle') }}
          </h5>
          <p class="text-lx-fs-sm leading-relaxed mt-0.5 text-lx-muted">
            {{ t('settings.teams.subAgentModeDesc') }}
          </p>
        </div>
        <button
          type="button"
          role="switch"
          data-testid="sub-agent-mode-switch"
          :aria-checked="store.subAgentMode"
          :aria-label="t('settings.teams.subAgentModeToggleLabel')"
          :disabled="subAgentModeDisabled"
          :class="[
            'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
            store.subAgentMode ? 'bg-lx-accent' : 'bg-lx-surface-active',
          ]"
          @click="toggleSubAgentMode(!store.subAgentMode)"
        >
          <span
            :class="[
              'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
              store.subAgentMode ? 'translate-x-4' : 'translate-x-1',
            ]"
          />
        </button>
      </div>

      <div class="flex min-h-4 items-center justify-between gap-3">
        <p v-if="error" class="text-xs text-lx-danger">{{ error }}</p>
        <p v-else-if="saved" class="text-xs text-lx-success">{{ saved }}</p>
        <span v-else />
      </div>
    </div>
  </details>
</template>

<style scoped>
.teams-advanced > summary::-webkit-details-marker { display: none; }
</style>
