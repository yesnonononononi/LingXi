/**
 * 霜针生成器：贴着容器边缘向内生长的细霜针。
 *
 * <p>为什么不是「裂纹」：早期实现做过从角点放射的裂纹树、也做过同心碎冰网格，
 * 前者在容器里必然变成蒲公英或白色划痕，后者读起来是干裂泥地。真实的玻璃结霜在视觉上是
 * **沿边生长的针状霜晶**：角点处最密最长，沿边向远端逐渐稀疏、变短、末端收细消隐。</p>
 *
 * <p>因此这里的规则只有一条：沿两条相邻边各排一行针，起点贴边、方向朝内、
 * 长度按离角点的距离衰减，角点附近再叠一层更细的羽状短针。每条针输出**带锥度的填充带**，
 * 根部粗、梢部收成一点；等宽描边被非等比容器拉伸后宽度会随方向乱变，正是最初观感粗糙的主因。</p>
 *
 * <p>坐标系是**盒子坐标**：几何直接按该角落的真实像素尺寸生长，viewBox 与盒子等比，
 * 因此不存在拉伸变形。</p>
 */
import {createSeededRandom, round2} from './random';

export type FrostCorner = 'tl' | 'tr' | 'bl' | 'br';

/** 层级：主针用主色，羽状细针用次色，近角更实、远端更虚。 */
export type CrackLayer = 'primary' | 'secondary';

/** 一根霜针：填充带路径（闭合）与所属层级。 */
export interface CrackVein {
  readonly d: string;
  readonly layer: CrackLayer;
}

/** 沿边散落的细碎霜粒。 */
export interface FrostParticle {
  readonly x: number;
  readonly y: number;
  readonly r: number;
  readonly opacity: number;
}

/** 生成结果：霜针、高光与霜粒。 */
export interface FrostGrowth {
  readonly veins: readonly CrackVein[];
  readonly specular: readonly string[];
  readonly particles: readonly FrostParticle[];
}

/** 单个角落的生成参数：同一种视觉语言，靠种子与密度区分出不同纹样。 */
export interface FrostBlueprint {
  readonly corner: FrostCorner;
  readonly seed: number;
  /** 所在角落的像素盒子，几何在此坐标系内生长。 */
  readonly box: readonly [number, number];
  /** 每条边排布的霜针数量：越多越密。 */
  readonly density: number;
  /**
   * 角点处最长霜针占该边内侧厚度的比例。
   *
   * <p>取值 0.5 表示针长最多到容器厚度的一半；过大就会扎进正文区域。</p>
   */
  readonly length: number;
  /** 霜针根部全宽（像素），针尖收细到接近零。 */
  readonly width: number;
  /** 霜粒数量。 */
  readonly dust: number;
}

interface Point {
  readonly x: number;
  readonly y: number;
}

/** 一段针的骨架采样，用于摊成带子。 */
interface NeedleSample {
  readonly x: number;
  readonly y: number;
  readonly nx: number;
  readonly ny: number;
  readonly half: number;
}

/** 一条相邻边：在单位象限里的内向分量与内侧厚度。 */
interface EdgeAxis {
  /** 单位象限内向 x 分量。 */
  readonly iu: number;
  /** 单位象限内向 y 分量。 */
  readonly iv: number;
  /** 该边到对边的像素厚度，即针长上限。 */
  readonly thickness: number;
}

function toRadians(deg: number): number {
  return (deg * Math.PI) / 180;
}

function cornerOrigin(corner: FrostCorner, box: readonly [number, number]): Point {
  const [w, h] = box;
  return {
    x: corner === 'tl' || corner === 'bl' ? 0 : w,
    y: corner === 'tl' || corner === 'tr' ? 0 : h,
  };
}

/**
 * 单位象限坐标映射到盒子内的真实像素。
 *
 * <p>(0,0) 是角点、(1,1) 是对角，横纵各按盒子尺寸缩放，
 * 于是同一份生成逻辑对长方形与正方形角落都成立。</p>
 */
function place(corner: FrostCorner, box: readonly [number, number], ux: number, uy: number): Point {
  const [w, h] = box;
  const isLeft = corner === 'tl' || corner === 'bl';
  const isTop = corner === 'tl' || corner === 'tr';
  return {x: isLeft ? ux * w : w - ux * w, y: isTop ? uy * h : h - uy * h};
}

/**
 * 边的内向法向角（度，SVG 坐标 y 轴向下）。
 *
 * <p>盒子各轴独立缩放，因此不能用单位象限里的角：横向边与纵向边在像素空间里的
 * 法向长度不同，必须按盒子宽高换算，针才真正垂直于边。</p>
 */
function inwardAngle(corner: FrostCorner, box: readonly [number, number], edge: EdgeAxis): number {
  const [w, h] = box;
  const xSign = corner === 'tl' || corner === 'bl' ? 1 : -1;
  const ySign = corner === 'tl' || corner === 'tr' ? 1 : -1;
  return (Math.atan2(edge.iv * ySign * h, edge.iu * xSign * w) * 180) / Math.PI;
}

function midpoint(a: Point, b: Point): Point {
  return {x: (a.x + b.x) / 2, y: (a.y + b.y) / 2};
}

/**
 * 用二次贝塞尔穿过相邻中点闭合折线，把多边形轮廓磨成平滑带子。
 *
 * <p>骨架只有三四个采样点，直接连折线会在转向处露出棱角；
 * 控制点取真实顶点、端点取中点，等于对轮廓做一次低成本圆角。</p>
 */
function smoothClosed(points: readonly Point[]): string {
  const count = points.length;
  const start = midpoint(points[count - 1]!, points[0]!);
  let d = `M${round2(start.x)} ${round2(start.y)}`;
  for (let i = 0; i < count; i += 1) {
    const vertex = points[i]!;
    const next = midpoint(vertex, points[(i + 1) % count]!);
    d += `Q${round2(vertex.x)} ${round2(vertex.y)} ${round2(next.x)} ${round2(next.y)}`;
  }
  return `${d}Z`;
}

/** 骨架采样 → 锥形填充带：一侧法向展开后折回另一侧。 */
function ribbonPath(samples: readonly NeedleSample[]): string {
  const left = samples.map(s => ({x: s.x + s.nx * s.half, y: s.y + s.ny * s.half}));
  const right = samples.map(s => ({x: s.x - s.nx * s.half, y: s.y - s.ny * s.half})).reverse();
  return smoothClosed([...left, ...right]);
}

/** 针脊线，供描边高光复用。 */
function spinePath(samples: readonly NeedleSample[]): string {
  const first = samples[0]!;
  let d = `M${round2(first.x)} ${round2(first.y)}`;
  for (let i = 1; i < samples.length; i += 1) {
    d += `L${round2(samples[i]!.x)} ${round2(samples[i]!.y)}`;
  }
  return d;
}

/**
 * 沿针走样：方向逐段微抖形成自然弯曲，半宽按锥度收细到接近零。
 *
 * <p>针尖必须真的收到接近 0：保住 1px 会读成线段，收成一点才是霜晶。</p>
 */
function traceNeedle(
  start: Point,
  angleDeg: number,
  length: number,
  rootWidth: number,
  bend: number,
  rand: () => number,
): readonly NeedleSample[] {
  const steps = 3;
  const step = length / steps;
  const samples: NeedleSample[] = [];
  let angle = angleDeg;
  let x = start.x;
  let y = start.y;

  for (let i = 0; i <= steps; i += 1) {
    const t = i / steps;
    const rad = toRadians(angle);
    // 指数略大于 1：中段仍有一点厚度，接近针尖才迅速收细
    const half = Math.max(0.05, (rootWidth / 2) * Math.pow(1 - t, 1.2));
    samples.push({x, y, nx: -Math.sin(rad), ny: Math.cos(rad), half});
    if (i === steps) break;
    angle += (rand() - 0.5) * bend;
    x += Math.cos(rad) * step;
    y += Math.sin(rad) * step;
  }

  return samples;
}

/**
 * 沿一条边生成一排主针，并为其中一部分补羽状细针。
 *
 * <p>位置分布用幂偏置：多数针聚在角点附近、越远越稀，与真实结霜的密度梯度一致。
 * 长度随离角点的距离衰减，远端只剩短茬——等长的一排会读成梳齿。</p>
 */
function growEdge(
  blueprint: FrostBlueprint,
  edge: EdgeAxis,
  out: {veins: CrackVein[]; specular: string[]},
  rand: () => number,
): void {
  const {corner, box, density, length, width} = blueprint;
  const baseAngle = inwardAngle(corner, box, edge);
  // 水平边起步点沿 (t, 0) 走，垂直边沿 (0, t) 走
  const alongU = edge.iu === 0 ? 1 : 0;
  const alongV = edge.iv === 0 ? 1 : 0;

  for (let i = 0; i < density; i += 1) {
    // i 均匀再幂偏置，保证不重叠且前段更密
    const t = Math.pow((i + rand() * 0.7) / density, 1.85);
    const start = place(corner, box, alongU * t, alongV * t);
    // 长度衰减：角点最长，向远端迅速缩成短茬
    const decay = Math.pow(1 - t, 1.6);
    const needleLength = Math.min(
      edge.thickness * 0.46,
      edge.thickness * length * (0.16 + 0.84 * decay) * (0.85 + rand() * 0.3),
    );
    if (needleLength < 1.1) continue;

    // 抖动只留极小范围：偏转一大，两条边的针就会交叉成网格，读起来是划痕
    const angle = baseAngle + (rand() - 0.5) * 5;
    const rootWidth = width * (0.55 + decay * 0.45) * (0.85 + rand() * 0.3);
    const main = traceNeedle(start, angle, needleLength, rootWidth, 3.5, rand);
    out.veins.push({d: ribbonPath(main), layer: 'primary'});
    if (out.specular.length < 3 && needleLength > edge.thickness * length * 0.7) {
      // 高光只给最长的那几根：满屏都在闪就不叫高光了
      out.specular.push(spinePath(main));
    }

    // 羽状细针：从主针中段微微斜分出，给整排针一点霜羽层次而不是一排尖刺
    if (rand() < 0.4) {
      const anchor = main[1]!;
      const side = rand() < 0.5 ? -1 : 1;
      const feather = traceNeedle(
        {x: anchor.x, y: anchor.y},
        angle + side * (12 + rand() * 9),
        needleLength * (0.26 + rand() * 0.16),
        rootWidth * 0.46,
        5,
        rand,
      );
      out.veins.push({d: ribbonPath(feather), layer: 'secondary'});
    }
  }
}

/**
 * 沿两条边散落的碎霜：越靠角点越密越亮。
 *
 * <p>霜粒贴在边的内侧，不向画面中央扩散——那是污渍，不是结霜。</p>
 */
function createDust(blueprint: FrostBlueprint, rand: () => number): readonly FrostParticle[] {
  const {corner, box, dust} = blueprint;
  const list: FrostParticle[] = [];
  for (let i = 0; i < dust; i += 1) {
    // 一半落在水平边，一半落在垂直边
    const nearHorizontal = i % 2 === 0;
    const t = Math.pow(rand(), 2.1);
    const depth = Math.pow(rand(), 2.4) * 0.42;
    const ux = nearHorizontal ? t : depth;
    const uy = nearHorizontal ? depth : t;
    const p = place(corner, box, ux, uy);
    list.push({
      x: round2(p.x),
      y: round2(p.y),
      r: round2(0.3 + rand() * 0.72 * (1 - t * 0.5)),
      opacity: round2(0.16 + (1 - t) * 0.5 * (0.6 + rand() * 0.4)),
    });
  }
  return list;
}

/** 按蓝图生成一个角落的完整霜针纹样。 */
export function growFrost(blueprint: FrostBlueprint): FrostGrowth {
  const rand = createSeededRandom(blueprint.seed);
  const [w, h] = blueprint.box;
  const out = {veins: [] as CrackVein[], specular: [] as string[]};

  // 两条相邻边：水平边向内是纵向，垂直边向内是横向
  const edges: readonly EdgeAxis[] = [
    {iu: 0, iv: 1, thickness: h},
    {iu: 1, iv: 0, thickness: w},
  ];
  for (const edge of edges) {
    growEdge(blueprint, edge, out, rand);
  }

  // 羽状细针先画、主针压顶，近角的骨架才更实
  const veins = [...out.veins.filter(v => v.layer === 'secondary'), ...out.veins.filter(v => v.layer === 'primary')];

  return {veins, specular: out.specular, particles: createDust(blueprint, rand)};
}
