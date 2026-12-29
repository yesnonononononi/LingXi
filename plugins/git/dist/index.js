/* #bundle-source-hash: 04625d16d9633d7552eecd22d0f85e3385419206 */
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
const h = e.computed;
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
const k = e.defineComponent;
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
const i = e.h;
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
const O = e.onBeforeUnmount;
e.onBeforeUpdate;
e.onDeactivated;
e.onErrorCaptured;
const P = e.onMounted;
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
const y = e.ref;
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
const G = "lx-runtime-module-panel-I9QDq", V = "lx-runtime-module-card-v7aNa", F = "lx-runtime-module-row-EFcsn", H = "lx-runtime-module-body-lTE7o", U = "lx-runtime-module-title-3oyb9", q = "lx-runtime-module-desc-EXaRz", W = "lx-runtime-module-summary-Xf0Sk", _ = "lx-runtime-module-hint-e3BeO", $ = "lx-runtime-module-errorText-DtjMj", z = "lx-runtime-module-progress-gk4C0", K = "lx-runtime-module-actions-OEIdo", X = "lx-runtime-module-primaryBtn-ZDLJL", j = "lx-runtime-module-secondaryBtn-0U2no", s = {
  panel: G,
  card: V,
  row: F,
  body: H,
  title: U,
  desc: q,
  summary: W,
  hint: _,
  errorText: $,
  progress: z,
  actions: K,
  primaryBtn: X,
  secondaryBtn: j
}, b = "/git/runtime", M = "/git/runtime/download";
function Z() {
  return {
    ok: !1,
    status: 0,
    errMsg: "宿主未开放后端接口能力"
  };
}
async function g(t, a, o) {
  if (!t) return Z();
  try {
    const r = await t.request(a);
    return r.ok && r.data != null ? r : {
      ok: !1,
      status: r.status,
      errMsg: r.errMsg || o
    };
  } catch (r) {
    return {
      ok: !1,
      status: 0,
      errMsg: r instanceof Error && r.message ? r.message : o
    };
  }
}
function Q(t) {
  return g(t, { method: "GET", path: b }, "读取 Git 运行时状态失败");
}
function J(t) {
  return g(t, { method: "POST", path: M }, "启动 Git 运行时下载失败");
}
function Y(t) {
  return g(t, { method: "DELETE", path: M }, "取消 Git 运行时下载失败");
}
function ee(t) {
  return g(t, { method: "DELETE", path: b }, "卸载 Git 运行时失败");
}
function x(t) {
  if (!t || t <= 0 || !Number.isFinite(t)) return "0 B";
  const a = ["B", "KB", "MB", "GB"];
  let o = t, r = 0;
  for (; o >= 1024 && r < a.length - 1; )
    o /= 1024, r += 1;
  return `${o.toFixed(o >= 100 || r === 0 ? 0 : 1)} ${a[r]}`;
}
const te = 1e3;
function C(t) {
  return typeof t != "number" || !Number.isFinite(t) ? 0 : Math.max(0, Math.min(100, Math.round(t)));
}
function oe(t, a) {
  if (!t)
    return a ? "正在读取状态" : "未安装";
  if (t.status === "INSTALLED")
    return `已安装${t.version ? ` ${t.version}` : ""}（占用 ${x(Math.max(0, t.diskBytes))}）`;
  if (t.status === "DOWNLOADING") {
    const o = C(t.percent);
    return t.totalBytes > 0 ? `下载中 ${o}%（${x(t.downloadedBytes)} / ${x(t.totalBytes)}）` : `下载中 ${o}%`;
  }
  return t.status === "FAILED" ? "下载失败" : "未安装";
}
function re(t) {
  return t ? t.unavailableReason ? { text: t.unavailableReason, isError: !1 } : t.status === "FAILED" && t.error ? { text: t.error, isError: !0 } : { text: "", isError: !1 } : { text: "", isError: !1 };
}
function ne(t, a) {
  return k({
    name: "GitVersionControlTab",
    setup() {
      const o = y(null), r = y(!0), c = y(!1), l = y("");
      let f = null, E = !1, v = 0;
      const d = () => !E && !a.isDisposed(), p = () => {
        f != null && (clearTimeout(f), f = null);
      }, S = () => {
        p(), !(!d() || o.value?.status !== "DOWNLOADING") && (f = setTimeout(() => {
          f = null, w();
        }, te));
      }, R = (n) => {
        o.value = n, l.value = "", S();
      }, w = async () => {
        if (!d()) return;
        const n = ++v, u = await Q(t);
        if (!(!d() || n !== v)) {
          if (r.value = !1, u.ok && u.data) {
            R(u.data);
            return;
          }
          p(), l.value = u.errMsg || "读取 Git 运行时状态失败";
        }
      }, T = async (n) => {
        if (c.value || !d()) return;
        c.value = !0, l.value = "", p();
        const u = ++v;
        try {
          const m = await n();
          if (!d() || u !== v) return;
          if (m.ok && m.data) {
            R(m.data);
            return;
          }
          l.value = m.errMsg || "操作失败", S();
        } finally {
          d() && (c.value = !1);
        }
      }, B = a.onDispose(() => {
        p();
      });
      P(() => {
        w();
      }), O(() => {
        E = !0, p(), B();
      });
      const A = h(() => o.value?.status === "DOWNLOADING"), D = h(() => C(o.value?.percent)), N = h(() => oe(o.value, r.value)), I = h(() => re(o.value)), L = () => {
        const n = o.value;
        if (n?.status === "DOWNLOADING")
          return i(
            "button",
            {
              type: "button",
              class: s.secondaryBtn,
              disabled: c.value,
              onClick: () => {
                T(() => Y(t));
              }
            },
            "取消"
          );
        if (n?.status === "INSTALLED")
          return i(
            "button",
            {
              type: "button",
              class: s.secondaryBtn,
              disabled: c.value,
              onClick: () => {
                T(() => ee(t));
              }
            },
            "卸载"
          );
        const u = n?.status === "FAILED", m = c.value || r.value || !n?.downloadable;
        return i(
          "button",
          {
            type: "button",
            class: s.primaryBtn,
            disabled: m,
            onClick: () => {
              T(() => J(t));
            }
          },
          u ? "重试" : "下载"
        );
      };
      return () => {
        const n = I.value, u = l.value && l.value !== n.text ? l.value : "";
        return i("div", { class: s.panel }, [
          i("section", { class: s.card, "aria-label": "Git 运行时" }, [
            i("div", { class: s.row }, [
              i("div", { class: s.body }, [
                i("h5", { class: s.title }, "Git 运行时"),
                i(
                  "p",
                  { class: s.desc },
                  "版本控制功能依赖独立的 Git 运行时，由应用按需下载到本机数据目录，不随安装包分发。"
                ),
                i("p", { class: s.summary, role: "status", "aria-live": "polite" }, N.value),
                n.text ? i("p", { class: n.isError ? s.errorText : s.hint }, n.text) : null,
                u ? i("p", { class: s.errorText, role: "alert" }, u) : null,
                A.value ? i("progress", {
                  class: s.progress,
                  value: D.value,
                  max: 100,
                  role: "progressbar",
                  "aria-valuemin": 0,
                  "aria-valuemax": 100,
                  "aria-valuenow": D.value,
                  "aria-label": "Git 运行时下载进度"
                }) : null
              ]),
              i("div", { class: s.actions }, [L()])
            ])
          ])
        ]);
      };
    }
  });
}
const se = "M6 3v12M21 6a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM18 9a9 9 0 0 1-9 9";
function ae(t) {
  let a = !1;
  const o = /* @__PURE__ */ new Set(), r = {
    isDisposed: () => a,
    onDispose: (l) => a ? (l(), () => {
    }) : (o.add(l), () => {
      o.delete(l);
    })
  }, c = t.registerSettingsTab({
    id: "version-control",
    title: "版本控制",
    iconPath: se,
    order: 200,
    component: ne(t.api, r)
  });
  return () => {
    if (!a) {
      a = !0;
      for (const l of [...o])
        l();
      o.clear(), c();
    }
  };
}
export {
  ae as activate,
  ae as default
};
