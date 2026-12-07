/**
 * 冬日霜雪（Winter Frost）确定性雪花粒子与冰裂纹样。
 *
 * <p>十个角落各自声明一份蓝图（盒子尺寸、种子、主脉条数、延伸深度、根部宽度与圆角内缩），
 * 由 `frost-crack.ts` 生长出多尺度晶体冰裂与折射冰片；所有坐标与盒子尺寸 1:1 对齐，
 * 配合 `preserveAspectRatio` 钉住角点裁切，绝不拉伸变形。</p>
 */
import {type CrackLayer, type FrostBlueprint, type FrostGrowth, growFrost} from './frost-crack';
import {createSeededRandom, round2} from './random';
import type {Dict, HostVue} from './theme';

export type {FrostParticle} from './frost-crack';

export type SnowDepth = 'far' | 'mid' | 'near';

export type SnowDriftLayerKey = 'back' | 'mid' | 'front';

export interface SnowDriftLayer {
  readonly key: SnowDriftLayerKey;
  readonly d: string;
}

/** 顶部三层立体凹凸积雪轮廓，各层拥有独立雪丘分布与生长上限。 */
export interface SnowDriftArtwork {
  readonly viewBox: string;
  readonly layers: readonly SnowDriftLayer[];
}

export interface SnowCapRenderOptions {
  readonly layerClassMap: Readonly<Record<SnowDriftLayerKey, string>>;
  readonly svgClass?: string;
}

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

/** 一个角落的成品装饰：统一坐标系的冰裂纹样、椭圆霜雾半径与高光描边宽度。 */
export interface CornerArtwork {
  readonly viewBox: string;
  readonly hazeCx: number;
  readonly hazeCy: number;
  readonly hazeRx: number;
  readonly hazeRy: number;
  readonly maskCx: number;
  readonly maskCy: number;
  readonly maskRx: number;
  readonly maskRy: number;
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

export interface FrostCornerRenderOptions {
  readonly svgClass?: string;
  readonly blendClass?: string;
  readonly highlightClass?: string;
  readonly specularClass?: string;
  readonly sparkleClass?: string;
}

/** 角落装饰规格：蓝图负责纹样，其余控制霜雾扩散与高光描边。 */
interface CornerSpec {
  readonly blueprint: FrostBlueprint;
  /** 霜雾半径相对盒长边的比例。 */
  readonly hazeScale?: number;
  /** 纹样淡出遮罩半径相对盒长边的比例。 */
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
  // 锚点钉在角点上：容器变化时纹样按比例缩放并被裁切，绝不被拉成椭圆
  const alignX = isLeft ? 'xMin' : 'xMax';
  const alignY = isTop ? 'YMin' : 'YMax';
  const hazeScale = spec.hazeScale ?? 0.94;
  const fadeScale = spec.fadeScale ?? 0.80;
  return {
    viewBox: `0 0 ${w} ${h}`,
    hazeCx: cx,
    hazeCy: cy,
    hazeRx: Number((w * hazeScale).toFixed(1)),
    hazeRy: Number((h * hazeScale).toFixed(1)),
    maskCx: cx,
    maskCy: cy,
    maskRx: Number((w * fadeScale).toFixed(1)),
    maskRy: Number((h * fadeScale).toFixed(1)),
    specularWidth: spec.specularWidth,
    fit: `${alignX}${alignY} slice`,
    growth,
  };
}

function veinFill(layer: CrackLayer): string {
  if (layer === 'primary') return 'var(--wf-crack-main)';
  if (layer === 'secondary') return 'var(--wf-crack-sub)';
  return 'var(--wf-crack-hairline)';
}

/** 生成四角菱星晶芒路径，在裂纹节点上制造微弱冷冽反光点。 */
function sparklePath(cx: number, cy: number, radius: number): string {
  const inner = round2(radius * 0.24);
  const outer = round2(radius);
  return (
    `M${round2(cx)} ${round2(cy - outer)}` +
    `L${round2(cx + inner)} ${round2(cy - inner)}` +
    `L${round2(cx + outer)} ${round2(cy)}` +
    `L${round2(cx + inner)} ${round2(cy + inner)}` +
    `L${round2(cx)} ${round2(cy + outer)}` +
    `L${round2(cx - inner)} ${round2(cy + inner)}` +
    `L${round2(cx - outer)} ${round2(cy)}` +
    `L${round2(cx - inner)} ${round2(cy - inner)}Z`
  );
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

/** 侧边栏顶部极光带内的细轻飘雪，柔和消隐于工作空间标题前。 */
export const SIDEBAR_TOP_SNOW = generateFlakes(
  50261201,
  [
    {depth: 'far', count: 4, sizeRange: [1.2, 1.8], alphaRange: [0.22, 0.38], durRange: [9.2, 12.6], driftRange: [-5, 6]},
    {depth: 'mid', count: 2, sizeRange: [1.8, 2.4], alphaRange: [0.34, 0.5], durRange: [7.4, 9.6], driftRange: [-7, 7]},
  ],
  108,
);

/** 侧边栏底部缓慢升腾的微霜尘。 */
export const SIDEBAR_MOTES = generateFlakes(
  50261207,
  [
    {depth: 'far', count: 5, sizeRange: [1.3, 1.9], alphaRange: [0.22, 0.4], durRange: [10.5, 14.5], driftRange: [-6, 6]},
    {depth: 'mid', count: 3, sizeRange: [1.9, 2.6], alphaRange: [0.34, 0.52], durRange: [8.2, 11.2], driftRange: [-9, 9]},
  ],
  130,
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

/** 输入框右上角：克制细腻的圆角微霜裂，完全避开正文与按钮。 */
export const INPUT_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [118, 64], seed: 1201, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 4},
  specularWidth: 0.4,
});

/** 输入框左下角：避开加号与模型档位文字，只留柔和角点微霜。 */
export const INPUT_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [104, 56], seed: 2203, veins: 3, reach: 0.52, width: 1.0, edgeFrost: 5, dust: 10, cornerInset: 4},
  specularWidth: 0.38,
});

/** 侧边栏右上角：紧贴窗口顶缘与右缘的轻霜纹，避开 Logo 与导航操作。 */
export const SIDEBAR_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [88, 72], seed: 3307, veins: 3, reach: 0.50, width: 1.0, edgeFrost: 5, dust: 12, cornerInset: 0},
  specularWidth: 0.38,
});

/** 侧边栏左下角：衬在底部设置入口背后的柔和微霜，折叠态自适应缩放。 */
export const SIDEBAR_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [106, 84], seed: 4409, veins: 3, reach: 0.50, width: 1.0, edgeFrost: 5, dust: 12, cornerInset: 0},
  specularWidth: 0.38,
});

/** 消息区左侧上角微霜（主动避让「新会话」标题）。 */
export const FLANK_TOP_LEFT_ART = defineCorner({
  blueprint: {corner: 'tl', box: [120, 120], seed: 5511, veins: 4, reach: 0.50, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0},
  specularWidth: 0.44,
});

/** 消息区左侧下角微霜。 */
export const FLANK_BOTTOM_LEFT_ART = defineCorner({
  blueprint: {corner: 'bl', box: [120, 120], seed: 6613, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0},
  specularWidth: 0.44,
});

/** 消息区右侧上角微霜（主动避让窗口控制图标）。 */
export const FLANK_TOP_RIGHT_ART = defineCorner({
  blueprint: {corner: 'tr', box: [120, 120], seed: 7717, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0},
  specularWidth: 0.44,
});

/** 消息区右侧下角微霜。 */
export const FLANK_BOTTOM_RIGHT_ART = defineCorner({
  blueprint: {corner: 'br', box: [120, 120], seed: 8819, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0},
  specularWidth: 0.44,
});

/** 设置弹窗左上角微霜：贴合大圆角内侧弧线生长，不遮挡标题与导航。 */
export const MODAL_TOP_LEFT_ART = defineCorner({
  blueprint: {corner: 'tl', box: [122, 66], seed: 9923, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 6},
  specularWidth: 0.42,
});

/** 设置弹窗右下角微霜。 */
export const MODAL_BOTTOM_RIGHT_ART = defineCorner({
  blueprint: {corner: 'br', box: [136, 74], seed: 10233, veins: 4, reach: 0.52, width: 1.08, edgeFrost: 6, dust: 14, cornerInset: 6},
  specularWidth: 0.42,
});

/**
 * 渲染单个角落装饰。
 *
 * <p>内部拆为混合本体组（霜雾底、碎冰片切面、冰蓝次表面光晕、三层裂纹与碎霜尘）与
 * 常态高光组（受光偏移亮棱与四角菱星晶芒）；后者保持 `mix-blend-mode: normal`，
 * 保证亮色 `multiply` 模式下纯白高光与晶芒依然晶莹可见。</p>
 */
export function renderFrostCorner(
  h: HostVue['h'],
  uid: string,
  cornerKey: string,
  art: CornerArtwork,
  options?: FrostCornerRenderOptions,
) {
  const hazeId = `${uid}-${cornerKey}-haze`;
  const fadeGradId = `${uid}-${cornerKey}-fade`;
  const maskId = `${uid}-${cornerKey}-mask`;
  const {growth} = art;
  const normalDust = growth.particles.filter(pt => !pt.sparkle);
  const sparkles = growth.particles.filter(pt => pt.sparkle);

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
            cx: 0,
            cy: 0,
            r: 1,
            gradientUnits: 'userSpaceOnUse',
            gradientTransform: `translate(${art.hazeCx} ${art.hazeCy}) scale(${art.hazeRx} ${art.hazeRy})`,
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
            cx: 0,
            cy: 0,
            r: 1,
            gradientUnits: 'userSpaceOnUse',
            gradientTransform: `translate(${art.maskCx} ${art.maskCy}) scale(${art.maskRx} ${art.maskRy})`,
          },
          [
            h('stop', {offset: '0%', 'stop-color': '#ffffff', 'stop-opacity': '1'}),
            h('stop', {offset: '32%', 'stop-color': '#ffffff', 'stop-opacity': '0.72'}),
            h('stop', {offset: '64%', 'stop-color': '#ffffff', 'stop-opacity': '0.18'}),
            h('stop', {offset: '100%', 'stop-color': '#ffffff', 'stop-opacity': '0'}),
          ],
        ),
        h('mask', {id: maskId}, [
          h('rect', {x: 0, y: 0, width: '100%', height: '100%', fill: `url(#${fadeGradId})`}),
        ]),
      ]),
      h('g', {mask: `url(#${maskId})`}, [
        h('g', {class: options?.blendClass}, [
          h('rect', {x: 0, y: 0, width: '100%', height: '100%', fill: `url(#${hazeId})`}),
          ...growth.shards.map((shard, idx) =>
            h('polygon', {
              key: `shard-${idx}`,
              points: shard.points,
              fill: 'var(--wf-shard-fill)',
              opacity: shard.opacity,
            }),
          ),
          ...growth.glows.map((d, idx) =>
            h('path', {
              key: `glow-${idx}`,
              d,
              fill: 'none',
              stroke: 'var(--wf-crack-glow)',
              'stroke-width': round2(art.specularWidth * 2.8),
              'stroke-linecap': 'round',
              'stroke-linejoin': 'round',
            }),
          ),
          ...growth.veins.map((vein, idx) =>
            h('path', {
              key: `vein-${idx}`,
              d: vein.d,
              fill: veinFill(vein.layer),
            }),
          ),
          ...normalDust.map((pt, idx) =>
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
        h('g', {class: options?.highlightClass}, [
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
          ...sparkles.map((pt, idx) =>
            h('path', {
              key: `sp-${idx}`,
              class: options?.sparkleClass,
              d: sparklePath(pt.x, pt.y, pt.r * 1.45),
              fill: 'var(--wf-sparkle-fill)',
              opacity: pt.opacity,
            }),
          ),
        ]),
      ]),
    ],
  );
}

/** 六瓣几何冰晶矢量徽章，用于宽屏消息区两侧与侧边栏暗角微印。 */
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

interface DriftMound {
  readonly center: number;
  readonly sigma: number;
  readonly height: number;
}

interface DriftLayerProfile {
  readonly key: SnowDriftLayerKey;
  readonly moundCount: number;
  readonly minHeight: number;
  readonly maxHeight: number;
  readonly sigmaRange: readonly [number, number];
  readonly baseLip: number;
}

function smoothstep(edge0: number, edge1: number, x: number): number {
  const t = Math.max(0, Math.min(1, (x - edge0) / (edge1 - edge0)));
  return t * t * (3 - 2 * t);
}

/** 根据高斯雪丘叠加与平滑包络生成单层凹凸雪堆闭合路径。 */
function buildDriftLayerPath(
  profile: DriftLayerProfile,
  width: number,
  baselineY: number,
  bottomY: number,
  leftClearance: boolean,
  rand: () => number,
): string {
  const mounds: DriftMound[] = [];
  for (let i = 0; i < profile.moundCount; i += 1) {
    // 在各分段槽位内略微随机抖动中心位置，保证起伏分布错落但不会全挤在一端
    const slot = (i + 0.25 + rand() * 0.55) / profile.moundCount;
    const center = 0.06 + slot * 0.88;
    const sigma = profile.sigmaRange[0] + rand() * (profile.sigmaRange[1] - profile.sigmaRange[0]);
    const height = profile.minHeight + rand() * (profile.maxHeight - profile.minHeight);
    mounds.push({center, sigma, height});
  }

  const phaseA = rand() * Math.PI * 2;
  const phaseB = rand() * Math.PI * 2;
  const sampleCount = 44;
  const ridge: {x: number; y: number}[] = [];

  for (let i = 0; i < sampleCount; i += 1) {
    const u = i / (sampleCount - 1);
    const x = round2(u * width);
    const edgeEnv = Math.pow(Math.sin(Math.PI * u), 0.44);
    const clearanceEnv = leftClearance ? 0.44 + 0.56 * smoothstep(0.06, 0.28, u) : 1;

    let moundSum = 0;
    for (const m of mounds) {
      const dist = (u - m.center) / m.sigma;
      moundSum += m.height * Math.exp(-0.5 * dist * dist);
    }

    const ripple = 1.05 * Math.sin(u * Math.PI * 7 + phaseA) + 0.65 * Math.cos(u * Math.PI * 13 + phaseB);
    const rawHeight = Math.max(profile.baseLip, moundSum + ripple + profile.baseLip);
    const finalHeight = Math.min(baselineY - 1.2, rawHeight * edgeEnv * clearanceEnv);
    ridge.push({x, y: round2(baselineY - finalHeight)});
  }

  let d = `M0 ${bottomY}`;
  const first = ridge[0]!;
  d += `Q0 ${baselineY} ${first.x} ${first.y}`;
  for (let i = 1; i < ridge.length - 1; i += 1) {
    const curr = ridge[i]!;
    const next = ridge[i + 1]!;
    const midX = round2((curr.x + next.x) / 2);
    const midY = round2((curr.y + next.y) / 2);
    d += `Q${curr.x} ${curr.y} ${midX} ${midY}`;
  }
  const last = ridge[ridge.length - 1]!;
  d += `L${last.x} ${last.y}Q${width} ${baselineY} ${width} ${bottomY}Z`;
  return d;
}

/**
 * 生成三层错落起伏的确定性积雪轮廓。
 *
 * <p>`viewBox` 高 `26`、基线在 `y = 24`，底部 `2` 单位顺延至卡片顶边之后，
 * `leftClearance` 开启时压低左侧 `0..28%` 峰值，确保封顶后仍避让左上角工作区按钮。</p>
 */
function buildSnowDrift(spec: {readonly seed: number; readonly leftClearance?: boolean}): SnowDriftArtwork {
  const width = 420;
  const baselineY = 24;
  const bottomY = 26;
  const rand = createSeededRandom(spec.seed);
  const clearance = Boolean(spec.leftClearance);

  const profiles: readonly DriftLayerProfile[] = [
    {key: 'back', moundCount: 5, minHeight: 6.4, maxHeight: 14.2, sigmaRange: [0.08, 0.13], baseLip: 2.5},
    {key: 'mid', moundCount: 6, minHeight: 7.0, maxHeight: 16.8, sigmaRange: [0.055, 0.10], baseLip: 1.8},
    {key: 'front', moundCount: 7, minHeight: 6.2, maxHeight: 15.6, sigmaRange: [0.04, 0.078], baseLip: 1.1},
  ];

  return {
    viewBox: `0 0 ${width} ${bottomY}`,
    layers: profiles.map(profile => ({
      key: profile.key,
      d: buildDriftLayerPath(profile, width, baselineY, bottomY, clearance, rand),
    })),
  };
}

/** 输入框顶部三层凹凸雪堆（左侧压低以避让工作区选择胶囊）。 */
export const INPUT_SNOW_DRIFT = buildSnowDrift({seed: 71024, leftClearance: true});

/** 设置弹窗顶部三层凹凸雪堆。 */
export const MODAL_SNOW_DRIFT = buildSnowDrift({seed: 82048, leftClearance: false});

function capGradientStops(h: HostVue['h'], key: SnowDriftLayerKey) {
  if (key === 'back') {
    return [
      h('stop', {offset: '0%', 'stop-color': 'var(--wf-cap-shadow)'}),
      h('stop', {offset: '68%', 'stop-color': 'var(--wf-cap-mid)'}),
      h('stop', {offset: '100%', 'stop-color': 'var(--wf-cap-base)'}),
    ];
  }
  if (key === 'mid') {
    return [
      h('stop', {offset: '0%', 'stop-color': 'var(--wf-cap-top)'}),
      h('stop', {offset: '56%', 'stop-color': 'var(--wf-cap-mid)'}),
      h('stop', {offset: '100%', 'stop-color': 'var(--wf-cap-base)'}),
    ];
  }
  return [
    h('stop', {offset: '0%', 'stop-color': 'var(--wf-cap-crest)'}),
    h('stop', {offset: '46%', 'stop-color': 'var(--wf-cap-top)'}),
    h('stop', {offset: '100%', 'stop-color': 'var(--wf-cap-mid)'}),
  ];
}

/** 渲染三层立体凹凸雪堆，各层独立 SVG 挂载独立生长动画并按 `uid` 隔离渐变 ID。 */
export function renderSnowCap(
  h: HostVue['h'],
  uid: string,
  capKey: string,
  drift: SnowDriftArtwork,
  options: SnowCapRenderOptions,
) {
  return drift.layers.map(layer => {
    const gradId = `${uid}-${capKey}-${layer.key}`;
    return h(
      'svg',
      {
        key: layer.key,
        class: [options.svgClass, options.layerClassMap[layer.key]],
        viewBox: drift.viewBox,
        preserveAspectRatio: 'none',
        'aria-hidden': 'true',
      },
      [
        h('defs', null, [
          h('linearGradient', {id: gradId, x1: '0', y1: '0', x2: '0', y2: '1'}, capGradientStops(h, layer.key)),
        ]),
        h('path', {d: layer.d, fill: `url(#${gradId})`}),
      ],
    );
  });
}
