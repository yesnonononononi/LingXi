/* #bundle-source-hash: 9324eee31e5069d7ca23813873611bd5b834850a */
function U(t) {
  let r = t >>> 0;
  return () => (r = Math.imul(1664525, r) + 1013904223 >>> 0, r / 4294967296);
}
function h(t) {
  return Number(t.toFixed(2));
}
function E(t) {
  return t * Math.PI / 180;
}
function V(t, r, e, o) {
  const [l, s] = r, n = t === "tl" || t === "bl", c = t === "tl" || t === "tr";
  return { x: n ? e * l : l - e * l, y: c ? o * s : s - o * s };
}
function G(t, r, e) {
  const [o, l] = r, s = t === "tl" || t === "bl" ? 1 : -1, n = t === "tl" || t === "tr" ? 1 : -1;
  return Math.atan2(e.iv * n * l, e.iu * s * o) * 180 / Math.PI;
}
function I(t, r) {
  return { x: (t.x + r.x) / 2, y: (t.y + r.y) / 2 };
}
function H(t) {
  const r = t.length, e = I(t[r - 1], t[0]);
  let o = `M${h(e.x)} ${h(e.y)}`;
  for (let l = 0; l < r; l += 1) {
    const s = t[l], n = I(s, t[(l + 1) % r]);
    o += `Q${h(s.x)} ${h(s.y)} ${h(n.x)} ${h(n.y)}`;
  }
  return `${o}Z`;
}
function D(t) {
  const r = t.map((o) => ({ x: o.x + o.nx * o.half, y: o.y + o.ny * o.half })), e = t.map((o) => ({ x: o.x - o.nx * o.half, y: o.y - o.ny * o.half })).reverse();
  return H([...r, ...e]);
}
function K(t) {
  const r = t[0];
  let e = `M${h(r.x)} ${h(r.y)}`;
  for (let o = 1; o < t.length; o += 1)
    e += `L${h(t[o].x)} ${h(t[o].y)}`;
  return e;
}
function P(t, r, e, o, l, s) {
  const c = e / 3, f = [];
  let i = r, u = t.x, m = t.y;
  for (let g = 0; g <= 3; g += 1) {
    const b = g / 3, w = E(i), v = Math.max(0.05, o / 2 * Math.pow(1 - b, 1.2));
    if (f.push({ x: u, y: m, nx: -Math.sin(w), ny: Math.cos(w), half: v }), g === 3) break;
    i += (s() - 0.5) * l, u += Math.cos(w) * c, m += Math.sin(w) * c;
  }
  return f;
}
function j(t, r, e, o) {
  const { corner: l, box: s, density: n, length: c, width: f } = t, i = G(l, s, r), u = r.iu === 0 ? 1 : 0, m = r.iv === 0 ? 1 : 0;
  for (let g = 0; g < n; g += 1) {
    const b = Math.pow((g + o() * 0.7) / n, 1.85), w = V(l, s, u * b, m * b), v = Math.pow(1 - b, 1.6), C = Math.min(
      r.thickness * 0.46,
      r.thickness * c * (0.16 + 0.84 * v) * (0.85 + o() * 0.3)
    );
    if (C < 1.1) continue;
    const M = i + (o() - 0.5) * 5, F = f * (0.55 + v * 0.45) * (0.85 + o() * 0.3), S = P(w, M, C, F, 3.5, o);
    if (e.veins.push({ d: D(S), layer: "primary" }), e.specular.length < 3 && C > r.thickness * c * 0.7 && e.specular.push(K(S)), o() < 0.4) {
      const $ = S[1], O = o() < 0.5 ? -1 : 1, W = P(
        { x: $.x, y: $.y },
        M + O * (12 + o() * 9),
        C * (0.26 + o() * 0.16),
        F * 0.46,
        5,
        o
      );
      e.veins.push({ d: D(W), layer: "secondary" });
    }
  }
}
function q(t, r) {
  const { corner: e, box: o, dust: l } = t, s = [];
  for (let n = 0; n < l; n += 1) {
    const c = n % 2 === 0, f = Math.pow(r(), 2.1), i = Math.pow(r(), 2.4) * 0.42, g = V(e, o, c ? f : i, c ? i : f);
    s.push({
      x: h(g.x),
      y: h(g.y),
      r: h(0.3 + r() * 0.72 * (1 - f * 0.5)),
      opacity: h(0.16 + (1 - f) * 0.5 * (0.6 + r() * 0.4))
    });
  }
  return s;
}
function X(t) {
  const r = U(t.seed), [e, o] = t.box, l = { veins: [], specular: [] }, s = [
    { iu: 0, iv: 1, thickness: o },
    { iu: 1, iv: 0, thickness: e }
  ];
  for (const c of s)
    j(t, c, l, r);
  return { veins: [...l.veins.filter((c) => c.layer === "secondary"), ...l.veins.filter((c) => c.layer === "primary")], specular: l.specular, particles: q(t, r) };
}
function L(t, r, e) {
  const o = U(t), l = [];
  for (const s of r)
    for (let n = 0; n < s.count; n += 1) {
      const c = (n + 0.5) / s.count * 92 + 4, f = (o() - 0.5) * (82 / s.count), i = Number(Math.max(2, Math.min(98, c + f)).toFixed(2)), u = Number((s.sizeRange[0] + o() * (s.sizeRange[1] - s.sizeRange[0])).toFixed(2)), m = Number((s.alphaRange[0] + o() * (s.alphaRange[1] - s.alphaRange[0])).toFixed(2)), g = Number((s.durRange[0] + o() * (s.durRange[1] - s.durRange[0])).toFixed(2)), b = Number((-o() * g).toFixed(2)), w = Number((s.driftRange[0] + o() * (s.driftRange[1] - s.driftRange[0])).toFixed(1)), v = Math.round(8 + o() * e);
      l.push({ x: i, size: u, alpha: m, duration: g, delay: b, drift: w, staticY: v, depth: s.depth });
    }
  return l;
}
function k(t) {
  const [r, e] = t.blueprint.box, o = X(t.blueprint), l = t.blueprint.corner === "tl" || t.blueprint.corner === "bl", s = t.blueprint.corner === "tl" || t.blueprint.corner === "tr", n = l ? 0 : r, c = s ? 0 : e, f = Math.max(r, e), i = l ? "xMin" : "xMax", u = s ? "YMin" : "YMax";
  return {
    viewBox: `0 0 ${r} ${e}`,
    hazeCx: n,
    hazeCy: c,
    hazeR: Number((f * (t.hazeScale ?? 0.92)).toFixed(1)),
    maskCx: n,
    maskCy: c,
    maskR: Number((f * (t.fadeScale ?? 1.22)).toFixed(1)),
    specularWidth: t.specularWidth,
    fit: `${i}${u} slice`,
    growth: o
  };
}
const Y = L(
  20261204,
  [
    { depth: "far", count: 14, sizeRange: [1.6, 2.4], alphaRange: [0.34, 0.56], durRange: [9.5, 13], driftRange: [-8, 8] },
    { depth: "mid", count: 11, sizeRange: [2.3, 3.4], alphaRange: [0.54, 0.78], durRange: [7, 9.6], driftRange: [-13, 13] },
    { depth: "near", count: 7, sizeRange: [3.2, 4.4], alphaRange: [0.74, 0.94], durRange: [5.5, 7.2], driftRange: [-18, 18] }
  ],
  124
), J = L(
  30261205,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-10, 12] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-14, 16] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-16, 18] }
  ],
  520
), Z = L(
  40261206,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-12, 10] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-16, 14] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-18, 16] }
  ],
  520
), Q = L(
  50261207,
  [
    { depth: "far", count: 4, sizeRange: [1.4, 2], alphaRange: [0.24, 0.42], durRange: [10, 14], driftRange: [-7, 7] },
    { depth: "mid", count: 3, sizeRange: [2, 2.8], alphaRange: [0.36, 0.54], durRange: [8, 10.8], driftRange: [-10, 10] }
  ],
  140
), tt = L(
  60261208,
  [
    { depth: "far", count: 8, sizeRange: [1.5, 2.2], alphaRange: [0.3, 0.5], durRange: [8.5, 11.5], driftRange: [-8, 8] },
    { depth: "mid", count: 6, sizeRange: [2.2, 3], alphaRange: [0.46, 0.72], durRange: [6.4, 8.6], driftRange: [-11, 11] },
    { depth: "near", count: 4, sizeRange: [2.9, 3.8], alphaRange: [0.64, 0.86], durRange: [5, 6.8], driftRange: [-14, 14] }
  ],
  56
), et = k({
  blueprint: { corner: "tr", box: [168, 88], seed: 1201, density: 26, length: 0.3, width: 1.5, dust: 30 },
  specularWidth: 0.7
}), at = k({
  blueprint: { corner: "bl", box: [140, 76], seed: 2203, density: 22, length: 0.3, width: 1.4, dust: 26 },
  specularWidth: 0.7
}), ot = k({
  blueprint: { corner: "tr", box: [112, 96], seed: 3307, density: 18, length: 0.28, width: 1.3, dust: 18 },
  specularWidth: 0.65
}), rt = k({
  blueprint: { corner: "bl", box: [150, 116], seed: 4409, density: 22, length: 0.28, width: 1.4, dust: 22 },
  specularWidth: 0.65
}), st = k({
  blueprint: { corner: "tl", box: [176, 176], seed: 5511, density: 30, length: 0.28, width: 1.6, dust: 34 },
  specularWidth: 0.75
}), nt = k({
  blueprint: { corner: "bl", box: [176, 176], seed: 6613, density: 28, length: 0.28, width: 1.5, dust: 32 },
  specularWidth: 0.75
}), lt = k({
  blueprint: { corner: "tr", box: [176, 176], seed: 7717, density: 30, length: 0.28, width: 1.6, dust: 34 },
  specularWidth: 0.75
}), ct = k({
  blueprint: { corner: "br", box: [176, 176], seed: 8819, density: 28, length: 0.28, width: 1.5, dust: 32 },
  specularWidth: 0.75
}), it = k({
  blueprint: { corner: "tl", box: [172, 86], seed: 9923, density: 24, length: 0.3, width: 1.4, dust: 22 },
  specularWidth: 0.7
}), dt = k({
  blueprint: { corner: "br", box: [196, 98], seed: 10233, density: 26, length: 0.3, width: 1.5, dust: 26 },
  specularWidth: 0.7
});
function y(t, r, e, o, l) {
  const s = `${r}-${e}-haze`, n = `${r}-${e}-fade`, c = `${r}-${e}-mask`, { growth: f } = o;
  return t(
    "svg",
    {
      class: l?.svgClass,
      viewBox: o.viewBox,
      preserveAspectRatio: o.fit,
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t(
          "radialGradient",
          {
            id: s,
            cx: o.hazeCx,
            cy: o.hazeCy,
            r: o.hazeR,
            gradientUnits: "userSpaceOnUse"
          },
          [
            t("stop", { offset: "0%", "stop-color": "var(--wf-frost-haze)" }),
            t("stop", { offset: "46%", "stop-color": "var(--wf-frost-haze-mid)" }),
            t("stop", { offset: "100%", "stop-color": "transparent" })
          ]
        ),
        t(
          "radialGradient",
          {
            id: n,
            cx: o.maskCx,
            cy: o.maskCy,
            r: o.maskR,
            gradientUnits: "userSpaceOnUse"
          },
          [
            t("stop", { offset: "0%", "stop-color": "#ffffff", "stop-opacity": "1" }),
            t("stop", { offset: "50%", "stop-color": "#ffffff", "stop-opacity": "0.76" }),
            t("stop", { offset: "84%", "stop-color": "#ffffff", "stop-opacity": "0.2" }),
            t("stop", { offset: "100%", "stop-color": "#ffffff", "stop-opacity": "0" })
          ]
        ),
        t("mask", { id: c }, [
          t("rect", { x: 0, y: 0, width: "100%", height: "100%", fill: `url(#${n})` })
        ])
      ]),
      t("rect", { x: 0, y: 0, width: "100%", height: "100%", fill: `url(#${s})` }),
      t("g", { mask: `url(#${c})` }, [
        ...f.veins.map(
          (i, u) => t("path", {
            key: `vein-${u}`,
            d: i.d,
            fill: i.layer === "primary" ? "var(--wf-crack-main)" : "var(--wf-crack-sub)"
          })
        ),
        t(
          "g",
          { class: l?.specularClass },
          f.specular.map(
            (i, u) => t("path", {
              key: `spec-${u}`,
              d: i,
              fill: "none",
              stroke: "var(--wf-crack-specular)",
              "stroke-width": o.specularWidth,
              "stroke-linecap": "round",
              "stroke-linejoin": "round"
            })
          )
        ),
        ...f.particles.map(
          (i, u) => t("circle", {
            key: `pt-${u}`,
            cx: i.x,
            cy: i.y,
            r: i.r,
            fill: "var(--wf-frost-dust)",
            opacity: i.opacity
          })
        )
      ])
    ]
  );
}
function z(t, r, e, o) {
  const l = `${r}-${e}-glow`, s = [0, 60, 120, 180, 240, 300];
  return t(
    "svg",
    {
      class: o,
      viewBox: "0 0 80 80",
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t("radialGradient", { id: l, cx: "50%", cy: "50%", r: "50%" }, [
          t("stop", { offset: "0%", "stop-color": "var(--wf-crystal-glow)" }),
          t("stop", { offset: "100%", "stop-color": "transparent" })
        ])
      ]),
      t("circle", { cx: 40, cy: 40, r: 34, fill: `url(#${l})` }),
      t(
        "g",
        {
          fill: "none",
          stroke: "var(--wf-crystal-stroke)",
          "stroke-linecap": "round",
          "stroke-linejoin": "round"
        },
        [
          t("polygon", {
            points: "40,31 47.8,35.5 47.8,44.5 40,49 32.2,44.5 32.2,35.5",
            "stroke-width": "0.9"
          }),
          ...s.map(
            (n) => t(
              "g",
              { key: n, transform: `rotate(${n} 40 40)` },
              [
                t("path", { d: "M40 31 L40 9", "stroke-width": "1.05" }),
                t("path", { d: "M40 16 L34.5 11.5 M40 16 L45.5 11.5", "stroke-width": "0.85" }),
                t("path", { d: "M40 23 L35.5 19.2 M40 23 L44.5 19.2", "stroke-width": "0.8" })
              ]
            )
          )
        ]
      )
    ]
  );
}
function B(t, r, e, o, l) {
  const s = { far: [], mid: [], near: [] };
  for (const n of r)
    s[n.depth].push(n);
  return ["far", "mid", "near"].map(
    (n) => t(
      "div",
      { key: n, class: e.layerClass },
      s[n].map((c, f) => {
        const i = l?.staticUsePercent ? "%" : "px", u = l?.staticUsePercent ? Math.min(92, Math.max(6, Math.round(c.staticY / 560 * 100))) : c.staticY, m = {
          "--wf-x": `${c.x}%`,
          "--wf-size": `${c.size}px`,
          "--wf-alpha": String(c.alpha),
          "--wf-static-y": `${u}${i}`
        };
        return o || (m["--wf-dur"] = `${c.duration}s`, m["--wf-delay"] = `${c.delay}s`, m["--wf-drift"] = `${c.drift}px`), t("span", {
          key: `${n}-${f}`,
          class: [e.flakeClass, e.depthClassMap[n]],
          style: m
        });
      })
    )
  );
}
const ft = "lx-frost-module-ornamentWrap-A4vgN", ut = "lx-frost-module-snowField-fm5zz", gt = "lx-frost-module-snowLayer-l904F", pt = "lx-frost-module-flake-Be7zx", mt = "lx-frost-module-flakeFar-r-03v", ht = "lx-frost-module-flakeMid-Eb3W5", bt = "lx-frost-module-flakeNear-Zyfko", wt = "lx-frost-module-snowCap-MJveU", yt = "lx-frost-module-frostOverlay--1pAl", kt = "lx-frost-module-cornerTopRight-QKyoD", vt = "lx-frost-module-cornerBottomLeft-UJIjV", Rt = "lx-frost-module-cornerSvg-v7Vqa", xt = "lx-frost-module-crackSpecular-cM5-H", Ct = "lx-frost-module-toggleBtn-P7Aed", St = "lx-frost-module-toggleBtnMuted-N39CU", Tt = "lx-frost-module-toggleIcon-JRbHd", Bt = "lx-frost-module-sidebarWrap-Hul0f", Lt = "lx-frost-module-sidebarBackdropDecor-dAFqS", Mt = "lx-frost-module-sidebarTopGlow-lcTpr", Ft = "lx-frost-module-sidebarTopRight-ntJUP", $t = "lx-frost-module-sidebarBottomMist-IWpaZ", Wt = "lx-frost-module-sidebarBottomLeft-clrxq", zt = "lx-frost-module-sidebarMotesBox-NmUJX", At = "lx-frost-module-sidebarMote-rTkyH", _t = "lx-frost-module-sidebarIceRim-3mKDa", Ot = "lx-frost-module-bgStage-On74b", Nt = "lx-frost-module-bgCenterVoid--cpQC", It = "lx-frost-module-bgFlankLeft-iZAQD", Dt = "lx-frost-module-bgFlankRight-bVMeE", Pt = "lx-frost-module-flankContent-6ya1B", Ut = "lx-frost-module-flankAuroraLeft-F3Sv2", Vt = "lx-frost-module-flankAuroraRight-T-3h8", Et = "lx-frost-module-flankSnowWrapLeft-q2yMT", Gt = "lx-frost-module-flankSnowWrapRight-pkd1M", Ht = "lx-frost-module-flankFlake-MlqST", Kt = "lx-frost-module-flankCornerTopLeft-FrjMz", jt = "lx-frost-module-flankCornerBottomLeft--rNH6", qt = "lx-frost-module-flankCornerTopRight-yhDMe", Xt = "lx-frost-module-flankCornerBottomRight-mvxek", Yt = "lx-frost-module-flankCrystalLayer-BUoyg", Jt = "lx-frost-module-crystalBadge-Hnl46", Zt = "lx-frost-module-crystalLeftTop-mDoIn", Qt = "lx-frost-module-crystalLeftBottom-X0KsM", te = "lx-frost-module-crystalRightTop-m2ySe", ee = "lx-frost-module-crystalRightBottom-DNfn6", ae = "lx-frost-module-modalWrap-R002f", oe = "lx-frost-module-modalSnowField-jZj7c", re = "lx-frost-module-modalFlake-W5b-v", se = "lx-frost-module-modalSnowCap-0fuqd", ne = "lx-frost-module-modalFrostOverlay-o-MIO", le = "lx-frost-module-modalTopSheen-wg4Rr", ce = "lx-frost-module-modalCornerTopLeft-r-Rwm", ie = "lx-frost-module-modalCornerBottomRight-SOPBW", a = {
  ornamentWrap: ft,
  snowField: ut,
  snowLayer: gt,
  flake: pt,
  flakeFar: mt,
  flakeMid: ht,
  flakeNear: bt,
  snowCap: wt,
  frostOverlay: yt,
  cornerTopRight: kt,
  cornerBottomLeft: vt,
  cornerSvg: Rt,
  crackSpecular: xt,
  toggleBtn: Ct,
  toggleBtnMuted: St,
  toggleIcon: Tt,
  sidebarWrap: Bt,
  sidebarBackdropDecor: Lt,
  sidebarTopGlow: Mt,
  sidebarTopRight: Ft,
  sidebarBottomMist: $t,
  sidebarBottomLeft: Wt,
  sidebarMotesBox: zt,
  sidebarMote: At,
  sidebarIceRim: _t,
  bgStage: Ot,
  bgCenterVoid: Nt,
  bgFlankLeft: It,
  bgFlankRight: Dt,
  flankContent: Pt,
  flankAuroraLeft: Ut,
  flankAuroraRight: Vt,
  flankSnowWrapLeft: Et,
  flankSnowWrapRight: Gt,
  flankFlake: Ht,
  flankCornerTopLeft: Kt,
  flankCornerBottomLeft: jt,
  flankCornerTopRight: qt,
  flankCornerBottomRight: Xt,
  flankCrystalLayer: Yt,
  crystalBadge: Jt,
  crystalLeftTop: Zt,
  crystalLeftBottom: Qt,
  crystalRightTop: te,
  crystalRightBottom: ee,
  modalWrap: ae,
  modalSnowField: oe,
  modalFlake: re,
  modalSnowCap: se,
  modalFrostOverlay: ne,
  modalTopSheen: le,
  modalCornerTopLeft: ce,
  modalCornerBottomRight: ie
};
function de() {
  const t = globalThis.LingXi;
  if (!t?.vue) throw new Error("冬日霜雪插件: 宿主没有暴露 globalThis.LingXi.vue");
  return t.vue;
}
function A(t) {
  return t ? {
    "--wf-flake-color": "rgba(240, 248, 255, 0.90)",
    "--wf-flake-glow": "rgba(196, 232, 255, 0.44)",
    "--wf-cap-top": "rgba(244, 250, 255, 0.92)",
    "--wf-cap-mid": "rgba(216, 235, 255, 0.68)",
    "--wf-cap-glow": "rgba(192, 224, 255, 0.24)",
    "--wf-frost-blend": "screen",
    "--wf-frost-haze": "rgba(214, 236, 255, 0.19)",
    "--wf-frost-haze-mid": "rgba(190, 222, 250, 0.07)",
    "--wf-crack-main": "rgba(206, 234, 255, 0.34)",
    "--wf-crack-sub": "rgba(196, 226, 252, 0.18)",
    "--wf-crack-specular": "rgba(255, 255, 255, 0.34)",
    "--wf-frost-dust": "rgba(230, 244, 255, 0.60)",
    "--wf-rim-glow": "rgba(212, 238, 255, 0.22)",
    "--wf-aurora-top": "rgba(165, 214, 255, 0.09)",
    "--wf-aurora-side": "rgba(186, 226, 255, 0.065)",
    "--wf-sidebar-mist": "rgba(206, 234, 255, 0.09)",
    "--wf-flank-edge-mist": "rgba(186, 226, 255, 0.075)",
    "--wf-crystal-stroke": "rgba(222, 242, 255, 0.34)",
    "--wf-crystal-glow": "rgba(186, 228, 255, 0.18)",
    "--wf-modal-sheen": "rgba(240, 248, 255, 0.34)",
    "--wf-toggle-bg": "rgba(20, 23, 30, 0.76)",
    "--wf-toggle-bg-hover": "rgba(32, 37, 48, 0.92)",
    "--wf-toggle-border": "rgba(255, 255, 255, 0.14)",
    "--wf-toggle-border-hover": "rgba(255, 255, 255, 0.26)",
    "--wf-toggle-text": "rgba(241, 245, 249, 0.88)",
    "--wf-toggle-text-hover": "#ffffff",
    "--wf-toggle-focus": "rgba(147, 197, 253, 0.88)"
  } : {
    "--wf-flake-color": "rgba(128, 174, 214, 0.86)",
    "--wf-flake-glow": "rgba(148, 196, 236, 0.38)",
    "--wf-cap-top": "rgba(232, 244, 255, 0.94)",
    "--wf-cap-mid": "rgba(192, 220, 246, 0.74)",
    "--wf-cap-glow": "rgba(120, 174, 224, 0.24)",
    "--wf-frost-blend": "multiply",
    "--wf-frost-haze": "rgba(148, 192, 228, 0.20)",
    "--wf-frost-haze-mid": "rgba(176, 210, 238, 0.08)",
    "--wf-crack-main": "rgba(92, 138, 178, 0.33)",
    "--wf-crack-sub": "rgba(116, 160, 196, 0.19)",
    "--wf-crack-specular": "rgba(255, 255, 255, 0.62)",
    "--wf-frost-dust": "rgba(112, 160, 202, 0.54)",
    "--wf-rim-glow": "rgba(120, 174, 224, 0.24)",
    "--wf-aurora-top": "rgba(147, 197, 253, 0.12)",
    "--wf-aurora-side": "rgba(165, 210, 248, 0.10)",
    "--wf-sidebar-mist": "rgba(147, 197, 253, 0.12)",
    "--wf-flank-edge-mist": "rgba(147, 197, 253, 0.10)",
    "--wf-crystal-stroke": "rgba(104, 154, 198, 0.34)",
    "--wf-crystal-glow": "rgba(147, 197, 253, 0.22)",
    "--wf-modal-sheen": "rgba(148, 192, 228, 0.34)",
    "--wf-toggle-bg": "rgba(255, 255, 255, 0.84)",
    "--wf-toggle-bg-hover": "rgba(241, 245, 249, 0.98)",
    "--wf-toggle-border": "rgba(15, 23, 42, 0.12)",
    "--wf-toggle-border-hover": "rgba(15, 23, 42, 0.24)",
    "--wf-toggle-text": "rgba(30, 41, 59, 0.86)",
    "--wf-toggle-text-hover": "#0f172a",
    "--wf-toggle-focus": "rgba(37, 99, 235, 0.72)"
  };
}
let _ = 0;
function fe(t) {
  const { defineComponent: r, h: e, ref: o, computed: l, watch: s } = de(), n = o(!!t.storage.get("snowVisible", !0)), c = o(!1), f = o(t.theme ? t.theme.getSnapshot().scheme !== "light" : !0), i = o(!1);
  let u = !1;
  typeof t.system?.prefersReducedMotion == "function" && t.system.prefersReducedMotion().then((d) => {
    u || (c.value = !!d);
  }).catch(() => {
  });
  const m = t.theme ? t.theme.subscribe((d) => {
    u || (f.value = d.scheme !== "light");
  }) : () => {
  }, g = () => {
    const d = !n.value;
    n.value = d, t.storage.set("snowVisible", d);
  }, b = {
    far: a.flakeFar,
    mid: a.flakeMid,
    near: a.flakeNear
  }, w = {
    layerClass: a.snowLayer,
    flakeClass: a.flake,
    depthClassMap: b
  }, v = {
    layerClass: a.snowLayer,
    flakeClass: a.flankFlake,
    depthClassMap: b
  }, C = {
    layerClass: a.snowLayer,
    flakeClass: a.modalFlake,
    depthClassMap: b
  }, M = {
    layerClass: a.snowLayer,
    flakeClass: a.sidebarMote,
    depthClassMap: b
  }, F = r({
    name: "WinterFrostOrnament",
    props: {
      isDark: { type: Boolean, default: !0 },
      isSending: Boolean,
      maxed: Boolean
    },
    setup(d, x) {
      const R = `wf-in-${++_}`, T = l(() => A(d.isDark !== !1));
      return () => {
        const p = n.value, N = p ? "隐藏飘雪" : "开启飘雪";
        return e(
          "div",
          {
            class: a.ornamentWrap,
            style: T.value,
            "data-wf-theme": d.isDark !== !1 ? "dark" : "light"
          },
          [
            p ? e(
              "div",
              {
                class: a.snowField,
                "data-wf-snow": "true",
                "data-reduced-motion": c.value ? "true" : void 0,
                "aria-hidden": "true"
              },
              B(e, Y, w, c.value)
            ) : null,
            p ? e("div", { class: a.snowCap, "data-wf-cap": "true", "aria-hidden": "true" }) : null,
            e(
              "button",
              {
                type: "button",
                class: p ? a.toggleBtn : [a.toggleBtn, a.toggleBtnMuted],
                "data-wf-toggle": "snow",
                "aria-label": N,
                onClick: g
              },
              [
                e("span", null, N),
                e("span", { class: a.toggleIcon, "aria-hidden": "true" }, p ? "×" : "❄")
              ]
            ),
            x.slots.default?.(),
            p ? e("div", { class: a.frostOverlay, "data-wf-frost": "true", "aria-hidden": "true" }, [
              e("div", { class: a.cornerTopRight, "data-wf-corner": "top-right" }, [
                y(e, R, "tr", et, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e("div", { class: a.cornerBottomLeft, "data-wf-corner": "bottom-left" }, [
                y(e, R, "bl", at, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ])
            ]) : null
          ]
        );
      };
    }
  }), S = r({
    name: "WinterFrostSidebarSurface",
    props: {
      isCollapsed: Boolean,
      isDark: { type: Boolean, default: !0 }
    },
    setup(d, x) {
      const R = `wf-sb-${++_}`, T = l(() => A(d.isDark !== !1));
      return s(
        () => !!d.isCollapsed,
        (p) => {
          i.value = p;
        },
        { immediate: !0 }
      ), () => {
        const p = n.value;
        return e(
          "div",
          {
            class: a.sidebarWrap,
            style: T.value,
            "data-wf-sidebar": p ? "on" : "off",
            "data-wf-collapsed": d.isCollapsed ? "true" : "false"
          },
          [
            p ? e("div", { class: a.sidebarBackdropDecor, "data-wf-sidebar-decor": "true", "aria-hidden": "true" }, [
              e("div", { class: a.sidebarTopGlow }),
              d.isCollapsed ? null : e("div", { class: a.sidebarTopRight }, [
                y(e, R, "tr", ot, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e("div", { class: a.sidebarBottomMist }),
              e("div", { class: a.sidebarBottomLeft }, [
                y(e, R, "bl", rt, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e(
                "div",
                { class: a.sidebarMotesBox },
                B(e, Q, M, c.value)
              ),
              e("div", { class: a.sidebarIceRim })
            ]) : null,
            x.slots.default?.()
          ]
        );
      };
    }
  }), $ = r({
    name: "WinterFrostBackground",
    setup() {
      const d = `wf-bg-${++_}`, x = l(() => ({
        ...A(f.value),
        "--wf-sidebar-w": i.value ? "64px" : "256px"
      }));
      return () => n.value ? e(
        "div",
        {
          class: a.bgStage,
          style: x.value,
          "data-wf-bg": "true",
          "aria-hidden": "true"
        },
        [
          e("div", { class: a.bgFlankLeft, "data-wf-flank": "left" }, [
            e("div", { class: a.flankContent }, [
              e("div", { class: a.flankAuroraLeft }),
              e("div", { class: a.flankCornerTopLeft }, [
                y(e, d, "lt", st, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e("div", { class: a.flankCornerBottomLeft }, [
                y(e, d, "lb", nt, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e(
                "div",
                { class: a.flankSnowWrapLeft },
                B(e, J, v, c.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: a.flankCrystalLayer }, [
                z(e, d, "clt", `${a.crystalBadge} ${a.crystalLeftTop}`),
                z(e, d, "clb", `${a.crystalBadge} ${a.crystalLeftBottom}`)
              ])
            ])
          ]),
          e("div", { class: a.bgCenterVoid, "data-wf-center-void": "true" }),
          e("div", { class: a.bgFlankRight, "data-wf-flank": "right" }, [
            e("div", { class: a.flankContent }, [
              e("div", { class: a.flankAuroraRight }),
              e("div", { class: a.flankCornerTopRight }, [
                y(e, d, "rt", lt, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e("div", { class: a.flankCornerBottomRight }, [
                y(e, d, "rb", ct, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e(
                "div",
                { class: a.flankSnowWrapRight },
                B(e, Z, v, c.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: a.flankCrystalLayer }, [
                z(e, d, "crt", `${a.crystalBadge} ${a.crystalRightTop}`),
                z(e, d, "crb", `${a.crystalBadge} ${a.crystalRightBottom}`)
              ])
            ])
          ])
        ]
      ) : null;
    }
  }), O = r({
    name: "WinterFrostSettingsShell",
    props: {
      isDark: { type: Boolean, default: !0 },
      activeTab: { type: String, default: "" },
      panelClass: { type: String, default: "" }
    },
    setup(d, x) {
      const R = `wf-md-${++_}`, T = l(() => A(d.isDark !== !1));
      return () => {
        const p = n.value;
        return e(
          "div",
          {
            class: a.modalWrap,
            style: T.value,
            "data-wf-modal": p ? "on" : "off"
          },
          [
            p ? e(
              "div",
              {
                class: a.modalSnowField,
                "data-wf-modal-snow": "true",
                "aria-hidden": "true"
              },
              B(e, tt, C, c.value)
            ) : null,
            p ? e("div", { class: a.modalSnowCap, "data-wf-modal-cap": "true", "aria-hidden": "true" }) : null,
            x.slots.default?.(),
            p ? e("div", { class: a.modalFrostOverlay, "data-wf-modal-frost": "true", "aria-hidden": "true" }, [
              e("div", { class: a.modalTopSheen }),
              e("div", { class: a.modalCornerTopLeft, "data-wf-modal-corner": "top-left" }, [
                y(e, R, "tl", it, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ]),
              e("div", { class: a.modalCornerBottomRight, "data-wf-modal-corner": "bottom-right" }, [
                y(e, R, "br", dt, {
                  svgClass: a.cornerSvg,
                  specularClass: a.crackSpecular
                })
              ])
            ]) : null
          ]
        );
      };
    }
  }), W = [
    t.slots.contribute("conversation.input.ornament", {
      key: "winter-frost-ornament",
      component: F
    }),
    t.slots.contribute("conversation.sidebar.surface", {
      key: "winter-frost-sidebar",
      component: S
    }),
    t.slots.contribute("app.background.surface", {
      key: "winter-frost-background",
      component: $
    }),
    t.slots.contribute("settings.modal.shell", {
      key: "winter-frost-settings-shell",
      component: O
    })
  ];
  return () => {
    for (u = !0, m(); W.length > 0; ) W.pop()?.();
  };
}
export {
  fe as apply,
  fe as default
};
