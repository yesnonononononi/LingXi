/**
 * 桌宠运动步幅与速率常量（插件侧运动算法真源）。
 */

export const MOTION = Object.freeze({
  tickMs: 16,
  followStartRadiusDip: 220,
  followStopRadiusDip: 96,
  gaitRunRadiusDip: 420,
  gaitWalkRadiusDip: 320,
  walkMinDipPerSec: 56,
  walkMaxDipPerSec: 96,
  runMinDipPerSec: 150,
  runMaxDipPerSec: 240,
  accelDipPerSec2: 480,
  decelDipPerSec2: 960,
  facingFlipHysteresisDip: 24,
  roamMinIntervalMs: 8000,
  roamMaxIntervalMs: 20000,
  roamDwellMs: 4000,
  roamMaxDurationMs: 6000,
  roamCornerBias: 0.5,
  roamMarginDip: 48,
});

export interface MotionPoint {
  readonly x: number;
  readonly y: number;
}

export interface StepTowardOptions {
  readonly from: MotionPoint;
  readonly to: MotionPoint;
  readonly speedLimit: number;
  readonly accel: number;
  readonly currentSpeed?: number;
  readonly dtMs: number;
}

export interface StepTowardResult {
  readonly x: number;
  readonly y: number;
  readonly speed: number;
  readonly arrived: boolean;
}

function requireFiniteNumber(value: unknown, name: string): number {
  if (typeof value !== 'number' || !Number.isFinite(value)) {
    throw new TypeError(`[pet-motion] ${name} 必须是有限数字，实际为 ${String(value)}`);
  }
  return value;
}

function requirePoint(point: unknown, name: string): MotionPoint {
  if (!point || typeof point !== 'object') {
    throw new TypeError(`[pet-motion] ${name} 必须是 {x, y} 对象`);
  }
  const src = point as Record<string, unknown>;
  return {
    x: requireFiniteNumber(src.x, `${name}.x`),
    y: requireFiniteNumber(src.y, `${name}.y`),
  };
}

export function stepToward(options: StepTowardOptions): StepTowardResult {
  if (!options || typeof options !== 'object') {
    throw new TypeError('[pet-motion] stepToward 需要 {from, to, speedLimit, accel, dtMs} 对象');
  }
  const from = requirePoint(options.from, 'stepToward.from');
  const to = requirePoint(options.to, 'stepToward.to');
  const speedLimit = requireFiniteNumber(options.speedLimit, 'stepToward.speedLimit');
  const accel = requireFiniteNumber(options.accel, 'stepToward.accel');
  const currentSpeed =
    options.currentSpeed === undefined ? 0 : requireFiniteNumber(options.currentSpeed, 'stepToward.currentSpeed');
  const dtMs = requireFiniteNumber(options.dtMs, 'stepToward.dtMs');
  if (speedLimit < 0) throw new RangeError(`[pet-motion] stepToward.speedLimit 不能为负，实际为 ${speedLimit}`);
  if (!(accel > 0)) throw new RangeError(`[pet-motion] stepToward.accel 必须 > 0，实际为 ${accel}`);
  if (currentSpeed < 0) throw new RangeError(`[pet-motion] stepToward.currentSpeed 不能为负，实际为 ${currentSpeed}`);
  if (dtMs < 0) throw new RangeError(`[pet-motion] stepToward.dtMs 不能为负，实际为 ${dtMs}`);

  const dx = to.x - from.x;
  const dy = to.y - from.y;
  const remaining = Math.hypot(dx, dy);
  if (remaining === 0) {
    return { x: to.x, y: to.y, speed: 0, arrived: true };
  }
  if (dtMs === 0 || speedLimit === 0) {
    return { x: from.x, y: from.y, speed: currentSpeed, arrived: false };
  }
  const brakeLimit = Math.sqrt(2 * accel * remaining);
  const desiredSpeed = Math.min(speedLimit, brakeLimit);
  const dtSec = dtMs / 1000;
  const speed =
    currentSpeed < desiredSpeed
      ? Math.min(desiredSpeed, currentSpeed + accel * dtSec)
      : Math.max(desiredSpeed, currentSpeed - accel * dtSec);
  const step = speed * dtSec;
  if (!(step > 0)) {
    return { x: from.x, y: from.y, speed, arrived: false };
  }
  if (step >= remaining) {
    return { x: to.x, y: to.y, speed: 0, arrived: true };
  }
  const unitX = dx / remaining;
  const unitY = dy / remaining;
  return {
    x: from.x + unitX * step,
    y: from.y + unitY * step,
    speed,
    arrived: false,
  };
}
