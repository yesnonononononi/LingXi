/**
 * 思考强度刻度盘：把输入区「思考强度」整块换成可点击的档位刻度。
 *
 * <p>它是 `conversation.input.effort` 单槽位的示例实现，用来钉住这个**受控契约**：
 * 插件只负责画，档位真值与浮层开合都归宿主（真值在后端 `user_configs.reasoning_effort`）。
 * 写入口只有三个回调 —— `onChange`（档位）、`onOpenChange`（开合）、`onCloseFocus`（Esc 交回焦点）。
 * 插件自己缓存一份档位或开合状态，就会和宿主的强制收起时机打架，表现为「弹出后关不掉」。</p>
 *
 * <p>产物约束与其它插件一致：单文件 ESM、无外部 import，Vue 只从 `globalThis.LingXi.vue` 取；
 * 样式走 CSS Modules，颜色只消费 `--lx-*` 令牌。</p>
 */
import styles from './dial.module.css';

/** 单个档位（= 宿主 `ReasoningEffortOption`）。 */
interface EffortOption {
  readonly label: string;
  readonly value: string;
}

/** 槽位下发的受控契约（= 宿主 `ChatInputEffortSlotProps`）。 */
interface EffortSlotProps {
  readonly isDark: boolean;
  readonly effort: string;
  readonly options: readonly EffortOption[];
  readonly pending: boolean;
  readonly open: boolean;
  readonly maxed: boolean;
  readonly onChange: (effort: string) => void;
  readonly onOpenChange: (open: boolean) => void;
  readonly onCloseFocus: () => void;
}

/** 宿主暴露的最小 Vue 面：插件不打包 Vue，只用这两个渲染助手。 */
interface HostVue {
  defineComponent(options: Record<string, unknown>): unknown;
  h(tag: string, props?: Record<string, unknown> | null, children?: unknown): unknown;
}

interface PluginContext {
  readonly slots: {
    contribute(name: string, item: {readonly key: string; readonly component: unknown}): () => void;
  };
}

function resolveHostVue(): HostVue {
  const host = (globalThis as unknown as {LingXi?: {vue?: HostVue}}).LingXi;
  if (!host?.vue) throw new Error('思考强度刻度盘: 宿主没有暴露 globalThis.LingXi.vue');
  return host.vue;
}

export function activate(ctx: PluginContext): () => void {
  const {defineComponent, h} = resolveHostVue();

  const EffortDial = defineComponent({
    name: 'ReasoningEffortDial',
    props: {
      isDark: {type: Boolean, default: true},
      effort: {type: String, default: 'low'},
      options: {type: Array, default: () => []},
      pending: {type: Boolean, default: false},
      open: {type: Boolean, default: false},
      maxed: {type: Boolean, default: false},
      onChange: {type: Function, required: true},
      onOpenChange: {type: Function, required: true},
      onCloseFocus: {type: Function, required: true},
    },
    setup(props: EffortSlotProps) {
      const currentLabel = () =>
        props.options.find(option => option.value === props.effort)?.label ?? '';

      return () =>
        h('span', {class: styles.root}, [
          h(
            'button',
            {
              type: 'button',
              class: [styles.trigger, props.open ? styles.triggerOpen : '', props.maxed ? styles.triggerMaxed : ''],
              'aria-label': '思考强度',
              'aria-expanded': props.open,
              'data-max': props.maxed ? '' : undefined,
              onClick: () => props.onOpenChange(!props.open),
            },
            [h('i', {class: styles.pip, 'aria-hidden': 'true'}), h('span', null, currentLabel())],
          ),

          props.open
            ? h(
                'div',
                {
                  class: styles.panel,
                  role: 'dialog',
                  'aria-label': '思考强度',
                  tabindex: '-1',
                  onKeydown: (event: KeyboardEvent) => {
                    if (event.key === 'Escape') props.onCloseFocus();
                  },
                },
                [
                  h('div', {class: styles.head}, [
                    h('span', {class: styles.title}, '思考强度'),
                    h('span', {class: styles.value}, props.pending ? '同步中…' : currentLabel()),
                  ]),
                  h(
                    'div',
                    {class: styles.steps},
                    props.options.map((option, index) =>
                      h(
                        'button',
                        {
                          key: option.value,
                          type: 'button',
                          class: [styles.step, option.value === props.effort ? styles.stepActive : ''],
                          'aria-pressed': option.value === props.effort,
                          title: option.label,
                          onClick: () => props.onChange(option.value),
                        },
                        [
                          h('i', {class: styles.stepBar, style: {height: `${8 + index * 4}px`}}),
                          h('span', {class: styles.stepLabel}, option.label),
                        ],
                      ),
                    ),
                  ),
                  h('div', {class: styles.hint}, '点一档即生效 · 落库由宿主负责'),
                ],
              )
            : null,
        ]);
    },
  });

  const dispose = ctx.slots.contribute('conversation.input.effort', {
    key: 'effort-dial',
    component: EffortDial,
  });
  return dispose;
}

export default activate;
