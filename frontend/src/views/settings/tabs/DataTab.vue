<script setup lang="ts">
import {computed, ref, watch} from 'vue';
import {useConfirm} from '../../../composables/useConfirm';
import LxInput from '../../../components/common/LxInput.vue';
import {useI18n} from '../../../i18n';
import {useUserConfigStore} from '../../../stores/userConfigStore';
import {openDirectoryPicker, relaunchApp, revealFileInFolder, saveProfilePackageFile} from '../../../utils/platform';
import {useExecutionCleanup} from './useExecutionCleanup';
import {useStorageUsage} from './useStorageUsage';
import {ProfileAPI, type ProfileImportReport} from '../../../services/profile';
import {resolveUserFacingMessage} from '../../../services/interceptor';
import {isOk} from '../../../utils/api';
import {toast} from '../../../composables/useToast';

type DataSection = 'storage' | 'cleanup' | 'transfer';

const props = withDefaults(defineProps<{
  isDark?: boolean;
  section?: DataSection;
  hideSectionTabs?: boolean;
}>(), {
  hideSectionTabs: false,
});

const { t } = useI18n();

const emit = defineEmits<{
  (e: 'clearSessions'): void;
}>();

const { confirm } = useConfirm();
const userConfig = useUserConfigStore();
const cleanup = useExecutionCleanup();
const usage = useStorageUsage();

const isDark = computed(() => props.isDark === true);

/** 页内分栏：一屏只放一件事，标签本身就是这一块的标题。 */
const activeSection = ref<DataSection>(props.section ?? 'storage');
watch(() => props.section, (next) => {
  if (next) activeSection.value = next;
});
// 打开「数据清理」分栏才扫盘：一次遍历几百毫秒，其他分栏的用户不该等它。
watch(activeSection, (next) => {
  if (next === 'cleanup' && usage.report.value === null) void usage.load();
}, {immediate: true});
const sections = computed<{ key: DataSection; label: string }[]>(() => [
  { key: 'storage', label: t('settings.data.tabStorage') },
  { key: 'cleanup', label: t('settings.data.tabCleanup') },
  { key: 'transfer', label: t('settings.data.tabTransfer') },
]);

/** 面板样式常量：同一语义只定义一次，避免各处各写一套后漂移。 */
const tabBtn = 'rounded-lg px-2.5 py-1 text-xs transition cursor-pointer';
const sectionDesc = 'text-lx-fs-sm leading-relaxed text-lx-muted';
const rowTitle = 'text-lx-fs-md font-medium text-lx-secondary';
const rowDesc = 'mt-1 text-lx-fs-sm text-lx-muted';
const secondaryBtn = computed(() => [
  'shrink-0 rounded-full border px-3 py-1 text-xs transition cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed',
  isDark.value
    ? 'border-lx-border-strong text-lx-secondary hover:bg-lx-surface-hover'
    : 'border-lx-border-strong text-lx-secondary hover:bg-lx-canvas-subtle',
].join(' '));
const dangerBtn = 'shrink-0 rounded-full border border-lx-danger/40 px-3 py-1 text-xs text-lx-danger transition hover:bg-lx-danger-soft cursor-pointer disabled:opacity-50 disabled:cursor-not-allowed';

/** 正在搬迁的字段：搬迁要搬几十上百 MB，必须有反馈并挡住重复点击。 */
const busyField = ref<'' | 'dataDir' | 'skillDir'>('');
const isRestarting = ref(false);

/**
 * 选目录并落库。
 *
 * <p>只走 store 的 patch（组件禁直调 UserConfigAPI）：搬迁、路径归一、待重启标记
 * 都由后端负责，前端只管把用户选的路径交上去。</p>
 */
const changeDirectory = async (field: 'dataDir' | 'skillDir'): Promise<void> => {
  if (busyField.value || cleanup.busy.value) return;
  const picked = await openDirectoryPicker();
  // 取消选择，或运行在浏览器里（没有原生选择器）：什么都不做，也不伪造路径。
  if (!picked) return;
  busyField.value = field;
  const ok = await userConfig.patch(field, picked, { [field]: picked });
  if (!ok) {
    toast(
      field === 'dataDir' ? t('settings.data.errDataDirSave') : t('settings.data.errSkillDirSave'),
      'danger',
    );
  }
  busyField.value = '';
};

const openDirectory = async (path: string): Promise<void> => {
  if (!path || busyField.value || cleanup.busy.value) return;
  if (!await revealFileInFolder(path)) {
    toast(t('settings.data.errDirOpen'), 'danger');
  }
};

const restartNow = async (): Promise<void> => {
  if (isRestarting.value) return;
  isRestarting.value = true;
  const ok = await relaunchApp();
  if (!ok) {
    toast(t('settings.data.restartUnsupported'), 'danger');
    isRestarting.value = false;
  }
};

/** 资料迁移：口令在导出与导入两个方向共用，各自二次确认。 */
const fileInput = ref<HTMLInputElement | null>(null);
const profilePassword = ref('');
const profileFile = ref<File | null>(null);
const profileExportBusy = ref(false);
const profileImportBusy = ref(false);
/** 导入报告：备份路径与被清空字段必须让用户看见，否则他不知道能回退到哪。 */
const profileReport = ref<ProfileImportReport | null>(null);

const resetProfileFeedback = (): void => {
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
    toast(t('settings.data.profilePasswordCopied'), 'success');
  } catch {
    toast(t('settings.data.profilePasswordGenerated'), 'success');
  }
};

const requirePassword = (): boolean => {
  if (profilePassword.value.length >= 12 && profilePassword.value.trim().length > 0) return true;
  toast(t('settings.data.profilePasswordRequired'), 'danger');
  return false;
};

const PROFILE_MAGIC = 'LXPROFILE2';
const PROFILE_HEADER_MIN_LEN = 42;

/** 本地时间生成包文件名，避免东八区凌晨用 UTC 串少一天，并保留时分区分同日多次导出。 */
const buildProfileFileName = (now = new Date()): string => {
  const pad = (n: number): string => String(n).padStart(2, '0');
  const stamp = `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}-${pad(now.getHours())}${pad(now.getMinutes())}`;
  return `lingxi-profile-${stamp}.lxprofile`;
};

/** 正向校验密文包头，防止代理 HTML 或空响应被当成 .lxprofile 落盘。 */
const isValidProfilePackage = async (blob: Blob): Promise<boolean> => {
  if (blob.size <= PROFILE_HEADER_MIN_LEN) return false;
  return (await blob.slice(0, PROFILE_MAGIC.length).text()) === PROFILE_MAGIC;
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
      toast(errorMessage, 'danger');
      return;
    }
    if (!await isValidProfilePackage(blob)) {
      toast(t('settings.data.profileInvalidPackage'), 'danger');
      return;
    }
    const saved = await saveProfilePackageFile(blob, buildProfileFileName());
    if (saved.outcome === 'canceled') {
      return;
    }
    if (saved.outcome === 'failed') {
      toast(saved.error || t('settings.data.profileExportErr'), 'danger');
      return;
    }
    toast(t('settings.data.profileExportDone'), 'success');
  } catch (error) {
    toast(resolveUserFacingMessage(error, t('settings.data.profileExportErr')), 'danger');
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
    toast(t('settings.data.profileFileRequired'), 'danger');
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
      toast(res.errMsg || t('settings.data.profileImportErr'), 'danger');
      return;
    }
    profileReport.value = res.data;
    profileFile.value = null;
    profilePassword.value = '';
    // 导入会改写 settings.json（模型、个性化、工作目录归属性字段等）：
    // 全局配置的内存镜像必须立刻回读，否则设置页其它分栏仍然是导入前的旧值。
    await userConfig.load(true);
  } catch (error) {
    toast(resolveUserFacingMessage(error, t('settings.data.profileImportErr')), 'danger');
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
  <div class="text-lx-fs-md text-lx-secondary">
    <!-- 分栏：标签即标题，一屏只放一件事 -->
    <div v-if="!hideSectionTabs" role="tablist" class="flex items-center gap-1 border-b border-lx-border-faint pb-2">
      <button
        v-for="section in sections"
        :key="section.key"
        type="button"
        role="tab"
        :aria-selected="activeSection === section.key"
        :data-testid="`data-section-${section.key}`"
        :class="[tabBtn, activeSection === section.key
          ? 'bg-lx-surface-selected font-medium text-lx-primary'
          : 'text-lx-muted hover:bg-lx-surface-hover hover:text-lx-secondary']"
        @click="activeSection = section.key"
      >
        {{ section.label }}
      </button>
    </div>

    <!-- 存储目录：真能力（改了会搬迁现有内容） -->
    <section v-show="activeSection === 'storage'" role="tabpanel" :class="hideSectionTabs ? '' : 'pt-4'">
      <p :class="sectionDesc">{{ t('settings.data.storageDesc') }}</p>
      <div class="mt-2 divide-y divide-lx-border-faint">
        <!-- 数据目录 -->
        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <p :class="rowTitle">{{ t('settings.data.dataDirLabel') }}</p>
            <p :class="rowDesc">{{ t('settings.data.dataDirDesc') }}</p>
            <p class="mt-1 truncate font-mono text-lx-fs-sm text-lx-tertiary" :title="userConfig.dataDir">
              {{ userConfig.dataDir || '—' }}
            </p>
          </div>
          <div class="flex shrink-0 gap-1.5">
            <button
              type="button"
              :disabled="busyField !== '' || cleanup.busy.value"
              @click="changeDirectory('dataDir')"
              :class="secondaryBtn"
            >
              {{ busyField === 'dataDir' ? t('settings.data.migrating') : t('settings.data.change') }}
            </button>
            <button
              type="button"
              data-testid="open-data-dir"
              :disabled="!userConfig.dataDir || busyField !== '' || cleanup.busy.value"
              @click="openDirectory(userConfig.dataDir)"
              :class="secondaryBtn"
            >
              {{ t('contextMenu.revealLocalFile') }}
            </button>
          </div>
        </div>

        <!-- 技能目录 -->
        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <p :class="rowTitle">{{ t('settings.data.skillDirLabel') }}</p>
            <p :class="rowDesc">{{ t('settings.data.skillDirDesc') }}</p>
            <p class="mt-1 truncate font-mono text-lx-fs-sm text-lx-tertiary" :title="userConfig.skillDir">
              {{ userConfig.skillDir || t('settings.data.skillDisabled') }}
            </p>
          </div>
          <div class="flex shrink-0 gap-1.5">
            <button
              type="button"
              :disabled="busyField !== '' || cleanup.busy.value"
              @click="changeDirectory('skillDir')"
              :class="secondaryBtn"
            >
              {{ busyField === 'skillDir' ? t('settings.data.migrating') : t('settings.data.change') }}
            </button>
            <button
              type="button"
              data-testid="open-skill-dir"
              :disabled="!userConfig.skillDir || busyField !== '' || cleanup.busy.value"
              @click="openDirectory(userConfig.skillDir)"
              :class="secondaryBtn"
            >
              {{ t('contextMenu.revealLocalFile') }}
            </button>
          </div>
        </div>
      </div>

      <!-- 待重启：进程还握着旧目录，此时继续对话写进去的数据不在新目录的副本里 -->
      <div
        v-if="userConfig.dataDirRestartRequired"
        class="mt-3 space-y-2 rounded-lg border p-3"
        :class="isDark ? 'border-lx-warning/30 bg-lx-warning-soft' : 'border-lx-warning-soft bg-lx-warning-soft'"
      >
        <p class="text-lx-fs-md font-semibold text-lx-warning">
          {{ t('settings.data.restartTitle') }}
        </p>
        <p class="text-lx-fs-sm leading-snug text-lx-warning/90">
          {{ t('settings.data.restartDesc') }}
        </p>
        <button
          type="button"
          :disabled="isRestarting"
          @click="restartNow"
          class="rounded-full bg-lx-warning px-3 py-1 text-xs font-medium text-lx-on-accent transition hover:bg-lx-warning-hover cursor-pointer disabled:opacity-60 disabled:cursor-not-allowed"
        >
          {{ isRestarting ? t('settings.data.restarting') : t('settings.data.restartNow') }}
        </button>
      </div>
    </section>

    <!-- 数据清理：可清理条数是这一块的结论，提为行标题 -->
    <section v-show="activeSection === 'cleanup'" role="tabpanel" class="pt-4" data-testid="execution-cleanup">
      <p :class="sectionDesc">{{ cleanup.copy.value.description }}</p>
      <div class="mt-2 divide-y divide-lx-border-faint">
        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <p v-if="cleanup.count.value !== null" :class="rowTitle" aria-live="polite">
              {{ cleanup.copy.value.count(cleanup.count.value) }}
            </p>
            <p v-if="cleanup.count.value === '0' && cleanup.filesNeedScan.value"
              class="text-lx-fs-sm text-lx-muted" aria-live="polite">
              {{ cleanup.copy.value.filesPending }}
            </p>
            <p v-if="cleanup.expiredRecordCount.value !== null && cleanup.expiredRecordCount.value !== '0'"
              class="text-lx-fs-sm text-lx-muted" aria-live="polite">
              {{ cleanup.copy.value.recordsPending(cleanup.expiredRecordCount.value) }}
            </p>
            <div v-if="cleanup.busy.value && cleanup.count.value === null" role="status" aria-busy="true" class="py-0.5">
              <div class="lx-skeleton h-4 w-44" aria-hidden="true" />
              <span class="sr-only">{{ cleanup.copy.value.loading }}</span>
            </div>
          </div>
          <div class="flex shrink-0 gap-1.5">
            <button type="button" :disabled="cleanup.busy.value || busyField !== ''"
              @click="cleanup.load" data-testid="execution-cleanup-refresh" :class="secondaryBtn">
              {{ cleanup.copy.value.refresh }}
            </button>
            <button type="button" :disabled="!cleanup.canClean.value || busyField !== '' || userConfig.dataDirRestartRequired"
              @click="cleanup.cleanup" data-testid="execution-cleanup-run" :class="secondaryBtn">
              {{ cleanup.busy.value && cleanup.count.value !== null ? cleanup.copy.value.cleaning : cleanup.copy.value.action }}
            </button>
          </div>
        </div>
      </div>

      <!-- 占用构成：柱状宽度就是占合计的比例，只报文件系统口径（库内拆不出分类占用） -->
      <div class="mt-6 border-t border-lx-border-faint pt-4" data-testid="storage-usage">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <p :class="rowTitle">{{ usage.copy.value.title }}</p>
            <p :class="rowDesc">{{ usage.copy.value.description }}</p>
          </div>
          <button
            type="button"
            data-testid="storage-usage-refresh"
            :disabled="usage.busy.value || busyField !== '' || userConfig.dataDirRestartRequired"
            @click="usage.load"
            :class="secondaryBtn"
          >
            {{ usage.copy.value.refresh }}
          </button>
        </div>

        <div v-if="usage.report.value" class="mt-3 space-y-2" data-testid="storage-usage-chart">
          <div
            v-for="row in usage.rows.value"
            :key="row.key"
            :data-testid="`storage-usage-row-${row.key}`"
          >
            <div class="flex items-baseline justify-between gap-2">
              <span class="text-lx-fs-sm text-lx-secondary">{{ row.label }}</span>
              <span class="text-lx-fs-sm tabular-nums text-lx-muted">{{ row.size }} · {{ row.percent }}</span>
            </div>
            <div class="mt-1 h-1.5 w-full overflow-hidden rounded-full bg-lx-canvas-subtle">
              <div class="h-full rounded-full bg-lx-accent" :style="{width: `${row.width}%`}" />
            </div>
          </div>
          <p class="text-lx-fs-sm text-lx-muted" aria-live="polite">
            {{ usage.copy.value.total(usage.totalText.value) }}
          </p>
          <p v-if="usage.report.value.partial" class="text-lx-fs-sm text-lx-warning" aria-live="polite">
            {{ usage.copy.value.partial }}
          </p>
        </div>
        <div v-else-if="usage.busy.value" role="status" aria-busy="true" class="mt-3">
          <div class="lx-skeleton h-4 w-full" aria-hidden="true" />
          <span class="sr-only">{{ usage.copy.value.loading }}</span>
        </div>
      </div>

      <!-- 删除所有对话：真实能力（清空全部会话），保留并带二次确认 -->
      <div class="mt-6 border-t border-lx-danger/20 pt-4">
        <div class="flex items-start justify-between gap-4">
          <div class="min-w-0">
            <p class="text-lx-fs-md font-semibold text-lx-danger">{{ t('settings.data.clearAll') }}</p>
            <p :class="rowDesc">{{ t('settings.data.clearAllDesc') }}</p>
          </div>
          <button type="button" @click="handleClearSessions" :class="dangerBtn">
            {{ t('settings.data.action') }}
          </button>
        </div>
      </div>
    </section>

    <!-- 资料迁移：配置包可以带走私有身份资产，导入是整包覆盖，危险要先说清 -->
    <section v-show="activeSection === 'transfer'" role="tabpanel" class="pt-4" data-testid="profile-transfer">
      <p :class="sectionDesc">{{ t('settings.data.profileDesc') }}</p>

      <div class="mt-2 divide-y divide-lx-border-faint">
        <!-- 口令：导出与导入共用；显示/生成收进控件内，右侧不再堆三件套 -->
        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <label :class="rowTitle" for="profile-password">{{ t('settings.data.profilePasswordLabel') }}</label>
            <p :class="rowDesc">{{ t('settings.data.profilePasswordDesc') }}</p>
          </div>
          <div class="flex h-7 w-[268px] shrink-0 items-center gap-1 rounded-full border border-lx-border-strong pl-3 pr-1.5">
            <LxInput
              id="profile-password"
              v-model="profilePassword"
              :type="profilePasswordVisible ? 'text' : 'password'"
              autocomplete="new-password"
              :placeholder="t('settings.data.profilePasswordPlaceholder')"
              data-testid="profile-password"
              variant="plain"
              class="min-w-0 flex-1 font-mono text-lx-fs-md text-lx-secondary placeholder:font-sans"
            />
            <button
              type="button"
              @click="togglePasswordVisible"
              data-testid="profile-password-toggle"
              class="shrink-0 rounded-full px-1.5 py-1 text-xs text-lx-muted transition hover:text-lx-secondary cursor-pointer"
            >
              {{ profilePasswordVisible ? t('settings.data.profilePasswordHide') : t('settings.data.profilePasswordReveal') }}
            </button>
            <button
              type="button"
              @click="generatePassword"
              data-testid="profile-password-generate"
              class="shrink-0 rounded-full px-1.5 py-1 text-xs text-lx-muted transition hover:text-lx-secondary cursor-pointer"
            >
              {{ t('settings.data.profilePasswordGenerate') }}
            </button>
          </div>
        </div>

        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <p :class="rowTitle">{{ t('settings.data.profileExportLabel') }}</p>
            <p :class="rowDesc">{{ t('settings.data.profileExportDesc') }}</p>
          </div>
          <button
            type="button"
            :disabled="profileExportBusy"
            @click="exportPackage"
            data-testid="profile-export"
            :class="secondaryBtn"
          >
            {{ profileExportBusy ? t('settings.data.profileExporting') : t('settings.data.profileExportAction') }}
          </button>
        </div>

        <div class="flex items-start justify-between gap-4 py-3">
          <div class="min-w-0">
            <p :class="rowTitle">{{ t('settings.data.profileImportLabel') }}</p>
            <p class="mt-1 truncate text-lx-fs-sm text-lx-muted" :title="profileFile ? profileFile.name : ''">
              {{ profileFile ? profileFile.name : t('settings.data.profileImportDesc') }}
            </p>
          </div>
          <div class="flex shrink-0 gap-1.5">
            <button
              type="button"
              :disabled="profileImportBusy"
              @click="pickImportFile"
              data-testid="profile-import-pick"
              :class="secondaryBtn"
            >
              {{ profileFile ? t('settings.data.profileImportReselect') : t('settings.data.profileImportAction') }}
            </button>
            <button
              type="button"
              :disabled="profileImportBusy || !profileFile"
              @click="importPackage"
              data-testid="profile-import-run"
              :class="dangerBtn"
            >
              {{ profileImportBusy ? t('settings.data.profileImporting') : t('settings.data.profileImportRun') }}
            </button>
          </div>
        </div>
      </div>
      <input ref="fileInput" type="file" accept=".lxprofile" class="hidden" @change="onFilePicked" />

      <div v-if="profileReport" class="mt-2 space-y-1.5 rounded-lg border border-lx-border-faint p-3" data-testid="profile-report">
        <p class="text-lx-fs-md text-lx-secondary">
          {{ t('settings.data.profileImportDone', { count: String(Object.keys(profileReport.applied).length) }) }}
        </p>
        <p class="truncate text-lx-fs-sm text-lx-tertiary" :title="profileReport.backupDir">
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
            class="shrink-0 rounded-full bg-lx-warning px-3 py-1 text-xs font-medium text-lx-on-accent transition hover:bg-lx-warning-hover cursor-pointer disabled:opacity-60 disabled:cursor-not-allowed"
          >
            {{ isRestarting ? t('settings.data.restarting') : t('settings.data.restartNow') }}
          </button>
        </div>
      </div>
    </section>
  </div>
</template>
