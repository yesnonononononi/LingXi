/**
 * 晶体冰裂纹与冰片切面生成器：从容器角落圆弧与双边错落起裂的多尺度冰霜纹样。
 *
 * <p>相比等距排列的平滑圆头霜针，真实的玻璃/冰面冻裂具有四重特征：
 * <ul>
 *   <li><b>折角解理</b>：主裂纹呈不等长晶体折线，分叉后主脉随之收窄，末端收成锋利零宽尖梢；</li>
 *   <li><b>应力横裂与微裂</b>：近角主脉之间夹生短横向错裂桥，外围辅以发丝级微裂与沿边细晶；</li>
 *   <li><b>折射冰片切面</b>：相邻主裂纹根部围合出多层半透明碎冰切面，呈现立体棱面感；</li>
 *   <li><b>受光偏移亮棱与晶芒</b>：主脊与关键分叉沿左上受光法向微偏生成高光棱，节点点缀四角菱星晶芒。</li>
 * </ul></p>
 *
 * <p>坐标系与容器设计盒像素尺寸 1:1 绑定，配合锚点裁切，绝不因容器宽高比变化而拉伸。</p>
 */
import {createSeededRandom, round2} from './random';

export type FrostCorner = 'tl' | 'tr' | 'bl' | 'br';

/** 裂纹层级：主裂脉、次级分叉/横裂桥、发丝微裂与沿边细晶。 */
export type CrackLayer = 'primary' | 'secondary' | 'hairline';

/** 一条闭合锥形冰裂带。 */
export interface CrackVein {
  readonly d: string;
  readonly layer: CrackLayer;
}

/** 角落半透明冰片折射切面。 */
export interface IceShard {
  readonly points: string;
  readonly opacity: number;
}

/** 沿裂纹走廊散落的碎霜或节点晶芒。 */
export interface FrostParticle {
  readonly x: number;
  readonly y: number;
  readonly r: number;
  readonly opacity: number;
  readonly sparkle?: boolean;
}

/** 单个角落生成结果：切面、裂纹光晕、三层冰裂、受光亮棱与霜尘晶芒。 */
export interface FrostGrowth {
  readonly shards: readonly IceShard[];
  readonly veins: readonly CrackVein[];
  readonly glows: readonly string[];
  readonly specular: readonly string[];
  readonly particles: readonly FrostParticle[];
}

/** 单个角落的蓝图参数：控制起裂密度、延伸深度、根部宽度与圆角内缩。 */
export interface FrostBlueprint {
  readonly corner: FrostCorner;
  readonly seed: number;
  /** 角落像素设计盒 `[宽, 高]`。 */
  readonly box: readonly [number, number];
  /** 主裂脉数量。 */
  readonly veins: number;
  /** 主裂纹相对盒子短边的最大延伸比例（0..1）。 */
  readonly reach: number;
  /** 主裂纹根部最大全宽（像素）。 */
  readonly width: number;
  /** 沿两条边补生的细碎霜晶数量。 */
  readonly edgeFrost: number;
  /** 沿裂纹与近角散落的霜尘总粒数。 */
  readonly dust: number;
  /** 圆角容器（如输入框、弹窗）角点向内缩进的像素值，避免最粗根部被圆角裁掉。 */
  readonly cornerInset?: number;
}

interface Point {
  readonly x: number;
  readonly y: number;
}

interface CrackSample {
  readonly x: number;
  readonly y: number;
  readonly nx: number;
  readonly ny: number;
  readonly half: number;
}

interface PrimaryTraceResult {
  readonly samples: readonly CrackSample[];
  readonly startPoint: Point;
}

interface TraceOptions {
  readonly start: Point;
  readonly angleDeg: number;
  readonly length: number;
  readonly rootWidth: number;
  readonly segments: number;
  readonly bendDeg: number;
  readonly box: readonly [number, number];
  readonly rand: () => number;
}

interface BranchContext {
  readonly blueprint: FrostBlueprint;
  readonly rand: () => number;
  readonly veins: CrackVein[];
  readonly glows: string[];
  readonly specular: string[];
  readonly branchNodes: Point[];
  readonly corridorPoints: Point[];
}

function toRadians(deg: number): number {
  return (deg * Math.PI) / 180;
}

function clamp(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(max, value));
}

function distanceBetween(a: Point, b: Point): number {
  return Math.hypot(a.x - b.x, a.y - b.y);
}

/** 计算盒子角点坐标与向盒内指向的基准方向符号。 */
function cornerFrame(corner: FrostCorner, box: readonly [number, number]) {
  const [w, h] = box;
  const isLeft = corner === 'tl' || corner === 'bl';
  const isTop = corner === 'tl' || corner === 'tr';
  return {
    ox: isLeft ? 0 : w,
    oy: isTop ? 0 : h,
    sx: isLeft ? 1 : -1,
    sy: isTop ? 1 : -1,
  };
}

/**
 * 单位象限偏移映射到盒子像素坐标。
 *
 * <p>`ux`/`uy` 为相对角点沿内向轴的偏移比例（0 在角点，1 在对边）。</p>
 */
function placeFromCorner(corner: FrostCorner, box: readonly [number, number], ux: number, uy: number): Point {
  const frame = cornerFrame(corner, box);
  return {
    x: frame.ox + frame.sx * ux * box[0],
    y: frame.oy + frame.sy * uy * box[1],
  };
}

/** 指向盒子内部对角象限的中心角度（度）。 */
function inwardDiagonalDeg(corner: FrostCorner, box: readonly [number, number]): number {
  const frame = cornerFrame(corner, box);
  return (Math.atan2(frame.sy * Math.min(box[0], box[1]), frame.sx * Math.min(box[0], box[1])) * 180) / Math.PI;
}

/**
 * 锐利多边形锥形裂纹带：保留冰/玻璃解理的硬朗折角与零宽针尖。
 *
 * <p>末端收敛到单一顶点，不再做二次贝塞尔圆角磨平，确保每条分叉与主脉都锋利通透。</p>
 */
function crispRibbonPath(samples: readonly CrackSample[]): string {
  const last = samples[samples.length - 1]!;
  const left: Point[] = [];
  const right: Point[] = [];

  for (let i = 0; i < samples.length - 1; i += 1) {
    const s = samples[i]!;
    left.push({x: s.x + s.nx * s.half, y: s.y + s.ny * s.half});
    right.push({x: s.x - s.nx * s.half, y: s.y - s.ny * s.half});
  }

  const tip: Point = {x: last.x, y: last.y};
  const polygon = [...left, tip, ...right.reverse()];
  let d = `M${round2(polygon[0]!.x)} ${round2(polygon[0]!.y)}`;
  for (let i = 1; i < polygon.length; i += 1) {
    d += `L${round2(polygon[i]!.x)} ${round2(polygon[i]!.y)}`;
  }
  return `${d}Z`;
}

/** 生成脊线路径；`lightOffset` 为正时沿固定左上受光方向微偏，制造立体亮棱。 */
function spinePath(samples: readonly CrackSample[], lightOffset = 0): string {
  const shift = lightOffset / Math.SQRT2;
  const first = samples[0]!;
  let d = `M${round2(first.x - shift)} ${round2(first.y - shift)}`;
  for (let i = 1; i < samples.length; i += 1) {
    const s = samples[i]!;
    d += `L${round2(s.x - shift)} ${round2(s.y - shift)}`;
  }
  return d;
}

/**
 * 沿折线走样生成晶体解理轨迹：不等长步距、顿挫偏转、根部略扩、尖梢收零。
 */
function traceCrack(opts: TraceOptions): readonly CrackSample[] {
  const {start, angleDeg, length, rootWidth, segments, bendDeg, box, rand} = opts;
  const [w, h] = box;
  const pad = 2.5;
  const samples: CrackSample[] = [];

  // 生成不等长分段权重，模拟裂纹受力释放时的快慢顿挫
  const rawWeights: number[] = [];
  let weightSum = 0;
  for (let i = 0; i < segments; i += 1) {
    const weight = 0.62 + rand() * 0.78;
    rawWeights.push(weight);
    weightSum += weight;
  }

  let angle = angleDeg;
  let x = clamp(start.x, 0.2, w - 0.2);
  let y = clamp(start.y, 0.2, h - 0.2);
  let traveled = 0;

  for (let i = 0; i <= segments; i += 1) {
    const progress = traveled / Math.max(length, 1);
    const rad = toRadians(angle);
    // 根部略聚、中段迅速收细为发丝并在末端归零
    const taper = progress < 0.12 ? 1 + (0.12 - progress) * 0.45 : 1;
    const half = i === segments ? 0 : Math.max(0.04, (rootWidth / 2) * Math.pow(1 - progress, 1.6) * taper);
    samples.push({x, y, nx: -Math.sin(rad), ny: Math.cos(rad), half});
    if (i === segments) break;

    const segLen = (rawWeights[i]! / weightSum) * length;
    // 解理折角：交替偏转趋势 + 随机晶体顿挫，避免纯圆弧或单调直线
    const zigSign = i % 2 === 0 ? 1 : -1;
    const delta = zigSign * (0.28 + rand() * 0.72) * bendDeg + (rand() - 0.5) * bendDeg * 0.7;
    angle += delta;
    const nextRad = toRadians(angle);
    const nx = clamp(x + Math.cos(nextRad) * segLen, pad, w - pad);
    const ny = clamp(y + Math.sin(nextRad) * segLen, pad, h - pad);
    traveled += Math.hypot(nx - x, ny - y);
    x = nx;
    y = ny;
  }

  return samples;
}

/**
 * 计算主裂脉起点：贴合圆角内缩弧线并向两条相邻边错落展开，避免聚成一点像蒲公英。
 */
function pickPrimaryStart(
  blueprint: FrostBlueprint,
  index: number,
  total: number,
  rand: () => number,
): {start: Point; angleDeg: number} {
  const {corner, box} = blueprint;
  const [w, h] = box;
  const shortSide = Math.min(w, h);
  const inset = blueprint.cornerInset ?? 0;
  const frame = cornerFrame(corner, box);
  const diagDeg = inwardDiagonalDeg(corner, box);

  // ratio ∈ [0, 1]：0 靠近水平边、0.5 对角线、1 靠近垂直边
  const baseRatio = total <= 1 ? 0.5 : index / (total - 1);
  const ratio = clamp(baseRatio + (rand() - 0.5) * (0.35 / Math.max(total, 2)), 0.04, 0.96);

  // 角弧段起裂 + 沿两边滑移起裂交替，形成自然受力错落
  let offsetX = 0;
  let offsetY = 0;
  if (inset > 0) {
    const theta = (0.12 + ratio * 0.76) * (Math.PI / 2);
    const arcDist = inset * (0.85 + rand() * 0.3);
    offsetX = Math.max(0.8, (1 - Math.sin(theta)) * arcDist * 1.45);
    offsetY = Math.max(0.8, (1 - Math.cos(theta)) * arcDist * 1.45);
  }
  const edgeSlide = (Math.abs(ratio - 0.5) * 2) ** 1.35 * shortSide * (0.24 + rand() * 0.18);
  if (ratio < 0.45) {
    offsetX += edgeSlide;
  } else if (ratio > 0.55) {
    offsetY += edgeSlide;
  }

  const start: Point = {
    x: clamp(frame.ox + frame.sx * offsetX, 0.5, w - 0.5),
    y: clamp(frame.oy + frame.sy * offsetY, 0.5, h - 0.5),
  };

  // 从水平边出发的裂纹偏垂直向内，从垂直边出发的偏水平向内，对角线附近沿 45° 斜切
  const spreadDeg = (ratio - 0.5) * 62 + (rand() - 0.5) * 9;
  const angleDeg = diagDeg + spreadDeg * (frame.sx * frame.sy);
  return {start, angleDeg};
}

/** 从一条已生成的主裂脉中段生出不对称次级分支与发丝微裂。 */
function spawnBranchesFromPrimary(
  samples: readonly CrackSample[],
  rootWidth: number,
  primaryLen: number,
  ctx: BranchContext,
): void {
  const {blueprint, rand, veins, specular, branchNodes, corridorPoints} = ctx;
  const branchCandidates = [1, 2, 3].filter(idx => idx < samples.length - 1);
  if (branchCandidates.length === 0) return;

  // 选择开阔朝向（略偏离贴边一侧），并交替分叉避免乱网
  let prevSide = rand() < 0.5 ? 1 : -1;
  for (const idx of branchCandidates) {
    if (rand() > (idx === 1 ? 0.72 : 0.45)) continue;
    const node = samples[idx]!;
    const nextNode = samples[idx + 1]!;
    const segAngle = (Math.atan2(nextNode.y - node.y, nextNode.x - node.x) * 180) / Math.PI;
    const side = prevSide * -1;
    prevSide = side;

    const branchAngle = segAngle + side * (28 + rand() * 18);
    const branchLen = primaryLen * (0.18 + rand() * 0.12) * (idx === 1 ? 1.0 : 0.78);
    if (branchLen < 3.6) continue;

    const branchWidth = Math.max(0.32, rootWidth * (0.32 + rand() * 0.12));
    const branchSamples = traceCrack({
      start: {x: node.x, y: node.y},
      angleDeg: branchAngle,
      length: branchLen,
      rootWidth: branchWidth,
      segments: 3,
      bendDeg: 10,
      box: blueprint.box,
      rand,
    });

    veins.push({d: crispRibbonPath(branchSamples), layer: 'secondary'});
    // 取分支中段节点作为晶芒候选，避免全部落在靠近边框的第一折上排成一排
    const sparkleAnchor = branchSamples[Math.min(1, branchSamples.length - 1)]!;
    branchNodes.push({x: sparkleAnchor.x, y: sparkleAnchor.y});
    for (const s of branchSamples) corridorPoints.push({x: s.x, y: s.y});

    // 发丝级微裂（hairline）：从次级分支中段生出极细碎裂芒
    if (rand() < 0.58 && branchSamples.length >= 3) {
      const twigAnchor = branchSamples[1]!;
      const twigAngle = branchAngle - side * (22 + rand() * 20);
      const twigLen = branchLen * (0.32 + rand() * 0.22);
      if (twigLen >= 2.6) {
        const twig = traceCrack({
          start: {x: twigAnchor.x, y: twigAnchor.y},
          angleDeg: twigAngle,
          length: twigLen,
          rootWidth: 0.34 + rand() * 0.12,
          segments: 2,
          bendDeg: 9,
          box: blueprint.box,
          rand,
        });
        veins.push({d: crispRibbonPath(twig), layer: 'hairline'});
      }
    }
  }
}

/** 在相邻两条主脉近角节点之间架设横向应力裂隙桥，强化冰面断裂张力。 */
function addTransverseBridges(
  primaryTraces: readonly PrimaryTraceResult[],
  ctx: BranchContext,
): void {
  const {rand, veins, box} = {rand: ctx.rand, veins: ctx.veins, box: ctx.blueprint.box};
  let bridgeCount = 0;

  for (let i = 0; i < primaryTraces.length - 1 && bridgeCount < 2; i += 1) {
    const aSamples = primaryTraces[i]!.samples;
    const bSamples = primaryTraces[i + 1]!.samples;
    const aIdx = Math.min(aSamples.length - 2, 1 + (i % 2));
    const bIdx = Math.min(bSamples.length - 2, 1 + ((i + 1) % 2));
    const aPt = aSamples[aIdx];
    const bPt = bSamples[bIdx];
    if (!aPt || !bPt) continue;

    const span = distanceBetween(aPt, bPt);
    if (span < 5 || span > Math.min(box[0], box[1]) * 0.34) continue;
    if (rand() > 0.68) continue;

    const bridgeAngle = (Math.atan2(bPt.y - aPt.y, bPt.x - aPt.x) * 180) / Math.PI;
    const bridge = traceCrack({
      start: {x: aPt.x, y: aPt.y},
      angleDeg: bridgeAngle,
      length: span * (0.86 + rand() * 0.14),
      rootWidth: 0.34 + rand() * 0.14,
      segments: 2,
      bendDeg: 9,
      box,
      rand,
    });
    veins.push({d: crispRibbonPath(bridge), layer: 'secondary'});
    bridgeCount += 1;
  }
}

/** 沿两条相邻边框补生极细微霜晶，将裂纹簇柔和融入边框边缘。 */
function addEdgeFrostNeedles(blueprint: FrostBlueprint, veins: CrackVein[], rand: () => number): void {
  const {corner, box, edgeFrost} = blueprint;
  const [w, h] = box;
  const shortSide = Math.min(w, h);
  const frame = cornerFrame(corner, box);
  const inset = blueprint.cornerInset ?? 0;

  for (let i = 0; i < edgeFrost; i += 1) {
    const alongHorizontal = i % 2 === 0;
    const t = Math.pow((i + rand() * 0.65) / Math.max(edgeFrost, 1), 1.6);
    const decay = Math.pow(1 - t, 1.5);
    const maxLen = shortSide * 0.16 * (0.28 + 0.72 * decay) * (0.75 + rand() * 0.45);
    if (maxLen < 2.2) continue;

    const edgeOffset = inset * 0.9 + t * (alongHorizontal ? w * 0.76 : h * 0.76);
    const start: Point = alongHorizontal
      ? {x: clamp(frame.ox + frame.sx * edgeOffset, 0.5, w - 0.5), y: clamp(frame.oy + frame.sy * 0.4, 0.5, h - 0.5)}
      : {x: clamp(frame.ox + frame.sx * 0.4, 0.5, w - 0.5), y: clamp(frame.oy + frame.sy * edgeOffset, 0.5, h - 0.5)};

    // 贴边细晶略向角内斜倾，与主裂脉方向呼应
    const inwardBase = alongHorizontal
      ? (Math.atan2(frame.sy, frame.sx * 0.28) * 180) / Math.PI
      : (Math.atan2(frame.sy * 0.28, frame.sx) * 180) / Math.PI;
    const crystal = traceCrack({
      start,
      angleDeg: inwardBase + (rand() - 0.5) * 14,
      length: maxLen,
      rootWidth: 0.48 + decay * 0.38,
      segments: 2,
      bendDeg: 9,
      box,
      rand,
    });
    veins.push({d: crispRibbonPath(crystal), layer: 'hairline'});
  }
}

/** 仅在最贴近角点的内圈围合极淡碎冰片切面，避免出现生硬灰三角。 */
function buildIceShards(
  blueprint: FrostBlueprint,
  primaryTraces: readonly PrimaryTraceResult[],
  rand: () => number,
): readonly IceShard[] {
  const shards: IceShard[] = [];
  const frame = cornerFrame(blueprint.corner, blueprint.box);
  const inset = blueprint.cornerInset ?? 0;
  const anchor: Point = {
    x: round2(frame.ox + frame.sx * Math.max(0.5, inset * 0.55)),
    y: round2(frame.oy + frame.sy * Math.max(0.5, inset * 0.55)),
  };

  for (let i = 0; i < primaryTraces.length - 1; i += 1) {
    const a = primaryTraces[i]!;
    const b = primaryTraces[i + 1]!;
    const a1 = a.samples[1];
    const b1 = b.samples[1];
    if (!a1 || !b1) continue;

    const pts: Point[] = [anchor, a.startPoint, a1, b1, b.startPoint];
    const points = pts.map(p => `${round2(p.x)},${round2(p.y)}`).join(' ');
    const opacity = round2(0.024 + rand() * 0.031);
    shards.push({points, opacity});
  }

  return shards;
}

/** 沿近角与裂纹根部生成细微碎霜尘，最多保留 2 颗极小冰晶针芒。 */
function buildParticles(
  blueprint: FrostBlueprint,
  branchNodes: readonly Point[],
  corridorPoints: readonly Point[],
  rand: () => number,
): readonly FrostParticle[] {
  const list: FrostParticle[] = [];
  const [w, h] = blueprint.box;

  // 1. 节点晶芒：每角最多 2 颗微弱针芒，告别突兀大星
  const shortSide = Math.min(w, h);
  const minSpacing = Math.max(16, shortSide * 0.24);
  const maxSparkles = 2;
  const chosenSparkles: Point[] = [];
  for (const candidate of branchNodes) {
    if (chosenSparkles.length >= maxSparkles) break;
    const cx = clamp(candidate.x, 4, w - 4);
    const cy = clamp(candidate.y, 4, h - 4);
    if (chosenSparkles.some(pt => Math.hypot(pt.x - cx, pt.y - cy) < minSpacing)) continue;
    chosenSparkles.push({x: cx, y: cy});
    list.push({
      x: round2(cx),
      y: round2(cy),
      r: round2(0.62 + rand() * 0.3),
      opacity: round2(0.55 + rand() * 0.25),
      sparkle: true,
    });
  }

  // 2. 更贴近角点与裂纹根部散落的细碎霜尘
  const dustCount = Math.max(0, blueprint.dust - chosenSparkles.length);
  for (let i = 0; i < dustCount; i += 1) {
    let px: number;
    let py: number;
    if (corridorPoints.length > 0 && rand() < 0.6) {
      const anchor = corridorPoints[Math.floor(rand() * Math.min(corridorPoints.length, 10))]!;
      const spread = 3.8;
      px = clamp(anchor.x + (rand() - 0.5) * spread * 2, 1, w - 1);
      py = clamp(anchor.y + (rand() - 0.5) * spread * 2, 1, h - 1);
    } else {
      const nearHorizontal = i % 2 === 0;
      const t = Math.pow(rand(), 2.4) * 0.62;
      const depth = Math.pow(rand(), 2.8) * 0.22;
      const pt = placeFromCorner(blueprint.corner, blueprint.box, nearHorizontal ? t : depth, nearHorizontal ? depth : t);
      px = pt.x;
      py = pt.y;
    }

    list.push({
      x: round2(px),
      y: round2(py),
      r: round2(0.28 + rand() * 0.52),
      opacity: round2(0.16 + rand() * 0.42),
    });
  }

  return list;
}

/** 按蓝图生成单个角落的完整晶体冰裂与冰片切面纹样。 */
export function growFrost(blueprint: FrostBlueprint): FrostGrowth {
  const rand = createSeededRandom(blueprint.seed);
  const [w, h] = blueprint.box;
  const shortSide = Math.min(w, h);
  const ctx: BranchContext = {
    blueprint,
    rand,
    veins: [],
    glows: [],
    specular: [],
    branchNodes: [],
    corridorPoints: [],
  };

  const primaryTraces: PrimaryTraceResult[] = [];
  const count = Math.max(2, blueprint.veins);

  for (let i = 0; i < count; i += 1) {
    const {start, angleDeg} = pickPrimaryStart(blueprint, i, count, rand);
    // 中心裂脉最长、两侧略短，形成有主次节奏的冰花弧扇
    const centerWeight = 1 - Math.abs(i / Math.max(1, count - 1) - 0.5) * 0.55;
    const rawLength = shortSide * blueprint.reach * centerWeight * (0.86 + rand() * 0.28);
    // 沿起裂方向估算到盒内安全边界的距离，保证主脉与尖梢完全在盒内自然收细，不被盒边硬裁
    const rad = toRadians(angleDeg);
    const cosA = Math.cos(rad);
    const sinA = Math.sin(rad);
    const limitX = cosA > 0.05 ? (w * 0.78 - start.x) / cosA : cosA < -0.05 ? (start.x - w * 0.22) / -cosA : shortSide;
    const limitY = sinA > 0.05 ? (h * 0.78 - start.y) / sinA : sinA < -0.05 ? (start.y - h * 0.22) / -sinA : shortSide;
    const primaryLen = Math.max(10, Math.min(rawLength, limitX * 0.82, limitY * 0.82));
    const rootWidth = blueprint.width * (0.76 + centerWeight * 0.3) * (0.9 + rand() * 0.18);

    const samples = traceCrack({
      start,
      angleDeg,
      length: primaryLen,
      rootWidth,
      segments: 5 + (i % 2),
      bendDeg: 11,
      box: blueprint.box,
      rand,
    });

    primaryTraces.push({samples, startPoint: start});
    ctx.veins.push({d: crispRibbonPath(samples), layer: 'primary'});
    ctx.glows.push(spinePath(samples, 0));
    ctx.specular.push(spinePath(samples, 0.32));
    for (const s of samples) ctx.corridorPoints.push({x: s.x, y: s.y});

    spawnBranchesFromPrimary(samples, rootWidth, primaryLen, ctx);
  }

  addTransverseBridges(primaryTraces, ctx);
  addEdgeFrostNeedles(blueprint, ctx.veins, rand);

  // 渲染顺序：发丝微裂 -> 次级分叉/横桥 -> 主裂脉压顶
  const veins = [
    ...ctx.veins.filter(v => v.layer === 'hairline'),
    ...ctx.veins.filter(v => v.layer === 'secondary'),
    ...ctx.veins.filter(v => v.layer === 'primary'),
  ];

  const shards = buildIceShards(blueprint, primaryTraces, rand);
  const particles = buildParticles(blueprint, ctx.branchNodes, ctx.corridorPoints, rand);

  return {
    shards,
    veins,
    glows: ctx.glows,
    specular: ctx.specular,
    particles,
  };
}
