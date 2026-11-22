<script setup lang="ts">
import {computed} from 'vue';
import type {SubSessionVO} from '../../types/chat';
import {formatClockTime} from '../../utils/format';
import {useTheme} from '../../composables/useTheme';
import {t} from '../../i18n';

const props = defineProps<{
  isOpen: boolean;
  subSessions: SubSessionVO[];
  isDark?: boolean;
}>();

const { isDark: themeIsDark } = useTheme();
const isDark = computed(() => props.isDark ?? themeIsDark.value);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'selectSubSession', sub: SubSessionVO): void;
}>();

</script>

<template>
  <Teleport to="body">
    <!-- 遮罩 -->
    <Transition
      enter-active-class="transition duration-300 ease-out"
      enter-from-class="opacity-0"
      enter-to-class="opacity-100"
      leave-active-class="transition duration-200 ease-in"
      leave-from-class="opacity-100"
      leave-to-class="opacity-0"
    >
      <div
        v-if="isOpen"
        class="fixed inset-0 bg-lx-surface-hover backdrop-blur-xs z-50 transition-opacity"
        @click="emit('close')"
      />
    </Transition>

    <!-- 右侧滑出抽屉面板 -->
    <Transition
      enter-active-class="transition duration-300 ease-out transform"
      enter-from-class="translate-x-full"
      enter-to-class="translate-x-0"
      leave-active-class="transition duration-200 ease-in transform"
      leave-from-class="translate-x-0"
      leave-to-class="translate-x-full"
    >
      <aside
        v-if="isOpen"
        :class="[
          'fixed inset-y-0 right-0 w-full max-w-xl shadow-2xl z-50 flex flex-col border-l transition-colors backdrop-blur-2xl',
          isDark ? 'bg-lx-surface-hover border-lx-border-subtle text-lx-primary-soft shadow-lx-3' : 'bg-lx-surface border-lx-border text-lx-primary-soft'
        ]"
      >
        <!-- 头部 -->
        <div :class="['px-6 py-4 border-b flex items-center justify-between shrink-0', isDark ? 'border-lx-border-subtle bg-lx-surface-hover' : 'border-lx-border-faint bg-lx-canvas-subtle/70']">
          <div class="flex items-center gap-3">
            <div class="w-9 h-9 rounded-xl bg-gradient-to-tr from-lx-info via-lx-accent to-lx-info flex items-center justify-center text-lx-primary shadow-sm shrink-0">
              <svg class="w-5 h-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2">
                <path stroke-linecap="round" stroke-linejoin="round" d="M17 20h5v-2a3 3 0 00-5.356-1.857M17 20H7m10 0v-2c0-.656-.126-1.283-.356-1.857M7 20H2v-2a3 3 0 015.356-1.857M7 20v-2c0-.656.126-1.283.356-1.857m0 0a5.002 5.002 0 019.288 0M15 7a3 3 0 11-6 0 3 3 0 016 0zm6 3a2 2 0 11-4 0 2 2 0 014 0zM7 10a2 2 0 11-4 0 2 2 0 014 0z" />
              </svg>
            </div>
            <div>
              <div class="flex items-center gap-2">
                <h3 class="font-semibold text-sm dark:text-lx-primary dark:text-glow-white">{{ t('chat.subSessions.title') }}</h3>
                <span :class="['text-lx-fs-sm px-2 py-0.5 rounded-full font-mono font-medium', isDark ? 'bg-lx-info/15 text-lx-info border border-lx-info/30' : 'bg-lx-accent-soft text-lx-accent border border-lx-accent-soft']">
                  {{ t('chat.subSessions.count', { count: subSessions.length }) }}
                </span>
              </div>
              <p class="text-xs text-lx-muted dark:text-lx-muted dark:text-glow-subtle mt-0.5">
                {{ t('chat.subSessions.desc') }}
              </p>
            </div>
          </div>

          <button
            @click="emit('close')"
            :class="['p-1.5 rounded-lg text-lx-faint hover:text-lx-tertiary hover:bg-lx-surface-hover transition cursor-pointer']"
            :title="t('chat.subSessions.closeTip')"
          >
            <svg class="w-5 h-5" fill="none" stroke="currentColor" viewBox="0 0 24 24">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <!-- 查看提示 -->
        <div :class="['px-6 py-2.5 border-b text-xs flex items-center justify-between gap-4 select-none', isDark ? 'border-lx-border-subtle bg-lx-surface-hover text-lx-faint' : 'border-lx-border-faint bg-lx-canvas-subtle/40 text-lx-muted']">

          <span class="text-lx-fs-sm opacity-70">{{ t('chat.subSessions.cardHint') }}</span>
        </div>

        <!-- 子会话列表 -->
        <div class="flex-1 overflow-y-auto p-6 space-y-3.5 scrollbar-thin">
          <div
            v-if="subSessions.length === 0"
            class="py-16 text-center text-lx-muted text-xs flex flex-col items-center justify-center gap-2"
          >
            <svg class="w-10 h-10 text-lx-faint/40" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.5">
              <path stroke-linecap="round" stroke-linejoin="round" d="M8 12h.01M12 12h.01M16 12h.01M21 12c0 4.418-4.03 8-9 8a9.863 9.863 0 01-4.255-.949L3 20l1.395-3.72C3.512 15.042 3 13.574 3 12c0-4.418 4.03-8 9-8s9 3.582 9 8z" />
            </svg>
            <span>{{ t('chat.subSessions.empty') }}</span>
          </div>

          <div
            v-for="(sub, idx) in subSessions"
            :key="sub.id"
            @click="emit('selectSubSession', sub)"
            :class="[
              'p-4 rounded-2xl border transition-all cursor-pointer group shadow-2xs select-none',
              isDark
                ? 'border-lx-border-subtle bg-lx-surface-hover hover:border-lx-info/50 hover:shadow-lx-glow-accent'
                : 'border-lx-border bg-lx-surface hover:border-lx-accent-hover hover:bg-lx-accent-soft/30'
            ]"
          >
            <div class="flex items-start justify-between gap-3">
              <div class="flex items-center gap-2.5 min-w-0">
                <div class="w-8 h-8 rounded-xl bg-gradient-to-tr from-lx-info to-lx-accent flex items-center justify-center text-lx-primary text-xs font-semibold shadow-xs shrink-0">
                  {{ idx + 1 }}
                </div>
                <div class="min-w-0">
                  <div class="flex items-center gap-2">
                    <h4 class="font-semibold text-sm truncate group-hover:text-lx-info-hover transition-colors">
                      {{ sub.agentName || (sub.agentId ? `Agent #${sub.agentId}` : t('chat.subSessions.fallbackName')) }}
                    </h4>
                    <span :class="['text-lx-fs-xs px-1.5 py-0.2 rounded-full font-mono', isDark ? 'bg-lx-surface-elevated text-lx-tertiary' : 'bg-lx-surface-sunken text-lx-tertiary']">
                      #{{ sub.id }}
                    </span>
                  </div>
                  <p class="text-xs text-lx-muted line-clamp-1 mt-0.5">
                    {{ sub.name || sub.task || t('chat.subSessions.defaultTask') }}
                  </p>
                </div>
              </div>

              <!-- 右侧状态与查看按钮 -->
              <div class="flex items-center gap-2 shrink-0">
                <button
                  type="button"
                  class="p-1 rounded-lg text-lx-accent group-hover:bg-lx-accent-hover/10 transition"
                  :title="t('chat.subSessions.viewDetail')"
                >
                  <svg class="w-4 h-4" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                    <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M9 5l7 7-7 7" />
                  </svg>
                </button>
              </div>
            </div>

            <div class="mt-3 pt-2.5 border-t border-lx-border-strong/15 flex items-center justify-between text-lx-fs-sm text-lx-muted">
              <span>
                {{ sub.messageCount ? t('chat.subSessions.messageCount', { count: sub.messageCount }) : t('chat.subSessions.archived') }}
              </span>
              <span v-if="sub.createTime" class="font-mono">
                {{ formatClockTime(sub.createTime) }}
              </span>
            </div>
          </div>
        </div>
      </aside>
    </Transition>
  </Teleport>
</template>
