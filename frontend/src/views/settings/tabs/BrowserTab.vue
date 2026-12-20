<script setup lang="ts">
import {computed, onMounted} from 'vue';
import {t} from '../../../i18n';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {useToast} from '../../../composables/useToast';

defineProps<{
  isDark?: boolean;
}>();

const store = useUserConfigStore();
const {toast} = useToast();

const uaSanitizationDisabled = computed(
  () => !store.loaded || store.savingKeys.has('browserUaSanitization'),
);

const toggleUaSanitization = async (next: boolean): Promise<void> => {
  const ok = await store.patch('browserUaSanitization', next, {browserUaSanitization: next});
  if (!ok) {
    toast(t('settings.browser.errUaSanitizationSave'), 'danger');
  }
};

onMounted(() => {
  void store.load();
});
</script>

<template>
  <div class="space-y-6" data-testid="browser-settings-tab">
    <section class="space-y-3">
      <div class="space-y-1">
        <h3 class="text-sm font-semibold text-lx-primary">
          {{ t('settings.browser.embeddedSectionTitle') }}
        </h3>
        <p class="text-xs leading-relaxed text-lx-muted">
          {{ t('settings.browser.embeddedSectionDesc') }}
        </p>
      </div>

      <div class="rounded-2xl border border-lx-border-subtle bg-lx-surface-card px-4 py-3.5">
        <div class="flex items-center justify-between gap-4">
          <div class="min-w-0">
            <h4 class="text-xs font-medium text-lx-primary-soft">
              {{ t('settings.browser.uaSanitizationTitle') }}
            </h4>
            <p class="mt-1 text-lx-fs-sm leading-relaxed text-lx-muted">
              {{ t('settings.browser.uaSanitizationDesc') }}
            </p>
          </div>
          <button
            type="button"
            role="switch"
            data-testid="browser-ua-sanitization-switch"
            :aria-checked="store.browserUaSanitization"
            :aria-label="t('settings.browser.uaSanitizationToggleLabel')"
            :disabled="uaSanitizationDisabled"
            :class="[
              'relative inline-flex h-5 w-9 shrink-0 items-center rounded-full transition cursor-pointer disabled:cursor-not-allowed disabled:opacity-50',
              store.browserUaSanitization ? 'bg-lx-accent' : 'bg-lx-surface-active',
            ]"
            @click="toggleUaSanitization(!store.browserUaSanitization)"
          >
            <span
              :class="[
                'absolute h-4 w-4 rounded-full bg-lx-on-accent shadow transition',
                store.browserUaSanitization ? 'translate-x-4' : 'translate-x-1',
              ]"
            />
          </button>
        </div>
      </div>
    </section>
  </div>
</template>
