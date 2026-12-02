/* #bundle-source-hash: 3f9c2fab71789dfdb1e1d865572d268a5d8ffcf5 */
const Fi = { left: 0.01758, top: 0.05208, right: 0.99609, bottom: 0.94727 }, Ri = 208, Ci = 234, Li = 156, qi = { top: 24, right: 56, bottom: 18, left: 56 }, Di = 16, ji = 72, Vi = {
  version: 5,
  canvasWidth: 2048,
  canvasHeight: 3072,
  visibleRatioY: 0.89518,
  visibleBounds: Fi,
  inkHeight: Ri,
  artHeight: Ci,
  artWidth: Li,
  effectMargin: qi,
  glowPad: Di,
  bubbleHeight: ji
}, Bi = 2 / 3;
function O(s, e, t, i = Number.POSITIVE_INFINITY) {
  const r = Number(s);
  if (!Number.isFinite(r))
    throw new TypeError(`[pet-geometry] 字段 ${e} 必须是有限数值，实际为 ${String(s)}`);
  if (r < t || r > i)
    throw new RangeError(`[pet-geometry] 字段 ${e} 必须落在 [${t}, ${i}]，实际为 ${r}`);
  return r;
}
function Hi(s, e) {
  const t = O(e, "glowPad", 0);
  if (s == null)
    return { top: t, right: t, bottom: t, left: t };
  if (typeof s != "object")
    throw new TypeError("[pet-geometry] effectMargin 必须是对象（四边数值）");
  const i = s;
  return {
    top: O(i.top, "effectMargin.top", 0),
    right: O(i.right, "effectMargin.right", 0),
    bottom: O(i.bottom, "effectMargin.bottom", 0),
    left: O(i.left, "effectMargin.left", 0)
  };
}
function Ui(s) {
  if (!s || typeof s != "object") throw new TypeError("[pet-geometry] 真源必须是对象");
  const e = s, t = e.visibleBounds;
  if (!t || typeof t != "object") throw new TypeError("[pet-geometry] 缺少 visibleBounds");
  const i = t, r = {
    version: O(e.version, "version", 1),
    canvasWidth: O(e.canvasWidth, "canvasWidth", 1),
    canvasHeight: O(e.canvasHeight, "canvasHeight", 1),
    visibleRatioY: O(e.visibleRatioY, "visibleRatioY", 1e-4, 1),
    visibleBounds: {
      left: O(i.left, "visibleBounds.left", 0, 1),
      top: O(i.top, "visibleBounds.top", 0, 1),
      right: O(i.right, "visibleBounds.right", 0, 1),
      bottom: O(i.bottom, "visibleBounds.bottom", 0, 1)
    },
    inkHeight: O(e.inkHeight, "inkHeight", 1),
    artHeight: O(e.artHeight, "artHeight", 3),
    artWidth: O(e.artWidth, "artWidth", 2),
    effectMargin: Hi(e.effectMargin, O(e.glowPad, "glowPad", 0)),
    glowPad: O(e.glowPad, "glowPad", 0),
    bubbleHeight: O(e.bubbleHeight, "bubbleHeight", 0)
  };
  if (r.visibleBounds.right <= r.visibleBounds.left)
    throw new RangeError("[pet-geometry] visibleBounds 必须满足 right > left");
  if (r.visibleBounds.bottom <= r.visibleBounds.top)
    throw new RangeError("[pet-geometry] visibleBounds 必须满足 bottom > top");
  if (Math.abs(r.artWidth / r.artHeight - Bi) > 1e-4)
    throw new RangeError(
      `[pet-geometry] 立绘箱必须是 2:3，实际 artWidth/artHeight=${r.artWidth}/${r.artHeight}`
    );
  return r;
}
const T = Ui(Vi);
function Ne(s = T) {
  return { x: s.effectMargin.left, y: s.effectMargin.top + s.bubbleHeight };
}
function zi(s = T) {
  const e = Ne(s), t = s.visibleBounds;
  return {
    x: e.x + s.artWidth * t.left,
    y: e.y + s.artHeight * t.top,
    width: s.artWidth * (t.right - t.left),
    height: s.artHeight * (t.bottom - t.top)
  };
}
function Vs(s, e, t) {
  const i = Ne(s);
  return { u: (e - i.x) / s.artWidth, v: (t - i.y) / s.artHeight };
}
function Xi(s, e, t) {
  const i = Ne(s);
  return { x: i.x + s.artWidth * e, y: i.y + s.artHeight * t };
}
function Yi(s = T) {
  const e = s.effectMargin;
  return {
    "--pet-art-w": `${s.artWidth}px`,
    "--pet-art-h": `${s.artHeight}px`,
    "--pet-art-glow-pad": `${s.glowPad}px`,
    "--pet-effect-top": `${e.top}px`,
    "--pet-effect-right": `${e.right}px`,
    "--pet-effect-bottom": `${e.bottom}px`,
    "--pet-effect-left": `${e.left}px`,
    "--pet-art-bubble-h": `${s.bubbleHeight}px`,
    "--pet-ink-h": `${s.inkHeight}px`,
    "--pet-canvas-w": String(s.canvasWidth),
    "--pet-canvas-h": String(s.canvasHeight)
  };
}
class Bs {
  /**
   * 构造矩形命中实现。
   *
   * @param geometry 初始几何（缺省用真源单例）
   */
  constructor(e = T) {
    this.kind = "rect", this.ready = !0, this.box = null, this.setGeometry(e);
  }
  /**
   * 注入几何：用可见包围盒作为命中矩形。
   *
   * @param geometry 几何真源
   */
  setGeometry(e) {
    if (!e) throw new TypeError("RectHitTester.setGeometry 需要几何对象");
    this.box = zi(e);
  }
  /**
   * 判定命中（闭区间：边界上的点算命中，避免"贴着尾巴挪一下就掉"）。
   *
   * @param viewX 视口 x（CSS px）
   * @param viewY 视口 y（CSS px）
   * @returns 是否命中
   */
  test(e, t) {
    const i = this.box;
    return !i || !Number.isFinite(e) || !Number.isFinite(t) ? !1 : e >= i.x && e <= i.x + i.width && t >= i.y && t <= i.y + i.height;
  }
  /**
   * 轮轮廓变化通知：矩形无需重建（几何变了会走 {@link setGeometry}）。
   *
   * @param _reason 变化原因（本实现不使用）
   */
  invalidate(e) {
  }
  /** 当前命中矩形（测试与调试面板用）。 */
  get bounds() {
    return this.box;
  }
  /** 释放：丢掉几何引用。 */
  dispose() {
    this.box = null;
  }
}
const Gi = Object.freeze({
  follow: !1,
  roam: !0
}), Hs = "prefs";
function Wi(s) {
  const e = s && typeof s == "object" ? s : {};
  return {
    follow: e.follow === !0,
    roam: e.roam !== !1
  };
}
function he(s) {
  return Wi(s.get(Hs, Gi));
}
function pt(s, e) {
  const t = he(s), i = {
    follow: typeof e.follow == "boolean" ? e.follow : t.follow,
    roam: typeof e.roam == "boolean" ? e.roam : t.roam
  };
  return s.set(Hs, i), i;
}
const Ki = Object.freeze(["sleeping", "drag"]);
function Ji(s) {
  const e = new Bs(T), t = /* @__PURE__ */ new Set();
  let i = null, r = null, n = null, a = !1, o = !1, l = "idle", c = null, p = null, u = null, f = !1, g = -1;
  s.system.prefersReducedMotion().then((d) => {
    f = d;
  });
  const y = (d) => {
    for (const b of [...t])
      try {
        b(d);
      } catch {
      }
  }, w = async () => {
    const d = await s.window.getBounds();
    return n = d, d;
  }, m = async (d) => {
    if (p = d, o) {
      a || (a = !0, await s.window.setClickThrough(!1), y({ type: "hit-state", hit: !0 }));
      return;
    }
    const b = n ?? await w(), v = d.x - b.x, M = d.y - b.y, I = e.hitPoint({ x: v, y: M });
    I !== a && (a = I, await s.window.setClickThrough(!I, { forward: !0 }), y({ type: "hit-state", hit: I }));
  }, x = () => {
    c !== null && (clearInterval(c), c = null);
  }, h = () => {
    c === null && (c = setInterval(() => {
      if (o || f || l === "idle" || !n) return;
      const d = n;
      let b = d.x, v = d.y;
      if (l === "follow" && p)
        b = p.x - d.width / 2, v = p.y - d.height / 2;
      else if (l === "roam") {
        if (!u || Math.abs(u.x - d.x) < 6 && Math.abs(u.y - d.y) < 6) {
          const $ = typeof window < "u" && window.screen ? window.screen.availWidth : 1920, F = typeof window < "u" && window.screen ? window.screen.availHeight : 1080;
          u = {
            x: Math.round(Math.random() * Math.max(0, $ - d.width)),
            y: Math.round(Math.random() * Math.max(0, F - d.height))
          };
        }
        b = u.x, v = u.y;
      }
      const M = b - d.x, I = v - d.y, R = Math.hypot(M, I);
      if (R < 4) {
        y({
          type: "motion",
          phase: "arrived",
          gait: "none",
          facing: g,
          pos: { x: d.x, y: d.y },
          speedDipPerSec: 0,
          displayId: 0
        });
        return;
      }
      const ee = l === "follow" ? 4.5 : 1.8, te = M / R * Math.min(ee, R), oe = I / R * Math.min(ee, R), le = Math.round(d.x + te), _ = Math.round(d.y + oe);
      n = { ...d, x: le, y: _ }, s.window.setPosition(le, _), te < -0.2 ? g = -1 : te > 0.2 && (g = 1), y({
        type: "motion",
        phase: "moving",
        gait: l === "follow" ? "run" : "walk",
        facing: g,
        pos: { x: le, y: _ },
        speedDipPerSec: 0,
        displayId: 0
      });
    }, 32));
  };
  return s.window.onCursor((d) => {
    m(d);
  }, { intervalMs: 16 }), s.window.onVisibilityChange((d) => {
    d ? w() : x(), y({ type: "visible", visible: d });
  }), s.window.onCommand((d) => {
    if (d === "pet:toggle-visible") {
      s.window.toggle();
      return;
    }
    if (d === "pet:close") {
      s.window.hide();
      return;
    }
    if (d === "pet:follow") {
      const b = he(s.storage), v = pt(s.storage, { follow: !b.follow });
      y({ type: "prefs", follow: v.follow, roam: v.roam, prefs: v });
      return;
    }
    if (d === "pet:roam") {
      const b = he(s.storage), v = pt(s.storage, { roam: !b.roam });
      y({ type: "prefs", follow: v.follow, roam: v.roam, prefs: v });
    }
  }), {
    async startDrag(d) {
      return o = !0, i = { x: d.cursorX, y: d.cursorY }, r = await w(), await s.window.beginDrag(), { ok: !0 };
    },
    moveDrag(d) {
      if (!o || !i || !r) return;
      const b = d.cursorX - i.x, v = d.cursorY - i.y, M = Math.round(r.x + b), I = Math.round(r.y + v);
      n = { ...r, x: M, y: I }, s.window.setPosition(M, I);
    },
    async endDrag() {
      return o = !1, i = null, r = null, n = await s.window.endDrag(), { ok: !0 };
    },
    hoverHint(d) {
      m(d);
    },
    async close() {
      return await s.window.hide(), { ok: !0 };
    },
    openContextMenu() {
      (async () => {
        const d = await s.window.isVisible(), b = he(s.storage);
        s.window.openContextMenu([
          { id: "pet:toggle-visible", label: d ? "隐藏桌宠" : "显示桌宠", type: "normal" },
          { type: "separator" },
          { id: "pet:follow", label: "跟随鼠标", type: "checkbox", checked: b.follow },
          { id: "pet:roam", label: "自由漫游", type: "checkbox", checked: b.roam },
          { type: "separator" },
          { id: "pet:close", label: "关闭桌宠", type: "normal" }
        ]);
      })();
    },
    async motionIntent(d) {
      const b = he(s.storage);
      return f || Ki.includes(d.behavior ?? "") ? (l = "idle", x(), { ok: !0 }) : (d.mode === "follow" && b.follow ? (l = "follow", await w(), h()) : d.mode === "roam" && b.roam ? (l = "roam", await w(), h()) : (l = "idle", x()), { ok: !0 });
    },
    async motionSnapshot() {
      return { mode: l, bounds: n };
    },
    async prefsSet(d) {
      const b = he(s.storage), v = pt(s.storage, d), M = b.follow !== v.follow || b.roam !== v.roam;
      return y({ type: "prefs", follow: v.follow, roam: v.roam, prefs: v }), { prefs: v, ok: !0, problems: [], changed: M };
    },
    onCommand(d) {
      t.add(d);
      const b = he(s.storage);
      return queueMicrotask(() => {
        d({ type: "prefs", follow: b.follow, roam: b.roam, prefs: b }), d({ type: "ready", clickThrough: !0 });
      }), () => {
        t.delete(d);
      };
    }
  };
}
const Qi = {
  request(s) {
    return typeof requestAnimationFrame == "function" ? requestAnimationFrame(() => s()) : globalThis.setTimeout(s, 16);
  },
  cancel(s) {
    if (typeof cancelAnimationFrame == "function") {
      cancelAnimationFrame(s);
      return;
    }
    globalThis.clearTimeout(s);
  }
};
class Zi {
  /**
   * 构造命中管线。
   *
   * @param tester 命中实现
   * @param callback 变化回调
   * @param frames 帧调度器（测试注入）
   */
  constructor(e, t, i = Qi) {
    if (this.pending = null, this.frame = 0, this.current = !1, this.disposed = !1, !e) throw new TypeError("HitPipeline 需要一个 HitTester");
    if (!t || typeof t.onHitChange != "function")
      throw new TypeError("HitPipeline 需要 onHitChange 回调");
    this.tester = e, this.callback = t, this.frames = i;
  }
  /** 当前命中状态（本地视角）。 */
  get hit() {
    return this.current;
  }
  /** 是否有帧在排队（测试用）。 */
  get framePending() {
    return this.frame !== 0;
  }
  /**
   * 喂一个坐标，每帧最多判定一次。
   *
   * @param viewX 视口 x（CSS px）
   * @param viewY 视口 y（CSS px）
   */
  schedule(e, t) {
    this.disposed || (this.pending = { x: e, y: t }, !this.frame && (this.frame = this.frames.request(() => {
      this.frame = 0;
      const i = this.pending;
      this.pending = null, i && this.emit(this.tester.test(i.x, i.y));
    })));
  }
  /**
   * 对齐主进程回执（权威值，不再回声）。
   *
   * @param hit 主进程认为的命中状态
   */
  reconcileFromMain(e) {
    this.current = e === !0;
  }
  /**
   * 强制回到"未命中"（**仅影响诊断回调**）。
   *
   * <p>M2 重构前这里会经 `reportHit(false)` 把窗口切回穿透，而"切回穿透"本身又在 DOM 层
   * 制造 enter/leave ⇒ 同一个状态既因又果。现在渲染层没有上报通道，本方法只把本地视角
   * 复位，不会改变窗口状态。</p>
   */
  reset() {
    this.frame && (this.frames.cancel(this.frame), this.frame = 0), this.pending = null, this.emit(!1);
  }
  /** 释放：取消排队帧并丢掉待判定坐标。 */
  dispose() {
    this.disposed = !0, this.frame && (this.frames.cancel(this.frame), this.frame = 0), this.pending = null;
  }
  /**
   * 值变化才回调。
   *
   * @param next 新状态
   */
  emit(e) {
    e !== this.current && (this.current = e, this.callback.onHitChange(e));
  }
}
const er = "main", Wt = {
  /** 命中：窗口可交互。 */
  interactive: "可交互",
  /** 未命中：窗口穿透。 */
  passThrough: "穿透中"
};
function tr(s, e) {
  if (!s) return;
  const t = e === !0;
  s.root && (s.root.dataset.hitSource = er), s.art && s.art.classList.toggle("is-hit", t), s.badge && (s.badge.textContent = t ? Wt.interactive : Wt.passThrough, s.badge.classList.toggle("is-hit", t));
}
const sr = 1, ir = "lingxi-pet-p1-layers", rr = !0, nr = "lxa://pet-p1/", ar = { width: 2048, height: 3072 }, or = { width: 1024, height: 1536 }, lr = { x: 1024, y: 2908 }, cr = ["1x", "2x"], pr = [{ layerId: "underpainting", role: "support", z: 0, parent: "root", pivot: { u: 0.5, v: 0.9466145833333334 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "support/underpainting", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/underpainting@1x.webp", url: "lxa://pet-p1/layers/underpainting@1x.webp", width: 160, height: 240, bytes: 2764, sha256: "2f9d61451582a7fcdb489a3705c91a97ee34b856f6967307fe8bea2afafe60b7", format: "webp-lossless" }, "2x": { file: "layers/underpainting@2x.webp", url: "lxa://pet-p1/layers/underpainting@2x.webp", width: 320, height: 480, bytes: 7864, sha256: "1413d5eb1594e26ba9a9fbd4c144a8146b54c93ac36f2ff8aad63e3d50dd6624", format: "webp-lossless" } }, required: !0 }, { layerId: "tail-base", role: "animatable", z: 10, parent: "root", pivot: { u: 0.64453125, v: 0.7682291666666666 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, allowedRegion: { x: 1180, y: 2040, width: 866, height: 680 }, source: "01_tail_base", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/tail-base@1x.webp", url: "lxa://pet-p1/layers/tail-base@1x.webp", width: 160, height: 240, bytes: 4344, sha256: "3c79baea717bab40fb3e90deefdb16d3ae5f5d98e10fb29c60049d0b2b74a1ee", format: "webp-lossless" }, "2x": { file: "layers/tail-base@2x.webp", url: "lxa://pet-p1/layers/tail-base@2x.webp", width: 320, height: 480, bytes: 9976, sha256: "c09feceea7639c9440471345b49e91797ee4a02c8f982bea7409016b9a537694", format: "webp-lossless" } }, required: !0 }, { layerId: "tail-tip", role: "animatable", z: 15, parent: "tail-base", pivot: { u: 0.8984375, v: 0.703125 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, allowedRegion: { x: 1400, y: 1560, width: 646, height: 630 }, source: "02_tail_tip", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/tail-tip@1x.webp", url: "lxa://pet-p1/layers/tail-tip@1x.webp", width: 160, height: 240, bytes: 2718, sha256: "126f5f5a8b238b294626f8e705264949ad07bfa836c60082762fcb8141938780", format: "webp-lossless" }, "2x": { file: "layers/tail-tip@2x.webp", url: "lxa://pet-p1/layers/tail-tip@2x.webp", width: 320, height: 480, bytes: 7594, sha256: "8d453b10df8c9a115a1b13d2b095ac0a00f668fd9c1a97d72560b9690124db8c", format: "webp-lossless" } }, required: !0 }, { layerId: "ear-left", role: "animatable", z: 20, parent: "root", pivot: { u: 0.236328125, v: 0.23046875 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "03_ear_left", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/ear-left@1x.webp", url: "lxa://pet-p1/layers/ear-left@1x.webp", width: 160, height: 240, bytes: 3136, sha256: "1721b078f99c69c179aea9a53b20e202dba52a67cbca7154fa60fa2c8a07b0b5", format: "webp-lossless" }, "2x": { file: "layers/ear-left@2x.webp", url: "lxa://pet-p1/layers/ear-left@2x.webp", width: 320, height: 480, bytes: 9174, sha256: "e45f280a5cfeaed6e47a5f645b7df95b6d3e5c4e4b7d141f669565653aeacd71", format: "webp-lossless" } }, required: !0 }, { layerId: "ear-right", role: "animatable", z: 25, parent: "root", pivot: { u: 0.6875, v: 0.22786458333333334 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "04_ear_right", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/ear-right@1x.webp", url: "lxa://pet-p1/layers/ear-right@1x.webp", width: 160, height: 240, bytes: 3336, sha256: "048d22edb741ed7f3dee543b08db25d1874a9efc45991aad68471f7a000c7efd", format: "webp-lossless" }, "2x": { file: "layers/ear-right@2x.webp", url: "lxa://pet-p1/layers/ear-right@2x.webp", width: 320, height: 480, bytes: 9858, sha256: "820bcf561c6f620181be1796f9f07dcad70780685555e5003574b360a53f34d4", format: "webp-lossless" } }, required: !0 }, { layerId: "body-occluder", role: "support", z: 30, parent: "root", pivot: { u: 0.5, v: 0.9466145833333334 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "support/body-occluder", blend: "normal", opacity: 1, occludes: ["tail-base", "tail-tip", "ear-left", "ear-right"], files: { "1x": { file: "layers/body-occluder@1x.webp", url: "lxa://pet-p1/layers/body-occluder@1x.webp", width: 160, height: 240, bytes: 39472, sha256: "470289e2c9e3d618a7f9f06548ad3b47946309f5d6d025a5434c78b42f2e010b", format: "webp-lossless" }, "2x": { file: "layers/body-occluder@2x.webp", url: "lxa://pet-p1/layers/body-occluder@2x.webp", width: 320, height: 480, bytes: 120868, sha256: "94c0457613cb9ba63b0e92d2098e9b364a03e2934fc1f39fb478e27487c4bbdc", format: "webp-lossless" } }, required: !0 }, { layerId: "face", role: "animatable", z: 32, parent: "root", pivot: { u: 0.5, v: 0.5 }, rect: { x: 560, y: 1064, width: 792, height: 400 }, source: "face", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "face/neutral@1x.webp", url: "lxa://pet-p1/face/neutral@1x.webp", width: 198, height: 100, bytes: 26142, sha256: "821b0bda0240041be80d648acd9301248dac4f915a50f90b2284e7c4f1f3b9b4", format: "webp-lossless" }, "2x": { file: "face/neutral@2x.webp", url: "lxa://pet-p1/face/neutral@2x.webp", width: 396, height: 200, bytes: 80538, sha256: "0bf7a196ba4d580bc9e9c4b60a08d4117f15cd9f646797a9d5bae240a43e732b", format: "webp-lossless" } }, required: !0 }, { layerId: "ahoge", role: "animatable", z: 40, parent: "root", pivot: { u: 0.52, v: 0.08 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "05_ahoge", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/ahoge@1x.webp", url: "lxa://pet-p1/layers/ahoge@1x.webp", width: 160, height: 240, bytes: 2444, sha256: "a85222aba158bc6de8d1f4a930aa74a6565d2f750e8a065fb8d5b8cab63a3122", format: "webp-lossless" }, "2x": { file: "layers/ahoge@2x.webp", url: "lxa://pet-p1/layers/ahoge@2x.webp", width: 320, height: 480, bytes: 7156, sha256: "cbf84b85622866b19db2dc693bcef0a73ce816bc18cafb77248563702192815d", format: "webp-lossless" } }, required: !0 }, { layerId: "bow", role: "animatable", z: 45, parent: "root", pivot: { u: 0.6, v: 0.14 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "06_bow", blend: "normal", opacity: 1, occludes: [], files: { "1x": { file: "layers/bow@1x.webp", url: "lxa://pet-p1/layers/bow@1x.webp", width: 160, height: 240, bytes: 2168, sha256: "c2ba6d5da207963d071b256ae835e373c68dc9190793c53e69cb38b3ce32b13a", format: "webp-lossless" }, "2x": { file: "layers/bow@2x.webp", url: "lxa://pet-p1/layers/bow@2x.webp", width: 320, height: 480, bytes: 6414, sha256: "ba17dd1ee6ba040a135c11258074fb0a02b24c567a018ecd31e9fdd5643ed438", format: "webp-lossless" } }, required: !0 }, { layerId: "foreground-occluder", role: "support", z: 50, parent: "root", pivot: { u: 0.5, v: 0.9466145833333334 }, rect: { x: 0, y: 0, width: 2048, height: 3072 }, source: "support/foreground-occluder", blend: "normal", opacity: 1, occludes: ["ahoge", "bow"], files: { "1x": { file: "layers/foreground-occluder@1x.webp", url: "lxa://pet-p1/layers/foreground-occluder@1x.webp", width: 160, height: 240, bytes: 1844, sha256: "ea1559ad9a056661dc8bbdd1d13d6508110c6eb89069cfae3e08e72c1f7a2094", format: "webp-lossless" }, "2x": { file: "layers/foreground-occluder@2x.webp", url: "lxa://pet-p1/layers/foreground-occluder@2x.webp", width: 320, height: 480, bytes: 4904, sha256: "94cf946fea60b8f7bc6521a05d21cb7d674dd1f6dbfc8ae2f494026e44061edc", format: "webp-lossless" } }, required: !0 }], dr = {
  version: sr,
  assetId: ir,
  enabled: rr,
  assetBase: nr,
  canvas: ar,
  nativeCanvas: or,
  anchor: lr,
  densities: cr,
  layers: pr
}, Tt = "lx-plugin://desktop-pet/assets/live2d/";
function ae(s) {
  const e = String(s ?? "").trim();
  if (!e) return "";
  const i = e.replace(/^[a-z][a-z0-9+.-]*:\/\/(?:desktop-pet\/(?:assets\/)?)?/i, "").replace(/^\/+/, "").replace(/^assets\/live2d\//, "").replace(/^live2d\//, "");
  return i ? `${Tt}${i}` : "";
}
function kt(s) {
  const e = String(s ?? "").replace(/^\/+|\/+$/g, "");
  return e ? `${Tt}${e}/` : Tt;
}
const Kt = ["1x", "2x"], Jt = ["normal", "multiply", "screen"], Qt = ["animatable", "support"], Ot = "face", ur = Object.freeze({
  version: 1,
  assetId: "lingxi-pet-p1-layers",
  enabled: !1,
  assetBase: kt("pet-v3"),
  canvas: Object.freeze({ width: 2048, height: 3072 }),
  nativeCanvas: Object.freeze({ width: 1024, height: 1536 }),
  anchor: Object.freeze({ x: 1024, y: 2908 }),
  densities: Object.freeze(["1x", "2x"]),
  layers: Object.freeze([])
});
function U(s) {
  return typeof s == "number" && Number.isFinite(s);
}
function se(s, e, t, i) {
  return !U(s) || s <= 0 || !Number.isInteger(s) ? (t.push({ path: e, message: `必须是正整数，实际为 ${String(s)}` }), i) : s;
}
function dt(s, e, t, i) {
  return !U(s) || s < 0 || s > 1 ? (t.push({ path: e, message: `必须落在 0..1，实际为 ${String(s)}` }), i) : s;
}
function Us(s) {
  const e = [];
  if (!s || typeof s != "object")
    return e.push({ path: "$", message: "层清单必须是对象" }), e;
  const t = s;
  (!U(t.version) || t.version !== 1) && e.push({ path: "version", message: `必须为 1，实际为 ${String(t.version)}` }), (typeof t.assetId != "string" || t.assetId.length === 0) && e.push({ path: "assetId", message: "必须是非空字符串" }), typeof t.enabled != "boolean" && e.push({ path: "enabled", message: `必须是布尔值，实际为 ${String(t.enabled)}` }), (typeof t.assetBase != "string" || !ae(t.assetBase).startsWith(kt(""))) && e.push({ path: "assetBase", message: `必须以有效资产前缀开头，实际为 ${String(t.assetBase)}` });
  const i = t.canvas, r = se(i?.width, "canvas.width", e, 0), n = se(i?.height, "canvas.height", e, 0);
  r > 0 && n > 0 && Math.abs(r / n - 2 / 3) > 2e-3 && e.push({
    path: "canvas",
    message: `必须是 2:3，实际为 ${r}×${n}（比例 ${(r / n).toFixed(4)}）`
  });
  const a = t.nativeCanvas, o = se(a?.width, "nativeCanvas.width", e, 0), l = se(a?.height, "nativeCanvas.height", e, 0);
  o > 0 && l > 0 && r > 0 && n > 0 && (o !== r / 2 || l !== n / 2) && e.push({
    path: "nativeCanvas",
    message: `必须是母版的一半（母版 = 原生最近邻 2× 放大），实际 ${o}×${l}`
  });
  const c = t.anchor, p = c?.x, u = c?.y;
  !U(p) || !U(u) ? e.push({ path: "anchor", message: "必须含有限数值 x/y（母版像素）" }) : r > 0 && n > 0 && (p < 0 || p > r || u < 0 || u > n) && e.push({ path: "anchor", message: `锚点 (${p}, ${u}) 越出画布 ${r}×${n}` });
  const f = t.densities;
  if (!Array.isArray(f) || f.length === 0)
    e.push({ path: "densities", message: "必须是非空数组" });
  else
    for (const m of f)
      Kt.includes(m) || e.push({ path: "densities", message: `不支持的密度 ${String(m)}（只允许 1x / 2x）` });
  const g = t.layers;
  if (!Array.isArray(g))
    return e.push({ path: "layers", message: "必须是数组" }), e;
  const y = /* @__PURE__ */ new Set(), w = /* @__PURE__ */ new Map();
  return g.forEach((m, x) => {
    const h = `layers[${x}]`;
    if (!m || typeof m != "object") {
      e.push({ path: h, message: "必须是对象" });
      return;
    }
    const d = m, b = d.layerId;
    typeof b != "string" || b.length === 0 ? e.push({ path: `${h}.layerId`, message: "必须是非空字符串" }) : y.has(b) ? e.push({ path: `${h}.layerId`, message: `重复的 layerId ${b}（layerId 必须全局唯一，改了等于让美术白画）` }) : y.add(b), !U(d.z) || !Number.isInteger(d.z) ? e.push({ path: `${h}.z`, message: `必须是整数，实际为 ${String(d.z)}` }) : w.has(d.z) ? e.push({ path: `${h}.z`, message: `z=${d.z} 与 ${String(w.get(d.z))} 撞车（同 z 不允许）` }) : w.set(d.z, typeof b == "string" ? b : h), typeof d.parent != "string" || d.parent.length === 0 ? e.push({ path: `${h}.parent`, message: "必须是非空字符串（root 或别的层 id）" }) : d.parent === b && e.push({ path: `${h}.parent`, message: "不得指向自己（惯性继承会自激）" });
    const v = d.pivot;
    dt(v?.u, `${h}.pivot.u`, e, 0), dt(v?.v, `${h}.pivot.v`, e, 0);
    const M = d.rect, I = U(M?.x) ? M.x : null, R = U(M?.y) ? M.y : null, ee = se(M?.width, `${h}.rect.width`, e, 0), te = se(M?.height, `${h}.rect.height`, e, 0);
    U(I) || e.push({ path: `${h}.rect.x`, message: "必须是有限数值" }), U(R) || e.push({ path: `${h}.rect.y`, message: "必须是有限数值" }), I !== null && R !== null && ee > 0 && te > 0 && r > 0 && n > 0 && (I < 0 || R < 0 || I + ee > r || R + te > n) && e.push({
      path: `${h}.rect`,
      message: `矩形 (${I}, ${R}, ${ee}×${te}) 越出母版画布 ${r}×${n}（rect 用母版像素）`
    });
    const oe = d.allowedRegion;
    if (oe !== void 0) {
      const $ = oe?.x, F = oe?.y, A = oe?.width, ce = oe?.height;
      !(U($) && U(F) && U(A) && U(ce)) || A <= 0 || ce <= 0 ? e.push({ path: `${h}.allowedRegion`, message: "必须含有限数值 x/y 与正的 width/height" }) : r > 0 && n > 0 && ($ < 0 || F < 0 || $ + A > r || F + ce > n) && e.push({
        path: `${h}.allowedRegion`,
        message: `可动区域 (${String($)}, ${String(F)}, ${String(A)}×${String(ce)}) 越出母版画布`
      });
    }
    (typeof d.role != "string" || !Qt.includes(d.role)) && e.push({ path: `${h}.role`, message: `只允许 ${Qt.join(" / ")}，实际为 ${String(d.role)}` }), (typeof d.source != "string" || d.source.length === 0) && e.push({ path: `${h}.source`, message: "必须是非空字符串（美术源文件名主干，如 01_tail_base）" }), (typeof d.blend != "string" || !Jt.includes(d.blend)) && e.push({ path: `${h}.blend`, message: `只允许 ${Jt.join(" / ")}，实际为 ${String(d.blend)}` }), dt(d.opacity, `${h}.opacity`, e, 1);
    const le = d.occludes;
    if (!Array.isArray(le))
      e.push({ path: `${h}.occludes`, message: "必须是数组（可以为空）" });
    else
      for (const $ of le)
        typeof $ != "string" && e.push({ path: `${h}.occludes`, message: `只能引用层 id，实际为 ${String($)}` });
    const _ = d.files;
    if (!_ || typeof _ != "object")
      e.push({ path: `${h}.files`, message: "必须是对象（由 build-pet-layers.mjs 回填）" });
    else
      for (const [$, F] of Object.entries(_)) {
        if (!Kt.includes($)) {
          e.push({ path: `${h}.files.${$}`, message: "不支持的密度（只允许 1x / 2x）" });
          continue;
        }
        if (!F || typeof F != "object") {
          e.push({ path: `${h}.files.${$}`, message: "必须是对象" });
          continue;
        }
        const A = F;
        (typeof A.file != "string" || A.file.length === 0) && e.push({ path: `${h}.files.${$}.file`, message: "必须是非空字符串" }), (typeof A.url != "string" || !ae(A.url).startsWith(kt(""))) && e.push({ path: `${h}.files.${$}.url`, message: `必须是有效资产 URL，实际为 ${String(A.url)}` }), se(A.width, `${h}.files.${$}.width`, e, 0), se(A.height, `${h}.files.${$}.height`, e, 0), se(A.bytes, `${h}.files.${$}.bytes`, e, 0), (typeof A.sha256 != "string" || !/^[0-9a-f]{64}$/.test(A.sha256)) && e.push({ path: `${h}.files.${$}.sha256`, message: "必须是 64 位小写十六进制 sha256" }), (typeof A.format != "string" || A.format.length === 0) && e.push({ path: `${h}.files.${$}.format`, message: "必须是非空字符串" });
      }
    d.required !== void 0 && typeof d.required != "boolean" && e.push({ path: `${h}.required`, message: `必须是布尔值，实际为 ${String(d.required)}` });
  }), g.forEach((m, x) => {
    if (!m || typeof m != "object") return;
    const h = m, d = Array.isArray(h.occludes) ? h.occludes : [];
    for (const b of d)
      typeof b == "string" && (y.has(b) || e.push({ path: `layers[${x}].occludes`, message: `引用了不存在的层 ${b}` }));
  }), e;
}
function fr(s) {
  const e = Us(s);
  if (e.length > 0) {
    const n = e.map((a) => `${a.path}: ${a.message}`).join("; ");
    throw new TypeError(`[pet-layers] 层清单非法（${e.length} 处）：${n}`);
  }
  const t = s, i = t.layers.map((n) => ({
    layerId: n.layerId,
    role: n.role,
    z: n.z,
    parent: n.parent,
    pivot: n.pivot,
    rect: n.rect,
    allowedRegion: n.allowedRegion === void 0 ? void 0 : n.allowedRegion,
    source: n.source,
    blend: n.blend,
    opacity: n.opacity,
    occludes: n.occludes.slice(),
    files: { ...n.files },
    required: n.required === void 0 ? !0 : n.required
  })), r = t.densities.slice();
  return {
    version: t.version,
    assetId: t.assetId,
    enabled: t.enabled,
    assetBase: t.assetBase,
    canvas: { ...t.canvas },
    nativeCanvas: { ...t.nativeCanvas },
    anchor: { ...t.anchor },
    densities: r,
    layers: i
  };
}
function hr(s, e = () => {
}) {
  const t = Us(s);
  return t.length === 0 ? fr(s) : (e(`[pet] 层清单非法，已回落到关闸空清单（分层不生效）: ${t.map((i) => `${i.path}=${i.message}`).join("; ")}`), ur);
}
const Z = hr(dr, (s) => console.warn(s));
function zs(s = Z) {
  return [...s.layers].sort((e, t) => e.z - t.z);
}
function br(s, e = Z) {
  return e.layers.find((t) => t.layerId === s) ?? null;
}
function gr(s = Z) {
  return br(Ot, s);
}
function yr(s = Z) {
  return zs(s).filter((e) => e.required).map((e) => e.layerId);
}
function mr(s = Z) {
  return zs(s).filter((e) => e.role === "animatable").map((e) => e.layerId);
}
function wr(s = 1, e = Z) {
  const t = s >= 2 ? "2x" : "1x";
  return e.densities.includes(t) ? t : e.densities[0] ?? "2x";
}
function xr(s, e = Z) {
  const t = ae(e.assetBase), i = t.endsWith("/") ? t : `${t}/`, r = s.startsWith("/") ? s.slice(1) : s;
  return `${i}${r}`;
}
function vr(s) {
  if (typeof s != "string" || s.length === 0) return null;
  const t = new URLSearchParams(s.startsWith("?") ? s.slice(1) : s).get("layers");
  if (t === null) return null;
  const i = t.trim().toLowerCase();
  return i === "1" || i === "true" ? !0 : i === "0" || i === "false" ? !1 : null;
}
function $r(s, e) {
  const t = vr(e);
  return t === null || t === s.enabled ? s : { ...s, enabled: t };
}
const Zt = 0.08, es = 0.06;
function $e(s) {
  return !Number.isFinite(s) || s < 0 ? 0 : s > 1 ? 1 : s;
}
function _r(s = Z) {
  const e = gr(s);
  if (!e) return null;
  const t = s.canvas, i = e.rect;
  return !i || !(t.width > 0) || !(t.height > 0) || !(i.width > 0) || !(i.height > 0) ? null : {
    left: $e(i.x / t.width),
    top: $e(i.y / t.height),
    right: $e((i.x + i.width) / t.width),
    bottom: $e((i.y + i.height) / t.height)
  };
}
function Er(s, e, t = Z) {
  if (!Number.isFinite(s) || !Number.isFinite(e)) return "body";
  const i = _r(t);
  if (!i) return "body";
  const r = $e(s), n = $e(e), a = r >= i.left - Zt && r <= i.right + Zt, o = n >= i.top - es && n <= i.bottom + es;
  return a && o ? "head" : "body";
}
const Sr = 120, Mr = 80, Xs = ["blink", "blinkHalf", "wink"];
function Ir(s) {
  return typeof s == "string" && Xs.includes(s);
}
function Ys(s) {
  const e = s.incoming;
  return s.sleeping !== !0 || e.kind !== "expression" || e.layer === "base" ? !1 : Ir(e.id);
}
function Gs(s) {
  const e = s.incoming, t = e.force === !0, i = s.lastApplied, r = `${e.layer}:${e.kind}`;
  if (!t && i && i.slot === r && i.id === String(e.id)) {
    const a = (s.nowMs ?? 0) - i.atMs;
    if (a >= 0 && a < Mr) return "reject";
  }
  if (Ys(s) || s.activeMotion === "drag" && e.layer === "ambient") return "reject";
  if (t) return "apply";
  const n = s.active;
  return !n || e.priority > n.priority || e.priority === n.priority ? "apply" : n.remainingMs === null || n.remainingMs > Sr ? "reject" : "queue";
}
function Nr(s) {
  const e = Gs(s);
  if (e === "apply") return null;
  const t = s.incoming, i = s.lastApplied;
  return t.force !== !0 && i && i.slot === `${t.layer}:${t.kind}` && i.id === String(t.id) ? "duplicate-within-80ms" : Ys(s) ? "sleeping-no-blink" : s.activeMotion === "drag" && t.layer === "ambient" ? "drag-blocks-ambient" : e === "queue" ? "queued-until-active-expires" : "lower-priority-locked";
}
const Oe = [
  "neutral",
  "blink",
  "blinkHalf",
  "wink",
  "happy",
  "shy",
  "angry",
  "sad",
  "surprised",
  "sleepy",
  "yawn"
], et = [
  "idle",
  "tap",
  "happy",
  "angry",
  "surprised",
  "sleepy",
  "sad",
  "drag",
  "wake"
], Ar = [
  "tailAngle",
  "earLAngle",
  "earRAngle",
  "haloOpacity",
  "gazeX"
], Ee = {
  tailAngle: 0,
  earLAngle: 0,
  earRAngle: 0,
  haloOpacity: 0.55,
  gazeX: 0
}, tt = {
  expression: "neutral",
  motion: "idle",
  driven: Ee
};
function lt(s) {
  return typeof s == "string" && Oe.includes(s);
}
function Bt(s) {
  return typeof s == "string" && et.includes(s);
}
function Tr(s) {
  return typeof s == "string" && Ar.includes(s);
}
function st(s) {
  return s === 0 || s === 1 || s === 2;
}
function kr(s) {
  if (!s || typeof s != "object") return !1;
  const e = s;
  return e.kind !== "expression" && e.kind !== "motion" && e.kind !== "driven" || e.layer !== "base" && e.layer !== "transient" && e.layer !== "ambient" || !st(e.priority) || typeof e.reason != "string" || e.durationMs !== void 0 && (!Number.isFinite(e.durationMs) || e.durationMs <= 0) || e.force !== void 0 && typeof e.force != "boolean" || e.value !== void 0 && !Number.isFinite(e.value) ? !1 : e.kind === "expression" ? lt(e.id) : e.kind === "motion" ? Bt(e.id) : Tr(e.id);
}
const ye = {
  setTimeout(s, e) {
    return globalThis.setTimeout(s, e);
  },
  clearTimeout(s) {
    globalThis.clearTimeout(s);
  }
};
function ut(s, e) {
  return `${s}:${e}`;
}
const ts = "neutral";
class Or {
  /**
   * 构造调度总线。
   *
   * @param target 表现层实现
   * @param options 可选项（定时器/时钟/日志/睡眠判定）
   */
  constructor(e, t = {}) {
    if (this.slots = /* @__PURE__ */ new Map(), this.queue = [], this.lastApplied = null, this.disposed = !1, !e) throw new TypeError("PresentationBus 需要一个 PetPresentation 实现");
    this.target = e, this.timer = t.timer ?? ye, this.now = t.now ?? (() => Date.now()), this.log = t.log ?? (() => {
    }), this.isSleeping = t.isSleeping ?? (() => !1);
  }
  /** 表现层当前状态（转发给实现，保证快照只有一份）。 */
  get state() {
    return this.target.state;
  }
  /** 当前排队中的指令数（调试面板用）。 */
  get queuedCount() {
    return this.queue.length;
  }
  /**
   * 投递一条指令。
   *
   * @param op 指令（结构非法时丢弃并记日志，不抛——桌宠不该因为一条脏消息白屏）
   * @returns 处理结果
   */
  dispatch(e) {
    if (this.disposed) return "rejected";
    if (!kr(e))
      return this.log(`[pet] 丢弃非法指令: ${Pr(e)}`), "rejected";
    const t = this.dominant(), i = this.decide(e, t);
    if (i === "reject")
      return this.log(`[pet] 指令被拒绝: kind=${e.kind} id=${String(e.id)} 原因=${this.reasonOf(e, t)}`), "rejected";
    if (i === "queue")
      return this.queue.push(e), this.log(`[pet] 指令排队: kind=${e.kind} id=${String(e.id)} 队列长度=${this.queue.length}`), "queued";
    if (e.force === !0 && this.queue.length > 0) {
      const r = this.queue.length;
      this.queue = [], this.log(`[pet] 入态接管，作废排队中的 ${r} 条旧请求`);
    }
    return this.applyNow(e), "applied";
  }
  /**
   * 释放调度器：清掉所有定时器与队列。
   *
   * <p>不调用实现的 `dispose()`——那由持有实现的 `main.ts` 决定生命周期。</p>
   */
  dispose() {
    this.disposed = !0;
    for (const e of this.slots.values())
      e.timerHandle !== null && this.timer.clearTimeout(e.timerHandle);
    this.slots.clear(), this.queue = [];
  }
  /**
   * 判定新指令能否立即应用。
   *
   * @param op 新指令
   * @param active 当前占主导的活动指令
   * @returns 判定结果
   */
  decide(e, t) {
    return Gs({
      incoming: e,
      active: this.toActiveState(t),
      sleeping: this.isSleeping(),
      activeMotion: this.state.motion,
      lastApplied: this.lastApplied,
      nowMs: this.now()
    });
  }
  /**
   * 取拒绝/排队原因（日志用）。
   *
   * @param op 新指令
   * @param active 当前主导指令
   * @returns 原因字符串
   */
  reasonOf(e, t) {
    return Nr({
      incoming: e,
      active: this.toActiveState(t),
      sleeping: this.isSleeping(),
      activeMotion: this.state.motion,
      lastApplied: this.lastApplied,
      nowMs: this.now()
    }) ?? "unknown";
  }
  /**
   * 把内部槽位记录转成判定所需的快照。
   *
   * @param entry 槽位记录
   * @returns 活动指令快照；没有则 null
   */
  toActiveState(e) {
    return e ? {
      layer: e.op.layer,
      priority: e.op.priority,
      remainingMs: e.expiresAt === null ? null : Math.max(0, e.expiresAt - this.now()),
      kind: e.op.kind,
      id: String(e.op.id)
    } : null;
  }
  /**
   * 找当前"占主导"的活动指令：优先级最高者，同优先级取更"新"的（剩余更短）。
   *
   * <p>为什么要跨槽位取主导而不是只看同层同 kind：眨眼是 `transient:expression`、
   * 生气表情是 `base:expression`、拖拽是 `base:motion`——
   * 只比同槽位会让"眨眼刷掉生气""拖拽中乱眨眼"这些规则失效（设计文档 §3.2）。</p>
   *
   * <p><b>它只用于"能不能打断"的判定，不用于"到期回落到谁"</b>（M6-b 第四轮）：
   * 回落在 {@link onExpired} 里按**显式目标**处理，绝不"重放最后一条/最高优先级指令"——
   * 那正是半闭眼皮到期后被重放成 motion、永远睁不开眼的原因。</p>
   *
   * @returns 主导指令；没有任何活动指令时 null
   */
  dominant() {
    let e = null;
    for (const t of this.slots.values()) {
      if (!e) {
        e = t;
        continue;
      }
      if (t.op.priority > e.op.priority) {
        e = t;
        continue;
      }
      if (t.op.priority === e.op.priority) {
        const i = e.expiresAt ?? Number.POSITIVE_INFINITY;
        (t.expiresAt ?? Number.POSITIVE_INFINITY) < i && (e = t);
      }
    }
    return e;
  }
  /**
   * 立即应用一条指令，并挂上 TTL 定时器。
   *
   * <p>只清**同一槽位**（`layer:kind`）的旧记录：表情的新指令不会顶掉动作，反之亦然。</p>
   *
   * @param op 待应用指令
   */
  applyNow(e) {
    const t = ut(e.layer, e.kind);
    this.clearSlot(t);
    const i = typeof e.durationMs == "number" && e.durationMs > 0, r = i ? this.timer.setTimeout(() => this.onExpired(t, e), e.durationMs) : null;
    this.slots.set(t, {
      op: e,
      slot: t,
      expiresAt: i ? this.now() + e.durationMs : null,
      timerHandle: r
    }), this.lastApplied = { slot: t, id: String(e.id), atMs: this.now() }, this.target.apply(e);
  }
  /**
   * 清掉某个槽位的定时器与记录（同槽位新指令覆盖旧指令时调用）。
   *
   * @param slot 槽位键（`layer:kind`）
   */
  clearSlot(e) {
    const t = this.slots.get(e);
    t && (t.timerHandle !== null && this.timer.clearTimeout(t.timerHandle), this.slots.delete(e));
  }
  /**
   * TTL 到期：**按显式回落目标**收尾，再执行排队指令。
   *
   * <p><b>表情的回落目标是"base 的 expression 槽"（M6-b 第四轮）：</b>
   * 表情到期只该影响表情槽，之后脸必须回到<b>当前期望的基础表情</b>——
   * 也就是 `base:expression` 槽里那条（boot 时写入的 `neutral`，或被
   * `setExpression` 显式改掉的那一条）。拿不到就落到常量
   * {@link FALLBACK_BASE_EXPRESSION}，绝不"重放最高优先级指令"：
   * 那条路在半闭眼皮到期时会重放一条 <b>motion</b>，于是表情永远停在 `sleepy`。</p>
   *
   * <p><b>动作/参数档的回落：</b>它们没有"基础动作"这种全局真源
   * （下一次 `tick` 会重新下发 idle / 睡眠），这里只保证画面不停在半截：
   * 重放当前主导指令；连一条都没有就记日志。</p>
   *
   * @param slot 到期的槽位（`layer:kind`）
   * @param expired 到期的那条指令（防止旧定时器误删同槽位的新指令）
   */
  onExpired(e, t) {
    if (this.disposed) return;
    const i = this.slots.get(e);
    if (!i || i.op !== t) return;
    this.slots.delete(e);
    const r = this.queue.shift();
    if (r) {
      this.applyNow(r);
      return;
    }
    if (t.kind === "expression") {
      this.applyBaseExpression(e);
      return;
    }
    const n = this.dominant();
    if (n) {
      this.target.apply(n.op), this.lastApplied = { slot: n.slot, id: String(n.op.id), atMs: this.now() };
      return;
    }
    this.log(`[pet] 槽位 ${e} 到期后无可用指令`);
  }
  /**
   * 把表情回落到"基础表情"（显式目标，不猜）。
   *
   * <p>目标来源只有两个，按顺序取：</p>
   * <ol>
   *   <li>`base:expression` 槽里的那条指令（正常情况下是 `neutral`，由 boot 写入）；</li>
   *   <li>常量 {@link FALLBACK_BASE_EXPRESSION}（仅当槽被清空这种异常发生）。</li>
   * </ol>
   *
   * @param expiredSlot 到期的是哪个槽位（日志用）
   */
  applyBaseExpression(e) {
    const t = this.slots.get(ut("base", "expression"));
    if (t && t.slot !== e) {
      this.target.apply(t.op), this.lastApplied = { slot: t.slot, id: String(t.op.id), atMs: this.now() };
      return;
    }
    const i = {
      kind: "expression",
      id: ts,
      layer: "base",
      priority: 0,
      fadeMs: 0,
      reason: "bus:fallback:base-expression"
    };
    this.applyNow(i), this.log(`[pet] 表情回落：${e} 到期且 base 表情槽为空，落到 ${ts}`);
  }
  /**
   * 供测试与调试面板读取某个槽位的指令。
   *
   * @param layer 目标层
   * @param kind 指令类别（**必须给**：同层里 expression 与 motion 是两个槽）
   * @returns 该槽位当前指令；没有则 null
   */
  peek(e, t) {
    return this.slots.get(ut(e, t))?.op ?? null;
  }
  /**
   * 当前动作（拖拽抑制判定需要）。
   *
   * @returns 当前动作；没有则 null
   */
  activeMotion() {
    return this.state.motion;
  }
}
function Pr(s) {
  try {
    return JSON.stringify(s);
  } catch {
    return String(s);
  }
}
const Ws = 100, Fr = 80, ss = 900, Rr = 2e3, is = 3200, Cr = 9e3, Lr = 0.22, qr = 1.8, Dr = 0.12, jr = 220, Ks = {
  /** 闭眼（双眼闭合）。 */
  closed: "blink",
  /** 半闭（三态中间帧；资产未交付时跳过这一态，见 `hasHalf`）。 */
  half: "blinkHalf"
};
function Vr(s) {
  return {
    kind: "expression",
    id: Ks.closed,
    layer: "transient",
    priority: 0,
    durationMs: Ws,
    fadeMs: 0,
    reason: s
  };
}
function Br(s) {
  return {
    kind: "expression",
    id: Ks.half,
    layer: "transient",
    priority: 0,
    durationMs: Fr,
    fadeMs: 0,
    reason: s
  };
}
function Hr() {
  return !1;
}
function ft(s) {
  return Number.isFinite(s) ? s < 0 ? 0 : s > 1 ? 1 : s : 0.5;
}
function Ur(s) {
  if (ft(s()) < Lr) {
    const r = ft(s());
    return Math.round(ss + r * (Rr - ss));
  }
  const t = ft(s()), i = Math.pow(t, 1 / qr);
  return Math.round(is + i * (Cr - is));
}
class zr {
  /**
   * 构造眨眼调度器。
   *
   * @param emit 指令出口
   * @param rng 随机源（0..1）
   * @param isSleeping 睡眠判定
   * @param timer 定时器端口（测试注入假定时器）
   * @param hasHalf 半闭帧资产是否可用（缺省 false = 两态眨眼）
   */
  constructor(e, t, i, r, n = Hr) {
    if (this.handles = /* @__PURE__ */ new Set(), this.running = !1, typeof e != "function") throw new TypeError("BlinkDriver 需要 emit 回调");
    if (typeof t != "function") throw new TypeError("BlinkDriver 需要 rng");
    if (typeof i != "function") throw new TypeError("BlinkDriver 需要 isSleeping");
    if (!r || typeof r.setTimeout != "function" || typeof r.clearTimeout != "function")
      throw new TypeError("BlinkDriver 需要合法的定时器端口");
    if (typeof n != "function") throw new TypeError("BlinkDriver 的 hasHalf 必须是函数");
    this.emit = e, this.rng = t, this.isSleeping = i, this.timer = r, this.hasHalf = n;
  }
  /** 半闭帧当前是否可用（调试与测试用）。 */
  get halfAvailable() {
    try {
      return this.hasHalf() === !0;
    } catch {
      return !1;
    }
  }
  /** 是否在运行。 */
  get isRunning() {
    return this.running;
  }
  /** 启动：排下一次眨眼。重复调用无副作用。 */
  start() {
    this.running || (this.running = !0, this.schedule(this.nextDelayMs()));
  }
  /** 停止：清掉所有待执行的定时器（窗口隐藏、减少动态时调用）。 */
  stop() {
    this.running = !1;
    for (const e of this.handles)
      this.timer.clearTimeout(e);
    this.handles.clear();
  }
  /**
   * 下一次眨眼的间隔（走 {@link nextBlinkDelayMs} 的混合分布）。
   *
   * @returns 间隔毫秒（整数）
   */
  nextDelayMs() {
    return Ur(this.rng);
  }
  /**
   * 本次是否触发双眨（概率 12%）。
   *
   * @returns 是否双眨
   */
  shouldDoubleBlink() {
    const e = this.rng();
    return (Number.isFinite(e) ? e : 1) < Dr;
  }
  /**
   * 排一个定时器并登记句柄（`stop()` 时统一清理）。
   *
   * @param delayMs 延迟毫秒
   * @param handler 到期回调
   * @returns 句柄
   */
  schedule(e, t = () => this.tick()) {
    const i = this.timer.setTimeout(() => {
      this.handles.delete(i), this.running && t();
    }, e);
    return this.handles.add(i), i;
  }
  /** 一次眨眼节拍。 */
  tick() {
    if (this.running) {
      if (this.isSleeping()) {
        this.schedule(this.nextDelayMs());
        return;
      }
      this.emitBlink("blink-scheduler"), this.shouldDoubleBlink() && this.schedule(jr, () => this.emitBlink("blink-scheduler:double")), this.schedule(this.nextDelayMs());
    }
  }
  /**
   * 产出一次完整眨眼（闭 → 半闭）。
   *
   * <p><b>半闭帧缺失时只产出闭眼那一条（两态）</b>：不会补一条 `sleepy`/`wink` 顶上——
   * 那是"拿别的表情假装眨眼"，用户会看到嘴型/眼皮语义错乱（§5.2 第 3 条）。</p>
   *
   * @param reason 排障原因串前缀
   */
  emitBlink(e) {
    !this.running || this.isSleeping() || (this.emit(Vr(e)), this.halfAvailable && this.schedule(Ws, () => {
      !this.running || this.isSleeping() || this.emit(Br(`${e}:half`));
    }));
  }
}
const Xr = 1, Yr = { samples: 12, maxLagMs: 320, unit: "deg" }, Gr = { idle: { priority: 0, loop: !0, durationMs: null, layer: "base", expression: null, tracks: [{ layerId: "tail-base", property: "rotate", follow: { source: "bodySway", lagMs: 120, gain: 0.6 }, keyframes: [{ at: 0, value: 0 }, { at: 0.25, value: 3 }, { at: 0.5, value: 0 }, { at: 0.75, value: -3 }, { at: 1, value: 0 }] }, { layerId: "tail-tip", property: "rotate", follow: { source: "tail-base", lagMs: 180, gain: 0.7 }, keyframes: [{ at: 0, value: 0 }, { at: 0.25, value: 2.5 }, { at: 0.5, value: 0 }, { at: 0.75, value: -2.5 }, { at: 1, value: 0 }] }, { layerId: "ahoge", property: "rotate", spring: { stiffness: 0.18, damping: 0.12, mass: 1 }, samples: 12, keyframes: [{ at: 0, value: -1.5 }, { at: 0.5, value: 1.5 }, { at: 1, value: -1.5 }] }, { layerId: "bow", property: "rotate", follow: { source: "bodyTilt", lagMs: 90, gain: 0.4 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: -1 }, { at: 1, value: 0 }] }] }, tap: { priority: 1, loop: !1, durationMs: 480, layer: "base", expression: { id: "happy", durationMs: 900 }, tracks: [{ layerId: "ear-left", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.25, value: -6 }, { at: 0.55, value: 3 }, { at: 1, value: 0 }] }, { layerId: "ear-right", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.315, value: -5.4 }, { at: 0.6, value: 2.7 }, { at: 1, value: 0 }] }, { layerId: "bow", property: "rotate", follow: { source: "bodyTilt", lagMs: 90, gain: 0.4 }, keyframes: [{ at: 0, value: 0 }, { at: 0.4, value: -2 }, { at: 1, value: 0 }] }, { layerId: "ahoge", property: "rotate", spring: { stiffness: 0.22, damping: 0.12, mass: 1 }, samples: 12, keyframes: [{ at: 0, value: 0 }, { at: 0.3, value: 4 }, { at: 0.55, value: -2 }, { at: 1, value: 0 }] }] }, happy: { priority: 1, loop: !1, durationMs: 900, layer: "base", expression: { id: "happy", durationMs: 900 }, tracks: [{ layerId: "ear-left", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.3, value: -4 }, { at: 0.7, value: 1 }, { at: 1, value: 0 }] }, { layerId: "ear-right", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.335, value: -3.6 }, { at: 0.735, value: 0.9 }, { at: 1, value: 0 }] }, { layerId: "tail-base", property: "rotate", follow: { source: "bodySway", lagMs: 120, gain: 0.5 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: 2 }, { at: 1, value: 0 }] }, { layerId: "tail-tip", property: "rotate", follow: { source: "tail-base", lagMs: 180, gain: 0.6 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: 1.5 }, { at: 1, value: 0 }] }, { layerId: "ahoge", property: "rotate", spring: { stiffness: 0.2, damping: 0.11, mass: 1 }, samples: 12, keyframes: [{ at: 0, value: 0 }, { at: 0.35, value: 3.5 }, { at: 0.7, value: -1.5 }, { at: 1, value: 0 }] }, { layerId: "bow", property: "rotate", follow: { source: "bodyTilt", lagMs: 90, gain: 0.4 }, keyframes: [{ at: 0, value: 0 }, { at: 0.45, value: -1.5 }, { at: 1, value: 0 }] }] }, angry: { priority: 1, loop: !1, durationMs: 800, layer: "base", expression: { id: "angry", durationMs: 800 }, tracks: [{ layerId: "ear-left", property: "rotate", keyframes: [{ at: 0, value: 0 }, { at: 0.2, value: 5 }, { at: 0.45, value: -2 }, { at: 1, value: 0 }] }, { layerId: "ear-right", property: "rotate", keyframes: [{ at: 0, value: 0 }, { at: 0.245, value: 4.5 }, { at: 0.495, value: -1.8 }, { at: 1, value: 0 }] }, { layerId: "bow", property: "rotate", follow: { source: "bodyTilt", lagMs: 90, gain: 0.4 }, keyframes: [{ at: 0, value: 0 }, { at: 0.2, value: 2 }, { at: 0.45, value: -1.5 }, { at: 1, value: 0 }] }] }, surprised: { priority: 1, loop: !1, durationMs: 600, layer: "base", expression: { id: "surprised", durationMs: 600 }, tracks: [{ layerId: "ahoge", property: "rotate", spring: { stiffness: 0.22, damping: 0.1, mass: 1 }, samples: 12, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: 7 }, { at: 1, value: 0 }] }] }, sleepy: { priority: 0, loop: !1, durationMs: 1600, layer: "base", expression: { id: "sleepy", durationMs: 1600 }, tracks: [{ layerId: "tail-base", property: "rotate", follow: { source: "bodySway", lagMs: 240, gain: 0.35 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: 1.5 }, { at: 1, value: 0 }] }, { layerId: "tail-tip", property: "rotate", follow: { source: "tail-base", lagMs: 300, gain: 0.5 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: 0.9 }, { at: 1, value: 0 }] }] }, sad: { priority: 0, loop: !1, durationMs: 1200, layer: "base", expression: { id: "sad", durationMs: 1200 }, tracks: [{ layerId: "ear-left", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.4, value: 4 }, { at: 1, value: 2 }] }, { layerId: "ear-right", property: "rotate", ease: "ease-out", keyframes: [{ at: 0, value: 0 }, { at: 0.43, value: 3.5 }, { at: 1, value: 1.8 }] }] }, drag: { priority: 2, loop: !0, durationMs: null, layer: "base", expression: null, tracks: [{ layerId: "tail-base", property: "rotate", follow: { source: "bodySway", lagMs: 240, gain: 0.8 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: -5 }, { at: 1, value: 0 }] }, { layerId: "tail-tip", property: "rotate", follow: { source: "tail-base", lagMs: 300, gain: 0.7 }, keyframes: [{ at: 0, value: 0 }, { at: 0.5, value: -4 }, { at: 1, value: 0 }] }] }, wake: { priority: 2, loop: !1, durationMs: 500, layer: "base", expression: { id: "surprised", durationMs: 600 }, tracks: [{ layerId: "ahoge", property: "rotate", spring: { stiffness: 0.26, damping: 0.14, mass: 1 }, samples: 12, keyframes: [{ at: 0, value: 0 }, { at: 0.45, value: -9 }, { at: 1, value: 0 }] }] } }, Wr = {
  version: Xr,
  defaults: Yr,
  motions: Gr
}, Js = ["rotate", "translateX", "translateY", "scale", "opacity"], Qs = ["base", "transient", "ambient"], Kr = Object.freeze({
  idle: Object.freeze({ motionMs: null, priority: 0, loop: !0, expression: null, expressionMs: null }),
  tap: Object.freeze({ motionMs: 480, priority: 1, loop: !1, expression: "happy", expressionMs: 900 }),
  happy: Object.freeze({ motionMs: 900, priority: 1, loop: !1, expression: "happy", expressionMs: 900 }),
  angry: Object.freeze({ motionMs: 800, priority: 1, loop: !1, expression: "angry", expressionMs: 800 }),
  surprised: Object.freeze({ motionMs: 600, priority: 1, loop: !1, expression: "surprised", expressionMs: 600 }),
  sleepy: Object.freeze({ motionMs: 1600, priority: 0, loop: !1, expression: "sleepy", expressionMs: 1600 }),
  sad: Object.freeze({ motionMs: 1200, priority: 0, loop: !1, expression: "sad", expressionMs: 1200 }),
  drag: Object.freeze({ motionMs: null, priority: 2, loop: !0, expression: null, expressionMs: null }),
  wake: Object.freeze({ motionMs: 500, priority: 2, loop: !1, expression: "surprised", expressionMs: 600 })
}), Jr = Object.freeze({
  version: 1,
  defaults: Object.freeze({ samples: 12, maxLagMs: 320, unit: "deg" }),
  motions: Object.freeze({})
});
function Qr(s) {
  return typeof s == "string" && Qs.includes(s);
}
function Zr(s) {
  return typeof s == "string" && Js.includes(s);
}
function j(s) {
  return typeof s == "number" && Number.isFinite(s);
}
function en(s, e, t) {
  if (!Array.isArray(s) || s.length < 2) {
    t.push(`${e} 至少需要 2 个关键帧`);
    return;
  }
  let i = -1;
  s.forEach((n, a) => {
    if (!n || typeof n != "object") {
      t.push(`${e}[${a}] 必须是对象`);
      return;
    }
    const o = n;
    !j(o.at) || o.at < 0 || o.at > 1 ? t.push(`${e}[${a}].at 必须落在 0..1，实际为 ${String(o.at)}`) : (o.at <= i && t.push(`${e}[${a}].at 必须严格递增（实际 ${o.at} ≤ ${i}）`), i = o.at), j(o.value) || t.push(`${e}[${a}].value 必须是有限数值`);
  });
  const r = s[0];
  r && j(r.at) && r.at !== 0 && t.push(`${e} 首帧 at 必须为 0，实际为 ${r.at}`);
}
function tn(s, e, t, i) {
  if (!Array.isArray(s)) {
    i.push(`${e} 必须是数组`);
    return;
  }
  const r = /* @__PURE__ */ new Set();
  s.forEach((n, a) => {
    if (n && typeof n == "object") {
      const o = n;
      typeof o.layerId == "string" && r.add(o.layerId);
    } else
      i.push(`${e}[${a}] 必须是对象`);
  }), s.forEach((n, a) => {
    const o = `${e}[${a}]`;
    if (!n || typeof n != "object") return;
    const l = n;
    if ((typeof l.layerId != "string" || l.layerId.length === 0) && i.push(`${o}.layerId 必须是非空字符串`), Zr(l.property) || i.push(`${o}.property 只允许 ${Js.join(" / ")}，实际为 ${String(l.property)}`), l.unit !== void 0 && typeof l.unit != "string" && i.push(`${o}.unit 必须是字符串`), l.ease !== void 0 && typeof l.ease != "string" && i.push(`${o}.ease 必须是字符串`), l.mirror !== void 0 && (typeof l.mirror != "string" ? i.push(`${o}.mirror 必须是层 id 字符串`) : r.has(l.mirror) ? l.mirror === l.layerId && i.push(`${o}.mirror 不得指向自己（会自激）`) : i.push(`${o}.mirror 指向的层 ${l.mirror} 不在同一动作的轨道里`)), l.follow !== void 0 && l.spring !== void 0 && i.push(`${o} 同时出现 follow 与 spring：语义叠加不可预测，只允许二选一`), l.follow !== void 0) {
      const c = l.follow;
      !c || typeof c != "object" ? i.push(`${o}.follow 必须是对象`) : ((typeof c.source != "string" || c.source.length === 0) && i.push(`${o}.follow.source 必须是非空字符串`), (!j(c.lagMs) || c.lagMs < 0 || c.lagMs > t.maxLagMs) && i.push(`${o}.follow.lagMs 必须落在 0..${t.maxLagMs}`), (!j(c.gain) || c.gain < 0 || c.gain > 2) && i.push(`${o}.follow.gain 必须落在 0..2`));
    }
    if (l.spring !== void 0) {
      const c = l.spring;
      if (!c || typeof c != "object")
        i.push(`${o}.spring 必须是对象`);
      else
        for (const p of ["stiffness", "damping", "mass"])
          (!j(c[p]) || c[p] <= 0) && i.push(`${o}.spring.${p} 必须是正数`);
      l.samples !== void 0 && (!j(l.samples) || l.samples < 3 || l.samples > 64) && i.push(`${o}.samples 必须落在 3..64`);
    }
    l.mirror === void 0 && en(l.keyframes, `${o}.keyframes`, i);
  });
}
function sn(s) {
  const e = [];
  if (!s || typeof s != "object") return ["动作目录必须是对象"];
  const t = s;
  t.version !== 1 && e.push(`version 必须为 1，实际为 ${String(t.version)}`);
  const i = t.defaults, r = {
    samples: j(i?.samples) ? i?.samples : 12,
    maxLagMs: j(i?.maxLagMs) ? i?.maxLagMs : 320,
    unit: typeof i?.unit == "string" ? i?.unit : "deg"
  };
  (!j(i?.samples) || r.samples < 3 || r.samples > 64) && e.push("defaults.samples 必须落在 3..64"), (!j(i?.maxLagMs) || r.maxLagMs <= 0) && e.push("defaults.maxLagMs 必须是正数"), (typeof i?.unit != "string" || r.unit.length === 0) && e.push("defaults.unit 必须是非空字符串");
  const n = t.motions;
  if (!n || typeof n != "object" || Array.isArray(n))
    return e.push("motions 必须是对象（键 = 动作 id）"), e;
  for (const [a, o] of Object.entries(n)) {
    const l = `motions.${a}`;
    if (Bt(a) || e.push(`${l}: 未知动作 id（只允许 ${et.join(" / ")}）`), !o || typeof o != "object") {
      e.push(`${l} 必须是对象`);
      continue;
    }
    const c = o;
    c.id !== void 0 && c.id !== a && e.push(`${l}.id 与键不一致（actual=${String(c.id)}）`), st(c.priority) || e.push(`${l}.priority 只允许 0 / 1 / 2，实际为 ${String(c.priority)}`), typeof c.loop != "boolean" && e.push(`${l}.loop 必须是布尔值`);
    const p = c.durationMs;
    p !== null && (!j(p) || p <= 0) && e.push(`${l}.durationMs 必须是正数或 null，实际为 ${String(p)}`), c.loop === !0 && p !== null && e.push(`${l} loop=true 时 durationMs 必须为 null（循环动作没有总时长）`), Qr(c.layer) || e.push(`${l}.layer 只允许 ${Qs.join(" / ")}，实际为 ${String(c.layer)}`);
    const u = c.expression;
    if (u != null)
      if (typeof u != "object")
        e.push(`${l}.expression 必须是对象或 null`);
      else {
        const f = u;
        lt(f.id) || e.push(`${l}.expression.id 不是合法表情，实际为 ${String(f.id)}`), (!j(f.durationMs) || f.durationMs <= 0) && e.push(`${l}.expression.durationMs 必须是正数`);
      }
    tn(c.tracks, `${l}.tracks`, r, e);
  }
  for (const a of et)
    Object.prototype.hasOwnProperty.call(n, a) || e.push(`motions 缺少动作 ${a}（目录必须完整，缺项只能整体回退内置表）`);
  return e;
}
function rn(s, e = () => {
}) {
  const t = sn(s);
  return t.length === 0 ? nn(s) : (e(`[pet] 动作目录非法，已回落内置配方表（动作行为不变）: ${t.join("; ")}`), Jr);
}
function nn(s) {
  const e = s, t = e.defaults ?? {}, i = e.motions ?? {}, r = {};
  for (const [n, a] of Object.entries(i)) {
    const o = a.expression, l = (Array.isArray(a.tracks) ? a.tracks : []).map((c) => {
      const p = c, u = p.follow, f = p.spring, g = (Array.isArray(p.keyframes) ? p.keyframes : []).map((y) => {
        const w = y;
        return { at: w.at, value: w.value };
      });
      return {
        layerId: p.layerId,
        property: p.property,
        unit: p.unit,
        ease: p.ease,
        mirror: p.mirror,
        follow: u ? {
          source: u.source,
          lagMs: u.lagMs,
          gain: u.gain,
          maxLagMs: j(u.maxLagMs) ? u.maxLagMs : t.maxLagMs
        } : void 0,
        spring: f ? {
          stiffness: f.stiffness,
          damping: f.damping,
          mass: f.mass
        } : void 0,
        samples: j(p.samples) ? p.samples : void 0,
        keyframes: g
      };
    });
    r[n] = {
      id: n,
      priority: a.priority,
      durationMs: a.durationMs === null || a.durationMs === void 0 ? null : a.durationMs,
      loop: a.loop === !0,
      layer: a.layer,
      expression: o && lt(o.id) ? { id: o.id, durationMs: o.durationMs } : null,
      tracks: l
    };
  }
  return {
    version: e.version,
    defaults: {
      samples: t.samples,
      maxLagMs: t.maxLagMs,
      unit: t.unit
    },
    motions: r
  };
}
const Ht = rn(Wr, (s) => console.warn(s));
function an(s = Ht) {
  const e = {};
  for (const t of et) {
    const i = s?.motions?.[t];
    if (!i) {
      e[t] = { ...Kr[t] };
      continue;
    }
    e[t] = {
      motionMs: i.durationMs,
      priority: i.priority,
      loop: i.loop,
      expression: i.expression?.id ?? null,
      expressionMs: i.expression?.durationMs ?? null
    };
  }
  return e;
}
const Zs = an(Ht);
class on {
  /**
   * 构造路由器。
   *
   * @param options.log 日志出口（缺省静默）
   */
  constructor(e = {}) {
    this.log = e.log ?? (() => {
    });
  }
  /**
   * 把一条指令翻译成 0..N 条 op。
   *
   * @param command 指令信封（不可信输入）
   * @returns 待投递到调度总线的 op 列表（可能为空）
   */
  route(e) {
    if (!e || typeof e != "object")
      return this.log("[pet] 丢弃非法指令信封（不是对象）"), [];
    const t = e, i = typeof t.type == "string" ? t.type : "";
    return i === "play" ? this.routePlay(t) : i === "expression" ? this.routeExpression(t) : (i !== "" && i !== "ready" && i !== "hit-state" && i !== "visible" && i !== "ping" && this.log(`[pet] 未知指令类型已忽略: type=${i}`), []);
  }
  /**
   * `{ type:'play', motion:'tap' }` → 动作 op（+ 伴随表情 op）。
   *
   * @param envelope 指令信封
   * @returns op 列表
   */
  routePlay(e) {
    const t = e.motion;
    if (!Bt(t))
      return this.log(`[pet] 未知动作已忽略: motion=${String(t)}`), [];
    const i = Zs[t], r = typeof e.reason == "string" && e.reason.length > 0 ? e.reason : `command:play:${t}`, n = st(e.priority) ? e.priority : i.priority, a = [
      {
        kind: "motion",
        id: t,
        layer: "base",
        priority: n,
        durationMs: i.motionMs ?? void 0,
        loop: i.loop,
        fadeMs: 0,
        reason: r
      }
    ];
    return i.expression && i.expressionMs && a.push({
      kind: "expression",
      id: i.expression,
      layer: "transient",
      priority: n,
      durationMs: i.expressionMs,
      fadeMs: 0,
      reason: `${r}:expression`
    }), a;
  }
  /**
   * `{ type:'expression', expression:'happy' }` → 表情 op。
   *
   * @param envelope 指令信封
   * @returns op 列表
   */
  routeExpression(e) {
    const t = e.expression;
    if (!lt(t))
      return this.log(`[pet] 未知表情已忽略: expression=${String(t)}`), [];
    const i = st(e.priority) ? e.priority : 1, r = Number.isFinite(e.durationMs) && e.durationMs > 0 ? e.durationMs : 1200, n = typeof e.reason == "string" && e.reason.length > 0 ? e.reason : `command:expression:${t}`;
    return [
      {
        kind: "expression",
        id: t,
        layer: "transient",
        priority: i,
        durationMs: r,
        fadeMs: 0,
        reason: n
      }
    ];
  }
}
const ln = 80, cn = 120, ei = 100, ti = "cubic-bezier(0.33, 0, 0.2, 1)", Pe = {
  /** 过渡时长。 */
  duration: "--pet-crossfade-ms",
  /** 过渡缓动。 */
  easing: "--pet-crossfade-ease"
};
function Ut(s = {}) {
  const e = s?.durationMs, t = typeof e == "number" && Number.isFinite(e) ? e : ei, i = Math.round(Math.min(cn, Math.max(ln, t))), r = s?.easing, n = typeof r == "string" && r.trim().length > 0 ? r.trim() : ti;
  return { durationMs: i, easing: n, cssTransition: `${i}ms ${n}` };
}
class pn {
  constructor() {
    this.sequence = 0, this.inFlight = null;
  }
  /**
   * 规划下一次过渡（并立刻作废上一次未完成的过渡）。
   *
   * @param fromIndex 淡出帧下标
   * @param toIndex 淡入帧下标
   * @param spec 过渡配置
   * @returns 过渡计划
   * @throws TypeError 当下标不合法（只允许 0 / 1 且两者不同）
   */
  plan(e, t, i = {}) {
    if (e !== 0 && e !== 1 || t !== 0 && t !== 1)
      throw new TypeError("CrossfadePlanner 的下标只能是 0 或 1");
    if (e === t)
      throw new TypeError("CrossfadePlanner 的来去下标必须不同（双缓冲互斥）");
    const r = this.inFlight;
    this.sequence += 1;
    const n = this.sequence;
    this.inFlight = n;
    const a = Ut(i);
    return {
      token: n,
      fromIndex: e,
      toIndex: t,
      cancelledToken: r,
      durationMs: a.durationMs,
      easing: a.easing
    };
  }
  /**
   * 判断某个令牌是否仍是最新的一次过渡。
   *
   * <p>异步回调（等帧解码、等过渡结束）落地前必须问一次，否则会把已经作废的过渡
   * 应用到画面上。</p>
   *
   * @param token 令牌
   * @returns 是否仍然有效
   */
  isCurrent(e) {
    return this.inFlight === e;
  }
  /**
   * 标记某次过渡已完成。
   *
   * @param token 令牌
   * @returns 是否真的收尾了（过期令牌返回 false）
   */
  complete(e) {
    return this.inFlight !== e ? !1 : (this.inFlight = null, !0);
  }
  /** 主动取消当前过渡（释放时用）。 */
  cancel() {
    this.inFlight = null;
  }
  /** 当前是否有过渡在飞。 */
  get isTransitioning() {
    return this.inFlight !== null;
  }
  /** 当前在飞的令牌；没有则 null。 */
  get pendingToken() {
    return this.inFlight;
  }
}
function dn(s) {
  return { ok: !0, outcomes: [], applied: 0, queued: 0, rejected: 0, rolledBack: !1, message: s };
}
function rs(s) {
  let e = 0, t = 0, i = 0;
  for (const r of s)
    r === "applied" ? e += 1 : r === "queued" ? t += 1 : i += 1;
  return { ok: i === 0 && t === 0, applied: e, queued: t, rejected: i };
}
const un = 1, fn = "scripts/build-pet-poses.mjs", hn = "plugins/desktop-pet/art/poses", bn = { masterToCss: 0.076171875, nativeToCss: 0.15234375, artWidth: 156, canvasWidth: 2048 }, gn = { xNative: 479.7, yNative: 1454, xSource: "measured-blue-skirt-centroid" }, yn = ["1x", "2x"], mn = /* @__PURE__ */ JSON.parse('{"sit":{"posture":"sit","assetId":"lingxi-pet-m2-sit-static-review-v1","status":"awaiting-static-review","masterScale":2,"canvas":{"width":2048,"height":3072},"nativeCanvas":{"width":1024,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":474,"y":1454},"-1":{"x":474,"y":1454}},"byFacingSource":"batch-single","spreadNative":0,"maxDeviationNative":0.16},"envelopeCss":{"left":-56.2148,"right":67.7168,"top":-164.3789,"bottom":0.0762},"clips":[{"id":"cycle","facing":-1,"frames":["sit_neutral","sit_blink","sit_neutral","sit_blink","sit_neutral","sit_blink","sit_neutral"],"loop":true,"frameMs":[2600,110,1800,90,100,110,1800]}],"frames":{"sit_neutral":{"id":"sit_neutral","facing":-1,"files":{"1x":{"file":"poses/sit/sit_neutral@1x.webp","url":"lxa://pet-poses/sit/sit_neutral@1x.webp","width":156,"height":234,"bytes":31846,"sha256":"44f0802390cd3f784090ffc93f51317792398b9eaf2156257a4074afbc90d7b8","format":"webp-lossless","contentId":"a81bf46d0ff6c7b8"},"2x":{"file":"poses/sit/sit_neutral@2x.webp","url":"lxa://pet-poses/sit/sit_neutral@2x.webp","width":312,"height":468,"bytes":100182,"sha256":"cf82cf28958e61cf95571fb20890bfd4cccfd83055dfa7800f1f64055d0563d0","format":"webp-lossless","contentId":"a81bf46d0ff6c7b8"}},"anchorNative":{"x":474,"y":1454},"inkNative":{"left":105,"top":375,"right":918.5,"bottom":1454.5},"airborneGapNative":0,"supportFootX":512},"sit_blink":{"id":"sit_blink","facing":-1,"files":{"1x":{"file":"poses/sit/sit_blink@1x.webp","url":"lxa://pet-poses/sit/sit_blink@1x.webp","width":156,"height":234,"bytes":31638,"sha256":"874de597d699ed3edba33fd3e8ef84f343b6c2f3d84b734081bdac1016141258","format":"webp-lossless","contentId":"da7c6cfcca74ed55"},"2x":{"file":"poses/sit/sit_blink@2x.webp","url":"lxa://pet-poses/sit/sit_blink@2x.webp","width":312,"height":468,"bytes":99010,"sha256":"25953a3cfce1332fb30d2708a23689f8bd951ab56438a60cbc32647bc2fd8faa","format":"webp-lossless","contentId":"da7c6cfcca74ed55"}},"anchorNative":{"x":474,"y":1454},"inkNative":{"left":105,"top":375,"right":918.5,"bottom":1454.5},"airborneGapNative":0,"supportFootX":512}},"provenance":{"adapter":"legacy-v1","manifestSha256":"a23441ddb6ab1015ec18288265bbf7497d151b2de9c5d6aaac0469bc44bee48d","consumedKeys":["canvas","nativeSourceCanvas","masterScale.factor","bodyAnchor.x","bodyAnchor.y","files[].file","files[].bbox","contactPoints.foot","plugins/desktop-pet/art/supplemental/gif-v1/manifest.json#clips.sit_blink.frames","plugins/desktop-pet/art/supplemental/gif-v1/manifest.json#clips.sit_blink.frameMs"],"aliasesResolved":[]}},"lie":{"posture":"lie","assetId":"lingxi-pet-m2-lie-review-v1","status":"awaiting-static-review","masterScale":2,"canvas":{"width":3072,"height":3072},"nativeCanvas":{"width":1536,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":733,"y":1468},"-1":{"x":733,"y":1468}},"byFacingSource":"batch-single","spreadNative":0,"maxDeviationNative":0.26},"envelopeCss":{"left":-108.4687,"right":120.4277,"top":-211.6055,"bottom":2.5137},"clips":[{"id":"enter","facing":-1,"frames":["lie_down_01_neutral","lie_down_02_neutral","lie_down_03_neutral","lie_neutral"],"loop":false,"frameMs":[120,120,120,120],"onEnd":"hold-last"},{"id":"exit","facing":-1,"frames":["lie_up_01_neutral","lie_up_02_neutral","lie_up_03_neutral"],"loop":false,"frameMs":[120,120,120],"onEnd":"return-stand"}],"frames":{"lie_down_01_neutral":{"id":"lie_down_01_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_01_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_01_neutral@1x.webp","width":234,"height":234,"bytes":43900,"sha256":"123ec4f5e122955b0d37345bda78994384664cbe94cc6aabff40664117f02fdc","format":"webp-lossless","contentId":"0b33b07d0909c2f4"},"2x":{"file":"poses/lie/lie_down_01_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_01_neutral@2x.webp","width":468,"height":468,"bytes":138522,"sha256":"6d8f6de02631ffb840c6a072bfc67b710e1512374537cc474d7d600d83688a20","format":"webp-lossless","contentId":"0b33b07d0909c2f4"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":273,"top":79,"right":1276.5,"bottom":1455.5},"airborneGapNative":0,"supportFootX":null},"lie_down_02_neutral":{"id":"lie_down_02_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_02_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_02_neutral@1x.webp","width":234,"height":234,"bytes":38354,"sha256":"3ffc91ab59543f05c1d670ffdd74686af423c6764b60888945f87486adf8cb85","format":"webp-lossless","contentId":"4033ac494ad279d4"},"2x":{"file":"poses/lie/lie_down_02_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_02_neutral@2x.webp","width":468,"height":468,"bytes":119182,"sha256":"ddc758752e0cfbe34988427c7ce02396fe52aa87800562be0a9c7c0c2cc62d10","format":"webp-lossless","contentId":"4033ac494ad279d4"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":273,"top":450,"right":1276.5,"bottom":1484.5},"airborneGapNative":0,"supportFootX":null},"lie_down_03_neutral":{"id":"lie_down_03_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_03_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@1x.webp","width":234,"height":234,"bytes":40468,"sha256":"b9ced8f7c64235fbd4a079ea5d06d854614f574e03ef6c1605b2b115b5938a5c","format":"webp-lossless","contentId":"ec47a0f4f8b17609"},"2x":{"file":"poses/lie/lie_down_03_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@2x.webp","width":468,"height":468,"bytes":128062,"sha256":"5ca3e349b91406eadf379794c0f192717a23bdc4aa74a73d93f9881e0a6d0f33","format":"webp-lossless","contentId":"ec47a0f4f8b17609"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":21,"top":646,"right":1523.5,"bottom":1468.5},"airborneGapNative":0,"supportFootX":null},"lie_neutral":{"id":"lie_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_03_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@1x.webp","width":234,"height":234,"bytes":40468,"sha256":"b9ced8f7c64235fbd4a079ea5d06d854614f574e03ef6c1605b2b115b5938a5c","format":"webp-lossless","contentId":"ec47a0f4f8b17609"},"2x":{"file":"poses/lie/lie_down_03_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@2x.webp","width":468,"height":468,"bytes":128062,"sha256":"5ca3e349b91406eadf379794c0f192717a23bdc4aa74a73d93f9881e0a6d0f33","format":"webp-lossless","contentId":"ec47a0f4f8b17609"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":21,"top":646,"right":1523.5,"bottom":1468.5},"airborneGapNative":0,"supportFootX":null},"lie_up_01_neutral":{"id":"lie_up_01_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_03_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@1x.webp","width":234,"height":234,"bytes":40468,"sha256":"b9ced8f7c64235fbd4a079ea5d06d854614f574e03ef6c1605b2b115b5938a5c","format":"webp-lossless","contentId":"ec47a0f4f8b17609"},"2x":{"file":"poses/lie/lie_down_03_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_03_neutral@2x.webp","width":468,"height":468,"bytes":128062,"sha256":"5ca3e349b91406eadf379794c0f192717a23bdc4aa74a73d93f9881e0a6d0f33","format":"webp-lossless","contentId":"ec47a0f4f8b17609"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":21,"top":646,"right":1523.5,"bottom":1468.5},"airborneGapNative":0,"supportFootX":null},"lie_up_02_neutral":{"id":"lie_up_02_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_02_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_02_neutral@1x.webp","width":234,"height":234,"bytes":38354,"sha256":"3ffc91ab59543f05c1d670ffdd74686af423c6764b60888945f87486adf8cb85","format":"webp-lossless","contentId":"4033ac494ad279d4"},"2x":{"file":"poses/lie/lie_down_02_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_02_neutral@2x.webp","width":468,"height":468,"bytes":119182,"sha256":"ddc758752e0cfbe34988427c7ce02396fe52aa87800562be0a9c7c0c2cc62d10","format":"webp-lossless","contentId":"4033ac494ad279d4"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":273,"top":450,"right":1276.5,"bottom":1484.5},"airborneGapNative":0,"supportFootX":null},"lie_up_03_neutral":{"id":"lie_up_03_neutral","facing":-1,"files":{"1x":{"file":"poses/lie/lie_down_01_neutral@1x.webp","url":"lxa://pet-poses/lie/lie_down_01_neutral@1x.webp","width":234,"height":234,"bytes":43900,"sha256":"123ec4f5e122955b0d37345bda78994384664cbe94cc6aabff40664117f02fdc","format":"webp-lossless","contentId":"0b33b07d0909c2f4"},"2x":{"file":"poses/lie/lie_down_01_neutral@2x.webp","url":"lxa://pet-poses/lie/lie_down_01_neutral@2x.webp","width":468,"height":468,"bytes":138522,"sha256":"6d8f6de02631ffb840c6a072bfc67b710e1512374537cc474d7d600d83688a20","format":"webp-lossless","contentId":"0b33b07d0909c2f4"}},"anchorNative":{"x":733,"y":1468},"inkNative":{"left":273,"top":79,"right":1276.5,"bottom":1455.5},"airborneGapNative":0,"supportFootX":null}},"provenance":{"adapter":"files-sequences-v2","manifestSha256":"b0e481488cf3bca1a13b59bb4f91b951ca5c5c4bdb42a6460b5efa5558360c45","consumedKeys":["canvas","nativeSourceCanvas","masterScale.factor","bodyAnchor.x","bodyAnchor.y","files[].file","files[].bbox","sequences.down","sequences.neutral","sequences.up","aliases"],"aliasesResolved":["lie_down_03_neutral@2x.png → lie_neutral@2x.png","lie_up_01_neutral@2x.png → lie_neutral@2x.png","lie_up_02_neutral@2x.png → lie_down_02_neutral@2x.png","lie_up_03_neutral@2x.png → lie_down_01_neutral@2x.png"]}},"sleep":{"posture":"sleep","assetId":"desktop-pet/poses/sleep","status":"awaiting-static-review","masterScale":2,"canvas":{"width":3072,"height":3072},"nativeCanvas":{"width":1536,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":732,"y":1468},"-1":{"x":732,"y":1468}},"byFacingSource":"batch-single","spreadNative":1.75,"maxDeviationNative":1},"envelopeCss":{"left":-108.3164,"right":120.5039,"top":-125.2266,"bottom":0},"clips":[{"id":"cycle","facing":-1,"frames":["neutral","breathIn","breathOut"],"loop":true,"frameMs":[1800,1800,1800]},{"id":"exit","facing":-1,"frames":["startle"],"loop":false,"frameMs":[300],"onEnd":"return-stand"}],"frames":{"neutral":{"id":"neutral","facing":-1,"files":{"1x":{"file":"poses/sleep/neutral@1x.webp","url":"lxa://pet-poses/sleep/neutral@1x.webp","width":234,"height":234,"bytes":39776,"sha256":"cb70973254dbee7626162cf1cf691167148af95da4800e625d57171709a028e1","format":"webp-lossless","contentId":"d645872051add4af"},"2x":{"file":"poses/sleep/neutral@2x.webp","url":"lxa://pet-poses/sleep/neutral@2x.webp","width":468,"height":468,"bytes":125900,"sha256":"83991e02f5e18cffd267a2bfcd6e2c7763b15343b038ce6474152d06fe2f058f","format":"webp-lossless","contentId":"d645872051add4af"}},"anchorNative":{"x":732,"y":1468},"inkNative":{"left":21,"top":646,"right":1523,"bottom":1468},"airborneGapNative":0,"supportFootX":null},"breathIn":{"id":"breathIn","facing":-1,"files":{"1x":{"file":"poses/sleep/breathIn@1x.webp","url":"lxa://pet-poses/sleep/breathIn@1x.webp","width":234,"height":234,"bytes":39960,"sha256":"4e5d8b236ca3958a882c137a62cd6c84a8592bad2931f0f632bd510ba12399ed","format":"webp-lossless","contentId":"56eff5fb04eb62a0"},"2x":{"file":"poses/sleep/breathIn@2x.webp","url":"lxa://pet-poses/sleep/breathIn@2x.webp","width":468,"height":468,"bytes":126012,"sha256":"176e69daccb1c3fc8ecfc189b1c6f1146034ad416beb933cef449db1579e0116","format":"webp-lossless","contentId":"56eff5fb04eb62a0"}},"anchorNative":{"x":732,"y":1468},"inkNative":{"left":21,"top":646,"right":1523,"bottom":1468},"airborneGapNative":0,"supportFootX":null},"breathOut":{"id":"breathOut","facing":-1,"files":{"1x":{"file":"poses/sleep/breathOut@1x.webp","url":"lxa://pet-poses/sleep/breathOut@1x.webp","width":234,"height":234,"bytes":39760,"sha256":"71f41f4e65b9065264bea9041f5e428b80741e8047be137b7e37ab48f6443923","format":"webp-lossless","contentId":"6124910f64a76930"},"2x":{"file":"poses/sleep/breathOut@2x.webp","url":"lxa://pet-poses/sleep/breathOut@2x.webp","width":468,"height":468,"bytes":125670,"sha256":"4d52cd3f963c273a13f7c6b29378dcd8ad4c3b1cd9f3711762ca014b8bc99c5d","format":"webp-lossless","contentId":"6124910f64a76930"}},"anchorNative":{"x":732,"y":1468},"inkNative":{"left":21,"top":646,"right":1523,"bottom":1468},"airborneGapNative":0,"supportFootX":null},"startle":{"id":"startle","facing":-1,"files":{"1x":{"file":"poses/sleep/startle@1x.webp","url":"lxa://pet-poses/sleep/startle@1x.webp","width":234,"height":234,"bytes":40530,"sha256":"b24dc4d6d36d42cfa92199c86ba3af5dc342e10b303949943dc1950778c83361","format":"webp-lossless","contentId":"d550dc47539e5a5b"},"2x":{"file":"poses/sleep/startle@2x.webp","url":"lxa://pet-poses/sleep/startle@2x.webp","width":468,"height":468,"bytes":128140,"sha256":"9c41db69e019151d376e442d73598d0f6f2858a320c9a96a40a5de5a5283ca68","format":"webp-lossless","contentId":"d550dc47539e5a5b"}},"anchorNative":{"x":732,"y":1468},"inkNative":{"left":21,"top":646,"right":1523,"bottom":1468},"airborneGapNative":0,"supportFootX":null}},"provenance":{"adapter":"frames-nested-v3","manifestSha256":"e25b578f97e33b05c41160fffe79206972523461d196dd665ab5d3a999194f8a","consumedKeys":["canvas","nativeSourceCanvas","masterScale","bodyAnchor.x","bodyAnchor.y","bodyAnchor.byFacing","frames[].id","frames[].facing","frames[].file","frames[].master.bbox","frames[].native.bbox","frames[].contactPoints.airborneGap","frames[].contactPoints.support.centerX"],"aliasesResolved":[]}},"walk":{"posture":"walk","assetId":"desktop-pet.poses.walk","status":"awaiting-static-review","masterScale":2,"canvas":{"width":3072,"height":3072},"nativeCanvas":{"width":1536,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":768,"y":1453},"-1":{"x":768,"y":1453}},"byFacingSource":"batch-single","spreadNative":1.69,"maxDeviationNative":1.08},"envelopeCss":{"left":-114.8672,"right":110.9063,"top":-211.3008,"bottom":0},"clips":[{"id":"cycle","facing":-1,"frames":["l1","l2","l3","l4"],"loop":true,"frameMs":[110,110,110,110]},{"id":"cycle","facing":1,"frames":["r1","r2","r3","r4"],"loop":true,"frameMs":[110,110,110,110]}],"frames":{"l1":{"id":"l1","facing":-1,"files":{"1x":{"file":"poses/walk/l1@1x.webp","url":"lxa://pet-poses/walk/l1@1x.webp","width":234,"height":234,"bytes":41440,"sha256":"ea8beaa02d68447692518589b5d1f96a333c55868f19af2a8aef161a2b86e2ea","format":"webp-lossless","contentId":"07c7b4603a72b9d4"},"2x":{"file":"poses/walk/l1@2x.webp","url":"lxa://pet-poses/walk/l1@2x.webp","width":468,"height":468,"bytes":129326,"sha256":"3296420084cbe9461cbca213d9e6fd9993590e64c1b202315edd4ad0a6af3cf5","format":"webp-lossless","contentId":"07c7b4603a72b9d4"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":464,"top":85,"right":1496,"bottom":1453},"airborneGapNative":0,"supportFootX":623},"l2":{"id":"l2","facing":-1,"files":{"1x":{"file":"poses/walk/l2@1x.webp","url":"lxa://pet-poses/walk/l2@1x.webp","width":234,"height":234,"bytes":39922,"sha256":"30b0674a9a6cb79f9e003bad26878ad3bcbee38365f0bdbc1f1d6d8bdd1042e9","format":"webp-lossless","contentId":"da2cd074c6370820"},"2x":{"file":"poses/walk/l2@2x.webp","url":"lxa://pet-poses/walk/l2@2x.webp","width":468,"height":468,"bytes":125434,"sha256":"c6236a3c931dc5d66bf1eed8fef51327f0f04d976e02729864265958d6577228","format":"webp-lossless","contentId":"da2cd074c6370820"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":456,"top":92,"right":1477,"bottom":1453},"airborneGapNative":0,"supportFootX":955.5},"l3":{"id":"l3","facing":-1,"files":{"1x":{"file":"poses/walk/l3@1x.webp","url":"lxa://pet-poses/walk/l3@1x.webp","width":234,"height":234,"bytes":39472,"sha256":"74fe64d49941539611b5930eab2880e2f1e369b64ea8128298beb0a3e89b7f5a","format":"webp-lossless","contentId":"c665fa6db97c33d6"},"2x":{"file":"poses/walk/l3@2x.webp","url":"lxa://pet-poses/walk/l3@2x.webp","width":468,"height":468,"bytes":123216,"sha256":"e544a58a47941789b6ccf430fa80d4ecdb781b6c4af8aa24ad304748d5568aea","format":"webp-lossless","contentId":"c665fa6db97c33d6"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":446,"top":81,"right":1481,"bottom":1453},"airborneGapNative":0,"supportFootX":649},"l4":{"id":"l4","facing":-1,"files":{"1x":{"file":"poses/walk/l4@1x.webp","url":"lxa://pet-poses/walk/l4@1x.webp","width":234,"height":234,"bytes":44172,"sha256":"e0000681bc159cd0c2105625e75d8dd4df00a636e133fd642455657573bd5c62","format":"webp-lossless","contentId":"3712585596460e65"},"2x":{"file":"poses/walk/l4@2x.webp","url":"lxa://pet-poses/walk/l4@2x.webp","width":468,"height":468,"bytes":138570,"sha256":"e52af731c5adfb2632b9a561f93bdf15d2e9856d3af0970d6c26d14c740f187d","format":"webp-lossless","contentId":"3712585596460e65"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":357,"top":66,"right":1459,"bottom":1453},"airborneGapNative":0,"supportFootX":925},"r1":{"id":"r1","facing":1,"files":{"1x":{"file":"poses/walk/r1@1x.webp","url":"lxa://pet-poses/walk/r1@1x.webp","width":234,"height":234,"bytes":41706,"sha256":"71ac806c30c346d3c6f7b89143e71bb27e6c41a69999e91b1ad6b4b8c3ab8ef5","format":"webp-lossless","contentId":"0a1ad504065a2b14"},"2x":{"file":"poses/walk/r1@2x.webp","url":"lxa://pet-poses/walk/r1@2x.webp","width":468,"height":468,"bytes":129194,"sha256":"c07f6f1f46348d5674291d07cd680277747586730a3598155d26be6a4717977a","format":"webp-lossless","contentId":"0a1ad504065a2b14"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":15,"top":68,"right":1080,"bottom":1453},"airborneGapNative":0,"supportFootX":932},"r2":{"id":"r2","facing":1,"files":{"1x":{"file":"poses/walk/r2@1x.webp","url":"lxa://pet-poses/walk/r2@1x.webp","width":234,"height":234,"bytes":39092,"sha256":"e412b087a20a0f66d5a61d5f3346666ee932779f9ed2405ec1c26aaea8adc00a","format":"webp-lossless","contentId":"128bc1ccdb65fabe"},"2x":{"file":"poses/walk/r2@2x.webp","url":"lxa://pet-poses/walk/r2@2x.webp","width":468,"height":468,"bytes":121408,"sha256":"654c9e0a421b4cd52c85729fff26ba627f94a19e491b8e4cc0ed6f5511820cae","format":"webp-lossless","contentId":"128bc1ccdb65fabe"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":62,"top":68,"right":1101,"bottom":1453},"airborneGapNative":0,"supportFootX":602},"r3":{"id":"r3","facing":1,"files":{"1x":{"file":"poses/walk/r3@1x.webp","url":"lxa://pet-poses/walk/r3@1x.webp","width":234,"height":234,"bytes":41208,"sha256":"17da8e9b44484d7f1a372847cb7cd5579b4a3523e8796f1d8e9c2dc8bf7038d9","format":"webp-lossless","contentId":"bd7f0eb7856cb7d8"},"2x":{"file":"poses/walk/r3@2x.webp","url":"lxa://pet-poses/walk/r3@2x.webp","width":468,"height":468,"bytes":128990,"sha256":"eff4db91d4fc35fa7e0961e6f6fd5d11260edb9f160e77f379bebb65f691a5aa","format":"webp-lossless","contentId":"bd7f0eb7856cb7d8"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":14,"top":78,"right":1049,"bottom":1453},"airborneGapNative":0,"supportFootX":936},"r4":{"id":"r4","facing":1,"files":{"1x":{"file":"poses/walk/r4@1x.webp","url":"lxa://pet-poses/walk/r4@1x.webp","width":234,"height":234,"bytes":42202,"sha256":"47968f284e7de3bdc2529587ca974e652695bcccf0b823458735f7eff7d8ea72","format":"webp-lossless","contentId":"df65f5714d5808ed"},"2x":{"file":"poses/walk/r4@2x.webp","url":"lxa://pet-poses/walk/r4@2x.webp","width":468,"height":468,"bytes":132890,"sha256":"ef820513809452aa2a7168beb7c15b3038feadb3a64bd114adc07a03e9eb2dc5","format":"webp-lossless","contentId":"df65f5714d5808ed"}},"anchorNative":{"x":768,"y":1453},"inkNative":{"left":42,"top":77,"right":1104,"bottom":1453},"airborneGapNative":0,"supportFootX":599}},"provenance":{"adapter":"frames-nested-v3","manifestSha256":"65629bdd3de1103f5de1b5a07ded35cf9a08457ffa92e03ca9562955eadfe460","consumedKeys":["canvas","nativeSourceCanvas","masterScale","bodyAnchor.x","bodyAnchor.y","bodyAnchor.byFacing","frames[].id","frames[].facing","frames[].file","frames[].master.bbox","frames[].native.bbox","frames[].contactPoints.airborneGap","frames[].contactPoints.support.centerX"],"aliasesResolved":[]}},"run":{"posture":"run","assetId":"desktop-pet/poses/run","status":"awaiting-static-review","masterScale":2,"canvas":{"width":3072,"height":3072},"nativeCanvas":{"width":1536,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":836,"y":1454},"-1":{"x":700,"y":1454}},"byFacingSource":"measured-per-facing","spreadNative":1.1,"maxDeviationNative":0},"envelopeCss":{"left":-122.0273,"right":124.7695,"top":-210.6914,"bottom":-0.1523},"clips":[{"id":"cycle","facing":-1,"frames":["l1","l2","l3","l4","l5","l6"],"loop":true,"frameMs":[90,90,90,90,90,90]},{"id":"cycle","facing":1,"frames":["r1","r2","r3","r4","r5","r6"],"loop":true,"frameMs":[90,90,90,90,90,90]}],"frames":{"l1":{"id":"l1","facing":-1,"files":{"1x":{"file":"poses/run/l1@1x.webp","url":"lxa://pet-poses/run/l1@1x.webp","width":234,"height":234,"bytes":45830,"sha256":"d5f9d59d48739d1a14c082fc595f06ce4a105f0976d31726e531712b131d9085","format":"webp-lossless","contentId":"5d5e2413caa4fc79"},"2x":{"file":"poses/run/l1@2x.webp","url":"lxa://pet-poses/run/l1@2x.webp","width":468,"height":468,"bytes":144280,"sha256":"1abc6841ec3e55b2e2d31a905cae77321ff81652a61bf0b47d30e8eae50b2d31","format":"webp-lossless","contentId":"5d5e2413caa4fc79"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":280,"top":71,"right":1519,"bottom":1453},"airborneGapNative":0,"supportFootX":1099},"l2":{"id":"l2","facing":-1,"files":{"1x":{"file":"poses/run/l2@1x.webp","url":"lxa://pet-poses/run/l2@1x.webp","width":234,"height":234,"bytes":43122,"sha256":"99a00748d6062a9d1cf56860a693a011c03680210889aaae14b975a175bef93e","format":"webp-lossless","contentId":"d68d9c89fe42729d"},"2x":{"file":"poses/run/l2@2x.webp","url":"lxa://pet-poses/run/l2@2x.webp","width":468,"height":468,"bytes":135362,"sha256":"918d95bdbef0734acf3c1d8478f462d302de50ecce5cd8870c8022e7adccbed1","format":"webp-lossless","contentId":"d68d9c89fe42729d"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":305,"top":87,"right":1513,"bottom":1453},"airborneGapNative":0,"supportFootX":636},"l3":{"id":"l3","facing":-1,"files":{"1x":{"file":"poses/run/l3@1x.webp","url":"lxa://pet-poses/run/l3@1x.webp","width":234,"height":234,"bytes":42938,"sha256":"773952f2171f7b4ff0b1c7df7d42b1b6494cb2b82a32bec0887c16aadba94df2","format":"webp-lossless","contentId":"355e7e0aaf0c8c28"},"2x":{"file":"poses/run/l3@2x.webp","url":"lxa://pet-poses/run/l3@2x.webp","width":468,"height":468,"bytes":134578,"sha256":"f1242879d47c0e35ced33b5de0c2fb4d1e2a7d4d246b82b4c4fbb3bb17e559a6","format":"webp-lossless","contentId":"355e7e0aaf0c8c28"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":322,"top":73,"right":1488,"bottom":1453},"airborneGapNative":0,"supportFootX":1033},"l4":{"id":"l4","facing":-1,"files":{"1x":{"file":"poses/run/l4@1x.webp","url":"lxa://pet-poses/run/l4@1x.webp","width":234,"height":234,"bytes":38332,"sha256":"df75c4fa2dad2946eaafd4a00a2589dbf10d7fd8a6e079b6939f387ae4994f29","format":"webp-lossless","contentId":"03a07cbe9f5313b9"},"2x":{"file":"poses/run/l4@2x.webp","url":"lxa://pet-poses/run/l4@2x.webp","width":468,"height":468,"bytes":120410,"sha256":"1a2a552cd85427e21605720dbfca84c5777669c2dbe59059b96d17f70582ad7b","format":"webp-lossless","contentId":"03a07cbe9f5313b9"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":327,"top":139,"right":1497,"bottom":1405},"airborneGapNative":48,"supportFootX":null},"l5":{"id":"l5","facing":-1,"files":{"1x":{"file":"poses/run/l5@1x.webp","url":"lxa://pet-poses/run/l5@1x.webp","width":234,"height":234,"bytes":43882,"sha256":"e02e33c9f3b427e4a65013fdc51cae39bc582216d3c0903356fb934013175557","format":"webp-lossless","contentId":"5a3fcc074a6bc01a"},"2x":{"file":"poses/run/l5@2x.webp","url":"lxa://pet-poses/run/l5@2x.webp","width":468,"height":468,"bytes":137634,"sha256":"99ac271f898bbbd8b74bda038db1d1cbceebb18dfc132fe6bfac159e9ae90f48","format":"webp-lossless","contentId":"5a3fcc074a6bc01a"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":345,"top":77,"right":1476,"bottom":1453},"airborneGapNative":0,"supportFootX":578.5},"l6":{"id":"l6","facing":-1,"files":{"1x":{"file":"poses/run/l6@1x.webp","url":"lxa://pet-poses/run/l6@1x.webp","width":234,"height":234,"bytes":43646,"sha256":"6cb0174aae871aa809ba537163d5967d37e623a97aa4ccb9f976850c5fe6b0f7","format":"webp-lossless","contentId":"b63664be859cd86e"},"2x":{"file":"poses/run/l6@2x.webp","url":"lxa://pet-poses/run/l6@2x.webp","width":468,"height":468,"bytes":138586,"sha256":"7ab2acd2a9f031a34e0292d1a3bba2ba3c7b5edb76b43656d627684e66f2a64b","format":"webp-lossless","contentId":"b63664be859cd86e"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":427,"top":96,"right":1421,"bottom":1453},"airborneGapNative":0,"supportFootX":875},"r1":{"id":"r1","facing":1,"files":{"1x":{"file":"poses/run/r1@1x.webp","url":"lxa://pet-poses/run/r1@1x.webp","width":234,"height":234,"bytes":40908,"sha256":"04c74c3c328bcebf6ba95c2da2bdac7ef452f3f6379a71031219c3aa4d53091e","format":"webp-lossless","contentId":"a73823f0915a1a9a"},"2x":{"file":"poses/run/r1@2x.webp","url":"lxa://pet-poses/run/r1@2x.webp","width":468,"height":468,"bytes":128276,"sha256":"4d251358119b62e20a079c49da3e8dbbc0039c7cd124d9e0b1695ab3cc60c4cf","format":"webp-lossless","contentId":"a73823f0915a1a9a"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":209,"top":78,"right":1278,"bottom":1453},"airborneGapNative":0,"supportFootX":525},"r2":{"id":"r2","facing":1,"files":{"1x":{"file":"poses/run/r2@1x.webp","url":"lxa://pet-poses/run/r2@1x.webp","width":234,"height":234,"bytes":42906,"sha256":"6822c70b16f36177e34097fa8287923a2e35a98f19a766e0adde68cc6f99eb26","format":"webp-lossless","contentId":"2daff78fe8ff764c"},"2x":{"file":"poses/run/r2@2x.webp","url":"lxa://pet-poses/run/r2@2x.webp","width":468,"height":468,"bytes":136372,"sha256":"e5344e55a106fd8dfd0eb46e8a3473bb45052f0c4771ad45b5337fee82403a34","format":"webp-lossless","contentId":"2daff78fe8ff764c"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":108,"top":98,"right":1196,"bottom":1453},"airborneGapNative":0,"supportFootX":1019},"r3":{"id":"r3","facing":1,"files":{"1x":{"file":"poses/run/r3@1x.webp","url":"lxa://pet-poses/run/r3@1x.webp","width":234,"height":234,"bytes":40656,"sha256":"f2dc9f61c33da922e3e6467224817b18ba1f80c367bc4f30e53dccc24bf870e7","format":"webp-lossless","contentId":"9a75175b72ebed90"},"2x":{"file":"poses/run/r3@2x.webp","url":"lxa://pet-poses/run/r3@2x.webp","width":468,"height":468,"bytes":127980,"sha256":"9e79eb714d20072c1234db9f36c3471f14796ce9901db1eec41fc0526ed6a62d","format":"webp-lossless","contentId":"9a75175b72ebed90"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":35,"top":90,"right":1185,"bottom":1453},"airborneGapNative":0,"supportFootX":519.5},"r4":{"id":"r4","facing":1,"files":{"1x":{"file":"poses/run/r4@1x.webp","url":"lxa://pet-poses/run/r4@1x.webp","width":234,"height":234,"bytes":39384,"sha256":"0b5e2dc0a1b15f69f14d6931c66c417ac7d9eb7df66e2c81365769cb51e02ab7","format":"webp-lossless","contentId":"9d70a1f5ea80837a"},"2x":{"file":"poses/run/r4@2x.webp","url":"lxa://pet-poses/run/r4@2x.webp","width":468,"height":468,"bytes":124272,"sha256":"b48dd851c8a2478a4af3680f57367be6956a38a3b68f2fa323ffccc4aff64fc3","format":"webp-lossless","contentId":"9d70a1f5ea80837a"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":263,"top":97,"right":1216,"bottom":1405},"airborneGapNative":48,"supportFootX":null},"r5":{"id":"r5","facing":1,"files":{"1x":{"file":"poses/run/r5@1x.webp","url":"lxa://pet-poses/run/r5@1x.webp","width":234,"height":234,"bytes":41782,"sha256":"9bb6493756e1d0ff74bc447fada0a80c5ab3d8f4c4dafbb8255845eadbedc03b","format":"webp-lossless","contentId":"284c5870cb6b1ca9"},"2x":{"file":"poses/run/r5@2x.webp","url":"lxa://pet-poses/run/r5@2x.webp","width":468,"height":468,"bytes":131410,"sha256":"3fc8ed6c22a9d3139c3b178829d6f7df734971cfcb833f398187d41af4d98a06","format":"webp-lossless","contentId":"284c5870cb6b1ca9"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":205,"top":76,"right":1229,"bottom":1453},"airborneGapNative":0,"supportFootX":1021.5},"r6":{"id":"r6","facing":1,"files":{"1x":{"file":"poses/run/r6@1x.webp","url":"lxa://pet-poses/run/r6@1x.webp","width":234,"height":234,"bytes":35826,"sha256":"a52165ad68ab726366b3aa694f73beb03ff6d8ede3776a3001466addc920183b","format":"webp-lossless","contentId":"1f727a4e5205a631"},"2x":{"file":"poses/run/r6@2x.webp","url":"lxa://pet-poses/run/r6@2x.webp","width":468,"height":468,"bytes":114324,"sha256":"2472591ee9c737b9b93b4d11fc176b47b2b19a190a7661481bef7618726d37d1","format":"webp-lossless","contentId":"1f727a4e5205a631"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":270,"top":78,"right":1116,"bottom":1453},"airborneGapNative":0,"supportFootX":737}},"provenance":{"adapter":"frames-nested-v3","manifestSha256":"09710856eb6f2365ddca46dfbea51c646902489cb12618822f8bc62fbd500266","consumedKeys":["canvas","nativeSourceCanvas","masterScale","bodyAnchor.x","bodyAnchor.y","bodyAnchor.byFacing","frames[].id","frames[].facing","frames[].file","frames[].master.bbox","frames[].native.bbox","frames[].contactPoints.airborneGap","frames[].contactPoints.support.centerX"],"aliasesResolved":[]}},"jump":{"posture":"jump","assetId":"desktop-pet/poses/jump","status":"awaiting-static-review","masterScale":2,"canvas":{"width":3072,"height":3072},"nativeCanvas":{"width":1536,"height":1536},"bodyAnchor":{"byFacing":{"1":{"x":836,"y":1454},"-1":{"x":700,"y":1454}},"byFacingSource":"measured-per-facing","spreadNative":1,"maxDeviationNative":0},"envelopeCss":{"left":-111.3633,"right":115.3242,"top":-218.4609,"bottom":-0.1523},"clips":[{"id":"once","facing":-1,"frames":["anticipate","ascend","apex","descend","land"],"loop":false,"frameMs":[130,130,130,130,130],"onEnd":"return-stand"},{"id":"once","facing":1,"frames":["r_anticipate","r_ascend","r_apex","r_descend","r_land"],"loop":false,"frameMs":[130,130,130,130,130],"onEnd":"return-stand"}],"frames":{"anticipate":{"id":"anticipate","facing":-1,"files":{"1x":{"file":"poses/jump/anticipate@1x.webp","url":"lxa://pet-poses/jump/anticipate@1x.webp","width":234,"height":234,"bytes":48690,"sha256":"e2cb0653ae52de044ed3f622aef2551a9a5cc5a599b67d6867671f82666a14bb","format":"webp-lossless","contentId":"a57ea847fb147df7"},"2x":{"file":"poses/jump/anticipate@2x.webp","url":"lxa://pet-poses/jump/anticipate@2x.webp","width":468,"height":468,"bytes":155916,"sha256":"ff3c6bc8751a372f4dcbfc17865462b0fabeba1a496b3623e75320796da51e87","format":"webp-lossless","contentId":"a57ea847fb147df7"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":169,"top":78,"right":1347,"bottom":1453},"airborneGapNative":0,"supportFootX":975.5},"ascend":{"id":"ascend","facing":-1,"files":{"1x":{"file":"poses/jump/ascend@1x.webp","url":"lxa://pet-poses/jump/ascend@1x.webp","width":234,"height":234,"bytes":42538,"sha256":"2d29713a30e204ca86406e4b18c327d143440ddae8f30021a47d26485c52f0b2","format":"webp-lossless","contentId":"a105c4134632644d"},"2x":{"file":"poses/jump/ascend@2x.webp","url":"lxa://pet-poses/jump/ascend@2x.webp","width":468,"height":468,"bytes":135694,"sha256":"d04371138025a0b11277fb61b2ae0d7b14ff9bc4578f27231b98e0c8245f6861","format":"webp-lossless","contentId":"a105c4134632644d"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":300,"top":34,"right":1384,"bottom":1377},"airborneGapNative":76,"supportFootX":null},"apex":{"id":"apex","facing":-1,"files":{"1x":{"file":"poses/jump/apex@1x.webp","url":"lxa://pet-poses/jump/apex@1x.webp","width":234,"height":234,"bytes":42446,"sha256":"067e11868b4e823e12301b8e7cf0a7fd76701da0436091e63aee2df7b491ca97","format":"webp-lossless","contentId":"e739da909ec6cefa"},"2x":{"file":"poses/jump/apex@2x.webp","url":"lxa://pet-poses/jump/apex@2x.webp","width":468,"height":468,"bytes":135024,"sha256":"9afaabbbbc23318253774f4b2ddea5a60dba52c06d90545b18fcf6c1a97c36ef","format":"webp-lossless","contentId":"e739da909ec6cefa"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":358,"top":20,"right":1405,"bottom":1283},"airborneGapNative":170,"supportFootX":null},"descend":{"id":"descend","facing":-1,"files":{"1x":{"file":"poses/jump/descend@1x.webp","url":"lxa://pet-poses/jump/descend@1x.webp","width":234,"height":234,"bytes":41810,"sha256":"9091fe15ec91c7de0365260febcc72d5e4cf3982620f61fbecaf1d4f56499c24","format":"webp-lossless","contentId":"f43195b4714bafab"},"2x":{"file":"poses/jump/descend@2x.webp","url":"lxa://pet-poses/jump/descend@2x.webp","width":468,"height":468,"bytes":133674,"sha256":"3eb0790fbd0179a6f7162528e5559401121d64d53af01d6fc60926d09cd66c78","format":"webp-lossless","contentId":"f43195b4714bafab"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":303,"top":35,"right":1372,"bottom":1389},"airborneGapNative":64,"supportFootX":null},"land":{"id":"land","facing":-1,"files":{"1x":{"file":"poses/jump/land@1x.webp","url":"lxa://pet-poses/jump/land@1x.webp","width":234,"height":234,"bytes":48858,"sha256":"aba4bd4b9bd36c70c596ae791407ecc0b7edcc59e1024c1a7cc583ca1f3f725e","format":"webp-lossless","contentId":"37ca6ba6dfa749d0"},"2x":{"file":"poses/jump/land@2x.webp","url":"lxa://pet-poses/jump/land@2x.webp","width":468,"height":468,"bytes":155874,"sha256":"eadc5238bde0b5dba80dced026ecdcfa6a28903e9ea4dfa668afc8dcb30611a6","format":"webp-lossless","contentId":"37ca6ba6dfa749d0"}},"anchorNative":{"x":700,"y":1454},"inkNative":{"left":263,"top":74,"right":1457,"bottom":1453},"airborneGapNative":0,"supportFootX":865.5},"r_anticipate":{"id":"r_anticipate","facing":1,"files":{"1x":{"file":"poses/jump/r_anticipate@1x.webp","url":"lxa://pet-poses/jump/r_anticipate@1x.webp","width":234,"height":234,"bytes":47214,"sha256":"8eec4ae8f9c6166c45b26825388b79b262ffd7eb482c1dbfe58d67443f52c77c","format":"webp-lossless","contentId":"683299f764f97c70"},"2x":{"file":"poses/jump/r_anticipate@2x.webp","url":"lxa://pet-poses/jump/r_anticipate@2x.webp","width":468,"height":468,"bytes":151240,"sha256":"5e366dee14c85d62c2ea4025fa43f53e78ffb4ae94cf4b72d2e1edd393203fcc","format":"webp-lossless","contentId":"683299f764f97c70"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":105,"top":97,"right":1354,"bottom":1453},"airborneGapNative":0,"supportFootX":761.5},"r_ascend":{"id":"r_ascend","facing":1,"files":{"1x":{"file":"poses/jump/r_ascend@1x.webp","url":"lxa://pet-poses/jump/r_ascend@1x.webp","width":234,"height":234,"bytes":36442,"sha256":"a5361ad10daebe546a60a9e9764a3ef5f093f3667338219de99eae82f8d48493","format":"webp-lossless","contentId":"4c768bd7871abd3a"},"2x":{"file":"poses/jump/r_ascend@2x.webp","url":"lxa://pet-poses/jump/r_ascend@2x.webp","width":468,"height":468,"bytes":115454,"sha256":"fdcbc54435fa396b51f183b9e2097ddd149c71356d67eaca0dab1202495a9b85","format":"webp-lossless","contentId":"4c768bd7871abd3a"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":205,"top":106,"right":1213,"bottom":1377},"airborneGapNative":76,"supportFootX":null},"r_apex":{"id":"r_apex","facing":1,"files":{"1x":{"file":"poses/jump/r_apex@1x.webp","url":"lxa://pet-poses/jump/r_apex@1x.webp","width":234,"height":234,"bytes":39884,"sha256":"17756851b5c50c506883ee132ae16e6621285a79b4c513d3aa8291f169e1a566","format":"webp-lossless","contentId":"c0183b41ca11900c"},"2x":{"file":"poses/jump/r_apex@2x.webp","url":"lxa://pet-poses/jump/r_apex@2x.webp","width":468,"height":468,"bytes":125288,"sha256":"ecdf3a14f0aab69a68f2f1e1873ec01213baa2e45eaa3e5a6eb0f964eced594e","format":"webp-lossless","contentId":"c0183b41ca11900c"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":173,"top":65,"right":1195,"bottom":1283},"airborneGapNative":170,"supportFootX":null},"r_descend":{"id":"r_descend","facing":1,"files":{"1x":{"file":"poses/jump/r_descend@1x.webp","url":"lxa://pet-poses/jump/r_descend@1x.webp","width":234,"height":234,"bytes":45818,"sha256":"a3718808dcedc60c2018aa5571701699022bef552aaa3ff15ff03aa16ef8fcf3","format":"webp-lossless","contentId":"aa692a8308f05725"},"2x":{"file":"poses/jump/r_descend@2x.webp","url":"lxa://pet-poses/jump/r_descend@2x.webp","width":468,"height":468,"bytes":143444,"sha256":"d0bdacf6bd1f37e840f39f44246e0d1504554a0af8776c3a0e20032c3a30901c","format":"webp-lossless","contentId":"aa692a8308f05725"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":156,"top":26,"right":1312,"bottom":1389},"airborneGapNative":64,"supportFootX":null},"r_land":{"id":"r_land","facing":1,"files":{"1x":{"file":"poses/jump/r_land@1x.webp","url":"lxa://pet-poses/jump/r_land@1x.webp","width":234,"height":234,"bytes":45172,"sha256":"26038184d66256690ba2980976b0a9b13d6d4af186dba23271b0abff34b6ac01","format":"webp-lossless","contentId":"f66d1c192f374031"},"2x":{"file":"poses/jump/r_land@2x.webp","url":"lxa://pet-poses/jump/r_land@2x.webp","width":468,"height":468,"bytes":142518,"sha256":"b711f00f6a0413e7d73f0fb6fbfbe60024699e96d44232ebc66abf8777fda871","format":"webp-lossless","contentId":"f66d1c192f374031"}},"anchorNative":{"x":836,"y":1454},"inkNative":{"left":156,"top":128,"right":1265,"bottom":1453},"airborneGapNative":0,"supportFootX":652}},"provenance":{"adapter":"frames-nested-v3","manifestSha256":"e2d41b91f30b997ab3076eb766f0b17ee45617bc2049eb1c17fd527054685306","consumedKeys":["canvas","nativeSourceCanvas","masterScale","bodyAnchor.x","bodyAnchor.y","bodyAnchor.byFacing","frames[].id","frames[].facing","frames[].file","frames[].master.bbox","frames[].native.bbox","frames[].contactPoints.airborneGap","frames[].contactPoints.support.centerX"],"aliasesResolved":[]}}}'), wn = ["sit", "walk", "run", "jump", "lie", "sleep"], xn = [], vn = ["no-face-overlay", "no-blink"], $n = { frames: 43, bytes1x: 1613530, bytes2x: 5087318, distinctFiles: 78 }, _n = {
  version: un,
  generatedBy: fn,
  sourceRoot: hn,
  scale: bn,
  align: gn,
  densities: yn,
  batches: mn,
  accepted: wn,
  deferred: xn,
  degradations: vn,
  totals: $n
};
function Pt(s, e) {
  if (ri(s, "masterToNative.value"), !Number.isFinite(e) || e <= 0)
    throw new TypeError(`masterToNative.factor 必须是正有限数值，实际为 ${String(e)}`);
  return s / e;
}
function si(s) {
  if (ri(s.masterToCss, "masterScaleOf.scale.masterToCss"), s.masterToCss === 0)
    throw new TypeError("masterScaleOf：scale.masterToCss 为 0，无法反推倍率");
  return s.nativeToCss / s.masterToCss;
}
function ii(s) {
  return Pt(s.canvasWidth, si(s));
}
function ri(s, e) {
  if (!Number.isFinite(s))
    throw new TypeError(`[pet-poses] ${e} 必须是有限数值，实际为 ${String(s)}`);
}
const ht = ["stand", "sit", "lie", "sleep", "walk", "run", "jump"], En = { batch: ["posture", "assetId", "status", "masterScale", "canvas", "nativeCanvas", "bodyAnchor", "envelopeCss", "clips", "frames", "provenance"], "batch.canvas": ["width", "height"], "batch.nativeCanvas": ["width", "height"], "batch.bodyAnchor": ["byFacing", "byFacingSource", "spreadNative", "maxDeviationNative"], "batch.bodyAnchor.byFacing.*": ["x", "y"], "batch.envelopeCss": ["left", "right", "top", "bottom"], "batch.provenance": ["adapter", "manifestSha256", "consumedKeys", "aliasesResolved"], clip: ["id", "facing", "frames", "loop", "frameMs", "onEnd"], frame: ["id", "facing", "files", "anchorNative", "inkNative", "airborneGapNative", "supportFootX"], "frame.files": ["1x", "2x"], "frame.files.*": ["file", "url", "width", "height", "bytes", "sha256", "format", "contentId"], "frame.anchorNative": ["x", "y"], "frame.inkNative": ["left", "top", "right", "bottom"] }, Sn = {
  layers: En
}, Mn = Object.freeze(
  Object.fromEntries(
    Object.entries(Sn.layers).map(([s, e]) => [
      s,
      Object.freeze([...e])
    ])
  )
), In = Object.freeze({
  batch: Object.freeze({
    canvas: "batch.canvas",
    nativeCanvas: "batch.nativeCanvas",
    bodyAnchor: "batch.bodyAnchor",
    envelopeCss: "batch.envelopeCss",
    provenance: "batch.provenance"
  }),
  "batch.bodyAnchor": Object.freeze({ byFacing: "batch.bodyAnchor.byFacing" }),
  frame: Object.freeze({
    files: "frame.files",
    anchorNative: "frame.anchorNative",
    inkNative: "frame.inkNative"
  }),
  "frame.files": Object.freeze({ "1x": "frame.files.*", "2x": "frame.files.*" })
}), Nn = Object.freeze({
  "batch.bodyAnchor.byFacing": "batch.bodyAnchor.byFacing.*"
});
function An(s) {
  return Mn[s] ?? [];
}
function Tn(s) {
  return `${s.path} 出现未声明的键「${s.key}」（${s.layer} 层只允许：${s.allowed.join(" / ")}）`;
}
function Se(s, e, t, i) {
  if (Array.isArray(s)) {
    s.forEach((o, l) => Se(o, e, `${t}[${l}]`, i));
    return;
  }
  if (s === null || typeof s != "object") return;
  const r = s, n = Nn[e];
  if (n !== void 0) {
    for (const [o, l] of Object.entries(r)) Se(l, n, `${t}.${o}`, i);
    return;
  }
  const a = An(e);
  for (const o of Object.keys(r))
    a.includes(o) || i.push({ path: `${t}.${o}`, key: o, layer: e, allowed: a });
  for (const [o, l] of Object.entries(In[e] ?? {}))
    r[o] !== void 0 && Se(r[o], l, `${t}.${o}`, i);
}
function kn(s) {
  const e = [];
  if (s === null || typeof s != "object" || Array.isArray(s)) return e;
  const t = s.batches;
  if (t === null || typeof t != "object" || Array.isArray(t)) return e;
  for (const [i, r] of Object.entries(t)) {
    const n = `batches.${i}`;
    if (Se(r, "batch", n, e), r === null || typeof r != "object") continue;
    const a = r, o = a.clips;
    Array.isArray(o) && Se(o, "clip", `${n}.clips`, e);
    const l = a.frames;
    if (l !== null && typeof l == "object" && !Array.isArray(l))
      for (const [c, p] of Object.entries(l))
        Se(p, "frame", `${n}.frames.${c}`, e);
  }
  return e;
}
function On(s) {
  const e = kn(s);
  if (e.length === 0) return;
  const t = e.slice(0, 20).map((i) => `   - ${Tn(i)}`);
  throw e.length > t.length && t.push(`   … 另有 ${e.length - t.length} 个未声明的键`), new TypeError(
    `[pet-poses] pet-poses.json 里有 ${e.length} 个 schema 未声明的键（静默忽略过一次，代价是两轮返工）：
` + t.join(`
`)
  );
}
const bt = 1, gt = 1e-9, Pn = 1e-12, ns = ["1x", "2x"], Fn = ["awaiting-static-review", "approved", "frozen"], Rn = ["legacy-v1", "files-sequences-v2", "frames-nested-v3"], Cn = ["no-face-overlay", "no-blink"], je = 2, as = 2;
function os(s, e) {
  return s == null ? null : S(s, e);
}
function S(s, e) {
  const t = Number(s);
  if (!Number.isFinite(t))
    throw new TypeError(`[pet-poses] ${e} 必须是有限数值，实际为 ${String(s)}`);
  return t;
}
function ni(s, e) {
  if (s == null)
    throw new TypeError(`[pet-poses] ${e} 缺失：朝向必须显式声明为 -1 或 1（不许默认成 -1）`);
  if (typeof s != "number" || s !== -1 && s !== 1)
    throw new TypeError(`[pet-poses] ${e} 只能是数值 -1 或 1，实际为 ${JSON.stringify(s)}`);
  return s;
}
function P(s, e) {
  if (typeof s != "string" || s.length === 0)
    throw new TypeError(`[pet-poses] ${e} 必须是非空字符串，实际为 ${String(s)}`);
  return s;
}
function k(s, e) {
  if (typeof s != "object" || s === null || Array.isArray(s))
    throw new TypeError(`[pet-poses] ${e} 必须是对象，实际为 ${String(s)}`);
  return s;
}
function Le(s, e) {
  if (!Array.isArray(s) || s.some((t) => typeof t != "string"))
    throw new TypeError(`[pet-poses] ${e} 必须是字符串数组，实际为 ${JSON.stringify(s)}`);
  return [...s];
}
function Ln(s, e) {
  if (!Array.isArray(s) || s.some((t) => !Number.isFinite(Number(t))))
    throw new TypeError(`[pet-poses] ${e} 必须是数值数组，实际为 ${JSON.stringify(s)}`);
  return s.map((t) => Number(t));
}
function qn(s, e = T) {
  if (!(e.canvasWidth > 0) || !(e.artWidth > 0))
    throw new RangeError("[pet-poses] 几何真源的 artWidth / canvasWidth 必须为正，否则比例等式无意义");
  const t = e.artWidth / e.canvasWidth;
  if (Math.abs(s.masterToCss - t) > gt)
    throw new RangeError(
      `[pet-poses] 比例不自洽：masterToCss=${s.masterToCss} 而 artWidth/canvasWidth=${t}（artWidth=${e.artWidth}, canvasWidth=${e.canvasWidth}）`
    );
  if (Math.abs(s.artWidth - e.artWidth) > gt)
    throw new RangeError(`[pet-poses] scale.artWidth=${s.artWidth} 与几何真源 ${e.artWidth} 不一致`);
  if (Math.abs(s.canvasWidth - e.canvasWidth) > gt)
    throw new RangeError(`[pet-poses] scale.canvasWidth=${s.canvasWidth} 与几何真源 ${e.canvasWidth} 不一致`);
  const i = s.masterToCss + s.masterToCss;
  if (Math.abs(s.nativeToCss - i) > Pn)
    throw new RangeError(
      `[pet-poses] nativeToCss=${s.nativeToCss} 不等于 masterToCss 的两倍（${i}）`
    );
}
const Dn = /^[0-9a-f]{16}$/;
function jn(s, e) {
  if (s === void 0) return;
  const t = P(s, e);
  if (!Dn.test(t))
    throw new TypeError(
      `[pet-poses] ${e} 必须是 16 位小写十六进制（母版 PNG sha256 前 16 位），实际为 ${t}`
    );
  return t;
}
function ls(s, e) {
  const t = k(s, e), i = P(t.format, `${e}.format`);
  if (i !== "webp" && i !== "webp-lossless")
    throw new TypeError(`[pet-poses] ${e}.format 只能是 webp / webp-lossless，实际为 ${i}`);
  const r = P(t.sha256, `${e}.sha256`).toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(r))
    throw new TypeError(`[pet-poses] ${e}.sha256 必须是 64 位小写十六进制，实际为 ${r}`);
  const n = jn(t.contentId, `${e}.contentId`);
  return {
    file: P(t.file, `${e}.file`),
    url: ae(P(t.url, `${e}.url`)),
    width: S(t.width, `${e}.width`),
    height: S(t.height, `${e}.height`),
    bytes: S(t.bytes, `${e}.bytes`),
    sha256: r,
    format: i,
    ...n === void 0 ? {} : { contentId: n }
  };
}
function Ft(s, e) {
  const t = k(s, e);
  return {
    x: S(t.x, `${e}.x`),
    y: S(t.y, `${e}.y`)
  };
}
function Vn(s, e) {
  const t = k(s, e), i = k(t.byFacing, `${e}.byFacing`), r = i[-1], n = i[1];
  if (r === void 0 || n === void 0)
    throw new TypeError(`[pet-poses] ${e}.byFacing 必须同时声明 '-1' 与 '1'（缺朝向 = 该朝向不可播）`);
  const a = P(t.byFacingSource, `${e}.byFacingSource`);
  if (a !== "measured-per-facing" && a !== "batch-single" && a !== "mirror-derived")
    throw new TypeError(`[pet-poses] ${e}.byFacingSource 非法：${a}`);
  const o = os(t.spreadNative, `${e}.spreadNative`), l = os(t.maxDeviationNative, `${e}.maxDeviationNative`);
  for (const [c, p] of [
    ["spreadNative", o],
    ["maxDeviationNative", l]
  ])
    if (p !== null) {
      if (p < 0) throw new TypeError(`[pet-poses] ${e}.${c} 不能为负：${p}`);
      if (p > as)
        throw new TypeError(
          `[pet-poses] ${e}.${c}=${p} 超过 G-08 上限 ${as} native`
        );
    }
  return {
    byFacing: {
      "-1": Ft(r, `${e}.byFacing['-1']`),
      1: Ft(n, `${e}.byFacing['1']`)
    },
    byFacingSource: a,
    spreadNative: o,
    maxDeviationNative: l
  };
}
function Bn(s, e) {
  const t = k(s, e);
  return {
    left: S(t.left, `${e}.left`),
    right: S(t.right, `${e}.right`),
    top: S(t.top, `${e}.top`),
    bottom: S(t.bottom, `${e}.bottom`)
  };
}
function Hn(s, e, t) {
  const i = k(s, e), r = ni(i.facing, `${e}.facing`), n = Le(i.frames, `${e}.frames`), a = Ln(i.frameMs, `${e}.frameMs`);
  if (n.length === 0)
    throw new TypeError(`[pet-poses] ${e}.frames 不能为空（空片段不是"可播放内容"）`);
  if (a.length !== n.length)
    throw new RangeError(`[pet-poses] ${e}.frameMs 长度 ${a.length} 与帧数 ${n.length} 不等长`);
  for (const u of n) {
    const f = t.frames[u];
    if (f === void 0)
      throw new TypeError(`[pet-poses] ${e}.frames 引用了不存在的帧 ${u}`);
    if (f.facing !== r)
      throw new TypeError(
        `[pet-poses] ${e}.facing=${r} 但帧 ${u} 的 facing=${f.facing}（同一片段不许混朝向）`
      );
  }
  const o = i.loop === !0, l = i.onEnd;
  if (l !== void 0 && l !== "hold-last" && l !== "return-stand")
    throw new TypeError(`[pet-poses] ${e}.onEnd 只能是 hold-last / return-stand，实际为 ${String(l)}`);
  const c = P(i.id, `${e}.id`);
  if (t.clips?.some((u) => u.id === c && u.facing === r) === !0)
    throw new TypeError(`[pet-poses] ${e} 与前面的片段重复：id=${c} facing=${r} 已存在`);
  return {
    id: c,
    facing: r,
    frames: n,
    loop: o,
    frameMs: a,
    ...l === void 0 ? {} : { onEnd: l }
  };
}
function Un(s, e) {
  const t = k(s, e), i = ni(t.facing, `${e}.facing`), r = k(t.files, `${e}.files`), n = r["1x"], a = r["2x"];
  if (n === void 0 || a === void 0)
    throw new TypeError(`[pet-poses] ${e}.files 必须同时有 '1x' 与 '2x' 两档`);
  const o = k(t.inkNative, `${e}.inkNative`), l = {
    left: S(o.left, `${e}.inkNative.left`),
    top: S(o.top, `${e}.inkNative.top`),
    right: S(o.right, `${e}.inkNative.right`),
    bottom: S(o.bottom, `${e}.inkNative.bottom`)
  };
  if (!(l.right > l.left) || !(l.bottom > l.top))
    throw new RangeError(`[pet-poses] ${e}.inkNative 右/下必须大于左/上（right>left 且 bottom>top）`);
  const c = t.airborneGapNative, p = t.supportFootX;
  return {
    id: P(t.id, `${e}.id`),
    facing: i,
    files: {
      "1x": ls(n, `${e}.files['1x']`),
      "2x": ls(a, `${e}.files['2x']`)
    },
    anchorNative: Ft(t.anchorNative, `${e}.anchorNative`),
    inkNative: l,
    airborneGapNative: c == null ? null : S(c, `${e}.airborneGapNative`),
    supportFootX: p == null ? null : S(p, `${e}.supportFootX`)
  };
}
function zn(s, e) {
  const t = k(s, e), i = P(t.adapter, `${e}.adapter`);
  if (!Rn.includes(i))
    throw new TypeError(`[pet-poses] ${e}.adapter 非法：${i}`);
  const r = P(t.manifestSha256, `${e}.manifestSha256`).toLowerCase();
  if (!/^[0-9a-f]{64}$/.test(r))
    throw new TypeError(`[pet-poses] ${e}.manifestSha256 必须是 64 位小写十六进制`);
  return {
    adapter: i,
    manifestSha256: r,
    consumedKeys: Le(t.consumedKeys, `${e}.consumedKeys`),
    aliasesResolved: Le(t.aliasesResolved, `${e}.aliasesResolved`)
  };
}
function Xn(s, e, t) {
  const i = k(s, t), r = P(i.posture, `${t}.posture`);
  if (r !== e)
    throw new TypeError(`[pet-poses] ${t}.posture=${r} 与清单键 ${e} 不一致`);
  const n = P(i.status, `${t}.status`);
  if (!Fn.includes(n))
    throw new TypeError(`[pet-poses] ${t}.status 非法：${n}`);
  const a = k(i.canvas, `${t}.canvas`), o = k(i.nativeCanvas, `${t}.nativeCanvas`), l = {
    width: S(a.width, `${t}.canvas.width`),
    height: S(a.height, `${t}.canvas.height`)
  }, c = {
    width: S(o.width, `${t}.nativeCanvas.width`),
    height: S(o.height, `${t}.nativeCanvas.height`)
  }, p = Vn(i.bodyAnchor, `${t}.bodyAnchor`), u = S(i.masterScale, `${t}.masterScale`);
  if (!(u > 0))
    throw new RangeError(`[pet-poses] ${t}.masterScale 必须为正，实际为 ${u}`);
  if (Math.abs(Pt(l.width, u) - c.width) > je)
    throw new RangeError(
      `[pet-poses] ${t}.canvas.width=${l.width} 不是 nativeCanvas.width=${c.width} 的 ${u} 倍（域混用：母版字段里塞了 native 值，或反之）`
    );
  if (Math.abs(Pt(l.height, u) - c.height) > je)
    throw new RangeError(
      `[pet-poses] ${t}.canvas.height=${l.height} 不是 nativeCanvas.height=${c.height} 的 ${u} 倍（域混用）`
    );
  for (const m of ["-1", "1"]) {
    const x = p.byFacing[m];
    if (!(x.x > 0) || x.x >= c.width)
      throw new RangeError(
        `[pet-poses] ${t}.bodyAnchor.byFacing['${m}'].x=${x.x} 越出 native 画布宽 ${c.width}（域混用：母版值不能当 native 用）`
      );
    if (!(x.y > 0) || x.y > c.height)
      throw new RangeError(
        `[pet-poses] ${t}.bodyAnchor.byFacing['${m}'].y=${x.y} 越出 native 画布高 ${c.height}（域混用：母版值不能当 native 用）`
      );
  }
  const f = k(i.frames, `${t}.frames`), g = {};
  for (const [m, x] of Object.entries(f))
    g[m] = Un(x, `${t}.frames.${m}`);
  if (Object.keys(g).length === 0)
    throw new TypeError(`[pet-poses] ${t}.frames 为空：没有帧的批次不是可播资产`);
  const y = i.clips;
  if (!Array.isArray(y) || y.length === 0)
    throw new TypeError(`[pet-poses] ${t}.clips 必须是非空数组`);
  const w = [];
  y.forEach((m, x) => {
    w.push(Hn(m, `${t}.clips[${x}]`, { frames: g, clips: w }));
  });
  for (const [m, x] of Object.entries(g)) {
    const h = p.byFacing[x.facing === 1 ? "1" : "-1"];
    if (h.x < x.inkNative.left - je || h.x > x.inkNative.right + je)
      throw new RangeError(
        `[pet-poses] ${t}.frames.${m} 的朝向锚点 x=${h.x} 落在该帧墨迹 [${x.inkNative.left}, ${x.inkNative.right}] 之外（域混用：母版值不能当 native 用）`
      );
  }
  return {
    posture: e,
    assetId: P(i.assetId, `${t}.assetId`),
    status: n,
    masterScale: u,
    canvas: l,
    nativeCanvas: c,
    bodyAnchor: p,
    envelopeCss: Bn(i.envelopeCss, `${t}.envelopeCss`),
    clips: w,
    frames: g,
    provenance: zn(i.provenance, `${t}.provenance`)
  };
}
function Yn(s, e = T) {
  const t = k(s, "pet-poses");
  On(s);
  const i = S(t.version, "pet-poses.version");
  if (i !== bt)
    throw new RangeError(`[pet-poses] version=${i} 不是本引擎支持的 ${bt}`);
  const r = k(t.scale, "pet-poses.scale"), n = {
    masterToCss: S(r.masterToCss, "pet-poses.scale.masterToCss"),
    nativeToCss: S(r.nativeToCss, "pet-poses.scale.nativeToCss"),
    artWidth: S(r.artWidth, "pet-poses.scale.artWidth"),
    canvasWidth: S(r.canvasWidth, "pet-poses.scale.canvasWidth")
  };
  qn(n, e);
  const a = k(t.align, "pet-poses.align"), o = P(a.xSource, "pet-poses.align.xSource");
  if (o !== "measured-blue-skirt-centroid" && o !== "fallback-canvas-center")
    throw new TypeError(`[pet-poses] align.xSource 非法：${o}`);
  const l = {
    xNative: S(a.xNative, "pet-poses.align.xNative"),
    yNative: S(a.yNative, "pet-poses.align.yNative"),
    xSource: o
  }, c = ii(n);
  if (!(l.xNative > 0) || l.xNative >= c)
    throw new RangeError(
      `[pet-poses] align.xNative=${l.xNative} 必须落在站姿原生画布 (0, ${c}) 内`
    );
  const p = Le(t.densities, "pet-poses.densities");
  if (p.length === 0 || p.some((b) => !ns.includes(b)))
    throw new TypeError(`[pet-poses] densities 只能是 ${ns.join(" / ")} 的子集，实际为 ${p.join(",")}`);
  const u = k(t.batches, "pet-poses.batches"), f = {};
  for (const [b, v] of Object.entries(u)) {
    if (!ht.includes(b))
      throw new TypeError(`[pet-poses] batches 里出现未知姿态键 ${b}`);
    f[b] = Xn(v, b, `pet-poses.batches.${b}`);
  }
  const g = Le(t.accepted, "pet-poses.accepted");
  for (const b of g) {
    if (!ht.includes(b))
      throw new TypeError(`[pet-poses] accepted 里出现未知姿态 ${b}`);
    if (f[b] === void 0)
      throw new TypeError(`[pet-poses] accepted 声明了 ${b} 但 batches 里没有该批（"登记了却没资产"必须硬失败）`);
  }
  const w = (Array.isArray(t.deferred) ? t.deferred : []).map((b, v) => {
    const M = k(b, `pet-poses.deferred[${v}]`), I = P(M.posture, `pet-poses.deferred[${v}].posture`);
    if (I === "stand" || !ht.includes(I))
      throw new TypeError(`[pet-poses] deferred[${v}].posture 非法：${I}`);
    return {
      posture: I,
      reason: P(M.reason, `pet-poses.deferred[${v}].reason`)
    };
  }), x = (Array.isArray(t.degradations) ? t.degradations : []).map((b, v) => {
    const M = P(b, `pet-poses.degradations[${v}]`);
    if (!Cn.includes(M))
      throw new TypeError(`[pet-poses] degradations[${v}] 非法：${M}`);
    return M;
  }), h = k(t.totals, "pet-poses.totals"), d = {
    frames: S(h.frames, "pet-poses.totals.frames"),
    bytes1x: S(h.bytes1x, "pet-poses.totals.bytes1x"),
    bytes2x: S(h.bytes2x, "pet-poses.totals.bytes2x")
  };
  return {
    version: bt,
    generatedBy: P(t.generatedBy, "pet-poses.generatedBy"),
    sourceRoot: P(t.sourceRoot, "pet-poses.sourceRoot"),
    scale: n,
    align: l,
    densities: p,
    batches: f,
    accepted: g,
    deferred: w,
    degradations: x,
    totals: d
  };
}
function Gn() {
  return Yn(_n);
}
const ue = Gn();
function _e(s, e) {
  return s.batches[e] ?? null;
}
function cs(s, e, t) {
  if (t !== -1 && t !== 1)
    throw new TypeError(`[pet-poses] clipOf 的 facing 只能是 -1 或 1，实际为 ${JSON.stringify(t)}`);
  return s.clips.find((i) => i.id === e && i.facing === t) ?? null;
}
function ps(s, e) {
  return s.frames[e] ?? null;
}
const Wn = ["measured-per-facing", "batch-single"];
function ai(s, e, t) {
  if (t !== void 0 && t !== -1 && t !== 1)
    throw new TypeError(`[pet-poses] isPlayable 的 facing 只能是 -1 或 1，实际为 ${JSON.stringify(t)}`);
  if (e === "stand") return !0;
  if (!s.accepted.includes(e)) return !1;
  const i = _e(s, e);
  if (!i) return !1;
  const r = i.bodyAnchor.byFacingSource;
  return typeof r != "string" || !Wn.includes(r) ? !1 : i.clips.some((n) => t !== void 0 && n.facing !== t || n.frames.length === 0 ? !1 : n.frames.every((a) => {
    const o = i.frames[a];
    return o ? i.bodyAnchor.byFacing[o.facing === 1 ? "1" : "-1"] !== void 0 && o.files["1x"] !== void 0 && o.files["2x"] !== void 0 : !1;
  }));
}
function oi(s) {
  const e = /* @__PURE__ */ new Set();
  for (const t of s.clips) e.add(t.facing);
  return [...e].sort((t, i) => t - i);
}
function li(s) {
  return oi(s).length > 1;
}
function Kn(s) {
  const e = oi(s);
  return e.length === 1 ? e[0] ?? null : null;
}
function Jn(s, e) {
  if (e === "stand") return !1;
  const t = _e(s, e);
  return t === null ? !1 : li(t);
}
function Qn(s) {
  return (Number.isFinite(s) ? s : 1) >= 1.5 ? "2x" : "1x";
}
ii(ue.scale);
si(ue.scale);
const Zn = [
  "idle",
  "tap",
  "happy",
  "angry",
  "sleeping",
  "wake",
  "drag"
];
function ea(s) {
  return typeof s == "string" && Zn.includes(s);
}
const ta = Object.freeze({ gait: "walk" });
function yt(s) {
  const e = s, t = e?.gait;
  if (t !== "walk" && t !== "run" && t !== "none") return ta;
  const i = typeof e?.reason == "string" && e.reason.length > 0 ? e.reason : void 0;
  return i === void 0 ? { gait: t } : { gait: t, reason: i };
}
function sa(s) {
  return s === "stand" || s === "walk" || s === "run" ? null : "off";
}
function ia(s, e, t) {
  const i = sa(s);
  return i === null || t === "off" ? t : (e.requestMode(i, "idle-chain"), i);
}
function ra(s, e, t) {
  if (e !== -1 && e !== 1)
    throw new TypeError(`[pet] 运动朝向只能是 -1 或 1，实际为 ${JSON.stringify(e)}`);
  return s !== "walk" && s !== "run" ? !1 : (t(e), !0);
}
const ds = { profile: "body", holdMs: 0 }, Ve = 480, us = 1200, we = 700, fs = 2e3, hs = 3, Be = 9e4, bs = Object.freeze(["idle", "walk", "run"]), Rt = Object.freeze([
  "sleepy",
  "sleeping",
  "lie",
  "drag"
]);
function zt(s) {
  return s === null ? !1 : !Rt.includes(s);
}
function ci(s, e, t) {
  const i = s === !0 ? "follow" : e === !0 ? "roam" : "off";
  return i === "off" ? { mode: "off", resumeFromRest: !1 } : zt(t) ? { mode: i, resumeFromRest: t === "sit" || t === "lie" } : { mode: "off", resumeFromRest: !1 };
}
function Ct(s) {
  return typeof s == "string" && s.length > 0 ? s : "idle";
}
const gs = 2e4, mt = 6e4, ys = 600, ms = 1500, na = 900, wt = 600, ws = 1200, xt = 900, aa = 600, He = 250, oa = 60, xs = 100;
function H(s, e, t, i = {}) {
  return {
    kind: "motion",
    id: s,
    layer: "base",
    priority: e,
    durationMs: i.durationMs,
    loop: i.loop,
    fadeMs: 0,
    reason: t
  };
}
function B(s, e, t, i, r = "transient") {
  return {
    kind: "expression",
    id: s,
    layer: r,
    priority: e,
    durationMs: i,
    fadeMs: 0,
    reason: t
  };
}
function la(s) {
  return { ...s, force: !0 };
}
function q(s) {
  return s.map(la);
}
function vs(s, e, t) {
  return H(s, e, t, { loop: !0 });
}
class ca {
  /**
   * 构造状态机。
   *
   * @param deps 时间与随机源
   * @param options 可选项
   */
  constructor(e, t = {}) {
    if (this.stateValue = "idle", this.stateUntil = null, this.bridgeUntil = null, this.tapStreak = 0, this.lastTapAt = null, this.dragging = !1, this.motionReportState = null, this.dragStartedAt = null, this.followPref = !1, this.roamPref = !1, this.idleChainHeld = !1, this.petStreak = 0, this.lastPetAt = null, this.sustained = null, !e || typeof e.now != "function" || typeof e.rng != "function")
      throw new TypeError("PetBehaviorStateMachine 需要注入 now() 与 rng()");
    this.now = e.now, this.rng = e.rng, this.log = t.log ?? (() => {
    }), this.lastInteractionAt = this.now();
  }
  /** 当前状态。 */
  get state() {
    return this.stateValue;
  }
  /**
   * **运动意图的进出双向同步**（M3 §5：休息态必须停、离开休息态要恢复）。
   *
   * <p>判据只有一条：**看行为态本身**，不看姿态是否变化。两个方向都要闭环：</p>
   * <ol>
   *   <li><b>进入/停留在休息态</b>（`sleepy` / `sleeping` / `lie` / `drag`）⇒ 无条件下发
   *       `{mode:'off', reason:'idle-chain', behavior:<新状态>}`。真机回归现场是
   *       "猫在用户打开漫游之前就是 `lie`，随后进入 `sleeping`，`mode` 仍是 `roam`，
   *       一路从 (1229,313) 滑到 (307,347)"——根因就是把触发点挂在姿态变化事件上。
   *       所以在休息态内部互转（`sleepy → sleeping`）也必须重发一次：`sleepy` 不被主进程
   *       拦截，`sleeping` 才拦，不重发就等于没拦住。</li>
   *   <li><b>离开休息态</b>（回到 `idle` / `walk` / `run` / `wake` …）⇒ 按当前偏好重走一次
   *       {@link decidePrefsMotion} 并下发。真机现场是"点醒之后 `mode` 永远 `off`，
   *       用户必须再点一次菜单才恢复"。</li>
   * </ol>
   *
   * <p><b>两个方向都绝不写 `lastInteractionAt`</b>：自主移动与睡眠都是"没有用户参与"的
   * 状态推进，一旦在这里刷新空闲计时，空闲链就断了（猫永远不会坐下/睡着，或者醒来后
   * 永不重新计时）。这也是本方法没有 `this.now()` 的原因——**它不读时钟**，从结构上保证
   * 不可能污染计时。</p>
   *
   * @param follow 跟随开关（来自主进程偏好广播，渲染层只读）
   * @param roam 漫游开关（同上）
   * @param port 带行为态的意图端口（渲染层的运动桥）
   * @returns 本次真的下发了什么（没下发时为 `null`，供日志/断言）
   */
  syncRestMotion(e, t, i) {
    const r = this.stateValue, n = this.motionReportState;
    if (n === r) return null;
    this.motionReportState = r;
    const a = Rt.includes(r), o = n !== null && Rt.includes(n);
    if (a) {
      const f = Ct(r);
      return i.requestMode("off", "idle-chain", f), this.log(`[pet] 行为：进入休息态 ${r}，下发 off（离开者：${n ?? "未知"}）`), { from: n ?? r, to: r, mode: "off", behavior: f };
    }
    if (!o || !zt(r)) return null;
    const l = ci(e, t, r), c = l.resumeFromRest ? "off" : l.mode, p = Ct(r);
    return i.requestMode(c, "prefs", p), this.log(`[pet] 行为：离开休息态 ${n} → ${r}，重评估运动意图 ${c}`), { from: n, to: r, mode: c, behavior: p };
  }
  /** 是否处于睡眠（供眨眼调度抑制）。 */
  get isSleeping() {
    return this.stateValue === "sleeping";
  }
  /** 是否在拖拽。 */
  get isDragging() {
    return this.dragging;
  }
  /**
   * 同步偏好（跟随 / 漫游），**唯一用途是判定"活跃模式"**。
   *
   * <p>"跟随或漫游任一开启"= 用户明确要求它动起来，此时空闲链**不许**把它推进到休息态：
   * 否则就会出现真机实测的第三个形态——**坐着平移**（`state=sit` 却被漫游推着走
   * 96/238 DIP/s）。这是设计层面的两条规则打架（自主移动不刷新空闲计时 ⇒ 20s 必坐；
   * 而漫游优先级又高于"空闲坐"），裁决是把休息态**压到自主移动之下**：活跃模式下保持
   * 站立/可动状态。</p>
   *
   * <p><b>这不是重置计时</b>：`lastInteractionAt` 一个字都不动，只是"不因到点而进休息态"。
   * 两个开关都关掉之后，用**既有**的 `now - lastInteractionAt` 判断，该坐就立刻坐
   * （不需要重新等 20s，也不会立刻跳过三档——见 {@link idleChainHeld}）。</p>
   *
   * <p>渲染层只做透传（`pet:command{type:'prefs'}`），判定与推进全在 {@link tick} 内部，
   * 这样"活跃模式"是一条**结构保证**，而不是散落在渲染层的约定。</p>
   *
   * @param follow 跟随开关
   * @param roam 漫游开关
   */
  setMotionPrefs(e, t) {
    this.followPref = e === !0, this.roamPref = t === !0;
  }
  /**
   * 是否处于**活跃模式**（跟随或漫游开着）。
   *
   * <p>活跃模式下 {@link tick} 不推进空闲链（不坐、不困倦、不睡），但用户主动交互
   * （点击 / 抚摸 / 拖拽）**照常打断**，`drag` 也仍然是休息态。</p>
   */
  get isActiveMode() {
    return this.followPref || this.roamPref;
  }
  /**
   * 是否在自主移动（`walk` / `run`）。
   *
   * <p>渲染层的运动看门狗用它判断"姿态还写着在走，但主进程已经不再报位移了"（§7 的
   * 自愈要求）。**它不读时间、不做判定**——只是把状态机自己的事实透出来。</p>
   */
  get isMoving() {
    return this.stateValue === "walk" || this.stateValue === "run";
  }
  /**
   * 让"坐着/趴着"让开，为**用户刚打开的**跟随/漫游做准备。
   *
   * <p><b>为什么必须有它：</b>坐是一个没有 TTL 的驻留态，只有"交互"能把它叫起来
   * （见 {@link enterSit} 的注释）。而"用户在菜单里打开自由漫游"这条路径**不经过**任何
   * 宠物身上的手势，所以状态机会一直坐在那儿；此时若照样下发 `roam`，主进程开始推位移，
   * `startMove` 却因为 `sit` 不在 {@link IDLE_CHAIN_STATES} 里而拒收——用户看到的是
   * **一只坐着平移的猫**（穿模），而不是"它站起来走了"。</p>
   *
   * <p><b>为什么它会写 `lastInteractionAt`（本文件里除用户事件外唯一的写点）：</b>
   * 用户点菜单是**真实的用户交互**（不是自主移动）。不写的话，下一拍 `tick()` 会发现
   * `now - lastInteractionAt ≥ SIT_AFTER_IDLE_MS` 立刻又把它按回 `sit`，站起来这件事
   * 只会闪一帧。这条与 P-M13 不冲突：P-M13 守的是 `move-*` 三条运动事件，
   * 而运动事件本身仍然一个字都不写（见 `startMove` / `finishMove`）。</p>
   *
   * <p><b>不许叫醒睡着的猫</b>：`sleeping` / `sleepy` 直接返回 `false`，由调用方降级成
   * `off`。理由：睡眠是被动状态，"打开漫游"不是"摸它"。</p>
   *
   * @returns 是否真的站了起来（`false` = 本来就不在休息态，或正在睡/被拖）
   */
  resumeFromRest() {
    if (this.dragging || this.stateValue === "drag" || this.stateValue !== "sit" && this.stateValue !== "lie") return !1;
    const e = this.now();
    return this.enter("idle", null), this.sustained = null, this.bridgeUntil = null, this.lastInteractionAt = e, this.log("[pet] 行为：用户开启了运动，起身回到 idle（空闲链重新计时）"), !0;
  }
  /**
   * 当前正在持续的动作（状态型；`null` = 没有）。
   *
   * <p>调试与测试用它断言"睡眠确实是一次下发的持续动作"，而不是每拍重下发。</p>
   */
  get sustainedMotion() {
    return this.sustained;
  }
  /** 距上次互动过了多久（毫秒，调试与测试用）。 */
  idleElapsedMs() {
    return this.now() - this.lastInteractionAt;
  }
  handle(e, t = ds) {
    if (e === "move-start") return this.startMove(yt(t));
    if (e === "move-gait") return this.gaitMove(yt(t));
    if (e === "move-end") return this.finishMove(yt(t));
    const i = t;
    return e === "drag-start" ? this.startDrag() : e === "drag-end" ? this.endDrag() : e === "pet-end" ? this.endPet() : this.tap(i);
  }
  /**
   * 起步（`move-start`）：进入 `walk` / `run`。
   *
   * <p><b>不产生任何 `PresentationOp`</b>：走/跑是**姿态**（`postureOf` 派生），姿态走独立
   * 通道（`PoseController.setPosture`），动作与表情在姿态态本来就被 CSS 藏起来
   * （`.pet-action` / `.pet-layers` 是 `display:none`）。返回空数组是**正确**的，
   * 与 `enterSit` 同一口径。</p>
   *
   * <p><b>三种"不接"的情形</b>：①拖拽中（位置写入权在 `drag`，运动事实是残留）；
   * ②已经睡着/困倦（趴着走 = 穿模，§5 注释 2；此时渲染层应当已下发 `mode:'off'`，
   * 迟到的运动事实必须忽略而不是把猫叫起来）；③`gait:'none'`（主进程的停止帧，走
   * {@link finishMove}，这是自愈路径，不许当起步）。</p>
   *
   * @param ctx 运动上下文
   * @returns 空数组（姿态不产生表现层指令）
   */
  startMove(e) {
    if (e.gait === "none") return this.finishMove(e);
    if (this.dragging || this.stateValue === "drag") return [];
    if (!bs.includes(this.stateValue))
      return this.log(`[pet] 行为：${this.stateValue} 不允许发起移动（${e.reason ?? "move-start"}），忽略`), [];
    const t = e.gait === "run" ? "run" : "walk";
    return this.stateValue === t ? [] : (this.enter(t, null), this.log(`[pet] 行为：${t}（gait=${e.gait}${e.reason === void 0 ? "" : ` / ${e.reason}`}）`), []);
  }
  /**
   * 步态切换（`move-gait`）：`walk ↔ run`。
   *
   * <p><b>为什么它同时兼任"起步的自愈"</b>：主进程每拍只发字段变化的包，起步那一拍若
   * 恰好丢了（IPC 抖动、渲染层刚加载），后面的 `move-gait` 会先到。此时若只做"切换"就会
   * 出现"有位移但姿态是 stand"的原地滑行。所以状态不在走/跑时按 {@link startMove} 处理。</p>
   *
   * @param ctx 运动上下文
   * @returns 空数组（姿态不产生表现层指令）
   */
  gaitMove(e) {
    return this.startMove(e);
  }
  /**
   * 停下（`move-end`）：回到 `idle`，**空闲计时不清零**。
   *
   * <p><b>为什么不立刻坐下</b>：坐下由 20s 空闲链决定（§6.1）。`move-end` 只把状态退回
   * `idle`；下一拍 `tick()` 若发现 `now - lastInteractionAt >= SIT_AFTER_IDLE_MS` 就自然
   * 进入 `sit`——"到达即停 → 站定 → 坐下"是**合法且预期**的顺序，不是 bug。</p>
   *
   * <p><b>为什么返回空数组</b>：走/跑期间没有任何表现层指令落地（见 {@link startMove}），
   * 所以回 `idle` 不需要补发。若这里凭空发一条 `idle` op，会把用户上一次点击留下的未到期
   * 动作从 base 层顶掉（观感是"走到目的地后表情抖一下"）。</p>
   *
   * @param ctx 运动上下文（只用 `reason` 记日志）
   * @returns 空数组
   */
  finishMove(e) {
    return this.stateValue !== "walk" && this.stateValue !== "run" ? [] : (this.enter("idle", null), this.log(`[pet] 行为：停止移动（${e.reason ?? "move-end"}），空闲计时不清零`), []);
  }
  /**
   * 推进时钟：处理"到点回 idle"、"抚摸结束回礼"、"困倦转真睡"与"久不动入睡"。
   *
   * <p>建议每 250ms 调一次（渲染入口用 `setInterval`）。纯函数式推进，不自己挂定时器，
   * 所以测试只要改注入的 `now()` 再调用它。</p>
   *
   * @returns 需要下发的指令（可能为空）
   */
  tick() {
    if (this.dragging || this.stateValue === "drag") return [];
    if (this.sustained !== null) return [];
    const e = this.now(), t = this.isActiveMode, i = this.idleChainHeld;
    if (this.idleChainHeld = t, this.stateValue === "pet") {
      const n = this.stateUntil;
      return n !== null && e >= n ? this.endPet() : [];
    }
    if (this.stateValue === "sit")
      return t ? [] : e - this.lastInteractionAt >= Be ? this.enterSleeping() : e - this.lastInteractionAt >= mt ? this.enterSleepy() : [];
    if (this.stateValue === "sleepy") {
      if (t) return [];
      const n = this.stateUntil;
      return n !== null && e >= n ? this.enterSleeping() : [];
    }
    if (this.stateValue === "idle" && this.bridgeUntil !== null && e >= this.bridgeUntil)
      return this.bridgeUntil = null, this.idleOps(0, "behavior:idle");
    const r = this.stateUntil;
    if (r !== null && e >= r && this.stateValue !== "idle" && this.stateValue !== "sleeping")
      return this.enterIdleWithBridge(e), this.idleOps(2, "behavior:idle:bridge", He);
    if (!t && bs.includes(this.stateValue)) {
      const n = e - this.lastInteractionAt;
      if (i)
        return n >= gs ? this.enterSit() : [];
      if (n >= Be) return this.enterSleeping();
      if (n >= mt) return this.enterSleepy();
      if (n >= gs) return this.enterSit();
    }
    return [];
  }
  /**
   * 进入**坐姿**（M2 切片 1 的用户可见入口）。
   *
   * <p>坐是"姿态"而不是"动作"：它不产生 `PresentationOp`（姿态走独立通道
   * `PostureId` → `PoseController.setPosture()`，见 §A1.5.3），只把状态切过去。
   * 因此这里返回空数组是**正确**的，不是"忘了下发指令"——动作/表情在姿态态本来就不可见
   * （`.pet-action` / `.pet-layers` 被 `display:none`）。</p>
   *
   * <p>`stateUntil = null`：坐没有自然到期时间，退出靠"任意交互"（点击/拖拽会把状态
   * 切到 `tap` / `drag`，于是 `postureOf()` 自动派生回 `stand`）。</p>
   *
   * @returns 空数组（姿态不产生表现层指令）
   */
  enterSit() {
    const e = this.now();
    return this.enter("sit", null), this.sustained = null, this.log(`[pet] 行为：静置 ${e - this.lastInteractionAt}ms，坐下`), [];
  }
  /**
   * 进入**困倦**（E08 的第一档）：`sleepy` 表情（半闭 + 困倦嘴型）+ 循环动作，
   * {@link SLEEPY_TO_SLEEP_MS} 后转真睡。
   *
   * <p>与 {@link enterSleeping} 的区别有三条，每一条都影响可用性：</p>
   * <ol>
   *   <li>**不登记 `sustained`**：困倦不是"跑到被唤醒为止"的持续态，它有自己的到期时间
   *       （{@link PetBehaviorStateMachine.tick} 的 sleepy 分支），登记了 tick 就永远沉默，
   *       90s 那条到不了；</li>
   *   <li>不在 `isSleeping` 里：困倦**仍然会眨眼**，只有真睡才抑制眨眼；</li>
   *   <li>**表情是 `sleepy`（半闭眼），不是真睡的 `blink`（双眼闭合）**：E08 的判据是
   *       「双眼闭合与半闭眼不混淆」，两档必须在下发指令这一层就不同形——
   *       同形的话守卫 P4（60s/90s 两档 ROI 必须不一致）会直接判红。</li>
   * </ol>
   *
   * @returns 需要下发的指令
   */
  enterSleepy() {
    const e = this.now(), t = Math.max(e + 1, this.lastInteractionAt + Be);
    return this.enter("sleepy", t), this.log(`[pet] 行为：${mt}ms 无交互，进入困倦（${t - e}ms 后入睡）`), q([
      // 动作走 `loop` + 不带 TTL：困倦会持续到 90s 真睡，而不是 1.6s 后自己停
      H("sleepy", 0, "behavior:sleepy", { loop: !0 }),
      // 表情走 base 槽 + 不带 TTL：它就是这个阶段的"基础表情"（到点由睡眠指令接管）
      B("sleepy", 0, "behavior:sleepy:expression", void 0, "base")
    ]);
  }
  /**
   * 进入睡眠：下发<b>一次</b>状态型持续动作，此后由 tick 的幂等分支保持沉默。
   *
   * <p><b>为什么真睡用闭眼贴片 `blink`、而不是和困倦一样用 `sleepy`（E08 / 守卫 P4）：</b>
   * 原图 E08 的判据是「<b>双眼闭合与半闭眼不混淆</b>」：60s 档是犯困（半闭眼 + 困倦嘴型），
   * 90s 档是<b>睡着</b>（双眼闭上）。两档共用同一套 `sleepy` 表达时画面逐像素相同，
   * 用户与守卫都无法区分"快睡着了"和"已经睡着了"（P4 直接判红）。</p>
   *
   * <p>所以这里把<b>表情</b>换成已有的闭眼贴片 `blink`（零新增资产），<b>动作</b>仍是
   * `sleepy` 的循环（趴睡姿态属 M2，本轮不做）。它走 `base` 槽、优先级 0、无 TTL：
   * 它就是这一阶段的"基础表情"，被唤醒时由 `wake`（优先级 2）接管。</p>
   *
   * <p><b>配对的坑（改这里之前先读）：</b>`presentation/priority.ts` 有一条
   * 「睡眠中抑制眨眼类表情」的规则。它只抑制<b>非 base 槽</b>的眨眼指令（生理眨眼 / wink），
   * 因为这里的 `blink` 是"睡着这张脸"而不是"眨眼这个动作"——两条语义共用同一张资产，
   * 一旦把 base 槽也抑制掉，这条入态指令会被自己拒掉，90s 档又退回困倦脸，P4 复现。</p>
   *
   * @returns 需要下发的指令
   */
  enterSleeping() {
    return this.enter("sleeping", null), this.sustained = "sleepy", this.log(`[pet] 行为：${Be}ms 无交互，进入睡眠（闭眼）`), q([
      // 睡眠优先级维持 0：真正的"抑制眨眼"由总线的 sleeping 判定做，不靠抢占；
      // 醒来的 wake 是优先级 2，一定能打断它（见 priority.ts 的规则表）。
      // 入态指令带 force：即使上一拍的生气记录还没过期，睡眠也必须真的落到画面上。
      vs("sleepy", 0, "behavior:sleep"),
      // 表情同样不带 TTL：睡到被叫醒为止，而不是 1.6 秒后自己变回中性脸。
      // 走 base 槽：它就是这一阶段的"基础表情"（transient 到期回落的目标）。
      // 用 `blink`（闭眼）而不是 `sleepy`（半闭+困倦嘴型）：E08 两档不得同形。
      B("blink", 0, "behavior:sleep:expression", void 0, "base")
    ]);
  }
  /**
   * 抚摸结束（`pet-end`）：回到 idle 的桥接 + 一次**回礼 wink**（E02）。
   *
   * <p><b>为什么桥接时长是 {@link WINK_MS} 而不是 {@link IDLE_BRIDGE_MS}：</b>
   * 桥接落地时会下发常驻 idle（含中性表情），如果它比 wink 早到，中性脸就会把 wink
   * 在 250ms 处截断——用户看到的是"嘴刚咧开就没了"。让桥接与 wink 同时到期，
   * wink 播满 600ms 之后再由 tick 落到常驻 idle，两边时序才对得上。</p>
   *
   * @returns 需要下发的指令
   */
  endPet() {
    const e = this.now();
    return this.petStreak = 0, this.lastPetAt = null, this.enter("idle", null), this.bridgeUntil = e + wt, this.log("[pet] 行为：抚摸结束，回礼 wink"), q([
      H("idle", 2, "behavior:pet-end:idle", { loop: !0, durationMs: wt }),
      // E02：wink 是**交互表情**（单眼闭合），不是生理眨眼——优先级 1、600ms、fade 0
      B("wink", 1, "behavior:pet-end", wt)
    ]);
  }
  /** 重置到初始 idle（页面重新就绪时用）。 */
  reset() {
    this.stateValue = "idle", this.stateUntil = null, this.bridgeUntil = null, this.tapStreak = 0, this.lastTapAt = null, this.dragging = !1, this.dragStartedAt = null, this.petStreak = 0, this.lastPetAt = null, this.sustained = null, this.lastInteractionAt = this.now();
  }
  /**
   * 拍一张当前现场的快照（**入态指令下发前**调用）。
   *
   * <p>配合 {@link restore}：上层把指令交给总线之后，只要有一条没落地，
   * 就用这张快照把行为层整体滚回去，避免"行为层说切了、画面没切"。</p>
   *
   * @returns 现场快照（不可变值）
   */
  snapshot() {
    return {
      state: this.stateValue,
      stateUntil: this.stateUntil,
      bridgeUntil: this.bridgeUntil,
      tapStreak: this.tapStreak,
      lastTapAt: this.lastTapAt,
      dragging: this.dragging,
      dragStartedAt: this.dragStartedAt,
      petStreak: this.petStreak,
      lastPetAt: this.lastPetAt,
      sustained: this.sustained,
      lastInteractionAt: this.lastInteractionAt
    };
  }
  /**
   * 回滚到一张现场快照。
   *
   * <p>非法快照（`null` / 缺字段 / 状态名不认识）一律拒绝并返回 `false`，不抛——
   * 这条路径只在"表现层拒绝入态指令"的异常时刻走，不能因为回滚本身再把渲染层带崩。</p>
   *
   * @param snapshot 由 {@link snapshot} 产出的快照
   * @param reason 回滚原因（只用于日志）
   * @returns 是否真的回滚了
   */
  restore(e, t = "") {
    if (!e || typeof e != "object")
      return this.log("[pet] 行为回滚失败：快照为空"), !1;
    const i = e.state;
    return [
      "idle",
      "tap",
      "angry",
      "sleepy",
      "sleeping",
      "wake",
      "drag",
      "pet",
      "sit",
      "lie",
      "walk",
      "run",
      "jump"
    ].includes(i) ? (this.stateValue = i, this.stateUntil = typeof e.stateUntil == "number" ? e.stateUntil : null, this.bridgeUntil = typeof e.bridgeUntil == "number" ? e.bridgeUntil : null, this.tapStreak = typeof e.tapStreak == "number" ? e.tapStreak : 0, this.lastTapAt = typeof e.lastTapAt == "number" ? e.lastTapAt : null, this.dragging = e.dragging === !0, this.dragStartedAt = typeof e.dragStartedAt == "number" ? e.dragStartedAt : null, this.petStreak = typeof e.petStreak == "number" ? e.petStreak : 0, this.lastPetAt = typeof e.lastPetAt == "number" ? e.lastPetAt : null, this.sustained = e.sustained === "sleepy" ? "sleepy" : null, this.lastInteractionAt = typeof e.lastInteractionAt == "number" ? e.lastInteractionAt : this.now(), this.log(`[pet] 行为已回滚到 ${i}${t ? `（${t}）` : ""}`), !0) : (this.log(`[pet] 行为回滚失败：未知状态 ${String(i)}`), !1);
  }
  /**
   * 失败修复：把<b>当前状态</b>的可表现指令重新下发一遍。
   *
   * <p>回滚只把行为层拉回去了，画面可能还停在"半截"（比如动作已落地、表情被拒）。
   * 这条方法让上层用一次强制定向把两层的描述重新对齐，保证任何时刻读到的
   * `behaviorState()` 与 `data-motion` / `getExpression()` 都在讲同一件事。</p>
   *
   * <p>一次性动作（tap / angry / wake）回滚到它们没有意义（TTL 早就在过去点了），
   * 统一落到 idle：行为层与画面都回到 idle，仍然是一致的。</p>
   *
   * @returns 需要下发的（force）指令
   */
  repairOps() {
    return this.stateValue === "sleeping" ? (this.sustained = "sleepy", q([
      vs("sleepy", 0, "behavior:repair:sleep"),
      // 与 enterSleeping 同口径：真睡 = 闭眼（base 槽），不是困倦的 `sleepy`。
      // 修复路径与入态路径必须下发同一张脸，否则"回滚后重对齐"会把 P4 的差异抹掉。
      B("blink", 0, "behavior:repair:sleep:expression", void 0, "base")
    ])) : this.stateValue === "sleepy" ? this.enterSleepy() : this.stateValue === "drag" && this.dragging ? q([H("drag", 2, "behavior:repair:drag", { loop: !0 })]) : (this.enter("idle", null), this.bridgeUntil = null, this.idleOps(0, "behavior:repair:idle"));
  }
  /**
   * 记一次互动：把"无交互 90 秒入睡"的计时起点拉回现在。
   *
   * <p>调试时要反复验"静置 90 秒才睡"，总不能每次都真等一分半：把计时起点拉回现在即可。
   * 它只动计时起点，不动状态、不下发指令。调试后门（O1）把它挂成 `petDebug.resetIdleTimer`。</p>
   */
  markInteraction() {
    this.lastInteractionAt = this.now();
  }
  /**
   * 外部驱动：直接切到某个状态并返回该状态的"首发指令"。
   *
   * <p><b>为什么要有这个入口：</b>行为层原本是纯自驱的（只认 `handle` / `tick`），
   * 但"立刻让我看到睡眠态"这类需求（O1 的调试后门，以及将来的剧情 / 任务编排）
   * 需要一个受控的直达通道。</p>
   *
   * <p><b>为什么入口放在行为层而不是渲染层：</b>状态语义只在这里。渲染层自己拼 `sleepy`
   * 指令会绕过持续动作的登记（`sustained`），于是"强制睡眠"能睡、但语义与真机不一致；
   * 后门必须和真机走同一条路径，否则调试看到的东西没有参考价值。</p>
   *
   * <p>非法状态名一律返回空数组（不抛），避免外部传错值把桌宠带崩。</p>
   *
   * @param state 目标状态（含 `happy` 这个"组合态"别名）
   * @returns 需要下发的指令（可能为空）
   */
  enterState(e) {
    if (!ea(e)) return [];
    const t = this.now();
    switch (this.dragging = !1, this.dragStartedAt = null, this.tapStreak = 0, this.lastTapAt = null, this.petStreak = 0, this.lastPetAt = null, this.lastInteractionAt = t, e) {
      case "idle":
        return this.enterIdleWithBridge(t), this.idleOps(2, "debug:force:idle", He);
      case "tap":
        return this.tap(ds);
      case "happy":
        return this.enter("tap", t + Ve), q([
          H("happy", 1, "debug:force:happy", { durationMs: Ve }),
          B("happy", 1, "debug:force:happy:expression", Ve)
        ]);
      case "angry": {
        const i = this.jitter(us, xs);
        return this.enter("angry", t + i), q([
          H("angry", 1, "debug:force:angry", { durationMs: i }),
          B("angry", 1, "debug:force:angry:expression", i)
        ]);
      }
      case "sleeping":
        return this.enterSleeping();
      case "wake":
        return this.enter("wake", t + we), q([
          H("wake", 2, "debug:force:wake", { durationMs: we }),
          B("surprised", 2, "debug:force:wake:expression", we)
        ]);
      case "drag":
        return this.startDrag();
      default:
        return [];
    }
  }
  /**
   * 点一下（**按命中分区分流**：头部 = 抚摸语义，身体 = 普通点击）。
   *
   * <p>连点判定用<b>相邻间隔</b>而不是"窗口内累计"：用户慢慢点三下（每次隔 1.9s、
   * 总跨度 3.8s）也读作"连着点"，用固定窗口会把第一下漏掉。</p>
   *
   * <p>顺序有意如此：<b>惊醒 &gt; 连点生气 &gt; 抚摸 &gt; 单击</b>。连点生气放在分区之前，
   * 是因为"连点 3 次生气（间隔 &lt; 2s）"是既有语义（§6 的 E05，现状不变）。</p>
   *
   * <p><b>§6 的 E05 与 E06 在头部会重叠，这里的裁决是「抚摸优先」：</b>头部第 2 下就进
   * `pet`，并把连点计数清零（见 {@link tapHead}），所以"摸头摸快了"永远走不到生气——
   * 摸头是亲昵动作，摸到第三下就翻脸是明显的错误表现。生气仍然可以从身体连点 3 下到达
   * （§6 的 E05 入口写的就是"连点 3 次"，没有限定分区），因此每一档表情依旧有真实入口。
   * 用例：`tests/petBehaviorTriggers.test.ts` 的「头部连点 3 次是抚摸不是生气」。</p>
   *
   * @param ctx 点击上下文（分区 + 按住时长）
   * @returns 需要下发的指令
   */
  tap(e) {
    if (this.dragging) return [];
    const t = this.now();
    if (this.lastInteractionAt = t, this.stateValue === "sleeping")
      return this.tapStreak = 0, this.lastTapAt = t, this.petStreak = 0, this.lastPetAt = null, this.enter("wake", t + we), this.log("[pet] 行为：睡眠中被点击，惊醒"), q([
        H("wake", 2, "behavior:wake", { durationMs: we }),
        B("surprised", 2, "behavior:wake:expression", we)
      ]);
    const i = this.lastTapAt === null ? Number.POSITIVE_INFINITY : t - this.lastTapAt;
    if (this.tapStreak = i < fs ? this.tapStreak + 1 : 1, this.lastTapAt = t, this.tapStreak >= hs) {
      this.tapStreak = 0, this.petStreak = 0, this.lastPetAt = null;
      const r = this.jitter(us, xs);
      return this.enter("angry", t + r), this.log(`[pet] 行为：相邻间隔 <${fs}ms 连点 ${hs} 次，生气`), q([
        H("angry", 1, "behavior:angry", { durationMs: r }),
        B("angry", 1, "behavior:angry:expression", r)
      ]);
    }
    return e.profile === "head" ? this.tapHead(e, t) : this.tapBody();
  }
  /**
   * 身体单击（E07）：`happy` 表情 + 整图一弹。
   *
   * @returns 需要下发的指令
   */
  tapBody() {
    const e = this.now(), t = this.jitter(Ve, oa);
    return this.enter("tap", e + t), q([
      H("tap", 1, "behavior:tap", { durationMs: t }),
      B("happy", 1, "behavior:tap:expression", t)
    ]);
  }
  /**
   * 头部点击：凑够"抚摸"就进 `pet`，否则仍然给一次普通点击反应。
   *
   * <p>两条入口（§6 的 E06）：</p>
   * <ul>
   *   <li><b>按住 ≥ {@link PET_HOLD_MS}</b>（长按抚摸）——一次就够；</li>
   *   <li><b>连点 2 次</b>（相邻间隔 &lt; {@link PET_DOUBLE_TAP_MS}）——第二次触发。</li>
   * </ul>
   *
   * <p>头部单击还没有构成抚摸，但用户确实点了：给一次普通点击反应（与身体单击同一条路径），
   * 否则"点了一下头什么都没发生"会被读成没响应。</p>
   *
   * @param ctx 点击上下文
   * @param now 当前时间
   * @returns 需要下发的指令
   */
  tapHead(e, t) {
    const i = Number.isFinite(e.holdMs) && e.holdMs >= ys, r = this.lastPetAt === null ? Number.POSITIVE_INFINITY : t - this.lastPetAt;
    if (i ? this.petStreak = Math.max(2, this.petStreak + 1) : this.petStreak = r < ms ? this.petStreak + 1 : 1, this.lastPetAt = t, this.petStreak < 2) return this.tapBody();
    this.petStreak = 0, this.lastPetAt = null, this.tapStreak = 0, this.lastTapAt = null;
    const n = na;
    return this.enter("pet", t + n), this.bridgeUntil = null, this.log(`[pet] 行为：头部被抚摸（${i ? `按住 ≥${ys}ms` : `连点 2 次（间隔 <${ms}ms）`}）`), q([
      // E06：shy 表情 + 一次小弹。心形特效是表现层的装饰件（M1 未实现，见设计文档 §6 备注）
      H("happy", 1, "behavior:pet", { durationMs: n }),
      B("shy", 1, "behavior:pet:expression", n)
    ]);
  }
  /**
   * 开始拖拽：不限时、优先级 2（打断一切，包括睡着的呼吸）。
   *
   * <p>顺带"惊一下"（E03 的 drag-start 入口）：`surprised` 600ms，
   * 让"被拎起来"有一个即时反馈，而不是只有整图位移。</p>
   *
   * @returns 需要下发的指令
   */
  startDrag() {
    if (this.dragging) return [];
    const e = this.now();
    return this.dragging = !0, this.dragStartedAt = e, this.lastInteractionAt = e, this.tapStreak = 0, this.lastTapAt = null, this.petStreak = 0, this.lastPetAt = null, this.bridgeUntil = null, this.enter("drag", null), q([
      H("drag", 2, "behavior:drag", { loop: !0 }),
      B("surprised", 2, "behavior:drag-start:expression", aa)
    ]);
  }
  /**
   * 结束拖拽：短拖 → 桥接 idle；**长拖（≥ {@link SAD_DRAG_MS}）→ 委屈 `sad`**（E04）。
   *
   * <p>「被拎久了委屈」是唯一一条按<b>拖拽时长</b>分支的表情触发。判定用
   * {@link PetBehaviorStateMachine.startDrag} 记下的 `dragStartedAt`，不是调用方传的时长——
   * 少一个可以传错的参数，就少一类"IPC 抖动导致误判"的缺陷。</p>
   *
   * <p>委屈的桥接时长同样取 {@link SAD_HOLD_MS}（而不是 250ms）：桥接落地会下发中性表情，
   * 比 sad 早到就会把委屈截断在 250ms（与 `pet-end` 的 wink 同一个坑）。</p>
   *
   * @returns 需要下发的指令
   */
  endDrag() {
    if (!this.dragging) return [];
    const e = this.now(), t = this.dragStartedAt === null ? 0 : e - this.dragStartedAt;
    return this.dragging = !1, this.dragStartedAt = null, this.lastInteractionAt = e, t >= ws ? (this.enter("idle", null), this.bridgeUntil = e + xt, this.log(`[pet] 行为：拖拽 ${t}ms ≥ ${ws}ms，松手委屈`), q([
      H("idle", 2, "behavior:drag-end:long:idle", { loop: !0, durationMs: xt }),
      B("sad", 1, "behavior:drag-end:long", xt)
    ])) : (this.enterIdleWithBridge(e), this.idleOps(2, "behavior:drag-end:idle", He));
  }
  /**
   * 切到 idle 并登记一次桥接（高优先级状态必须先过期，才能落到常驻 idle）。
   *
   * @param now 当前时间
   */
  enterIdleWithBridge(e) {
    this.enter("idle", null), this.bridgeUntil = e + He;
  }
  /**
   * 生成一组 idle 指令（动作 + 中性表情）。
   *
   * @param priority 优先级（桥接时用 2，常驻时用 0）
   * @param reason 排障原因串
   * @param durationMs 可选持续时间（桥接用）
   * @returns 指令列表
   */
  idleOps(e, t, i) {
    return q([
      H("idle", e, t, { loop: !0, durationMs: i }),
      // 中性表情走 **base** 槽（E01：`expression neutral base prio0 无TTL`）：
      // 它就是"回落目标"，transient 槽到期时总线回落到这里；放在 transient 会让
      // 一次眨眼/一次点击之后的中性脸与"基础表情"变成两条互不相干的记录。
      B("neutral", e, `${t}:expression`, i, "base")
    ]);
  }
  /**
   * 切换到指定状态。
   *
   * @param next 目标状态
   * @param until 自然结束时刻；null = 不自动结束
   */
  enter(e, t) {
    this.stateValue = e, this.stateUntil = t, e !== "idle" && (this.bridgeUntil = null), this.sustained = null;
  }
  /**
   * 给时长加一点抖动（以 `rng()` 为中心，±jitter）。
   *
   * @param baseMs 基准时长
   * @param jitterMs 抖动幅度（毫秒）
   * @returns 抖动后的时长（整数，至少 1）
   */
  jitter(e, t) {
    const i = this.rng(), r = Number.isFinite(i) ? Math.min(1, Math.max(0, i)) : 0.5;
    return Math.max(1, Math.round(e + (r * 2 - 1) * t));
  }
}
function pa(s, e, t) {
  return ai(s, e, t);
}
const da = Object.freeze({
  sleeping: Object.freeze(["sleep", "lie", "sit"]),
  sleepy: Object.freeze(["lie", "sit"]),
  sit: Object.freeze(["sit"]),
  lie: Object.freeze(["lie", "sit"]),
  walk: Object.freeze(["walk"]),
  run: Object.freeze(["run"]),
  jump: Object.freeze(["jump"])
});
function ua(s, e, t) {
  const i = (n) => pa(e, n, Jn(e, n) ? t : void 0), r = da[s];
  if (r === void 0) return "stand";
  for (const n of r)
    if (i(n)) return n;
  return "stand";
}
const $s = 4;
class fa {
  /**
   * 构造手势判定器。
   *
   * @param options 可选项（阈值覆盖；非有限数或 ≤0 时回落到 {@link DRAG_THRESHOLD_PX}）
   */
  constructor(e = {}) {
    this.phaseValue = "idle", this.pointerIdValue = null, this.originX = 0, this.originY = 0, this.lastX = 0, this.lastY = 0;
    const t = Number(e.thresholdPx ?? $s);
    this.threshold = Number.isFinite(t) && t > 0 ? t : $s;
  }
  /** 当前阶段。 */
  get phase() {
    return this.phaseValue;
  }
  /** 是否处于"按下但还没越过阈值"的中间态。 */
  get isPressed() {
    return this.phaseValue !== "idle";
  }
  /** 是否正在拖拽（调用方据此决定要不要上报位置）。 */
  get isDragging() {
    return this.phaseValue === "dragging";
  }
  /** 正在跟踪的指针 id；`null` = 空闲。 */
  get activePointerId() {
    return this.pointerIdValue;
  }
  /** 判定阈值（排障与调试面板用）。 */
  get thresholdPx() {
    return this.threshold;
  }
  /**
   * 喂一次按下。
   *
   * @param point 按下点
   * @returns 意图列表（按下本身不产生意图，恒为空数组）
   */
  press(e) {
    return this.phaseValue !== "idle" ? [] : _s(e) ? (this.phaseValue = "pressed", this.pointerIdValue = e.pointerId, this.originX = e.x, this.originY = e.y, this.lastX = e.x, this.lastY = e.y, []) : [];
  }
  /**
   * 喂一次移动。
   *
   * @param input 移动点 + 按键状态
   * @returns 意图列表（越过阈值时是一次 `drag-start`，之后是 `drag-move`；按键已松开时是收尾意图）
   */
  move(e) {
    if (this.phaseValue === "idle") return [];
    if (e.pointerId !== this.pointerIdValue) return [];
    if (e.buttons === 0) return this.release(e.pointerId);
    if (!_s(e)) return [];
    const t = e.x - this.originX, i = e.y - this.originY;
    return this.phaseValue === "pressed" ? Math.hypot(t, i) < this.threshold ? [] : (this.phaseValue = "dragging", this.lastX = e.x, this.lastY = e.y, [{ type: "drag-start", pointerId: this.pointerIdValue, dx: t, dy: i }]) : e.x === this.lastX && e.y === this.lastY ? [] : (this.lastX = e.x, this.lastY = e.y, [{ type: "drag-move", pointerId: this.pointerIdValue, dx: t, dy: i }]);
  }
  /**
   * 喂一次松开（`pointerup`）。
   *
   * <p>未越阈值 → 恰好一次 `tap`（这是"点一下"的唯一来源）；
   * 已越阈值 → 一次 `drag-end`。两种都必然把状态收回 `idle`。</p>
   *
   * @param pointerId 可选：只接受匹配的指针 id（缺省 = 无条件收尾）
   * @returns 意图列表
   */
  release(e) {
    return this.finish(e, !0);
  }
  /**
   * 喂一次中止（`pointercancel` / `lostpointercapture`）。
   *
   * <p>中止**不是点击**：不产出 `tap`（用户没有"点完"），但**必须**产出 `drag-end`，
   * 否则窗口会跟着鼠标飘到用户松手为止。</p>
   *
   * @param pointerId 可选：只接受匹配的指针 id（缺省 = 无条件收尾）
   * @returns 意图列表
   */
  cancel(e) {
    return this.finish(e, !1);
  }
  /** 强制回到空闲（页面卸载 / 重新初始化时用）。 */
  reset() {
    this.phaseValue = "idle", this.pointerIdValue = null, this.originX = 0, this.originY = 0, this.lastX = 0, this.lastY = 0;
  }
  /**
   * 收尾的公共实现。
   *
   * @param pointerId 可选：只接受匹配的指针 id
   * @param asTap 未越阈值时是否算作一次点击
   * @returns 意图列表
   */
  finish(e, t) {
    if (this.phaseValue === "idle") return [];
    if (e !== void 0 && e !== this.pointerIdValue) return [];
    const i = this.pointerIdValue, r = this.phaseValue === "dragging";
    return this.reset(), r ? [{ type: "drag-end", pointerId: i }] : t ? [{ type: "tap", pointerId: i }] : [];
  }
}
function _s(s) {
  return Number.isFinite(s.x) && Number.isFinite(s.y);
}
const ha = { neutral: { "1x": { file: "composites/neutral@1x.webp", url: "lxa://pet-v3/composites/neutral@1x.webp", width: 160, height: 240, bytes: 45738, sha256: "eddade7b38c072aef63de65a40d2b559d16ffd7457425c32482ff473b0a07866", format: "webp-lossless" }, "2x": { file: "composites/neutral@2x.webp", url: "lxa://pet-v3/composites/neutral@2x.webp", width: 320, height: 480, bytes: 142530, sha256: "82c5151d9ca95b4a7f9530825d37ca07aab0ba03e36d2402899b5e850fd4a1e2", format: "webp-lossless" } }, blink: { "1x": { file: "composites/blink@1x.webp", url: "lxa://pet-v3/composites/blink@1x.webp", width: 160, height: 240, bytes: 45176, sha256: "8e65933978d17fea60767b97a8b8e37722daaccf19798f1e98a4f5fa693a24de", format: "webp-lossless" }, "2x": { file: "composites/blink@2x.webp", url: "lxa://pet-v3/composites/blink@2x.webp", width: 320, height: 480, bytes: 140372, sha256: "fa381e90a81f897e40cacf1a96b6eb276d34f522285f85fcea596b775d609660", format: "webp-lossless" } }, surprised: { "1x": { file: "composites/surprised@1x.webp", url: "lxa://pet-v3/composites/surprised@1x.webp", width: 160, height: 240, bytes: 46158, sha256: "174fa83bc91fec72480cd0bf2eea5692e9fc2b6cda215a9d3a1ef120855655d3", format: "webp-lossless" }, "2x": { file: "composites/surprised@2x.webp", url: "lxa://pet-v3/composites/surprised@2x.webp", width: 320, height: 480, bytes: 142388, sha256: "5a69f510c64862450e28e68b6430ed233c1a19770e45fb9d1a32cbe02387d8df", format: "webp-lossless" } }, sad: { "1x": { file: "composites/sad@1x.webp", url: "lxa://pet-v3/composites/sad@1x.webp", width: 160, height: 240, bytes: 46020, sha256: "af69a38080ba314cb7cb2cb4bc359f8af6182f57b16b1d3da69a9048a2c0e5ce", format: "webp-lossless" }, "2x": { file: "composites/sad@2x.webp", url: "lxa://pet-v3/composites/sad@2x.webp", width: 320, height: 480, bytes: 142004, sha256: "ea6729bf124f54ea9c09b5536417553b7fe18606f6f0e3ec14ea27860edea6bd", format: "webp-lossless" } }, angry: { "1x": { file: "composites/angry@1x.webp", url: "lxa://pet-v3/composites/angry@1x.webp", width: 160, height: 240, bytes: 46060, sha256: "f4b22ce40993fc028dd8d377ecc1f7b4d4472285e9870d85eecd56542579800c", format: "webp-lossless" }, "2x": { file: "composites/angry@2x.webp", url: "lxa://pet-v3/composites/angry@2x.webp", width: 320, height: 480, bytes: 141744, sha256: "480cde67cdb72f7416d21ccc9c6a14d45a67e22894e1cfac659ac42d9cda1599", format: "webp-lossless" } }, shy: { "1x": { file: "composites/shy@1x.webp", url: "lxa://pet-v3/composites/shy@1x.webp", width: 160, height: 240, bytes: 45778, sha256: "285593c48cf0c603fd6116fb747e09e321cd4982f4ebdd8c649292731995327e", format: "webp-lossless" }, "2x": { file: "composites/shy@2x.webp", url: "lxa://pet-v3/composites/shy@2x.webp", width: 320, height: 480, bytes: 142262, sha256: "b2036b35b0380a4a11d1a9dd0629679ff665ec181491e98cd9f639f01d9958e5", format: "webp-lossless" } }, happy: { "1x": { file: "composites/happy@1x.webp", url: "lxa://pet-v3/composites/happy@1x.webp", width: 160, height: 240, bytes: 45604, sha256: "57af885bfc11b27374e70691e06d71f50d4799ab4580d4181487b19b90fc2bdd", format: "webp-lossless" }, "2x": { file: "composites/happy@2x.webp", url: "lxa://pet-v3/composites/happy@2x.webp", width: 320, height: 480, bytes: 141044, sha256: "0811400152c035ac4af142e737f116507bf835a61bc1a58f0f334266face8fd3", format: "webp-lossless" } }, sleepy: { "1x": { file: "composites/sleepy@1x.webp", url: "lxa://pet-v3/composites/sleepy@1x.webp", width: 160, height: 240, bytes: 45690, sha256: "891a6781bec4e6711c709f7d7215f7b0bfeafa370cb3a962a1fa2d98d8ce6a43", format: "webp-lossless" }, "2x": { file: "composites/sleepy@2x.webp", url: "lxa://pet-v3/composites/sleepy@2x.webp", width: 320, height: 480, bytes: 141350, sha256: "241f1b3e02c9f51dbddddba5c81dd5ec70ed16c31713da3e655beb97b8bda4ed", format: "webp-lossless" } } }, ba = {
  frames: ha
}, pi = ba;
function di(s, e = "2x") {
  const t = pi.frames[s];
  if (!t) return "";
  const i = t[e]?.url ?? t["2x"]?.url ?? t["1x"]?.url ?? "";
  return i ? ae(i) : "";
}
function ga(s = "2x") {
  const e = {};
  for (const [t, i] of Object.entries(pi.frames)) {
    const r = i?.[s]?.url ?? i?.["2x"]?.url ?? i?.["1x"]?.url;
    r && (e[t] = ae(r));
  }
  return e;
}
const ya = ["wink", "blinkHalf"], ma = { neutral: { "1x": { file: "face/neutral@1x.webp", url: "lxa://pet-p1/face/neutral@1x.webp", width: 198, height: 100, bytes: 26142, sha256: "821b0bda0240041be80d648acd9301248dac4f915a50f90b2284e7c4f1f3b9b4", format: "webp-lossless" }, "2x": { file: "face/neutral@2x.webp", url: "lxa://pet-p1/face/neutral@2x.webp", width: 396, height: 200, bytes: 80538, sha256: "0bf7a196ba4d580bc9e9c4b60a08d4117f15cd9f646797a9d5bae240a43e732b", format: "webp-lossless" } }, blink: { "1x": { file: "face/blink@1x.webp", url: "lxa://pet-p1/face/blink@1x.webp", width: 198, height: 100, bytes: 22722, sha256: "e798c3563d6fe04f98a98a895ef92afd9dd024a52dfc3eede30d48497374f9ef", format: "webp-lossless" }, "2x": { file: "face/blink@2x.webp", url: "lxa://pet-p1/face/blink@2x.webp", width: 396, height: 200, bytes: 69350, sha256: "6ab73e3fd4a9c03e62343cd300914f213f9dadb731cb1730a53f040988c8adaf", format: "webp-lossless" } }, surprised: { "1x": { file: "face/surprised@1x.webp", url: "lxa://pet-p1/face/surprised@1x.webp", width: 198, height: 100, bytes: 25762, sha256: "4360139612eef8cbb9362e83f559734e228fd86c3c36d0544a00ae1ee62794cd", format: "webp-lossless" }, "2x": { file: "face/surprised@2x.webp", url: "lxa://pet-p1/face/surprised@2x.webp", width: 396, height: 200, bytes: 79754, sha256: "36baedd9335d973b2a83b23d4fd5066928b4930814973adf8e2947a79f69c9a0", format: "webp-lossless" } }, sad: { "1x": { file: "face/sad@1x.webp", url: "lxa://pet-p1/face/sad@1x.webp", width: 198, height: 100, bytes: 25440, sha256: "8dea6fa8144257a96550fbdeaee7d3f173bf32c14129182fe8429d79b3e0740a", format: "webp-lossless" }, "2x": { file: "face/sad@2x.webp", url: "lxa://pet-p1/face/sad@2x.webp", width: 396, height: 200, bytes: 77906, sha256: "7a4c8545901c7b9794d93a92f4db841a287c7bd14447ae674d34284d787fa58f", format: "webp-lossless" } }, angry: { "1x": { file: "face/angry@1x.webp", url: "lxa://pet-p1/face/angry@1x.webp", width: 198, height: 100, bytes: 24992, sha256: "4502f143d40e2c57bf346ac0e380bc76dd1649658a6c6009d2a6d6fdbed5a01f", format: "webp-lossless" }, "2x": { file: "face/angry@2x.webp", url: "lxa://pet-p1/face/angry@2x.webp", width: 396, height: 200, bytes: 76480, sha256: "9df3e1c88f8b3aef10577f1499a3db90a4a99138af29a507a690e1b4cfab0012", format: "webp-lossless" } }, shy: { "1x": { file: "face/shy@1x.webp", url: "lxa://pet-p1/face/shy@1x.webp", width: 198, height: 100, bytes: 25490, sha256: "3dfab8b86c009e87475799b086635117f0199dc57553850ee63892d9ad5ad951", format: "webp-lossless" }, "2x": { file: "face/shy@2x.webp", url: "lxa://pet-p1/face/shy@2x.webp", width: 396, height: 200, bytes: 78334, sha256: "6a5ea685088b477dd3e4845cdc71a1f5dae02b95a0394ffd3d42eb85dbe8b32e", format: "webp-lossless" } }, happy: { "1x": { file: "face/happy@1x.webp", url: "lxa://pet-p1/face/happy@1x.webp", width: 198, height: 100, bytes: 23722, sha256: "e23eb7b3067f48e299c63e31fbad9d0025b0319f2f64eafb9f31fc13a30e7047", format: "webp-lossless" }, "2x": { file: "face/happy@2x.webp", url: "lxa://pet-p1/face/happy@2x.webp", width: 396, height: 200, bytes: 73136, sha256: "173a53ef59b868bc751b1dc751332edb267c2483530ce3f1089930032ed50056", format: "webp-lossless" } }, sleepy: { "1x": { file: "face/sleepy@1x.webp", url: "lxa://pet-p1/face/sleepy@1x.webp", width: 198, height: 100, bytes: 24358, sha256: "5f64f30e73584cde136d27dc78fadeab21360bbaaba1fac4655df60e9e57f19a", format: "webp-lossless" }, "2x": { file: "face/sleepy@2x.webp", url: "lxa://pet-p1/face/sleepy@2x.webp", width: 396, height: 200, bytes: 74608, sha256: "eb3e566fe057fd69f849f274db73759178af45ab287f51314c35a260c5840e8c", format: "webp-lossless" } } }, wa = {
  degraded: ya,
  faceTiles: ma
}, ui = wa, xa = ui.faceTiles, va = new Set(ui.degraded);
function $a(s) {
  return va.has(s);
}
function Xt(s = "2x") {
  const e = {};
  for (const [t, i] of Object.entries(xa)) {
    const r = i?.[s]?.url ?? i?.["2x"]?.url ?? i?.["1x"]?.url;
    r && (e[t] = ae(r));
  }
  return e;
}
const _a = 3e3, Ea = "pet-art";
function fi() {
  return typeof performance < "u" && typeof performance.mark == "function" ? performance : null;
}
function Ue(s) {
  try {
    fi()?.mark(s);
  } catch {
  }
}
function vt(s, e, t) {
  try {
    const i = fi();
    if (!i || typeof i.measure != "function") return;
    i.measure(s, e, t);
  } catch {
  }
}
async function Es(s, e, t) {
  s.getAttribute("src") !== e && (s.src = e);
  let i = 0;
  const r = new Promise((o) => {
    i = globalThis.setTimeout(() => o({ ok: !1, timedOut: !0, error: `解码超时(${t}ms)` }), t);
  }), n = (async () => {
    try {
      return typeof s.decode == "function" ? await s.decode() : await new Promise((o, l) => {
        s.addEventListener("load", () => o(), { once: !0 }), s.addEventListener("error", () => l(new Error("load 失败")), { once: !0 });
      }), { ok: !0, timedOut: !1 };
    } catch (o) {
      return { ok: !1, timedOut: !1, error: String(o?.message ?? o) };
    }
  })(), a = await Promise.race([n, r]);
  return i && globalThis.clearTimeout(i), a;
}
async function Sa(s, e) {
  if (!s) throw new TypeError("loadArt 需要一个 <img> 元素");
  const t = typeof e?.primaryUrl == "string" ? e.primaryUrl : "";
  if (t.length === 0) throw new TypeError("loadArt 需要 primaryUrl");
  const i = Number.isFinite(e.timeoutMs) && e.timeoutMs > 0 ? e.timeoutMs : _a, r = e.markLabel ?? Ea, n = `${r}-start`, a = `${r}-end`, o = typeof performance < "u" ? performance.now() : Date.now();
  Ue(n);
  const l = await Es(s, t, i);
  if (l.ok)
    return Ue(a), vt(r, n, a), {
      ok: !0,
      url: t,
      elapsedMs: typeof performance < "u" ? performance.now() - o : Date.now() - o,
      timedOut: !1,
      usedFallback: !1
    };
  const c = typeof e.fallbackUrl == "string" ? e.fallbackUrl : "";
  if (c.length > 0 && c !== t) {
    const p = await Es(s, c, i);
    Ue(a), vt(r, n, a);
    const u = typeof performance < "u" ? performance.now() - o : Date.now() - o;
    return p.ok ? { ok: !0, url: c, elapsedMs: u, timedOut: !1, usedFallback: !0 } : {
      ok: !1,
      url: c,
      elapsedMs: u,
      timedOut: p.timedOut,
      usedFallback: !0,
      error: p.error
    };
  }
  return Ue(a), vt(r, n, a), {
    ok: !1,
    url: t,
    elapsedMs: typeof performance < "u" ? performance.now() - o : Date.now() - o,
    timedOut: l.timedOut,
    usedFallback: !1,
    error: l.error
  };
}
const Ss = 35, xe = {
  /** 总闸关闭（默认态）。 */
  DISABLED: "manifest-disabled",
  /** 没有任何层被请求（清单为空 = P1 未交付）。 */
  NO_REQUESTED: "no-requested-layers",
  /** 有层没就绪，且缺的层属于"必须整体分层"的后景层。 */
  MISSING_BACK_LAYER: "missing-back-layer",
  /** 有层没就绪，且缺的是前景层，但没有任何前景层可用（partial 叠不出东西）。 */
  NO_FRONT_LAYER: "no-front-layer-ready",
  /** 解码失败（本进程内不再重试）。 */
  DECODE_FAILED: "decode-failed",
  /** 请求里出现了清单中没有的层 id（契约漂移，必须回退现状）。 */
  UNKNOWN_LAYER: "unknown-layer"
};
function Ma(s, e, t) {
  if (t.has(s.layerId)) return "decode-failed";
  const i = s.files[e] ?? s.files["2x"] ?? s.files["1x"];
  return i ? i.url ? null : "no-url" : "no-file";
}
function Ia(s, e, t, i) {
  const r = e.layers.find((a) => a.layerId === s);
  if (!r)
    return { spec: {
      layerId: s,
      role: "animatable",
      z: Number.MAX_SAFE_INTEGER,
      parent: "root",
      pivot: { u: 0.5, v: 0.5 },
      rect: { x: 0, y: 0, width: 0, height: 0 },
      source: s,
      blend: "normal",
      opacity: 1,
      occludes: [],
      files: {},
      required: !0
    }, ready: !1, missingReason: "unknown-layer" };
  const n = Ma(r, t, i);
  return { spec: r, ready: n === null, missingReason: n ?? "" };
}
function Na(s) {
  const e = s.density, t = s.manifest, i = Array.isArray(s.requested) ? s.requested : [], r = new Set(s.failedLayers ?? []);
  if (!t || t.enabled !== !0)
    return { mode: "composite", layers: [], fallbackReason: xe.DISABLED, density: e };
  if (i.length === 0)
    return { mode: "composite", layers: [], fallbackReason: xe.NO_REQUESTED, density: e };
  const n = i.map((u) => Ia(u, t, e, r)), a = (u, f) => u.spec.z - f.spec.z, o = n.filter((u) => u.ready).sort(a), l = n.filter((u) => !u.ready).sort(a);
  if (l.length === 0)
    return { mode: "layered", layers: o, fallbackReason: "", density: e };
  const c = l.filter(
    (u) => u.spec.z <= Ss || u.spec.role === "support" || u.missingReason === "unknown-layer"
  );
  if (c.length > 0) {
    const u = c.filter((g) => g.missingReason === "decode-failed"), f = c.filter((g) => g.missingReason === "unknown-layer");
    return {
      mode: "composite",
      layers: [],
      fallbackReason: f.length > 0 ? xe.UNKNOWN_LAYER : u.length > 0 ? xe.DECODE_FAILED : xe.MISSING_BACK_LAYER,
      density: e
    };
  }
  const p = o.filter((u) => u.spec.z > Ss && u.spec.role === "animatable");
  return p.length === 0 ? { mode: "composite", layers: [], fallbackReason: xe.NO_FRONT_LAYER, density: e } : { mode: "partial", layers: p, fallbackReason: "", density: e };
}
function Aa(s) {
  return s.mode === "layered" || s.mode === "partial";
}
const Ta = 3600, Ms = "ease-out", ka = 3;
function We(s) {
  if (!Number.isFinite(s)) return "0";
  const e = Math.round(s * 1e4) / 1e4;
  return String(Object.is(e, -0) ? 0 : e);
}
function Oa(s) {
  return s === "rotate" ? "deg" : s === "translateX" || s === "translateY" ? "px" : "";
}
function Pa(s, e, t) {
  return s === "opacity" ? `opacity: ${We(e)};` : s === "scale" ? `transform: scale(${We(e)});` : `transform: ${s}(${We(e)}${t});`;
}
function Fa(s, e) {
  if (s.length === 0) return 0;
  const t = s[0], i = s[s.length - 1];
  if (e <= t.at) {
    if (s.length === 1) return t.value;
    const r = s[1], n = r.at - t.at;
    return n <= 0 ? t.value : t.value + (e - t.at) * (r.value - t.value) / n;
  }
  if (e >= i.at) {
    if (s.length === 1) return i.value;
    const r = s[s.length - 2], n = i.at - r.at;
    return n <= 0 ? i.value : i.value + (e - i.at) * (i.value - r.value) / n;
  }
  for (let r = 1; r < s.length; r += 1) {
    const n = s[r];
    if (e > n.at) continue;
    const a = s[r - 1], o = n.at - a.at;
    return o <= 0 ? n.value : a.value + (e - a.at) * (n.value - a.value) / o;
  }
  return i.value;
}
function Ra(s, e, t) {
  if (s.length === 0) return [];
  const i = Math.min(1, Math.max(0, Number.isFinite(e) ? e : 0));
  if (i === 0) {
    const a = s.map((o) => ({ at: o.at, value: o.value * t }));
    return a[a.length - 1].at < 1 && a.push({ at: 1, value: a[0].value }), a;
  }
  const n = s.filter((a) => a.at < 1).map((a) => ({
    at: Math.round((a.at + i) % 1 * 1e6) / 1e6,
    value: a.value * t
  })).sort((a, o) => a.at - o.at);
  return n.length === 0 ? [{ at: 0, value: 0 }, { at: 1, value: 0 }] : (n[0].at > 0 && n.unshift({ at: 0, value: n[n.length - 1].value }), n.push({ at: 1, value: n[0].value }), n);
}
function Ca(s, e, t) {
  if (s.length === 0) return [];
  const i = Math.min(64, Math.max(3, Math.round(Number.isFinite(t) ? t : 12))), r = e.stiffness > 0 ? e.stiffness : 0.18, n = e.mass > 0 ? e.mass : 1, a = e.damping >= 0 ? e.damping : 0.12, o = Math.sqrt(r / n) * Math.PI * 2, l = a / (2 * Math.sqrt(r * n)), c = o * Math.sqrt(Math.max(1e-4, 1 - l * l)), p = [];
  for (let u = 0; u < i; u += 1) {
    const f = u / (i - 1), g = f * ka, w = 1 - Math.exp(-l * o * g) * Math.cos(c * g);
    p.push({ at: Math.round(f * 1e6) / 1e6, value: Fa(s, w) });
  }
  return p;
}
function La(s, e) {
  const t = e.replace(/[^a-zA-Z0-9-]/g, "-");
  return `pet-motion-${s}-${t}`;
}
function qa(s, e, t) {
  if (t.reducedMotion)
    return { id: e, durationMs: 0, cssRules: [], unsupportedTracks: [] };
  const i = s?.motions?.[e];
  if (!i)
    return { id: e, durationMs: 0, cssRules: [], unsupportedTracks: [e] };
  const r = i.durationMs ?? Ta, n = t.power === "low" ? r * 2 : r, a = typeof t.loop == "boolean" ? t.loop : i.loop, o = [], l = [], c = Array.isArray(t.allowedLayerIds) ? new Set(t.allowedLayerIds) : null;
  for (const p of i.tracks) {
    if (c && !c.has(p.layerId)) {
      l.push(`${e}:${p.layerId}`);
      continue;
    }
    const u = Da(i, p, r, n, t.selectorRoot, a);
    if (!u) {
      l.push(`${e}:${p.layerId}`);
      continue;
    }
    o.push(u.keyframesRule, u.consumerRule);
  }
  return { id: e, durationMs: n, cssRules: o, unsupportedTracks: l };
}
function Da(s, e, t, i, r, n) {
  let a = e.property, o = e.ease ?? Ms, l = e.keyframes;
  if (e.mirror) {
    const w = s.tracks.find((m) => m.layerId === e.mirror);
    if (!w || w.mirror) return null;
    a = w.property, o = e.ease ?? w.ease ?? Ms, l = w.keyframes;
  }
  if (e.follow) {
    const w = Math.max(0, Math.min(e.follow.lagMs, e.follow.maxLagMs, t));
    l = Ra(l, w / t, e.follow.gain);
  } else e.spring && (l = Ca(l, e.spring, e.samples ?? 12));
  if (l.length < 2) return null;
  const c = typeof e.unit == "string" && e.unit.length > 0 ? e.unit : Oa(a), p = La(s.id, e.layerId), u = l.map((w) => `${We(w.at * 100)}% { ${Pa(a, w.value, c)} }`).join(" "), f = `@keyframes ${p} { ${u} }`, g = n ? " infinite" : "", y = `${r} [data-layer='${e.layerId}'] { animation: ${p} ${i}ms ${o} both${g}; }`;
  return { keyframesRule: f, consumerRule: y };
}
const ze = {
  /** 左边界（容器宽度百分比）。 */
  left: "--pet-layer-left",
  /** 上边界（容器高度百分比）。 */
  top: "--pet-layer-top",
  /** 宽度（容器宽度百分比）。 */
  width: "--pet-layer-width",
  /** 高度（容器高度百分比）。 */
  height: "--pet-layer-height"
}, Xe = 1e-6;
function ja(s, e) {
  return !s || !e || !(e.width > 0) || !(e.height > 0) ? !0 : Math.abs(s.x) <= Xe && Math.abs(s.y) <= Xe && Math.abs(s.width - e.width) <= Xe && Math.abs(s.height - e.height) <= Xe;
}
function Ye(s, e) {
  const t = Number.isFinite(s) && Number.isFinite(e) && e > 0 ? s / e : 0;
  return `${Number((t * 100).toFixed(6))}%`;
}
function hi(s, e) {
  return !s || !e || !(s.width > 0) || !(s.height > 0) || ja(s, e) ? null : {
    left: Ye(s.x, e.width),
    top: Ye(s.y, e.height),
    width: Ye(s.width, e.width),
    height: Ye(s.height, e.height)
  };
}
function Va(s) {
  let e = 0, t = 0;
  for (const i of s.layers)
    e = Math.max(e, i.spec.rect?.width ?? 0), t = Math.max(t, i.spec.rect?.height ?? 0);
  return { width: e > 0 ? e : 2048, height: t > 0 ? t : 3072 };
}
function bi(s, e) {
  s.dataset.placement = "rect", s.style.setProperty(ze.left, e.left), s.style.setProperty(ze.top, e.top), s.style.setProperty(ze.width, e.width), s.style.setProperty(ze.height, e.height);
}
function Ba(s) {
  return Xs.includes(s);
}
function Ha(s, e, t) {
  if (Ba(s)) return 0;
  const i = e.fadeMs;
  return typeof i == "number" && Number.isFinite(i) ? Math.max(0, i) : Math.max(0, t);
}
const Ua = "#pet-root", za = {
  tailAngle: ["tail-base", "tail-tip"],
  earLAngle: ["ear-left"],
  earRAngle: ["ear-right"],
  haloOpacity: [],
  gazeX: []
};
class Xa {
  /**
   * 构造分层表现层。
   *
   * @param deps 依赖
   */
  constructor(e) {
    this.styleElement = null, this.current = tt, this.disposed = !1, this.currentRules = [], this.motionSeq = 0, this.visibleLayerIds = /* @__PURE__ */ new Set(), this.preloadedTiles = /* @__PURE__ */ new Set(), this.deps = e, this.views = e.views, this.crossfade = Ut(e.crossfade ?? {}), this.timer = e.timer ?? ye, this.log = e.log ?? (() => {
    }), this.faceTiles = e.faceTileUrls ?? Xt(e.plan.density), this.applyPlan(e.plan);
  }
  /** 只读状态快照。 */
  get state() {
    return this.current;
  }
  /**
   * 按计划把层摆上屏（`src` / `z` / `transform-origin` / 可见性）。
   *
   * <p>每次重算计划都会再调一次：层就绪情况变化（解码失败、新层到货）时不需要重建实例。</p>
   *
   * @param plan 合成计划
   */
  applyPlan(e) {
    const t = this.deps.root;
    t.dataset.compositeMode = e.mode, t.dataset.layers = String(e.layers.length), this.deps.root.style.setProperty(Pe.duration, `${this.crossfade.durationMs}ms`), this.deps.root.style.setProperty(Pe.easing, this.crossfade.easing);
    const i = new Set(e.layers.map((r) => r.spec.layerId));
    this.visibleLayerIds = i;
    for (const [r, n] of this.views) {
      const a = i.has(r);
      if (n.element.hidden = !a, n.element.dataset.visible = a ? "1" : "0", !a) continue;
      n.element.dataset.role = n.spec.role, n.element.dataset.layer = r, n.element.style.setProperty("z-index", String(n.spec.z)), n.element.style.setProperty("opacity", String(n.spec.opacity)), n.element.style.setProperty("transform-origin", `${n.spec.pivot.u * 100}% ${n.spec.pivot.v * 100}%`);
      const o = hi(n.spec.rect, this.deps.manifest.canvas);
      o && bi(n.element, o);
      const l = n.spec.files[e.density];
      if (l) {
        const c = xr(l.file, this.deps.manifest);
        n.element.getAttribute("src") !== c && (n.element.setAttribute("src", c), n.element.src = c);
      }
    }
  }
  /**
   * 应用一条指令。
   *
   * @param op 指令
   */
  apply(e) {
    if (!this.disposed) {
      if (e.kind === "motion") {
        this.applyMotion(e);
        return;
      }
      if (e.kind === "expression") {
        this.applyExpression(e);
        return;
      }
      this.applyDriven(e);
    }
  }
  /**
   * 预准备：把表情贴片提前解码（层文件由浏览器自身缓存，无需额外预取）。
   *
   * <p>分支口径与 {@link LayeredPresentation} 的 `applyExpression` **完全一致**：
   * 脸层可见 → 预解码脸贴片；脸层不可见 → 把预准备交给压平帧兜底。
   * 两处口径一旦分叉，就会出现"预解码了整帧、真正应用时走的却是贴片"的白闪。</p>
   *
   * @param next 即将应用的指令
   * @returns 完成后 resolve（永不 reject：缺帧只记日志）
   */
  async prepare(e) {
    if (this.disposed || e.kind === "motion")
      return;
    if (e.kind === "expression" && this.hasFaceLayer()) {
      const i = this.faceTiles[e.id];
      i && this.preloadTile(i);
      return;
    }
    const t = this.deps.baseFallback;
    t && await t.prepare(e);
  }
  /**
   * 预解码一张脸贴片：建一个不挂到文档上的 `<img>` 并设 `src`。
   *
   * <p>浏览器在 `src` 赋值时就开始下载/解码，元素不入 DOM 也会进图片缓存，
   * 于是紧接着的 `<img>.src` 切换不会有空白档。同一 URL 只做一次。</p>
   *
   * @param url 贴片 URL
   */
  preloadTile(e) {
    if (!e || this.preloadedTiles.has(e)) return;
    this.preloadedTiles.add(e);
    const t = this.deps.doc.createElement("img");
    t.setAttribute("decoding", "async"), t.src = e;
  }
  /** 释放：撤掉注入的样式与临时属性（DOM 节点由 `main.ts` 决定去留）。 */
  dispose() {
    this.disposed = !0, this.currentRules = [], this.styleElement && (this.styleElement.textContent = "");
    const e = this.deps.root;
    delete e.dataset.motion, delete e.dataset.motionSeq, delete e.dataset.expression, delete e.dataset.compositeMode;
  }
  /**
   * 播动作：编译成 CSS 并整体替换样式文本。
   *
   * <p><b>为什么整体替换而不是追加：</b>追加会让每条动作留下一段永不过期的 `@keyframes`，
   * 跑一天之后样式表里会有上万字节死规则（桌宠是常驻窗口）。</p>
   *
   * <p><b>循环与否由 op 决定（M6-b 新增）：</b>`op.loop === true` 表示"状态型持续动作"，
   * 编译成无限迭代；`undefined` 时回落到目录值，因此一次性动作的 TTL 语义不受影响。</p>
   *
   * @param op 动作指令
   */
  applyMotion(e) {
    const t = e.id;
    this.current = { ...this.current, motion: t }, this.motionSeq += 1;
    const i = qa(this.deps.catalog, t, {
      power: this.deps.power?.() ?? "idle",
      reducedMotion: this.deps.reducedMotion?.() ?? !1,
      // 运行期第二道防线：只有可动层能接动画（支撑层转一下就会露补绘缝）
      allowedLayerIds: mr(this.deps.manifest),
      // 状态型持续动作 = 无限循环（睡眠）；一次性动作保持目录值
      loop: e.loop,
      selectorRoot: `${Ua}[data-motion='${t}'][data-motion-seq='${this.motionSeq}']`
    });
    this.currentRules = i.cssRules, this.setStyleText(i.cssRules.join(`
`)), i.unsupportedTracks.length > 0 && this.log(`[pet] 动作 ${t} 有 ${i.unsupportedTracks.length} 条轨道无法编译: ${i.unsupportedTracks.join(", ")}`);
    const r = this.deps.root;
    r.dataset.motion = t, r.dataset.motionSeq = String(this.motionSeq);
  }
  /**
   * 切表情：**脸层可见**时只换脸层贴片，否则回落压平帧。
   *
   * <p><b>分支判据是"计划可见性"而不是"元素是否存在"：</b>元素永远都挂在那儿
   * （`partial` 模式下 10 个 `<img>` 全在），只有 `applyPlan` 里那份 `visibleLayerIds`
   * 才说明"这一层这次真的在场"。按存在性判会出现"写进隐藏元素 + 不回落到整帧"的漏洞。</p>
   *
   * <p><b>过渡：</b>时长写在**脸层元素**的 `--pet-crossfade-ms` 上（`pet.css` 的
   * `[data-fading='in']` 读它）。根上的那份是全局节奏，不能被眨眼改掉——眨眼类一律 0ms 硬切。</p>
   *
   * @param op 表情指令
   */
  applyExpression(e) {
    const t = e.id;
    this.current = { ...this.current, expression: t }, this.deps.root.dataset.expression = t;
    const i = this.hasFaceLayer(), r = this.views.get(Ot);
    if (i && r) {
      const a = this.faceTiles[t];
      if (!a) {
        this.log(`[pet] 表情 ${t} 没有脸贴片（degraded），保持当前贴片不动`);
        return;
      }
      const o = Ha(t, e, this.crossfade.durationMs);
      r.element.style.setProperty(Pe.duration, `${o}ms`), r.element.dataset.expression = t;
      const l = r.element.getAttribute("src") !== a;
      l && (r.element.setAttribute("src", a), r.element.src = a), o > 0 && l ? (r.element.dataset.fading = "in", this.timer.setTimeout(() => {
        this.disposed || delete r.element.dataset.fading;
      }, o)) : delete r.element.dataset.fading;
      return;
    }
    const n = this.deps.baseFallback;
    if (!n) {
      this.log(`[pet] 没有可见 face 层也没有整帧兜底，表情 ${t} 只改状态不改画面`);
      return;
    }
    n.apply(e);
  }
  /**
   * 写参数驱动档：变量落到对应层元素上（支撑层不接受指令）。
   *
   * @param op 指令（`value` 缺省回落中性值）
   */
  applyDriven(e) {
    const t = e.id, i = typeof e.value == "number" ? e.value : Ee[t];
    this.current = { ...this.current, driven: { ...this.current.driven, [t]: i } };
    const r = za[t] ?? [], n = this.drivenCssValue(t, i);
    if (r.length === 0) {
      this.deps.root.style.setProperty(Is(t), n);
      return;
    }
    for (const a of r) {
      const o = this.views.get(a);
      if (!o) {
        this.log(`[pet] 参数 ${t} 的目标层 ${a} 不在本次合成计划里，已跳过`);
        continue;
      }
      o.spec.role === "animatable" && o.element.style.setProperty(Is(t), n);
    }
  }
  /**
   * 计算某个参数对应的 CSS 值（含单位与钳制）。
   *
   * @param param 参数
   * @param value 原始值
   * @returns CSS 值字符串
   */
  drivenCssValue(e, t) {
    const i = Number.isFinite(t) ? t : Ee[e];
    if (e === "tailAngle" || e === "earLAngle" || e === "earRAngle")
      return `${Math.min(30, Math.max(-30, i))}deg`;
    const r = Math.min(1, Math.max(0, i));
    return String(r);
  }
  /**
   * 写/替换动作样式文本。
   *
   * @param text 完整 CSS 文本（空串 = 清空）
   */
  setStyleText(e) {
    if (!this.styleElement) {
      const t = this.deps.doc.createElement("style");
      t.setAttribute("data-pet-motion", "1"), this.deps.root.appendChild(t), this.styleElement = t;
    }
    this.styleElement.textContent = e;
  }
  /**
   * 当前计划里是否有**可见**的独立脸层（不是"元素在不在"）。
   *
   * @returns 计划里含 `face` 层则为 true
   */
  hasFaceLayer() {
    return this.visibleLayerIds.has(Ot);
  }
  /**
   * 当前注入的动作规则（测试与调试面板用）。
   *
   * @returns 规则文本数组
   */
  get rules() {
    return this.currentRules;
  }
  /** 当前 `<style>` 文本（没有节点时为空串）。 */
  get styleText() {
    return this.styleElement?.textContent ?? "";
  }
  /** 交叉过渡时长（毫秒，已钳制）——供验收断言 CSS 与 JS 同源。 */
  get crossfadeMs() {
    return this.crossfade.durationMs;
  }
}
function Is(s) {
  return s === "tailAngle" ? "--pet-tail-angle" : s === "earLAngle" ? "--pet-ear-l-angle" : s === "earRAngle" ? "--pet-ear-r-angle" : s === "haloOpacity" ? "--pet-halo-opacity" : "--pet-gaze-x";
}
function Ya(s, e, t, i) {
  const r = s.createElement("div");
  r.setAttribute("class", "pet-layers"), r.dataset.compositeMode = t.mode, e.appendChild(r);
  const n = i ?? Va(t), a = /* @__PURE__ */ new Map();
  for (const o of t.layers) {
    const l = s.createElement("img");
    l.setAttribute("class", "pet-layer"), l.setAttribute("alt", ""), l.dataset.layer = o.spec.layerId, l.dataset.role = o.spec.role, l.style.setProperty("z-index", String(o.spec.z)), l.style.setProperty("opacity", String(o.spec.opacity)), l.style.setProperty("transform-origin", `${o.spec.pivot.u * 100}% ${o.spec.pivot.v * 100}%`);
    const c = hi(o.spec.rect, n);
    c && bi(l, c), r.appendChild(l), a.set(o.spec.layerId, { spec: o.spec, element: l });
  }
  return a;
}
const Ns = {
  tailAngle: { name: "--pet-tail-angle", unit: "deg", min: -30, max: 30 },
  earLAngle: { name: "--pet-ear-l-angle", unit: "deg", min: -30, max: 30 },
  earRAngle: { name: "--pet-ear-r-angle", unit: "deg", min: -30, max: 30 },
  haloOpacity: { name: "--pet-halo-opacity", unit: "", min: 0, max: 1 },
  gazeX: { name: "--pet-gaze-x", unit: "", min: -1, max: 1 }
};
class Ga {
  /**
   * 构造静态立牌表现层。
   *
   * @param dom DOM 引用
   * @param options 可选项（表情帧表、日志、初始表情、过渡参数、定时器）
   */
  constructor(e, t = {}) {
    if (this.prepared = /* @__PURE__ */ new Set(), this.planner = new pn(), this.retireHandle = null, this.visibleIndex = 0, this.current = tt, this.disposed = !1, !e || !Array.isArray(e.frames) || e.frames.length < 2 || !e.frames[0] || !e.frames[1])
      throw new TypeError("SpritePresentation 需要 frames[0] 与 frames[1]（双缓冲）");
    if (!e.layerHosts || !e.layerHosts.root)
      throw new TypeError("SpritePresentation 需要 layerHosts.root");
    this.frames = e.frames, this.root = e.layerHosts.root, this.geometry = e.geometry ?? T, this.expressionUrls = t.expressionUrls ?? {}, this.log = t.log ?? (() => {
    }), this.crossfade = Ut(t.crossfade), this.timer = t.timer ?? ye;
    const i = t.initialExpression ?? "neutral";
    this.current = { ...tt, expression: i }, this.root.dataset.expression = i, this.root.dataset.motion = "idle", this.frames[0].dataset.active = "true", this.frames[1].dataset.active = "false", this.writeCrossfadeVariables(), this.writeDriven(Ee);
  }
  /** 只读状态快照。 */
  get state() {
    return this.current;
  }
  /**
   * 应用一条指令。
   *
   * @param op 指令
   */
  apply(e) {
    if (this.disposed) return;
    if (e.kind === "expression") {
      this.applyExpression(e.id);
      return;
    }
    if (e.kind === "motion") {
      this.applyMotion(e);
      return;
    }
    const t = e.id, i = typeof e.value == "number" ? e.value : Ee[t];
    this.writeDriven({ ...this.current.driven, [t]: i });
  }
  /**
   * 预准备：把目标帧提前 `decode()` 掉，避免淡入时出现空白档。
   *
   * <p>失败只记日志不抛：缺一帧表情不该让桌宠黑屏（降级为"停在当前帧"）。</p>
   *
   * @param next 即将应用的指令
   */
  async prepare(e) {
    if (this.disposed || e.kind !== "expression") return;
    const t = this.expressionUrls[e.id];
    if (!(!t || this.prepared.has(t)))
      try {
        const i = new Image();
        i.decoding = "async", i.src = t, await i.decode(), this.prepared.add(t);
      } catch (i) {
        this.log(`[pet] 表情帧预解码失败: url=${t}, error=${String(i)}`);
      }
  }
  /** 释放：把宿主上的状态属性清干净（DOM 元素本身由 main.ts 决定去留）。 */
  dispose() {
    this.disposed = !0, this.clearRetire(), this.planner.cancel(), this.prepared.clear(), delete this.root.dataset.expression, delete this.root.dataset.motion;
  }
  /**
   * 切表情：把目标帧放进"另一张"缓冲再交叉淡入。
   *
   * <p><b>为什么旧帧要等淡入结束才撤：</b>两张帧是叠放的，若同时把旧帧压到透明，
   * 中途会出现"两张各半透明"的一瞬（窗口本身是透明的，读起来就是宠物忽然变淡）。
   * 这里让新帧在<b>上层</b>淡入、旧帧保持不透明垫在底下，淡入结束后旧帧才退场，
   * 于是全程不透明度都够，也不会白闪。</p>
   *
   * <p><b>连点怎么不堆积：</b>每次切换先 `clearRetire()` 撤掉上一段退场定时器，
   * 再用规划器的 token 作废旧过渡；等解码的异步回调落地前必须 `isCurrent()` 自查，
   * 否则会把已经换掉的帧重新点亮。</p>
   *
   * @param id 表情 id
   */
  applyExpression(e) {
    this.current = { ...this.current, expression: e }, this.root.dataset.expression = e;
    const t = this.expressionUrls[e];
    if (!t) {
      e !== "neutral" && this.log(`[pet] 表情 ${e} 没有运行时帧，保持当前画面`);
      return;
    }
    if (this.frames[this.visibleIndex].getAttribute("src") === t || this.planner.isTransitioning && this.frames[this.pendingIndex].getAttribute("src") === t) return;
    const i = this.visibleIndex, r = i === 0 ? 1 : 0, n = this.planner.plan(i, r, this.crossfade);
    this.clearRetire();
    const a = this.frames[n.toIndex];
    a.getAttribute("src") !== t && (a.src = t), a.hidden = !1;
    const o = () => {
      if (this.disposed || !this.planner.isCurrent(n.token)) return;
      const p = this.visibleIndex;
      this.visibleIndex = n.toIndex, a.dataset.fading = "in", a.dataset.active = "true", p !== n.toIndex && (this.frames[p].dataset.fading = "out"), this.retireHandle = this.timer.setTimeout(() => {
        this.retireHandle = null, !(this.disposed || !this.planner.complete(n.token)) && p !== this.visibleIndex && (this.frames[p].dataset.active = "false");
      }, n.durationMs);
    };
    if (a.complete && a.naturalWidth > 0) {
      o();
      return;
    }
    const l = () => {
      a.removeEventListener("load", l), a.removeEventListener("error", c), o();
    }, c = () => {
      a.removeEventListener("load", l), a.removeEventListener("error", c), this.planner.isCurrent(n.token) && (this.planner.cancel(), this.log(`[pet] 表情帧加载失败，保持当前画面: url=${t}`));
    };
    a.addEventListener("load", l, { once: !0 }), a.addEventListener("error", c, { once: !0 });
  }
  /** 撤掉尚未执行的"旧帧退场"定时器（新过渡开始时调用，保证同一时刻只有一段）。 */
  clearRetire() {
    this.retireHandle !== null && (this.timer.clearTimeout(this.retireHandle), this.retireHandle = null);
  }
  /** 把过渡时长与缓动写到宿主的 CSS 变量上（CSS 只负责用它，不自己定值）。 */
  writeCrossfadeVariables() {
    const e = this.root.style;
    e.setProperty(Pe.duration, `${this.crossfade.durationMs}ms`), e.setProperty(Pe.easing, this.crossfade.easing);
  }
  /** 当前正在淡入的帧下标（没有过渡时等于可见帧）。 */
  get pendingIndex() {
    return this.visibleIndex === 0 ? 1 : 0;
  }
  /**
   * 播动作：靠 `data-motion` + CSS 动画（纯合成器，不产生重排）。
   *
   * <p>同值属性不会重启 CSS 动画，所以先删属性、强制一次样式计算、再写回
   * （`void offsetWidth` 读布局即触发重算——这是重启动画的标式写法，代价仅一次）。</p>
   *
   * <p><b>`data-motion-loop`（M6-b）：</b>立牌档的循环与否只能靠 `data-*` 表达
   * （没有编译期 CSS 生成），CSS 用 `animation-iteration-count: infinite` 消费它。
   * 语义与分层档的 `op.loop` 完全一致：状态型持续动作才置 `'1'`。</p>
   *
   * @param op 动作指令
   */
  applyMotion(e) {
    const t = e.id;
    this.current = { ...this.current, motion: t }, delete this.root.dataset.motion, this.root.offsetWidth, this.root.dataset.motion = t, this.root.dataset.motionLoop = e.loop === !0 ? "1" : "0";
  }
  /**
   * 写参数驱动档（钳制后写 CSS 变量）。
   *
   * @param driven 待写入的参数
   */
  writeDriven(e) {
    this.current = { ...this.current, driven: e };
    const t = this.root.style;
    for (const i of Object.keys(Ns)) {
      const r = Ns[i], n = Number(e[i]), a = Number.isFinite(n) ? Math.min(r.max, Math.max(r.min, n)) : Ee[i];
      t.setProperty(r.name, `${a}${r.unit}`);
    }
  }
  /**
   * 当前立绘箱宽度（光晕等装饰层排版用，避免各自去读 DOM 尺寸）。
   *
   * @returns 立绘箱宽度（CSS px）
   */
  artWidth() {
    return this.geometry.artWidth;
  }
}
function Wa(s) {
  return new Ga(
    {
      frames: s.frames,
      layerHosts: { root: s.root },
      geometry: s.geometry
    },
    {
      expressionUrls: s.expressionUrls,
      log: s.log ?? (() => {
      }),
      initialExpression: s.initialExpression ?? tt.expression,
      crossfade: s.crossfade,
      timer: s.timer
    }
  );
}
function Ka(s, e) {
  const t = Wa(e);
  if (!Aa(s))
    return { presentation: t, mode: s.mode, views: /* @__PURE__ */ new Map() };
  const i = e.layerHost ?? e.root, r = Ya(e.doc, i, s, e.manifest.canvas);
  return { presentation: new Xa({
    doc: e.doc,
    root: e.root,
    views: r,
    manifest: e.manifest,
    catalog: e.catalog,
    plan: s,
    baseFallback: t,
    expressionUrls: e.expressionUrls,
    // 表情走贴片还是走整帧，数据在这里注入；缺省取生成物（与生产一致）
    faceTileUrls: e.faceTileUrls ?? Xt(s.density),
    crossfade: e.crossfade,
    timer: e.timer,
    power: e.power,
    reducedMotion: e.reducedMotion,
    log: e.log
  }), mode: s.mode, views: r };
}
const Ja = "data-posture", Qa = Object.freeze(["pet-action", "pet-layers"]), gi = "pet-pose", Za = "data-pose-frame";
[
  ...Qa
];
const As = 80, $t = 2400, Ae = Object.freeze({
  /** 超限帧自身的上限（ms）：再长就不像"入静"，像卡死。 */
  maxOverMs: 6e3,
  /** 用了豁免的片段总时长上限（ms）。 */
  maxClipTotalMs: 9e3,
  /** 只认片段第 0 帧（"动作开始前的静止等待"）。 */
  frameIndex: 0,
  /** 片段内 distinct frame id 的下限（= 门禁侧 distinct contentId 的运行时代理）。 */
  minDistinctFrames: 2
});
function eo(s, e, t) {
  return t !== Ae.frameIndex || s.length < Ae.minDistinctFrames || !((e[t] ?? 0) <= Ae.maxOverMs) || !(e.reduce((n, a) => n + (Number.isFinite(a) ? a : 0), 0) <= Ae.maxClipTotalMs) ? !1 : new Set(s).size >= Ae.minDistinctFrames;
}
const to = 0;
function so(s) {
  const e = [];
  s.facing !== -1 && s.facing !== 1 && e.push(`片段 ${s.id} 的 facing 必须是 -1 或 1，实际为 ${JSON.stringify(s.facing)}`);
  const t = Array.isArray(s.frames) ? s.frames : [], i = Array.isArray(s.frameMs) ? s.frameMs : [];
  if (t.length === 0)
    return e.push(`片段 ${s.id} 没有任何帧（空 clip 不是可播放内容）`), e;
  if (t.length !== i.length)
    return e.push(`片段 ${s.id} 的 frames(${t.length}) 与 frameMs(${i.length}) 不等长`), e;
  const r = t.length === 1;
  for (const [n, a] of i.entries()) {
    if (!Number.isFinite(a)) {
      e.push(`片段 ${s.id} 第 ${n} 帧时长不是有限数值：${String(a)}`);
      continue;
    }
    if (!(r && a === to) && (a < As || a > $t)) {
      if (a > $t && eo(t, i, n)) continue;
      e.push(
        `片段 ${s.id} 第 ${n} 帧时长 ${a}ms 不在 [${As}, ${$t}]（单帧静止姿态允许 0；多帧片段的 0 会让调度器空转）`
      );
    }
  }
  for (const [n, a] of t.entries())
    (typeof a != "string" || a.length === 0) && e.push(`片段 ${s.id} 第 ${n} 帧的 id 非法：${String(a)}`);
  return e;
}
class io {
  /**
   * 构造播放器。
   *
   * @param ports 时钟与回调
   */
  constructor(e) {
    this.clip = null, this.index = 0, this.handle = null, this.paused = !1, this.frameStartedAt = 0, this.remainingMs = 0, this.ports = e;
  }
  /** 是否在播放（有片段且未停止）。 */
  get isPlaying() {
    return this.clip !== null;
  }
  /** 是否暂停。 */
  get isPaused() {
    return this.paused;
  }
  /** 当前播放位置（`null` = 未播放）。 */
  get current() {
    if (this.clip === null) return null;
    const e = this.clip.frames[this.index];
    return e === void 0 ? null : { clipId: this.clip.id, frameIndex: this.index, frameId: e };
  }
  /**
   * 播放一个片段。
   *
   * @param clip 片段（时序不合法直接抛错，不静默放行）
   * @param startAtMs 起始时间轴位置（毫秒，相对片段起点；`0` = 从头播）
   * @throws {RangeError} 时序不合法
   */
  play(e, t = 0) {
    const i = so(e);
    if (i.length > 0)
      throw new RangeError(`[pet-poses] 无法播放：${i.join("；")}`);
    this.stopTimer(), this.clip = e, this.paused = !1, this.index = this.indexAt(Math.max(0, Number.isFinite(t) ? t : 0)), this.emitCurrentFrame();
  }
  /** 停止播放并清空位置。 */
  stop() {
    this.stopTimer(), this.clip = null, this.index = 0, this.paused = !1, this.remainingMs = 0, this.frameStartedAt = 0;
  }
  /** 暂停（拖拽开始）。已经暂停时不重复扣时间。 */
  pause() {
    if (this.clip === null || this.paused) return;
    const e = this.ports.now() - this.frameStartedAt;
    this.remainingMs = Math.max(0, this.remainingMs - e), this.stopTimer(), this.paused = !0;
  }
  /**
   * 恢复（拖拽结束）：按**剩余**时长继续，且**绝不推进帧、绝不上报收尾**。
   *
   * <p><b>为什么必须分三种情况（QA D-03 的根因）：</b>老实现在 `remainingMs <= 0` 时直接
   * `advance()`，于是"暂停期间剩余时间归零"与"自然播完"被当成同一件事。对单帧静止片段
   * （`frameMs = [0]`，`emitCurrentFrame` 把 `remainingMs` 置 0）来说，`pause → resume`
   * 就会走 `advance()` → 到末尾 → `onClipEnd('return-stand')` 被误触发：
   * 用户只是拖了一下宠物，姿态就提前结束了。暂停是**用户手势**，不是播放进度，
   * 让手势改变播放结果本身就是缺陷（`sit` 因为 `hold-last` 才侥幸无害）。</p>
   *
   * <p>三种情况：</p>
   * <ol>
   *   <li>当前帧时长 ≤ 0（静止帧，只会出现在单帧片段里）：恢复 = 原地不动，不排程、不推进；</li>
   *   <li>剩余 ≤ 0 但当前帧时长 > 0（整帧在暂停期间走完）：**从当前帧重开一个完整时长**，
   *       索引不变——宁可让这一帧多停一个 `frameMs`，也不让一次拖拽吃掉半帧；</li>
   *   <li>剩余 > 0：按剩余时长继续，不重算已流逝时间。</li>
   * </ol>
   */
  resume() {
    if (this.clip === null || !this.paused) return;
    this.paused = !1;
    const e = this.clip.frameMs[this.index] ?? 0;
    if (e <= 0) {
      this.remainingMs = e, this.handle = null;
      return;
    }
    const t = this.remainingMs > 0 ? this.remainingMs : e;
    this.remainingMs = t, this.frameStartedAt = this.ports.now(), this.scheduleCurrentFrame(t);
  }
  /**
   * 跳到指定帧（跨批切朝向时对齐相位用）。
   *
   * @param frameIndex 帧序号（越界会被夹到合法范围）
   */
  seek(e) {
    if (this.clip === null) return;
    const t = this.clip.frames.length - 1, i = Math.min(t, Math.max(0, Math.floor(Number.isFinite(e) ? e : 0)));
    this.stopTimer(), this.index = i, this.emitCurrentFrame();
  }
  /**
   * 按起始时间算出应落在第几帧。
   *
   * @param startAtMs 起始时间轴位置（毫秒）
   * @returns 帧序号
   */
  indexAt(e) {
    const t = this.clip;
    if (t === null) return 0;
    const i = t.frameMs.reduce((a, o) => a + (Number.isFinite(o) ? o : 0), 0), r = t.loop && i > 0 ? e % i : Math.min(e, i);
    let n = 0;
    for (let a = 0; a < t.frames.length; a += 1) {
      const o = t.frameMs[a] ?? 0;
      if (r < n + o || o <= 0) return a;
      n += o;
    }
    return t.frames.length - 1;
  }
  /** 上屏当前帧并按它的时长排下一次推进。 */
  emitCurrentFrame() {
    const e = this.clip;
    if (e === null) return;
    const t = e.frames[this.index];
    if (t === void 0) return;
    const i = e.frameMs[this.index] ?? 0;
    this.frameStartedAt = this.ports.now(), this.remainingMs = i, this.ports.onFrame(t, this.index), !this.paused && this.scheduleCurrentFrame(i);
  }
  /**
   * 排下一次推进。
   *
   * @param delayMs 延迟（`0` = 静止帧，**不排程**：排了就是空转）
   */
  scheduleCurrentFrame(e) {
    if (e <= 0) {
      this.handle = null;
      return;
    }
    this.handle = this.ports.schedule(() => {
      this.handle = null, this.advance();
    }, e);
  }
  /** 推进到下一帧（到末尾时按 `loop` / `onEnd` 收尾）。 */
  advance() {
    const e = this.clip;
    if (e === null || this.paused) return;
    const t = this.index + 1;
    if (t < e.frames.length) {
      this.index = t, this.emitCurrentFrame();
      return;
    }
    if (e.loop) {
      this.index = 0, this.emitCurrentFrame();
      return;
    }
    this.handle = null, e.onEnd === "return-stand" && this.ports.onClipEnd(e.id);
  }
  /** 取消排程（幂等）。 */
  stopTimer() {
    this.handle !== null && (this.ports.cancel(this.handle), this.handle = null);
  }
}
const pe = "stand";
class ro {
  /**
   * 构造控制器：建 `.pet-pose` 与其中唯一的 `<img>`，并写入初始站姿。
   *
   * @param options 依赖
   */
  constructor(e) {
    this.postureValue = pe, this.clip = null, this.frameIdValue = null, this.placedFrameId = null, this.sequenceFrameActive = !1, this.resumeAfterSequence = !1, this.pendingStand = !1, this.options = e;
    const t = e.facing ?? -1;
    if (t !== -1 && t !== 1)
      throw new TypeError(`[pet-poses] PoseController 的 facing 只能是 -1 或 1，实际为 ${JSON.stringify(t)}`);
    this.facingValue = t;
    const i = e.doc, r = i.createElement("div");
    r.setAttribute("class", gi), r.setAttribute("aria-hidden", "true");
    const n = i.createElement("img");
    n.setAttribute(Za, ""), n.setAttribute("alt", ""), n.setAttribute("draggable", "false"), n.hidden = !0, r.appendChild(n), e.host.appendChild(r), this.layer = r, this.image = n, this.player = new io({
      now: e.ports.now,
      schedule: e.ports.schedule,
      cancel: e.ports.cancel,
      onFrame: (a, o) => {
        this.handleFrame(a, o), e.ports.onFrame(a, o);
      },
      onClipEnd: (a) => {
        this.handleClipEnd(a), e.ports.onClipEnd(a);
      }
    }), this.writePosture(pe);
  }
  /** 当前姿态。 */
  get posture() {
    return this.postureValue;
  }
  /** 当前朝向（`-1` 左 / `1` 右）。 */
  get facing() {
    return this.facingValue;
  }
  /** 当前片段（`null` = 没有在放姿态；调试与断言用）。 */
  get clipId() {
    return this.clip === null ? null : this.clip.id;
  }
  /** 当前片段的朝向（`null` = 没有在放姿态；断言"没有回落到另一朝向"用）。 */
  get clipFacing() {
    return this.clip === null ? null : this.clip.facing;
  }
  /** 当前帧 id（`null` = 没有在放姿态）。 */
  get currentFrameId() {
    return this.frameIdValue;
  }
  /** 姿态层里 `<img>` 的数量（G-03 的观测量；恒为 1）。 */
  get poseImageCount() {
    if (this.image === null || this.layer === null) return 0;
    const e = this.layer.children;
    if (e == null) return 1;
    let t = 0;
    for (let i = 0; i < e.length; i += 1) {
      const r = e[i];
      r && typeof r.tagName == "string" && r.tagName.toLowerCase() === "img" && (t += 1);
    }
    return t;
  }
  /** 姿态层元素（调试与断言用）。 */
  get layerElement() {
    return this.layer;
  }
  /** 姿态图元素（调试与断言用）。 */
  get imageElement() {
    return this.image;
  }
  /** 是否处于播放中。 */
  get isPlaying() {
    return this.player.isPlaying;
  }
  /**
   * 切姿态（唯一入口）。
   *
   * <p>姿态是**派生量**（`postureOf(state)` 的结果），本方法只负责让它上屏；
   * 任何地方都不许绕过状态机直接写 `posture` 字段。</p>
   *
   * @param next 目标姿态
   */
  setPosture(e) {
    if (e === this.postureValue) return;
    if (e === pe) {
      this.beginStand("切回站姿");
      return;
    }
    if (!ai(this.options.poses, e)) {
      this.log(`姿态 ${e} 不可播（未登记 accepted 或缺帧），保持站姿`), this.leavePose(`姿态 ${e} 不可播`);
      return;
    }
    const t = _e(this.options.poses, e);
    if (t === null) {
      this.leavePose(`姿态 ${e} 没有批次`);
      return;
    }
    const i = this.pickClip(t);
    if (i === null) {
      this.leavePose(`姿态 ${e} 没有可播片段`);
      return;
    }
    this.writePosture(e), this.postureValue = e, this.pendingStand = !1, this.clip = i, this.stopBlink();
    try {
      this.player.play(i, 0);
    } catch (r) {
      this.log(`姿态 ${e} 播放失败：${r.message}`), this.leavePose(`姿态 ${e} 播放失败`);
    }
  }
  /**
   * 切朝向（T04：运行时多朝向接入的唯一入口）。
   *
   * <p><b>为什么需要它：</b>`facing` 之前是构造期常量、且 `main.ts` 构造时没传 ⇒ 姿态通道被
   * 硬编码为 `-1`。多朝向批次（`walk`/`run`/`jump` 的左右各一条 `cycle`/`once`）因此永远只能播
   * 左向那条。本方法把朝向变成可变状态，并在朝向真变时**重排播放**。</p>
   *
   * <p><b>四条硬性口径（每条都有用例）：</b></p>
   * <ol>
   *   <li>非法值抛 `TypeError`（与构造器同口径），不在选片段时才发现；</li>
   *   <li><b>朝向未变必须是 no-op</b>：重复 `setFacing(-1)` 不许重启播放（重启 = 相位跳回第 0 帧，
   *       走路会一顿一顿）；</li>
   *   <li>正在播姿态时用新朝向**重新 pickClip 并从第 0 帧重播**（相位不能跨朝向延续：
   *       左右两条 clip 的帧数与地面线可以不同，续相位会让角色踩空半拍）；</li>
   *   <li>新朝向**没有片段** ⇒ 走既有 `leavePose('没有可播片段')` 降级到站姿，
   *       <b>绝不回落到另一朝向</b>（拿反朝向的片段上屏比不播更糟：角色会突然翻转）。</li>
   * </ol>
   *
   * <p><b>切片 3 追加的第 5 条（修"朝向一变就把猫踢起来"）：</b>单朝向批（`sit`/`lie`/`sleep`，
   * 整批只有一条朝向的片段）在朝向变化时**什么都不做**——不 `leavePose`、也不重播。
   * 旧行为是"重新 pickClip 失败 ⇒ leavePose"，于是用户只是把光标移到另一边，
   * 正趴着的猫就被赶起来了；而重播 `lie` 的 `enter` 又会把"趴下动画"重放一遍，
   * 同样不是用户想要的。这两件事都不是"朝向变化"该造成的，所以单朝向批取 **no-op**。</p>
   *
   * <p>注意 `leavePose` 只由**朝向敏感批**触发（第 4 条），它清掉的是"这一朝向没有片段"这一事实；
   * 单朝向批永远走不到那里，所以不会误清 `pendingStand`。</p>
   *
   * @param next 目标朝向（`-1` 左 / `1` 右）
   * @throws {TypeError} `next` 不是 `-1` / `1`
   */
  setFacing(e) {
    if (e !== -1 && e !== 1)
      throw new TypeError(`[pet-poses] PoseController.setFacing 只能是 -1 或 1，实际为 ${JSON.stringify(e)}`);
    if (e === this.facingValue) return;
    if (this.facingValue = e, this.postureValue === pe) {
      this.log(`朝向 → ${e}（当前是站姿，无需重播）`);
      return;
    }
    const t = _e(this.options.poses, this.postureValue);
    if (t === null) {
      this.leavePose(`姿态 ${this.postureValue} 没有批次`);
      return;
    }
    if (!li(t)) {
      this.log(`朝向 → ${e}：${this.postureValue} 是单朝向批，保持当前片段（不重播、不镜像）`);
      return;
    }
    const i = this.pickClip(t);
    if (i === null) {
      this.leavePose(`姿态 ${this.postureValue} 朝向 ${e} 没有可播片段`);
      return;
    }
    this.clip = i, this.placedFrameId = null;
    try {
      this.player.play(i, 0), this.log(`朝向 → ${e}：重播 ${i.id}@${i.facing}`);
    } catch (r) {
      this.log(`朝向 ${e} 重播失败：${r.message}`), this.leavePose(`朝向 ${e} 重播失败`);
    }
  }
  /** 暂停当前片段（拖拽中途；姿态保持不变）。 */
  pause() {
    this.player.pause();
  }
  /** 恢复当前片段（拖拽松手）。 */
  resume() {
    this.player.resume();
  }
  /** 停止播放并回到站姿（销毁/降级用）。 */
  reset() {
    this.leavePose("reset");
  }
  /**
   * 让序列把某一帧**临时画到姿态层**（`SequenceProtagonistPort` 的唯一实现）。
   *
   * <p><b>它守的三条（每条都有单测）：</b></p>
   * <ol>
   *   <li><b>不动姿态主状态</b>：`posture` / `facing` 一个字都不写，`player` 不启动、
   *       `clip` 不动。姿态的唯一主人仍是 {@link setPosture} / {@link setFacing}，
   *       所以"序列演完姿态错乱"在结构上不可能发生；</li>
   *   <li><b>像素只走同一条落点公式</b>：换图与 {@link handleFrame} 共用 `image.src` +
   *       {@link applyBox}，序列自己**绝不**写主角的 `img.src`（单写者纪律）；</li>
   *   <li><b>收尾干净</b>：显形靠 `.pet-pose` 的**行内** `display`，由
   *       {@link clearSequenceFrame} 撤掉行内值，画面随即回到"由 `data-posture` 说了算"。</li>
   * </ol>
   *
   * <p><b>必须破例的地方（写清理由）：</b>姿态层平时由 CSS 规则
   * `#pet-root[data-posture='stand'] .pet-pose { display: none }` 藏起来，"站姿时画一帧坐姿"
   * 就必然被这条规则吃掉。不许改 `pet.css`（本批文件边界），也不许改 `data-posture`
   * （那正是"唯一主人"要守的东西），所以只能在**本层**写行内 `display`——
   * 行内样式胜过作者样式表，且它只影响这一层、只在这段序列期间存在。</p>
   *
   * @param frameId 帧 id（`pet-poses.json` 里任意批次的帧）
   * @returns 是否真的画上去了（`false` = 拒绝，且已记日志，调用方不许当成功）
   */
  showFrame(e) {
    if (typeof e != "string" || e.length === 0)
      return this.log(`序列请求的姿态帧 id 非法：${JSON.stringify(e)}`), !1;
    if (this.pendingStand)
      return this.log(`起身链进行中，拒绝序列借用画面（帧 ${e}）`), !1;
    this.player.isPlaying && (this.player.pause(), this.resumeAfterSequence = !0);
    const t = this.findFrame(e);
    if (t === null)
      return this.log(`序列引用了不存在的姿态帧 ${e}（保持原画面）`), !1;
    const i = t.frame.files[this.options.density] ?? t.frame.files["1x"];
    return this.image.src = i.url, this.image.hidden = !1, this.frameIdValue = e, this.placedFrameId = null, this.setLayerDisplayOverride(!0), this.applyBox(t.batch, t.frame, 0), this.sequenceFrameActive = !0, !0;
  }
  /**
   * 收干净序列借用的画面（`SequenceProtagonistPort.clear` 的实现）。
   *
   * <p><b>幂等</b>：没借过就什么都不做；连调两次与调一次完全相同。它**只**撤行内显示与图，
   * 不碰 `posture` / `facing` / `pendingStand` / `clip` —— 于是"序列结束"与"姿态结束"
   * 是两件互不干扰的事，谁也不会替对方收尾。</p>
   */
  clearSequenceFrame() {
    this.sequenceFrameActive && (this.sequenceFrameActive = !1, this.image.hidden = !0, this.frameIdValue = null, this.placedFrameId = null, this.setLayerDisplayOverride(!1), this.resumeAfterSequence && (this.resumeAfterSequence = !1, this.clip !== null && this.postureValue !== pe && this.player.resume()));
  }
  /** 序列是否正借用着姿态层（排障与后门断言用）。 */
  get isSequenceFrameActive() {
    return this.sequenceFrameActive;
  }
  /**
   * 写/撤 `.pet-pose` 的行内 `display`（**序列借画面时唯一破例的写入面**）。
   *
   * @param visible `true` = 强制显示；`false` = 撤掉行内值，交还给 CSS
   */
  setLayerDisplayOverride(e) {
    const t = this.layer.style;
    if (!(t === void 0 || typeof t.setProperty != "function")) {
      if (e) {
        t.setProperty("display", "block");
        return;
      }
      if (typeof t.removeProperty == "function") {
        t.removeProperty("display");
        return;
      }
      t.setProperty("display", "");
    }
  }
  /**
   * 按帧 id 在全部批次里找一帧（帧 id 在当前美术资产里是全局唯一的）。
   *
   * @param frameId 帧 id
   * @returns 批次与帧；找不到时 null
   */
  findFrame(e) {
    for (const t of Object.values(this.options.poses.batches)) {
      const i = ps(t, e);
      if (i !== null) return { batch: t, frame: i };
    }
    return null;
  }
  /**
   * 起身/离场：**有 `exit` 片段就先播它**，否则直接回站姿（旧行为）。
   *
   * <p>这条链是切片 3 的 T04：`lie` 有 `exit`（3 帧 × 120 ms，`onEnd:'return-stand'`），
   * 而切片 2 的 `setPosture('stand')` 是"立刻站姿、没有先起身"，于是趴着的猫会瞬间站起来。
   * 现在改成"先播 exit、播完由 `handleClipEnd` 的 `return-stand` 分支收尾"，状态机自洽。</p>
   *
   * <p><b>幂等门 `pendingStand`</b>：`syncPosture()` 每 250 ms 重算一次，起身期间
   * `posture` 仍是 `'lie'` 而 `desired` 已是 `'stand'` ⇒ 本方法会被反复调用。
   * 没有这道门就会出现"一帧内连播两次 exit"。</p>
   *
   * <p><b>`sleep` 没有 `exit`</b>（美术未交付过渡）⇒ 走旧路径硬切站姿：这是登记在案的已知视觉缺陷，
   * 不是漏实现（设计 §4.2(3) 与 §10 的补资产清单都写了）。</p>
   *
   * @param reason 原因（日志用）
   */
  beginStand(e) {
    if (this.pendingStand) {
      this.log(`起身已在进行（${e}），不重复触发 exit`);
      return;
    }
    const t = this.postureValue === pe ? null : _e(this.options.poses, this.postureValue), i = t === null ? null : this.clipFor(t, "exit");
    if (i === null) {
      this.leavePose(e);
      return;
    }
    this.pendingStand = !0, this.clip = i, this.placedFrameId = null;
    try {
      this.player.play(i, 0), this.log(`起身：先播 ${i.id}@${i.facing}（${e}）`);
    } catch (r) {
      this.log(`起身片段播放失败：${r.message}`), this.leavePose(`${e}（exit 播放失败）`);
    }
  }
  /**
   * 收尾：停播放器、藏图、回站姿、重启眨眼。
   *
   * @param reason 原因（日志用）
   */
  leavePose(e) {
    this.player.stop(), this.pendingStand = !1, this.clip = null, this.frameIdValue = null, this.placedFrameId = null, this.image.hidden = !0, this.writePosture(pe), this.postureValue = pe, this.startBlink(), this.log(`离开姿态：${e}`);
  }
  /**
   * 选片段：按 `hold` / `cycle` / `once` / `enter` 顺序找**当前朝向**的片段。
   *
   * <p>与旧实现的差别只有一处、但是关键的一处：旧实现的 `clipOf` 是 `find(clip.id === id)`，
   * 在多朝向批次（`walk`/`run` 的 `cycle` 左右各一条）里会静默拿到左向那条。
   * 现在按 `(id, facing)` 双键定位；该朝向下四个 id 都没有片段就返回 null
   * （由调用方走"没有可播片段"的降级路径），**不再退回"取第一条"**——
   * 拿反朝向的片段上屏比不播更糟（角色会突然翻转）。</p>
   *
   * <p><b>唯一例外：整批单朝向时允许回退到那条唯一朝向</b>（设计 §4.3 落地项 2）。
   * 单朝向静态批（`sit`/`lie`/`sleep`）全仓只有 `facing:-1` 一条片段，而运行时朝向可能已经是
   * `1`（光标在右侧）——此时若严格按朝向找就永远找不到 ⇒ 光标一移到右边，猫连坐都不坐了。
   * 回退有**可判定的前提**（本批出现过的朝向集合大小 === 1），所以它不是旧那种"取第一条"的
   * 静默猜测：多朝向批（`walk`/`run`/`jump`）缺某一向就是不可播，绝不猜。</p>
   *
   * <p><b>绝不镜像</b>：单朝向批缺右向时用左向**原样**播，任何 `scaleX(-1)` 式镜像都在 G-P12 判红。</p>
   *
   * @param batch 批次
   * @returns 片段；当前朝向没有可用片段（且不是单朝向批）时 null
   */
  pickClip(e) {
    for (const i of ["hold", "cycle", "once", "enter"]) {
      const r = this.clipFor(e, i);
      if (r !== null) return r;
    }
    const t = e.clips.map((i) => `${i.id}@${i.facing}`).join("/");
    return t.length > 0 && this.log(
      `姿态 ${e.posture} 没有朝向 ${this.facingValue} 的片段（现有：${t}），不回落到其它朝向`
    ), null;
  }
  /**
   * 按片段 id 取**当前朝向**的片段；整批单朝向时回退到那条唯一朝向。
   *
   * <p>`pickClip` 与起身链（`exit`）共用这一处，避免"主选择器有回退、起身链没有"这种两套策略
   * ——那会让 `lie` 在朝向 `1` 下永远起不来（`exit` 只有 `facing:-1`）。</p>
   *
   * @param batch 批次
   * @param id 片段 id
   * @returns 片段；当前朝向没有该 id 的片段（且不是单朝向批）时 null
   */
  clipFor(e, t) {
    const i = cs(e, t, this.facingValue);
    if (i !== null) return i;
    const r = Kn(e);
    if (r === null) return null;
    const n = cs(e, t, r);
    return n !== null && r !== this.facingValue && this.log(
      `姿态 ${e.posture} 是单朝向批（只有 ${r}），朝向 ${this.facingValue} 原样播该片段（不镜像）`
    ), n;
  }
  /**
   * 上屏一帧：只改 `src`（G-03），并把姿态盒写进 CSS 变量。
   *
   * @param frameId 帧 id
   * @param index 帧序号（日志与排障用）
   */
  handleFrame(e, t) {
    const i = _e(this.options.poses, this.postureValue);
    if (i === null) return;
    const r = ps(i, e);
    if (r === null) {
      this.log(`姿态 ${this.postureValue} 的片段引用了不存在的帧 ${e}`);
      return;
    }
    const n = r.files[this.options.density] ?? r.files["1x"];
    this.image.src = n.url, this.image.hidden = !1, this.frameIdValue = e, this.applyBox(i, r, t);
  }
  /**
   * 写姿态盒（只在换帧时写一次，避免每帧重复触发布局）。
   *
   * @param batch 批次
   * @param frame 帧
   * @param index 帧序号（日志用）
   */
  applyBox(e, t, i) {
    if (typeof this.options.boxOf != "function" || this.placedFrameId === t.id) return;
    const r = this.options.boxOf(e, t);
    if (r === null) {
      this.log(`姿态 ${this.postureValue} 第 ${i} 帧算不出姿态盒，保持上一帧位置`);
      return;
    }
    const n = this.layer.style;
    n === void 0 || typeof n.setProperty != "function" || (n.setProperty("left", `${r.left}px`), n.setProperty("top", `${r.top}px`), n.setProperty("width", `${r.width}px`), n.setProperty("height", `${r.height}px`), this.placedFrameId = t.id);
  }
  /**
   * 一次性片段播完（`once` 的 `jump`、`exit` 的 `lie` 起身）。
   *
   * <p>`onEnd === 'return-stand'` 的片段播完 ⇒ `leavePose`：它同时把 `pendingStand` 复位，
   * 于是"起身"这一轮真正结束（姿态回 `stand`、`.pet-pose` 图隐藏、眨眼重启）。
   * 这正是切片 3 起身链的收尾：`exit` 片段在 adapter 侧就带 `onEnd:'return-stand'`，
   * 缺的只是"谁能选中它"（`beginStand`）。</p>
   *
   * @param clipId 片段 id
   */
  handleClipEnd(e) {
    const t = this.clip;
    t === null || t.id !== e || t.onEnd === "return-stand" && this.leavePose(`片段 ${e} 播完（return-stand）`);
  }
  /**
   * 写 `data-posture`（唯一写入点）。
   *
   * @param posture 姿态
   */
  writePosture(e) {
    this.options.root.setAttribute(Ja, e);
  }
  /** 停眨眼（姿态态不眨眼：G-02）。 */
  stopBlink() {
    const e = this.options.blink;
    e != null && e.isRunning && e.stop();
  }
  /** 重启眨眼（回到站姿）。 */
  startBlink() {
    const e = this.options.blink;
    e != null && (e.isRunning || e.start());
  }
  /**
   * 写日志（缺省静默）。
   *
   * @param message 日志
   */
  log(e) {
    const t = this.options.log;
    typeof t == "function" && t(`[pet-pose] ${e}`);
  }
}
function no(s, e, t = T) {
  const i = Ne(t), r = s.nativeToCss;
  return {
    x: i.x + e.xNative * r,
    y: i.y + e.yNative * r
  };
}
function ao(s, e) {
  return {
    width: s.canvas.width * e.masterToCss,
    height: s.canvas.height * e.masterToCss
  };
}
function oo(s, e, t, i, r = T) {
  const n = no(t, i, r), a = s.bodyAnchor.byFacing[e.facing === 1 ? "1" : "-1"], o = ao(s, t);
  return {
    left: n.x - a.x * t.nativeToCss,
    top: n.y - a.y * t.nativeToCss,
    width: o.width,
    height: o.height
  };
}
const lo = {
  visible: !0,
  focused: !1,
  dragging: !1,
  reducedMotion: !1,
  hidden: !1
};
function Ts(s) {
  return !s || s.visible !== !0 ? "off" : s.hidden === !0 ? "low" : s.dragging === !0 || s.focused === !0 ? "interactive" : "idle";
}
class co {
  /**
   * 构造策略。
   *
   * @param initial 初始输入（缺省按默认值）
   */
  constructor(e = {}) {
    this.listeners = /* @__PURE__ */ new Set(), this.input = { ...lo, ...e }, this.currentPower = Ts(this.input);
  }
  /** 当前档位。 */
  get power() {
    return this.currentPower;
  }
  /** 当前输入的只读快照。 */
  get snapshot() {
    return this.input;
  }
  /**
   * 更新输入并重算档位。
   *
   * @param patch 需要覆盖的字段
   * @returns 重算后的档位
   */
  update(e) {
    this.input = { ...this.input, ...e };
    const t = Ts(this.input);
    if (t !== this.currentPower) {
      this.currentPower = t;
      for (const i of this.listeners)
        try {
          i(t);
        } catch (r) {
          console.warn(`[pet] 功耗订阅者异常: ${String(r)}`);
        }
    }
    return this.currentPower;
  }
  /**
   * 订阅档位变化。
   *
   * @param listener 回调
   * @returns 取消订阅
   */
  onPower(e) {
    return typeof e != "function" ? () => {
    } : (this.listeners.add(e), () => this.listeners.delete(e));
  }
  /** 释放全部订阅。 */
  dispose() {
    this.listeners.clear();
  }
}
const _t = {
  /** 呼吸（与光晕同周期、相位锁定）。 */
  breathMs: 3600,
  /** 摇摆。 */
  swayMs: 5200,
  /** 呆毛（与身体反相）。 */
  ahogeMs: 2600
}, po = {
  interactive: 1,
  idle: 1,
  low: 2,
  off: 1
}, Ke = {
  breath: "--pet-breath-ms",
  sway: "--pet-sway-ms",
  ahoge: "--pet-ahoge-ms",
  motion: "--pet-motion-ms"
};
function uo(s) {
  const e = po[s] ?? 1;
  return {
    breathMs: Math.round(_t.breathMs * e),
    swayMs: Math.round(_t.swayMs * e),
    ahogeMs: Math.round(_t.ahogeMs * e),
    playState: s === "off" ? "paused" : "running"
  };
}
function fo(s) {
  const t = Zs[s]?.motionMs;
  return typeof t == "number" && t > 0 ? t : 480;
}
function ho(s, e) {
  const t = uo(e), i = s.style;
  return i.setProperty(Ke.breath, `${t.breathMs}ms`), i.setProperty(Ke.sway, `${t.swayMs}ms`), i.setProperty(Ke.ahoge, `${t.ahogeMs}ms`), s.dataset.power = e, t;
}
function bo(s, e) {
  const t = fo(e);
  return s.style.setProperty(Ke.motion, `${t}ms`), t;
}
const go = "(prefers-reduced-motion: reduce)";
function yo(s) {
  if (typeof s != "function") return !1;
  try {
    const e = s(go);
    return !!e && e.matches === !0;
  } catch {
    return !1;
  }
}
function mo(s, e) {
  return yi(s, "debug");
}
function yi(s, e) {
  if (typeof s != "string" || s.length === 0) return !1;
  const t = s.startsWith("?") ? s.slice(1) : s, r = new URLSearchParams(t).get(e);
  return r === null ? !1 : r === "1" || r.toLowerCase() === "true";
}
const wo = [
  { id: "eyeLeft", u: 0.4, v: 0.19 },
  { id: "eyeRight", u: 0.6, v: 0.19 },
  { id: "tailRoot", u: 0.78, v: 0.62 },
  { id: "ahogeRoot", u: 0.52, v: 0.08 }
];
function xo(s) {
  return yi(s, "calibrate");
}
function ks(s) {
  if (!Number.isFinite(s)) return 0;
  const e = Math.min(1, Math.max(0, s));
  return Math.round(e * 1e4) / 1e4;
}
function Lt(s) {
  return { id: s.id, u: ks(s.u), v: ks(s.v) };
}
function vo(s) {
  const e = s.map((t) => Lt(t));
  return `${JSON.stringify({ version: 1, coordinate: "normalized", anchors: e }, null, 2)}
`;
}
function $o(s, e, t, i = wo) {
  const r = s.createElement("div");
  r.className = "pet-calibrate";
  const n = s.createElement("div");
  n.className = "pet-calibrate__grid";
  const a = s.createElement("pre");
  a.className = "pet-calibrate__output";
  const o = i.map((f) => Lt(f)), l = /* @__PURE__ */ new Map(), c = [], p = () => {
    a.textContent = vo(o);
  }, u = (f, g) => {
    const y = Xi(t, f.u, f.v);
    g.style.left = `${y.x}px`, g.style.top = `${y.y}px`;
  };
  for (const f of o) {
    const g = s.createElement("div");
    g.className = "pet-calibrate__anchor", g.dataset.anchor = f.id, g.title = `${f.id}: u=${f.u}, v=${f.v}`;
    const y = s.createElement("span");
    y.className = "pet-calibrate__label", y.textContent = f.id, g.appendChild(y), u(f, g);
    const w = (m) => {
      const x = Vs(t, m.clientX, m.clientY), h = o.findIndex((d) => d.id === f.id);
      h < 0 || (o[h] = Lt({ id: f.id, u: x.u, v: x.v }), u(o[h], g), g.title = `${f.id}: u=${o[h].u}, v=${o[h].v}`, p());
    };
    g.addEventListener("pointerdown", (m) => {
      if (m.button !== 0) return;
      m.stopPropagation(), g.setPointerCapture(m.pointerId);
      const x = () => {
        g.removeEventListener("pointermove", w), g.removeEventListener("pointerup", x);
      };
      g.addEventListener("pointermove", w), g.addEventListener("pointerup", x), c.push(x);
    }), g.addEventListener("pointerdown", (m) => m.stopPropagation()), l.set(f.id, g), r.appendChild(g);
  }
  return p(), r.append(n, a), e.appendChild(r), e.dataset.calibrate = "1", () => {
    for (const f of c)
      try {
        f();
      } catch {
      }
    c.length = 0, l.clear(), r.remove(), delete e.dataset.calibrate;
  };
}
const _o = 0.62, Eo = 14, So = 2, Mo = 0.55;
function Io(s, e) {
  const t = s.style;
  t.setProperty("--pet-halo-w", `${(_o * 100).toFixed(2)}%`), t.setProperty("--pet-halo-h", `${Eo}px`), t.setProperty("--pet-halo-bottom", `${So}px`), t.setProperty("--pet-halo-opacity", String(Mo)), t.setProperty("--pet-halo-art-w", `${e.artWidth}px`);
}
function No(s, e, t) {
  const i = e.querySelector(".pet-halo"), r = i ?? s.createElement("div");
  return i || (r.className = "pet-halo", r.setAttribute("aria-hidden", "true"), Io(r, t), e.insertBefore(r, e.firstChild)), r;
}
const Os = 3e3;
class Ao {
  /**
   * 构造控制器。
   *
   * @param host 宿主元素（真实 DOM 元素或测试替身）
   * @param options 可选项（定时器 / 淡出时长）
   */
  constructor(e, t = {}) {
    if (this.handle = null, this.visibleValue = !1, this.disposed = !1, !e || typeof e != "object" || !e.dataset)
      throw new TypeError("HintBar 需要一个带 dataset 的宿主元素");
    this.host = e, this.timer = t.timer ?? To;
    const i = Number(t.fadeAfterMs ?? Os);
    this.fadeAfterMs = Number.isFinite(i) ? i : Os, this.host.dataset.visible = "0";
  }
  /** 当前是否可见。 */
  get isVisible() {
    return this.visibleValue;
  }
  /** 自动淡出时长（毫秒；调试面板与测试用）。 */
  get fadeAfterMsValue() {
    return this.fadeAfterMs;
  }
  /**
   * 设置文案（只在真的变化时写 DOM，避免每帧触发排版）。
   *
   * @param text 新文案（单行小字，调用方负责压短）
   */
  setText(e) {
    if (this.disposed) return;
    const t = typeof e == "string" ? e : "";
    this.host.textContent !== t && (this.host.textContent = t);
  }
  /**
   * 显示并（重新）开始淡出倒计时。
   *
   * <p>这是"有交互"的唯一入口：鼠标进入、按下、拖动、点击都调它。</p>
   */
  show() {
    this.disposed || (this.visibleValue = !0, this.host.dataset.visible = "1", this.restart());
  }
  /**
   * 立即隐藏（清掉倒计时）。
   */
  hide() {
    this.disposed || (this.clearTimer(), this.visibleValue = !1, this.host.dataset.visible = "0");
  }
  /**
   * 记一次交互：显示并重新计时（{@link HintBar.show} 的语义别名，调用点更可读）。
   */
  poke() {
    this.show();
  }
  /** 释放：清定时器并保持隐藏（页面卸载时调用）。 */
  dispose() {
    this.clearTimer(), this.disposed = !0, this.visibleValue = !1, this.host.dataset.visible = "0";
  }
  /** 重新开始倒计时。 */
  restart() {
    this.clearTimer(), this.fadeAfterMs > 0 && (this.handle = this.timer.setTimeout(() => {
      this.handle = null, this.visibleValue = !1, this.host.dataset.visible = "0";
    }, this.fadeAfterMs));
  }
  /** 清掉倒计时句柄。 */
  clearTimer() {
    this.handle !== null && (this.timer.clearTimeout(this.handle), this.handle = null);
  }
}
const To = {
  setTimeout(s, e) {
    return globalThis.setTimeout(s, e);
  },
  clearTimeout(s) {
    globalThis.clearTimeout(s);
  }
}, Ps = 4200, ko = 9e3, Fs = 1200, Oo = 3200, Po = 0.6, Fo = "data-motion-rest";
function Et(s) {
  return Number.isFinite(s) ? s < 0 ? 0 : s > 1 ? 1 : s : 0.5;
}
function Ro(s) {
  const e = Math.round(Ps + Et(s()) * (ko - Ps)), i = Et(s()) < Po ? Math.round(Fs + Et(s()) * (Oo - Fs)) : 0;
  return { activeMs: e, restMs: i };
}
class Co {
  /**
   * 构造节奏器。
   *
   * @param onRest 进入/退出停顿的回调
   * @param rng 随机源
   * @param timer 定时器端口
   */
  constructor(e, t, i) {
    if (this.handle = null, this.running = !1, this.resting = !1, typeof e != "function") throw new TypeError("MotionPacer 需要 onRest 回调");
    if (typeof t != "function") throw new TypeError("MotionPacer 需要 rng");
    if (!i || typeof i.setTimeout != "function" || typeof i.clearTimeout != "function")
      throw new TypeError("MotionPacer 需要合法的定时器端口");
    this.onRest = e, this.rng = t, this.timer = i;
  }
  /** 是否在运行。 */
  get isRunning() {
    return this.running;
  }
  /** 当前是否在停顿。 */
  get isResting() {
    return this.resting;
  }
  /** 启动（重复调用无副作用）。 */
  start() {
    this.running || (this.running = !0, this.scheduleActive());
  }
  /** 停止并回到"在动"状态（窗口隐藏、减少动态时调用）。 */
  stop() {
    this.running = !1, this.clearHandle(), this.resting && (this.resting = !1, this.onRest(!1));
  }
  /** 排下一个"动"的周期。 */
  scheduleActive() {
    const e = Ro(this.rng);
    this.handle = this.timer.setTimeout(() => {
      if (this.handle = null, !!this.running) {
        if (e.restMs <= 0) {
          this.scheduleActive();
          return;
        }
        this.resting = !0, this.onRest(!0), this.handle = this.timer.setTimeout(() => {
          this.handle = null, this.running && (this.resting = !1, this.onRest(!1), this.scheduleActive());
        }, e.restMs);
      }
    }, e.activeMs);
  }
  /** 清掉待执行的定时器。 */
  clearHandle() {
    this.handle !== null && (this.timer.clearTimeout(this.handle), this.handle = null);
  }
}
const V = mo(window.location.search), Lo = xo(window.location.search), qe = yo(
  typeof window.matchMedia == "function" ? (s) => window.matchMedia(s) : null
), De = typeof window < "u" && window.devicePixelRatio >= 2 ? "2x" : "1x", Fe = $r(Z, window.location.search), Rs = wr(
  typeof window < "u" && Number.isFinite(window.devicePixelRatio) ? window.devicePixelRatio : 1,
  Fe
), mi = di("neutral", De), qo = di("neutral", De === "2x" ? "1x" : "2x"), Do = ga(De), wi = Qn(
  typeof window < "u" && Number.isFinite(window.devicePixelRatio) ? window.devicePixelRatio : 1
);
function jo() {
  return {
    get isRunning() {
      return W?.isRunning === !0;
    },
    stop: () => {
      W?.stop();
    },
    start: () => {
      qe || (z?.power ?? "idle") !== "off" && W?.start();
    }
  };
}
const be = new fa();
let it = null, ve = null, rt = !1, xi = "body", vi = 0, Re = null, qt = null, Me = null, Dt = null, Yt = null, W = null, de = null, E = null, me = null, z = null, J = null, nt = null, St = 0, Ce = null, Mt = 0, It = null, N = null, ge = null, $i = null, K = null, fe = null, at = -1;
const _i = "拖动移动 · 点击互动 · 右键菜单";
let Gt = null;
function re() {
  return Gt ?? window.petAPI ?? null;
}
function jt(s) {
  tr({ root: J, art: N, badge: $i }, s);
}
function Vo(s = _i) {
  K && (K.setText(s), K.poke());
}
function Ie(s) {
  return Dt ? (s.kind === "motion" && J && bo(J, s.id), Dt.dispatch(s)) : "rejected";
}
function Cs(s) {
  const e = [];
  for (const t of s)
    Me?.prepare(t), e.push(Ie(t));
  return e;
}
const Bo = "pet:motion-intent", Ls = 600, Ho = Xo;
class Uo {
  constructor() {
    this.modeValue = "off", this.reasonValue = null, this.behaviorValue = null, this.hidden = !1, this.dragging = !1, this.followEnabled = !1, this.roamEnabled = !1, this.lastMotionAt = Number.NEGATIVE_INFINITY, this.sequencePlaying = !1, this.postureMode = null;
  }
  /** 当前模式（dev 后门与排障用）。 */
  get mode() {
    return this.modeValue;
  }
  /** 最近一次受理的原因。 */
  get reason() {
    return this.reasonValue;
  }
  /** 是否被本地策略暂停（隐藏 / 拖拽）。 */
  get isSuspended() {
    return this.hidden || this.dragging;
  }
  /** 偏好原样透出（冒烟断言用；渲染层不解释它们）。 */
  get prefs() {
    return { follow: this.followEnabled, roam: this.roamEnabled };
  }
  /**
   * 姿态同步后跟进：把"当前姿态"翻成运动意图（§5 注释 2 / P-M15）。
   *
   * <p>`sleepy` → `lie`、`sleeping` → `sleep`（以及 `sit` / `jump`）派生完就必须下发
   * `requestMode('off', 'idle-chain')`：**睡着了还在自主移动**是这一片最刺眼的缺陷
   * （主进程不知道姿态，它只会按 lastIntent 继续走）。</p>
   *
   * <p>幂等由 `applyMotionPolicy` 的 `previous` 记账保证：只在"该 off 而当前不是 off"
   * 时发一条，250ms 的行为拍不会把 IPC 打满。</p>
   *
   * @param posture 当前姿态（`controller.posture`，即 `postureOf` 的产物、可能已降级）
   */
  syncMotionPolicy(e) {
    this.postureMode = ia(e, this, this.postureMode);
  }
  /** 窗口是否隐藏（隐藏 => 渲染侧 0 采样、0 发送）。 */
  get isHidden() {
    return this.hidden;
  }
  /**
   * 收一条运动事实。
   *
   * <p>**隐藏 / 拖拽时直接返回**：这两种情形下位置写入权都不在 `locomotion`，
   * 处理运动事实只会产生"姿态动了但窗口没动"的假象（正是 §7.1 禁止的原地滑行）。</p>
   *
   * @param fact 运动事实（已归一）
   */
  onMotion(e) {
    if (this.hidden || this.dragging) return;
    const t = E;
    if (!t) return;
    this.lastMotionAt = Date.now(), e.phase !== "moving" || e.gait === "none" ? t.handle("move-end", { gait: "none", reason: e.phase }) : t.handle(t.isMoving ? "move-gait" : "move-start", {
      gait: e.gait,
      reason: e.phase
    }), ie("motion"), this.applyFacingIfMoving(e.facing);
  }
  /**
   * 请求切换运动模式（`pet:motion-intent`）。
   *
   * <p><b>六道本地闸门</b>，**都不发 IPC**（0 发送，§8.3）：</p>
   * <ol>
   *   <li>窗口隐藏 ⇒ 直接拒绝（渲染层侧的"0 发送"；隐藏时的 0 采样由主进程
   *       `motion.setSuspended('hidden')` 保证，那是 S4 的判据）；</li>
   *   <li>用户要求减少动态（`prefers-reduced-motion`）⇒ **不下发任何"开启"请求**
   *       （U-M4 的裁决：默认不动，由主进程偏好决定；渲染层只读不改）；</li>
   *   <li>偏好没开（`follow` / `roam`）⇒ 不下发对应模式（渲染层只是"请求方"，
   *       不是"决定方"）；</li>
   *   <li>序列播放中 ⇒ 拒绝任何"开启"请求（§5 第 3 级：序列的打断优先级高于自主移动，
   *       播"过来—抱起—放回"时窗口一起平移会把角色从怀里甩出去）；</li>
   *   <li>行为态自己不许动（困倦 / 睡着 / 趴着 / 被拖）⇒ 拒绝任何"开启"请求；</li>
   *   <li>与上一次受理的 `(mode, reason, behavior)` 相同 ⇒ 幂等早退，不重复发。</li>
   * </ol>
   *
   * @param mode 目标模式
   * @param reason 原因
   * @param behaviorHint 行为态（省略时按行为状态机的当前状态派生）。只有
   *   {@link syncRestMotion} 会显式传入——它要上报的是**刚刚推出的那个状态**
   * @returns 是否已受理（`false` 不代表出错，代表"被本地策略拦下"）
   */
  requestMode(e, t, i) {
    if (e !== "off" && e !== "follow" && e !== "roam") return !1;
    if (this.hidden)
      return V && console.debug(`[pet] 运动意图 ${e}：窗口隐藏，0 发送`), !1;
    if (e !== "off" && qe)
      return V && console.debug(`[pet] 运动意图 ${e}：prefers-reduced-motion，不下发开启请求`), !1;
    if (e === "follow" && !this.followEnabled || e === "roam" && !this.roamEnabled) return !1;
    if (e !== "off" && this.sequencePlaying)
      return V && console.debug(`[pet] 运动意图 ${e}：序列播放中，不下发开启请求`), !1;
    if (e !== "off" && !zt(E === null ? null : E.state))
      return V && console.debug(`[pet] 运动意图 ${e}：行为态「${E === null ? "null" : E.state}」不许动，拒绝`), !1;
    const r = typeof i == "string" && i.length > 0 ? i : Ct(E?.state ?? null);
    if (this.modeValue === e && this.reasonValue === t && this.behaviorValue === r) return !0;
    const n = re(), a = n?.motionIntent;
    if (typeof a != "function")
      return console.debug(`[pet] ${Bo} 桥未就绪：渲染层无法下发 ${e}（${t}）`), !1;
    this.modeValue = e, this.reasonValue = t, this.behaviorValue = r;
    const o = { mode: e, reason: t, behavior: r };
    return a.call(n, o).then((l) => {
      l.ok === !1 && console.debug(`[pet] 运动意图 ${e} 被拒：${l.error ?? "未说明原因"}`);
    }).catch((l) => {
      console.debug(`[pet] 运动意图 ${e} 发送失败：${String(l)}`);
    }), !0;
  }
  /**
   * 朝向只在走/跑时写入（§7.1 第二条，G-M7）。
   *
   * @param facing 主进程算好的朝向
   * @returns 是否真的写了（姿态不是走/跑时恒为 `false`）
   */
  applyFacingIfMoving(e) {
    const t = fe;
    return t ? ra(t.posture, e, Ho) : !1;
  }
  /**
   * 可见性变化（`document.hidden` / `pet:command{type:'visible'}`）。
   *
   * @param hidden 是否隐藏
   */
  setHidden(e) {
    this.hidden !== e && (this.hidden = e, e && (this.lastMotionAt = Number.NEGATIVE_INFINITY, E?.handle("move-end", { gait: "none", reason: "hidden" }), ie("motion:hidden")));
  }
  /**
   * 拖拽开始/结束（位置写入权交接，§5.1 第 2 级）。
   *
   * @param dragging 是否在拖
   */
  setDragging(e) {
    this.dragging !== e && (this.dragging = e, e && (E?.handle("move-end", { gait: "none", reason: "drag" }), this.lastMotionAt = Number.NEGATIVE_INFINITY));
  }
  /**
   * 偏好变化（`pet:command{type:'prefs'}`）⇒ **重新评估并下发运动意图**。
   *
   * <p>这一条是"用户开了自由漫游、猫纹丝不动"的直接修复点：偏好本身由主进程落盘并广播，
   * 渲染层**只读**，但"据此请求哪个模式"只能在这里做——否则开关开了等于没开。</p>
   *
   * <p>决策逻辑在 {@link decidePrefsMotion}（纯函数、可单测），这里只做三件接线活：</p>
   * <ol>
   *   <li>先记下开关（`undefined` = 本条没带该字段，保持原值）；</li>
   *   <li>若结论是"要动、但得先站起来"，调 {@link PetBehaviorStateMachine.resumeFromRest}
   *       并立刻 `syncPosture`（否则有一拍"状态已 idle、姿态还坐着"的缝）；</li>
   *   <li>下发（`off` 也发一条：主进程需要知道"用户把开关关了"）。</li>
   * </ol>
   *
   * @param follow 跟随开关（`undefined` = 本条没带，保持原值）
   * @param roam 漫游开关（同上）
   */
  onPrefs(e, t) {
    typeof e == "boolean" && (this.followEnabled = e), typeof t == "boolean" && (this.roamEnabled = t), E?.setMotionPrefs(this.followEnabled, this.roamEnabled);
    const i = E === null ? null : E.state, r = ci(this.followEnabled, this.roamEnabled, i);
    r.resumeFromRest && E !== null && E.resumeFromRest() && ie("prefs:resume"), this.requestMode(r.mode, "prefs");
  }
  /**
   * 休息态进出双向同步（行为拍驱动，§5：睡着必须停、醒来必须恢复）。
   *
   * <p>判据与决策全在 {@link PetBehaviorStateMachine.syncRestMotion}（纯逻辑、可单测），
   * 这里只做两件事：①隐藏时**不进**（隐藏态 0 发送，§8.3）；②把结论打到日志里，
   * 真机上"为什么它不动/为什么它还在动"必须能一眼查到。</p>
   *
   * <p><b>为什么挂在 250ms 的行为拍上而不是姿态变化事件上</b>：真机回归现场是
   * "猫在用户打开漫游之前就已经是 `lie`，随后进入 `sleeping` 时 `mode` 仍是 `roam`，
   * 一路睡姿平移"。姿态早就变了、行为态才刚变，只挂姿态事件就会整夜漏掉。
   * 行为拍每秒 4 次、只在状态真的变化时下发一条，代价可忽略。</p>
   */
  syncRestMotion() {
    if (this.hidden || this.dragging) return;
    const e = E;
    if (e === null) return;
    const t = e.syncRestMotion(this.followEnabled, this.roamEnabled, this);
    t !== null && V && console.debug(
      `[pet] 休息态同步：${t.from} → ${t.to} ⇒ ${t.mode}（behavior=${t.behavior}）`
    );
  }
  /**
   * 序列开始/结束（§5 第 3 级：序列播放期间不许发起自主移动）。
   *
   * @param playing 是否在播
   */
  setSequencePlaying(e) {
    this.sequencePlaying !== e && (this.sequencePlaying = e, e || this.onPrefs(void 0, void 0));
  }
  /**
   * 运动看门狗（由行为拍驱动，§7 的自愈兜底）。
   *
   * <p>"姿态还写着在走，但主进程已经不再报位移"有两条成因：①主进程的 `move-end` 丢了；
   * ②姿态资产缺失导致 `postureOf` 降级成 `stand`（此时状态仍是 walk/run，画面站着却
   * 以为自己在走）。两种都必须收尾，否则就留下"原地滑行"的幽灵状态。</p>
   *
   * @param now 当前时刻（毫秒，与 `Date.now()` 同一时间轴）
   */
  watchdog(e) {
    if (this.hidden || this.dragging) return;
    const t = E;
    !t || !t.isMoving || Number.isFinite(e) && (e - this.lastMotionAt <= Ls || (console.debug(`[pet] 运动事实超过 ${Ls}ms 未更新，自愈回站姿`), t.handle("move-end", { gait: "none", reason: "stale" }), ie("motion:stale"), this.requestMode("off", "interaction")));
  }
}
const L = new Uo();
function zo(s) {
  const e = s.phase, t = s.gait, i = s.facing;
  if (e !== "moving" && e !== "arrived" && e !== "aborted")
    return console.debug(`[pet] 运动指令的 phase 非法：${JSON.stringify(e)}`), null;
  if (t !== "none" && t !== "walk" && t !== "run")
    return console.debug(`[pet] 运动指令的 gait 非法：${JSON.stringify(t)}`), null;
  if (i !== -1 && i !== 1)
    return console.debug(`[pet] 运动指令的 facing 非法：${JSON.stringify(i)}`), null;
  const r = s.pos, n = r !== void 0 && Number.isFinite(r.x) ? r.x : 0, a = r !== void 0 && Number.isFinite(r.y) ? r.y : 0;
  return {
    phase: e,
    gait: t,
    facing: i,
    speedDipPerSec: Number.isFinite(s.speedDipPerSec) ? Number(s.speedDipPerSec) : 0,
    pos: { x: n, y: a },
    displayId: Number.isFinite(s.displayId) ? Number(s.displayId) : 0
  };
}
function ie(s) {
  const e = fe, t = E;
  if (!e || !t) return;
  L.syncMotionPolicy(e.posture);
  const i = t.state;
  if (i === "drag") {
    e.pause();
    return;
  }
  const r = ua(i, ue, at);
  if (r !== e.posture) {
    V && console.debug(`[pet] 姿态 ${e.posture} → ${r}（${s}: ${i}）`), e.setPosture(r);
    return;
  }
  e.resume();
}
function Xo(s) {
  if (s !== -1 && s !== 1)
    throw new TypeError(`[pet] 朝向只能是 -1 或 1，实际为 ${JSON.stringify(s)}`);
  return at = s, fe?.setFacing(s), at;
}
function ct(s, e) {
  if (s.length === 0) return dn(`${e}: 无指令`);
  const t = E ? E.snapshot() : null, i = Cs(s), r = rs(i);
  if (r.ok)
    return { ...r, outcomes: i, rolledBack: !1, message: `${e}: ${r.applied} 条已生效` };
  const n = E ? E.restore(t, `入态指令未落地(${e})`) : !1;
  if (console.warn(
    `[pet] 入态指令未落地: label=${e} applied=${r.applied} queued=${r.queued} rejected=${r.rejected} 回滚=${n}`
  ), E) {
    const a = rs(Cs(E.repairOps()));
    a.ok || console.error(`[pet] 失败修复也未能落地: applied=${a.applied} rejected=${a.rejected}`);
  }
  return {
    ok: !1,
    outcomes: i,
    applied: r.applied,
    queued: r.queued,
    rejected: r.rejected,
    rolledBack: n,
    message: `${e}: ${r.rejected} 条被拒/${r.queued} 条排队${n ? "，行为已回滚并重新对齐画面" : ""}`
  };
}
function Yo(s) {
  const e = Oe.find((t) => t === s);
  return e ? (Ie({
    kind: "expression",
    id: e,
    layer: "base",
    // **优先级必须是 0（M6-b 第四轮）**：base 的 expression 槽是"回落目标"，
    // 不是"抢占指令"。给它优先级 1 会永久压死优先级 0 的眨眼
    // （规则表：低优先级 + 活动记录永不到期 → reject），
    // 于是调试徽标点几下表情切换之后，桌宠就再也不眨眼了——和本轮修的缺陷同一类。
    priority: 0,
    fadeMs: 0,
    reason: "api:setExpression"
  }), !0) : (console.warn(`[pet] 未知表情，已忽略: name=${s}`), !1);
}
function Go() {
  return Me?.state.expression ?? "neutral";
}
function Wo(s) {
  Ce = s, !St && (St = requestAnimationFrame(() => {
    St = 0;
    const e = Ce;
    Ce = null, e && re()?.moveDrag(e);
  }));
}
function Te(s) {
  for (const e of s) {
    if (e.type === "tap") {
      const t = { profile: xi, holdMs: Math.max(0, Date.now() - vi) };
      ct(E ? E.handle("tap", t) : Ko(), "gesture:tap"), ie("gesture:tap"), K?.poke();
      continue;
    }
    if (e.type === "drag-start") {
      Jo(e.pointerId);
      continue;
    }
    if (e.type === "drag-move") {
      it && Wo(it);
      continue;
    }
    Qo(e.pointerId);
  }
}
function Ko() {
  return Yt?.route({ type: "play", motion: "tap", reason: "pointer:tap" }) ?? [
    { kind: "motion", id: "tap", layer: "base", priority: 1, durationMs: 480, fadeMs: 0, reason: "pointer:tap" },
    { kind: "expression", id: "happy", layer: "transient", priority: 1, durationMs: 480, fadeMs: 0, reason: "pointer:tap:expression" }
  ];
}
function Jo(s) {
  const e = re();
  if (!rt) {
    rt = !0, z?.update({ dragging: !0 }), N?.classList.add("is-dragging"), E && ct(E.handle("drag-start"), "gesture:drag-start"), L.setDragging(!0), ie("gesture:drag-start");
    try {
      N?.setPointerCapture(s);
    } catch {
    }
    e?.startDrag(ve ?? void 0);
  }
}
function Qo(s) {
  if (!rt) return;
  rt = !1, z?.update({ dragging: !1 }), N?.classList.remove("is-dragging"), E && ct(E.handle("drag-end"), "gesture:drag-end"), L.setDragging(!1), ie("gesture:drag-end");
  try {
    N?.hasPointerCapture(s) && N.releasePointerCapture(s);
  } catch {
  }
  const e = Ce;
  Ce = null, e && re()?.moveDrag(e), re()?.endDrag();
}
function Zo(s) {
  if (!N) return;
  const e = document.createElement("div");
  e.className = "pet-art-error", e.textContent = `立绘加载失败：${s}`, N.append(e), console.warn(`[pet] 立绘加载失败: url=${mi}, density=${De}, detail=${s}`);
}
async function el() {
  const s = nt;
  if (!s) return;
  const e = s[0], t = await Sa(e, {
    primaryUrl: mi,
    fallbackUrl: qo,
    markLabel: "pet-art"
  });
  if (t.ok) {
    e.hidden = !1, V && console.debug(
      `[pet] 默认帧上屏: url=${t.url} 密度=${De} 耗时=${t.elapsedMs.toFixed(1)}ms${t.usedFallback ? "（已降级到另一档密度）" : ""}`
    );
    return;
  }
  Zo(t.error ?? (t.timedOut ? "decode 超时" : "未知错误"));
}
function tl() {
  const s = document.getElementById("pet-root");
  if (!s) return;
  J = s, s.dataset.debug = V ? "1" : "0";
  const e = document.createElement("div");
  e.className = "pet-stage";
  const t = document.createElement("div");
  t.className = "pet-motion";
  const i = document.createElement("div");
  i.className = "pet-sway", N = document.createElement("div"), N.className = "pet-art", N.setAttribute("role", "img"), N.setAttribute("aria-label", "LX 桌宠"), No(document, N, T), ge = document.createElement("div"), ge.className = "pet-action";
  const r = document.createElement("img");
  r.className = "pet-art-frame", r.alt = "", r.decoding = "async", r.draggable = !1, r.hidden = !0;
  const n = document.createElement("img");
  if (n.className = "pet-art-frame", n.alt = "", n.decoding = "async", n.draggable = !1, n.hidden = !0, nt = [r, n], ge.append(r, n), N.append(ge), V) {
    const a = document.createElement("span");
    a.className = "pet-badge", a.textContent = "穿透中", a.title = "点击循环切表情（手动验收用）", a.addEventListener("click", (o) => {
      o.stopPropagation();
      const l = Oe.findIndex((p) => p === Go()), c = Oe[(l + 1) % Oe.length];
      Yo(c);
    }), $i = a, N.append(a);
  }
  if (i.appendChild(N), t.appendChild(i), e.appendChild(t), s.replaceChildren(e), V) {
    const a = document.createElement("span");
    a.className = "pet-hint", a.textContent = _i, s.append(a), K = new Ao(a, { timer: ye });
  }
  el();
}
const sl = "play_cloud";
let Ge = null, ke = null;
function il(s) {
  ke !== null && window.clearTimeout(ke);
  const e = () => {
    if (ke = null, s.isPlaying()) {
      ke = window.setTimeout(e, 250);
      return;
    }
    L.setSequencePlaying(!1);
  };
  ke = window.setTimeout(e, 250);
}
function Nt(s) {
  ge && (ge.style.display = s ? "none" : "");
}
function rl() {
  if (Ge !== null) return Ge;
  const s = J;
  return s ? (Ge = Promise.all([Promise.resolve().then(() => Rl), Promise.resolve().then(() => ql)]).then(
    ([e, t]) => {
      const i = e.PET_SEQUENCES, r = {};
      for (const p of i.layers)
        p.kind !== "pose-frames" && (r[p.id] = new t.DomSequenceLayer({
          doc: document,
          host: s,
          layerId: p.id,
          density: wi,
          log: (u) => console.debug(u)
        }));
      const n = new t.SequenceDirector({
        sequences: i,
        clock: { now: () => Date.now() },
        layers: r,
        // 主角层的像素只经这条窄接口上屏（单写者纪律）。姿态主状态一个字都不改。
        protagonist: {
          showFrame: (p) => {
            fe?.showFrame(p);
          },
          clear: () => {
            fe?.clearSequenceFrame();
          }
        },
        // 主角/手掌层与坐姿姿态层同一个落点公式 ⇒ 必须用同一份对齐点。
        // 形状桥接：`pet-poses.json` 的 `align` 是美术契约 `AlignContract`
        // （`{xNative, yNative, xSource}`），序列侧要的是 native 域的 `SequencePoint`（`{x, y}`）。
        // 这里**只做字段改名、不做任何数值推导**：`xNative` / `yNative` 就是对齐点本身，
        // 若在此处引入换算（乘 stageToCss、翻半张画布之类）就会与 `.pet-pose` 的落点分叉，
        // 表现是"序列期间角色横跳几个像素"。换算只许留在 `alignedLayerBoxOf` 一处。
        align: { x: ue.align.xNative, y: ue.align.yNative },
        // cloud_react 的步只给 dy，不给绝对坐标；基准取美术 play_cloud 第 0 步的静止位置
        // （`companionCenterX=1080, companionFootY=1454`，gif-v1 manifest 原文），不自己编坐标。
        base: { centerX: 1080, footY: 1454 },
        onSceneEnd: (p, u) => {
          console.debug(`[pet] 场景 ${p} 结束：${u}`), Nt(!1);
        },
        log: (p) => console.debug(p)
      });
      let a = 0;
      const o = () => {
        n.tick(Date.now()), a = n.isPlaying ? window.requestAnimationFrame(o) : 0;
      }, l = () => {
        a !== 0 && window.cancelAnimationFrame(a), a = 0;
      }, c = {
        play: (p) => {
          const u = n.play(p);
          return Nt(!0), l(), a = window.requestAnimationFrame(o), u;
        },
        stop: () => {
          l(), n.stop(), Nt(!1);
        },
        snapshot: () => n.snapshot(),
        scenes: () => e.sceneIdsOf(i),
        isPlaying: () => n.isPlaying
      };
      return window.addEventListener("pagehide", () => {
        l(), n.stop();
      }), c;
    }
  ), Ge) : Promise.resolve(null);
}
function nl() {
  return rl().then((s) => {
    if (s === null) {
      console.debug("[pet] 序列运行时未就绪（没有 #pet-root），双击播放被跳过");
      return;
    }
    if (s.isPlaying()) {
      console.debug("[pet] 序列已在播放，双击不再重入");
      return;
    }
    try {
      const e = s.play(sl);
      L.setSequencePlaying(!0), L.requestMode("off", "interaction"), il(s), console.debug(`[pet] 双击播放 ${e.sceneId}：${e.steps} 步 / ${e.durationMs} ms`);
    } catch (e) {
      console.warn(`[pet] 双击播放失败：${e.message}`);
    }
  }), !0;
}
function al() {
  Ie({
    kind: "expression",
    id: "neutral",
    layer: "base",
    priority: 0,
    fadeMs: 0,
    reason: "boot:base"
  }), Ie({ kind: "motion", id: "idle", layer: "base", priority: 0, loop: !0, reason: "boot:idle" }), Vo();
}
function ol() {
  N && (window.addEventListener(
    "mousemove",
    (s) => {
      const e = { x: Math.round(s.screenX), y: Math.round(s.screenY) };
      if (Mt !== 0) {
        It = e;
        return;
      }
      re()?.hoverHint(e), Mt = requestAnimationFrame(() => {
        Mt = 0;
        const t = It;
        It = null, t && re()?.hoverHint(t);
      });
    },
    { passive: !0 }
  ), N.addEventListener("pointerdown", (s) => {
    if (s.button !== 0 || !(Re?.test(s.clientX, s.clientY) ?? !1)) return;
    s.currentTarget instanceof HTMLElement && (ve = { cursorX: Math.round(s.screenX), cursorY: Math.round(s.screenY) }, it = ve);
    const e = Vs(T, s.clientX, s.clientY);
    xi = Er(e.u, e.v, Fe), vi = Date.now(), K?.poke(), Te(be.press({ pointerId: s.pointerId, x: s.clientX, y: s.clientY }));
  }), window.addEventListener(
    "pointermove",
    (s) => {
      it = { cursorX: Math.round(s.screenX), cursorY: Math.round(s.screenY) }, Te(
        be.move({
          pointerId: s.pointerId,
          x: s.clientX,
          y: s.clientY,
          buttons: s.buttons
        })
      );
    },
    { passive: !0 }
  ), window.addEventListener("pointerup", (s) => {
    Te(be.release(s.pointerId)), ve = null;
  }), window.addEventListener("pointercancel", (s) => {
    Te(be.cancel(s.pointerId)), ve = null;
  }), N.addEventListener("lostpointercapture", (s) => {
    Te(be.cancel(s.pointerId)), ve = null;
  }), N.addEventListener("pointerenter", () => K?.poke()), N.addEventListener("dblclick", (s) => {
    (Re?.test(s.clientX, s.clientY) ?? !1) && (s.preventDefault(), K?.poke(), nl());
  }), N.addEventListener("contextmenu", (s) => {
    s.preventDefault(), (Re?.test(s.clientX, s.clientY) ?? !1) && (K?.poke(), re()?.openContextMenu());
  }));
}
function ll() {
  const s = re();
  s && s.onCommand((e) => {
    if (e.type === "hit-state") {
      qt?.reconcileFromMain(e.hit === !0), jt(e.hit === !0);
      return;
    }
    if (e.type === "ready") {
      qt?.reconcileFromMain(e.clickThrough !== !0), jt(e.clickThrough !== !0), z?.update({ visible: e.visible !== !1 }), L.setHidden(e.visible === !1);
      return;
    }
    if (e.type === "visible") {
      z?.update({ visible: e.visible === !0 }), L.setHidden(e.visible === !1), V && console.debug(`[pet] 可见性变化: visible=${e.visible === !0}`);
      return;
    }
    if (e.type === "motion") {
      const i = zo(e);
      i !== null && L.onMotion(i);
      return;
    }
    if (e.type === "prefs") {
      const i = e.prefs ?? {}, r = typeof e.follow == "boolean" ? e.follow : i.follow, n = typeof e.roam == "boolean" ? e.roam : i.roam;
      V && console.debug(`[pet] 偏好广播：follow=${String(r)} roam=${String(n)}`), L.onPrefs(r, n);
      return;
    }
    const t = Yt?.route(e) ?? [];
    for (const i of t)
      Me?.prepare(i), Ie(i);
  });
}
function cl() {
  const s = Yi(T), e = document.documentElement.style;
  for (const [t, i] of Object.entries(s))
    e.setProperty(t, i);
}
function pl() {
  const s = document.getElementById("pet-root");
  if (!s || !nt) return;
  const e = nt, t = Na({
    manifest: Fe,
    requested: yr(Fe),
    density: Rs
  }), i = {
    doc: document,
    root: s,
    // 层栈挂到动作宿主 `.pet-action` 上：它与压平帧同框（同一 2:3 画布、零标定），
    // 且动作位移时层栈与帧一起动——不会出现"帧跳了、层没跳"的错位。
    layerHost: ge ?? N ?? void 0,
    frames: e,
    geometry: T,
    catalog: Ht,
    expressionUrls: Do,
    // 脸层贴片（`pet-face-tiles.json` 的生成物视图）：layered 下表情走这里，只换脸不动身体。
    // 与上面的整帧表是两套数据，别混——整帧 URL 塞进子矩形层会被 object-fit:fill 压扁。
    faceTileUrls: Xt(Rs),
    manifest: Fe,
    // 交叉过渡：时长/缓动只有一个来源（crossfade.ts 的常量），CSS 通过变量消费
    crossfade: { durationMs: ei, easing: ti },
    timer: ye,
    initialExpression: "neutral",
    power: () => z?.power ?? "idle",
    reducedMotion: () => qe,
    log: (a) => console.debug(a)
  }, r = Ka(t, i);
  Me = r.presentation, r.views, V && console.debug(
    `[pet] 合成模式=${t.mode} 层数=${t.layers.length} 理由=${t.fallbackReason || "-"} 密度=${t.density}`
  );
  const n = () => E?.isSleeping === !0 ? !0 : Me?.state.expression === "yawn";
  Dt = new Or(Me, {
    log: (a) => console.debug(a),
    isSleeping: n
  }), Yt = new on({ log: (a) => console.debug(a) }), E = new ca(
    { now: () => Date.now(), rng: () => Math.random() },
    { log: (a) => console.debug(a) }
  ), (L.prefs.follow || L.prefs.roam) && L.onPrefs(void 0, void 0), W = new zr(
    (a) => Ie(a),
    // 随机源显式注入（设计文档 §9.4 纪律 9）：测试里换成固定序列即可断言分布
    () => Math.random(),
    n,
    ye,
    // 半闭帧是否可用：真源是生成的贴片清单（`pet-face-tiles.json` 的 degraded）。
    // 未交付时眨眼退化成两态，绝不回落 `sleepy`（§5.2 第 3 条）。
    () => !$a("blinkHalf")
  ), qe || (W.start(), de = new Co(
    (a) => {
      J && J.setAttribute(Fo, a ? "1" : "0");
    },
    () => Math.random(),
    ye
  ), de.start()), s && N && (fe = new ro({
    doc: document,
    root: s,
    host: s,
    poses: ue,
    density: wi,
    ports: {
      now: () => Date.now(),
      schedule: (a, o) => window.setTimeout(a, o),
      cancel: (a) => window.clearTimeout(a),
      onFrame: () => {
      },
      onClipEnd: () => {
      }
    },
    // 唯一的位置来源：placement 的纯函数（切姿态不改窗口位置，C6）
    boxOf: (a, o) => oo(a, o, ue.scale, ue.align, T),
    blink: jo(),
    // T04：朝向显式传入（之前这里没有这个键 ⇒ 姿态通道被硬编码为 -1）。
    // 生产态 `petFacing` 恒为 -1（漫游未做，D8），与切片 1 逐字节相同。
    facing: at,
    log: (a) => console.debug(a)
  })), ie("boot"), me = window.setInterval(() => {
    E && (ct(E.tick(), "behavior:tick"), ie("behavior:tick"), L.syncRestMotion(), L.watchdog(Date.now()));
  }, 250);
}
function dl() {
  z = new co({ visible: !0, hidden: document.hidden === !0 });
  const s = () => {
    if (!J || !z) return;
    const e = ho(J, z.power);
    z.power === "off" ? (W?.stop(), de?.stop()) : qe || (W && !W.isRunning && W.start(), de && !de.isRunning && de.start()), V && console.debug(`[pet] 功耗档位=${z.power} 呼吸=${e.breathMs}ms 播放=${e.playState}`);
  };
  z.onPower(s), s(), document.addEventListener("visibilitychange", () => {
    z?.update({ hidden: document.hidden === !0 }), L.setHidden(document.hidden === !0);
  });
}
function ul() {
  cl(), Re = new Bs(T), V && (qt = new Zi(Re, {
    onHitChange: (s) => {
      console.debug(`[pet] 命中诊断（本地视角，不参与决策）: ${s ? "在立绘上" : "离开立绘"}`);
    }
  })), tl(), pl(), al(), dl(), ol(), ll(), jt(!1), Lo && J && $o(document, J, T), window.addEventListener("pagehide", () => {
    me !== null && (window.clearInterval(me), me = null), W?.stop(), de?.stop(), fe?.reset(), K?.dispose(), be.reset();
  });
}
function fl() {
  me !== null && (window.clearInterval(me), me = null), W?.stop(), de?.stop(), fe?.reset(), K?.dispose(), be.reset(), Gt = null;
}
function jl(s) {
  let e = document.getElementById("pet-root");
  return e || (e = document.createElement("div"), e.id = "pet-root", s.rootElement.appendChild(e)), Gt = Ji(s), ul(), fl;
}
const hl = 1, bl = "scripts/build-pet-sequences.mjs", gl = "plugins/desktop-pet/art/supplemental/gif-v1", yl = { stageToCss: 0.15234375 }, ml = { width: 1280, height: 1536 }, wl = [{ id: "protagonist", kind: "sequence-frames", canvas: { width: 1024, height: 1536 }, sourceCanvas: { width: 1024, height: 1536 }, anchor: { x: 474, y: 1454 } }, { id: "companion", kind: "sequence-frames", canvas: { width: 400, height: 400 }, sourceCanvas: { width: 512, height: 512 }, anchor: { x: 256, y: 470 }, grip: { x: 256, y: 333 } }, { id: "hands", kind: "sequence-frames", canvas: { width: 1024, height: 1536 }, sourceCanvas: { width: 1024, height: 1536 }, anchor: { x: 474, y: 1454 } }], xl = { cloud_react: { loop: !0, onEnd: null, steps: [{ ms: 1e3, frames: { companion: "neutral" }, companionDy: 0 }, { ms: 80, frames: { companion: "neutral" }, companionDy: -4 }, { ms: 80, frames: { companion: "neutral" }, companionDy: -9 }, { ms: 160, frames: { companion: "happy" }, companionDy: -14 }, { ms: 80, frames: { companion: "happy" }, companionDy: -9 }, { ms: 80, frames: { companion: "happy" }, companionDy: -4 }, { ms: 700, frames: { companion: "happy" }, companionDy: 0 }, { ms: 1e3, frames: { companion: "neutral" }, companionDy: 0 }] }, play_cloud: { loop: !0, onEnd: null, steps: [{ ms: 700, frames: { protagonist: "sit_neutral", companion: "neutral" }, companionCenterX: 1080, companionFootY: 1454, phase: "approach" }, { ms: 160, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 1010, companionFootY: 1444, phase: "approach" }, { ms: 120, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 930, companionFootY: 1418, phase: "approach" }, { ms: 120, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 850, companionFootY: 1454, phase: "approach" }, { ms: 120, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 770, companionFootY: 1420, phase: "approach" }, { ms: 140, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 690, companionFootY: 1370, phase: "contact" }, { ms: 140, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 600, companionFootY: 1260, phase: "contact" }, { ms: 420, frames: { protagonist: "sit_hug", companion: "neutral", hands: "hug" }, companionCenterX: 475, companionFootY: 1147, phase: "contact" }, { ms: 650, frames: { protagonist: "sit_hug", companion: "happy", hands: "hug" }, companionCenterX: 475, companionFootY: 1147, phase: "response" }, { ms: 160, frames: { protagonist: "sit_hug", companion: "happy", hands: "hug" }, companionCenterX: 475, companionFootY: 1141, phase: "response" }, { ms: 650, frames: { protagonist: "sit_hug", companion: "happy", hands: "hug" }, companionCenterX: 475, companionFootY: 1147, phase: "response" }, { ms: 160, frames: { protagonist: "sit_welcome", companion: "happy" }, companionCenterX: 600, companionFootY: 1260, phase: "end" }, { ms: 160, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 770, companionFootY: 1400, phase: "end" }, { ms: 160, frames: { protagonist: "sit_welcome", companion: "neutral" }, companionCenterX: 930, companionFootY: 1454, phase: "end" }, { ms: 1e3, frames: { protagonist: "sit_neutral", companion: "neutral" }, companionCenterX: 1080, companionFootY: 1454, phase: "end" }] } }, vl = { "cloud_react/neutral@1x.webp": { layer: "companion", slot: "neutral", width: 61, height: 61, bytes: 1522, sha256: "bcfdbc8dde4a4943bcb4c4767de40fbb0438875e56acc3b5a29851ac71450cbe", format: "webp-lossless", url: "lxa://pet-sequences/cloud_react/neutral@1x.webp" }, "cloud_react/neutral@2x.webp": { layer: "companion", slot: "neutral", width: 122, height: 122, bytes: 3860, sha256: "3be9a6c61e90368883e152a21bb19a20815adbe5a4531470a3928bbd9f2072fc", format: "webp-lossless", url: "lxa://pet-sequences/cloud_react/neutral@2x.webp" }, "cloud_react/happy@1x.webp": { layer: "companion", slot: "happy", width: 61, height: 61, bytes: 1544, sha256: "3e1373b9c1c0061f299f4637a1eab6c6fd7724e79001f1eee31abfcb1b390d6f", format: "webp-lossless", url: "lxa://pet-sequences/cloud_react/happy@1x.webp" }, "cloud_react/happy@2x.webp": { layer: "companion", slot: "happy", width: 122, height: 122, bytes: 3906, sha256: "9f5a6c89837788d9659cc6224a6076aae818ff76d1748ca8a99a7920e458c638", format: "webp-lossless", url: "lxa://pet-sequences/cloud_react/happy@2x.webp" }, "play_cloud/sit_neutral@1x.webp": { layer: "protagonist", slot: "sit_neutral", width: 156, height: 234, bytes: 31864, sha256: "4b88baada0cdc66b844a1e9329b06875cad3da935a45d7fde248387e1e188e20", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_neutral@1x.webp" }, "play_cloud/sit_neutral@2x.webp": { layer: "protagonist", slot: "sit_neutral", width: 312, height: 468, bytes: 101020, sha256: "e2b0bdd8f5594458df9b7e019e010ba1ff2765d99589b3213d48d7a000cb466a", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_neutral@2x.webp" }, "play_cloud/neutral@1x.webp": { layer: "companion", slot: "neutral", width: 61, height: 61, bytes: 1522, sha256: "bcfdbc8dde4a4943bcb4c4767de40fbb0438875e56acc3b5a29851ac71450cbe", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/neutral@1x.webp" }, "play_cloud/neutral@2x.webp": { layer: "companion", slot: "neutral", width: 122, height: 122, bytes: 3860, sha256: "3be9a6c61e90368883e152a21bb19a20815adbe5a4531470a3928bbd9f2072fc", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/neutral@2x.webp" }, "play_cloud/sit_welcome@1x.webp": { layer: "protagonist", slot: "sit_welcome", width: 156, height: 234, bytes: 32420, sha256: "f01bd92e99ba651ad25459c9dfffb6f3c8119cec1fd6574639589431b2fddd77", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_welcome@1x.webp" }, "play_cloud/sit_welcome@2x.webp": { layer: "protagonist", slot: "sit_welcome", width: 312, height: 468, bytes: 101140, sha256: "c6891194d75a51b71a15922fe59bb56ad1198cbb706cace7ac5185b58d56c431", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_welcome@2x.webp" }, "play_cloud/sit_hug@1x.webp": { layer: "protagonist", slot: "sit_hug", width: 156, height: 234, bytes: 32188, sha256: "6f3c4df09d468a68a6a47a1d881c792d8e2677b0837b868b966118a40116852c", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_hug@1x.webp" }, "play_cloud/sit_hug@2x.webp": { layer: "protagonist", slot: "sit_hug", width: 312, height: 468, bytes: 100604, sha256: "45be44f0794eabc4644bcc2d2878a434d7e65a38cbd3b073b560057cd1ec68ec", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/sit_hug@2x.webp" }, "play_cloud/hug@1x.webp": { layer: "hands", slot: "hug", width: 156, height: 234, bytes: 1502, sha256: "525024d44279471208c4510bc0ab8f9997ebb9f17cb1e4cfad7bcc1dd55b6735", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/hug@1x.webp" }, "play_cloud/hug@2x.webp": { layer: "hands", slot: "hug", width: 312, height: 468, bytes: 4564, sha256: "07454607e2b6ba83ea2e07700d90a9936e341a29520fda9f5ca48ea4b8e819e6", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/hug@2x.webp" }, "play_cloud/happy@1x.webp": { layer: "companion", slot: "happy", width: 61, height: 61, bytes: 1544, sha256: "3e1373b9c1c0061f299f4637a1eab6c6fd7724e79001f1eee31abfcb1b390d6f", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/happy@1x.webp" }, "play_cloud/happy@2x.webp": { layer: "companion", slot: "happy", width: 122, height: 122, bytes: 3906, sha256: "9f5a6c89837788d9659cc6224a6076aae818ff76d1748ca8a99a7920e458c638", format: "webp-lossless", url: "lxa://pet-sequences/play_cloud/happy@2x.webp" } }, $l = { scenes: 2, steps: 23, bytes1x: 104106, bytes2x: 322860, durationMs: 8040 }, _l = { adapter: "gif-v1-steps", manifestSha256: "0f732ee41a83b4c892347c14f8b4980dae03ec82d9bfd712a2c827759f6ab3e5", consumedKeys: ["nativeCanvas", "anchors", "placement", "baseReferences", "clips", "files"] }, El = [], Sl = {
  version: hl,
  generatedBy: bl,
  sourceRoot: gl,
  scale: yl,
  stage: ml,
  layers: wl,
  scenes: xl,
  frames: vl,
  totals: $l,
  provenance: _l,
  deferred: El
}, Vt = ["protagonist", "companion", "hands"], Ml = ["1x", "2x"], Je = 1, Il = "scripts/build-pet-sequences.mjs", Ei = "pet-sequences", qs = ["pose-frames", "sequence-frames"], At = ["return-stand", "hold-last"], Nl = /^([^/]+)\/([^/@]+)@(1x|2x)\.webp$/, X = Object.freeze({
  root: Object.freeze([
    "version",
    "generatedBy",
    "sourceRoot",
    "scale",
    "stage",
    "layers",
    "scenes",
    "frames",
    "totals",
    "provenance",
    "deferred"
  ]),
  scale: Object.freeze(["stageToCss"]),
  stage: Object.freeze(["width", "height"]),
  layer: Object.freeze(["id", "kind", "canvas", "sourceCanvas", "anchor", "grip"]),
  size: Object.freeze(["width", "height"]),
  point: Object.freeze(["x", "y"]),
  scene: Object.freeze(["loop", "onEnd", "steps"]),
  step: Object.freeze(["ms", "frames", "companionCenterX", "companionFootY", "companionDy", "phase"]),
  frame: Object.freeze(["layer", "slot", "width", "height", "bytes", "sha256", "format", "url"]),
  totals: Object.freeze(["scenes", "steps", "bytes1x", "bytes2x", "durationMs"]),
  provenance: Object.freeze(["adapter", "manifestSha256", "consumedKeys"]),
  deferred: Object.freeze(["scene", "reason"])
});
function D(s, e) {
  if (typeof s != "object" || s === null || Array.isArray(s))
    throw new TypeError(`[pet-sequences] ${e} 必须是对象，实际为 ${JSON.stringify(s)}`);
  return s;
}
function Y(s, e) {
  if (typeof s == "number" && Number.isFinite(s)) return s;
  throw new TypeError(`[pet-sequences] ${e} 必须是有限数值，实际为 ${JSON.stringify(s)}`);
}
function ne(s, e) {
  const t = Y(s, e);
  if (t <= 0) throw new TypeError(`[pet-sequences] ${e} 必须 > 0，实际为 ${t}`);
  return t;
}
function C(s, e) {
  if (typeof s != "string" || s.length === 0)
    throw new TypeError(`[pet-sequences] ${e} 必须是非空字符串，实际为 ${JSON.stringify(s)}`);
  return s;
}
function ot(s, e) {
  if (!Array.isArray(s))
    throw new TypeError(`[pet-sequences] ${e} 必须是数组，实际为 ${JSON.stringify(s)}`);
  return s;
}
function Al(s, e) {
  const t = ot(s, e);
  if (t.length === 0) throw new TypeError(`[pet-sequences] ${e} 不能为空数组`);
  return t.map((i, r) => C(i, `${e}[${r}]`));
}
function G(s, e, t) {
  const i = Object.keys(s).filter((r) => !e.includes(r));
  if (i.length !== 0)
    throw new TypeError(
      `[pet-sequences] ${t} 出现未声明的键「${i.join(" / ")}」（只允许：${e.join(" / ")}）（静默忽略一个字段的代价，是运行时按错的方式演一遍）`
    );
}
function Ds(s, e) {
  const t = D(s, e);
  return G(t, X.size ?? [], e), {
    width: ne(t.width, `${e}.width`),
    height: ne(t.height, `${e}.height`)
  };
}
function js(s, e) {
  const t = D(s, e);
  return G(t, X.point ?? [], e), { x: Y(t.x, `${e}.x`), y: Y(t.y, `${e}.y`) };
}
function Tl(s, e) {
  const t = `pet-sequences.layers[${e}]`, i = D(s, t);
  G(i, X.layer ?? [], t);
  const r = C(i.id, `${t}.id`);
  if (!Vt.includes(r))
    throw new TypeError(`[pet-sequences] ${t}.id=${JSON.stringify(r)} 不是合法层 id（允许：${Vt.join(" / ")}）`);
  const n = C(i.kind, `${t}.kind`);
  if (!qs.includes(n))
    throw new TypeError(`[pet-sequences] ${t}.kind=${JSON.stringify(n)} 不是合法来源（允许：${qs.join(" / ")}）`);
  if (n !== "sequence-frames")
    return { id: r, kind: n };
  const a = Ds(i.canvas, `${t}.canvas`), o = Ds(i.sourceCanvas, `${t}.sourceCanvas`), l = js(i.anchor, `${t}.anchor`);
  if (l.x > o.width || l.y > o.height)
    throw new TypeError(
      `[pet-sequences] ${t}.anchor=(${l.x}, ${l.y}) 越出 sourceCanvas (${o.width}×${o.height})：锚点与画布不同域`
    );
  const c = i.grip === void 0 ? void 0 : js(i.grip, `${t}.grip`);
  if (c !== void 0 && c.y > l.y)
    throw new TypeError(
      `[pet-sequences] ${t}.grip.y=${c.y} 低于 anchor.y=${l.y}：握持点必须在画布上方`
    );
  return { id: r, kind: n, canvas: a, sourceCanvas: o, anchor: l, grip: c };
}
function kl(s, e) {
  const t = `pet-sequences.frames.${e}`, i = D(s, t);
  G(i, X.frame ?? [], t);
  const r = Nl.exec(e);
  if (r === null)
    throw new TypeError(`[pet-sequences] ${t} 的键不是 <scene>/<slot>@<density>.webp 形态`);
  const [, n, a, o] = r, l = C(i.layer, `${t}.layer`);
  if (!Vt.includes(l))
    throw new TypeError(`[pet-sequences] ${t}.layer=${JSON.stringify(l)} 不是合法层 id`);
  const c = C(i.slot, `${t}.slot`);
  if (c !== a)
    throw new TypeError(`[pet-sequences] ${t}.slot=${JSON.stringify(c)} 与键里的 slot「${a}」不一致`);
  const p = C(i.format, `${t}.format`);
  if (p !== "webp-lossless" && p !== "webp")
    throw new TypeError(`[pet-sequences] ${t}.format=${JSON.stringify(p)} 只能是 webp-lossless / webp`);
  const u = C(i.sha256, `${t}.sha256`);
  if (!/^[0-9a-f]{64}$/.test(u))
    throw new TypeError(`[pet-sequences] ${t}.sha256 必须是 64 位小写十六进制`);
  const f = C(i.url, `${t}.url`), g = ae(`${Ei}/${n}/${a}@${o}.webp`);
  if (ae(f) !== g)
    throw new TypeError(`[pet-sequences] ${t}.url=${JSON.stringify(f)} 与键推导出的 ${g} 不一致`);
  return {
    layer: l,
    slot: c,
    width: ne(i.width, `${t}.width`),
    height: ne(i.height, `${t}.height`),
    bytes: ne(i.bytes, `${t}.bytes`),
    sha256: u,
    format: p,
    url: f
  };
}
function Ol(s, e, t, i, r, n) {
  const a = D(s, e);
  G(a, X.step ?? [], e);
  const o = ne(a.ms, `${e}.ms`), l = D(a.frames, `${e}.frames`), c = {}, p = Object.keys(l);
  if (p.length === 0)
    throw new TypeError(`[pet-sequences] ${e}.frames 为空：这一步既不显示主角也不显示伙伴，等于黑场`);
  for (const f of p) {
    if (!i.includes(f))
      throw new TypeError(`[pet-sequences] ${e}.frames.${f} 引用了未声明的层（已声明：${i.join(" / ")}）`);
    const g = l[f];
    if (g === null) {
      c[f] = null;
      continue;
    }
    const y = C(g, `${e}.frames.${f}`);
    if (n.has(f)) {
      c[f] = y;
      continue;
    }
    for (const w of Ml) {
      const m = `${t}/${y}@${w}.webp`;
      if (r[m] === void 0)
        throw new TypeError(
          `[pet-sequences] ${e}.frames.${f} 引用了不存在的帧 ${m}（查不到 = 判红，不许跳过）`
        );
    }
    c[f] = y;
  }
  const u = { ms: o, frames: c };
  return a.companionCenterX !== void 0 && (u.companionCenterX = Y(a.companionCenterX, `${e}.companionCenterX`)), a.companionFootY !== void 0 && (u.companionFootY = Y(a.companionFootY, `${e}.companionFootY`)), a.companionDy !== void 0 && (u.companionDy = Y(a.companionDy, `${e}.companionDy`)), a.phase !== void 0 && (u.phase = C(a.phase, `${e}.phase`)), u;
}
function Pl(s, e, t, i, r) {
  const n = `pet-sequences.scenes.${e}`, a = D(s, n);
  if (G(a, X.scene ?? [], n), typeof a.loop != "boolean")
    throw new TypeError(`[pet-sequences] ${n}.loop 必须是布尔值，实际为 ${JSON.stringify(a.loop)}`);
  const o = a.loop, l = a.onEnd === void 0 ? null : a.onEnd;
  if (l !== null && !At.includes(l))
    throw new TypeError(`[pet-sequences] ${n}.onEnd=${JSON.stringify(l)} 只能是 ${At.join(" / ")} 或 null`);
  if (o && l !== null)
    throw new TypeError(`[pet-sequences] ${n}：loop=true 却声明了 onEnd=${JSON.stringify(l)}（循环场景没有"播完"）`);
  if (!o && l === null)
    throw new TypeError(`[pet-sequences] ${n}：loop=false 必须显式声明 onEnd（${At.join(" / ")}）`);
  const c = ot(a.steps, `${n}.steps`);
  if (c.length === 0)
    throw new TypeError(`[pet-sequences] ${n}.steps 为空：空序列不是可播放内容`);
  const p = [];
  let u = 0;
  for (const [f, g] of c.entries()) {
    const y = Ol(g, `${n}.steps[${f}]`, e, t, i, r);
    if (u + y.ms <= u)
      throw new TypeError(`[pet-sequences] ${n}.steps[${f}] 让累计时长不再递增（${u} → ${u + y.ms}）：时序倒流`);
    u += y.ms, p.push(y);
  }
  return { loop: o, onEnd: l, steps: p };
}
function Si(s, e = T) {
  if (e == null)
    throw new TypeError("[pet-sequences] 几何真源缺失：换算舞台坐标必须有它");
  const t = D(s, "pet-sequences");
  G(t, X.root ?? [], "pet-sequences");
  const i = Y(t.version, "pet-sequences.version");
  if (i !== Je)
    throw new RangeError(`[pet-sequences] version=${i} 不是本引擎支持的 ${Je}`);
  const r = D(t.scale, "pet-sequences.scale");
  G(r, X.scale ?? [], "pet-sequences.scale");
  const n = { stageToCss: ne(r.stageToCss, "pet-sequences.scale.stageToCss") }, a = D(t.stage, "pet-sequences.stage");
  G(a, X.stage ?? [], "pet-sequences.stage");
  const o = {
    width: ne(a.width, "pet-sequences.stage.width"),
    height: ne(a.height, "pet-sequences.stage.height")
  }, l = ot(t.layers, "pet-sequences.layers");
  if (l.length === 0)
    throw new TypeError("[pet-sequences] layers 不能为空：叠放序没有真源，运行时无从摆放");
  const c = l.map((_, $) => Tl(_, $)), p = c.map((_) => _.id);
  if (new Set(p).size !== p.length)
    throw new TypeError(`[pet-sequences] layers 里出现重复的层 id（${p.join(" / ")}）：同一层不许登记两次`);
  const u = D(t.frames, "pet-sequences.frames"), f = Object.keys(u);
  if (f.length === 0)
    throw new TypeError("[pet-sequences] frames 不能为空：本切片的核心产物就是这些运行帧");
  const g = new Set(c.filter((_) => _.kind === "pose-frames").map((_) => _.id)), y = {};
  for (const _ of f) {
    const $ = kl(u[_], _);
    if (!p.includes($.layer))
      throw new TypeError(`[pet-sequences] frames.${_}.layer=${JSON.stringify($.layer)} 不在 layers 里`);
    y[_] = $;
  }
  const w = D(t.scenes, "pet-sequences.scenes"), m = Object.keys(w);
  if (m.length === 0)
    throw new TypeError("[pet-sequences] scenes 不能为空：序列资产至少要有 1 个可播场景");
  const x = {};
  for (const _ of m)
    x[_] = Pl(w[_], _, p, y, g);
  const h = D(t.totals, "pet-sequences.totals");
  G(h, X.totals ?? [], "pet-sequences.totals");
  const d = {
    scenes: Y(h.scenes, "pet-sequences.totals.scenes"),
    steps: Y(h.steps, "pet-sequences.totals.steps"),
    bytes1x: Y(h.bytes1x, "pet-sequences.totals.bytes1x"),
    bytes2x: Y(h.bytes2x, "pet-sequences.totals.bytes2x"),
    durationMs: Y(h.durationMs, "pet-sequences.totals.durationMs")
  };
  let b = 0, v = 0;
  for (const [_, $] of Object.entries(y))
    _.endsWith("@1x.webp") ? b += $.bytes : v += $.bytes;
  if (d.bytes1x !== b)
    throw new RangeError(`[pet-sequences] totals.bytes1x=${d.bytes1x} 与逐帧累加 ${b} 不一致（totals 不自证）`);
  if (d.bytes2x !== v)
    throw new RangeError(`[pet-sequences] totals.bytes2x=${d.bytes2x} 与逐帧累加 ${v} 不一致（totals 不自证）`);
  if (d.scenes !== m.length)
    throw new RangeError(`[pet-sequences] totals.scenes=${d.scenes} 与实际场景数 ${m.length} 不一致`);
  const M = Object.values(x).reduce((_, $) => _ + $.steps.length, 0);
  if (d.steps !== M)
    throw new RangeError(`[pet-sequences] totals.steps=${d.steps} 与逐步累加 ${M} 不一致（totals 不自证）`);
  const I = Object.values(x).reduce(
    (_, $) => _ + $.steps.reduce((F, A) => F + A.ms, 0),
    0
  );
  if (d.durationMs !== I)
    throw new RangeError(`[pet-sequences] totals.durationMs=${d.durationMs} 与逐步累加 ${I} 不一致（时长必须可自证）`);
  const R = D(t.provenance, "pet-sequences.provenance");
  G(R, X.provenance ?? [], "pet-sequences.provenance");
  const ee = C(R.manifestSha256, "pet-sequences.provenance.manifestSha256");
  if (!/^[0-9a-f]{64}$/.test(ee))
    throw new TypeError("[pet-sequences] provenance.manifestSha256 必须是 64 位小写十六进制（漂移检测的锚）");
  const te = {
    adapter: C(R.adapter, "pet-sequences.provenance.adapter"),
    manifestSha256: ee,
    consumedKeys: Al(R.consumedKeys, "pet-sequences.provenance.consumedKeys")
  }, le = (t.deferred === void 0 ? [] : ot(t.deferred, "pet-sequences.deferred")).map((_, $) => {
    const F = `pet-sequences.deferred[${$}]`, A = D(_, F);
    G(A, X.deferred ?? [], F);
    const ce = C(A.scene, `${F}.scene`);
    if (x[ce] !== void 0)
      throw new TypeError(`[pet-sequences] deferred 里的 ${ce} 同时出现在 scenes 里（"没做"与"做了"不能同时成立）`);
    return { scene: ce, reason: C(A.reason, `${F}.reason`) };
  });
  return {
    version: Je,
    generatedBy: C(t.generatedBy, "pet-sequences.generatedBy"),
    sourceRoot: C(t.sourceRoot, "pet-sequences.sourceRoot"),
    scale: n,
    stage: o,
    layers: c,
    scenes: x,
    frames: y,
    totals: d,
    provenance: te,
    deferred: le
  };
}
function Mi() {
  return Si(Sl);
}
const Fl = Mi();
function Ii(s, e) {
  return s.layers.find((t) => t.id === e) ?? null;
}
function Qe(s, e) {
  return s.scenes[e] ?? null;
}
function Ni(s) {
  return Object.keys(s.scenes);
}
function Ai(s, e, t) {
  return `${s}/${e}@${t}.webp`;
}
function Ti(s, e, t, i, r) {
  const n = s.frames[Ai(e, i, r)];
  return n === void 0 ? null : n.layer === t ? n : null;
}
function Q(s, e) {
  if (!Number.isFinite(s))
    throw new TypeError(`[pet-sequences] stageToCssOf.value 必须是有限数值，实际为 ${String(s)}`);
  if (!Number.isFinite(e.stageToCss) || e.stageToCss <= 0)
    throw new TypeError(`[pet-sequences] stageToCssOf.scale.stageToCss 必须是正有限数值，实际为 ${String(e.stageToCss)}`);
  return s * e.stageToCss;
}
function ki(s) {
  const e = s.layer, t = e.canvas, i = e.anchor;
  if (t === void 0 || i === void 0) return null;
  const r = s.sequences.scale, n = s.geometry ?? T, a = s.origin ?? Ne(n);
  return {
    left: a.x + Q(s.align.x - i.x, r),
    top: a.y + Q(s.align.y - i.y, r),
    width: Q(t.width, r),
    height: Q(t.height, r)
  };
}
function Oi(s) {
  const t = s.layer.canvas;
  if (t === void 0) return null;
  const i = s.step.companionCenterX ?? s.base?.centerX, r = s.step.companionFootY ?? s.base?.footY;
  if (i === void 0 || r === void 0 || !Number.isFinite(i) || !Number.isFinite(r)) return null;
  const n = s.sequences.scale, a = s.geometry ?? T, o = s.origin ?? Ne(a), l = s.step.companionDy ?? 0;
  return {
    left: Q(i - t.width / 2, n) + o.x,
    top: Q(r - t.height, n) + o.y + Q(l, n),
    width: Q(t.width, n),
    height: Q(t.height, n)
  };
}
const Rl = /* @__PURE__ */ Object.freeze(/* @__PURE__ */ Object.defineProperty({
  __proto__: null,
  PET_SEQUENCES: Fl,
  SEQUENCES_GENERATED_BY: Il,
  SEQUENCES_VERSION: Je,
  SEQUENCE_SCHEMA_KEYS: X,
  SEQUENCE_URL_HOST: Ei,
  alignedLayerBoxOf: ki,
  companionBoxOf: Oi,
  frameFileOf: Ti,
  frameKeyOf: Ai,
  layerOf: Ii,
  loadPetSequences: Mi,
  normalizePetSequences: Si,
  sceneIdsOf: Ni,
  sceneOf: Qe,
  stageToCssOf: Q
}, Symbol.toStringTag, { value: "Module" }));
function Ze(s) {
  return s.steps.reduce((e, t) => e + t.ms, 0);
}
function Pi(s, e) {
  let t = 0;
  for (const [i, r] of s.steps.entries())
    if (t += r.ms, e < t) return i;
  return s.steps.length - 1;
}
class Cl {
  /**
   * 构造导演（不启动任何东西；`play()` 才会推第一步）。
   *
   * @param options 依赖
   * @throws {TypeError} 缺少必需品
   */
  constructor(e) {
    if (this.sceneIdValue = null, this.stepIndexValue = -1, this.startedAtMs = 0, this.elapsedMsValue = 0, this.shownLayerIds = /* @__PURE__ */ new Set(), e === null || typeof e != "object")
      throw new TypeError("[pet-sequences] SequenceDirector 需要 options");
    if (e.sequences === null || e.sequences === void 0)
      throw new TypeError("[pet-sequences] SequenceDirector.sequences 缺失");
    if (typeof e.clock?.now != "function")
      throw new TypeError("[pet-sequences] SequenceDirector.clock.now 必须是函数（导演不自己读时钟）");
    this.options = e;
  }
  /** 当前场景 id；未播放时 `null`。 */
  get sceneId() {
    return this.sceneIdValue;
  }
  /** 当前步序号；未播放时 `-1`。 */
  get stepIndex() {
    return this.stepIndexValue;
  }
  /** 是否在播。 */
  get isPlaying() {
    return this.sceneIdValue !== null;
  }
  /**
   * 播放一个场景（会先 `stop()`，保证任何时刻只有一段编排在跑）。
   *
   * @param sceneId 场景 id
   * @returns 摘要（步数 / 总时长）
   * @throws {TypeError} 场景不存在（不可信输入必须报错，不许静默返回）
   */
  play(e) {
    const t = typeof e == "string" ? Qe(this.options.sequences, e) : null;
    if (t === null) {
      const i = Ni(this.options.sequences).join(" / ");
      throw new TypeError(`[pet-sequences] 没有场景 ${JSON.stringify(e)}（可播：${i || "无"}）`);
    }
    if (t.steps.length === 0)
      throw new TypeError(`[pet-sequences] 场景 ${e} 没有任何 step，拒绝播放`);
    return this.stop(), this.sceneIdValue = e, this.stepIndexValue = -1, this.startedAtMs = this.options.clock.now(), this.elapsedMsValue = 0, this.shownLayerIds.clear(), this.applyStep(t, 0), this.log(`播放场景 ${e}：${t.steps.length} 步 / ${Ze(t)} ms`), { sceneId: e, steps: t.steps.length, durationMs: Ze(t) };
  }
  /**
   * 停止：把所有层**从视觉上彻底撤掉**（不清帧，避免下次闪现半解码的旧图）。
   *
   * <p><b>幂等</b>：连续调两次、以及"没 `play()` 就 `stop()`"都必须安全——本方法只做
   * "撤层 + 复位三个字段"，没有一次性状态，重复进入的写入完全相同。</p>
   *
   * <p><b>为什么不再早退</b>：过去这里有 `if (sceneId === null && stepIndex < 0) return;`，
   * 而**自然播完的收尾路径**（`tick()` 里 `position >= total` 那段）也会把这两个字段复位成
   * `null` / `-1`——于是"播完之后再 `stop()`"会命中早退，层永远不会被撤。配合
   * `DomSequenceLayer` 只写 `hidden` 属性（被行内 `display:block` 打败，见该类的
   * {@link DomSequenceLayer.setVisible}），真机表现就是：`petDebug.sequence.stop()` 之后
   * 桌宠窗口上**一直留着一朵云**（`src` 还是停止前那一帧、`display` 仍是 `block`）。
   * 层的 `stop()` 自身幂等，所以无条件撤层不会带来多余副作用。</p>
   */
  stop() {
    const e = this.sceneIdValue;
    this.hideAllLayers(), e !== null && this.log(`停止场景 ${e}`), this.sceneIdValue = null, this.stepIndexValue = -1, this.elapsedMsValue = 0, this.shownLayerIds.clear();
  }
  /**
   * 让所有已接线的层把画面撤掉（`stop()` 与场景自然收尾共用这一个出口）。
   *
   * <p>层没接线时跳过（缺层 = 该层本来就不显示，见 {@link SequenceDirectorOptions.layers}）。
   * 主角层走端口自己的 `clear()`（如果它提供）：序列不许自己动主角的 `<img>`，
   * 但"演完了要收干净"同样不许留给调用方去猜。</p>
   */
  hideAllLayers() {
    const e = this.options.layers;
    for (const i of Object.keys(e))
      e[i]?.stop();
    const t = this.options.protagonist;
    t != null && typeof t.clear == "function" && t.clear();
  }
  /**
   * 推进到某个时刻（由调用方的动画循环喂）。
   *
   * @param nowMs 当前时刻（毫秒，与 `clock.now()` 同一时间轴）
   */
  tick(e) {
    const t = this.sceneIdValue;
    if (t === null || !Number.isFinite(e)) return;
    const i = Qe(this.options.sequences, t);
    if (i === null) {
      this.stop();
      return;
    }
    const r = Ze(i);
    this.elapsedMsValue = Math.max(0, e - this.startedAtMs);
    let n = this.elapsedMsValue;
    if (i.loop && r > 0)
      n %= r;
    else if (n >= r) {
      this.applyStep(i, i.steps.length - 1);
      const o = i.onEnd;
      this.log(`场景 ${t} 播完（${o ?? "未声明"}）`), this.sceneIdValue = null, this.stepIndexValue = -1, o !== null && typeof this.options.onSceneEnd == "function" ? this.options.onSceneEnd(t, o) : o === "return-stand" && this.log("onEnd: return-stand 没有接线方（本轮主角收尾由调用方负责）"), o !== "hold-last" && this.hideAllLayers();
      return;
    }
    const a = Pi(i, n);
    a !== this.stepIndexValue && this.applyStep(i, a);
  }
  /** 读快照（排障与后门断言用）。 */
  snapshot() {
    const e = this.sceneIdValue, t = e === null ? null : Qe(this.options.sequences, e), i = {};
    if (t !== null && this.stepIndexValue >= 0) {
      const r = t.steps[this.stepIndexValue];
      for (const [n, a] of Object.entries(r?.frames ?? {}))
        typeof a == "string" && (i[n] = a);
    }
    return {
      sceneId: e,
      stepIndex: this.stepIndexValue,
      slots: i,
      elapsedMs: this.elapsedMsValue,
      playing: e !== null
    };
  }
  /**
   * 上屏第 `index` 步（**唯一写层的地方**）。
   *
   * @param scene 场景
   * @param index 步序号
   */
  applyStep(e, t) {
    const i = e.steps[t], r = this.sceneIdValue;
    if (i === void 0 || r === null) return;
    this.stepIndexValue = t;
    const n = /* @__PURE__ */ new Set();
    for (const [a, o] of Object.entries(i.frames)) {
      n.add(a);
      const l = Ii(this.options.sequences, a);
      if (l === null) {
        this.log(`第 ${t} 步引用了未在 layers 里声明的层 ${a}`);
        continue;
      }
      if (l.kind === "pose-frames") {
        this.applyProtagonist(r, o);
        continue;
      }
      const c = this.options.layers[a];
      if (c === void 0) {
        this.log(`第 ${t} 步引用了未接线的层 ${a}（该层本步不显示）`);
        continue;
      }
      if (o === null) {
        c.setFrame(null), c.stop(), this.shownLayerIds.delete(a);
        continue;
      }
      const p = this.density(), u = Ti(this.options.sequences, r, a, o, p);
      if (u === null) {
        this.log(`第 ${t} 步的 ${a}/${o}@${p} 在清单里查不到（这一层保持上一帧）`);
        continue;
      }
      c.setFrame(u), c.setPlacement(this.layerBox(l, i)), this.shownLayerIds.add(a);
    }
    for (const a of this.options.sequences.layers)
      n.has(a.id) || this.shownLayerIds.has(a.id) && this.clearLayer(a);
  }
  /**
   * 撤掉某一层（本步未提及的层收尾用）。
   *
   * <p>主角类层走端口自己的 `clear()`/`setFrame(null)`，绝不自己动 `<img>.src`（单写者纪律）。</p>
   *
   * @param layer 层
   */
  clearLayer(e) {
    if (e.kind === "pose-frames") {
      const i = this.options.protagonist;
      i != null && typeof i.clear == "function" && i.clear(), this.shownLayerIds.delete(e.id);
      return;
    }
    const t = this.options.layers[e.id];
    if (t === void 0) {
      this.shownLayerIds.delete(e.id);
      return;
    }
    t.setFrame(null), t.stop(), this.shownLayerIds.delete(e.id);
  }
  /**
   * 算某一层本步的 CSS 盒子。
   *
   * <p>两种层两套公式，**都只有一个入口**：伙伴层走"中心 x + 脚底线 y"（`companionBoxOf`），
   * 主角/手掌层走"站姿对齐点 − 锚点"（`alignedLayerBoxOf`，与 pose 的盒子同构）。</p>
   *
   * @param layer 层
   * @param step 本步
   * @returns 盒子；算不出来时 null（调用方保持上一帧位置）
   */
  layerBox(e, t) {
    if (e.id === "companion")
      return Oi({
        step: t,
        layer: e,
        sequences: this.options.sequences,
        base: this.options.base ?? null,
        geometry: this.options.geometry ?? T
      });
    const i = this.options.align ?? null;
    return i === null ? (this.log(`层 ${e.id} 需要站姿对齐点才能算盒子，但没接线（该层保持上一帧位置）`), null) : ki({
      layer: e,
      sequences: this.options.sequences,
      align: i,
      geometry: this.options.geometry ?? T
    });
  }
  /**
   * 主角层：只经窄接口上屏，端口缺失即报错。
   *
   * @param sceneId 场景 id
   * @param slot 帧 id（`pose-frames` 层里就是 `pet-poses.json` 的帧 id）
   */
  applyProtagonist(e, t) {
    const i = this.options.protagonist;
    if (i == null) {
      t !== null && this.log(
        `场景 ${e} 引用了主角帧 ${t}，但主角端口没接线：不许由序列自己写主角的 img.src（单写者纪律）`
      );
      return;
    }
    if (t === null) {
      typeof i.clear == "function" ? i.clear() : this.log(`场景 ${e} 本步不显示主角，但端口没有 clear()：收尾交给调用方`);
      return;
    }
    i.showFrame(t);
  }
  /**
   * 当前密度档（层端口自带；缺省 `1x`）。
   *
   * <p>密度不是导演的职责，但换帧时必须知道取哪一档；端口实现（`DomSequenceLayer`）
   * 用 DPR 决定，导演只问它。</p>
   *
   * @returns 密度档
   */
  density() {
    return this.options.layers.companion?.density === "2x" ? "2x" : "1x";
  }
  /**
   * 写日志（缺省静默）。
   *
   * @param message 日志
   */
  log(e) {
    typeof this.options.log == "function" && this.options.log(`[pet-sequence] ${e}`);
  }
}
class Ll {
  /**
   * 构造并挂载层元素。
   *
   * @param options 依赖
   * @throws {TypeError} 缺少 doc / host
   */
  constructor(e) {
    if (this.currentUrl = "", e?.doc === void 0 || typeof e.doc.createElement != "function")
      throw new TypeError("[pet-sequences] DomSequenceLayer 需要 doc.createElement");
    if (e.host === void 0 || typeof e.host.appendChild != "function")
      throw new TypeError("[pet-sequences] DomSequenceLayer 需要 host.appendChild");
    this.layerId = e.layerId, this.density = e.density, this.log = typeof e.log == "function" ? e.log : () => {
    };
    const t = e.doc.createElement("img");
    t.src = "", t.setAttribute("data-sequence-layer", e.layerId);
    const i = t.style;
    i.setProperty("position", "absolute"), i.setProperty("pointer-events", "none"), i.setProperty("z-index", "2"), e.host.appendChild(t), this.element = t, this.setVisible(!1), this.log(`[pet-sequence] 挂载层 ${e.layerId}（z-index=2、pointer-events=none，不参与命中判定）`);
  }
  /** 层元素（后门断言"真的挂上去了"用）。 */
  get elementHandle() {
    return this.element;
  }
  /**
   * 可见性的**唯一**写入口：行内 `display` 是权威，`hidden` 属性只是补齐语义。
   *
   * <p><b>为什么不能只写 `hidden`：</b>`hidden` 属性靠 UA 样式表
   * `[hidden] { display: none }` 生效，而**行内作者样式胜过 UA 样式表**。本层构造时
   * 写过 `display: block`（序列层要参与自身布局，不能用 `<img>` 的默认 inline 基线），
   * 所以只设 `hidden = true` 在真浏览器里是**静默失效**的：元素依旧 `display: block`
   * 挂在屏幕上、还挂着停止前那一帧的图。真机证据：`stop()` 之后 150 ms 读到
   * `{ src: 'neutral@1x.webp', display: 'block' }`，下一轮 `play()` 之前读到残留
   * `{ src: 'happy@1x.webp', display: 'block' }`。</p>
   *
   * <p><b>为什么选"`display: none`"而不是"移除节点"：</b>①`ElementLike` 的写入面
   * （`src` / `hidden` / `style` / `appendChild` / 属性读写）**没有 `remove()`**，
   * 移除节点必须扩 `presentation/layered-presentation.ts` 的类型——那是序列域之外的文件，
   * 本批禁改；②移除/重挂会让层在每次 `play()` 时重建一次，`elementHandle`（后门与诊断
   * 断言"真的挂上去了"的句柄）会变成指向旧节点，且重挂后 `position/z-index` 等行内样式
   * 都要重写一遍，多一条会漂移的生命周期；③`display` 翻转是**纯样式写入**，天然幂等，
   * 没有分配、没有重挂、没有解码失效（`src` 保留意味着下次 `play()` 不会闪现半解码的旧帧）。</p>
   *
   * @param visible 是否可见
   */
  setVisible(e) {
    this.element.hidden = !e, this.element.style.setProperty("display", e ? "block" : "none");
  }
  /**
   * 换帧。
   *
   * @param frame 帧文件；`null` = 本步不显示
   */
  setFrame(e) {
    if (e === null) {
      this.currentUrl = "", this.setVisible(!1);
      return;
    }
    this.currentUrl !== e.url && (this.element.src = e.url, this.currentUrl = e.url), this.setVisible(!0);
  }
  /**
   * 写位置与尺寸（窗口 CSS 坐标；只改这一层，不动窗口）。
   *
   * @param box 盒子；`null` = 位置未知，保持不动
   */
  setPlacement(e) {
    if (e === null) return;
    const t = this.element.style;
    t.setProperty("left", `${e.left}px`), t.setProperty("top", `${e.top}px`), t.setProperty("width", `${e.width}px`), t.setProperty("height", `${e.height}px`);
  }
  /**
   * 停：把这一层**从视觉上撤掉**（`display: none` + `hidden`）。
   *
   * <p><b>幂等</b>：连续调两次、以及"没 `setFrame()` 就 `stop()`"都不会抛错，也不会留下
   * 可见残留——本方法只写 `currentUrl` 与两个可见性字段，写完的状态与调一次完全相同。
   * 刻意**不清 `src`**：清掉会让下次 `play()` 的第一帧先闪一下半解码（同一张图重复解码），
   * 而"看不见"由 `display` 保证，不需要靠清图。</p>
   */
  stop() {
    this.currentUrl = "", this.setVisible(!1);
  }
}
const ql = /* @__PURE__ */ Object.freeze(/* @__PURE__ */ Object.defineProperty({
  __proto__: null,
  DomSequenceLayer: Ll,
  SequenceDirector: Cl,
  sceneDurationOf: Ze,
  stepIndexAt: Pi
}, Symbol.toStringTag, { value: "Module" }));
export {
  jl as activateWindow,
  ct as dispatchEntryOps,
  Ie as dispatchOp,
  Go as getExpression,
  Yo as setExpression
};
