<script setup lang="ts">
/**
 * 自定义请求头编辑器（模型与提供商表单共用）。
 *
 * <p><b>不让用户记格式</b>：值里的动态变量由「变量」按钮从三个运行期变量里选，点一下插到光标处，
 * 不需要知道 {@code {{sessionId}}} 这种写法；后端回显的脱敏值不出示字面量，占位提示也直说
 * 「留空保持不变」；模型侧「不发送某个继承来的头」是一个显式开关，而不是让用户把值的留空当暗号。</p>
 */
import {nextTick, ref} from 'vue';
import LxInput from '../common/LxInput.vue';
import {useI18n} from '../../i18n';
import {
  HEADER_VARIABLE_TOKENS,
  type HeaderVariableToken,
  type ModelHeaderRow,
  insertHeaderVariable,
  isMaskedHeaderValue,
  variablesIn,
} from '../../utils/modelRequestHeaders';

const props = withDefaults(defineProps<{
  /** 当前编辑行；表单里存的是同一份结构 */
  modelValue: ModelHeaderRow[];
  /** 模型表单为真：允许把某个头显式屏蔽（提交空串覆盖提供商同名头） */
  allowSuppress?: boolean;
}>(), {allowSuppress: false});

const emit = defineEmits<{
  (e: 'update:modelValue', rows: ModelHeaderRow[]): void;
}>();

const { t } = useI18n();

interface InputHandle {
  inputEl: HTMLInputElement | null;
  focus: () => void;
}

const variableMenuIndex = ref<number | null>(null);
const caretByIndex = ref<Record<number, number | null>>({});
const inputRefs = new Map<number, InputHandle>();

const rows = () => props.modelValue ?? [];

const VARIABLE_LABEL_KEYS: Record<HeaderVariableToken, string> = {
  sessionId: 'settings.models.headerVariableSessionId',
  rootSessionId: 'settings.models.headerVariableRootSessionId',
  executionId: 'settings.models.headerVariableExecutionId',
};

const variableLabel = (token: HeaderVariableToken): string => t(VARIABLE_LABEL_KEYS[token]);

const commit = (next: ModelHeaderRow[]): void => {
  emit('update:modelValue', next);
};

const patchRow = (index: number, patch: Partial<ModelHeaderRow>): void => {
  commit(rows().map((row, i) => (i === index ? {...row, ...patch} : row)));
};

const setInputRef = (index: number, handle: unknown): void => {
  if (handle) inputRefs.set(index, handle as InputHandle);
  else inputRefs.delete(index);
};

/** 脱敏值不以字面量出现在输入框里：字段空着 + 占位说明，用户一动就替换原值。 */
const displayedValue = (row: ModelHeaderRow): string => (isMaskedHeaderValue(row.value) ? '' : row.value);

const valuePlaceholder = (row: ModelHeaderRow): string => {
  if (row.suppressed) return t('settings.models.headerValueSuppressedPlaceholder');
  if (isMaskedHeaderValue(row.value)) return t('settings.models.headerValueMaskedPlaceholder');
  return t('settings.models.headerValuePlaceholder');
};

const rowVariables = (row: ModelHeaderRow): string =>
  variablesIn(row.value).map(variableLabel).join('、');

const onNameInput = (index: number, raw: unknown): void => {
  patchRow(index, {name: String(raw ?? '')});
};

const onValueInput = (index: number, raw: unknown): void => {
  patchRow(index, {value: String(raw ?? ''), suppressed: false});
};

const addRow = (): void => {
  variableMenuIndex.value = null;
  commit([...rows(), {name: '', value: '', suppressed: false}]);
};

const removeRow = (index: number): void => {
  commit(rows().filter((_, i) => i !== index));
  if (variableMenuIndex.value === index) variableMenuIndex.value = null;
};

const toggleSuppress = (index: number, row: ModelHeaderRow): void => {
  variableMenuIndex.value = null;
  patchRow(index, {suppressed: !row.suppressed, value: row.suppressed ? row.value : ''});
};

const toggleVariableMenu = (index: number): void => {
  variableMenuIndex.value = variableMenuIndex.value === index ? null : index;
};

/** 记录光标位置：点「变量」按钮会让输入框失焦，插入位置得先记住。 */
const trackCaret = (index: number, event: Event): void => {
  const element = event.target as HTMLInputElement | null;
  if (element && typeof element.selectionStart === 'number') {
    caretByIndex.value[index] = element.selectionStart;
  }
};

const chooseVariable = async (index: number, token: HeaderVariableToken): Promise<void> => {
  const row = rows()[index];
  if (!row) return;
  const inserted = insertHeaderVariable(row.value, token, caretByIndex.value[index] ?? null);
  patchRow(index, {value: inserted.value, suppressed: false});
  variableMenuIndex.value = null;
  await nextTick();
  const handle = inputRefs.get(index);
  handle?.focus();
  handle?.inputEl?.setSelectionRange(inserted.caret, inserted.caret);
};

const chipBtnClass =
  'px-2 py-0.5 rounded-lg border border-lx-border text-lx-fs-sm text-lx-secondary hover:bg-lx-surface-hover transition cursor-pointer';
</script>

<template>
  <div class="space-y-1.5">
    <div class="flex items-start justify-between gap-3">
      <label class="text-xs font-medium text-lx-secondary">{{ t('settings.models.requestHeadersLabel') }}</label>
      <button
        type="button"
        data-testid="add-request-header"
        @click="addRow"
        :class="[
          'inline-flex items-center gap-1 px-2.5 py-1 rounded-lg border text-lx-fs-sm font-medium transition cursor-pointer shrink-0',
          'border-lx-border text-lx-secondary hover:bg-lx-surface-hover'
        ]"
      >
        <svg class="w-3 h-3 shrink-0" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
          <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 4v16m8-8H4" />
        </svg>
        <span>{{ t('settings.models.addRequestHeader') }}</span>
      </button>
    </div>

    <p class="text-lx-fs-sm text-lx-faint">{{ t('settings.models.requestHeadersHelp') }}</p>

    <div
      v-if="rows().length === 0"
      class="px-3 py-2.5 rounded-xl border border-dashed border-lx-border-subtle text-lx-fs-sm text-lx-faint"
    >
      {{ t('settings.models.requestHeadersEmpty') }}
    </div>

    <div v-else class="space-y-2">
      <div
        v-for="(row, index) in rows()"
        :key="index"
        class="rounded-xl border border-lx-border-subtle px-3 py-2.5 space-y-2"
      >
        <div class="flex items-center gap-2">
          <LxInput
            :model-value="row.name"
            @update:model-value="(value) => onNameInput(index, value)"
            size="sm"
            :label="t('settings.models.headerNameLabel')"
            :placeholder="t('settings.models.headerNamePlaceholder')"
            class="flex-1 min-w-0 font-mono"
          />
          <LxInput
            :ref="(handle) => setInputRef(index, handle)"
            :model-value="displayedValue(row)"
            @update:model-value="(value) => onValueInput(index, value)"
            @keyup="trackCaret(index, $event)"
            @click="trackCaret(index, $event)"
            size="sm"
            :disabled="row.suppressed"
            :label="t('settings.models.headerValueLabel')"
            :placeholder="valuePlaceholder(row)"
            class="flex-[1.4] min-w-0 font-mono"
          />
          <button
            type="button"
            @click="toggleVariableMenu(index)"
            :disabled="row.suppressed"
            :class="[
              'px-2.5 py-1 rounded-lg border text-lx-fs-sm font-medium transition cursor-pointer shrink-0',
              row.suppressed
                ? 'border-lx-border text-lx-faint opacity-60 cursor-not-allowed'
                : 'border-lx-border text-lx-secondary hover:bg-lx-surface-hover'
            ]"
          >
            {{ t('settings.models.headerVariableButton') }}
          </button>
          <button
            v-if="allowSuppress"
            type="button"
            @click="toggleSuppress(index, row)"
            :title="t('settings.models.headerSuppressTitle')"
            :aria-pressed="row.suppressed"
            :class="[
              'px-2.5 py-1 rounded-lg border text-lx-fs-sm font-medium transition cursor-pointer shrink-0',
              row.suppressed
                ? 'bg-lx-accent border-lx-accent text-lx-on-accent shadow-lx-glow-accent'
                : 'border-lx-border text-lx-secondary hover:bg-lx-surface-hover'
            ]"
          >
            {{ t('settings.models.headerSuppressLabel') }}
          </button>
          <button
            type="button"
            @click="removeRow(index)"
            :aria-label="t('settings.models.removeRequestHeader')"
            :title="t('settings.models.removeRequestHeader')"
            :class="[
              'p-2 rounded-xl border transition cursor-pointer shrink-0',
              'border-lx-border text-lx-muted hover:text-lx-danger-hover hover:border-lx-danger-border hover:bg-lx-danger-soft'
            ]"
          >
            <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24" aria-hidden="true">
              <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M6 18L18 6M6 6l12 12" />
            </svg>
          </button>
        </div>

        <!-- 变量菜单：点一下插到光标处，用户不用知道占位符写法 -->
        <div v-if="variableMenuIndex === index" class="flex items-center flex-wrap gap-1.5">
          <span class="text-lx-fs-sm text-lx-faint">{{ t('settings.models.headerVariablePick') }}</span>
          <button
            v-for="token in HEADER_VARIABLE_TOKENS"
            :key="token"
            type="button"
            :data-testid="`header-variable-${token}`"
            :class="chipBtnClass"
            @click="chooseVariable(index, token)"
          >
            {{ variableLabel(token) }}
          </button>
        </div>

        <p v-if="rowVariables(row)" class="text-lx-fs-sm text-lx-faint">
          {{ t('settings.models.headerDynamicVariables', { vars: rowVariables(row) }) }}
        </p>
      </div>
    </div>

    <p v-if="allowSuppress" class="text-lx-fs-sm text-lx-faint">
      {{ t('settings.models.requestHeadersModelHelp') }}
    </p>
  </div>
</template>
