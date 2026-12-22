<script setup lang="ts">
import {computed, reactive, ref, watch} from 'vue';
import LxInput from './LxInput.vue';
import LxSelect from './LxSelect.vue';
import {t} from '../../i18n';
import type {SelectOption} from '../../types/ui';
import {
  CRON_WEEKDAY_ORDER,
  defaultCronSchedule,
  parseCronExpression,
  serializeCronSchedule,
  to12Hour,
  to24Hour,
  type CronMeridiem,
  type CronScheduleFrequency,
  type CronScheduleModel,
} from '../../utils/cronSchedule';

/**
 * 可视化 Cron 日程选择器（表单侧不手写 Cron 表达式）。
 *
 * <p>对外以标准 5 段 Cron 字符串作为 `v-model` 契约：挂载与外部变更时自动反解析回控件，
 * 用户修改日程或时间时实时序列化回传。时间输入采用内联数字步进 + AM/PM 切换，不放下拉滚动框。</p>
 */

const props = defineProps<{
  modelValue: string;
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: string): void;
}>();

const initialParsed = parseCronExpression(props.modelValue);
const schedule = reactive<CronScheduleModel>(initialParsed ?? defaultCronSchedule());

const initial12 = to12Hour(schedule.hour);
const hourText = ref(String(initial12.hour12));
const minuteText = ref(String(schedule.minute).padStart(2, '0'));
const monthDayText = ref(String(schedule.monthDay));
const meridiem = ref<CronMeridiem>(initial12.meridiem);

const frequencyOptions = computed<SelectOption<CronScheduleFrequency>[]>(() => [
  {value: 'weekdays', label: t('chat.scheduledTasks.cron.freq.weekdays')},
  {value: 'daily', label: t('chat.scheduledTasks.cron.freq.daily')},
  {value: 'weekly', label: t('chat.scheduledTasks.cron.freq.weekly')},
  {value: 'monthly', label: t('chat.scheduledTasks.cron.freq.monthly')},
  {value: 'hourly', label: t('chat.scheduledTasks.cron.freq.hourly')},
]);

const weekdayButtons = computed(() =>
  CRON_WEEKDAY_ORDER.map(dow => ({
    dow,
    label: t(`chat.scheduledTasks.cron.dow.${dow}`),
  })),
);

function syncInputsFromSchedule(): void {
  const {hour12, meridiem: nextMeridiem} = to12Hour(schedule.hour);
  hourText.value = String(hour12);
  minuteText.value = String(schedule.minute).padStart(2, '0');
  monthDayText.value = String(schedule.monthDay);
  meridiem.value = nextMeridiem;
}

function emitSerialized(): void {
  const nextExpr = serializeCronSchedule(schedule);
  if (nextExpr !== props.modelValue) {
    emit('update:modelValue', nextExpr);
  }
}

watch(
  () => props.modelValue,
  next => {
    const parsed = parseCronExpression(next);
    if (!parsed) return;
    schedule.frequency = parsed.frequency;
    schedule.hour = parsed.hour;
    schedule.minute = parsed.minute;
    schedule.weekdays = [...parsed.weekdays];
    schedule.monthDay = parsed.monthDay;
    syncInputsFromSchedule();
  },
);

function onFrequencyChange(next: CronScheduleFrequency): void {
  schedule.frequency = next;
  if (next === 'weekly' && schedule.weekdays.length === 0) {
    schedule.weekdays = [1, 3, 5];
  }
  emitSerialized();
}

function toggleWeekday(dow: number): void {
  const exists = schedule.weekdays.includes(dow);
  if (exists && schedule.weekdays.length === 1) return;
  schedule.weekdays = exists
    ? schedule.weekdays.filter(d => d !== dow)
    : [...schedule.weekdays, dow];
  emitSerialized();
}

function onMonthDayInput(value: string | number | null | undefined): void {
  const digits = String(value ?? '').replace(/\D+/g, '').slice(0, 2);
  monthDayText.value = digits;
  if (!digits) return;
  const num = Number(digits);
  if (num >= 1 && num <= 31) {
    schedule.monthDay = num;
    emitSerialized();
  }
}

function onMonthDayBlur(): void {
  schedule.monthDay = Math.min(31, Math.max(1, Math.round(schedule.monthDay || 1)));
  monthDayText.value = String(schedule.monthDay);
  emitSerialized();
}

function commitHour(rawHour12: number): void {
  const clamped = Math.min(12, Math.max(1, Math.round(rawHour12)));
  schedule.hour = to24Hour(clamped, meridiem.value);
  hourText.value = String(clamped);
  emitSerialized();
}

function commitMinute(rawMinute: number): void {
  const clamped = Math.min(59, Math.max(0, Math.round(rawMinute)));
  schedule.minute = clamped;
  minuteText.value = String(clamped).padStart(2, '0');
  emitSerialized();
}

function onHourInput(value: string | number | null | undefined): void {
  const digits = String(value ?? '').replace(/\D+/g, '').slice(0, 2);
  hourText.value = digits;
  if (!digits) return;
  const num = Number(digits);
  if (num >= 1 && num <= 12) {
    schedule.hour = to24Hour(num, meridiem.value);
    emitSerialized();
  }
}

function onHourBlur(): void {
  const num = Number(hourText.value);
  commitHour(Number.isFinite(num) && num >= 1 ? num : to12Hour(schedule.hour).hour12);
}

function onHourKeydown(event: KeyboardEvent): void {
  if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
  event.preventDefault();
  const current = to12Hour(schedule.hour).hour12;
  const next = event.key === 'ArrowUp' ? (current % 12) + 1 : ((current + 10) % 12) + 1;
  commitHour(next);
}

function onMinuteInput(value: string | number | null | undefined): void {
  const digits = String(value ?? '').replace(/\D+/g, '').slice(0, 2);
  minuteText.value = digits;
  if (!digits) return;
  const num = Number(digits);
  if (num >= 0 && num <= 59) {
    schedule.minute = num;
    emitSerialized();
  }
}

function onMinuteBlur(): void {
  const num = Number(minuteText.value);
  commitMinute(Number.isFinite(num) && minuteText.value !== '' ? num : schedule.minute);
}

function onMinuteKeydown(event: KeyboardEvent): void {
  if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
  event.preventDefault();
  const next = event.key === 'ArrowUp'
    ? (schedule.minute + 1) % 60
    : (schedule.minute + 59) % 60;
  commitMinute(next);
}

function toggleMeridiem(): void {
  const {hour12} = to12Hour(schedule.hour);
  meridiem.value = meridiem.value === 'AM' ? 'PM' : 'AM';
  schedule.hour = to24Hour(hour12, meridiem.value);
  emitSerialized();
}
</script>

<template>
  <div class="flex flex-col gap-3" data-testid="cron-schedule-picker">
    <!-- 日程 -->
    <div class="flex flex-col gap-1.5">
      <span class="text-xs text-lx-secondary">{{ t('chat.scheduledTasks.cron.schedule') }}</span>
      <LxSelect
        id="scheduled-task-cron-frequency"
        :model-value="schedule.frequency"
        data-testid="cron-frequency-select"
        :label="t('chat.scheduledTasks.cron.schedule')"
        :options="frequencyOptions"
        @update:model-value="onFrequencyChange($event as CronScheduleFrequency)"
      />
    </div>

    <!-- 每周指定日 -->
    <div v-if="schedule.frequency === 'weekly'" class="flex flex-col gap-1.5">
      <span class="text-xs text-lx-secondary">{{ t('chat.scheduledTasks.cron.repeatDays') }}</span>
      <div class="grid grid-cols-7 gap-1" role="group" :aria-label="t('chat.scheduledTasks.cron.repeatDays')">
        <button
          v-for="item in weekdayButtons"
          :key="item.dow"
          type="button"
          class="h-7 rounded-md border text-xs font-medium transition cursor-pointer"
          :class="
            schedule.weekdays.includes(item.dow)
              ? 'bg-lx-accent text-lx-on-accent border-transparent'
              : 'border-lx-border bg-lx-input text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover'
          "
          :aria-pressed="schedule.weekdays.includes(item.dow)"
          @click="toggleWeekday(item.dow)"
        >
          {{ item.label }}
        </button>
      </div>
    </div>

    <!-- 每月指定日 -->
    <div v-if="schedule.frequency === 'monthly'" class="flex flex-col gap-1.5">
      <span class="text-xs text-lx-secondary">{{ t('chat.scheduledTasks.cron.monthDay') }}</span>
      <div class="flex items-center gap-2">
        <LxInput
          :model-value="monthDayText"
          type="text"
          inputmode="numeric"
          maxlength="2"
          size="sm"
          align="right"
          class="w-16 tabular-nums"
          data-testid="cron-month-day-input"
          :label="t('chat.scheduledTasks.cron.monthDay')"
          @update:model-value="onMonthDayInput"
          @blur="onMonthDayBlur"
        />
        <span v-if="t('chat.scheduledTasks.cron.dayUnit')" class="text-xs text-lx-muted flex-none">
          {{ t('chat.scheduledTasks.cron.dayUnit') }}
        </span>
      </div>
    </div>

    <!-- 时间（无下拉滚动框，内联数字 + AM/PM） -->
    <div class="flex flex-col gap-1.5">
      <span class="text-xs text-lx-secondary">{{ t('chat.scheduledTasks.cron.time') }}</span>
      <div class="flex items-center gap-1.5" data-testid="cron-time-control">
        <svg
          width="14"
          height="14"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          stroke-width="1.8"
          class="text-lx-muted flex-none"
          aria-hidden="true"
        >
          <circle cx="12" cy="12" r="9" />
          <path d="M12 7v5l3 2" />
        </svg>

        <template v-if="schedule.frequency !== 'hourly'">
          <LxInput
            :model-value="hourText"
            type="text"
            inputmode="numeric"
            maxlength="2"
            size="sm"
            align="right"
            class="w-14 tabular-nums"
            data-testid="cron-hour-input"
            :label="t('chat.scheduledTasks.cron.hour')"
            @update:model-value="onHourInput"
            @blur="onHourBlur"
            @keydown="onHourKeydown"
          />
          <span class="text-lx-muted text-[13px] select-none">:</span>
        </template>

        <LxInput
          :model-value="minuteText"
          type="text"
          inputmode="numeric"
          maxlength="2"
          size="sm"
          align="right"
          class="w-14 tabular-nums"
          data-testid="cron-minute-input"
          :label="t('chat.scheduledTasks.cron.minute')"
          @update:model-value="onMinuteInput"
          @blur="onMinuteBlur"
          @keydown="onMinuteKeydown"
        />

        <span
          v-if="schedule.frequency === 'hourly'"
          class="ml-auto text-xs text-lx-muted select-none"
        >
          {{ t('chat.scheduledTasks.cron.minuteUnit') }}
        </span>
        <button
          v-else
          type="button"
          class="ml-auto px-1.5 py-0.5 rounded text-xs font-medium tracking-wide text-lx-secondary hover:text-lx-primary hover:bg-lx-surface-hover bg-transparent border-0 cursor-pointer transition-colors"
          data-testid="cron-meridiem-toggle"
          @click="toggleMeridiem"
        >
          {{ meridiem }}
        </button>
      </div>
    </div>
  </div>
</template>
