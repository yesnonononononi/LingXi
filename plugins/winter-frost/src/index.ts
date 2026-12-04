/**
 * 冬日霜雪（Winter Frost）内置装饰插件入口。
 *
 * <p>统一装配四个区域的纯 CSS 动画与冰霜纹理装饰：
 * <ul>
 *   <li>`conversation.input.ornament`：输入框上方飘雪、积雪檐、收敛后的对角冰裂与显隐开关；</li>
 *   <li>`conversation.sidebar.surface`：侧边栏冰缘高光、极光薄雾与底部微霜尘；</li>
 *   <li>`app.background.surface`：仅落在消息区左右两侧的飘雪、霜蕨与几何冰晶（中央正文区完全留空）；</li>
 *   <li>`settings.modal.shell`：设置弹窗顶边积雪、上方轻雪与左上/右下克制对角霜纹。</li>
 * </ul></p>
 */
import {
  FLANK_BOTTOM_LEFT_ART,
  FLANK_BOTTOM_RIGHT_ART,
  FLANK_SNOW_LEFT,
  FLANK_SNOW_RIGHT,
  FLANK_TOP_LEFT_ART,
  FLANK_TOP_RIGHT_ART,
  INPUT_BOTTOM_LEFT_ART,
  INPUT_SNOW_FLAKES,
  INPUT_TOP_RIGHT_ART,
  MODAL_BOTTOM_RIGHT_ART,
  MODAL_SNOW_FLAKES,
  MODAL_TOP_LEFT_ART,
  SIDEBAR_BOTTOM_LEFT_ART,
  SIDEBAR_MOTES,
  SIDEBAR_TOP_RIGHT_ART,
  renderFrostCorner,
  renderIceCrystal,
  renderSnowFlakesLayer,
  type SnowLayerStyles,
} from './artwork';
import frostStyles from './frost.module.css';
import {buildStyleVars, resolveHostVue, type PluginContext} from './theme';

let instanceSeq = 0;

export function apply(ctx: PluginContext): () => void {
  const {defineComponent, h, ref, computed, watch} = resolveHostVue();
  const snowVisible = ref(Boolean(ctx.storage.get('snowVisible', true)));
  const reducedMotion = ref(false);
  const isDarkTheme = ref(ctx.theme ? ctx.theme.getSnapshot().scheme !== 'light' : true);
  const sidebarCollapsed = ref(false);
  let disposed = false;

  if (typeof ctx.system?.prefersReducedMotion === 'function') {
    void ctx.system
      .prefersReducedMotion()
      .then(prefers => {
        if (!disposed) reducedMotion.value = Boolean(prefers);
      })
      .catch(() => {
        // 降级依赖 CSS `@media (prefers-reduced-motion: no-preference)`
      });
  }

  const stopThemeWatch = ctx.theme
    ? ctx.theme.subscribe(snapshot => {
        if (!disposed) isDarkTheme.value = snapshot.scheme !== 'light';
      })
    : () => {};

  const toggleSnow = () => {
    const next = !snowVisible.value;
    snowVisible.value = next;
    ctx.storage.set('snowVisible', next);
  };

  const depthClassMap = {
    far: frostStyles.flakeFar,
    mid: frostStyles.flakeMid,
    near: frostStyles.flakeNear,
  } as const;

  const inputSnowStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.flake,
    depthClassMap,
  };

  const flankSnowStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.flankFlake,
    depthClassMap,
  };

  const modalSnowStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.modalFlake,
    depthClassMap,
  };

  const sidebarMoteStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.sidebarMote,
    depthClassMap,
  };

  /** 1. 输入框外围装饰：收敛对角冰裂 + 顶部积雪檐 + 上方飘雪 + 一键开关。 */
  const WinterFrostOrnament = defineComponent({
    name: 'WinterFrostOrnament',
    props: {
      isDark: {type: Boolean, default: true},
      isSending: Boolean,
      maxed: Boolean,
    },
    setup(props: {isDark: boolean}, context: {slots: {default?: () => unknown}}) {
      // 主聊天窗与侧栏对话可能同时渲染两个输入舱，SVG `<defs>` ID 必须按实例隔离
      const uid = `wf-in-${++instanceSeq}`;
      const styleVars = computed(() => buildStyleVars(props.isDark !== false));

      return () => {
        const visible = snowVisible.value;
        const toggleLabel = visible ? '隐藏飘雪' : '开启飘雪';

        return h(
          'div',
          {
            class: frostStyles.ornamentWrap,
            style: styleVars.value,
            'data-wf-theme': props.isDark !== false ? 'dark' : 'light',
          },
          [
            visible
              ? h(
                  'div',
                  {
                    class: frostStyles.snowField,
                    'data-wf-snow': 'true',
                    'data-reduced-motion': reducedMotion.value ? 'true' : undefined,
                    'aria-hidden': 'true',
                  },
                  renderSnowFlakesLayer(h, INPUT_SNOW_FLAKES, inputSnowStyles, reducedMotion.value),
                )
              : null,
            visible ? h('div', {class: frostStyles.snowCap, 'data-wf-cap': 'true', 'aria-hidden': 'true'}) : null,
            h(
              'button',
              {
                type: 'button',
                class: visible ? frostStyles.toggleBtn : [frostStyles.toggleBtn, frostStyles.toggleBtnMuted],
                'data-wf-toggle': 'snow',
                'aria-label': toggleLabel,
                onClick: toggleSnow,
              },
              [
                h('span', null, toggleLabel),
                h('span', {class: frostStyles.toggleIcon, 'aria-hidden': 'true'}, visible ? '×' : '❄'),
              ],
            ),
            context.slots.default?.(),
            visible
              ? h('div', {class: frostStyles.frostOverlay, 'data-wf-frost': 'true', 'aria-hidden': 'true'}, [
                  h('div', {class: frostStyles.cornerTopRight, 'data-wf-corner': 'top-right'}, [
                    renderFrostCorner(h, uid, 'tr', INPUT_TOP_RIGHT_ART, {
                      svgClass: frostStyles.cornerSvg,
                      specularClass: frostStyles.crackSpecular,
                    }),
                  ]),
                  h('div', {class: frostStyles.cornerBottomLeft, 'data-wf-corner': 'bottom-left'}, [
                    renderFrostCorner(h, uid, 'bl', INPUT_BOTTOM_LEFT_ART, {
                      svgClass: frostStyles.cornerSvg,
                      specularClass: frostStyles.crackSpecular,
                    }),
                  ]),
                ])
              : null,
          ],
        );
      };
    },
  });

  /** 2. 侧边栏装饰：冰缘高光、顶部极光薄雾与底部细霜尘。 */
  const WinterFrostSidebarSurface = defineComponent({
    name: 'WinterFrostSidebarSurface',
    props: {
      isCollapsed: Boolean,
      isDark: {type: Boolean, default: true},
    },
    setup(props: {isCollapsed: boolean; isDark: boolean}, context: {slots: {default?: () => unknown}}) {
      const uid = `wf-sb-${++instanceSeq}`;
      const styleVars = computed(() => buildStyleVars(props.isDark !== false));

      watch(
        () => Boolean(props.isCollapsed),
        collapsed => {
          sidebarCollapsed.value = collapsed;
        },
        {immediate: true},
      );

      return () => {
        const visible = snowVisible.value;
        return h(
          'div',
          {
            class: frostStyles.sidebarWrap,
            style: styleVars.value,
            'data-wf-sidebar': visible ? 'on' : 'off',
            'data-wf-collapsed': props.isCollapsed ? 'true' : 'false',
          },
          [
            visible
              ? h('div', {class: frostStyles.sidebarBackdropDecor, 'data-wf-sidebar-decor': 'true', 'aria-hidden': 'true'}, [
                  h('div', {class: frostStyles.sidebarTopGlow}),
                  !props.isCollapsed
                    ? h('div', {class: frostStyles.sidebarTopRight}, [
                        renderFrostCorner(h, uid, 'tr', SIDEBAR_TOP_RIGHT_ART, {
                          svgClass: frostStyles.cornerSvg,
                          specularClass: frostStyles.crackSpecular,
                        }),
                      ])
                    : null,
                  h('div', {class: frostStyles.sidebarBottomMist}),
                  h('div', {class: frostStyles.sidebarBottomLeft}, [
                    renderFrostCorner(h, uid, 'bl', SIDEBAR_BOTTOM_LEFT_ART, {
                      svgClass: frostStyles.cornerSvg,
                      specularClass: frostStyles.crackSpecular,
                    }),
                  ]),
                  h(
                    'div',
                    {class: frostStyles.sidebarMotesBox},
                    renderSnowFlakesLayer(h, SIDEBAR_MOTES, sidebarMoteStyles, reducedMotion.value),
                  ),
                  h('div', {class: frostStyles.sidebarIceRim}),
                ])
              : null,
            context.slots.default?.(),
          ],
        );
      };
    },
  });

  /** 3. 消息区左右两侧画布装饰：严格保持中央 `56rem` 对话列纯净留空。 */
  const WinterFrostBackground = defineComponent({
    name: 'WinterFrostBackground',
    setup() {
      const uid = `wf-bg-${++instanceSeq}`;
      const stageStyle = computed(() => ({
        ...buildStyleVars(isDarkTheme.value),
        '--wf-sidebar-w': sidebarCollapsed.value ? '64px' : '256px',
      }));

      return () => {
        if (!snowVisible.value) return null;

        return h(
          'div',
          {
            class: frostStyles.bgStage,
            style: stageStyle.value,
            'data-wf-bg': 'true',
            'aria-hidden': 'true',
          },
          [
            h('div', {class: frostStyles.bgFlankLeft, 'data-wf-flank': 'left'}, [
              h('div', {class: frostStyles.flankContent}, [
                h('div', {class: frostStyles.flankAuroraLeft}),
                h('div', {class: frostStyles.flankCornerTopLeft}, [
                  renderFrostCorner(h, uid, 'lt', FLANK_TOP_LEFT_ART, {
                    svgClass: frostStyles.cornerSvg,
                    specularClass: frostStyles.crackSpecular,
                  }),
                ]),
                h('div', {class: frostStyles.flankCornerBottomLeft}, [
                  renderFrostCorner(h, uid, 'lb', FLANK_BOTTOM_LEFT_ART, {
                    svgClass: frostStyles.cornerSvg,
                    specularClass: frostStyles.crackSpecular,
                  }),
                ]),
                h(
                  'div',
                  {class: frostStyles.flankSnowWrapLeft},
                  renderSnowFlakesLayer(h, FLANK_SNOW_LEFT, flankSnowStyles, reducedMotion.value, {
                    staticUsePercent: true,
                  }),
                ),
                h('div', {class: frostStyles.flankCrystalLayer}, [
                  renderIceCrystal(h, uid, 'clt', `${frostStyles.crystalBadge} ${frostStyles.crystalLeftTop}`),
                  renderIceCrystal(h, uid, 'clb', `${frostStyles.crystalBadge} ${frostStyles.crystalLeftBottom}`),
                ]),
              ]),
            ]),
            h('div', {class: frostStyles.bgCenterVoid, 'data-wf-center-void': 'true'}),
            h('div', {class: frostStyles.bgFlankRight, 'data-wf-flank': 'right'}, [
              h('div', {class: frostStyles.flankContent}, [
                h('div', {class: frostStyles.flankAuroraRight}),
                h('div', {class: frostStyles.flankCornerTopRight}, [
                  renderFrostCorner(h, uid, 'rt', FLANK_TOP_RIGHT_ART, {
                    svgClass: frostStyles.cornerSvg,
                    specularClass: frostStyles.crackSpecular,
                  }),
                ]),
                h('div', {class: frostStyles.flankCornerBottomRight}, [
                  renderFrostCorner(h, uid, 'rb', FLANK_BOTTOM_RIGHT_ART, {
                    svgClass: frostStyles.cornerSvg,
                    specularClass: frostStyles.crackSpecular,
                  }),
                ]),
                h(
                  'div',
                  {class: frostStyles.flankSnowWrapRight},
                  renderSnowFlakesLayer(h, FLANK_SNOW_RIGHT, flankSnowStyles, reducedMotion.value, {
                    staticUsePercent: true,
                  }),
                ),
                h('div', {class: frostStyles.flankCrystalLayer}, [
                  renderIceCrystal(h, uid, 'crt', `${frostStyles.crystalBadge} ${frostStyles.crystalRightTop}`),
                  renderIceCrystal(h, uid, 'crb', `${frostStyles.crystalBadge} ${frostStyles.crystalRightBottom}`),
                ]),
              ]),
            ]),
          ],
        );
      };
    },
  });

  /** 4. 设置页弹窗装饰：顶边积雪檐、上方轻雪带与左上/右下克制对角霜纹。 */
  const WinterFrostSettingsShell = defineComponent({
    name: 'WinterFrostSettingsShell',
    props: {
      isDark: {type: Boolean, default: true},
      activeTab: {type: String, default: ''},
      panelClass: {type: String, default: ''},
    },
    setup(props: {isDark: boolean}, context: {slots: {default?: () => unknown}}) {
      const uid = `wf-md-${++instanceSeq}`;
      const styleVars = computed(() => buildStyleVars(props.isDark !== false));

      return () => {
        const visible = snowVisible.value;
        return h(
          'div',
          {
            class: frostStyles.modalWrap,
            style: styleVars.value,
            'data-wf-modal': visible ? 'on' : 'off',
          },
          [
            visible
              ? h(
                  'div',
                  {
                    class: frostStyles.modalSnowField,
                    'data-wf-modal-snow': 'true',
                    'aria-hidden': 'true',
                  },
                  renderSnowFlakesLayer(h, MODAL_SNOW_FLAKES, modalSnowStyles, reducedMotion.value),
                )
              : null,
            visible
              ? h('div', {class: frostStyles.modalSnowCap, 'data-wf-modal-cap': 'true', 'aria-hidden': 'true'})
              : null,
            context.slots.default?.(),
            visible
              ? h('div', {class: frostStyles.modalFrostOverlay, 'data-wf-modal-frost': 'true', 'aria-hidden': 'true'}, [
                  h('div', {class: frostStyles.modalTopSheen}),
                  h('div', {class: frostStyles.modalCornerTopLeft, 'data-wf-modal-corner': 'top-left'}, [
                    renderFrostCorner(h, uid, 'tl', MODAL_TOP_LEFT_ART, {
                      svgClass: frostStyles.cornerSvg,
                      specularClass: frostStyles.crackSpecular,
                    }),
                  ]),
                  h('div', {class: frostStyles.modalCornerBottomRight, 'data-wf-modal-corner': 'bottom-right'}, [
                    renderFrostCorner(h, uid, 'br', MODAL_BOTTOM_RIGHT_ART, {
                      svgClass: frostStyles.cornerSvg,
                      specularClass: frostStyles.crackSpecular,
                    }),
                  ]),
                ])
              : null,
          ],
        );
      };
    },
  });

  const disposers = [
    ctx.slots.contribute('conversation.input.ornament', {
      key: 'winter-frost-ornament',
      component: WinterFrostOrnament,
    }),
    ctx.slots.contribute('conversation.sidebar.surface', {
      key: 'winter-frost-sidebar',
      component: WinterFrostSidebarSurface,
    }),
    ctx.slots.contribute('app.background.surface', {
      key: 'winter-frost-background',
      component: WinterFrostBackground,
    }),
    ctx.slots.contribute('settings.modal.shell', {
      key: 'winter-frost-settings-shell',
      component: WinterFrostSettingsShell,
    }),
  ];

  return () => {
    disposed = true;
    stopThemeWatch();
    while (disposers.length > 0) disposers.pop()?.();
  };
}

export default apply;
