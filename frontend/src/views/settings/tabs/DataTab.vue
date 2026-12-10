<script setup lang="ts">
import {computed, ref} from 'vue';
import {useConfirm} from '../../../composables/useConfirm';
import {useI18n} from '../../../i18n';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {openDirectoryPicker, relaunchApp} from '../../../utils/platform';
import {useExecutionCleanup} from './useExecutionCleanup';
import {ProfileAPI, type ProfileImportReport} from '../../../services/profile';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';

const props = defineProps<{
  isDark?: boolean;
}>();

const { t } = useI18n();

const emit = defineEmits<{
  (e: 'clearSessions'): void;
}>();

const { confirm } = useConfirm();
const userConfig = useUserConfigStore();
const cleanup = useExecutionCleanup();

const isDark = computed(() => props.isDark === true);

/** 正在搬迁的字段：搬迁要搬几十上百 MB，必须有反馈并挡住重复点击。 */
const busyField = ref<'' | 'dataDir' | 'skillDir'>('');
const errorMsg = ref('');
const isRestarting = ref(false);

/**
 * 选目录并落库。
 *
 * <p>只走 store 的 patch（组件禁直调 UserConfigAPI）：搬迁、路径归一、待重启标记
 * 都由后端负责，前端只管把用户选的路径交上去。</p>
 */
const changeDirectory = async (field: 'dataDir' | 'skillDir'): Promise<void> => {
  if (busyField.value || cleanup.busy.value) return;
  errorMsg.value = '';
  const picked = await openDirectoryPicker();
  // 取消选择，或运行在浏览器里（没有原生选择器）：什么都不做，也不伪造路径。
  if (!picked) return;
  busyField.value = field;
  const ok = await userConfig.patch(field, picked, { [field]: picked });
  if (!ok) {
    errorMsg.value = field === 'dataDir'
      ? t('settings.data.errDataDirSave')
      : t('settings.data.errSkillDirSave');
  }
  busyField.value = '';
};

const restartNow = async (): Promise<void> => {
  if (isRestarting.value) return;
  errorMsg.value = '';
  isRestarting.value = true;
  const ok = await relaunchApp();
  if (!ok) {
    errorMsg.value = t('settings.data.restartUnsupported');
    isRestarting.value = false;
  }
};

/** 资料迁移：口令在导出与导入两个方向共用，各自二次确认。 */
const fileInput = ref<HTMLInputElement | null>(null);
const profilePassword = ref('');
const profileFile = ref<File | null>(null);
const profileExportBusy = ref(false);
const profileImportBusy = ref(false);
const profileError = ref('');
const profileMessage = ref('');
/** 导入报告：备份路径与被清空字段必须让用户看见，否则他不知道能回退到哪。 */
const profileReport = ref<ProfileImportReport | null>(null);

const resetProfileFeedback = (): void => {
  profileError.value = '';
  profileMessage.value = '';
  profileReport.value = null;
};

const profilePasswordVisible = ref(false);

/** 排除形近字符（0/O/1/l/I）：抄错一位等于包打不开。 */
const PASSPHRASE_ALPHABET = 'abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789';

/** 拒绝采样：直接取模会让前若干个字符出现概率偏高，多几行就能消掉。 */
const randomPassphrase = (length: number): string => {
  const limit = 256 - (256 % PASSPHRASE_ALPHABET.length);
  const chars: string[] = [];
  while (chars.length < length) {
    for (const byte of crypto.getRandomValues(new Uint8Array(length))) {
      if (byte >= limit) continue;
      chars.push(PASSPHRASE_ALPHABET[byte % PASSPHRASE_ALPHABET.length]);
      if (chars.length === length) break;
    }
  }
  return chars.join('');
};

const togglePasswordVisible = (): void => {
  profilePasswordVisible.value = !profilePasswordVisible.value;
};

/** 人是口令熵的最短板：与其简介复杂度规则，不如直接生成。 */
const generatePassword = async (): Promise<void> => {
  resetProfileFeedback();
  const generated = randomPassphrase(20);
  profilePassword.value = generated;
  profilePasswordVisible.value = true;
  try {
    await navigator.clipboard.writeText(generated);
    profileMessage.value = t('settings.data.profilePasswordCopied');
  } catch {
    profileMessage.value = t('settings.data.profilePasswordGenerated');
  }
};

const requirePassword = (): boolean => {
  if (profilePassword.value.length >= 12) return true;
  profileError.value = t('settings.data.profilePasswordRequired');
  return false;
};

/** 浏览器与 Electron 通用：用 a[download] 触发保存，不依赖额外桌面 IPC。 */
const saveBlob = (blob: Blob, fileName: string): void => {
  const url = URL.createObjectURL(blob);
  const link = document.createElement('a');
  link.href = url;
  link.download = fileName;
  link.click();
  // 立即释放会让部分 Chromium/Electron 版本读到空 URL，延后释放更稳
  setTimeout(() => URL.revokeObjectURL(url), 10_000);
};

/**
 * 二进制端点出错时后端仍返回 HTTP 200 + JSON。
 *
 * <p>不识别就会把 {@code {"code":0,"errMsg":"口令至少 12 位"}} 当成配置包存到磁盘，
 * 并提示“已导出”——用户拿着一个假包去新机器，只会得到“口令不对”。</p>
 */
const readJsonErrorMessage = async (blob: Blob): Promise<string | null> => {
  if (!blob.type.includes('application/json')) return null;
  try {
    const parsed = JSON.parse(await blob.text()) as { errMsg?: string };
    return parsed.errMsg || t('settings.data.profileInvalidPackage');
  } catch {
    return t('settings.data.profileInvalidPackage');
  }
};

const exportPackage = async (): Promise<void> => {
  resetProfileFeedback();
  if (!requirePassword()) return;
  const ok = await confirm({
    title: t('settings.data.profileExportConfirmTitle'),
    content: t('settings.data.profileExportConfirmContent'),
    warning: t('settings.data.profileExportConfirmWarning'),
    confirmText: t('settings.data.profileExportConfirmText'),
    cancelText: t('common.cancel'),
    type: 'warning',
  });
  if (!ok) return;
  profileExportBusy.value = true;
  try {
    const blob = await ProfileAPI.export(profilePassword.value);
    const errorMessage = await readJsonErrorMessage(blob);
    if (errorMessage) {
      profileError.value = errorMessage;
      return;
    }
    const stamp = new Date().toISOString().slice(0, 10).replace(/-/g, '');
    saveBlob(blob, `lingxi-profile-${stamp}.lxprofile`);
    profileMessage.value = t('settings.data.profileExportDone');
  } catch (error) {
    profileError.value = resolveUserFacingMessage(error, t('settings.data.profileExportErr'));
  } finally {
    profileExportBusy.value = false;
  }
};

const pickImportFile = (): void => {
  resetProfileFeedback();
  fileInput.value?.click();
};

const onFilePicked = (event: Event): void => {
  const input = event.target as HTMLInputElement;
  profileFile.value = input.files?.[0] ?? null;
  // 清空值，否则重选同一个文件不会再触发 change
  input.value = '';
};

const importPackage = async (): Promise<void> => {
  resetProfileFeedback();
  const file = profileFile.value;
  if (!file) {
    profileError.value = t('settings.data.profileFileRequired');
    return;
  }
  if (!requirePassword()) return;
  const ok = await confirm({
    title: t('settings.data.profileImportConfirmTitle'),
    content: t('settings.data.profileImportConfirmContent'),
    warning: t('settings.data.profileImportDanger'),
    confirmText: t('settings.data.profileImportConfirmText'),
    cancelText: t('common.cancel'),
    type: 'danger',
  });
  if (!ok) return;
  profileImportBusy.value = true;
  try {
    const res = await ProfileAPI.import(file, profilePassword.value);
    if (!isOk(res.code) || !res.data) {
      // 后端业务文案是中文业务提示，直接回显比分类文案准确
      profileError.value = res.errMsg || t('settings.data.profileImportErr');
      return;
    }
    profileReport.value = res.data;
    profileFile.value = null;
    profilePassword.value = '';
  } catch (error) {
    profileError.value = resolveUserFacingMessage(error, t('settings.data.profileImportErr'));
  } finally {
    profileImportBusy.value = false;
  }
};

const handleClearSessions = async () => {
  const ok = await confirm({
    title: t('settings.data.confirmTitle'),
    content: t('settings.data.confirmContent'),
    confirmText: t('settings.data.confirmText'),
    cancelText: t('common.cancel'),
    type: 'danger',
  });
  if (!ok) return;
  emit('clearSessions');
};
</script>

<template>
  <div class="space-y-4 text-xs">
    <!-- 存储目录：真能力（改了会搬迁现有内容），因此放在最前面 -->
    <div class="space-y-3">
      <div>
        <div class="text-xs font-semibold text-lx-primary-soft dark:text-lx-primary tracking-wide">
          {{ t('settings.data.storageTitle') }}
        </div>
        <p class="text-lx-fs-sm text-lx-muted mt-0.5">
          {{ t('settings.data.storageDesc') }}
        </p>
      </div>

      <!-- 数据目录 -->
      <div class="flex items-center justify-between gap-3 py-2">
        <div class="flex flex-col min-w-0">
          <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-primary">
            {{ t('settings.data.dataDirLabel') }}
          </span>
          <span class="text-lx-fs-sm text-lx-muted dark:text-lx-muted mt-0.5">
            {{ t('settings.data.dataDirDesc') }}
          </span>
          <span
            class="text-lx-fs-sm mt-0.5 truncate font-mono text-lx-tertiary"
            :title="userConfig.dataDir"
          >{{ userConfig.dataDir || '—' }}</span>
        </div>
        <button
          type="button"
          :disabled="busyField !== '' || cleanup.busy.value"
          @click="changeDirectory('dataDir')"
          class="shrink-0 px-3 py-1 rounded-full border text-xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          :class="isDark
            ? 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover'
            : 'border-lx-border-strong text-lx-secondary hover:bg-lx-canvas-subtle'"
        >
          {{ busyField === 'dataDir' ? t('settings.data.migrating') : t('settings.data.change') }}
        </button>
      </div>

      <!-- 技能目录 -->
      <div class="flex items-center justify-between gap-3 py-2 border-t border-lx-border-faint">
        <div class="flex flex-col min-w-0">
          <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-primary">
            {{ t('settings.data.skillDirLabel') }}
          </span>
          <span class="text-lx-fs-sm text-lx-muted dark:text-lx-muted mt-0.5">
            {{ t('settings.data.skillDirDesc') }}
          </span>
          <span
            class="text-lx-fs-sm mt-0.5 truncate font-mono text-lx-tertiary"
            :title="userConfig.skillDir"
          >{{ userConfig.skillDir || t('settings.data.skillDisabled') }}</span>
        </div>
        <button
          type="button"
          :disabled="busyField !== '' || cleanup.busy.value"
          @click="changeDirectory('skillDir')"
          class="shrink-0 px-3 py-1 rounded-full border text-xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          :class="isDark
            ? 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover'
            : 'border-lx-border-strong text-lx-secondary hover:bg-lx-canvas-subtle'"
        >
          {{ busyField === 'skillDir' ? t('settings.data.migrating') : t('settings.data.change') }}
        </button>
      </div>

      <!-- 待重启：进程还握着旧目录，此时继续对话写进去的数据不在新目录的副本里 -->
      <div
        v-if="userConfig.dataDirRestartRequired"
        class="p-3 rounded-xl border space-y-2"
        :class="isDark ? 'bg-lx-warning-soft border-lx-warning/30' : 'bg-lx-warning-soft border-lx-warning-soft'"
      >
        <div class="text-xs font-semibold text-lx-warning dark:text-lx-warning">
          {{ t('settings.data.restartTitle') }}
        </div>
        <p class="text-lx-fs-sm text-lx-warning/90 dark:text-lx-warning/90 leading-snug">
          {{ t('settings.data.restartDesc') }}
        </p>
        <button
          type="button"
          :disabled="isRestarting"
          @click="restartNow"
          class="px-3 py-1 rounded-full text-xs font-medium text-lx-on-accent bg-lx-warning hover:bg-lx-warning-hover transition cursor-pointer disabled:opacity-60 disabled:cursor-not-allowed"
        >
          {{ isRestarting ? t('settings.data.restarting') : t('settings.data.restartNow') }}
        </button>
      </div>

      <div v-if="errorMsg" class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs">
        {{ errorMsg }}
      </div>
    </div>

    <div class="h-px bg-lx-surface-sunken dark:bg-lx-surface-hover"></div>
    <section class="space-y-2" data-testid="execution-cleanup">
      <div class="flex items-center justify-between gap-3">
        <span class="text-lx-primary-soft dark:text-lx-secondary">{{ cleanup.copy.value.title }}</span>
        <div class="flex shrink-0 gap-2">
          <button type="button" :disabled="cleanup.busy.value || busyField !== ''"
            @click="cleanup.load" data-testid="execution-cleanup-refresh"
            class="px-3 py-1 rounded-full border border-lx-border-strong text-lx-secondary text-xs cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed">
            {{ cleanup.copy.value.refresh }}
          </button>
          <button type="button" :disabled="!cleanup.canClean.value || busyField !== '' || userConfig.dataDirRestartRequired"
            @click="cleanup.cleanup" data-testid="execution-cleanup-run"
            class="px-3 py-1 rounded-full border border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover text-xs cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed">
            {{ cleanup.busy.value && cleanup.count.value !== null ? cleanup.copy.value.cleaning : cleanup.copy.value.action }}
          </button>
        </div>
      </div>
      <p class="text-lx-fs-sm text-lx-tertiary">{{ cleanup.copy.value.description }}</p>
      <p v-if="cleanup.count.value !== null" class="text-lx-fs-sm text-lx-secondary" aria-live="polite">
        {{ cleanup.copy.value.count(cleanup.count.value) }}
      </p>
      <p v-if="cleanup.count.value === '0' && cleanup.filesNeedScan.value"
        class="text-lx-fs-sm text-lx-secondary" aria-live="polite">
        {{ cleanup.copy.value.filesPending }}
      </p>
      <p v-if="cleanup.expiredRecordCount.value !== null && cleanup.expiredRecordCount.value !== '0'"
        class="text-lx-fs-sm text-lx-secondary" aria-live="polite">
        {{ cleanup.copy.value.recordsPending(cleanup.expiredRecordCount.value) }}
      </p>
      <div v-if="cleanup.busy.value && cleanup.count.value === null" role="status" aria-busy="true" class="py-0.5">
        <div class="lx-skeleton h-4 w-44" aria-hidden="true" />
        <span class="sr-only">{{ cleanup.copy.value.loading }}</span>
      </div>
      <p v-if="cleanup.deletedCount.value !== null" class="text-lx-fs-sm text-lx-secondary" role="status">
        {{ cleanup.copy.value.success(cleanup.deletedCount.value) }}
      </p>
      <p v-if="cleanup.error.value" class="text-lx-fs-sm text-lx-danger" role="alert">{{ cleanup.error.value }}</p>
    </section>

    <!-- 资料迁移：配置包可以带走私有身份资产，导入是整包覆盖，危险要先说清 -->
    <div class="h-px bg-lx-surface-sunken dark:bg-lx-surface-hover"></div>
    <section class="space-y-2" data-testid="profile-transfer">
      <div>
        <div class="text-xs font-semibold text-lx-primary-soft dark:text-lx-primary tracking-wide">
          {{ t('settings.data.profileTitle') }}
        </div>
        <p class="text-lx-fs-sm text-lx-muted mt-0.5">
          {{ t('settings.data.profileDesc') }}
        </p>
      </div>

      <div class="flex items-center justify-between gap-3 py-2">
        <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-primary shrink-0">
          {{ t('settings.data.profilePasswordLabel') }}
        </span>
        <div class="flex items-center gap-2 min-w-0">
          <input
            v-model="profilePassword"
            :type="profilePasswordVisible ? 'text' : 'password'"
            autocomplete="new-password"
            :placeholder="t('settings.data.profilePasswordPlaceholder')"
            data-testid="profile-password"
            class="w-full max-w-[220px] rounded-full border border-lx-border-strong bg-transparent px-3 py-1 text-xs text-lx-primary-soft dark:text-lx-secondary focus:outline-none"
          />
          <button
            type="button"
            @click="togglePasswordVisible"
            data-testid="profile-password-toggle"
            class="shrink-0 px-2.5 py-1 rounded-full border border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover text-xs cursor-pointer"
          >
            {{ profilePasswordVisible ? t('settings.data.profilePasswordHide') : t('settings.data.profilePasswordReveal') }}
          </button>
          <button
            type="button"
            @click="generatePassword"
            data-testid="profile-password-generate"
            class="shrink-0 px-2.5 py-1 rounded-full border border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover text-xs cursor-pointer"
          >
            {{ t('settings.data.profilePasswordGenerate') }}
          </button>
        </div>
      </div>

      <div class="flex items-center justify-between gap-3 py-2 border-t border-lx-border-faint">
        <div class="flex flex-col min-w-0">
          <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-primary">
            {{ t('settings.data.profileExportLabel') }}
          </span>
          <span class="text-lx-fs-sm text-lx-muted mt-0.5">
            {{ t('settings.data.profileExportDesc') }}
          </span>
        </div>
        <button
          type="button"
          :disabled="profileExportBusy"
          @click="exportPackage"
          data-testid="profile-export"
          class="shrink-0 px-3 py-1 rounded-full border text-xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          :class="isDark
            ? 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover'
            : 'border-lx-border-strong text-lx-secondary hover:bg-lx-canvas-subtle'"
        >
          {{ profileExportBusy ? t('settings.data.profileExporting') : t('settings.data.profileExportAction') }}
        </button>
      </div>

      <div class="flex items-center justify-between gap-3 py-2 border-t border-lx-border-faint">
        <div class="flex flex-col min-w-0">
          <span class="text-xs font-medium text-lx-primary-soft dark:text-lx-primary">
            {{ t('settings.data.profileImportLabel') }}
          </span>
          <span class="text-lx-fs-sm text-lx-muted mt-0.5 truncate" :title="profileFile ? profileFile.name : ''">
            {{ profileFile ? profileFile.name : t('settings.data.profileImportDesc') }}
          </span>
        </div>
        <div class="flex shrink-0 gap-2">
          <button
            type="button"
            :disabled="profileImportBusy"
            @click="pickImportFile"
            data-testid="profile-import-pick"
            class="px-3 py-1 rounded-full border border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover text-xs cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          >
            {{ profileFile ? t('settings.data.profileImportReselect') : t('settings.data.profileImportAction') }}
          </button>
          <button
            type="button"
            :disabled="profileImportBusy || !profileFile"
            @click="importPackage"
            data-testid="profile-import-run"
            class="px-3 py-1 rounded-full border border-lx-danger/40 text-lx-danger hover:bg-lx-danger-soft text-xs cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed"
          >
            {{ profileImportBusy ? t('settings.data.profileImporting') : t('settings.data.profileImportRun') }}
          </button>
        </div>
        <input ref="fileInput" type="file" accept=".lxprofile" class="hidden" @change="onFilePicked" />
      </div>

      <div v-if="profileReport" class="space-y-1.5 p-2.5 rounded-xl border border-lx-border-faint" data-testid="profile-report">
        <p class="text-xs text-lx-secondary">
          {{ t('settings.data.profileImportDone', { count: String(Object.keys(profileReport.applied).length) }) }}
        </p>
        <p class="text-lx-fs-sm text-lx-tertiary truncate" :title="profileReport.backupDir">
          {{ t('settings.data.profileImportBackup', { dir: profileReport.backupDir }) }}
        </p>
        <p v-if="profileReport.clearedMachineLocal.length" class="text-lx-fs-sm text-lx-tertiary">
          {{ t('settings.data.profileImportCleared', { fields: profileReport.clearedMachineLocal.join('、') }) }}
        </p>
        <div class="flex items-center justify-between gap-3 pt-1">
          <p class="text-lx-fs-sm text-lx-warning">{{ t('settings.data.profileImportRestartHint') }}</p>
          <button
            type="button"
            :disabled="isRestarting"
            @click="restartNow"
            data-testid="profile-restart"
            class="shrink-0 px-3 py-1 rounded-full text-xs font-medium text-lx-on-accent bg-lx-warning hover:bg-lx-warning-hover transition cursor-pointer disabled:opacity-60 disabled:cursor-not-allowed"
          >
            {{ isRestarting ? t('settings.data.restarting') : t('settings.data.restartNow') }}
          </button>
        </div>
      </div>

      <div
        v-if="profileError"
        class="p-2.5 rounded-xl bg-lx-danger/10 border border-lx-danger/30 text-lx-danger text-xs"
        role="alert"
      >
        {{ profileError }}
      </div>
      <p v-else-if="profileMessage" class="text-lx-fs-sm text-lx-secondary" aria-live="polite">
        {{ profileMessage }}
      </p>
    </section>

    <!-- 删除所有对话：真实能力（清空全部会话），保留并带二次确认 -->
    <div class="h-px bg-lx-surface-sunken dark:bg-lx-surface-hover"></div>
    <div class="flex items-center justify-between py-1.5">
      <span class="text-lx-primary-soft dark:text-lx-primary">{{ t('settings.data.clearAll') }}</span>
      <button
        type="button"
        @click="handleClearSessions"
        class="px-4 py-1 rounded-full border border-lx-danger/40 text-lx-danger dark:text-lx-danger hover:bg-lx-danger-soft dark:hover:bg-lx-danger/15 text-xs transition cursor-pointer"
      >
        {{ t('settings.data.action') }}
      </button>
    </div>
  </div>
</template>
