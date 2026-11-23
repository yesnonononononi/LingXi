/* #bundle-source-hash: cae1b22822f1175dc9e5fc379ad90a2379b8a0cc */
const q = "lx-wallpaper-module-root-ZgIrI", z = "lx-wallpaper-module-media-4bcdE", J = "lx-wallpaper-module-scrim-lZG7s", Q = "lx-wallpaper-module-panel-Lvu5p", Y = "lx-wallpaper-module-card-KIdEw", ee = "lx-wallpaper-module-toolbar-6BBML", te = "lx-wallpaper-module-headTitle-M2ttM", ne = "lx-wallpaper-module-headHint-ZBNPG", ae = "lx-wallpaper-module-errorLine-Y83XG", le = "lx-wallpaper-module-btnRow-2gAqX", oe = "lx-wallpaper-module-btn-f-y2p", ie = "lx-wallpaper-module-btnPrimary-pqO5b", re = "lx-wallpaper-module-controls-qe-VR", se = "lx-wallpaper-module-controlLabel-FrZfP", ce = "lx-wallpaper-module-actionRow-kJ4Pt", de = "lx-wallpaper-module-sectionTitle-JUNa1", ue = "lx-wallpaper-module-emptyHint-I8zl6", pe = "lx-wallpaper-module-grid-rQDvj", ve = "lx-wallpaper-module-item-LhbbT", me = "lx-wallpaper-module-thumb-ot5kC", be = "lx-wallpaper-module-title-6o4gS", fe = "lx-wallpaper-module-meta-zqZgm", a = {
  root: q,
  media: z,
  scrim: J,
  panel: Q,
  card: Y,
  toolbar: ee,
  headTitle: te,
  headHint: ne,
  errorLine: ae,
  btnRow: le,
  btn: oe,
  btnPrimary: ie,
  controls: re,
  controlLabel: se,
  actionRow: ce,
  sectionTitle: de,
  emptyHint: ue,
  grid: pe,
  item: ve,
  thumb: me,
  title: be,
  meta: fe
}, I = "wallpaper-engine", F = {
  enabled: !0,
  activeId: "",
  activeMediaUrl: "",
  activeKind: "video",
  shade: 42,
  fit: "cover",
  muted: !0
}, M = {
  ".mp4": "video",
  ".m4v": "video",
  ".webm": "video",
  ".gif": "image",
  ".jpg": "image",
  ".jpeg": "image",
  ".png": "image",
  ".webp": "image"
}, ye = /* @__PURE__ */ new Set(["video", "image", "scene", "web"]), ge = /* @__PURE__ */ new Set([".jpg", ".jpeg", ".png", ".webp", ".gif"]), he = "M4 5a2 2 0 012-2h12a2 2 0 012 2v10a2 2 0 01-2 2H6a2 2 0 01-2-2V5zm4 14h8m-4-2v2";
function H(o) {
  const d = String(o ?? ""), e = d.lastIndexOf(".");
  return e >= 0 ? d.slice(e).toLowerCase() : "";
}
function K(o) {
  const e = { ...F, ...o && typeof o == "object" ? o : {} };
  return e.enabled = !!e.enabled, e.activeId = typeof e.activeId == "string" ? e.activeId : "", e.activeMediaUrl = typeof e.activeMediaUrl == "string" ? e.activeMediaUrl : "", e.activeKind = ye.has(e.activeKind) ? e.activeKind : "video", e.shade = Math.min(85, Math.max(0, Number(e.shade) || 0)), e.fit = e.fit === "contain" ? "contain" : "cover", e.muted = e.muted !== !1, e;
}
function we(o) {
  return { "--we-scrim-ink": `rgba(0, 0, 0, ${(o.shade / 100).toFixed(2)})` };
}
function P(o, d) {
  const e = String(d).split("/").filter(Boolean).map((v) => encodeURIComponent(v)).join("/");
  return `lx-media://grant/${encodeURIComponent(I)}/${encodeURIComponent(o)}/${e}`;
}
function ke(o, d) {
  const e = d ? H(d) : "";
  return e && M[e] ? M[e] ?? null : o === "scene" || e === ".json" || e === ".pkg" ? "scene" : o === "web" || e === ".html" || e === ".htm" ? "web" : null;
}
const Ie = [
  "",
  "431960",
  "content/431960",
  "workshop/content/431960",
  "steamapps/workshop/content/431960",
  "steam/steamapps/workshop/content/431960"
];
function Se(o) {
  const d = [], e = /"path"\s+"([^"]+)"/gi;
  let v;
  for (; (v = e.exec(o)) !== null; ) {
    const p = String(v[1]).replace(/\\\\/g, "\\").trim();
    p && d.push(p);
  }
  return d;
}
function A(o, d, e, v = "") {
  const p = JSON.parse(d);
  if (!p || typeof p != "object") return null;
  const c = typeof p.type == "string" ? p.type.toLowerCase() : "unknown", y = typeof p.file == "string" ? p.file.replace(/\\/g, "/") : "", s = ke(c, y), f = typeof p.preview == "string" ? p.preview.replace(/\\/g, "/") : "", S = !!(f && ge.has(H(f))), g = v ? `${v}/${o}` : o;
  let h = null, i = null;
  s === "video" || s === "image" ? (h = `${g}/${y}`, i = P(e, h)) : s === "scene" ? i = P(e, g) : s === "web" && y && (h = `${g}/${y}`, i = P(e, h));
  const m = typeof p.title == "string" && p.title.trim() ? p.title.trim() : o;
  return {
    id: o,
    title: m,
    type: c,
    file: h,
    kind: s,
    playable: !!(s && i),
    canCollect: s === "video" || s === "image",
    mediaUrl: i,
    previewUrl: S ? P(e, `${g}/${f}`) : null
  };
}
function Le() {
  const o = globalThis.LingXi;
  if (!o?.vue) throw new Error("Steam 壁纸工坊: 宿主没有暴露 globalThis.LingXi.vue");
  return o.vue;
}
let $ = null;
function Ue(o) {
  const d = globalThis;
  return d.WebWallGL ? Promise.resolve(d.WebWallGL) : $ || ($ = (async () => {
    if (typeof o.resolveAsset != "function" || typeof document > "u")
      throw new Error("当前环境不支持加载 WebWallGL 引擎");
    const e = await o.resolveAsset("assets/webwallgl.global.min.js");
    if (!e) throw new Error("未找到 WebWallGL 引擎资产");
    if (await new Promise((v, p) => {
      const c = document.createElement("script");
      c.src = e, c.async = !0, c.onload = () => v(), c.onerror = () => p(new Error("WebWallGL 引擎脚本加载失败")), (document.head || document.documentElement).appendChild(c);
    }), !d.WebWallGL) throw new Error("WebWallGL 全局对象未就绪");
    return d.WebWallGL;
  })().catch((e) => {
    throw $ = null, e;
  }), $);
}
function We(o) {
  const d = o.replace(/[?#].*$/, "").replace(/\/[^/]*$/, "");
  let e = null;
  return {
    key: d,
    project() {
      return e ??= fetch(`${d}/project.json`).then((v) => v.ok ? v.json() : null).catch(() => null).then((v) => ({ ...v && typeof v == "object" ? v : {}, type: "web" })), e;
    },
    async webEntry() {
      return { url: o };
    },
    scenePkg() {
      return Promise.reject(new Error("网页壁纸不包含 scene.pkg"));
    }
  };
}
function xe(o) {
  const { loadEngine: d, getHostEl: e, onError: v, onLoaded: p } = o;
  let c = null, y = "", s = 0;
  const f = () => {
    s += 1, y = "";
    const i = c;
    if (c = null, !!i)
      try {
        typeof i.destroy == "function" ? i.destroy() : i.release?.();
      } catch {
      }
  };
  return { sync: async (i) => {
    const m = i.activeKind === "scene" || i.activeKind === "web";
    if (!i.enabled || !i.activeMediaUrl || !m) {
      f();
      return;
    }
    if (!e()) return;
    const U = `${i.activeKind}|${i.activeMediaUrl}`, w = i.fit === "contain" ? "contain" : "cover", C = i.muted ? 0 : 1;
    if (c && y === U) {
      c.setFit(w), c.setVolume(C);
      return;
    }
    f();
    const W = ++s;
    try {
      const k = await d();
      if (W !== s || !e()) return;
      const T = k.createScene(e(), { fit: w, fps: 60, volume: C });
      c = T, y = U, await T.load(
        i.activeKind === "web" ? We(i.activeMediaUrl) : k.httpSource(i.activeMediaUrl)
      ), W === s && p?.();
    } catch (k) {
      if (W !== s) return;
      v?.(`场景壁纸加载失败：${k instanceof Error ? k.message : String(k)}`), f();
    }
  }, dispose: f, setFit: (i) => {
    c?.setFit(i);
  }, setVolume: (i) => {
    c?.setVolume(i);
  } };
}
function j() {
  return globalThis.LingXi?.hostFs ?? null;
}
function $e(o) {
  const { defineComponent: d, h: e, onBeforeUnmount: v, onMounted: p, ref: c, watch: y } = Le(), s = c(K(o.storage.get("config", F))), f = c(""), S = c(""), g = c([]), h = c([]), i = c(!1), m = c(""), U = c(""), w = (n) => {
    const t = K({ ...s.value, ...n });
    s.value = t, o.storage.set("config", t);
  }, C = async (n, t, r) => {
    const l = [];
    if (typeof n.readSubdirTextBatch == "function")
      try {
        const b = await n.readSubdirTextBatch({
          pluginId: I,
          grantId: t,
          relPath: r,
          targetFile: "project.json"
        });
        if (b.ok && Array.isArray(b.items)) {
          for (const L of b.items)
            try {
              const E = A(
                String(L.dirName),
                String(L.content),
                t,
                r
              );
              E && l.push(E);
            } catch {
            }
          return l;
        }
      } catch {
      }
    const u = await n.readDir({ pluginId: I, grantId: t, relPath: r });
    if (!u.ok || !Array.isArray(u.entries)) return [];
    for (const b of u.entries)
      if (b.isDirectory)
        try {
          const L = r ? `${r}/${b.name}/project.json` : `${b.name}/project.json`, E = await n.readText({ pluginId: I, grantId: t, relPath: L });
          if (!E.ok || !E.content) continue;
          const R = A(b.name, E.content, t, r);
          R && l.push(R);
        } catch {
        }
    return l;
  }, W = async (n, t) => {
    U.value = "";
    for (const r of Ie) {
      const l = await C(n, t, r);
      if (l.length > 0)
        return l.sort((u, b) => Number(b.playable) - Number(u.playable) || u.title.localeCompare(b.title)), l;
    }
    for (const r of ["steamapps/libraryfolders.vdf", "libraryfolders.vdf"])
      try {
        const l = await n.readText({ pluginId: I, grantId: t, relPath: r });
        if (l.ok && l.content) {
          const u = Se(l.content);
          if (u.length > 0) {
            U.value = `${(u[0] ?? "").replace(/[\\/]+$/, "")}\\steamapps\\workshop\\content\\431960`;
            break;
          }
        }
      } catch {
      }
    return [];
  }, k = async () => {
    const n = j();
    if (!n) {
      m.value = "受控本地文件能力仅在桌面端可用";
      return;
    }
    i.value = !0, m.value = "";
    try {
      const [t, r] = await Promise.all([
        n.listGrants({ pluginId: I }),
        n.listDataFiles({ pluginId: I })
      ]), l = t.ok && Array.isArray(t.items) ? t.items : [];
      if (l.length > 0) {
        const u = l[0];
        f.value = u.grantId, S.value = u.dir, g.value = await W(n, u.grantId);
      } else
        f.value = "", S.value = "", g.value = [];
      r.ok && Array.isArray(r.items) && (h.value = r.items.filter((u) => !!M[String(u.ext)]).map((u) => {
        const b = String(u.fileName), L = String(u.ext);
        return {
          id: b,
          name: b.slice(0, b.length - L.length),
          kind: M[L] ?? "video",
          mediaUrl: String(u.mediaUrl)
        };
      }));
    } catch (t) {
      m.value = t instanceof Error ? t.message : String(t);
    } finally {
      i.value = !1;
    }
  }, T = async () => {
    const n = j();
    if (n) {
      i.value = !0, m.value = "";
      try {
        const t = await n.pickDirectory({
          pluginId: I,
          title: "选择 Steam 根目录或 Wallpaper Engine 工坊目录（431960）",
          defaultPath: U.value || S.value || void 0
        });
        t.ok && t.grantId ? (f.value = t.grantId, S.value = t.dir || "", g.value = await W(n, t.grantId)) : !t.canceled && t.error && (m.value = t.error);
      } catch (t) {
        m.value = t instanceof Error ? t.message : String(t);
      } finally {
        i.value = !1;
      }
    }
  }, G = (n) => {
    !n.playable || !n.mediaUrl || (m.value = "", w({
      enabled: !0,
      activeId: `grant:${n.id}`,
      activeMediaUrl: n.mediaUrl,
      activeKind: n.kind ?? "video"
    }));
  }, D = async (n) => {
    const t = j();
    if (!(!t || !f.value || !n.canCollect || !n.file)) {
      i.value = !0, m.value = "";
      try {
        const r = await t.importFile({
          pluginId: I,
          grantId: f.value,
          relPath: n.file,
          targetName: `${n.id}_${n.file.split("/").pop()}`
        });
        if (!r.ok || !r.item) {
          m.value = r.error || "收藏壁纸失败";
          return;
        }
        const l = r.item;
        w({
          enabled: !0,
          activeId: l.fileName,
          activeMediaUrl: l.mediaUrl,
          activeKind: M[l.ext] ?? "video"
        }), await k();
      } catch (r) {
        m.value = r instanceof Error ? r.message : String(r);
      } finally {
        i.value = !1;
      }
    }
  }, N = (n) => {
    m.value = "", w({
      enabled: !0,
      activeId: n.id,
      activeMediaUrl: n.mediaUrl,
      activeKind: n.kind
    });
  }, B = async (n) => {
    const t = j();
    t && (await t.deleteDataFile({ pluginId: I, fileName: n.id }), s.value.activeId === n.id && w({ activeId: "", activeMediaUrl: "" }), await k());
  }, V = d({
    name: "SteamWallpaperMediaLayer",
    setup() {
      const n = c(null), t = xe({
        loadEngine: () => Ue(o),
        getHostEl: () => n.value,
        onError: (l) => {
          m.value = l;
        },
        onLoaded: () => {
          m.value = "";
        }
      });
      p(() => {
        t.sync(s.value);
      }), y(() => [s.value.enabled, s.value.activeMediaUrl, s.value.activeKind], () => {
        t.sync(s.value);
      }), y(() => s.value.fit, (l) => {
        t.setFit(l === "contain" ? "contain" : "cover");
      }), y(() => s.value.muted, (l) => {
        t.setVolume(l ? 0 : 1);
      }), v(() => {
        t.dispose();
      });
      const r = () => {
        m.value = "当前壁纸源文件加载失败（可能已取消订阅或移除了目录授权），请重新选择。";
      };
      return () => {
        const l = s.value;
        if (!l.enabled || !l.activeMediaUrl) return null;
        const u = l.fit === "contain" ? "contain" : "cover";
        let b;
        return l.activeKind === "scene" || l.activeKind === "web" ? b = e("div", { ref: n, class: a.media, "data-we-engine": l.activeKind }) : l.activeKind === "image" ? b = e("img", {
          class: a.media,
          src: l.activeMediaUrl,
          alt: "",
          style: { objectFit: u },
          onError: r
        }) : b = e("video", {
          class: a.media,
          src: l.activeMediaUrl,
          autoplay: !0,
          loop: !0,
          muted: l.muted,
          playsinline: !0,
          style: { objectFit: u },
          onError: r
        }), e("div", { class: a.root, style: we(l), "data-wallpaper-id": l.activeId }, [
          b,
          e("div", { class: a.scrim })
        ]);
      };
    }
  }), _ = (n) => n.playable ? n.kind === "video" ? "视频" : n.kind === "image" ? "图片" : n.kind === "scene" ? "动态场景" : n.kind === "web" ? "网页壁纸" : n.type : `${n.type} (暂不支持)`, O = d({
    name: "SteamWallpaperSettingsTab",
    setup() {
      return p(() => {
        k();
      }), () => {
        const n = s.value;
        return e("div", { class: a.panel }, [
          e("div", { class: a.card }, [
            e("div", { class: a.toolbar }, [
              e("div", null, [
                e("div", { class: a.headTitle }, "Steam Wallpaper Engine 壁纸"),
                e(
                  "div",
                  { class: a.headHint },
                  S.value ? `已授权目录：${S.value}` : "请选择 Steam 根目录、SteamLibrary 或 steamapps/workshop/content/431960 目录（插件自动向下定位）"
                )
              ]),
              e("div", { class: a.btnRow }, [
                e("button", { type: "button", class: a.btn, disabled: i.value, onClick: T }, "选择工坊目录"),
                e("button", { type: "button", class: a.btn, disabled: i.value, onClick: k }, "刷新"),
                e("button", {
                  type: "button",
                  class: n.enabled ? [a.btn, a.btnPrimary] : a.btn,
                  onClick: () => w({ enabled: !n.enabled })
                }, n.enabled ? "已开启壁纸" : "已暂停壁纸")
              ])
            ]),
            m.value ? e("div", { class: a.errorLine }, m.value) : null
          ]),
          e("div", { class: [a.card, a.controls] }, [
            e("label", { class: a.controlLabel }, [
              e("span", null, `遮罩暗度 ${n.shade}%`),
              e("input", {
                type: "range",
                min: 0,
                max: 85,
                value: n.shade,
                onInput: (t) => w({ shade: Number(t.target.value) })
              })
            ]),
            e("button", {
              type: "button",
              class: a.btn,
              onClick: () => w({ fit: n.fit === "cover" ? "contain" : "cover" })
            }, `填充：${n.fit === "cover" ? "铺满" : "适应"}`),
            e("button", {
              type: "button",
              class: a.btn,
              onClick: () => w({ muted: !n.muted })
            }, n.muted ? "静音：开" : "静音：关")
          ]),
          e("div", { class: a.card }, [
            e("div", { class: a.sectionTitle }, `工坊壁纸 (${g.value.length})`),
            g.value.length === 0 ? e("div", { class: a.emptyHint }, "未检测到工坊条目，请点击右上角「自动发现」或「选择工坊目录」定位到 431960 文件夹。") : e("div", { class: a.grid }, g.value.map((t) => {
              const r = n.activeId === `grant:${t.id}`;
              return e("div", { class: a.item, key: t.id }, [
                t.previewUrl ? e("img", { class: a.thumb, src: t.previewUrl, alt: t.title }) : e("div", { class: a.thumb }),
                e("div", { class: a.title, title: t.title }, t.title),
                e("div", { class: a.meta }, [
                  e("span", null, _(t)),
                  e("div", { class: a.actionRow }, [
                    e("button", {
                      type: "button",
                      "data-we-apply": t.id,
                      class: r ? [a.btn, a.btnPrimary] : a.btn,
                      disabled: !t.playable || i.value,
                      onClick: () => G(t)
                    }, r ? "使用中" : "应用"),
                    t.canCollect ? e("button", {
                      type: "button",
                      "data-we-collect": t.id,
                      class: a.btn,
                      disabled: i.value,
                      onClick: () => {
                        D(t);
                      }
                    }, "收藏") : null
                  ])
                ])
              ]);
            }))
          ]),
          h.value.length > 0 ? e("div", { class: a.card }, [
            e("div", { class: a.sectionTitle }, `已收藏本地壁纸 (${h.value.length})`),
            e("div", { class: a.grid }, h.value.map(
              (t) => e("div", { class: a.item, key: t.id }, [
                e("div", { class: a.title, title: t.id }, t.name),
                e("div", { class: a.meta }, [
                  e("span", null, t.kind === "video" ? "视频" : "图片"),
                  e("div", { class: a.actionRow }, [
                    e("button", {
                      type: "button",
                      class: n.activeId === t.id ? [a.btn, a.btnPrimary] : a.btn,
                      onClick: () => N(t)
                    }, n.activeId === t.id ? "使用中" : "应用"),
                    e("button", {
                      type: "button",
                      class: a.btn,
                      onClick: () => {
                        B(t);
                      }
                    }, "删除")
                  ])
                ])
              ])
            ))
          ]) : null
        ]);
      };
    }
  });
  let x = null;
  const X = y(s, (n) => {
    const t = !!(n.enabled && n.activeMediaUrl);
    t && !x ? x = o.slots.contribute("app.background.media", {
      key: "steam-wallpaper-media",
      component: V
    }) : !t && x && (x(), x = null);
  }, { immediate: !0, flush: "sync" }), Z = o.slots.contribute("settings.section", {
    key: "steam-wallpaper",
    label: "Steam 壁纸",
    iconPath: he,
    order: 20,
    component: O
  });
  return () => {
    X(), Z(), x?.();
  };
}
export {
  $e as activate,
  xe as createSceneRuntime,
  $e as default
};
