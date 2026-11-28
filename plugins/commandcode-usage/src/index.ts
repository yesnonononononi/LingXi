/**
 * CommandCode（cmdc）用量面板：设置页一个 Tab。
 *
 * <p>数据层在 `api.ts`（读 `~/.commandcode/auth.json` 的 apiKey → 四个账号接口），
 * 这里只负责画：额度条越线换色、本期明细、未授权时的引导。</p>
 *
 * <p>密钥不进插件存储：每次刷新现读本机 CLI 的 auth.json，用户重新登录 cmdc 即自动生效。</p>
 */
import {computed, defineComponent, h, onMounted, ref} from 'vue';
import styles from './usage.module.css';
import {fetchSnapshot, PLUGIN_ID, readApiKey, resolveHostFs, type UsageSnapshot, type WindowUsage} from './api';

const TAB_ICON_PATH = 'M4 19V5m0 14h16M8 15V9m4 6V7m4 8v-4';

/** 百分比按 `used/cap` 算，越线换色（80% 警告、95% 危险）。 */
function buildMeter(label: string, used: number, cap: number, foot: string) {
  const percent = cap > 0 ? Math.min(100, Math.round((used / cap) * 100)) : 0;
  const fillClass = percent >= 95 ? styles.barFillDanger : percent >= 80 ? styles.barFillWarn : styles.barFill;
  return h('div', {class: styles.meter}, [
    h('div', {class: styles.meterHead}, [
      h('span', {class: styles.meterLabel}, label),
      h('span', {class: styles.meterValue}, `${formatAmount(used)} / ${formatAmount(cap)}`),
    ]),
    h('div', {class: styles.bar}, [h('div', {class: fillClass, style: {width: `${percent}%`}})]),
    h('div', {class: styles.meterFoot}, [h('span', null, `已用 ${percent}%`), foot ? h('span', null, foot) : null]),
  ]);
}

function buildStat(label: string, value: string) {
  return h('div', {class: styles.stat}, [
    h('span', {class: styles.statLabel}, label),
    h('span', {class: styles.statValue}, value),
  ]);
}

function formatAmount(value: number): string {
  return value.toFixed(2);
}

function formatTokens(value: number): string {
  if (value >= 1e9) return `${(value / 1e9).toFixed(2)}B`;
  if (value >= 1e6) return `${(value / 1e6).toFixed(2)}M`;
  if (value >= 1e3) return `${(value / 1e3).toFixed(1)}K`;
  return String(value);
}

function pad2(value: number): string {
  return String(value).padStart(2, '0');
}

/** 窗口重置时间是毫秒时间戳，按本地时区展示成「月-日 时:分」。 */
function formatResetAt(ms: number | undefined): string {
  if (!ms) return '';
  const date = new Date(ms);
  if (Number.isNaN(date.getTime())) return '';
  return `${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}`;
}

function formatDay(iso: string | null | undefined): string {
  if (!iso) return '';
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return '';
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())}`;
}

function windowFoot(window: WindowUsage | null): string {
  const reset = formatResetAt(window?.resetAt);
  return reset ? `${reset} 重置` : '';
}

interface SettingsSectionItem {
  key: string;
  label?: string;
  iconPath?: string;
  order?: number;
  component: unknown;
}

interface PluginContext {
  readonly slots: {
    contribute(name: string, item: SettingsSectionItem): () => void;
  };
}

export function activate(ctx: PluginContext): () => void {
  const UsageTab = defineComponent({
    name: 'CommandCodeUsageTab',
    setup() {
      const loading = ref(false);
      const error = ref('');
      const needsGrant = ref(false);
      const snapshot = ref<UsageSnapshot | null>(null);

      const refresh = async () => {
        if (loading.value) return;
        loading.value = true;
        error.value = '';
        try {
          const auth = await readApiKey();
          needsGrant.value = auth.needsGrant;
          if (!auth.apiKey) {
            snapshot.value = null;
            error.value = auth.error ?? '';
            return;
          }
          snapshot.value = await fetchSnapshot(auth.apiKey);
        } catch (err) {
          error.value = err instanceof Error ? err.message : String(err);
        } finally {
          loading.value = false;
        }
      };

      const pickDirectory = async () => {
        const hostFs = resolveHostFs();
        if (!hostFs) {
          error.value = '宿主没有暴露本地文件能力，无法授权目录';
          return;
        }
        const picked = await hostFs.pickDirectory({
          pluginId: PLUGIN_ID,
          title: '选择 CommandCode 配置目录（通常是用户目录下的 .commandcode）',
        });
        if (!picked.ok) {
          if (!picked.canceled) error.value = picked.error ?? '目录授权失败';
          return;
        }
        await refresh();
      };

      onMounted(() => {
        void refresh();
      });

      const subtitle = computed(() => {
        const data = snapshot.value;
        if (!data) return '读取 ~/.commandcode/auth.json 里的账号，只读展示';
        const renew = data.cancelAtPeriodEnd
          ? '本期末取消'
          : formatDay(data.periodEnd)
            ? `续费日 ${formatDay(data.periodEnd)}`
            : '';
        return [data.owner, data.email, `${data.planLabel} · ${data.status}`, renew].filter(Boolean).join(' · ');
      });

      return () => {
        const data = snapshot.value;
        return h('div', {class: styles.panel}, [
          h('div', {class: styles.toolbar}, [
            h('div', {class: styles.titleBlock}, [
              h('div', {class: styles.title}, 'CommandCode 用量'),
              h('div', {class: styles.subtitle}, subtitle.value),
            ]),
            h(
              'button',
              {class: styles.refreshBtn, type: 'button', disabled: loading.value, onClick: () => void refresh()},
              loading.value ? '刷新中…' : '刷新',
            ),
          ]),

          error.value ? h('div', {class: styles.error}, error.value) : null,

          needsGrant.value
            ? h('div', {class: styles.card}, [
                h('div', {class: styles.cardTitle}, '先授权配置目录'),
                h(
                  'div',
                  {class: styles.hint},
                  '插件不保存密钥，每次刷新都从本机 CLI 的 auth.json 现读，所以需要授权一次 .commandcode 目录。',
                ),
                h('button', {class: styles.grantBtn, type: 'button', onClick: () => void pickDirectory()}, '选择目录'),
              ])
            : null,

          data
            ? h('div', {class: styles.card}, [
                h('div', {class: styles.cardTitle}, '额度窗口'),
                buildMeter(
                  '本月额度',
                  data.usedCredits,
                  data.usedCredits + data.remainingCredits,
                  data.usedCredits + data.remainingCredits > 0 ? '' : '接口没给额度上限',
                ),
                data.fiveHour
                  ? buildMeter('5 小时窗口', data.fiveHour.used ?? 0, data.fiveHour.cap ?? 0, windowFoot(data.fiveHour))
                  : null,
                data.weekly
                  ? buildMeter('每周窗口', data.weekly.used ?? 0, data.weekly.cap ?? 0, windowFoot(data.weekly))
                  : null,
                data.sandboxLimit > 0 ? buildMeter('沙盒分钟', data.sandboxUsed, data.sandboxLimit, '') : null,
              ])
            : null,

          data
            ? h('div', {class: styles.card}, [
                h('div', {class: styles.cardTitle}, '本期明细'),
                h('div', {class: styles.stats}, [
                  buildStat('请求数', String(data.requestCount)),
                  buildStat('成功率', `${data.successRate}%`),
                  buildStat('输入 Token', formatTokens(data.tokensIn)),
                  buildStat('输出 Token', formatTokens(data.tokensOut)),
                ]),
              ])
            : null,
        ]);
      };
    },
  });

  return ctx.slots.contribute('settings.section', {
    key: PLUGIN_ID,
    label: 'CommandCode 用量',
    iconPath: TAB_ICON_PATH,
    order: 40,
    component: UsageTab,
  });
}

export default activate;
