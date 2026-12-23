<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import LxModal from '../common/LxModal.vue';
import {t} from '../../i18n';
import {ProfileAPI, type ProfileImportReport} from '../../services/profile';
import {resolveUserFacingMessage} from '../../services/interceptor';
import {isOk} from '../../utils/api';
import {toast} from '../../composables/useToast';
import {useConfirm} from '../../composables/useConfirm';

export type ProfileArchiveMode = 'export' | 'import';

const props = defineProps<{
  open: boolean;
  mode: ProfileArchiveMode;
}>();

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'imported', report: ProfileImportReport): void;
}>();

const {confirm} = useConfirm();

const password = ref('');
const passwordVisible = ref(false);
const file = ref<File | null>(null);
const fileInput = ref<HTMLInputElement | null>(null);
const busy = ref(false);
const importReport = ref<ProfileImportReport | null>(null);

watch(
  () => [props.open, props.mode],
  () => {
    if (props.open) {
      password.value = '';
      passwordVisible.value = false;
      file.value = null;
      importReport.value = null;
    }
  },
);

const title = computed(() =>
  props.mode === 'export'
    ? t('settings.profile.archiveExportTitle')
    : t('settings.profile.archiveImportTitle'),
);

const appliedSummary = computed(() => {
  if (!importReport.value) return '';
  return Object.entries(importReport.value.applied)
    .map(([key, count]) => `${key}: ${count}`)
    .join(' · ');
});

function randomPassphrase(length = 20): string {
  const alphabet = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789!@#$%^&*';
  const bytes = new Uint8Array(length);
  crypto.getRandomValues(bytes);
  return Array.from(bytes, (b) => alphabet[b % alphabet.length]).join('');
}

async function generatePassword(): Promise<void> {
  const generated = randomPassphrase(20);
  password.value = generated;
  passwordVisible.value = true;
  try {
    await navigator.clipboard.writeText(generated);
    toast(t('settings.data.profilePasswordCopied'), 'success');
  } catch {
    toast(t('settings.data.profilePasswordGenerated'), 'success');
  }
}

function saveBlob(blob: Blob, fileName: string): void {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  link.click();
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

async function readJsonErrorMessage(blob: Blob): Promise<string | null> {
  if (!blob.type.includes('application/json')) return null;
  try {
    const parsed = JSON.parse(await blob.text()) as { errMsg?: string };
    return parsed.errMsg || t('settings.data.profileInvalidPackage');
  } catch {
    return t('settings.data.profileInvalidPackage');
  }
}

function onFilePicked(event: Event): void {
  const input = event.target as HTMLInputElement;
  file.value = input.files?.[0] ?? null;
  input.value = '';
}

async function handleSubmit(): Promise<void> {
  if (password.value.length < 12) {
    toast(t('settings.data.profilePasswordRequired'), 'danger');
    return;
  }

  if (props.mode === 'export') {
    const ok = await confirm({
      title: t('settings.data.profileExportConfirmTitle'),
      content: t('settings.data.profileExportConfirmContent'),
      warning: t('settings.data.profileExportConfirmWarning'),
      confirmText: t('settings.data.profileExportConfirmText'),
      cancelText: t('common.cancel'),
      type: 'warning',
    });
    if (!ok) return;

    busy.value = true;
    try {
      const blob = await ProfileAPI.export(password.value);
      const err = await readJsonErrorMessage(blob);
      if (err) {
        toast(err, 'danger');
        return;
      }
      const stamp = new Date().toISOString().slice(0, 10).replace(/-/g, '');
      saveBlob(blob, `lingxi-profile-${stamp}.lxprofile`);
      toast(t('settings.data.profileExportDone'), 'success');
      emit('close');
    } catch (error) {
      toast(resolveUserFacingMessage(error, t('settings.data.profileExportErr')), 'danger');
    } finally {
      busy.value = false;
    }
    return;
  }

  if (!file.value) {
    toast(t('settings.data.profileFileRequired'), 'danger');
    return;
  }

  const ok = await confirm({
    title: t('settings.data.profileImportConfirmTitle'),
    content: t('settings.data.profileImportConfirmContent'),
    warning: t('settings.data.profileImportDanger'),
    confirmText: t('settings.data.profileImportConfirmText'),
    cancelText: t('common.cancel'),
    type: 'danger',
  });
  if (!ok) return;

  busy.value = true;
  try {
    const res = await ProfileAPI.import(file.value, password.value);
    if (!isOk(res.code) || !res.data) {
      toast(res.errMsg || t('settings.data.profileImportErr'), 'danger');
      return;
    }
    importReport.value = res.data;
    file.value = null;
    password.value = '';
    toast(t('settings.profile.archiveImportDone'), 'success');
    emit('imported', res.data);
  } catch (error) {
    toast(resolveUserFacingMessage(error, t('settings.data.profileImportErr')), 'danger');
  } finally {
    busy.value = false;
  }
}
</script>

<template>
  <LxModal
    :open="open"
    :aria-label="title"
    :close-on-backdrop="!busy"
    :close-on-esc="!busy"
    overlay-class="z-50 bg-black/50 backdrop-blur-xs"
    panel-class="w-full max-w-md rounded-2xl border border-lx-border bg-lx-surface-elevated p-5 shadow-2xl"
    transition-name="lx-modal"
    @close="emit('close')"
  >
    <div class="mb-3 flex items-center justify-between gap-3">
      <h4 class="text-sm font-semibold text-lx-primary">{{ title }}</h4>
      <button
        type="button"
        class="inline-flex h-7 w-7 cursor-pointer items-center justify-center rounded-md text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary disabled:opacity-40"
        :disabled="busy"
        :aria-label="t('common.close')"
        @click="emit('close')"
      >✕</button>
    </div>

    <div class="space-y-3.5 text-xs">
      <p class="leading-relaxed text-lx-muted">
        {{
          mode === 'export'
            ? t('settings.profile.archiveExportHint')
            : t('settings.profile.archiveImportHint')
        }}
      </p>

      <div v-if="mode === 'import'" class="space-y-1.5">
        <label class="block font-medium text-lx-primary-soft">{{ t('settings.profile.archiveFileLabel') }}</label>
        <input
          ref="fileInput"
          type="file"
          accept=".lxprofile,application/octet-stream"
          class="hidden"
          @change="onFilePicked"
        />
        <div class="flex items-center gap-2">
          <button
            type="button"
            class="cursor-pointer rounded-lg border border-lx-border-subtle bg-lx-surface px-3 py-1.5 text-xs font-medium text-lx-primary transition-colors hover:bg-lx-surface-hover"
            :disabled="busy"
            @click="fileInput?.click()"
          >{{ t('settings.profile.archiveChooseFile') }}</button>
          <span class="min-w-0 flex-1 truncate text-lx-muted">
            {{ file ? file.name : t('settings.profile.archiveNoFile') }}
          </span>
        </div>
      </div>

      <div class="space-y-1.5">
        <div class="flex items-center justify-between gap-2">
          <label class="font-medium text-lx-primary-soft">{{ t('settings.profile.archivePasswordLabel') }}</label>
          <button
            v-if="mode === 'export'"
            type="button"
            class="cursor-pointer text-lx-fs-xs text-lx-muted underline-offset-2 hover:text-lx-primary hover:underline"
            :disabled="busy"
            @click="generatePassword"
          >{{ t('settings.profile.archiveGeneratePassword') }}</button>
        </div>
        <div class="flex items-center gap-1.5">
          <input
            v-model="password"
            :type="passwordVisible ? 'text' : 'password'"
            autocomplete="off"
            :placeholder="t('settings.profile.archivePasswordPlaceholder')"
            class="h-8 min-w-0 flex-1 rounded-lg border border-lx-border-subtle bg-lx-field-bg px-2.5 text-xs text-lx-primary outline-none focus:border-lx-border-focus"
            :disabled="busy"
            @keydown.enter.prevent="handleSubmit"
          />
          <button
            type="button"
            class="h-8 cursor-pointer rounded-lg border border-lx-border-subtle px-2.5 text-lx-fs-xs text-lx-muted hover:bg-lx-surface-hover hover:text-lx-primary"
            :disabled="busy"
            @click="passwordVisible = !passwordVisible"
          >{{ passwordVisible ? t('settings.profile.hidePassword') : t('settings.profile.showPassword') }}</button>
        </div>
      </div>

      <div
        v-if="importReport"
        class="rounded-lg border border-lx-border-subtle bg-lx-surface-sunken p-3 text-lx-fs-xs text-lx-secondary"
      >
        <div class="font-medium text-lx-primary">{{ t('settings.profile.archiveImportDone') }}</div>
        <div v-if="appliedSummary" class="mt-1 break-all text-lx-muted">{{ appliedSummary }}</div>
        <div v-if="importReport.backupDir" class="mt-1 break-all text-lx-faint">
          {{ t('settings.profile.archiveBackupDir', { dir: importReport.backupDir }) }}
        </div>
      </div>
    </div>

    <div class="mt-5 flex items-center justify-end gap-2">
      <button
        type="button"
        class="cursor-pointer rounded-lg border border-lx-border-subtle px-3 py-1.5 text-xs font-medium text-lx-secondary transition-colors hover:bg-lx-surface-hover hover:text-lx-primary"
        :disabled="busy"
        @click="emit('close')"
      >{{ t('common.cancel') }}</button>
      <button
        type="button"
        class="cursor-pointer rounded-lg bg-lx-accent px-3.5 py-1.5 text-xs font-medium text-lx-on-accent transition-opacity hover:opacity-90 disabled:cursor-not-allowed disabled:opacity-45"
        :disabled="busy"
        @click="handleSubmit"
      >
        {{
          busy
            ? t('settings.profile.archiveWorking')
            : (mode === 'export' ? t('settings.profile.exportPackage') : t('settings.profile.importPackage'))
        }}
      </button>
    </div>
  </LxModal>
</template>
