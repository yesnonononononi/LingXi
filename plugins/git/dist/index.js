/* #bundle-source-hash: 3dbe9ce0cc13e6a7c08ad31077493825b4a50586 */
const e = globalThis.LingXi && globalThis.LingXi.vue;
if (!e) throw new Error("插件需要宿主 Vue 运行时：globalThis.LingXi.vue 不可用");
e.BaseTransition;
e.BaseTransitionPropsValidators;
e.Comment;
e.DeprecationTypes;
e.EffectScope;
e.ErrorCodes;
e.ErrorTypeStrings;
e.Fragment;
e.KeepAlive;
e.ReactiveEffect;
e.Static;
e.Suspense;
e.Teleport;
e.Text;
e.TrackOpTypes;
e.Transition;
e.TransitionGroup;
e.TriggerOpTypes;
e.VueElement;
e.__esModule;
e.assertNumber;
e.callWithAsyncErrorHandling;
e.callWithErrorHandling;
e.camelize;
e.capitalize;
e.cloneVNode;
e.compatUtils;
e.compile;
const w = e.computed;
e.createApp;
e.createBlock;
e.createCommentVNode;
e.createElementBlock;
e.createElementVNode;
e.createHydrationRenderer;
e.createPropsRestProxy;
e.createRenderer;
e.createSSRApp;
e.createSlots;
e.createStaticVNode;
e.createTextVNode;
e.createVNode;
e.customRef;
e.defineAsyncComponent;
const W = e.defineComponent;
e.defineCustomElement;
e.defineEmits;
e.defineExpose;
e.defineModel;
e.defineOptions;
e.defineProps;
e.defineSSRCustomElement;
e.defineSlots;
e.devtools;
e.effect;
e.effectScope;
e.getCurrentInstance;
e.getCurrentScope;
e.getCurrentWatcher;
e.getTransitionRawChildren;
e.guardReactiveProps;
const a = e.h;
e.handleError;
e.hasInjectionContext;
e.hydrate;
e.hydrateOnIdle;
e.hydrateOnInteraction;
e.hydrateOnMediaQuery;
e.hydrateOnVisible;
e.initCustomFormatter;
e.initDirectivesForSSR;
e.inject;
e.isMemoSame;
e.isProxy;
e.isReactive;
e.isReadonly;
e.isRef;
e.isRuntimeOnly;
e.isShallow;
e.isVNode;
e.markRaw;
e.mergeDefaults;
e.mergeModels;
e.mergeProps;
e.nextTick;
e.nodeOps;
e.normalizeClass;
e.normalizeProps;
e.normalizeStyle;
e.onActivated;
e.onBeforeMount;
const F = e.onBeforeUnmount;
e.onBeforeUpdate;
e.onDeactivated;
e.onErrorCaptured;
const _ = e.onMounted;
e.onRenderTracked;
e.onRenderTriggered;
e.onScopeDispose;
e.onServerPrefetch;
e.onUnmounted;
e.onUpdated;
e.onWatcherCleanup;
e.openBlock;
e.patchProp;
e.popScopeId;
e.provide;
e.proxyRefs;
e.pushScopeId;
e.queuePostFlushCb;
e.reactive;
e.readonly;
const m = e.ref;
e.registerRuntimeCompiler;
e.render;
e.renderList;
e.renderSlot;
e.resolveComponent;
e.resolveDirective;
e.resolveDynamicComponent;
e.resolveFilter;
e.resolveTransitionHooks;
e.setBlockTracking;
e.setDevtoolsHook;
e.setTransitionHooks;
e.shallowReactive;
e.shallowReadonly;
e.shallowRef;
e.ssrContextKey;
e.ssrUtils;
e.stop;
e.toDisplayString;
e.toHandlerKey;
e.toHandlers;
e.toRaw;
e.toRef;
e.toRefs;
e.toValue;
e.transformVNodeArgs;
e.triggerRef;
e.unref;
e.useAttrs;
e.useCssModule;
e.useCssVars;
e.useHost;
e.useId;
e.useModel;
e.useSSRContext;
e.useShadowRoot;
e.useSlots;
e.useTemplateRef;
e.useTransitionState;
e.vModelCheckbox;
e.vModelDynamic;
e.vModelRadio;
e.vModelSelect;
e.vModelText;
e.vShow;
e.version;
e.warn;
e.watch;
e.watchEffect;
e.watchPostEffect;
e.watchSyncEffect;
e.withAsyncContext;
e.withCtx;
e.withDefaults;
e.withDirectives;
e.withKeys;
e.withMemo;
e.withModifiers;
e.withScopeId;
const U = "lx-runtime-module-panel-I9QDq", q = "lx-runtime-module-card-v7aNa", $ = "lx-runtime-module-row-EFcsn", z = "lx-runtime-module-body-lTE7o", K = "lx-runtime-module-title-3oyb9", X = "lx-runtime-module-desc-EXaRz", j = "lx-runtime-module-summary-Xf0Sk", Z = "lx-runtime-module-hint-e3BeO", J = "lx-runtime-module-errorText-DtjMj", Q = "lx-runtime-module-progress-gk4C0", Y = "lx-runtime-module-actions-OEIdo", ee = "lx-runtime-module-path-q-f3K", te = "lx-runtime-module-primaryBtn-ZDLJL", re = "lx-runtime-module-secondaryBtn-0U2no", s = {
  panel: U,
  card: q,
  row: $,
  body: z,
  title: K,
  desc: X,
  summary: j,
  hint: Z,
  errorText: J,
  progress: Q,
  actions: Y,
  path: ee,
  primaryBtn: te,
  secondaryBtn: re
}, P = "/git/runtime", B = "/git/runtime/download", oe = "/config/current", ne = "/config/current/update";
function se() {
  return {
    ok: !1,
    status: 0,
    errMsg: "宿主未开放后端接口能力"
  };
}
async function v(t, r, n) {
  if (!t) return se();
  try {
    const i = await t.request(r);
    return i.ok ? i : {
      ok: !1,
      status: i.status,
      errMsg: i.errMsg || n
    };
  } catch (i) {
    return {
      ok: !1,
      status: 0,
      errMsg: i instanceof Error && i.message ? i.message : n
    };
  }
}
function ae(t) {
  return v(t, { method: "GET", path: P }, "读取 Git 运行时状态失败");
}
function ie(t) {
  return v(t, { method: "POST", path: B }, "启动 Git 运行时下载失败");
}
function le(t) {
  return v(t, { method: "DELETE", path: B }, "取消 Git 运行时下载失败");
}
function ue(t) {
  return v(t, { method: "DELETE", path: P }, "卸载 Git 运行时失败");
}
async function ce(t) {
  const r = await v(
    t,
    { method: "GET", path: oe },
    "读取工作树目录失败"
  );
  return r.ok ? { ok: !0, status: r.status, data: { worktreePath: r.data?.gitWorktreePath ?? null } } : { ok: !1, status: r.status, errMsg: r.errMsg };
}
function de(t, r) {
  return v(
    t,
    { method: "POST", path: ne, body: { gitWorktreePath: r } },
    "保存工作树目录失败"
  );
}
function k(t) {
  if (!t || t <= 0 || !Number.isFinite(t)) return "0 B";
  const r = ["B", "KB", "MB", "GB"];
  let n = t, i = 0;
  for (; n >= 1024 && i < r.length - 1; )
    n /= 1024, i += 1;
  return `${n.toFixed(n >= 100 || i === 0 ? 0 : 1)} ${r[i]}`;
}
const fe = 1e3;
function pe() {
  const r = globalThis.LingXi?.pickDirectory;
  return typeof r == "function" ? () => r() : null;
}
function A(t) {
  return typeof t != "number" || !Number.isFinite(t) ? 0 : Math.max(0, Math.min(100, Math.round(t)));
}
function me(t, r) {
  if (!t)
    return r ? "正在读取状态" : "未安装";
  if (t.status === "INSTALLED")
    return `已安装${t.version ? ` ${t.version}` : ""}（占用 ${k(Math.max(0, t.diskBytes))}）`;
  if (t.status === "DOWNLOADING") {
    const n = A(t.percent);
    return t.totalBytes > 0 ? `下载中 ${n}%（${k(t.downloadedBytes)} / ${k(t.totalBytes)}）` : `下载中 ${n}%`;
  }
  return t.status === "FAILED" ? "下载失败" : "未安装";
}
function ve(t) {
  return t ? t.unavailableReason ? { text: t.unavailableReason, isError: !1 } : t.status === "FAILED" && t.error ? { text: t.error, isError: !0 } : { text: "", isError: !1 } : { text: "", isError: !1 };
}
function he(t, r) {
  return W({
    name: "GitVersionControlTab",
    setup() {
      const n = m(null), i = m(!0), f = m(!1), u = m(""), x = m(""), g = m(!1), p = m("");
      let h = null, S = !1, T = 0;
      const c = () => !S && !r.isDisposed(), y = () => {
        h != null && (clearTimeout(h), h = null);
      }, b = () => {
        y(), !(!c() || n.value?.status !== "DOWNLOADING") && (h = setTimeout(() => {
          h = null, R();
        }, fe));
      }, D = (o) => {
        n.value = o, u.value = "", b();
      }, R = async () => {
        if (!c()) return;
        const o = ++T, l = await ae(t);
        if (!(!c() || o !== T)) {
          if (i.value = !1, l.ok && l.data) {
            D(l.data);
            return;
          }
          y(), u.value = l.errMsg || "读取 Git 运行时状态失败";
        }
      }, E = async (o) => {
        if (f.value || !c()) return;
        f.value = !0, u.value = "", y();
        const l = ++T;
        try {
          const d = await o();
          if (!c() || l !== T) return;
          if (d.ok && d.data) {
            D(d.data);
            return;
          }
          u.value = d.errMsg || "操作失败", b();
        } finally {
          c() && (f.value = !1);
        }
      }, N = (o) => {
        x.value = o.worktreePath ?? "", p.value = "";
      }, M = async () => {
        if (!c()) return;
        const o = await ce(t);
        if (c()) {
          if (o.ok && o.data) {
            N(o.data);
            return;
          }
          p.value = o.errMsg || "读取工作树目录失败";
        }
      }, I = async () => {
        if (g.value || !c()) return;
        const o = pe();
        if (!o) {
          p.value = "宿主未开放目录选择能力";
          return;
        }
        g.value = !0, p.value = "";
        try {
          const l = await o();
          if (!l || !c()) return;
          const d = await de(t, l);
          if (!c()) return;
          if (!d.ok) {
            p.value = d.errMsg || "保存工作树目录失败";
            return;
          }
          await M();
        } finally {
          g.value = !1;
        }
      }, O = r.onDispose(() => {
        y();
      });
      _(() => {
        R(), M();
      }), F(() => {
        S = !0, y(), O();
      });
      const L = w(() => n.value?.status === "DOWNLOADING"), C = w(() => A(n.value?.percent)), G = w(() => me(n.value, i.value)), H = w(() => ve(n.value)), V = () => {
        const o = n.value;
        if (o?.status === "DOWNLOADING")
          return a(
            "button",
            {
              type: "button",
              class: s.secondaryBtn,
              disabled: f.value,
              onClick: () => {
                E(() => le(t));
              }
            },
            "取消"
          );
        if (o?.status === "INSTALLED")
          return a(
            "button",
            {
              type: "button",
              class: s.secondaryBtn,
              disabled: f.value,
              onClick: () => {
                E(() => ue(t));
              }
            },
            "卸载"
          );
        const l = o?.status === "FAILED", d = f.value || i.value || !o?.downloadable;
        return a(
          "button",
          {
            type: "button",
            class: s.primaryBtn,
            disabled: d,
            onClick: () => {
              E(() => ie(t));
            }
          },
          l ? "重试" : "下载"
        );
      };
      return () => {
        const o = H.value, l = u.value && u.value !== o.text ? u.value : "";
        return a("div", { class: s.panel }, [
          a("section", { class: s.card, "aria-label": "Git 运行时" }, [
            a("div", { class: s.row }, [
              a("div", { class: s.body }, [
                a("h5", { class: s.title }, "Git 运行时"),
                a(
                  "p",
                  { class: s.desc },
                  "版本控制功能依赖独立的 Git 运行时，由应用按需下载到本机数据目录，不随安装包分发。"
                ),
                a("p", { class: s.summary, role: "status", "aria-live": "polite" }, G.value),
                o.text ? a("p", { class: o.isError ? s.errorText : s.hint }, o.text) : null,
                l ? a("p", { class: s.errorText, role: "alert" }, l) : null,
                L.value ? a("progress", {
                  class: s.progress,
                  value: C.value,
                  max: 100,
                  role: "progressbar",
                  "aria-valuemin": 0,
                  "aria-valuemax": 100,
                  "aria-valuenow": C.value,
                  "aria-label": "Git 运行时下载进度"
                }) : null
              ]),
              a("div", { class: s.actions }, [V()])
            ])
          ]),
          a("section", { class: s.card, "aria-label": "工作树目录" }, [
            a("div", { class: s.row }, [
              a("div", { class: s.body }, [
                a("h5", { class: s.title }, "工作树目录"),
                a("p", { class: s.desc }, "新建工作树落在该目录下的「仓库名/lx_仓库名_小时分钟」。"),
                a("p", { class: s.path, title: x.value }, x.value || "—"),
                p.value ? a("p", { class: s.errorText, role: "alert" }, p.value) : null
              ]),
              a("div", { class: s.actions }, [
                a(
                  "button",
                  {
                    type: "button",
                    class: s.secondaryBtn,
                    disabled: g.value,
                    onClick: () => {
                      I();
                    }
                  },
                  "更改"
                )
              ])
            ])
          ])
        ]);
      };
    }
  });
}
const ye = "M6 3v12M21 6a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM18 9a9 9 0 0 1-9 9";
function ge(t) {
  let r = !1;
  const n = /* @__PURE__ */ new Set(), i = {
    isDisposed: () => r,
    onDispose: (u) => r ? (u(), () => {
    }) : (n.add(u), () => {
      n.delete(u);
    })
  }, f = t.registerSettingsTab({
    id: "version-control",
    title: "版本控制",
    iconPath: ye,
    order: 200,
    component: he(t.api, i)
  });
  return () => {
    if (!r) {
      r = !0;
      for (const u of [...n])
        u();
      n.clear(), f();
    }
  };
}
export {
  ge as activate,
  ge as default
};
