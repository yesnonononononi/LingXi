import type { PluginWindowContext } from '../../../frontend/src/plugins/types';
import { PET_GEOMETRY } from './layout';
import { RectHitTester } from './hit/rect-hit-tester';
import { loadPetPrefs, savePetPrefs, type PetPrefs } from './prefs';

export const BLOCKED_BEHAVIORS = Object.freeze(['sleeping', 'drag']);

export interface PetCommand {
  readonly type: string;
  readonly [key: string]: unknown;
}

export interface PetBridge {
  startDrag: (payload: { cursorX: number; cursorY: number }) => Promise<{ ok: boolean; error?: string }>;
  moveDrag: (payload: { cursorX: number; cursorY: number }) => void;
  endDrag: () => Promise<{ ok: boolean; error?: string }>;
  hoverHint: (payload: { x: number; y: number }) => void;
  close: () => Promise<{ ok: boolean; error?: string }>;
  openContextMenu: () => void;
  motionIntent?: (intent: { mode: string; reason: string; behavior?: string }) => Promise<{ ok: boolean; error?: string }>;
  motionSnapshot?: () => Promise<unknown>;
  prefsSet?: (patch: Partial<PetPrefs>) => Promise<{ prefs: PetPrefs; ok: boolean; problems: string[]; changed: boolean }>;
  onCommand: (callback: (command: PetCommand) => void) => () => void;
}

export function createPluginPetBridge(ctx: PluginWindowContext): PetBridge {
  const hitTester = new RectHitTester(PET_GEOMETRY);
  const commandListeners = new Set<(cmd: PetCommand) => void>();

  let dragStartCursor: { x: number; y: number } | null = null;
  let dragStartBounds: { x: number; y: number; width: number; height: number } | null = null;
  let cachedBounds: { x: number; y: number; width: number; height: number } | null = null;
  let lastHit = false;
  let dragging = false;
  let motionMode: 'idle' | 'follow' | 'roam' = 'idle';
  let motionTimer: ReturnType<typeof setInterval> | null = null;
  let lastCursor: { x: number; y: number } | null = null;
  let roamTarget: { x: number; y: number } | null = null;
  let reducedMotion = false;
  /** 最近一次水平位移方向：`-1` 左、`1` 右。运动事实要求每次都给朝向，不能省。 */
  let travelFacing: -1 | 1 = -1;

  void ctx.system.prefersReducedMotion().then((val) => {
    reducedMotion = val;
  });

  const emitCommand = (cmd: PetCommand): void => {
    for (const listener of [...commandListeners]) {
      try {
        listener(cmd);
      } catch {
        // 忽略单个监听异常
      }
    }
  };

  const refreshBounds = async (): Promise<{ x: number; y: number; width: number; height: number }> => {
    const b = await ctx.window.getBounds();
    cachedBounds = b;
    return b;
  };

  const evaluateHit = async (point: { x: number; y: number }): Promise<void> => {
    lastCursor = point;
    if (dragging) {
      if (!lastHit) {
        lastHit = true;
        await ctx.window.setClickThrough(false);
        emitCommand({ type: 'hit-state', hit: true });
      }
      return;
    }
    const bounds = cachedBounds ?? (await refreshBounds());
    const localX = point.x - bounds.x;
    const localY = point.y - bounds.y;
    const hit = hitTester.hitPoint({ x: localX, y: localY });
    if (hit !== lastHit) {
      lastHit = hit;
      await ctx.window.setClickThrough(!hit, { forward: true });
      emitCommand({ type: 'hit-state', hit });
    }
  };

  const stopMotionLoop = (): void => {
    if (motionTimer !== null) {
      clearInterval(motionTimer);
      motionTimer = null;
    }
  };

  const startMotionLoop = (): void => {
    if (motionTimer !== null) return;
    motionTimer = setInterval(() => {
      if (dragging || reducedMotion || motionMode === 'idle' || !cachedBounds) return;
      const cur = cachedBounds;
      let targetX = cur.x;
      let targetY = cur.y;
      if (motionMode === 'follow' && lastCursor) {
        targetX = lastCursor.x - cur.width / 2;
        targetY = lastCursor.y - cur.height / 2;
      } else if (motionMode === 'roam') {
        if (!roamTarget || (Math.abs(roamTarget.x - cur.x) < 6 && Math.abs(roamTarget.y - cur.y) < 6)) {
          const sw = typeof window !== 'undefined' && window.screen ? window.screen.availWidth : 1920;
          const sh = typeof window !== 'undefined' && window.screen ? window.screen.availHeight : 1080;
          roamTarget = {
            x: Math.round(Math.random() * Math.max(0, sw - cur.width)),
            y: Math.round(Math.random() * Math.max(0, sh - cur.height)),
          };
        }
        targetX = roamTarget.x;
        targetY = roamTarget.y;
      }
      const dx = targetX - cur.x;
      const dy = targetY - cur.y;
      const dist = Math.hypot(dx, dy);
      if (dist < 4) {
        emitCommand({
          type: 'motion',
          phase: 'arrived',
          gait: 'none',
          facing: travelFacing,
          pos: { x: cur.x, y: cur.y },
          speedDipPerSec: 0,
          displayId: 0,
        });
        return;
      }
      const speed = motionMode === 'follow' ? 4.5 : 1.8;
      const stepX = (dx / dist) * Math.min(speed, dist);
      const stepY = (dy / dist) * Math.min(speed, dist);
      const nextX = Math.round(cur.x + stepX);
      const nextY = Math.round(cur.y + stepY);
      cachedBounds = { ...cur, x: nextX, y: nextY };
      void ctx.window.setPosition(nextX, nextY);
      if (stepX < -0.2) travelFacing = -1;
      else if (stepX > 0.2) travelFacing = 1;
      // 载荷必须与 window.ts 的 asMotionFact 逐字段对齐（phase/gait/facing 是硬校验）：
      // 早先这里发的是 moving/mode/vx/vy，跨时间被当成非法指令**整条丢弃**，
      // 表现为跟随漫游时不切步态、控制台还被 phase 非法刷屏。
      emitCommand({
        type: 'motion',
        phase: 'moving',
        gait: motionMode === 'follow' ? 'run' : 'walk',
        facing: travelFacing,
        pos: { x: nextX, y: nextY },
        speedDipPerSec: 0,
        displayId: 0,
      });
    }, 32);
  };

  ctx.window.onCursor((point) => {
    void evaluateHit(point);
  }, { intervalMs: 16 });

  ctx.window.onVisibilityChange((visible) => {
    if (visible) {
      void refreshBounds();
    } else {
      stopMotionLoop();
    }
    emitCommand({ type: 'visible', visible });
  });

  ctx.window.onCommand((command) => {
    if (command === 'pet:toggle-visible') {
      void ctx.window.toggle();
      return;
    }
    if (command === 'pet:close') {
      void ctx.window.hide();
      return;
    }
    if (command === 'pet:follow') {
      const cur = loadPetPrefs(ctx.storage);
      const next = savePetPrefs(ctx.storage, { follow: !cur.follow });
      emitCommand({ type: 'prefs', follow: next.follow, roam: next.roam, prefs: next });
      return;
    }
    if (command === 'pet:roam') {
      const cur = loadPetPrefs(ctx.storage);
      const next = savePetPrefs(ctx.storage, { roam: !cur.roam });
      emitCommand({ type: 'prefs', follow: next.follow, roam: next.roam, prefs: next });
    }
  });

  return {
    async startDrag(payload) {
      dragging = true;
      dragStartCursor = { x: payload.cursorX, y: payload.cursorY };
      dragStartBounds = await refreshBounds();
      await ctx.window.beginDrag();
      return { ok: true };
    },
    moveDrag(payload) {
      if (!dragging || !dragStartCursor || !dragStartBounds) return;
      const dx = payload.cursorX - dragStartCursor.x;
      const dy = payload.cursorY - dragStartCursor.y;
      const nextX = Math.round(dragStartBounds.x + dx);
      const nextY = Math.round(dragStartBounds.y + dy);
      cachedBounds = { ...dragStartBounds, x: nextX, y: nextY };
      void ctx.window.setPosition(nextX, nextY);
    },
    async endDrag() {
      dragging = false;
      dragStartCursor = null;
      dragStartBounds = null;
      cachedBounds = await ctx.window.endDrag();
      return { ok: true };
    },
    hoverHint(payload) {
      void evaluateHit(payload);
    },
    async close() {
      await ctx.window.hide();
      return { ok: true };
    },
    openContextMenu() {
      void (async () => {
        const visible = await ctx.window.isVisible();
        const prefs = loadPetPrefs(ctx.storage);
        ctx.window.openContextMenu([
          { id: 'pet:toggle-visible', label: visible ? '隐藏桌宠' : '显示桌宠', type: 'normal' },
          { type: 'separator' },
          { id: 'pet:follow', label: '跟随鼠标', type: 'checkbox', checked: prefs.follow },
          { id: 'pet:roam', label: '自由漫游', type: 'checkbox', checked: prefs.roam },
          { type: 'separator' },
          { id: 'pet:close', label: '关闭桌宠', type: 'normal' },
        ]);
      })();
    },
    async motionIntent(intent) {
      const prefs = loadPetPrefs(ctx.storage);
      if (reducedMotion || BLOCKED_BEHAVIORS.includes(intent.behavior ?? '')) {
        motionMode = 'idle';
        stopMotionLoop();
        return { ok: true };
      }
      if (intent.mode === 'follow' && prefs.follow) {
        motionMode = 'follow';
        await refreshBounds();
        startMotionLoop();
      } else if (intent.mode === 'roam' && prefs.roam) {
        motionMode = 'roam';
        await refreshBounds();
        startMotionLoop();
      } else {
        motionMode = 'idle';
        stopMotionLoop();
      }
      return { ok: true };
    },
    async motionSnapshot() {
      return { mode: motionMode, bounds: cachedBounds };
    },
    async prefsSet(patch) {
      const prev = loadPetPrefs(ctx.storage);
      const next = savePetPrefs(ctx.storage, patch);
      const changed = prev.follow !== next.follow || prev.roam !== next.roam;
      emitCommand({ type: 'prefs', follow: next.follow, roam: next.roam, prefs: next });
      return { prefs: next, ok: true, problems: [], changed };
    },
    onCommand(callback) {
      commandListeners.add(callback);
      const prefs = loadPetPrefs(ctx.storage);
      queueMicrotask(() => {
        callback({ type: 'prefs', follow: prefs.follow, roam: prefs.roam, prefs });
        callback({ type: 'ready', clickThrough: true });
      });
      return () => {
        commandListeners.delete(callback);
      };
    },
  };
}
