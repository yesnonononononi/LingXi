/**
 * 插件悬浮窗口的位置持久化与多显示器钳制（纯函数，零 Electron 依赖）。
 *
 * <p>从桌面悬浮窗实践抽出的通用边界逻辑：记住用户拖放的位置，并在下次打开或
 * 显示器拓扑变化时保证窗口仍然可见，防止无边框且不进任务栏的窗口落到屏幕之外。</p>
 *
 * @module electron/plugin-window-bounds
 */
'use strict';

const fs = require('node:fs');
const path = require('node:path');

const DEFAULT_WIDTH = 360;
const DEFAULT_HEIGHT = 540;
const MAX_DIMENSION = 1200;
const EDGE_MARGIN = 24;
/** 存档坐标在任意屏幕上的可见面积占比低于该阈值时，视为屏幕已拔除并回到默认角落。 */
const MIN_VISIBLE_RATIO = 0.25;

const VALID_PLACEMENTS = new Set(['bottom-right', 'bottom-left', 'top-right', 'top-left', 'center']);

function normalizeDimension(raw, fallback) {
  const num = Number(raw);
  if (!Number.isFinite(num) || num <= 0) return fallback;
  return Math.min(MAX_DIMENSION, Math.max(1, Math.round(num)));
}

function intersectArea(a, b) {
  const left = Math.max(a.x, b.x);
  const top = Math.max(a.y, b.y);
  const right = Math.min(a.x + a.width, b.x + b.width);
  const bottom = Math.min(a.y + a.height, b.y + b.height);
  if (right <= left || bottom <= top) return 0;
  return (right - left) * (bottom - top);
}

/**
 * 将矩形钳制到指定工作区内（尺寸不变；工作区比窗口小时贴左上角）。
 */
function clampRectToWorkArea(rect, area) {
  const maxX = area.x + area.width - rect.width;
  const maxY = area.y + area.height - rect.height;
  return {
    x: Math.round(Math.min(Math.max(rect.x, area.x), Math.max(area.x, maxX))),
    y: Math.round(Math.min(Math.max(rect.y, area.y), Math.max(area.y, maxY))),
    width: rect.width,
    height: rect.height,
  };
}

/**
 * 按 placement 计算工作区内的默认落点。
 */
function defaultRect(size, area, placement = 'bottom-right') {
  const width = normalizeDimension(size?.width, DEFAULT_WIDTH);
  const height = normalizeDimension(size?.height, DEFAULT_HEIGHT);
  const mode = VALID_PLACEMENTS.has(placement) ? placement : 'bottom-right';
  let x;
  let y;
  if (mode === 'center') {
    x = area.x + (area.width - width) / 2;
    y = area.y + (area.height - height) / 2;
  } else {
    const isLeft = mode.endsWith('left');
    const isTop = mode.startsWith('top');
    x = isLeft ? area.x + EDGE_MARGIN : area.x + area.width - width - EDGE_MARGIN;
    y = isTop ? area.y + EDGE_MARGIN : area.y + area.height - height - EDGE_MARGIN;
  }
  return clampRectToWorkArea({ x: Math.round(x), y: Math.round(y), width, height }, area);
}

/**
 * 在显示器列表中挑出与矩形重叠最多的那块屏。
 */
function pickDisplay(rect, displays) {
  let matched = null;
  let bestArea = 0;
  const totalArea = Math.max(1, rect.width * rect.height);
  const list = Array.isArray(displays) ? displays : [];
  for (const display of list) {
    if (!display || !display.workArea) continue;
    const area = intersectArea(rect, display.workArea);
    if (area > bestArea) {
      bestArea = area;
      matched = display;
    }
  }
  return { display: matched, visibleRatio: bestArea / totalArea };
}

/**
 * 纯夹取：把矩形拉回某块可见工作区内，不可见时回落到主显示器默认位置。
 */
function clampIntoWorkArea(rect, displays, primaryArea, placement = 'bottom-right') {
  const width = normalizeDimension(rect?.width, DEFAULT_WIDTH);
  const height = normalizeDimension(rect?.height, DEFAULT_HEIGHT);
  const wanted = { width, height };
  const x = rect ? Number(rect.x) : Number.NaN;
  const y = rect ? Number(rect.y) : Number.NaN;
  if (!Number.isFinite(x) || !Number.isFinite(y)) {
    return defaultRect(wanted, primaryArea, placement);
  }
  const candidate = { x: Math.round(x), y: Math.round(y), width, height };
  const { display, visibleRatio } = pickDisplay(candidate, displays);
  if (!display || visibleRatio < MIN_VISIBLE_RATIO) {
    return defaultRect(wanted, primaryArea, placement);
  }
  return clampRectToWorkArea(candidate, display.workArea);
}

/**
 * 解算插件窗口的启动位置（优先复用有效存档并钳制，无存档或越界时回默认落点）。
 */
function resolveInitialBounds({ saved, size, placement = 'bottom-right', displays, primaryArea }) {
  const width = normalizeDimension(size?.width, DEFAULT_WIDTH);
  const height = normalizeDimension(size?.height, DEFAULT_HEIGHT);
  const savedX = saved ? Number(saved.x) : Number.NaN;
  const savedY = saved ? Number(saved.y) : Number.NaN;
  if (!Number.isFinite(savedX) || !Number.isFinite(savedY)) {
    return defaultRect({ width, height }, primaryArea, placement);
  }
  return clampIntoWorkArea({ x: Math.round(savedX), y: Math.round(savedY), width, height }, displays, primaryArea, placement);
}

function resolveStateFilePath(userDataDir, pluginId, winId) {
  return path.join(path.resolve(String(userDataDir)), 'plugin-window-state', `${pluginId}.${winId}.json`);
}

function readWindowState(filePath) {
  try {
    const parsed = JSON.parse(fs.readFileSync(filePath, 'utf8'));
    return parsed && typeof parsed === 'object' ? parsed : null;
  } catch {
    return null;
  }
}

function writeWindowState(filePath, state) {
  try {
    fs.mkdirSync(path.dirname(filePath), { recursive: true });
    fs.writeFileSync(filePath, `${JSON.stringify(state, null, 2)}\n`, 'utf8');
    return true;
  } catch (err) {
    console.warn(`[plugin-windows] 窗口状态写入失败: path=${filePath}, error=${(err && err.message) || err}`);
    return false;
  }
}

module.exports = {
  DEFAULT_WIDTH,
  DEFAULT_HEIGHT,
  MAX_DIMENSION,
  EDGE_MARGIN,
  MIN_VISIBLE_RATIO,
  VALID_PLACEMENTS,
  normalizeDimension,
  clampRectToWorkArea,
  defaultRect,
  pickDisplay,
  clampIntoWorkArea,
  resolveInitialBounds,
  resolveStateFilePath,
  readWindowState,
  writeWindowState,
};
