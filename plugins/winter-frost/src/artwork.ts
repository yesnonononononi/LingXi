/**
 * 冬日霜雪（Winter Frost）确定性雪花粒子与冰霜纹样。
 *
 * <p>冰裂纹不手写坐标：每个角落只声明一份「蓝图」（种子 / 主脉条数 / 横裂条数 / 张角 / 根部宽度），
 * 由 `frost-crack.ts` 生长出纹样。这样十个角落共享同一套形态语言，又各自不同，
 * 不会退化成镜像复制。蓝图到成品几何的解析集中在 `defineCorner` 一处。</p>
 */
import {growFrost, type FrostBlueprint, type FrostGrowth} from './frost-crack';
import type {Dict, HostVue} from './theme';
import {createSeededRandom} from './random';

export type {FrostParticle} from './frost-crack';

export type SnowDepth = 'far' | 'mid' | 'near';

export interface SnowFlakeSpec {
  readonly x: number;
  readonly size: number;
  readonly alpha: number;
  readonly duration: number;
  readonly delay: number;
  readonly drift: number;
  readonly staticY: number;
  readonly depth: SnowDepth;
}

/** 一个角落的成品装饰：统一坐标系的纹样、霜雾渐变半径与高光描边宽度。 */
export interface CornerArtwork {
  readonly viewBox: string;
  readonly hazeCx: number;
  readonly hazeCy: number;
  readonly hazeR: number;
  readonly maskCx: number;
  readonly maskCy: number;
  readonly maskR: number;
  readonly specularWidth: number;
  /** `preserveAspectRatio` 的对齐锚点：始终钉住角点，缩放时只裁远端、不拉伸纹样。 */
  readonly fit: string;
  readonly growth: FrostGrowth;
}

export interface SnowLayerStyles {
  readonly layerClass: string;
  readonly flakeClass: string;
  readonly depthClassMap: Readonly<Record<SnowDepth, string>>;
}

/** 角落装饰规格：蓝图负责纹样，其余控制霜雾与高光。 */
interface CornerSpec {
  readonly blueprint: FrostBlueprint;
  /** 霜雾半径相对盒长边的比例。 */
  readonly hazeScale?: number;
  /** 纹样淡出半径相对盒长边的比例。 */
  readonly fadeScale?: number;
  readonly specularWidth: number;
}

/** 单层雪花的数量与随机区间。 */
interface FlakeLayer {
  readonly depth: SnowDepth;
  readonly count: number;
  readonly sizeRange: readonly [number, number];
  readonly alphaRange: readonly [number, number];
  readonly durRange: readonly [number, number];
  readonly driftRange: readonly [number, number];
}

function generateFlakes(
  seed: number,
  layers: readonly FlakeLayer[],
  staticYMax: number,
): readonly SnowFlakeSpec[] {
  const rand = createSeededRandom(seed);
  const flakes: SnowFlakeSpec[] = [];
  for (const layer of layers) {
    for (let i = 0; i < layer.count; i += 1) {
      const slotCenter = ((i + 0.5) / layer.count) * 92 + 4;
      const jitterX = (rand() - 0.5) * (82 / layer.count);
      const x = Number(Math.max(2, Math.min(98, slotCenter + jitterX)).toFixed(2));
      const size = Number((layer.sizeRange[0] + rand() * (layer.sizeRange[1] - layer.sizeRange[0])).toFixed(2));
      const alpha = Number((layer.alphaRange[0] + rand() * (layer.alphaRange[1] - layer.alphaRange[0])).toFixed(2));
      const duration = Number((layer.durRange[0] + rand() * (layer.durRange[1] - layer.durRange[0])).toFixed(2));
      const delay = Number((-rand() * duration).toFixed(2));
      const drift = Number((layer.driftRange[0] + rand() * (layer.driftRange[1] - layer.driftRange[0])).toFixed(1));
      const staticY = Math.round(8 + rand() * staticYMax);
      flakes.push({x, size, alpha, duration, delay, drift, staticY, depth: layer.depth});
    }
  }
  return flakes;
}

/** 蓝图转成品：盒子尺寸即 viewBox，角点与渐变中心天然落在真实像素位置。 */
function defineCorner(spec: CornerSpec): CornerArtwork {
  const [w, h] = spec.blueprint.box;
  const growth = growFrost(spec.blueprint);
  const isLeft = spec.blueprint.corner === 'tl' || spec.blueprint.corner === 'bl';
  const isTop = spec.blueprint.corner === 'tl' || spec.blueprint.corner === 'tr';
  const cx = isLeft ? 0 : w;
  const cy = isTop ? 0 : h;
  const scale = Math.max(w, h);
  // 锚点钉在角点上：容器变化时纹样按比例缩放并被裁切，绝不被拉成椭圆
  const alignX = isLeft ? 'xMin' : 'xMax';
  const alignY = isTop ? 'YMin' : 'YMax';
  return {
    viewBox: `0 0 ${w} ${h}`,
    hazeCx: cx,
    hazeCy: cy,
    hazeR: Number((scale * (spec.hazeScale ?? 0.92)).toFixed(1)),
    maskCx: cx,
    maskCy: cy,
    maskR: Number((scale * (spec.fadeScale ?? 1.22)).toFixed(1)),
    specularWidth: spec.specularWidth,
    fit: `${alignX}${alignY} slice`,
    growth,
  };
}

export const INPUT_SNOW_FLAKES = generateFlakes(
  20261204,
  [
    {depth: 'far', count: 14, sizeRange: [1.6, 2.4], alphaRange: [0.34, 0.56], durRange: [9.5, 13.0], driftRange: [-8, 8]},
    {depth: 'mid', count: 11, sizeRange: [2.3, 3.4], alphaRange: [0.54, 0.78], durRange: [7.0, 9.6], driftRange: [-13, 13]},
    {depth: 'near', count: 7, sizeRange: [3.2, 4.4], alphaRange: [0.74, 0.94], durRange: [5.5, 7.2], driftRange: [-18, 18]},
  ],
  124,
);

export const FLANK_SNOW_LEFT = generateFlakes(
  30261205,
  [
    {depth: 'far', count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15.0, 21.0], driftRange: [-10, 12]},
    {depth: 'mid', count: 4, sizeRange: [2.1, 3.0], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-14, 16]},
    {depth: 'near', count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12.0], driftRange: [-16, 18]},
  ],
  520,
);

export const FLANK_SNOW_RIGHT = generateFlakes(
  40261206,
  [
    {depth: 'far', count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15.0, 21.0], driftRange: [-12, 10]},
    {depth: 'mid', count: 4, sizeRange: [2.1, 3.0], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-16, 14]},
    {depth: 'near', count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12.0], driftRange: [-18, 16]},
  ],
  520,
);

export const SIDEBAR_MOTES = generateFlakes(
  50261207,
  [
    {depth: 'far', count: 4, sizeRange: [1.4, 2.0], alphaRange: [0.24, 0.42], durRange: [10.0, 14.0], driftRange: [-7, 7]},
    {depth: 'mid', count: 3, sizeRange: [2.0, 2.8], alphaRange: [0.36, 0.54], durRange: [8.0, 10.8], driftRange: [-10, 10]},
  ],
  140,
);

export const MODAL_SNOW_FLAKES = generateFlakes(
  60261208,
  [
    {depth: 'far', count: 8, sizeRange: [1.5, 2.2], alphaRange: [0.3, 0.5], durRange: [8.5, 11.5], driftRange: [-8, 8]},
    {depth: 'mid', count: 6, sizeRange: [2.2, 3.0], alphaRange: [0.46, 0.72], durRange: [6.4, 8.6], driftRange: [-11, 11]},
    {depth: 'near', count: 4, sizeRange: [2.9, 3.8], alphaRange: [0.64, 0.86], durRange: [5.0, 6.8], driftRange: [-14, 14]},
  ],
  56,
);

/** 输入框右上角：贴边细霜，避开输入正文与状态控件。 */
export const INPUT_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [168, 88], seed: 1201, density: 26, length: 0.3, width: 1.5, dust: 30},
  specularWidth: 0.7,
});

/** 输入框左下角：避开加号与模型档位文字，只留角点结霜。 */
export const INPUT_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [140, 76], seed: 2203, density: 22, length: 0.3, width: 1.4, dust: 26},
  specularWidth: 0.7,
});

/** 侧边栏右上角轻霜纹。 */
export const SIDEBAR_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [112, 96], seed: 3307, density: 18, length: 0.28, width: 1.3, dust: 18},
  specularWidth: 0.65,
});

/** 侧边栏左下角薄雾霜纹，衬在设置入口背后，克制不抢主色。 */
export const SIDEBAR_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [150, 116], seed: 4409, density: 22, length: 0.28, width: 1.4, dust: 22},
  specularWidth: 0.65,
});

/** 消息区左侧上角霜纹。 */
export const FLANK_TOP_LEFT_ART = defineCorner({
  blueprint: {corner: 'tl', box: [176, 176], seed: 5511, density: 30, length: 0.28, width: 1.6, dust: 34},
  specularWidth: 0.75,
});

/** 消息区左侧下角霜纹。 */
export const FLANK_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [176, 176], seed: 6613, density: 28, length: 0.28, width: 1.5, dust: 32},
  specularWidth: 0.75,
});

/** 消息区右侧上角霜纹。 */
export const FLANK_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [176, 176], seed: 7717, density: 30, length: 0.28, width: 1.6, dust: 34},
  specularWidth: 0.75,
});

/** 消息区右侧下角霜纹。 */
export const FLANK_BOTTOM_RIGHT_ART = defineCorner({
  blueprint: {corner: 'br', box: [176, 176], seed: 8819, density: 28, length: 0.28, width: 1.5, dust: 32},
  specularWidth: 0.75,
});

/** 设置弹窗左上角霜纹，不遮挡标题与关闭按钮。 */
export const MODAL_TOP_LEFT_ART = defineCorner({
  blueprint: {corner: 'tl', box: [172, 86], seed: 9923, density: 24, length: 0.3, width: 1.4, dust: 22},
  specularWidth: 0.7,
});

/** 设置弹窗右下角霜纹。 */
export const MODAL_BOTTOM_RIGHT_ART = defineCorner({
  blueprint: {corner: 'br', box: [196, 98], seed: 10233, density: 26, length: 0.3, width: 1.5, dust: 26},
  specularWidth: 0.7,
});

/**
 * 渲染单个角落装饰。
 *
 * <p>霜雾底、淡出遮罩、裂纹带、高光与霜粒共用同一个 viewBox；
 * `preserveAspectRatio` 使用蓝图给出的角点锚定，容器比例与盒子不一致时靠裁切而不靠拉伸。</p>
 */
export function renderFrostCorner(
  h: HostVue['h'],
  uid: string,
  cornerKey: string,
  art: CornerArtwork,
  options?: {readonly svgClass?: string; readonly specularClass?: string},
) {
  const hazeId = `${uid}-${cornerKey}-haze`;
  const fadeGradId = `${uid}-${cornerKey}-fade`;
  const maskId = `${uid}-${cornerKey}-mask`;
  const {growth} = art;

  return h(
    'svg',
    {
      class: options?.svgClass,
      viewBox: art.viewBox,
      preserveAspectRatio: art.fit,
      'aria-hidden': 'true',
    },
    [
      h('defs', null, [
        h(
          'radialGradient',
          {
            id: hazeId,
            cx: art.hazeCx,
            cy: art.hazeCy,
            r: art.hazeR,
            gradientUnits: 'userSpaceOnUse',
          },
          [
            h('stop', {offset: '0%', 'stop-color': 'var(--wf-frost-haze)'}),
            h('stop', {offset: '46%', 'stop-color': 'var(--wf-frost-haze-mid)'}),
            h('stop', {offset: '100%', 'stop-color': 'transparent'}),
          ],
        ),
        h(
          'radialGradient',
          {
            id: fadeGradId,
            cx: art.maskCx,
            cy: art.maskCy,
            r: art.maskR,
            gradientUnits: 'userSpaceOnUse',
          },
          [
            h('stop', {offset: '0%', 'stop-color': '#ffffff', 'stop-opacity': '1'}),
            h('stop', {offset: '50%', 'stop-color': '#ffffff', 'stop-opacity': '0.76'}),
            h('stop', {offset: '84%', 'stop-color': '#ffffff', 'stop-opacity': '0.2'}),
            h('stop', {offset: '100%', 'stop-color': '#ffffff', 'stop-opacity': '0'}),
          ],
        ),
        h('mask', {id: maskId}, [
          h('rect', {x: 0, y: 0, width: '100%', height: '100%', fill: `url(#${fadeGradId})`}),
        ]),
      ]),
      h('rect', {x: 0, y: 0, width: '100%', height: '100%', fill: `url(#${hazeId})`}),
      h('g', {mask: `url(#${maskId})`}, [
        ...growth.veins.map((vein, idx) =>
          h('path', {
            key: `vein-${idx}`,
            d: vein.d,
            fill: vein.layer === 'primary' ? 'var(--wf-crack-main)' : 'var(--wf-crack-sub)',
          }),
        ),
        h(
          'g',
          {class: options?.specularClass},
          growth.specular.map((d, idx) =>
            h('path', {
              key: `spec-${idx}`,
              d,
              fill: 'none',
              stroke: 'var(--wf-crack-specular)',
              'stroke-width': art.specularWidth,
              'stroke-linecap': 'round',
              'stroke-linejoin': 'round',
            }),
          ),
        ),
        ...growth.particles.map((pt, idx) =>
          h('circle', {
            key: `pt-${idx}`,
            cx: pt.x,
            cy: pt.y,
            r: pt.r,
            fill: 'var(--wf-frost-dust)',
            opacity: pt.opacity,
          }),
        ),
      ]),
    ],
  );
}

/** 六瓣几何冰晶矢量徽章，用于宽屏消息区两侧装饰。 */
export function renderIceCrystal(
  h: HostVue['h'],
  uid: string,
  crystalKey: string,
  svgClass?: string,
) {
  const glowId = `${uid}-${crystalKey}-glow`;
  const arms = [0, 60, 120, 180, 240, 300];
  return h(
    'svg',
    {
      class: svgClass,
      viewBox: '0 0 80 80',
      'aria-hidden': 'true',
    },
    [
      h('defs', null, [
        h('radialGradient', {id: glowId, cx: '50%', cy: '50%', r: '50%'}, [
          h('stop', {offset: '0%', 'stop-color': 'var(--wf-crystal-glow)'}),
          h('stop', {offset: '100%', 'stop-color': 'transparent'}),
        ]),
      ]),
      h('circle', {cx: 40, cy: 40, r: 34, fill: `url(#${glowId})`}),
      h(
        'g',
        {
          fill: 'none',
          stroke: 'var(--wf-crystal-stroke)',
          'stroke-linecap': 'round',
          'stroke-linejoin': 'round',
        },
        [
          h('polygon', {
            points: '40,31 47.8,35.5 47.8,44.5 40,49 32.2,44.5 32.2,35.5',
            'stroke-width': '0.9',
          }),
          ...arms.map(deg =>
            h(
              'g',
              {key: deg, transform: `rotate(${deg} 40 40)`},
              [
                h('path', {d: 'M40 31 L40 9', 'stroke-width': '1.05'}),
                h('path', {d: 'M40 16 L34.5 11.5 M40 16 L45.5 11.5', 'stroke-width': '0.85'}),
                h('path', {d: 'M40 23 L35.5 19.2 M40 23 L44.5 19.2', 'stroke-width': '0.8'}),
              ],
            ),
          ),
        ],
      ),
    ],
  );
}

/**
 * 渲染多层飘雪。
 *
 * <p>按深度分三组，同组雪花只有位置与时长不同，动画由 CSS 变量驱动；
 * 减少动效时只保留静态落点，不声明时长与漂移变量。</p>
 */
export function renderSnowFlakesLayer(
  h: HostVue['h'],
  flakes: readonly SnowFlakeSpec[],
  styles: SnowLayerStyles,
  reducedMotion: boolean,
  options?: {readonly staticUsePercent?: boolean},
) {
  const byDepth: Record<SnowDepth, SnowFlakeSpec[]> = {far: [], mid: [], near: []};
  for (const flake of flakes) {
    byDepth[flake.depth].push(flake);
  }

  return (['far', 'mid', 'near'] as const).map(depth =>
    h(
      'div',
      {key: depth, class: styles.layerClass},
      byDepth[depth].map((flake, idx) => {
        const staticUnit = options?.staticUsePercent ? '%' : 'px';
        const staticVal = options?.staticUsePercent
          ? Math.min(92, Math.max(6, Math.round((flake.staticY / 560) * 100)))
          : flake.staticY;
        const style: Dict = {
          '--wf-x': `${flake.x}%`,
          '--wf-size': `${flake.size}px`,
          '--wf-alpha': String(flake.alpha),
          '--wf-static-y': `${staticVal}${staticUnit}`,
        };
        if (!reducedMotion) {
          style['--wf-dur'] = `${flake.duration}s`;
          style['--wf-delay'] = `${flake.delay}s`;
          style['--wf-drift'] = `${flake.drift}px`;
        }
        return h('span', {
          key: `${depth}-${idx}`,
          class: [styles.flakeClass, styles.depthClassMap[depth]],
          style,
        });
      }),
    ),
  );
}
