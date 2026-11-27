<script setup lang='ts'>
import {computed, onMounted, ref} from 'vue';
import {useRouter} from 'vue-router';
import SlotOutlet from '../../extensions/slots/SlotOutlet.vue';
import {ModelAPI} from '../../services/api';
import {useTheme} from '../../composables/useTheme';
import type {ModelConfigVO} from '../../types/chat';
import {isOk, toPositiveInt} from '../../utils/api';
import {t} from '../../i18n';

const router = useRouter();

// 主题：接入全局共享主题状态（与登录页/聊天页共用偏好）
const { isDark, toggleTheme } = useTheme();

const records = ref<ModelConfigVO[]>([]);
const current = ref(1);
const pageSize = ref(10);
const total = ref(0);
const loading = ref(false);
const errorMsg = ref('');
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / pageSize.value)));

const toast = ref('');
const toastType = ref<'success' | 'error'>('success');
let toastTimer: number | undefined;
const showToast = (text: string, type: 'success' | 'error' = 'success') => {
  toast.value = text;
  toastType.value = type;
  if (toastTimer) window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => {
    toast.value = '';
  }, 2500);
};
const load = async () => {
  loading.value = true;
  errorMsg.value = '';
  try {
    const res = await ModelAPI.list(current.value, pageSize.value);
    if (isOk(res.code)) {
      records.value = res.data?.records ?? [];
      // 分页字段解析失败时保持原值，不再二次 `|| 默认值` 兜底
      current.value = toPositiveInt(res.data?.current, current.value);
      pageSize.value = toPositiveInt(res.data?.pageSize, pageSize.value);
      total.value = toPositiveInt(res.data?.total, 0);
    } else {
            errorMsg.value = t('model.loadFailed');
    }
  } catch (err) {
    console.error('[ModelListView] 加载模型列表失败:', err);
    errorMsg.value = t('model.loadFailed');
  } finally {
    loading.value = false;
  }
};
const goPrev = () => {
  if (current.value > 1) {
    current.value -= 1;
    load();
  }
};
const goNext = () => {
  if (current.value < totalPages.value) {
    current.value += 1;
    load();
  }
};

const rootClass = computed(() => [
  'min-h-dvh w-full font-sans',
  isDark.value ? 'bg-lx-panel-surface-strong text-lx-primary-soft' : 'bg-lx-canvas-subtle text-lx-primary',
]);
const headerClass = computed(() => [
  'sticky top-0 z-20 h-14 px-4 flex items-center justify-between border-b backdrop-blur select-none',
  isDark.value ? 'bg-lx-panel-surface-strong/90 border-lx-panel-border' : 'bg-lx-surface-hover border-lx-border',
]);
const themeBtnClass = computed(() => [
  'p-2 rounded-xl border transition',
  isDark.value ? 'bg-lx-panel-surface border-lx-panel-border text-lx-warning hover:bg-lx-panel-hover' : 'bg-lx-canvas-subtle border-lx-border text-lx-tertiary hover:bg-lx-surface-sunken',
]);
const mutedText = computed(() => (isDark.value ? 'text-xs text-lx-muted' : 'text-xs text-lx-faint'));
const theadClass = computed(() => (isDark.value ? 'bg-lx-panel-surface text-lx-faint' : 'bg-lx-surface-sunken text-lx-muted'));
const btnClass = computed(() => [
  'px-3 py-1.5 rounded-lg text-xs border transition disabled:opacity-40 disabled:cursor-not-allowed',
  isDark.value ? 'border-lx-panel-border text-lx-tertiary hover:bg-lx-surface-hover' : 'border-lx-border-strong text-lx-tertiary hover:bg-lx-surface-hover',
]);
const cardClass = computed(() => ['rounded-2xl border overflow-hidden', isDark.value ? 'border-lx-panel-border' : 'border-lx-border']);
const rowClass = computed(() => ['border-t', isDark.value ? 'border-lx-panel-border hover:bg-lx-panel-hover' : 'border-lx-border-faint hover:bg-lx-canvas-subtle']);
const modalClass = computed(() => [
  'relative z-50 w-full rounded-2xl border p-5 shadow-2xl',
  isDark.value ? 'bg-lx-panel-surface border-lx-panel-border text-lx-secondary' : 'bg-lx-surface border-lx-border text-lx-primary-soft',
]);
const delCardClass = computed(() => [...modalClass.value, 'max-w-sm']);
const toastClass = computed(() => [
  'fixed bottom-6 left-1/2 -translate-x-1/2 z-50 px-4 py-2 rounded-xl text-xs shadow-lg',
  toastType.value === 'success' ? 'bg-lx-success text-lx-on-accent' : 'bg-lx-danger text-lx-on-accent',
]);

// 新增 / 更新分别跳转到独立路由页面
const goAdd = () => router.push('/models/new');
const goEdit = (id: number | string) => router.push(`/models/${id}/edit`);

const deletingId = ref<number | string | null>(null);
const askDelete = (id: number | string) => {
  deletingId.value = id;
};
const cancelDelete = () => {
  deletingId.value = null;
};
const confirmDelete = async () => {
  if (deletingId.value === null) return;
  const id = deletingId.value;
  try {
    const res = await ModelAPI.deleteById(id);
    if (isOk(res.code)) {
      deletingId.value = null;
            showToast(t('model.deleteSuccess'));
      if (records.value.length === 1 && current.value > 1) current.value -= 1;
      await load();
    } else {
      showToast(t('model.deleteFailed'), 'error');
      deletingId.value = null;
    }
  } catch {
    showToast(t('model.deleteFailed'), 'error');
    deletingId.value = null;
  }
};
const goBack = () => router.push('/');

onMounted(load);
</script>

<template>
  <SlotOutlet name="model.list.view" kind="single" :owner="{ isDark, total }">
    <div :class='rootClass'>
    <header :class='headerClass'>
      <div class='flex items-center gap-3'>
                <button @click='goBack' :class='btnClass'>{{ t('model.backToChat') }}</button>
        <h1 class='text-sm font-bold tracking-wide'>{{ t('model.title') }}</h1>
      </div>
      <button @click='toggleTheme' :class='themeBtnClass'>{{ isDark ? '☀️' : '🌙' }}</button>
    </header>

    <main class='max-w-5xl mx-auto px-4 py-6'>
      <div class='flex items-center justify-between mb-4'>
                <div :class='mutedText'>{{ t('model.totalConfigs', { count: total }) }}</div>
        <div class='flex items-center gap-2'>
          <button @click='load' :class='btnClass'>{{ t('common.refresh') }}</button>
          <button @click='goAdd' class='px-3 py-1.5 rounded-lg text-xs font-semibold bg-lx-accent hover:bg-lx-accent-hover text-lx-on-accent transition'>{{ t('model.add') }}</button>
        </div>
      </div>

      <p v-if='errorMsg' class='mb-3 text-xs text-lx-danger'>{{ errorMsg }}</p>

      <div :class='cardClass'>
        <table class='w-full text-sm'>
          <thead :class='theadClass'>
            <tr>
              <th class='text-left px-4 py-3 font-medium w-16'>ID</th>
                            <th class='text-left px-4 py-3 font-medium'>{{ t('model.colName') }}</th>
              <th class='text-left px-4 py-3 font-medium'>Base URL</th>
              <th class='text-left px-4 py-3 font-medium'>API Key</th>
              <th class='text-right px-4 py-3 font-medium w-24'>{{ t('model.colActions') }}</th>
            </tr>
          </thead>
          <tbody>
                        <template v-if='loading'>
                          <tr v-for='row in 4' :key='row' :class='rowClass' aria-busy='true'>
                            <td class='px-4 py-3'><div class='lx-skeleton h-3.5 w-8' aria-hidden='true' /><span v-if='row === 1' class='sr-only'>{{ t('common.loading') }}</span></td>
                            <td class='px-4 py-3'><div class='lx-skeleton h-3.5 w-32' aria-hidden='true' /></td>
                            <td class='px-4 py-3'><div class='lx-skeleton h-3.5 w-48' aria-hidden='true' /></td>
                            <td class='px-4 py-3'><div class='lx-skeleton h-5 w-16 rounded-full' aria-hidden='true' /></td>
                            <td class='px-4 py-3'><div class='ml-auto lx-skeleton h-6 w-20' aria-hidden='true' /></td>
                          </tr>
                        </template>
            <tr v-else-if='!records.length'><td :colspan='5' class='px-4 py-8 text-center text-xs opacity-60'>{{ t('common.noData') }}</td></tr>
            <tr v-for='row in records' :key='row.id' :class='rowClass'>
              <td class='px-4 py-3 opacity-70'>{{ row.id }}</td>
              <td class='px-4 py-3 font-medium'>{{ row.modelName }}</td>
              <td class='px-4 py-3 text-xs break-all opacity-90'>{{ row.baseUrl }}</td>
              <td class='px-4 py-3 text-xs'>
                                <span v-if='row.credentialConfigured' class='inline-flex items-center px-2 py-0.5 rounded-full bg-lx-success/10 text-lx-success font-medium'>{{ t('model.configured') }}</span>
                <span v-else class='inline-flex items-center px-2 py-0.5 rounded-full bg-lx-surface-active/10 text-lx-muted'>{{ t('model.notConfigured') }}</span>
              </td>
              <td class='px-4 py-3 text-right'>
                <div class='flex items-center justify-end gap-2'>
                                    <button @click='goEdit(row.id!)' :class='btnClass'>{{ t('common.edit') }}</button>
                  <button @click='askDelete(row.id!)' class='px-2.5 py-1 rounded-lg text-xs border border-lx-danger/40 text-lx-danger hover:bg-lx-danger/10 transition'>{{ t('common.remove') }}</button>
                </div>
              </td>
            </tr>
          </tbody>
        </table>
      </div>

      <div class='flex items-center justify-between mt-4'>
                <div :class='mutedText'>{{ t('model.page', { current, total: totalPages }) }}</div>
        <div class='flex gap-2'>
          <button :disabled='current <= 1' @click='goPrev' :class='btnClass'>{{ t('model.prevPage') }}</button>
          <button :disabled='current >= totalPages' @click='goNext' :class='btnClass'>{{ t('model.nextPage') }}</button>
        </div>
      </div>
    </main>

    <div v-if='deletingId !== null' class='fixed inset-0 z-40 flex items-center justify-center p-4'>
      <div class='absolute inset-0 bg-lx-surface-hover' @click='cancelDelete'></div>
      <div :class='delCardClass'>
                <h3 class='text-sm font-bold mb-2'>{{ t('model.confirmDeleteTitle') }}</h3>
        <p :class='mutedText'>{{ t('model.confirmDeleteContent') }}</p>
        <div class='flex justify-end gap-2 mt-5'>
          <button @click='cancelDelete' :class='btnClass'>{{ t('common.cancel') }}</button>
          <button @click='confirmDelete' class='px-3 py-1.5 rounded-lg text-xs font-semibold bg-lx-danger hover:bg-lx-danger-hover text-lx-on-accent transition'>{{ t('common.remove') }}</button>
        </div>
      </div>
    </div>

    <div v-if='toast' :class='toastClass'>{{ toast }}</div>
  </div>
  </SlotOutlet>
</template>
