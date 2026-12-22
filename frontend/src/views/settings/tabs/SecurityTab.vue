<script setup lang="ts">
import {computed, reactive, ref} from 'vue';
import type {SecurityAction, SecurityCategory, SecurityRule, SecurityRuleView} from '../../../services/securityRules';
import {SecurityRulesAPI} from '../../../services/securityRules';
import {isOk} from '../../../utils/api';
import {useI18n} from '../../../i18n';
import type {AgentPermissionMode} from '../../../types/chat';
import SettingsSelect from '../../../components/common/SettingsSelect.vue';
import {useSecurityCopy} from './securityCopy';
import {useSandboxSettings} from './useSandboxSettings';
import LxInput from '../../../components/common/LxInput.vue';
import {toast} from '../../../composables/useToast';

const emit = defineEmits<{ (e: 'modelUpdated'): void }>();
const copy = useSecurityCopy();
const { t } = useI18n();
const {
  sandboxState,
  isSavingEnv,
  setSandboxEnabled,
  permissionMode,
  permissionModeOptions,
  permissionModeImpact,
  handleSelectPermissionMode,
} = useSandboxSettings(() => emit('modelUpdated'));

/* 首层是策略清单，第二层才是某一类规则的编辑器 */
const view = ref<'list' | SecurityCategory>('list');
const category = ref<SecurityCategory>('files');
const tables = reactive<Partial<Record<SecurityCategory, SecurityRuleView>>>({});
const dirty = reactive<Partial<Record<SecurityCategory, boolean>>>({});
/* 初值就是 true：首帧直接铺骨架，否则 onMounted 之前会先闪一帧空卡片再切到骨架 */
const busy = ref(true);
const error = ref('');
const pattern = ref('');
const matchType = ref<'PROGRAM' | 'PREFIX'>('PREFIX');
const showScope = ref(false);
const current = computed(() => tables[category.value]);
const categories: SecurityCategory[] = ['files', 'terminal', 'net'];
const categoryDesc = { files: 'filesDesc', terminal: 'terminalDesc', net: 'netDesc' } as const;
const hint = computed(() => copy.value[category.value === 'files' ? 'fileHint' : category.value === 'terminal' ? 'terminalHint' : 'netHint']);
const activeHint = computed(() => copy.value[category.value === 'files' ? 'fileActive' : category.value === 'terminal' ? 'terminalActive' : 'mcpScope']);
const sandboxStateLabel = computed(() => copy.value[sandboxState.value === 'ON' ? 'sandboxOn' : sandboxState.value === 'OFF' ? 'sandboxOff' : 'sandboxUnset']);

/* 刚添加的规则：入列时闪一次高亮。用对象本身标记，规则不入库任何前端私有字段；
   离开分类时清空，否则整列表重挂会让旧标记的某一行又闪一次。 */
const freshRule = ref<SecurityRule | null>(null);
/* 规则对象到渲染 key 的映射：列表增删要靠真实身份重排，否则 index 复用的节点不会播入场动画。
   用 WeakMap 而不是给规则加 id 字段 —— 规则会被原样提交给后端。 */
const ruleKeys = new WeakMap<SecurityRule, number>();
let keySeed = 0;
function resolveRuleKey(rule: SecurityRule): number {
  const existing = ruleKeys.get(rule);
  if (existing !== undefined) return existing;
  keySeed += 1; ruleKeys.set(rule, keySeed);
  return keySeed;
}

/* 卡片 / 控件 / 按钮：统一两层表面（canvas → surface），避免多层半透明灰叠加发闷 */
const panel = 'rounded-2xl border border-lx-border bg-lx-surface p-4 shadow-[0_1px_2px_rgba(0,0,0,0.03)] dark:shadow-none';
const button = 'rounded-full border border-lx-border-strong bg-lx-surface px-3 py-1 text-xs font-medium text-lx-secondary transition cursor-pointer hover:bg-lx-canvas-subtle hover:text-lx-primary active:scale-[0.98] dark:hover:bg-lx-surface-hover disabled:opacity-40 disabled:cursor-not-allowed disabled:active:scale-100';
const primary = 'rounded-full bg-lx-accent px-3.5 py-1.5 text-xs font-medium text-lx-on-accent transition cursor-pointer hover:bg-lx-accent-hover active:scale-[0.98] disabled:opacity-35 disabled:cursor-not-allowed disabled:active:scale-100';
const backButton = 'grid h-7 w-7 shrink-0 place-items-center rounded-lg border border-lx-border bg-lx-surface text-lx-muted transition-colors cursor-pointer hover:border-lx-border-strong hover:bg-lx-canvas-subtle hover:text-lx-primary dark:hover:bg-lx-surface-hover';
const iconButton = 'grid h-7 w-7 shrink-0 place-items-center rounded-lg text-lx-faint transition-colors cursor-pointer hover:bg-lx-surface-hover hover:text-lx-primary disabled:opacity-25 disabled:cursor-not-allowed disabled:hover:bg-transparent';
const stateChip = 'shrink-0 rounded-full border px-2 py-0.5 text-lx-fs-xs font-medium';
function label(action: SecurityAction) { return copy.value[action === 'ALLOW' ? 'allow' : action === 'ASK' ? 'ask' : 'deny']; }
function actionTextTone(action: string | null | undefined): string {
  if (action === 'DENY') return 'text-lx-danger';
  if (action === 'ASK') return 'text-lx-warning';
  return 'text-lx-success';
}
function validate(table: SecurityRuleView | undefined, selected: SecurityCategory): asserts table is SecurityRuleView {
  if (!table || !['NATIVE_NEXT_WORKSPACE', 'IMMEDIATE', 'OUTBOUND_OPEN'].includes(table.activation) || table.category !== selected || typeof table.revision !== 'string' || !/^(0|[1-9]\d*)$/.test(table.revision)
    || !Array.isArray(table.rules) || !Array.isArray(table.supportedActions) || !table.supportedActions.length
    || table.supportedActions.some(action => !['ALLOW', 'ASK', 'DENY'].includes(action))
    || table.rules.some(rule => typeof rule.pattern !== 'string' || typeof rule.enabled !== 'boolean')) throw new Error(copy.value.contractError);
}
async function load(selected = category.value) {
  busy.value = true; error.value = '';
  try {
    const response = await SecurityRulesAPI.current(selected);
    if (!isOk(response.code)) throw new Error(copy.value.loadError);
    validate(response.data, selected); tables[selected] = response.data; dirty[selected] = false;
  } catch { error.value = copy.value.loadError; }
  finally { busy.value = false; }
}
async function open(selected: SecurityCategory) {
  if (busy.value) return;
  category.value = selected; view.value = selected;
  pattern.value = ''; error.value = ''; freshRule.value = null;
  if (!tables[selected]) await load(selected);
}
function back() {
  if (busy.value) return;
  view.value = 'list'; error.value = '';
}
function change() { dirty[category.value] = true; }
function changeFile(rule: SecurityRule) { rule.write = rule.read; rule.delete = rule.read; change(); }
function setAccess(rule: SecurityRule, value: string) { rule.read = value as SecurityAction; changeFile(rule); }
function setAction(rule: SecurityRule, value: string) { rule.action = value as SecurityAction; change(); }
/* 下拉回传的是字符串，收窄成联合类型这件事放在这里做，模板里不写类型断言 */
function selectMatchType(value: string) { matchType.value = value === 'PROGRAM' ? 'PROGRAM' : 'PREFIX'; }
function selectPermissionMode(value: string) { void handleSelectPermissionMode(value as AgentPermissionMode); }
function add() {
  if (!pattern.value.trim()) { toast(copy.value.invalidPattern, 'danger'); return; }
  if (!current.value || category.value === 'net') return;
  const file = category.value === 'files';
  const rule: SecurityRule = { pattern: pattern.value.trim(), matchType: file ? 'PATH' : matchType.value,
    read: file ? 'DENY' : null, write: file ? 'DENY' : null, delete: file ? 'DENY' : null,
    action: file ? null : 'ASK', enabled: true, preset: null };
  current.value.rules.unshift(rule); freshRule.value = rule;
  pattern.value = ''; change(); toast(copy.value.added, 'success');
}
function move(index: number, direction: number) {
  const rules = current.value?.rules;
  if (!rules || !rules[index] || !rules[index + direction]) return;
  const removed = rules.splice(index, 1)[0]!; rules.splice(index + direction, 0, removed); change();
}
function remove(index: number) { current.value?.rules.splice(index, 1); change(); }
async function reset() {
  if (!current.value || category.value === 'net') return;
  busy.value = true;
  try {
    const response = await SecurityRulesAPI.defaults(category.value);
    if (!isOk(response.code) || !Array.isArray(response.data)) throw new Error(copy.value.resetError);
    current.value.rules = response.data; freshRule.value = null; change();
  } catch { toast(copy.value.resetError, 'danger'); }
  finally { busy.value = false; }
}
async function save() {
  const table = current.value; const selected = category.value;
  if (!table || !dirty[selected]) return;
  busy.value = true;
  try {
    const response = await SecurityRulesAPI.save(selected, table.revision, table.rules);
    if (!isOk(response.code)) throw new Error(copy.value.saveError);
    validate(response.data, selected); tables[selected] = response.data; freshRule.value = null;
    dirty[selected] = false; toast(copy.value.saved, 'success');
  } catch { toast(copy.value.saveError, 'danger'); }
  finally { busy.value = false; }
}
void load();
</script>
<template>
  <div class="h-full min-h-0 flex flex-col gap-3.5 min-w-0 text-lx-primary-soft" data-testid="security-center">
    <!-- 第一层：策略清单。沙箱总开关决定 AI 是否跑在隔离环境里，其余三类各自进第二层编辑。 -->
    <div v-if="view === 'list'" class="flex-1 min-h-0 overflow-y-auto overscroll-contain space-y-4 pr-1 pb-2 [scrollbar-gutter:stable]">
      <section :class="[panel, 'sec-rise']">
        <div class="flex items-start justify-between gap-3">
          <div class="flex min-w-0 flex-col">
            <span class="flex items-center gap-1.5 text-xs font-medium text-lx-primary">
              {{ copy.sandboxTitle }}
              <button type="button" class="sec-info" :aria-label="copy.scope" :aria-expanded="showScope" @click="showScope = !showScope">
                <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M11.25 11.25l.041-.02a.75.75 0 011.063.852l-.708 2.836a.75.75 0 001.063.853l.041-.021M21 12a9 9 0 11-18 0 9 9 0 0118 0zm-9-3.75h.008v.008H12V8.25z" /></svg>
              </button>
            </span>
            <span class="mt-0.5 text-lx-fs-sm leading-snug text-lx-muted">{{ copy.sandboxDesc }}</span>
          </div>
          <div class="flex shrink-0 items-center gap-2">
            <span :class="[stateChip, sandboxState === 'ON'
              ? 'border-lx-success/25 bg-lx-success-soft text-lx-success'
              : sandboxState === 'OFF'
                ? 'border-lx-border bg-lx-surface-sunken text-lx-muted'
                : 'border-lx-warning/25 bg-lx-warning-soft text-lx-warning']" data-testid="security-sandbox-state">{{ sandboxStateLabel }}</span>
            <button type="button" role="switch" :aria-checked="sandboxState === 'ON'" :aria-label="copy.sandboxTitle" :disabled="isSavingEnv"
              :class="['sec-switch', sandboxState === 'ON' ? 'is-on' : '']" data-testid="security-sandbox-toggle" @click="setSandboxEnabled(sandboxState !== 'ON')">
              <span class="sec-switch__knob" />
            </button>
          </div>
        </div>

        <div v-if="showScope" class="sec-rise mt-3 rounded-xl border border-lx-border-subtle bg-lx-canvas-subtle p-3">
          <p class="text-lx-fs-sm font-medium text-lx-secondary">{{ copy.scope }}</p>
          <p class="mt-1 text-lx-fs-sm leading-5 text-lx-muted">{{ copy.fileLimits }}</p>
        </div>
      </section>

      <!-- 三个入口行：标题 + 一句说明 + 箭头 -->
      <div class="sec-rise overflow-hidden rounded-2xl border border-lx-border bg-lx-surface divide-y divide-lx-border-faint shadow-[0_1px_2px_rgba(0,0,0,0.03)] dark:shadow-none" :style="{ '--sec-delay': '60ms' }">
        <button v-for="item in categories" :key="item" type="button" :data-testid="`security-tab-${item}`" @click="open(item)"
          class="sec-nav flex w-full items-center justify-between gap-3 px-4 py-3.5 text-left transition-colors cursor-pointer hover:bg-lx-canvas-subtle dark:hover:bg-lx-surface-hover">
          <span class="flex min-w-0 flex-col">
            <span class="text-xs font-medium text-lx-primary">{{ copy[item] }}</span>
            <span class="mt-0.5 text-lx-fs-sm leading-snug text-lx-muted">{{ copy[categoryDesc[item]] }}</span>
          </span>
          <svg class="sec-nav-chevron h-3.5 w-3.5 shrink-0 text-lx-faint" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M8.25 4.5l7.5 7.5-7.5 7.5" /></svg>
        </button>
      </div>
    </div>

    <!-- 第二层：某一类策略的编辑器（视口固定，规则列表独立滚动，底栏常驻不遮挡内容） -->
    <template v-else>
      <div class="sec-rise shrink-0 flex items-center justify-between gap-2">
        <div class="flex min-w-0 items-center gap-2.5">
          <button type="button" :class="backButton" :aria-label="copy.back" data-testid="security-back" @click="back">
            <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2" d="M15.75 19.5L8.25 12l7.5-7.5" /></svg>
          </button>
          <h4 class="truncate text-sm font-semibold text-lx-primary">{{ copy[category] }}</h4>
        </div>
        <button v-if="category !== 'net' && current" type="button" :class="button" :disabled="busy" @click="reset" data-testid="security-reset">{{ copy.defaults }}</button>
      </div>
      <p class="sec-rise shrink-0 text-lx-fs-sm leading-5 text-lx-muted" :style="{ '--sec-delay': '40ms' }">{{ hint }}</p>

      <!-- 统一权限档位策略：同时控制命令审批与工作区边界（全局设置，管全部会话） -->
      <section v-if="category === 'files' || category === 'terminal'" :class="[panel, 'sec-rise shrink-0']" :style="{ '--sec-delay': '70ms' }">
        <div class="flex flex-col gap-2 sm:flex-row sm:items-center sm:justify-between sm:gap-4">
          <div class="flex min-w-0 flex-col">
            <span class="text-xs font-medium text-lx-primary">{{ t('settings.general.permissionMode') }}</span>
            <span class="mt-0.5 text-lx-fs-sm leading-snug text-lx-muted">{{ t('settings.general.permissionModeDesc') }}</span>
          </div>
          <div class="w-full min-w-0 shrink-0 sm:w-56">
            <SettingsSelect id="security-permission-mode" data-testid="security-permission-mode" :label="t('settings.general.permissionMode')"
              :model-value="permissionMode" :options="permissionModeOptions" @update:model-value="selectPermissionMode" />
          </div>
        </div>
        <!-- 档位单独看会骗人：同一档位在本地与沙箱下能写到哪儿不同，这里把组合后的实际效果写出来 -->
        <p
          class="mt-3 flex items-start gap-1.5 rounded-xl border px-3 py-2 text-lx-fs-sm leading-snug"
          :class="permissionModeImpact.warn
            ? 'border-lx-warning/25 bg-lx-warning-soft text-lx-warning'
            : 'border-lx-border-subtle bg-lx-canvas-subtle text-lx-tertiary'"
          data-testid="security-access-impact"
        >
          <span class="shrink-0 font-medium">{{ t('settings.general.accessImpact') }}：</span>
          <span class="min-w-0">{{ permissionModeImpact.text }}</span>
        </p>
      </section>

      <div v-if="error" role="alert" class="sec-rise shrink-0 flex flex-wrap items-center gap-2 rounded-xl border border-lx-danger/25 bg-lx-danger-soft p-3 text-xs text-lx-danger" data-testid="security-error">
        <svg class="h-3.5 w-3.5 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M12 9v3.75m-9.303 3.376c-.866 1.5.217 3.374 1.948 3.374h14.71c1.73 0 2.813-1.874 1.948-3.374L13.949 3.378c-.866-1.5-3.032-1.5-3.898 0L2.697 16.126zM12 15.75h.007v.008H12v-.008z" /></svg>
        <span class="min-w-0 flex-1 leading-5">{{ error }}</span>
        <button type="button" :class="[button, 'shrink-0 border-lx-danger/30 text-lx-danger hover:bg-lx-danger-soft']" :disabled="busy" @click="load()">{{ copy.retry }}</button>
      </div>

      <!-- 首屏只铺骨架；已有数据时保留内容不抽空，否则保存失败会把用户的草稿从眼前抹掉 -->
      <div v-if="busy && !current" role="status" aria-busy="true" class="shrink-0 space-y-3">
        <span class="sr-only">{{ copy.loading }}</span>
        <div :class="[panel, 'space-y-2.5']" aria-hidden="true">
          <div class="lx-skeleton h-3 w-24"></div>
          <div class="lx-skeleton h-2.5 w-full"></div>
          <div class="lx-skeleton h-2.5 w-4/5"></div>
        </div>
        <div :class="[panel, 'space-y-3']" aria-hidden="true">
          <div class="lx-skeleton h-8 w-full"></div>
          <div v-for="row in 3" :key="row" class="lx-skeleton h-6 w-full"></div>
        </div>
      </div>

      <template v-if="current">
        <p role="status" class="sec-rise shrink-0 flex items-start gap-1.5 text-lx-fs-sm leading-5 text-lx-muted">
          <svg class="mt-[3px] h-3.5 w-3.5 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M11.25 11.25l.041-.02a.75.75 0 011.063.852l-.708 2.836a.75.75 0 001.063.853l.041-.021M21 12a9 9 0 11-18 0 9 9 0 0118 0zm-9-3.75h.008v.008H12V8.25z" /></svg>
          <span class="min-w-0">{{ activeHint }}</span>
        </p>

        <section v-if="category === 'net'" :class="[panel, 'sec-rise shrink-0']" data-testid="security-net-allow">
          <span class="text-xs font-semibold text-lx-primary-soft dark:text-lx-primary">{{ copy.netStatus }}</span>
          <p class="mt-2 text-lx-fs-sm leading-5 text-lx-muted">{{ copy.netDetail }}</p>
        </section>

        <fieldset v-else :disabled="busy" :class="[panel, 'sec-rise flex-1 min-h-0 flex flex-col overflow-hidden min-w-0']">
          <legend class="sr-only">{{ copy.rules }}</legend>
          <form class="shrink-0 flex flex-wrap items-center gap-1.5 rounded-xl border border-lx-border bg-lx-canvas-subtle p-1.5 transition-colors focus-within:border-lx-border-strong focus-within:bg-lx-surface dark:bg-lx-surface-sunken dark:focus-within:bg-lx-surface" @submit.prevent="add">
            <div v-if="category === 'terminal'" class="w-28 shrink-0">
              <SettingsSelect id="security-match-type" data-testid="security-match-type" :label="copy.prefix" :model-value="matchType"
                :options="[{ value: 'PREFIX', label: copy.prefix }, { value: 'PROGRAM', label: copy.program }]"
                @update:model-value="selectMatchType" />
            </div>
            <span v-if="category === 'terminal'" class="hidden h-4 w-px shrink-0 bg-lx-border sm:block" aria-hidden="true" />
            <LxInput v-model="pattern" variant="plain" class="min-w-0 flex-1 px-2 py-1 text-lx-primary" :placeholder="copy[category === 'files' ? 'filePlaceholder' : 'terminalPlaceholder']" :label="copy.add" data-testid="security-pattern" />
            <button type="submit" :class="[primary, 'flex shrink-0 items-center gap-1']" data-testid="security-add">
              <svg class="h-3 w-3" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.2" d="M12 4.5v15m7.5-7.5h-15" /></svg>{{ copy.add }}
            </button>
          </form>

          <div class="shrink-0 mt-3.5 mb-2 flex flex-wrap items-center justify-between gap-2">
            <div class="flex flex-wrap items-center gap-x-2 gap-y-1">
              <span class="flex items-center gap-1.5 text-lx-fs-sm font-medium text-lx-secondary">{{ copy.rules }}
                <span class="rounded-full bg-lx-surface-sunken px-1.5 py-0.5 text-lx-fs-xs font-semibold tabular-nums text-lx-muted">{{ current.rules.length }}</span>
              </span>
              <span class="text-lx-fs-sm leading-5 text-lx-faint">{{ copy.moveHint }}</span>
            </div>
            <span v-if="category === 'files' && current.rules.length" class="text-lx-fs-xs text-lx-faint">{{ copy.access }}</span>
          </div>

          <!-- 空态：虚线框 + 图标，与 MCP 列表的空态同一语气 -->
          <div v-if="!current.rules.length" class="flex-1 min-h-0 grid place-items-center gap-2 rounded-xl border border-dashed border-lx-border py-10 text-center">
            <svg class="h-6 w-6 text-lx-faint" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.5" d="M9 12.75L11.25 15 15 9.75m-3-7.036A11.959 11.959 0 013.598 6 11.99 11.99 0 003 9.749c0 5.592 3.824 10.29 9 11.622 5.176-1.332 9-6.03 9-11.622 0-1.31-.21-2.57-.598-3.75h-.152c-3.196 0-6.1-1.248-8.25-3.285z" /></svg>
            <p class="text-lx-fs-sm text-lx-faint">{{ copy.empty }}</p>
          </div>

          <div v-else class="flex-1 min-h-0 overflow-y-auto overscroll-contain divide-y divide-lx-border-faint rounded-xl border border-lx-border-subtle bg-lx-surface [scrollbar-gutter:stable]">
            <div v-for="(rule, index) in current.rules" :key="resolveRuleKey(rule)"
              :class="['sec-rise group flex flex-wrap items-center gap-x-3 gap-y-2 px-3 py-2.5 transition-colors hover:bg-lx-canvas-subtle dark:hover:bg-lx-surface-hover',
                rule.enabled ? '' : 'opacity-50', rule === freshRule ? 'sec-flash' : '']"
              :style="{ '--sec-delay': `${Math.min(index, 10) * 24}ms` }" data-testid="security-rule">
              <div class="flex min-w-0 flex-1 items-center gap-2.5">
                <label class="sec-check" :title="copy.enabled">
                  <input type="checkbox" v-model="rule.enabled" @change="change" class="sec-check__input" :aria-label="copy.enabled" />
                  <svg class="sec-check__tick" viewBox="0 0 24 24" fill="none" stroke="currentColor" aria-hidden="true"><path d="m5 12 4 4L19 6" stroke-width="3.2" stroke-linecap="round" stroke-linejoin="round" /></svg>
                </label>
                <code class="min-w-0 flex-1 font-mono text-xs font-medium leading-5 text-lx-primary [overflow-wrap:anywhere]">{{ rule.pattern }}</code>
                <span :class="['shrink-0 rounded-md px-1.5 py-0.5 text-lx-fs-xs font-medium',
                  rule.preset ? 'bg-lx-surface-sunken text-lx-muted' : 'border border-lx-border-strong bg-lx-surface text-lx-secondary']">{{ rule.preset ? copy.preset : copy.custom }}</span>
              </div>
              <div class="flex shrink-0 items-center gap-1.5">
                <div class="w-24 shrink-0">
                  <SettingsSelect
                    :id="category === 'files' ? `security-rule-access-${index}` : `security-rule-action-${index}`"
                    :data-testid="category === 'files' ? 'security-access' : 'security-action'"
                    :label="category === 'files' ? `${rule.pattern} ${copy.access}` : rule.pattern"
                    :model-value="(category === 'files' ? rule.read : rule.action) ?? ''"
                    :options="current.supportedActions.map(action => ({ value: action, label: label(action) }))"
                    @update:model-value="category === 'files' ? setAccess(rule, $event) : setAction(rule, $event)"
                  >
                    <template #trigger="{ selected }">
                      <span class="truncate font-medium" :class="actionTextTone(selected?.value)">{{ selected?.label ?? '' }}</span>
                    </template>
                    <template #option="{ option, selected }">
                      <span class="truncate" :class="actionTextTone(option.value)">{{ option.label }}</span>
                      <svg v-if="selected" class="h-3.5 w-3.5 shrink-0 text-lx-primary" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
                        <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2.4" d="m5 13 4 4L19 7" />
                      </svg>
                    </template>
                  </SettingsSelect>
                </div>
                <span class="mx-0.5 h-3.5 w-px bg-lx-border-faint" aria-hidden="true" />
                <span class="flex shrink-0 items-center gap-0.5">
                  <button type="button" :class="iconButton" :aria-label="copy.up" :disabled="index === 0" @click="move(index, -1)">
                    <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M4.5 15.75l7.5-7.5 7.5 7.5" /></svg>
                  </button>
                  <button type="button" :class="iconButton" :aria-label="copy.down" :disabled="index === current.rules.length - 1" @click="move(index, 1)">
                    <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M19.5 8.25l-7.5 7.5-7.5-7.5" /></svg>
                  </button>
                  <button type="button" :class="[iconButton, 'hover:bg-lx-danger-soft hover:text-lx-danger']" :aria-label="copy.remove" @click="remove(index)">
                    <svg class="h-3.5 w-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" /></svg>
                  </button>
                </span>
              </div>
            </div>
          </div>
        </fieldset>

        <!-- 保存底栏：固定贴底，与上方独立滚动的规则列表分离，不遮挡规则项 -->
        <div v-if="category !== 'net'" class="sec-rise shrink-0 flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-lx-border bg-lx-surface px-4 py-2.5 shadow-sm dark:bg-lx-panel-surface" :style="{ '--sec-delay': '140ms' }">
          <span role="status" class="text-lx-fs-sm" :class="dirty[category] ? 'font-medium text-lx-primary-soft' : 'text-lx-muted'">
            {{ dirty[category] ? copy.dirty : '' }}
          </span>
          <button type="button" :disabled="!dirty[category] || busy" :class="[primary, 'flex shrink-0 items-center gap-1.5']" @click="save" data-testid="security-save">
            <span v-if="busy" class="h-3 w-3 shrink-0 animate-spin rounded-full border-2 border-lx-on-accent/30 border-t-lx-on-accent" aria-hidden="true" />
            {{ copy.save }}
          </button>
        </div>
      </template>
    </template>
  </div>
</template>
<style scoped>
@reference "../../../style.css";

/* ================= 安全中心动效 =================
   入场统一用 animation-fill-mode: backwards（不是 both）：动画结束立刻回到自然态，
   不留 transform 残影 —— 残留的 transform 会为 sticky 底栏造出新的包含块，粘性直接失效。 */
@keyframes sec-rise {
  from { opacity: 0; transform: translateY(8px); }
  to { opacity: 1; transform: translateY(0); }
}

.sec-rise {
  animation: sec-rise 0.34s cubic-bezier(0.16, 1, 0.3, 1) backwards;
  animation-delay: var(--sec-delay, 0ms);
}

/* 新增规则入列：描边闪一次。与入场动画并列写，避免后一条 animation 简写把前一条的 animation-name 顶掉。 */
@keyframes sec-flash {
  0% { box-shadow: 0 0 0 1px color-mix(in srgb, var(--lx-info) 55%, transparent), 0 0 12px color-mix(in srgb, var(--lx-info) 28%, transparent); }
  100% { box-shadow: 0 0 0 1px color-mix(in srgb, var(--lx-info) 0%, transparent), 0 0 0 color-mix(in srgb, var(--lx-info) 0%, transparent); }
}

.sec-rise.sec-flash {
  animation: sec-rise 0.34s cubic-bezier(0.16, 1, 0.3, 1) backwards, sec-flash 0.9s ease-out;
  animation-delay: var(--sec-delay, 0ms), 0ms;
}

/* 入口行的箭头：悬停时向右让一格 */
.sec-nav-chevron {
  transition: transform 0.22s cubic-bezier(0.16, 1, 0.3, 1), color 0.22s ease;
}

.sec-nav:hover .sec-nav-chevron {
  transform: translateX(3px);
  @apply text-lx-muted dark:text-lx-tertiary;
}

/* 标题旁的说明按钮 */
.sec-info {
  @apply grid h-3.5 w-3.5 shrink-0 place-items-center rounded-full text-lx-faint transition-colors cursor-pointer;
}

.sec-info:hover { @apply text-lx-secondary; }

/* ================= 总开关 ================= */
.sec-switch {
  @apply relative inline-flex h-5 w-9 shrink-0 cursor-pointer items-center rounded-full bg-lx-surface-active;
  transition: background-color 0.22s ease;
}

.sec-switch:hover { @apply bg-lx-surface-active; }
.sec-switch.is-on { @apply bg-lx-accent; }
.sec-switch.is-on:hover { @apply bg-lx-accent-hover; }
.sec-switch:disabled { @apply cursor-not-allowed opacity-50; }

.sec-switch__knob {
  @apply absolute left-0.5 h-4 w-4 rounded-full bg-lx-surface shadow-sm;
  transition: transform 0.24s cubic-bezier(0.16, 1, 0.3, 1);
}

.sec-switch.is-on .sec-switch__knob {
  @apply bg-lx-on-accent;
  transform: translateX(16px);
}

.dark .sec-switch { @apply bg-lx-surface-active; }
.dark .sec-switch:hover { @apply bg-lx-surface-active; }
.dark .sec-switch.is-on { @apply bg-lx-accent; }
.dark .sec-switch.is-on:hover { @apply bg-lx-accent-hover; }

/* ================= 自绘复选框 =================
   原生勾选框的选中色是平台渲染的，和这套界面格格不入；改成自绘后勾号还能做一次缩放进入。
   勾号用 text-lx-on-accent（亮色白 / 暗色深灰），与 bg-lx-accent 形成清晰对比。 */
.sec-check {
  @apply relative grid h-4 w-4 shrink-0 cursor-pointer place-items-center;
}

.sec-check__input {
  @apply h-4 w-4 cursor-pointer appearance-none rounded-[5px] border border-lx-border-strong bg-lx-surface;
  transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.sec-check__input:hover { @apply border-lx-muted; }
.sec-check__input:checked { @apply border-lx-accent bg-lx-accent; }
.sec-check__input:focus-visible { @apply outline-none ring-2 ring-lx-accent/25; }

.sec-check__tick {
  @apply pointer-events-none absolute h-2.5 w-2.5 text-lx-on-accent opacity-0;
  transform: scale(0.6);
  transition: opacity 0.14s ease, transform 0.14s cubic-bezier(0.16, 1, 0.3, 1);
}

.sec-check__input:checked + .sec-check__tick { opacity: 1; transform: scale(1); }

@media (prefers-reduced-motion: reduce) {
  .sec-rise,
  .sec-rise.sec-flash {
    animation: none !important;
  }

  .sec-nav-chevron,
  .sec-switch,
  .sec-switch__knob,
  .sec-check__input,
  .sec-check__tick {
    transition: none !important;
  }
}
</style>
