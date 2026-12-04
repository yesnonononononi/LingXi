/* #bundle-source-hash: 01a4d18f4028ec2c9857c0b0ec75accc8fc74c7b */
function E(t) {
  let o = t >>> 0;
  return () => (o = Math.imul(1664525, o) + 1013904223 >>> 0, o / 4294967296);
}
function h(t) {
  return Number(t.toFixed(2));
}
function G(t) {
  return t * Math.PI / 180;
}
function C(t, o, e) {
  return Math.max(o, Math.min(e, t));
}
function K(t, o) {
  return Math.hypot(t.x - o.x, t.y - o.y);
}
function P(t, o) {
  const [e, s] = o, n = t === "tl" || t === "bl", a = t === "tl" || t === "tr";
  return {
    ox: n ? 0 : e,
    oy: a ? 0 : s,
    sx: n ? 1 : -1,
    sy: a ? 1 : -1
  };
}
function X(t, o, e, s) {
  const n = P(t, o);
  return {
    x: n.ox + n.sx * e * o[0],
    y: n.oy + n.sy * s * o[1]
  };
}
function q(t, o) {
  const e = P(t, o);
  return Math.atan2(e.sy * Math.min(o[0], o[1]), e.sx * Math.min(o[0], o[1])) * 180 / Math.PI;
}
function O(t) {
  const o = t[t.length - 1], e = [], s = [];
  for (let c = 0; c < t.length - 1; c += 1) {
    const f = t[c];
    e.push({ x: f.x + f.nx * f.half, y: f.y + f.ny * f.half }), s.push({ x: f.x - f.nx * f.half, y: f.y - f.ny * f.half });
  }
  const n = { x: o.x, y: o.y }, a = [...e, n, ...s.reverse()];
  let l = `M${h(a[0].x)} ${h(a[0].y)}`;
  for (let c = 1; c < a.length; c += 1)
    l += `L${h(a[c].x)} ${h(a[c].y)}`;
  return `${l}Z`;
}
function V(t, o = 0) {
  const e = o / Math.SQRT2, s = t[0];
  let n = `M${h(s.x - e)} ${h(s.y - e)}`;
  for (let a = 1; a < t.length; a += 1) {
    const l = t[a];
    n += `L${h(l.x - e)} ${h(l.y - e)}`;
  }
  return n;
}
function _(t) {
  const { start: o, angleDeg: e, length: s, rootWidth: n, segments: a, bendDeg: l, box: c, rand: f } = t, [u, p] = c, r = 2.5, d = [], b = [];
  let m = 0;
  for (let k = 0; k < a; k += 1) {
    const v = 0.62 + f() * 0.78;
    b.push(v), m += v;
  }
  let g = e, x = C(o.x, 0.2, u - 0.2), w = C(o.y, 0.2, p - 0.2), R = 0;
  for (let k = 0; k <= a; k += 1) {
    const v = R / Math.max(s, 1), M = G(g), T = v < 0.12 ? 1 + (0.12 - v) * 0.45 : 1, S = k === a ? 0 : Math.max(0.04, n / 2 * Math.pow(1 - v, 1.6) * T);
    if (d.push({ x, y: w, nx: -Math.sin(M), ny: Math.cos(M), half: S }), k === a) break;
    const y = b[k] / m * s, L = (k % 2 === 0 ? 1 : -1) * (0.28 + f() * 0.72) * l + (f() - 0.5) * l * 0.7;
    g += L;
    const D = G(g), I = C(x + Math.cos(D) * y, r, u - r), U = C(w + Math.sin(D) * y, r, p - r);
    R += Math.hypot(I - x, U - w), x = I, w = U;
  }
  return d;
}
function Q(t, o, e, s) {
  const { corner: n, box: a } = t, [l, c] = a, f = Math.min(l, c), u = t.cornerInset ?? 0, p = P(n, a), r = q(n, a), d = e <= 1 ? 0.5 : o / (e - 1), b = C(d + (s() - 0.5) * (0.35 / Math.max(e, 2)), 0.04, 0.96);
  let m = 0, g = 0;
  if (u > 0) {
    const v = (0.12 + b * 0.76) * (Math.PI / 2), M = u * (0.85 + s() * 0.3);
    m = Math.max(0.8, (1 - Math.sin(v)) * M * 1.45), g = Math.max(0.8, (1 - Math.cos(v)) * M * 1.45);
  }
  const x = (Math.abs(b - 0.5) * 2) ** 1.35 * f * (0.24 + s() * 0.18);
  b < 0.45 ? m += x : b > 0.55 && (g += x);
  const w = {
    x: C(p.ox + p.sx * m, 0.5, l - 0.5),
    y: C(p.oy + p.sy * g, 0.5, c - 0.5)
  }, R = (b - 0.5) * 62 + (s() - 0.5) * 9, k = r + R * (p.sx * p.sy);
  return { start: w, angleDeg: k };
}
function J(t, o, e, s) {
  const { blueprint: n, rand: a, veins: l, branchNodes: c, corridorPoints: f } = s, u = [1, 2, 3].filter((r) => r < t.length - 1);
  if (u.length === 0) return;
  let p = a() < 0.5 ? 1 : -1;
  for (const r of u) {
    if (a() > (r === 1 ? 0.72 : 0.45)) continue;
    const d = t[r], b = t[r + 1], m = Math.atan2(b.y - d.y, b.x - d.x) * 180 / Math.PI, g = p * -1;
    p = g;
    const x = m + g * (28 + a() * 18), w = e * (0.18 + a() * 0.12) * (r === 1 ? 1 : 0.78);
    if (w < 3.6) continue;
    const R = Math.max(0.32, o * (0.32 + a() * 0.12)), k = _({
      start: { x: d.x, y: d.y },
      angleDeg: x,
      length: w,
      rootWidth: R,
      segments: 3,
      bendDeg: 10,
      box: n.box,
      rand: a
    });
    l.push({ d: O(k), layer: "secondary" });
    const v = k[Math.min(1, k.length - 1)];
    c.push({ x: v.x, y: v.y });
    for (const M of k) f.push({ x: M.x, y: M.y });
    if (a() < 0.58 && k.length >= 3) {
      const M = k[1], T = x - g * (22 + a() * 20), S = w * (0.32 + a() * 0.22);
      if (S >= 2.6) {
        const y = _({
          start: { x: M.x, y: M.y },
          angleDeg: T,
          length: S,
          rootWidth: 0.34 + a() * 0.12,
          segments: 2,
          bendDeg: 9,
          box: n.box,
          rand: a
        });
        l.push({ d: O(y), layer: "hairline" });
      }
    }
  }
}
function Z(t, o) {
  const { rand: e, veins: s, box: n } = { rand: o.rand, veins: o.veins, box: o.blueprint.box };
  let a = 0;
  for (let l = 0; l < t.length - 1 && a < 2; l += 1) {
    const c = t[l].samples, f = t[l + 1].samples, u = Math.min(c.length - 2, 1 + l % 2), p = Math.min(f.length - 2, 1 + (l + 1) % 2), r = c[u], d = f[p];
    if (!r || !d) continue;
    const b = K(r, d);
    if (b < 5 || b > Math.min(n[0], n[1]) * 0.34 || e() > 0.68) continue;
    const m = Math.atan2(d.y - r.y, d.x - r.x) * 180 / Math.PI, g = _({
      start: { x: r.x, y: r.y },
      angleDeg: m,
      length: b * (0.86 + e() * 0.14),
      rootWidth: 0.34 + e() * 0.14,
      segments: 2,
      bendDeg: 9,
      box: n,
      rand: e
    });
    s.push({ d: O(g), layer: "secondary" }), a += 1;
  }
}
function tt(t, o, e) {
  const { corner: s, box: n, edgeFrost: a } = t, [l, c] = n, f = Math.min(l, c), u = P(s, n), p = t.cornerInset ?? 0;
  for (let r = 0; r < a; r += 1) {
    const d = r % 2 === 0, b = Math.pow((r + e() * 0.65) / Math.max(a, 1), 1.6), m = Math.pow(1 - b, 1.5), g = f * 0.16 * (0.28 + 0.72 * m) * (0.75 + e() * 0.45);
    if (g < 2.2) continue;
    const x = p * 0.9 + b * (d ? l * 0.76 : c * 0.76), w = d ? { x: C(u.ox + u.sx * x, 0.5, l - 0.5), y: C(u.oy + u.sy * 0.4, 0.5, c - 0.5) } : { x: C(u.ox + u.sx * 0.4, 0.5, l - 0.5), y: C(u.oy + u.sy * x, 0.5, c - 0.5) }, R = d ? Math.atan2(u.sy, u.sx * 0.28) * 180 / Math.PI : Math.atan2(u.sy * 0.28, u.sx) * 180 / Math.PI, k = _({
      start: w,
      angleDeg: R + (e() - 0.5) * 14,
      length: g,
      rootWidth: 0.48 + m * 0.38,
      segments: 2,
      bendDeg: 9,
      box: n,
      rand: e
    });
    o.push({ d: O(k), layer: "hairline" });
  }
}
function et(t, o, e) {
  const s = [], n = P(t.corner, t.box), a = t.cornerInset ?? 0, l = {
    x: h(n.ox + n.sx * Math.max(0.5, a * 0.55)),
    y: h(n.oy + n.sy * Math.max(0.5, a * 0.55))
  };
  for (let c = 0; c < o.length - 1; c += 1) {
    const f = o[c], u = o[c + 1], p = f.samples[1], r = u.samples[1];
    if (!p || !r) continue;
    const b = [l, f.startPoint, p, r, u.startPoint].map((g) => `${h(g.x)},${h(g.y)}`).join(" "), m = h(0.024 + e() * 0.031);
    s.push({ points: b, opacity: m });
  }
  return s;
}
function at(t, o, e, s) {
  const n = [], [a, l] = t.box, c = Math.min(a, l), f = Math.max(16, c * 0.24), u = 2, p = [];
  for (const d of o) {
    if (p.length >= u) break;
    const b = C(d.x, 4, a - 4), m = C(d.y, 4, l - 4);
    p.some((g) => Math.hypot(g.x - b, g.y - m) < f) || (p.push({ x: b, y: m }), n.push({
      x: h(b),
      y: h(m),
      r: h(0.62 + s() * 0.3),
      opacity: h(0.55 + s() * 0.25),
      sparkle: !0
    }));
  }
  const r = Math.max(0, t.dust - p.length);
  for (let d = 0; d < r; d += 1) {
    let b, m;
    if (e.length > 0 && s() < 0.6) {
      const g = e[Math.floor(s() * Math.min(e.length, 10))], x = 3.8;
      b = C(g.x + (s() - 0.5) * x * 2, 1, a - 1), m = C(g.y + (s() - 0.5) * x * 2, 1, l - 1);
    } else {
      const g = d % 2 === 0, x = Math.pow(s(), 2.4) * 0.62, w = Math.pow(s(), 2.8) * 0.22, R = X(t.corner, t.box, g ? x : w, g ? w : x);
      b = R.x, m = R.y;
    }
    n.push({
      x: h(b),
      y: h(m),
      r: h(0.28 + s() * 0.52),
      opacity: h(0.16 + s() * 0.42)
    });
  }
  return n;
}
function ot(t) {
  const o = E(t.seed), [e, s] = t.box, n = Math.min(e, s), a = {
    blueprint: t,
    rand: o,
    veins: [],
    glows: [],
    specular: [],
    branchNodes: [],
    corridorPoints: []
  }, l = [], c = Math.max(2, t.veins);
  for (let r = 0; r < c; r += 1) {
    const { start: d, angleDeg: b } = Q(t, r, c, o), m = 1 - Math.abs(r / Math.max(1, c - 1) - 0.5) * 0.55, g = n * t.reach * m * (0.86 + o() * 0.28), x = G(b), w = Math.cos(x), R = Math.sin(x), k = w > 0.05 ? (e * 0.78 - d.x) / w : w < -0.05 ? (d.x - e * 0.22) / -w : n, v = R > 0.05 ? (s * 0.78 - d.y) / R : R < -0.05 ? (d.y - s * 0.22) / -R : n, M = Math.max(10, Math.min(g, k * 0.82, v * 0.82)), T = t.width * (0.76 + m * 0.3) * (0.9 + o() * 0.18), S = _({
      start: d,
      angleDeg: b,
      length: M,
      rootWidth: T,
      segments: 5 + r % 2,
      bendDeg: 11,
      box: t.box,
      rand: o
    });
    l.push({ samples: S, startPoint: d }), a.veins.push({ d: O(S), layer: "primary" }), a.glows.push(V(S, 0)), a.specular.push(V(S, 0.32));
    for (const y of S) a.corridorPoints.push({ x: y.x, y: y.y });
    J(S, T, M, a);
  }
  Z(l, a), tt(t, a.veins, o);
  const f = [
    ...a.veins.filter((r) => r.layer === "hairline"),
    ...a.veins.filter((r) => r.layer === "secondary"),
    ...a.veins.filter((r) => r.layer === "primary")
  ], u = et(t, l, o), p = at(t, a.branchNodes, a.corridorPoints, o);
  return {
    shards: u,
    veins: f,
    glows: a.glows,
    specular: a.specular,
    particles: p
  };
}
function A(t, o, e) {
  const s = E(t), n = [];
  for (const a of o)
    for (let l = 0; l < a.count; l += 1) {
      const c = (l + 0.5) / a.count * 92 + 4, f = (s() - 0.5) * (82 / a.count), u = Number(Math.max(2, Math.min(98, c + f)).toFixed(2)), p = Number((a.sizeRange[0] + s() * (a.sizeRange[1] - a.sizeRange[0])).toFixed(2)), r = Number((a.alphaRange[0] + s() * (a.alphaRange[1] - a.alphaRange[0])).toFixed(2)), d = Number((a.durRange[0] + s() * (a.durRange[1] - a.durRange[0])).toFixed(2)), b = Number((-s() * d).toFixed(2)), m = Number((a.driftRange[0] + s() * (a.driftRange[1] - a.driftRange[0])).toFixed(1)), g = Math.round(8 + s() * e);
      n.push({ x: u, size: p, alpha: r, duration: d, delay: b, drift: m, staticY: g, depth: a.depth });
    }
  return n;
}
function $(t) {
  const [o, e] = t.blueprint.box, s = ot(t.blueprint), n = t.blueprint.corner === "tl" || t.blueprint.corner === "bl", a = t.blueprint.corner === "tl" || t.blueprint.corner === "tr", l = n ? 0 : o, c = a ? 0 : e, f = n ? "xMin" : "xMax", u = a ? "YMin" : "YMax", p = t.hazeScale ?? 0.94, r = t.fadeScale ?? 0.8;
  return {
    viewBox: `0 0 ${o} ${e}`,
    hazeCx: l,
    hazeCy: c,
    hazeRx: Number((o * p).toFixed(1)),
    hazeRy: Number((e * p).toFixed(1)),
    maskCx: l,
    maskCy: c,
    maskRx: Number((o * r).toFixed(1)),
    maskRy: Number((e * r).toFixed(1)),
    specularWidth: t.specularWidth,
    fit: `${f}${u} slice`,
    growth: s
  };
}
function st(t) {
  return t === "primary" ? "var(--wf-crack-main)" : t === "secondary" ? "var(--wf-crack-sub)" : "var(--wf-crack-hairline)";
}
function rt(t, o, e) {
  const s = h(e * 0.24), n = h(e);
  return `M${h(t)} ${h(o - n)}L${h(t + s)} ${h(o - s)}L${h(t + n)} ${h(o)}L${h(t + s)} ${h(o + s)}L${h(t)} ${h(o + n)}L${h(t - s)} ${h(o + s)}L${h(t - n)} ${h(o)}L${h(t - s)} ${h(o - s)}Z`;
}
const nt = A(
  20261204,
  [
    { depth: "far", count: 14, sizeRange: [1.6, 2.4], alphaRange: [0.34, 0.56], durRange: [9.5, 13], driftRange: [-8, 8] },
    { depth: "mid", count: 11, sizeRange: [2.3, 3.4], alphaRange: [0.54, 0.78], durRange: [7, 9.6], driftRange: [-13, 13] },
    { depth: "near", count: 7, sizeRange: [3.2, 4.4], alphaRange: [0.74, 0.94], durRange: [5.5, 7.2], driftRange: [-18, 18] }
  ],
  124
), lt = A(
  30261205,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-10, 12] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-14, 16] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-16, 18] }
  ],
  520
), it = A(
  40261206,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-12, 10] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-16, 14] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-18, 16] }
  ],
  520
), ct = A(
  50261201,
  [
    { depth: "far", count: 4, sizeRange: [1.2, 1.8], alphaRange: [0.22, 0.38], durRange: [9.2, 12.6], driftRange: [-5, 6] },
    { depth: "mid", count: 2, sizeRange: [1.8, 2.4], alphaRange: [0.34, 0.5], durRange: [7.4, 9.6], driftRange: [-7, 7] }
  ],
  108
), dt = A(
  50261207,
  [
    { depth: "far", count: 5, sizeRange: [1.3, 1.9], alphaRange: [0.22, 0.4], durRange: [10.5, 14.5], driftRange: [-6, 6] },
    { depth: "mid", count: 3, sizeRange: [1.9, 2.6], alphaRange: [0.34, 0.52], durRange: [8.2, 11.2], driftRange: [-9, 9] }
  ],
  130
), ft = A(
  60261208,
  [
    { depth: "far", count: 8, sizeRange: [1.5, 2.2], alphaRange: [0.3, 0.5], durRange: [8.5, 11.5], driftRange: [-8, 8] },
    { depth: "mid", count: 6, sizeRange: [2.2, 3], alphaRange: [0.46, 0.72], durRange: [6.4, 8.6], driftRange: [-11, 11] },
    { depth: "near", count: 4, sizeRange: [2.9, 3.8], alphaRange: [0.64, 0.86], durRange: [5, 6.8], driftRange: [-14, 14] }
  ],
  56
), gt = $({
  blueprint: { corner: "tr", box: [118, 64], seed: 1201, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 4 },
  specularWidth: 0.4
}), ut = $({
  blueprint: { corner: "bl", box: [104, 56], seed: 2203, veins: 3, reach: 0.52, width: 1, edgeFrost: 5, dust: 10, cornerInset: 4 },
  specularWidth: 0.38
}), pt = $({
  blueprint: { corner: "tr", box: [88, 72], seed: 3307, veins: 3, reach: 0.5, width: 1, edgeFrost: 5, dust: 12, cornerInset: 0 },
  specularWidth: 0.38
}), ht = $({
  blueprint: { corner: "bl", box: [106, 84], seed: 4409, veins: 3, reach: 0.5, width: 1, edgeFrost: 5, dust: 12, cornerInset: 0 },
  specularWidth: 0.38
}), mt = $({
  blueprint: { corner: "tl", box: [120, 120], seed: 5511, veins: 4, reach: 0.5, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), bt = $({
  blueprint: { corner: "bl", box: [120, 120], seed: 6613, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), wt = $({
  blueprint: { corner: "tr", box: [120, 120], seed: 7717, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), yt = $({
  blueprint: { corner: "br", box: [120, 120], seed: 8819, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), xt = $({
  blueprint: { corner: "tl", box: [122, 66], seed: 9923, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 6 },
  specularWidth: 0.42
}), kt = $({
  blueprint: { corner: "br", box: [136, 74], seed: 10233, veins: 4, reach: 0.52, width: 1.08, edgeFrost: 6, dust: 14, cornerInset: 6 },
  specularWidth: 0.42
});
function F(t, o, e, s, n) {
  const a = `${o}-${e}-haze`, l = `${o}-${e}-fade`, c = `${o}-${e}-mask`, { growth: f } = s, u = f.particles.filter((r) => !r.sparkle), p = f.particles.filter((r) => r.sparkle);
  return t(
    "svg",
    {
      class: n?.svgClass,
      viewBox: s.viewBox,
      preserveAspectRatio: s.fit,
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t(
          "radialGradient",
          {
            id: a,
            cx: 0,
            cy: 0,
            r: 1,
            gradientUnits: "userSpaceOnUse",
            gradientTransform: `translate(${s.hazeCx} ${s.hazeCy}) scale(${s.hazeRx} ${s.hazeRy})`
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
            id: l,
            cx: 0,
            cy: 0,
            r: 1,
            gradientUnits: "userSpaceOnUse",
            gradientTransform: `translate(${s.maskCx} ${s.maskCy}) scale(${s.maskRx} ${s.maskRy})`
          },
          [
            t("stop", { offset: "0%", "stop-color": "#ffffff", "stop-opacity": "1" }),
            t("stop", { offset: "32%", "stop-color": "#ffffff", "stop-opacity": "0.72" }),
            t("stop", { offset: "64%", "stop-color": "#ffffff", "stop-opacity": "0.18" }),
            t("stop", { offset: "100%", "stop-color": "#ffffff", "stop-opacity": "0" })
          ]
        ),
        t("mask", { id: c }, [
          t("rect", { x: 0, y: 0, width: "100%", height: "100%", fill: `url(#${l})` })
        ])
      ]),
      t("g", { mask: `url(#${c})` }, [
        t("g", { class: n?.blendClass }, [
          t("rect", { x: 0, y: 0, width: "100%", height: "100%", fill: `url(#${a})` }),
          ...f.shards.map(
            (r, d) => t("polygon", {
              key: `shard-${d}`,
              points: r.points,
              fill: "var(--wf-shard-fill)",
              opacity: r.opacity
            })
          ),
          ...f.glows.map(
            (r, d) => t("path", {
              key: `glow-${d}`,
              d: r,
              fill: "none",
              stroke: "var(--wf-crack-glow)",
              "stroke-width": h(s.specularWidth * 2.8),
              "stroke-linecap": "round",
              "stroke-linejoin": "round"
            })
          ),
          ...f.veins.map(
            (r, d) => t("path", {
              key: `vein-${d}`,
              d: r.d,
              fill: st(r.layer)
            })
          ),
          ...u.map(
            (r, d) => t("circle", {
              key: `pt-${d}`,
              cx: r.x,
              cy: r.y,
              r: r.r,
              fill: "var(--wf-frost-dust)",
              opacity: r.opacity
            })
          )
        ]),
        t("g", { class: n?.highlightClass }, [
          t(
            "g",
            { class: n?.specularClass },
            f.specular.map(
              (r, d) => t("path", {
                key: `spec-${d}`,
                d: r,
                fill: "none",
                stroke: "var(--wf-crack-specular)",
                "stroke-width": s.specularWidth,
                "stroke-linecap": "round",
                "stroke-linejoin": "round"
              })
            )
          ),
          ...p.map(
            (r, d) => t("path", {
              key: `sp-${d}`,
              class: n?.sparkleClass,
              d: rt(r.x, r.y, r.r * 1.45),
              fill: "var(--wf-sparkle-fill)",
              opacity: r.opacity
            })
          )
        ])
      ])
    ]
  );
}
function z(t, o, e, s) {
  const n = `${o}-${e}-glow`, a = [0, 60, 120, 180, 240, 300];
  return t(
    "svg",
    {
      class: s,
      viewBox: "0 0 80 80",
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t("radialGradient", { id: n, cx: "50%", cy: "50%", r: "50%" }, [
          t("stop", { offset: "0%", "stop-color": "var(--wf-crystal-glow)" }),
          t("stop", { offset: "100%", "stop-color": "transparent" })
        ])
      ]),
      t("circle", { cx: 40, cy: 40, r: 34, fill: `url(#${n})` }),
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
          ...a.map(
            (l) => t(
              "g",
              { key: l, transform: `rotate(${l} 40 40)` },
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
function W(t, o, e, s, n) {
  const a = { far: [], mid: [], near: [] };
  for (const l of o)
    a[l.depth].push(l);
  return ["far", "mid", "near"].map(
    (l) => t(
      "div",
      { key: l, class: e.layerClass },
      a[l].map((c, f) => {
        const u = n?.staticUsePercent ? "%" : "px", p = n?.staticUsePercent ? Math.min(92, Math.max(6, Math.round(c.staticY / 560 * 100))) : c.staticY, r = {
          "--wf-x": `${c.x}%`,
          "--wf-size": `${c.size}px`,
          "--wf-alpha": String(c.alpha),
          "--wf-static-y": `${p}${u}`
        };
        return s || (r["--wf-dur"] = `${c.duration}s`, r["--wf-delay"] = `${c.delay}s`, r["--wf-drift"] = `${c.drift}px`), t("span", {
          key: `${l}-${f}`,
          class: [e.flakeClass, e.depthClassMap[l]],
          style: r
        });
      })
    )
  );
}
function Rt(t, o, e) {
  const s = Math.max(0, Math.min(1, (e - t) / (o - t)));
  return s * s * (3 - 2 * s);
}
function vt(t, o, e, s, n, a) {
  const l = [];
  for (let m = 0; m < t.moundCount; m += 1) {
    const x = 0.06 + (m + 0.25 + a() * 0.55) / t.moundCount * 0.88, w = t.sigmaRange[0] + a() * (t.sigmaRange[1] - t.sigmaRange[0]), R = t.minHeight + a() * (t.maxHeight - t.minHeight);
    l.push({ center: x, sigma: w, height: R });
  }
  const c = a() * Math.PI * 2, f = a() * Math.PI * 2, u = 44, p = [];
  for (let m = 0; m < u; m += 1) {
    const g = m / (u - 1), x = h(g * o), w = Math.pow(Math.sin(Math.PI * g), 0.44), R = n ? 0.44 + 0.56 * Rt(0.06, 0.28, g) : 1;
    let k = 0;
    for (const S of l) {
      const y = (g - S.center) / S.sigma;
      k += S.height * Math.exp(-0.5 * y * y);
    }
    const v = 1.05 * Math.sin(g * Math.PI * 7 + c) + 0.65 * Math.cos(g * Math.PI * 13 + f), M = Math.max(t.baseLip, k + v + t.baseLip), T = Math.min(e - 1.2, M * w * R);
    p.push({ x, y: h(e - T) });
  }
  let r = `M0 ${s}`;
  const d = p[0];
  r += `Q0 ${e} ${d.x} ${d.y}`;
  for (let m = 1; m < p.length - 1; m += 1) {
    const g = p[m], x = p[m + 1], w = h((g.x + x.x) / 2), R = h((g.y + x.y) / 2);
    r += `Q${g.x} ${g.y} ${w} ${R}`;
  }
  const b = p[p.length - 1];
  return r += `L${b.x} ${b.y}Q${o} ${e} ${o} ${s}Z`, r;
}
function j(t) {
  const n = E(t.seed), a = !!t.leftClearance;
  return {
    viewBox: "0 0 420 26",
    layers: [
      { key: "back", moundCount: 5, minHeight: 6.4, maxHeight: 14.2, sigmaRange: [0.08, 0.13], baseLip: 2.5 },
      { key: "mid", moundCount: 6, minHeight: 7, maxHeight: 16.8, sigmaRange: [0.055, 0.1], baseLip: 1.8 },
      { key: "front", moundCount: 7, minHeight: 6.2, maxHeight: 15.6, sigmaRange: [0.04, 0.078], baseLip: 1.1 }
    ].map((c) => ({
      key: c.key,
      d: vt(c, 420, 24, 26, a, n)
    }))
  };
}
const Mt = j({ seed: 71024, leftClearance: !0 }), St = j({ seed: 82048, leftClearance: !1 });
function Ct(t, o) {
  return o === "back" ? [
    t("stop", { offset: "0%", "stop-color": "var(--wf-cap-shadow)" }),
    t("stop", { offset: "68%", "stop-color": "var(--wf-cap-mid)" }),
    t("stop", { offset: "100%", "stop-color": "var(--wf-cap-base)" })
  ] : o === "mid" ? [
    t("stop", { offset: "0%", "stop-color": "var(--wf-cap-top)" }),
    t("stop", { offset: "56%", "stop-color": "var(--wf-cap-mid)" }),
    t("stop", { offset: "100%", "stop-color": "var(--wf-cap-base)" })
  ] : [
    t("stop", { offset: "0%", "stop-color": "var(--wf-cap-crest)" }),
    t("stop", { offset: "46%", "stop-color": "var(--wf-cap-top)" }),
    t("stop", { offset: "100%", "stop-color": "var(--wf-cap-mid)" })
  ];
}
function Y(t, o, e, s, n) {
  return s.layers.map((a) => {
    const l = `${o}-${e}-${a.key}`;
    return t(
      "svg",
      {
        key: a.key,
        class: [n.svgClass, n.layerClassMap[a.key]],
        viewBox: s.viewBox,
        preserveAspectRatio: "none",
        "aria-hidden": "true"
      },
      [
        t("defs", null, [
          t("linearGradient", { id: l, x1: "0", y1: "0", x2: "0", y2: "1" }, Ct(t, a.key))
        ]),
        t("path", { d: a.d, fill: `url(#${l})` })
      ]
    );
  });
}
const Lt = "lx-frost-module-ornamentWrap-A4vgN", Tt = "lx-frost-module-snowField-fm5zz", Ft = "lx-frost-module-snowLayer-l904F", $t = "lx-frost-module-flake-Be7zx", Bt = "lx-frost-module-flakeFar-r-03v", Dt = "lx-frost-module-flakeMid-Eb3W5", It = "lx-frost-module-flakeNear-Zyfko", Wt = "lx-frost-module-snowCap-MJveU", At = "lx-frost-module-snowDriftSvg-dJ7JP", zt = "lx-frost-module-snowDriftBack-02IGW", Ot = "lx-frost-module-snowDriftMid-sBpL4", _t = "lx-frost-module-snowDriftFront-fcAAC", Pt = "lx-frost-module-modalSnowCap-0fuqd", Nt = "lx-frost-module-frostOverlay--1pAl", Ht = "lx-frost-module-frostBlendLayer-dQyjE", Gt = "lx-frost-module-frostHighlightLayer-lkthv", Et = "lx-frost-module-cornerTopRight-QKyoD", Ut = "lx-frost-module-cornerBottomLeft-UJIjV", Vt = "lx-frost-module-cornerSvg-v7Vqa", Yt = "lx-frost-module-crackSpecular-cM5-H", jt = "lx-frost-module-crackSparkle-88-98", Kt = "lx-frost-module-sidebarWrap-Hul0f", Xt = "lx-frost-module-sidebarBackdropDecor-dAFqS", qt = "lx-frost-module-sidebarGlassVeil-hgvYO", Qt = "lx-frost-module-sidebarTopGlow-lcTpr", Jt = "lx-frost-module-sidebarTopSnowBox-T5I4n", Zt = "lx-frost-module-sidebarTopFlake-B6u2u", te = "lx-frost-module-sidebarTopRight-ntJUP", ee = "lx-frost-module-sidebarCrystalAccent-4s9Ls", ae = "lx-frost-module-sidebarCrystalSvg-DYhqB", oe = "lx-frost-module-sidebarBottomMist-IWpaZ", se = "lx-frost-module-sidebarBottomLeft-clrxq", re = "lx-frost-module-sidebarMotesBox-NmUJX", ne = "lx-frost-module-sidebarMote-rTkyH", le = "lx-frost-module-sidebarIceRim-3mKDa", ie = "lx-frost-module-sidebarIceRimGlint-FG8eJ", ce = "lx-frost-module-bgStage-On74b", de = "lx-frost-module-bgCenterVoid--cpQC", fe = "lx-frost-module-bgFlankLeft-iZAQD", ge = "lx-frost-module-bgFlankRight-bVMeE", ue = "lx-frost-module-flankContent-6ya1B", pe = "lx-frost-module-flankAuroraLeft-F3Sv2", he = "lx-frost-module-flankAuroraRight-T-3h8", me = "lx-frost-module-flankSnowWrapLeft-q2yMT", be = "lx-frost-module-flankSnowWrapRight-pkd1M", we = "lx-frost-module-flankFlake-MlqST", ye = "lx-frost-module-flankCornerTopLeft-FrjMz", xe = "lx-frost-module-flankCornerBottomLeft--rNH6", ke = "lx-frost-module-flankCornerTopRight-yhDMe", Re = "lx-frost-module-flankCornerBottomRight-mvxek", ve = "lx-frost-module-flankCrystalLayer-BUoyg", Me = "lx-frost-module-crystalBadge-Hnl46", Se = "lx-frost-module-crystalLeftTop-mDoIn", Ce = "lx-frost-module-crystalLeftBottom-X0KsM", Le = "lx-frost-module-crystalRightTop-m2ySe", Te = "lx-frost-module-crystalRightBottom-DNfn6", Fe = "lx-frost-module-modalWrap-R002f", $e = "lx-frost-module-modalSnowField-jZj7c", Be = "lx-frost-module-modalFlake-W5b-v", De = "lx-frost-module-modalFrostOverlay-o-MIO", Ie = "lx-frost-module-modalTopSheen-wg4Rr", We = "lx-frost-module-modalCornerTopLeft-r-Rwm", Ae = "lx-frost-module-modalCornerBottomRight-SOPBW", i = {
  ornamentWrap: Lt,
  snowField: Tt,
  snowLayer: Ft,
  flake: $t,
  flakeFar: Bt,
  flakeMid: Dt,
  flakeNear: It,
  snowCap: Wt,
  snowDriftSvg: At,
  snowDriftBack: zt,
  snowDriftMid: Ot,
  snowDriftFront: _t,
  modalSnowCap: Pt,
  frostOverlay: Nt,
  frostBlendLayer: Ht,
  frostHighlightLayer: Gt,
  cornerTopRight: Et,
  cornerBottomLeft: Ut,
  cornerSvg: Vt,
  crackSpecular: Yt,
  crackSparkle: jt,
  sidebarWrap: Kt,
  sidebarBackdropDecor: Xt,
  sidebarGlassVeil: qt,
  sidebarTopGlow: Qt,
  sidebarTopSnowBox: Jt,
  sidebarTopFlake: Zt,
  sidebarTopRight: te,
  sidebarCrystalAccent: ee,
  sidebarCrystalSvg: ae,
  sidebarBottomMist: oe,
  sidebarBottomLeft: se,
  sidebarMotesBox: re,
  sidebarMote: ne,
  sidebarIceRim: le,
  sidebarIceRimGlint: ie,
  bgStage: ce,
  bgCenterVoid: de,
  bgFlankLeft: fe,
  bgFlankRight: ge,
  flankContent: ue,
  flankAuroraLeft: pe,
  flankAuroraRight: he,
  flankSnowWrapLeft: me,
  flankSnowWrapRight: be,
  flankFlake: we,
  flankCornerTopLeft: ye,
  flankCornerBottomLeft: xe,
  flankCornerTopRight: ke,
  flankCornerBottomRight: Re,
  flankCrystalLayer: ve,
  crystalBadge: Me,
  crystalLeftTop: Se,
  crystalLeftBottom: Ce,
  crystalRightTop: Le,
  crystalRightBottom: Te,
  modalWrap: Fe,
  modalSnowField: $e,
  modalFlake: Be,
  modalFrostOverlay: De,
  modalTopSheen: Ie,
  modalCornerTopLeft: We,
  modalCornerBottomRight: Ae
};
function ze() {
  const t = globalThis.LingXi;
  if (!t?.vue) throw new Error("冬日霜雪插件: 宿主没有暴露 globalThis.LingXi.vue");
  return t.vue;
}
function N(t) {
  return t ? {
    "--wf-flake-color": "rgba(240, 248, 255, 0.90)",
    "--wf-flake-glow": "rgba(196, 232, 255, 0.44)",
    "--wf-cap-crest": "rgba(255, 255, 255, 0.96)",
    "--wf-cap-top": "rgba(244, 250, 255, 0.92)",
    "--wf-cap-mid": "rgba(216, 235, 255, 0.68)",
    "--wf-cap-shadow": "rgba(186, 222, 252, 0.62)",
    "--wf-cap-base": "rgba(168, 206, 240, 0.36)",
    "--wf-cap-glow": "rgba(192, 224, 255, 0.24)",
    "--wf-frost-blend": "screen",
    "--wf-frost-haze": "rgba(186, 224, 255, 0.13)",
    "--wf-frost-haze-mid": "rgba(156, 204, 246, 0.045)",
    "--wf-shard-fill": "rgba(196, 232, 255, 0.65)",
    "--wf-crack-glow": "rgba(128, 198, 255, 0.09)",
    "--wf-crack-main": "rgba(202, 232, 255, 0.30)",
    "--wf-crack-sub": "rgba(182, 218, 248, 0.17)",
    "--wf-crack-hairline": "rgba(170, 210, 244, 0.10)",
    "--wf-crack-specular": "rgba(244, 250, 255, 0.38)",
    "--wf-sparkle-fill": "rgba(240, 249, 255, 0.68)",
    "--wf-frost-dust": "rgba(220, 240, 255, 0.46)",
    "--wf-rim-glow": "rgba(212, 238, 255, 0.24)",
    "--wf-rim-line": "rgba(192, 230, 255, 0.16)",
    "--wf-rim-line-mid": "rgba(220, 243, 255, 0.32)",
    "--wf-rim-bright": "rgba(240, 250, 255, 0.64)",
    "--wf-rim-inner-glow": "rgba(166, 218, 255, 0.075)",
    "--wf-aurora-top": "rgba(148, 212, 255, 0.11)",
    "--wf-aurora-top-alt": "rgba(182, 226, 255, 0.08)",
    "--wf-aurora-side": "rgba(186, 226, 255, 0.065)",
    "--wf-sidebar-top-wash": "rgba(168, 218, 255, 0.055)",
    "--wf-sidebar-bottom-wash": "rgba(186, 226, 255, 0.06)",
    "--wf-sidebar-mist": "rgba(202, 234, 255, 0.11)",
    "--wf-sidebar-crystal-opacity": "0.32",
    "--wf-flank-edge-mist": "rgba(186, 226, 255, 0.075)",
    "--wf-crystal-stroke": "rgba(222, 242, 255, 0.36)",
    "--wf-crystal-glow": "rgba(186, 228, 255, 0.18)",
    "--wf-modal-sheen": "rgba(240, 248, 255, 0.34)"
  } : {
    "--wf-flake-color": "rgba(128, 174, 214, 0.86)",
    "--wf-flake-glow": "rgba(148, 196, 236, 0.38)",
    "--wf-cap-crest": "rgba(255, 255, 255, 0.98)",
    "--wf-cap-top": "rgba(232, 244, 255, 0.94)",
    "--wf-cap-mid": "rgba(192, 220, 246, 0.74)",
    "--wf-cap-shadow": "rgba(168, 206, 238, 0.72)",
    "--wf-cap-base": "rgba(148, 192, 228, 0.44)",
    "--wf-cap-glow": "rgba(120, 174, 224, 0.24)",
    "--wf-frost-blend": "multiply",
    "--wf-frost-haze": "rgba(140, 188, 228, 0.15)",
    "--wf-frost-haze-mid": "rgba(170, 208, 238, 0.06)",
    "--wf-shard-fill": "rgba(126, 178, 220, 0.58)",
    "--wf-crack-glow": "rgba(116, 174, 222, 0.11)",
    "--wf-crack-main": "rgba(68, 122, 172, 0.36)",
    "--wf-crack-sub": "rgba(92, 146, 194, 0.21)",
    "--wf-crack-hairline": "rgba(114, 166, 210, 0.13)",
    "--wf-crack-specular": "rgba(255, 255, 255, 0.64)",
    "--wf-sparkle-fill": "rgba(255, 255, 255, 0.76)",
    "--wf-frost-dust": "rgba(96, 152, 200, 0.48)",
    "--wf-rim-glow": "rgba(120, 174, 224, 0.26)",
    "--wf-rim-line": "rgba(110, 166, 216, 0.20)",
    "--wf-rim-line-mid": "rgba(84, 146, 206, 0.36)",
    "--wf-rim-bright": "rgba(255, 255, 255, 0.84)",
    "--wf-rim-inner-glow": "rgba(124, 180, 228, 0.10)",
    "--wf-aurora-top": "rgba(126, 184, 242, 0.15)",
    "--wf-aurora-top-alt": "rgba(156, 206, 250, 0.10)",
    "--wf-aurora-side": "rgba(165, 210, 248, 0.10)",
    "--wf-sidebar-top-wash": "rgba(132, 188, 240, 0.075)",
    "--wf-sidebar-bottom-wash": "rgba(132, 188, 240, 0.08)",
    "--wf-sidebar-mist": "rgba(132, 188, 242, 0.14)",
    "--wf-sidebar-crystal-opacity": "0.30",
    "--wf-flank-edge-mist": "rgba(147, 197, 253, 0.10)",
    "--wf-crystal-stroke": "rgba(104, 154, 198, 0.36)",
    "--wf-crystal-glow": "rgba(147, 197, 253, 0.22)",
    "--wf-modal-sheen": "rgba(148, 192, 228, 0.34)"
  };
}
let H = 0;
function Oe(t) {
  const { defineComponent: o, h: e, ref: s, computed: n, watch: a } = ze(), l = s(!1), c = s(t.theme ? t.theme.getSnapshot().scheme !== "light" : !0), f = s(!1);
  let u = !1;
  typeof t.system?.prefersReducedMotion == "function" && t.system.prefersReducedMotion().then((y) => {
    u || (l.value = !!y);
  }).catch(() => {
  });
  const p = t.theme ? t.theme.subscribe((y) => {
    u || (c.value = y.scheme !== "light");
  }) : () => {
  }, r = {
    far: i.flakeFar,
    mid: i.flakeMid,
    near: i.flakeNear
  }, d = {
    layerClass: i.snowLayer,
    flakeClass: i.flake,
    depthClassMap: r
  }, b = {
    layerClass: i.snowLayer,
    flakeClass: i.flankFlake,
    depthClassMap: r
  }, m = {
    layerClass: i.snowLayer,
    flakeClass: i.modalFlake,
    depthClassMap: r
  }, g = {
    layerClass: i.snowLayer,
    flakeClass: i.sidebarTopFlake,
    depthClassMap: r
  }, x = {
    layerClass: i.snowLayer,
    flakeClass: i.sidebarMote,
    depthClassMap: r
  }, w = {
    svgClass: i.cornerSvg,
    blendClass: i.frostBlendLayer,
    highlightClass: i.frostHighlightLayer,
    specularClass: i.crackSpecular,
    sparkleClass: i.crackSparkle
  }, R = {
    svgClass: i.snowDriftSvg,
    layerClassMap: {
      back: i.snowDriftBack,
      mid: i.snowDriftMid,
      front: i.snowDriftFront
    }
  }, k = o({
    name: "WinterFrostOrnament",
    props: {
      isDark: { type: Boolean, default: !0 },
      isSending: Boolean,
      maxed: Boolean
    },
    setup(y, B) {
      const L = `wf-in-${++H}`, D = n(() => N(y.isDark !== !1));
      return () => e(
        "div",
        {
          class: i.ornamentWrap,
          style: D.value,
          "data-wf-theme": y.isDark !== !1 ? "dark" : "light"
        },
        [
          e(
            "div",
            {
              class: i.snowField,
              "data-wf-snow": "true",
              "data-reduced-motion": l.value ? "true" : void 0,
              "aria-hidden": "true"
            },
            W(e, nt, d, l.value)
          ),
          e(
            "div",
            {
              class: i.snowCap,
              "data-wf-cap": "true",
              "data-reduced-motion": l.value ? "true" : void 0,
              "aria-hidden": "true"
            },
            Y(e, L, "cap", Mt, R)
          ),
          B.slots.default?.(),
          e("div", { class: i.frostOverlay, "data-wf-frost": "true", "aria-hidden": "true" }, [
            e("div", { class: i.cornerTopRight, "data-wf-corner": "top-right" }, [
              F(e, L, "tr", gt, w)
            ]),
            e("div", { class: i.cornerBottomLeft, "data-wf-corner": "bottom-left" }, [
              F(e, L, "bl", ut, w)
            ])
          ])
        ]
      );
    }
  }), v = o({
    name: "WinterFrostSidebarSurface",
    props: {
      isCollapsed: Boolean,
      isDark: { type: Boolean, default: !0 }
    },
    setup(y, B) {
      const L = `wf-sb-${++H}`, D = n(() => N(y.isDark !== !1));
      return a(
        () => !!y.isCollapsed,
        (I) => {
          f.value = I;
        },
        { immediate: !0 }
      ), () => {
        const I = !y.isCollapsed;
        return e(
          "div",
          {
            class: i.sidebarWrap,
            style: D.value,
            "data-wf-sidebar": "on",
            "data-wf-collapsed": y.isCollapsed ? "true" : "false"
          },
          [
            e("div", { class: i.sidebarBackdropDecor, "data-wf-sidebar-decor": "true", "aria-hidden": "true" }, [
              e("div", { class: i.sidebarGlassVeil }),
              e("div", { class: i.sidebarTopGlow }),
              I ? e(
                "div",
                { class: i.sidebarTopSnowBox, "data-wf-sidebar-top-snow": "true" },
                W(e, ct, g, l.value)
              ) : null,
              I ? e("div", { class: i.sidebarTopRight, "data-wf-sidebar-corner": "top-right" }, [
                F(e, L, "tr", pt, w)
              ]) : null,
              I ? e("div", { class: i.sidebarCrystalAccent, "data-wf-sidebar-crystal": "true" }, [
                z(e, L, "sb-accent", i.sidebarCrystalSvg)
              ]) : null,
              e("div", { class: i.sidebarBottomMist }),
              e("div", { class: i.sidebarBottomLeft, "data-wf-sidebar-corner": "bottom-left" }, [
                F(e, L, "bl", ht, w)
              ]),
              e(
                "div",
                { class: i.sidebarMotesBox },
                W(e, dt, x, l.value)
              ),
              e("div", { class: i.sidebarIceRim }),
              e("div", { class: i.sidebarIceRimGlint })
            ]),
            B.slots.default?.()
          ]
        );
      };
    }
  }), M = o({
    name: "WinterFrostBackground",
    setup() {
      const y = `wf-bg-${++H}`, B = n(() => ({
        ...N(c.value),
        "--wf-sidebar-w": f.value ? "64px" : "256px"
      }));
      return () => e(
        "div",
        {
          class: i.bgStage,
          style: B.value,
          "data-wf-bg": "true",
          "aria-hidden": "true"
        },
        [
          e("div", { class: i.bgFlankLeft, "data-wf-flank": "left" }, [
            e("div", { class: i.flankContent }, [
              e("div", { class: i.flankAuroraLeft }),
              e("div", { class: i.flankCornerTopLeft }, [
                F(e, y, "lt", mt, w)
              ]),
              e("div", { class: i.flankCornerBottomLeft }, [
                F(e, y, "lb", bt, w)
              ]),
              e(
                "div",
                { class: i.flankSnowWrapLeft },
                W(e, lt, b, l.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: i.flankCrystalLayer }, [
                z(e, y, "clt", `${i.crystalBadge} ${i.crystalLeftTop}`),
                z(e, y, "clb", `${i.crystalBadge} ${i.crystalLeftBottom}`)
              ])
            ])
          ]),
          e("div", { class: i.bgCenterVoid, "data-wf-center-void": "true" }),
          e("div", { class: i.bgFlankRight, "data-wf-flank": "right" }, [
            e("div", { class: i.flankContent }, [
              e("div", { class: i.flankAuroraRight }),
              e("div", { class: i.flankCornerTopRight }, [
                F(e, y, "rt", wt, w)
              ]),
              e("div", { class: i.flankCornerBottomRight }, [
                F(e, y, "rb", yt, w)
              ]),
              e(
                "div",
                { class: i.flankSnowWrapRight },
                W(e, it, b, l.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: i.flankCrystalLayer }, [
                z(e, y, "crt", `${i.crystalBadge} ${i.crystalRightTop}`),
                z(e, y, "crb", `${i.crystalBadge} ${i.crystalRightBottom}`)
              ])
            ])
          ])
        ]
      );
    }
  }), T = o({
    name: "WinterFrostSettingsShell",
    props: {
      isDark: { type: Boolean, default: !0 },
      activeTab: { type: String, default: "" },
      panelClass: { type: String, default: "" }
    },
    setup(y, B) {
      const L = `wf-md-${++H}`, D = n(() => N(y.isDark !== !1));
      return () => e(
        "div",
        {
          class: i.modalWrap,
          style: D.value,
          "data-wf-modal": "on"
        },
        [
          e(
            "div",
            {
              class: i.modalSnowField,
              "data-wf-modal-snow": "true",
              "aria-hidden": "true"
            },
            W(e, ft, m, l.value)
          ),
          e(
            "div",
            {
              class: i.modalSnowCap,
              "data-wf-modal-cap": "true",
              "data-reduced-motion": l.value ? "true" : void 0,
              "aria-hidden": "true"
            },
            Y(e, L, "mcap", St, R)
          ),
          B.slots.default?.(),
          e("div", { class: i.modalFrostOverlay, "data-wf-modal-frost": "true", "aria-hidden": "true" }, [
            e("div", { class: i.modalTopSheen }),
            e("div", { class: i.modalCornerTopLeft, "data-wf-modal-corner": "top-left" }, [
              F(e, L, "tl", xt, w)
            ]),
            e("div", { class: i.modalCornerBottomRight, "data-wf-modal-corner": "bottom-right" }, [
              F(e, L, "br", kt, w)
            ])
          ])
        ]
      );
    }
  }), S = [
    t.slots.contribute("conversation.input.ornament", {
      key: "winter-frost-ornament",
      component: k
    }),
    t.slots.contribute("conversation.sidebar.surface", {
      key: "winter-frost-sidebar",
      component: v
    }),
    t.slots.contribute("app.background.surface", {
      key: "winter-frost-background",
      component: M
    }),
    t.slots.contribute("settings.modal.shell", {
      key: "winter-frost-settings-shell",
      component: T
    })
  ];
  return () => {
    for (u = !0, p(); S.length > 0; ) S.pop()?.();
  };
}
export {
  Oe as apply,
  Oe as default
};
