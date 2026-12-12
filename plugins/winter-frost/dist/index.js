/* #bundle-source-hash: f6bf1b6a6babc17d82ad7c73b84eef8b20051173 */
function U(t) {
  let s = t >>> 0;
  return () => (s = Math.imul(1664525, s) + 1013904223 >>> 0, s / 4294967296);
}
function h(t) {
  return Number(t.toFixed(2));
}
function H(t) {
  return t * Math.PI / 180;
}
function C(t, s, e) {
  return Math.max(s, Math.min(e, t));
}
function J(t, s) {
  return Math.hypot(t.x - s.x, t.y - s.y);
}
function z(t, s) {
  const [e, a] = s, n = t === "tl" || t === "bl", o = t === "tl" || t === "tr";
  return {
    ox: n ? 0 : e,
    oy: o ? 0 : a,
    sx: n ? 1 : -1,
    sy: o ? 1 : -1
  };
}
function Z(t, s, e, a) {
  const n = z(t, s);
  return {
    x: n.ox + n.sx * e * s[0],
    y: n.oy + n.sy * a * s[1]
  };
}
function Q(t, s) {
  const e = z(t, s);
  return Math.atan2(e.sy * Math.min(s[0], s[1]), e.sx * Math.min(s[0], s[1])) * 180 / Math.PI;
}
function _(t) {
  const s = t[t.length - 1], e = [], a = [];
  for (let c = 0; c < t.length - 1; c += 1) {
    const f = t[c];
    e.push({ x: f.x + f.nx * f.half, y: f.y + f.ny * f.half }), a.push({ x: f.x - f.nx * f.half, y: f.y - f.ny * f.half });
  }
  const n = { x: s.x, y: s.y }, o = [...e, n, ...a.reverse()];
  let l = `M${h(o[0].x)} ${h(o[0].y)}`;
  for (let c = 1; c < o.length; c += 1)
    l += `L${h(o[c].x)} ${h(o[c].y)}`;
  return `${l}Z`;
}
function Y(t, s = 0) {
  const e = s / Math.SQRT2, a = t[0];
  let n = `M${h(a.x - e)} ${h(a.y - e)}`;
  for (let o = 1; o < t.length; o += 1) {
    const l = t[o];
    n += `L${h(l.x - e)} ${h(l.y - e)}`;
  }
  return n;
}
function O(t) {
  const { start: s, angleDeg: e, length: a, rootWidth: n, segments: o, bendDeg: l, box: c, rand: f } = t, [u, p] = c, r = 2.5, d = [], m = [];
  let y = 0;
  for (let R = 0; R < o; R += 1) {
    const v = 0.62 + f() * 0.78;
    m.push(v), y += v;
  }
  let w = e, b = C(s.x, 0.2, u - 0.2), g = C(s.y, 0.2, p - 0.2), k = 0;
  for (let R = 0; R <= o; R += 1) {
    const v = k / Math.max(a, 1), M = H(w), F = v < 0.12 ? 1 + (0.12 - v) * 0.45 : 1, S = R === o ? 0 : Math.max(0.04, n / 2 * Math.pow(1 - v, 1.6) * F);
    if (d.push({ x: b, y: g, nx: -Math.sin(M), ny: Math.cos(M), half: S }), R === o) break;
    const x = m[R] / y * a, L = (R % 2 === 0 ? 1 : -1) * (0.28 + f() * 0.72) * l + (f() - 0.5) * l * 0.7;
    w += L;
    const W = H(w), T = C(b + Math.cos(W) * x, r, u - r), V = C(g + Math.sin(W) * x, r, p - r);
    k += Math.hypot(T - b, V - g), b = T, g = V;
  }
  return d;
}
function tt(t, s, e, a) {
  const { corner: n, box: o } = t, [l, c] = o, f = Math.min(l, c), u = t.cornerInset ?? 0, p = z(n, o), r = Q(n, o), d = e <= 1 ? 0.5 : s / (e - 1), m = C(d + (a() - 0.5) * (0.35 / Math.max(e, 2)), 0.04, 0.96);
  let y = 0, w = 0;
  if (u > 0) {
    const v = (0.12 + m * 0.76) * (Math.PI / 2), M = u * (0.85 + a() * 0.3);
    y = Math.max(0.8, (1 - Math.sin(v)) * M * 1.45), w = Math.max(0.8, (1 - Math.cos(v)) * M * 1.45);
  }
  const b = (Math.abs(m - 0.5) * 2) ** 1.35 * f * (0.24 + a() * 0.18);
  m < 0.45 ? y += b : m > 0.55 && (w += b);
  const g = {
    x: C(p.ox + p.sx * y, 0.5, l - 0.5),
    y: C(p.oy + p.sy * w, 0.5, c - 0.5)
  }, k = (m - 0.5) * 62 + (a() - 0.5) * 9, R = r + k * (p.sx * p.sy);
  return { start: g, angleDeg: R };
}
function et(t, s, e, a) {
  const { blueprint: n, rand: o, veins: l, branchNodes: c, corridorPoints: f } = a, u = [1, 2, 3].filter((r) => r < t.length - 1);
  if (u.length === 0) return;
  let p = o() < 0.5 ? 1 : -1;
  for (const r of u) {
    if (o() > (r === 1 ? 0.72 : 0.45)) continue;
    const d = t[r], m = t[r + 1], y = Math.atan2(m.y - d.y, m.x - d.x) * 180 / Math.PI, w = p * -1;
    p = w;
    const b = y + w * (28 + o() * 18), g = e * (0.18 + o() * 0.12) * (r === 1 ? 1 : 0.78);
    if (g < 3.6) continue;
    const k = Math.max(0.32, s * (0.32 + o() * 0.12)), R = O({
      start: { x: d.x, y: d.y },
      angleDeg: b,
      length: g,
      rootWidth: k,
      segments: 3,
      bendDeg: 10,
      box: n.box,
      rand: o
    });
    l.push({ d: _(R), layer: "secondary" });
    const v = R[Math.min(1, R.length - 1)];
    c.push({ x: v.x, y: v.y });
    for (const M of R) f.push({ x: M.x, y: M.y });
    if (o() < 0.58 && R.length >= 3) {
      const M = R[1], F = b - w * (22 + o() * 20), S = g * (0.32 + o() * 0.22);
      if (S >= 2.6) {
        const x = O({
          start: { x: M.x, y: M.y },
          angleDeg: F,
          length: S,
          rootWidth: 0.34 + o() * 0.12,
          segments: 2,
          bendDeg: 9,
          box: n.box,
          rand: o
        });
        l.push({ d: _(x), layer: "hairline" });
      }
    }
  }
}
function at(t, s) {
  const { rand: e, veins: a, box: n } = { rand: s.rand, veins: s.veins, box: s.blueprint.box };
  let o = 0;
  for (let l = 0; l < t.length - 1 && o < 2; l += 1) {
    const c = t[l].samples, f = t[l + 1].samples, u = Math.min(c.length - 2, 1 + l % 2), p = Math.min(f.length - 2, 1 + (l + 1) % 2), r = c[u], d = f[p];
    if (!r || !d) continue;
    const m = J(r, d);
    if (m < 5 || m > Math.min(n[0], n[1]) * 0.34 || e() > 0.68) continue;
    const y = Math.atan2(d.y - r.y, d.x - r.x) * 180 / Math.PI, w = O({
      start: { x: r.x, y: r.y },
      angleDeg: y,
      length: m * (0.86 + e() * 0.14),
      rootWidth: 0.34 + e() * 0.14,
      segments: 2,
      bendDeg: 9,
      box: n,
      rand: e
    });
    a.push({ d: _(w), layer: "secondary" }), o += 1;
  }
}
function ot(t, s, e) {
  const { corner: a, box: n, edgeFrost: o } = t, [l, c] = n, f = Math.min(l, c), u = z(a, n), p = t.cornerInset ?? 0;
  for (let r = 0; r < o; r += 1) {
    const d = r % 2 === 0, m = Math.pow((r + e() * 0.65) / Math.max(o, 1), 1.6), y = Math.pow(1 - m, 1.5), w = f * 0.16 * (0.28 + 0.72 * y) * (0.75 + e() * 0.45);
    if (w < 2.2) continue;
    const b = p * 0.9 + m * (d ? l * 0.76 : c * 0.76), g = d ? { x: C(u.ox + u.sx * b, 0.5, l - 0.5), y: C(u.oy + u.sy * 0.4, 0.5, c - 0.5) } : { x: C(u.ox + u.sx * 0.4, 0.5, l - 0.5), y: C(u.oy + u.sy * b, 0.5, c - 0.5) }, k = d ? Math.atan2(u.sy, u.sx * 0.28) * 180 / Math.PI : Math.atan2(u.sy * 0.28, u.sx) * 180 / Math.PI, R = O({
      start: g,
      angleDeg: k + (e() - 0.5) * 14,
      length: w,
      rootWidth: 0.48 + y * 0.38,
      segments: 2,
      bendDeg: 9,
      box: n,
      rand: e
    });
    s.push({ d: _(R), layer: "hairline" });
  }
}
function st(t, s, e) {
  const a = [], n = z(t.corner, t.box), o = t.cornerInset ?? 0, l = {
    x: h(n.ox + n.sx * Math.max(0.5, o * 0.55)),
    y: h(n.oy + n.sy * Math.max(0.5, o * 0.55))
  };
  for (let c = 0; c < s.length - 1; c += 1) {
    const f = s[c], u = s[c + 1], p = f.samples[1], r = u.samples[1];
    if (!p || !r) continue;
    const m = [l, f.startPoint, p, r, u.startPoint].map((w) => `${h(w.x)},${h(w.y)}`).join(" "), y = h(0.024 + e() * 0.031);
    a.push({ points: m, opacity: y });
  }
  return a;
}
function rt(t, s, e, a) {
  const n = [], [o, l] = t.box, c = Math.min(o, l), f = Math.max(16, c * 0.24), u = 2, p = [];
  for (const d of s) {
    if (p.length >= u) break;
    const m = C(d.x, 4, o - 4), y = C(d.y, 4, l - 4);
    p.some((w) => Math.hypot(w.x - m, w.y - y) < f) || (p.push({ x: m, y }), n.push({
      x: h(m),
      y: h(y),
      r: h(0.62 + a() * 0.3),
      opacity: h(0.55 + a() * 0.25),
      sparkle: !0
    }));
  }
  const r = Math.max(0, t.dust - p.length);
  for (let d = 0; d < r; d += 1) {
    let m, y;
    if (e.length > 0 && a() < 0.6) {
      const w = e[Math.floor(a() * Math.min(e.length, 10))], b = 3.8;
      m = C(w.x + (a() - 0.5) * b * 2, 1, o - 1), y = C(w.y + (a() - 0.5) * b * 2, 1, l - 1);
    } else {
      const w = d % 2 === 0, b = Math.pow(a(), 2.4) * 0.62, g = Math.pow(a(), 2.8) * 0.22, k = Z(t.corner, t.box, w ? b : g, w ? g : b);
      m = k.x, y = k.y;
    }
    n.push({
      x: h(m),
      y: h(y),
      r: h(0.28 + a() * 0.52),
      opacity: h(0.16 + a() * 0.42)
    });
  }
  return n;
}
function nt(t) {
  const s = U(t.seed), [e, a] = t.box, n = Math.min(e, a), o = {
    blueprint: t,
    rand: s,
    veins: [],
    glows: [],
    specular: [],
    branchNodes: [],
    corridorPoints: []
  }, l = [], c = Math.max(2, t.veins);
  for (let r = 0; r < c; r += 1) {
    const { start: d, angleDeg: m } = tt(t, r, c, s), y = 1 - Math.abs(r / Math.max(1, c - 1) - 0.5) * 0.55, w = n * t.reach * y * (0.86 + s() * 0.28), b = H(m), g = Math.cos(b), k = Math.sin(b), R = g > 0.05 ? (e * 0.78 - d.x) / g : g < -0.05 ? (d.x - e * 0.22) / -g : n, v = k > 0.05 ? (a * 0.78 - d.y) / k : k < -0.05 ? (d.y - a * 0.22) / -k : n, M = Math.max(10, Math.min(w, R * 0.82, v * 0.82)), F = t.width * (0.76 + y * 0.3) * (0.9 + s() * 0.18), S = O({
      start: d,
      angleDeg: m,
      length: M,
      rootWidth: F,
      segments: 5 + r % 2,
      bendDeg: 11,
      box: t.box,
      rand: s
    });
    l.push({ samples: S, startPoint: d }), o.veins.push({ d: _(S), layer: "primary" }), o.glows.push(Y(S, 0)), o.specular.push(Y(S, 0.32));
    for (const x of S) o.corridorPoints.push({ x: x.x, y: x.y });
    et(S, F, M, o);
  }
  at(l, o), ot(t, o.veins, s);
  const f = [
    ...o.veins.filter((r) => r.layer === "hairline"),
    ...o.veins.filter((r) => r.layer === "secondary"),
    ...o.veins.filter((r) => r.layer === "primary")
  ], u = st(t, l, s), p = rt(t, o.branchNodes, o.corridorPoints, s);
  return {
    shards: u,
    veins: f,
    glows: o.glows,
    specular: o.specular,
    particles: p
  };
}
const j = 0.24, lt = 1;
function it(t) {
  const s = typeof t == "number" && Number.isFinite(t) ? t : 0, e = Math.min(Math.max(s, 0), 1), a = j + (lt - j) * e;
  return Number(a.toFixed(4));
}
function D(t, s, e) {
  const a = U(t), n = [];
  for (const o of s)
    for (let l = 0; l < o.count; l += 1) {
      const c = (l + 0.5) / o.count * 92 + 4, f = (a() - 0.5) * (82 / o.count), u = Number(Math.max(2, Math.min(98, c + f)).toFixed(2)), p = Number((o.sizeRange[0] + a() * (o.sizeRange[1] - o.sizeRange[0])).toFixed(2)), r = Number((o.alphaRange[0] + a() * (o.alphaRange[1] - o.alphaRange[0])).toFixed(2)), d = Number((o.durRange[0] + a() * (o.durRange[1] - o.durRange[0])).toFixed(2)), m = Number((-a() * d).toFixed(2)), y = Number((o.driftRange[0] + a() * (o.driftRange[1] - o.driftRange[0])).toFixed(1)), w = Math.round(8 + a() * e);
      n.push({ x: u, size: p, alpha: r, duration: d, delay: m, drift: y, staticY: w, depth: o.depth });
    }
  return n;
}
function B(t) {
  const [s, e] = t.blueprint.box, a = nt(t.blueprint), n = t.blueprint.corner === "tl" || t.blueprint.corner === "bl", o = t.blueprint.corner === "tl" || t.blueprint.corner === "tr", l = n ? 0 : s, c = o ? 0 : e, f = n ? "xMin" : "xMax", u = o ? "YMin" : "YMax", p = t.hazeScale ?? 0.94, r = t.fadeScale ?? 0.8;
  return {
    viewBox: `0 0 ${s} ${e}`,
    hazeCx: l,
    hazeCy: c,
    hazeRx: Number((s * p).toFixed(1)),
    hazeRy: Number((e * p).toFixed(1)),
    maskCx: l,
    maskCy: c,
    maskRx: Number((s * r).toFixed(1)),
    maskRy: Number((e * r).toFixed(1)),
    specularWidth: t.specularWidth,
    fit: `${f}${u} slice`,
    growth: a
  };
}
function ct(t) {
  return t === "primary" ? "var(--wf-crack-main)" : t === "secondary" ? "var(--wf-crack-sub)" : "var(--wf-crack-hairline)";
}
function dt(t, s, e) {
  const a = h(e * 0.24), n = h(e);
  return `M${h(t)} ${h(s - n)}L${h(t + a)} ${h(s - a)}L${h(t + n)} ${h(s)}L${h(t + a)} ${h(s + a)}L${h(t)} ${h(s + n)}L${h(t - a)} ${h(s + a)}L${h(t - n)} ${h(s)}L${h(t - a)} ${h(s - a)}Z`;
}
const ft = D(
  20261204,
  [
    { depth: "far", count: 14, sizeRange: [1.6, 2.4], alphaRange: [0.34, 0.56], durRange: [9.5, 13], driftRange: [-8, 8] },
    { depth: "mid", count: 11, sizeRange: [2.3, 3.4], alphaRange: [0.54, 0.78], durRange: [7, 9.6], driftRange: [-13, 13] },
    { depth: "near", count: 7, sizeRange: [3.2, 4.4], alphaRange: [0.74, 0.94], durRange: [5.5, 7.2], driftRange: [-18, 18] }
  ],
  124
), ut = D(
  30261205,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-10, 12] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-14, 16] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-16, 18] }
  ],
  520
), gt = D(
  40261206,
  [
    { depth: "far", count: 5, sizeRange: [1.5, 2.2], alphaRange: [0.22, 0.38], durRange: [15, 21], driftRange: [-12, 10] },
    { depth: "mid", count: 4, sizeRange: [2.1, 3], alphaRange: [0.32, 0.52], durRange: [11.5, 15.5], driftRange: [-16, 14] },
    { depth: "near", count: 2, sizeRange: [2.8, 3.6], alphaRange: [0.44, 0.64], durRange: [9.2, 12], driftRange: [-18, 16] }
  ],
  520
), ht = D(
  50261201,
  [
    { depth: "far", count: 4, sizeRange: [1.2, 1.8], alphaRange: [0.22, 0.38], durRange: [9.2, 12.6], driftRange: [-5, 6] },
    { depth: "mid", count: 2, sizeRange: [1.8, 2.4], alphaRange: [0.34, 0.5], durRange: [7.4, 9.6], driftRange: [-7, 7] }
  ],
  108
), pt = D(
  50261207,
  [
    { depth: "far", count: 5, sizeRange: [1.3, 1.9], alphaRange: [0.22, 0.4], durRange: [10.5, 14.5], driftRange: [-6, 6] },
    { depth: "mid", count: 3, sizeRange: [1.9, 2.6], alphaRange: [0.34, 0.52], durRange: [8.2, 11.2], driftRange: [-9, 9] }
  ],
  130
), mt = D(
  60261208,
  [
    { depth: "far", count: 8, sizeRange: [1.5, 2.2], alphaRange: [0.3, 0.5], durRange: [8.5, 11.5], driftRange: [-8, 8] },
    { depth: "mid", count: 6, sizeRange: [2.2, 3], alphaRange: [0.46, 0.72], durRange: [6.4, 8.6], driftRange: [-11, 11] },
    { depth: "near", count: 4, sizeRange: [2.9, 3.8], alphaRange: [0.64, 0.86], durRange: [5, 6.8], driftRange: [-14, 14] }
  ],
  56
), bt = B({
  blueprint: { corner: "tr", box: [118, 64], seed: 1201, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 4 },
  specularWidth: 0.4
}), wt = B({
  blueprint: { corner: "bl", box: [104, 56], seed: 2203, veins: 3, reach: 0.52, width: 1, edgeFrost: 5, dust: 10, cornerInset: 4 },
  specularWidth: 0.38
}), yt = B({
  blueprint: { corner: "tr", box: [88, 72], seed: 3307, veins: 3, reach: 0.5, width: 1, edgeFrost: 5, dust: 12, cornerInset: 0 },
  specularWidth: 0.38
}), xt = B({
  blueprint: { corner: "bl", box: [106, 84], seed: 4409, veins: 3, reach: 0.5, width: 1, edgeFrost: 5, dust: 12, cornerInset: 0 },
  specularWidth: 0.38
}), kt = B({
  blueprint: { corner: "tl", box: [120, 120], seed: 5511, veins: 4, reach: 0.5, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), Rt = B({
  blueprint: { corner: "bl", box: [120, 120], seed: 6613, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), vt = B({
  blueprint: { corner: "tr", box: [120, 120], seed: 7717, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), Mt = B({
  blueprint: { corner: "br", box: [120, 120], seed: 8819, veins: 4, reach: 0.54, width: 1.15, edgeFrost: 6, dust: 16, cornerInset: 0 },
  specularWidth: 0.44
}), St = B({
  blueprint: { corner: "tl", box: [122, 66], seed: 9923, veins: 3, reach: 0.52, width: 1.05, edgeFrost: 5, dust: 12, cornerInset: 6 },
  specularWidth: 0.42
}), Ct = B({
  blueprint: { corner: "br", box: [136, 74], seed: 10233, veins: 4, reach: 0.52, width: 1.08, edgeFrost: 6, dust: 14, cornerInset: 6 },
  specularWidth: 0.42
});
function $(t, s, e, a, n) {
  const o = `${s}-${e}-haze`, l = `${s}-${e}-fade`, c = `${s}-${e}-mask`, { growth: f } = a, u = f.particles.filter((r) => !r.sparkle), p = f.particles.filter((r) => r.sparkle);
  return t(
    "svg",
    {
      class: n?.svgClass,
      viewBox: a.viewBox,
      preserveAspectRatio: a.fit,
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t(
          "radialGradient",
          {
            id: o,
            cx: 0,
            cy: 0,
            r: 1,
            gradientUnits: "userSpaceOnUse",
            gradientTransform: `translate(${a.hazeCx} ${a.hazeCy}) scale(${a.hazeRx} ${a.hazeRy})`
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
            gradientTransform: `translate(${a.maskCx} ${a.maskCy}) scale(${a.maskRx} ${a.maskRy})`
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
          t("rect", { x: 0, y: 0, width: "100%", height: "100%", fill: `url(#${o})` }),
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
              "stroke-width": h(a.specularWidth * 2.8),
              "stroke-linecap": "round",
              "stroke-linejoin": "round"
            })
          ),
          ...f.veins.map(
            (r, d) => t("path", {
              key: `vein-${d}`,
              d: r.d,
              fill: ct(r.layer)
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
                "stroke-width": a.specularWidth,
                "stroke-linecap": "round",
                "stroke-linejoin": "round"
              })
            )
          ),
          ...p.map(
            (r, d) => t("path", {
              key: `sp-${d}`,
              class: n?.sparkleClass,
              d: dt(r.x, r.y, r.r * 1.45),
              fill: "var(--wf-sparkle-fill)",
              opacity: r.opacity
            })
          )
        ])
      ])
    ]
  );
}
function A(t, s, e, a) {
  const n = `${s}-${e}-glow`, o = [0, 60, 120, 180, 240, 300];
  return t(
    "svg",
    {
      class: a,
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
          ...o.map(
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
function N(t, s, e, a, n) {
  const o = { far: [], mid: [], near: [] };
  for (const l of s)
    o[l.depth].push(l);
  return ["far", "mid", "near"].map(
    (l) => t(
      "div",
      { key: l, class: e.layerClass },
      o[l].map((c, f) => {
        const u = n?.staticUsePercent ? "%" : "px", p = n?.staticUsePercent ? Math.min(92, Math.max(6, Math.round(c.staticY / 560 * 100))) : c.staticY, r = {
          "--wf-x": `${c.x}%`,
          "--wf-size": `${c.size}px`,
          "--wf-alpha": String(c.alpha),
          "--wf-static-y": `${p}${u}`
        };
        return a || (r["--wf-dur"] = `${c.duration}s`, r["--wf-delay"] = `${c.delay}s`, r["--wf-drift"] = `${c.drift}px`), t("span", {
          key: `${l}-${f}`,
          class: [e.flakeClass, e.depthClassMap[l]],
          style: r
        });
      })
    )
  );
}
function X(t, s, e) {
  const a = Math.max(0, Math.min(1, (e - t) / (s - t)));
  return a * a * (3 - 2 * a);
}
function E(t, s) {
  const e = [];
  for (let n = 0; n < t; n += 1)
    e.push(s());
  const a = t - 1;
  return (n) => {
    const o = Math.max(0, Math.min(1, n)) * a, l = Math.floor(o), c = Math.min(a, l + 1), f = o - l, u = f * f * (3 - 2 * f);
    return e[l] * (1 - u) + e[c] * u;
  };
}
function q(t) {
  const a = U(t), n = E(11, a), o = E(27, a), l = E(59, a), c = 128, f = [];
  let u = Number.POSITIVE_INFINITY, p = Number.NEGATIVE_INFINITY;
  for (let b = 0; b < c; b += 1) {
    const g = b / (c - 1), k = 0.48 * n(g) + 0.34 * o(g) + 0.18 * l(g);
    f.push(k), k < u && (u = k), k > p && (p = k);
  }
  const r = p > u ? p - u : 1, d = [];
  for (let b = 0; b < c; b += 1) {
    const g = b / (c - 1), k = h(g * 600), R = p > u ? (f[b] - u) / r : 0.5, M = 8.5 + Math.pow(R, 1.12) * (22 - 8.5), F = Math.pow(X(0, 0.026, g) * X(0, 0.026, 1 - g), 0.55), S = M * F;
    d.push({ x: k, y: h(24 - S) });
  }
  const m = d[0];
  let y = `M${m.x} ${m.y}`;
  for (let b = 1; b < d.length - 1; b += 1) {
    const g = d[b], k = d[b + 1], R = h((g.x + k.x) / 2), v = h((g.y + k.y) / 2);
    y += `Q${g.x} ${g.y} ${R} ${v}`;
  }
  const w = d[d.length - 1];
  return y += `L${w.x} ${w.y}`, {
    viewBox: "0 0 600 24",
    fillPath: `${y}Z`,
    crestPath: y
  };
}
const Lt = q(71024), Tt = q(82048);
function K(t, s, e, a, n) {
  const o = `${s}-${e}-fill`;
  return t(
    "svg",
    {
      class: n.svgClass,
      viewBox: a.viewBox,
      preserveAspectRatio: "none",
      "aria-hidden": "true"
    },
    [
      t("defs", null, [
        t("linearGradient", { id: o, x1: "0", y1: "0", x2: "0", y2: "1" }, [
          t("stop", { offset: "0%", "stop-color": "var(--wf-cap-crest)" }),
          t("stop", { offset: "30%", "stop-color": "var(--wf-cap-top)" }),
          t("stop", { offset: "72%", "stop-color": "var(--wf-cap-mid)" }),
          t("stop", { offset: "100%", "stop-color": "var(--wf-cap-base)" })
        ])
      ]),
      t("path", { d: a.fillPath, fill: `url(#${o})` }),
      t("path", {
        class: n.crestClass,
        d: a.crestPath,
        fill: "none",
        stroke: "var(--wf-cap-crest)",
        "stroke-width": "0.85",
        "stroke-linecap": "round",
        "stroke-linejoin": "round",
        "vector-effect": "non-scaling-stroke"
      })
    ]
  );
}
const Ft = "lx-frost-module-ornamentWrap-A4vgN", $t = "lx-frost-module-snowField-fm5zz", Bt = "lx-frost-module-snowLayer-l904F", It = "lx-frost-module-flake-Be7zx", Wt = "lx-frost-module-flakeFar-r-03v", Nt = "lx-frost-module-flakeMid-Eb3W5", Dt = "lx-frost-module-flakeNear-Zyfko", At = "lx-frost-module-snowCap-MJveU", _t = "lx-frost-module-snowDriftSvg-dJ7JP", Ot = "lx-frost-module-snowDriftCrest-c5wtr", zt = "lx-frost-module-modalSnowCap-0fuqd", Pt = "lx-frost-module-frostOverlay--1pAl", Gt = "lx-frost-module-frostBlendLayer-dQyjE", Et = "lx-frost-module-frostHighlightLayer-lkthv", Ht = "lx-frost-module-cornerTopRight-QKyoD", Ut = "lx-frost-module-cornerBottomLeft-UJIjV", Vt = "lx-frost-module-cornerSvg-v7Vqa", Yt = "lx-frost-module-crackSpecular-cM5-H", jt = "lx-frost-module-crackSparkle-88-98", Xt = "lx-frost-module-sidebarWrap-Hul0f", Kt = "lx-frost-module-sidebarBackdropDecor-dAFqS", qt = "lx-frost-module-sidebarGlassVeil-hgvYO", Jt = "lx-frost-module-sidebarTopGlow-lcTpr", Zt = "lx-frost-module-sidebarTopSnowBox-T5I4n", Qt = "lx-frost-module-sidebarTopFlake-B6u2u", te = "lx-frost-module-sidebarTopRight-ntJUP", ee = "lx-frost-module-sidebarCrystalAccent-4s9Ls", ae = "lx-frost-module-sidebarCrystalSvg-DYhqB", oe = "lx-frost-module-sidebarBottomMist-IWpaZ", se = "lx-frost-module-sidebarBottomLeft-clrxq", re = "lx-frost-module-sidebarMotesBox-NmUJX", ne = "lx-frost-module-sidebarMote-rTkyH", le = "lx-frost-module-sidebarIceRim-3mKDa", ie = "lx-frost-module-sidebarIceRimGlint-FG8eJ", ce = "lx-frost-module-bgStage-On74b", de = "lx-frost-module-bgCenterVoid--cpQC", fe = "lx-frost-module-bgFlankLeft-iZAQD", ue = "lx-frost-module-bgFlankRight-bVMeE", ge = "lx-frost-module-flankContent-6ya1B", he = "lx-frost-module-flankAuroraLeft-F3Sv2", pe = "lx-frost-module-flankAuroraRight-T-3h8", me = "lx-frost-module-flankSnowWrapLeft-q2yMT", be = "lx-frost-module-flankSnowWrapRight-pkd1M", we = "lx-frost-module-flankFlake-MlqST", ye = "lx-frost-module-flankCornerTopLeft-FrjMz", xe = "lx-frost-module-flankCornerBottomLeft--rNH6", ke = "lx-frost-module-flankCornerTopRight-yhDMe", Re = "lx-frost-module-flankCornerBottomRight-mvxek", ve = "lx-frost-module-flankCrystalLayer-BUoyg", Me = "lx-frost-module-crystalBadge-Hnl46", Se = "lx-frost-module-crystalLeftTop-mDoIn", Ce = "lx-frost-module-crystalLeftBottom-X0KsM", Le = "lx-frost-module-crystalRightTop-m2ySe", Te = "lx-frost-module-crystalRightBottom-DNfn6", Fe = "lx-frost-module-modalWrap-R002f", $e = "lx-frost-module-modalSnowField-jZj7c", Be = "lx-frost-module-modalFlake-W5b-v", Ie = "lx-frost-module-modalFrostOverlay-o-MIO", We = "lx-frost-module-modalTopSheen-wg4Rr", Ne = "lx-frost-module-modalCornerTopLeft-r-Rwm", De = "lx-frost-module-modalCornerBottomRight-SOPBW", i = {
  ornamentWrap: Ft,
  snowField: $t,
  snowLayer: Bt,
  flake: It,
  flakeFar: Wt,
  flakeMid: Nt,
  flakeNear: Dt,
  snowCap: At,
  snowDriftSvg: _t,
  snowDriftCrest: Ot,
  modalSnowCap: zt,
  frostOverlay: Pt,
  frostBlendLayer: Gt,
  frostHighlightLayer: Et,
  cornerTopRight: Ht,
  cornerBottomLeft: Ut,
  cornerSvg: Vt,
  crackSpecular: Yt,
  crackSparkle: jt,
  sidebarWrap: Xt,
  sidebarBackdropDecor: Kt,
  sidebarGlassVeil: qt,
  sidebarTopGlow: Jt,
  sidebarTopSnowBox: Zt,
  sidebarTopFlake: Qt,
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
  bgFlankRight: ue,
  flankContent: ge,
  flankAuroraLeft: he,
  flankAuroraRight: pe,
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
  modalFrostOverlay: Ie,
  modalTopSheen: We,
  modalCornerTopLeft: Ne,
  modalCornerBottomRight: De
};
function Ae() {
  const t = globalThis.LingXi;
  if (!t?.vue) throw new Error("冬日霜雪插件: 宿主没有暴露 globalThis.LingXi.vue");
  return t.vue;
}
function P(t) {
  return t ? {
    "--wf-flake-color": "rgba(240, 248, 255, 0.90)",
    "--wf-flake-glow": "rgba(196, 232, 255, 0.44)",
    "--wf-cap-crest": "rgba(240, 247, 255, 0.98)",
    "--wf-cap-top": "rgba(224, 234, 246, 0.96)",
    "--wf-cap-mid": "rgba(212, 224, 240, 0.94)",
    "--wf-cap-base": "rgba(186, 202, 222, 0.90)",
    "--wf-cap-glow": "rgba(196, 224, 255, 0.20)",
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
    "--wf-cap-top": "rgba(232, 242, 252, 0.96)",
    "--wf-cap-mid": "rgba(206, 224, 244, 0.94)",
    "--wf-cap-base": "rgba(176, 204, 232, 0.88)",
    "--wf-cap-glow": "rgba(120, 174, 224, 0.28)",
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
let G = 0;
function _e(t) {
  const { defineComponent: s, h: e, ref: a, computed: n, watch: o } = Ae(), l = a(!1), c = a(t.theme ? t.theme.getSnapshot().scheme !== "light" : !0), f = a(!1);
  let u = !1;
  typeof t.system?.prefersReducedMotion == "function" && t.system.prefersReducedMotion().then((x) => {
    u || (l.value = !!x);
  }).catch(() => {
  });
  const p = t.theme ? t.theme.subscribe((x) => {
    u || (c.value = x.scheme !== "light");
  }) : () => {
  }, r = {
    far: i.flakeFar,
    mid: i.flakeMid,
    near: i.flakeNear
  }, d = {
    layerClass: i.snowLayer,
    flakeClass: i.flake,
    depthClassMap: r
  }, m = {
    layerClass: i.snowLayer,
    flakeClass: i.flankFlake,
    depthClassMap: r
  }, y = {
    layerClass: i.snowLayer,
    flakeClass: i.modalFlake,
    depthClassMap: r
  }, w = {
    layerClass: i.snowLayer,
    flakeClass: i.sidebarTopFlake,
    depthClassMap: r
  }, b = {
    layerClass: i.snowLayer,
    flakeClass: i.sidebarMote,
    depthClassMap: r
  }, g = {
    svgClass: i.cornerSvg,
    blendClass: i.frostBlendLayer,
    highlightClass: i.frostHighlightLayer,
    specularClass: i.crackSpecular,
    sparkleClass: i.crackSparkle
  }, k = {
    svgClass: i.snowDriftSvg,
    crestClass: i.snowDriftCrest
  }, R = s({
    name: "WinterFrostOrnament",
    props: {
      isDark: { type: Boolean, default: !0 },
      isSending: Boolean,
      maxed: Boolean,
      contextUsageRatio: { type: Number, default: 0 }
    },
    setup(x, I) {
      const L = `wf-in-${++G}`, W = n(() => P(x.isDark !== !1)), T = n(() => it(x.contextUsageRatio));
      return () => e(
        "div",
        {
          class: i.ornamentWrap,
          style: W.value,
          "data-wf-theme": x.isDark !== !1 ? "dark" : "light"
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
            N(e, ft, d, l.value)
          ),
          e(
            "div",
            {
              class: i.snowCap,
              style: { "--wf-cap-scale": String(T.value) },
              "data-wf-cap": "true",
              "data-wf-cap-scale": String(T.value),
              "data-reduced-motion": l.value ? "true" : void 0,
              "aria-hidden": "true"
            },
            K(e, L, "cap", Lt, k)
          ),
          I.slots.default?.(),
          e("div", { class: i.frostOverlay, "data-wf-frost": "true", "aria-hidden": "true" }, [
            e("div", { class: i.cornerTopRight, "data-wf-corner": "top-right" }, [
              $(e, L, "tr", bt, g)
            ]),
            e("div", { class: i.cornerBottomLeft, "data-wf-corner": "bottom-left" }, [
              $(e, L, "bl", wt, g)
            ])
          ])
        ]
      );
    }
  }), v = s({
    name: "WinterFrostSidebarSurface",
    props: {
      isCollapsed: Boolean,
      isDark: { type: Boolean, default: !0 }
    },
    setup(x, I) {
      const L = `wf-sb-${++G}`, W = n(() => P(x.isDark !== !1));
      return o(
        () => !!x.isCollapsed,
        (T) => {
          f.value = T;
        },
        { immediate: !0 }
      ), () => {
        const T = !x.isCollapsed;
        return e(
          "div",
          {
            class: i.sidebarWrap,
            style: W.value,
            "data-wf-sidebar": "on",
            "data-wf-collapsed": x.isCollapsed ? "true" : "false"
          },
          [
            e("div", { class: i.sidebarBackdropDecor, "data-wf-sidebar-decor": "true", "aria-hidden": "true" }, [
              e("div", { class: i.sidebarGlassVeil }),
              e("div", { class: i.sidebarTopGlow }),
              T ? e(
                "div",
                { class: i.sidebarTopSnowBox, "data-wf-sidebar-top-snow": "true" },
                N(e, ht, w, l.value)
              ) : null,
              T ? e("div", { class: i.sidebarTopRight, "data-wf-sidebar-corner": "top-right" }, [
                $(e, L, "tr", yt, g)
              ]) : null,
              T ? e("div", { class: i.sidebarCrystalAccent, "data-wf-sidebar-crystal": "true" }, [
                A(e, L, "sb-accent", i.sidebarCrystalSvg)
              ]) : null,
              e("div", { class: i.sidebarBottomMist }),
              e("div", { class: i.sidebarBottomLeft, "data-wf-sidebar-corner": "bottom-left" }, [
                $(e, L, "bl", xt, g)
              ]),
              e(
                "div",
                { class: i.sidebarMotesBox },
                N(e, pt, b, l.value)
              ),
              e("div", { class: i.sidebarIceRim }),
              e("div", { class: i.sidebarIceRimGlint })
            ]),
            I.slots.default?.()
          ]
        );
      };
    }
  }), M = s({
    name: "WinterFrostBackground",
    setup() {
      const x = `wf-bg-${++G}`, I = n(() => ({
        ...P(c.value),
        // 收起时必须归零：宿主把侧栏收成 `w-0`（不是图标栏），留 64px 会在最左侧露出
        // 一条没有任何装饰的裸底色，看上去就是一道黑竖带。
        "--wf-sidebar-w": f.value ? "0px" : "256px"
      }));
      return () => e(
        "div",
        {
          class: i.bgStage,
          style: I.value,
          "data-wf-bg": "true",
          "aria-hidden": "true"
        },
        [
          e("div", { class: i.bgFlankLeft, "data-wf-flank": "left" }, [
            e("div", { class: i.flankContent }, [
              e("div", { class: i.flankAuroraLeft }),
              e("div", { class: i.flankCornerTopLeft }, [
                $(e, x, "lt", kt, g)
              ]),
              e("div", { class: i.flankCornerBottomLeft }, [
                $(e, x, "lb", Rt, g)
              ]),
              e(
                "div",
                { class: i.flankSnowWrapLeft },
                N(e, ut, m, l.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: i.flankCrystalLayer }, [
                A(e, x, "clt", `${i.crystalBadge} ${i.crystalLeftTop}`),
                A(e, x, "clb", `${i.crystalBadge} ${i.crystalLeftBottom}`)
              ])
            ])
          ]),
          e("div", { class: i.bgCenterVoid, "data-wf-center-void": "true" }),
          e("div", { class: i.bgFlankRight, "data-wf-flank": "right" }, [
            e("div", { class: i.flankContent }, [
              e("div", { class: i.flankAuroraRight }),
              e("div", { class: i.flankCornerTopRight }, [
                $(e, x, "rt", vt, g)
              ]),
              e("div", { class: i.flankCornerBottomRight }, [
                $(e, x, "rb", Mt, g)
              ]),
              e(
                "div",
                { class: i.flankSnowWrapRight },
                N(e, gt, m, l.value, {
                  staticUsePercent: !0
                })
              ),
              e("div", { class: i.flankCrystalLayer }, [
                A(e, x, "crt", `${i.crystalBadge} ${i.crystalRightTop}`),
                A(e, x, "crb", `${i.crystalBadge} ${i.crystalRightBottom}`)
              ])
            ])
          ])
        ]
      );
    }
  }), F = s({
    name: "WinterFrostSettingsShell",
    props: {
      isDark: { type: Boolean, default: !0 },
      activeTab: { type: String, default: "" },
      panelClass: { type: String, default: "" }
    },
    setup(x, I) {
      const L = `wf-md-${++G}`, W = n(() => P(x.isDark !== !1));
      return () => e(
        "div",
        {
          class: i.modalWrap,
          style: W.value,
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
            N(e, mt, y, l.value)
          ),
          e(
            "div",
            {
              class: i.modalSnowCap,
              style: { "--wf-cap-scale": "0.32" },
              "data-wf-modal-cap": "true",
              "data-reduced-motion": l.value ? "true" : void 0,
              "aria-hidden": "true"
            },
            K(e, L, "mcap", Tt, k)
          ),
          I.slots.default?.(),
          e("div", { class: i.modalFrostOverlay, "data-wf-modal-frost": "true", "aria-hidden": "true" }, [
            e("div", { class: i.modalTopSheen }),
            e("div", { class: i.modalCornerTopLeft, "data-wf-modal-corner": "top-left" }, [
              $(e, L, "tl", St, g)
            ]),
            e("div", { class: i.modalCornerBottomRight, "data-wf-modal-corner": "bottom-right" }, [
              $(e, L, "br", Ct, g)
            ])
          ])
        ]
      );
    }
  }), S = [
    t.slots.contribute("conversation.input.ornament", {
      key: "winter-frost-ornament",
      component: R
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
      component: F
    })
  ];
  return () => {
    for (u = !0, p(); S.length > 0; ) S.pop()?.();
  };
}
export {
  _e as apply,
  _e as default
};
