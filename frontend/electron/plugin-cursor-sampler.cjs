/**
 * 多窗口共享的系统光标采样器（零 Electron 硬依赖，可注入时钟与光标源）。
 *
 * <p>多个悬浮插件窗口共享同一条定时器：每拍只调用一次 `screen.getCursorScreenPoint()`，
 * 再扇出给所有当前可见且已订阅的窗口；当所有订阅窗口都隐藏或退订时立即停表，
 * 避免后台空转吃 CPU。</p>
 *
 * @module electron/plugin-cursor-sampler
 */
'use strict';

const DEFAULT_INTERVAL_MS = 16;
const MIN_INTERVAL_MS = 8;

function normalizeInterval(raw) {
  if (raw === undefined || raw === null) return DEFAULT_INTERVAL_MS;
  const num = Number(raw);
  if (!Number.isFinite(num) || num <= 0) return DEFAULT_INTERVAL_MS;
  return Math.max(MIN_INTERVAL_MS, Math.round(num));
}

class SharedCursorSampler {
  /**
   * @param {object} deps
   * @param {() => {x: number, y: number}} deps.getCursorPoint 读取系统光标屏幕坐标
   * @param {{setInterval: Function, clearInterval: Function}} [deps.clock] 定时器实现
   * @param {number} [deps.defaultIntervalMs] 默认采样间隔
   */
  constructor(deps) {
    const options = deps && typeof deps === 'object' ? deps : {};
    if (typeof options.getCursorPoint !== 'function') {
      throw new TypeError('SharedCursorSampler: deps.getCursorPoint 必须是函数');
    }
    this.getCursorPoint = options.getCursorPoint;
    this.clock = options.clock && typeof options.clock.setInterval === 'function' ? options.clock : globalThis;
    this.defaultIntervalMs = normalizeInterval(options.defaultIntervalMs);

    /** @type {Map<string, {visible: boolean, subscribers: Map<number, {intervalMs: number, handler: Function}>}>} */
    this.windows = new Map();
    this.nextSubId = 1;
    this.timer = null;
    this.activeIntervalMs = null;
    this.sampleCount = 0;
  }

  /**
   * 订阅指定窗口的光标坐标流。
   *
   * @param {string} windowKey 窗口池唯一键（如 `pluginId:winId`）
   * @param {(point: {x: number, y: number}) => void} handler 回调
   * @param {{intervalMs?: number, visible?: boolean}} [options]
   * @returns {() => void} 退订函数
   */
  subscribe(windowKey, handler, options = {}) {
    if (typeof handler !== 'function') {
      throw new TypeError('SharedCursorSampler.subscribe: handler 必须是函数');
    }
    let entry = this.windows.get(windowKey);
    if (!entry) {
      entry = {
        visible: options.visible !== false,
        subscribers: new Map(),
      };
      this.windows.set(windowKey, entry);
    } else if (typeof options.visible === 'boolean') {
      entry.visible = options.visible;
    }

    const subId = this.nextSubId++;
    const intervalMs = options.intervalMs !== undefined ? normalizeInterval(options.intervalMs) : this.defaultIntervalMs;
    entry.subscribers.set(subId, { intervalMs, handler });
    this.reconcileTimer();

    return () => {
      const target = this.windows.get(windowKey);
      if (!target) return;
      target.subscribers.delete(subId);
      if (target.subscribers.size === 0) {
        this.windows.delete(windowKey);
      }
      this.reconcileTimer();
    };
  }

  /** 更新窗口可见性；所有订阅窗口都隐藏时自动停表。 */
  setWindowVisible(windowKey, visible) {
    const entry = this.windows.get(windowKey);
    if (!entry) return;
    entry.visible = Boolean(visible);
    this.reconcileTimer();
  }

  /** 窗口销毁时移除其全部订阅并检查是否停表。 */
  removeWindow(windowKey) {
    if (!this.windows.delete(windowKey)) return;
    this.reconcileTimer();
  }

  /** 活跃（可见且有订阅）窗口的最小采样间隔；没有活跃订阅返回 null。 */
  resolveTargetIntervalMs() {
    let minInterval = null;
    for (const entry of this.windows.values()) {
      if (!entry.visible || entry.subscribers.size === 0) continue;
      for (const sub of entry.subscribers.values()) {
        if (minInterval === null || sub.intervalMs < minInterval) {
          minInterval = sub.intervalMs;
        }
      }
    }
    return minInterval;
  }

  isRunning() {
    return this.timer !== null;
  }

  reconcileTimer() {
    const targetInterval = this.resolveTargetIntervalMs();
    if (targetInterval === null) {
      this.stopTimer();
      return;
    }
    if (this.timer !== null && this.activeIntervalMs === targetInterval) {
      return;
    }
    this.stopTimer();
    this.activeIntervalMs = targetInterval;
    this.timer = this.clock.setInterval(() => this.tick(), targetInterval);
  }

  stopTimer() {
    if (this.timer === null) return;
    this.clock.clearInterval(this.timer);
    this.timer = null;
    this.activeIntervalMs = null;
  }

  /** 执行一拍采样并扇出到所有可见订阅者。 */
  tick() {
    let hasActive = false;
    for (const entry of this.windows.values()) {
      if (entry.visible && entry.subscribers.size > 0) {
        hasActive = true;
        break;
      }
    }
    if (!hasActive) {
      this.stopTimer();
      return null;
    }

    const raw = this.getCursorPoint();
    if (!raw || !Number.isFinite(Number(raw.x)) || !Number.isFinite(Number(raw.y))) {
      return null;
    }
    const point = { x: Math.round(Number(raw.x)), y: Math.round(Number(raw.y)) };
    this.sampleCount += 1;

    for (const entry of this.windows.values()) {
      if (!entry.visible || entry.subscribers.size === 0) continue;
      for (const sub of entry.subscribers.values()) {
        try {
          sub.handler(point);
        } catch (err) {
          console.warn(`[plugin-cursor-sampler] 订阅回调异常: ${(err && err.message) || err}`);
        }
      }
    }
    return point;
  }

  dispose() {
    this.windows.clear();
    this.stopTimer();
  }
}

module.exports = {
  DEFAULT_INTERVAL_MS,
  MIN_INTERVAL_MS,
  SharedCursorSampler,
};
