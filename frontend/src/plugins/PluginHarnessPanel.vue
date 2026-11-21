<script setup lang="ts">
import {usePluginHost} from './pluginHost';

const {plugins, commands, processRenderers, setPluginInspectorOpen, togglePlugin} = usePluginHost();
</script>

<template>
  <div
    data-testid="plugin-harness-panel"
    class="mb-2.5 rounded-xl border border-lx-border-strong bg-lx-surface-elevated p-3 shadow-lg backdrop-blur-md"
  >
    <div class="flex items-center justify-between gap-2 pb-2 mb-2 border-b border-lx-border-subtle">
      <div class="flex items-center gap-2">
        <span class="w-2 h-2 rounded-full bg-lx-accent" aria-hidden="true" />
        <span class="text-xs font-semibold text-lx-primary">Plugin Harness</span>
        <span class="font-mono text-[11px] text-lx-muted">
          {{ plugins.filter(p => p.active).length }}/{{ plugins.length }} active · {{ commands.length }} cmds · {{ processRenderers.length }} renderers
        </span>
      </div>
      <button
        type="button"
        class="px-2 py-0.5 rounded-md text-xs text-lx-muted hover:text-lx-primary hover:bg-lx-surface-hover cursor-pointer border-0 bg-transparent"
        @click="setPluginInspectorOpen(false)"
      >
        关闭
      </button>
    </div>

    <div class="space-y-1.5 max-h-48 overflow-y-auto scrollbar-thin">
      <div
        v-for="p in plugins"
        :key="p.id"
        class="flex items-center justify-between gap-3 px-2.5 py-2 rounded-lg border border-lx-border-faint bg-lx-surface-sunken/70"
      >
        <div class="min-w-0">
          <div class="flex items-center gap-2">
            <span class="text-xs font-medium text-lx-primary truncate">{{ p.name }}</span>
            <span class="font-mono text-[10px] text-lx-faint">{{ p.id }}@{{ p.version }}</span>
            <span
              v-if="p.error"
              class="px-1.5 py-0.5 rounded text-[10px] bg-lx-danger-soft text-lx-danger"
            >
              {{ p.error }}
            </span>
          </div>
          <div v-if="p.description" class="text-[11px] text-lx-muted truncate mt-0.5">
            {{ p.description }}
          </div>
        </div>

        <div class="flex items-center gap-2 shrink-0">
          <span class="font-mono text-[10px] text-lx-faint">
            {{ p.commandCount }}c / {{ p.rendererCount }}r
          </span>
          <button
            type="button"
            :aria-pressed="p.active"
            class="px-2.5 py-1 rounded-md text-[11px] font-medium cursor-pointer border transition-colors"
            :class="p.active
              ? 'border-lx-accent/40 bg-lx-accent-soft text-lx-accent hover:bg-lx-accent/20'
              : 'border-lx-border-default bg-lx-surface text-lx-muted hover:text-lx-primary'"
            @click="void togglePlugin(p.id)"
          >
            {{ p.active ? '已启用' : '已停用' }}
          </button>
        </div>
      </div>
    </div>
  </div>
</template>
