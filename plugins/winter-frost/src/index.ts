/**
 * 冬日霜雪（Winter Frost）内置装饰插件入口。
 *
 * <p>统一装配四个区域的纯 CSS 动画与冰裂纹理装饰：
 * <ul>
 *   <li>`conversation.input.ornament`：输入框上方飘雪、积雪檐与圆角内缩微霜裂；</li>
 *   <li>`conversation.sidebar.surface`：侧边栏全高极光薄雾、轻飘雪、冰晶切边与展开/折叠自适应微霜；</li>
 *   <li>`app.background.surface`：仅落在消息区左右两侧的飘雪、微霜裂与几何冰晶（中央正文区完全留空）；</li>
 *   <li>`settings.modal.shell`：设置弹窗顶边积雪、上方轻雪与左上/右下克制对角微霜。</li>
 * </ul></p>
 */
import {
    FLANK_BOTTOM_LEFT_ART,
    FLANK_BOTTOM_RIGHT_ART,
    FLANK_SNOW_LEFT,
    FLANK_SNOW_RIGHT,
    FLANK_TOP_LEFT_ART,
    FLANK_TOP_RIGHT_ART,
    type FrostCornerRenderOptions,
    INPUT_BOTTOM_LEFT_ART,
    INPUT_SNOW_DRIFT,
    INPUT_SNOW_FLAKES,
    INPUT_TOP_RIGHT_ART,
    MODAL_BOTTOM_RIGHT_ART,
    MODAL_SNOW_DRIFT,
    MODAL_SNOW_FLAKES,
    MODAL_TOP_LEFT_ART,
    renderFrostCorner,
    renderIceCrystal,
    renderSnowCap,
    renderSnowFlakesLayer,
    resolveSnowCapScale,
    SIDEBAR_BOTTOM_LEFT_ART,
    SIDEBAR_MOTES,
    SIDEBAR_TOP_RIGHT_ART,
    SIDEBAR_TOP_SNOW,
    type SnowCapRenderOptions,
    type SnowLayerStyles,
} from './artwork';
import frostStyles from './frost.module.css';
import {buildStyleVars, type PluginContext, resolveHostVue} from './theme';

let instanceSeq = 0;

export function apply(ctx: PluginContext): () => void {
  const {defineComponent, h, ref, computed, watch} = resolveHostVue();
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

  const sidebarTopSnowStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.sidebarTopFlake,
    depthClassMap,
  };

  const sidebarMoteStyles: SnowLayerStyles = {
    layerClass: frostStyles.snowLayer,
    flakeClass: frostStyles.sidebarMote,
    depthClassMap,
  };

  const cornerRenderOptions: FrostCornerRenderOptions = {
    svgClass: frostStyles.cornerSvg,
    blendClass: frostStyles.frostBlendLayer,
    highlightClass: frostStyles.frostHighlightLayer,
    specularClass: frostStyles.crackSpecular,
    sparkleClass: frostStyles.crackSparkle,
  };

  const snowCapRenderOptions: SnowCapRenderOptions = {
    svgClass: frostStyles.snowDriftSvg,
    crestClass: frostStyles.snowDriftCrest,
  };

  /** 1. 输入框外围装饰：圆角内缩微霜裂 + 顶部积雪檐 + 上方飘雪。 */
  const WinterFrostOrnament = defineComponent({
    name: 'WinterFrostOrnament',
    props: {
      isDark: {type: Boolean, default: true},
      isSending: Boolean,
      maxed: Boolean,
      contextUsageRatio: {type: Number, default: 0},
    },
    setup(props: {isDark: boolean; contextUsageRatio?: number}, context: {slots: {default?: () => unknown}}) {
      // 主聊天窗与侧栏对话可能同时渲染两个输入舱，SVG `<defs>` ID 必须按实例隔离
      const uid = `wf-in-${++instanceSeq}`;
      const styleVars = computed(() => buildStyleVars(props.isDark !== false));
      const capScale = computed(() => resolveSnowCapScale(props.contextUsageRatio));

      return () =>
        h(
          'div',
          {
            class: frostStyles.ornamentWrap,
            style: styleVars.value,
            'data-wf-theme': props.isDark !== false ? 'dark' : 'light',
          },
          [
            h(
              'div',
              {
                class: frostStyles.snowField,
                'data-wf-snow': 'true',
                'data-reduced-motion': reducedMotion.value ? 'true' : undefined,
                'aria-hidden': 'true',
              },
              renderSnowFlakesLayer(h, INPUT_SNOW_FLAKES, inputSnowStyles, reducedMotion.value),
            ),
            h(
              'div',
              {
                class: frostStyles.snowCap,
                style: {'--wf-cap-scale': String(capScale.value)},
                'data-wf-cap': 'true',
                'data-wf-cap-scale': String(capScale.value),
                'data-reduced-motion': reducedMotion.value ? 'true' : undefined,
                'aria-hidden': 'true',
              },
              renderSnowCap(h, uid, 'cap', INPUT_SNOW_DRIFT, snowCapRenderOptions),
            ),
            context.slots.default?.(),
            h('div', {class: frostStyles.frostOverlay, 'data-wf-frost': 'true', 'aria-hidden': 'true'}, [
              h('div', {class: frostStyles.cornerTopRight, 'data-wf-corner': 'top-right'}, [
                renderFrostCorner(h, uid, 'tr', INPUT_TOP_RIGHT_ART, cornerRenderOptions),
              ]),
              h('div', {class: frostStyles.cornerBottomLeft, 'data-wf-corner': 'bottom-left'}, [
                renderFrostCorner(h, uid, 'bl', INPUT_BOTTOM_LEFT_ART, cornerRenderOptions),
              ]),
            ]),
          ],
        );
    },
  });

  /** 2. 侧边栏装饰：冰缘切边高光、极光薄雾、轻飘雪、对角微霜与升腾霜尘。 */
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
        const expanded = !props.isCollapsed;
        return h(
          'div',
          {
            class: frostStyles.sidebarWrap,
            style: styleVars.value,
            'data-wf-sidebar': 'on',
            'data-wf-collapsed': props.isCollapsed ? 'true' : 'false',
          },
          [
            h('div', {class: frostStyles.sidebarBackdropDecor, 'data-wf-sidebar-decor': 'true', 'aria-hidden': 'true'}, [
              h('div', {class: frostStyles.sidebarGlassVeil}),
              h('div', {class: frostStyles.sidebarTopGlow}),
              expanded
                ? h(
                    'div',
                    {class: frostStyles.sidebarTopSnowBox, 'data-wf-sidebar-top-snow': 'true'},
                    renderSnowFlakesLayer(h, SIDEBAR_TOP_SNOW, sidebarTopSnowStyles, reducedMotion.value),
                  )
                : null,
              expanded
                ? h('div', {class: frostStyles.sidebarTopRight, 'data-wf-sidebar-corner': 'top-right'}, [
                    renderFrostCorner(h, uid, 'tr', SIDEBAR_TOP_RIGHT_ART, cornerRenderOptions),
                  ])
                : null,
              expanded
                ? h('div', {class: frostStyles.sidebarCrystalAccent, 'data-wf-sidebar-crystal': 'true'}, [
                    renderIceCrystal(h, uid, 'sb-accent', frostStyles.sidebarCrystalSvg),
                  ])
                : null,
              h('div', {class: frostStyles.sidebarBottomMist}),
              h('div', {class: frostStyles.sidebarBottomLeft, 'data-wf-sidebar-corner': 'bottom-left'}, [
                renderFrostCorner(h, uid, 'bl', SIDEBAR_BOTTOM_LEFT_ART, cornerRenderOptions),
              ]),
              h(
                'div',
                {class: frostStyles.sidebarMotesBox},
                renderSnowFlakesLayer(h, SIDEBAR_MOTES, sidebarMoteStyles, reducedMotion.value),
              ),
              h('div', {class: frostStyles.sidebarIceRim}),
              h('div', {class: frostStyles.sidebarIceRimGlint}),
            ]),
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
        // 收起时必须归零：宿主把侧栏收成 `w-0`（不是图标栏），留 64px 会在最左侧露出
        // 一条没有任何装饰的裸底色，看上去就是一道黑竖带。
        '--wf-sidebar-w': sidebarCollapsed.value ? '0px' : '256px',
      }));

      return () =>
        h(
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
                  renderFrostCorner(h, uid, 'lt', FLANK_TOP_LEFT_ART, cornerRenderOptions),
                ]),
                h('div', {class: frostStyles.flankCornerBottomLeft}, [
                  renderFrostCorner(h, uid, 'lb', FLANK_BOTTOM_LEFT_ART, cornerRenderOptions),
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
                  renderFrostCorner(h, uid, 'rt', FLANK_TOP_RIGHT_ART, cornerRenderOptions),
                ]),
                h('div', {class: frostStyles.flankCornerBottomRight}, [
                  renderFrostCorner(h, uid, 'rb', FLANK_BOTTOM_RIGHT_ART, cornerRenderOptions),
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
    },
  });

  /** 4. 设置页弹窗装饰：顶边积雪檐、上方轻雪带与左上/右下克制对角微霜。 */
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

      return () =>
        h(
          'div',
          {
            class: frostStyles.modalWrap,
            style: styleVars.value,
            'data-wf-modal': 'on',
          },
          [
            h(
              'div',
              {
                class: frostStyles.modalSnowField,
                'data-wf-modal-snow': 'true',
                'aria-hidden': 'true',
              },
              renderSnowFlakesLayer(h, MODAL_SNOW_FLAKES, modalSnowStyles, reducedMotion.value),
            ),
            h(
              'div',
              {
                class: frostStyles.modalSnowCap,
                style: {'--wf-cap-scale': '0.32'},
                'data-wf-modal-cap': 'true',
                'data-reduced-motion': reducedMotion.value ? 'true' : undefined,
                'aria-hidden': 'true',
              },
              renderSnowCap(h, uid, 'mcap', MODAL_SNOW_DRIFT, snowCapRenderOptions),
            ),
            context.slots.default?.(),
            h('div', {class: frostStyles.modalFrostOverlay, 'data-wf-modal-frost': 'true', 'aria-hidden': 'true'}, [
              h('div', {class: frostStyles.modalTopSheen}),
              h('div', {class: frostStyles.modalCornerTopLeft, 'data-wf-modal-corner': 'top-left'}, [
                renderFrostCorner(h, uid, 'tl', MODAL_TOP_LEFT_ART, cornerRenderOptions),
              ]),
              h('div', {class: frostStyles.modalCornerBottomRight, 'data-wf-modal-corner': 'bottom-right'}, [
                renderFrostCorner(h, uid, 'br', MODAL_BOTTOM_RIGHT_ART, cornerRenderOptions),
              ]),
            ]),
          ],
        );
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
