<script setup lang="ts">
import {ref} from 'vue';
import {useHostContext} from './host';
import {t} from './i18n';
import {readAutoCdWorkspace, writeAutoCdWorkspace} from './settings';

/**
 * 终端插件设置页。
 *
 * <p>放在设置弹窗「扩展 → 终端」下，目前只收纳与终端启动行为相关的偏好；
 * shell 选择仍留在终端面板头部，离使用现场最近。</p>
 */
defineProps<{
  readonly isDark?: boolean;
  readonly pluginId?: string;
}>();

const ctx = useHostContext();
const autoCdWorkspace = ref<boolean>(readAutoCdWorkspace(ctx.storage));

function toggleAutoCdWorkspace(): void {
  const next = !autoCdWorkspace.value;
  autoCdWorkspace.value = next;
  writeAutoCdWorkspace(ctx.storage, next);
}
</script>

<template>
  <div :class="$style.root" data-testid="terminal-settings-tab">
    <section :class="$style.section">
      <div :class="$style.sectionHead">
        <h3 :class="$style.sectionTitle">{{ t('terminalPlugin.settings.startupDirTitle', undefined, '启动目录') }}</h3>
        <p :class="$style.sectionDesc">{{ t('terminalPlugin.settings.startupDirDesc', undefined, '控制新建或重连终端时的初始工作目录。') }}</p>
      </div>

      <div :class="$style.card">
        <div :class="$style.row">
          <div :class="$style.meta">
            <h4 :class="$style.itemTitle">{{ t('terminalPlugin.settings.autoCdTitle', undefined, '自动导航到工作区') }}</h4>
            <p :class="$style.itemDesc">
              {{ t('terminalPlugin.settings.autoCdDesc', undefined, '打开新终端、重新连接或切换 shell 时，自动在当前工作区目录启动；已打开的终端不会随工作区切换自动跳转。') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="terminal-auto-cd-workspace-switch"
            :aria-checked="autoCdWorkspace"
            :aria-label="t('terminalPlugin.settings.autoCdTitle', undefined, '自动导航到工作区')"
            :class="[$style.toggle, autoCdWorkspace ? $style.toggleOn : $style.toggleOff]"
            @click="toggleAutoCdWorkspace"
          >
            <span :class="[$style.thumb, autoCdWorkspace ? $style.thumbOn : $style.thumbOff]" />
          </button>
        </div>
      </div>
    </section>
  </div>
</template>

<style module>
.root {
  display: flex;
  flex-direction: column;
  gap: 24px;
}

.section {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.sectionHead {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.sectionTitle {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--lx-text-primary, #e4e4e7);
}

.sectionDesc {
  margin: 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--lx-text-muted, #71717a);
}

.card {
  padding: 14px 16px;
  border: 1px solid var(--lx-border-subtle, rgba(255, 255, 255, 0.1));
  border-radius: 16px;
  background: var(--lx-surface-card, rgba(255, 255, 255, 0.03));
}

.row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.meta {
  min-width: 0;
}

.itemTitle {
  margin: 0;
  font-size: 12px;
  font-weight: 500;
  color: var(--lx-text-primary-soft, var(--lx-text-primary, #e4e4e7));
}

.itemDesc {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--lx-text-muted, #71717a);
}

.toggle {
  position: relative;
  display: inline-flex;
  align-items: center;
  flex: 0 0 auto;
  width: 36px;
  height: 20px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  cursor: pointer;
  transition: background-color 150ms ease;
}

.toggle:focus-visible {
  outline: 2px solid var(--lx-accent, #0a0a0a);
  outline-offset: 2px;
}

.toggleOn {
  background: var(--lx-accent, #0a0a0a);
}

.toggleOff {
  background: var(--lx-surface-active, rgba(161, 161, 170, 0.35));
}

.thumb {
  position: absolute;
  width: 16px;
  height: 16px;
  border-radius: 999px;
  background: var(--lx-on-accent, #ffffff);
  box-shadow: 0 1px 2px rgba(0, 0, 0, 0.25);
  transition: transform 150ms ease;
}

.thumbOn {
  transform: translateX(16px);
}

.thumbOff {
  transform: translateX(4px);
}
</style>
