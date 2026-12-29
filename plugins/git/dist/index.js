/* #bundle-source-hash: 9a47184dfdfa7b01db7d2f820a42fdee003fcf76 */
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
const _ = e.defineComponent;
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
const s = e.h;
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
const U = e.onBeforeUnmount;
e.onBeforeUpdate;
e.onDeactivated;
e.onErrorCaptured;
const q = e.onMounted;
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
const p = e.ref;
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
const $ = "lx-runtime-module-panel-I9QDq", z = "lx-runtime-module-card-v7aNa", j = "lx-runtime-module-row-EFcsn", K = "lx-runtime-module-body-lTE7o", X = "lx-runtime-module-title-3oyb9", Z = "lx-runtime-module-desc-EXaRz", J = "lx-runtime-module-summary-Xf0Sk", Q = "lx-runtime-module-hint-e3BeO", Y = "lx-runtime-module-errorText-DtjMj", ee = "lx-runtime-module-progress-gk4C0", te = "lx-runtime-module-actions-OEIdo", re = "lx-runtime-module-input-kPgmj", oe = "lx-runtime-module-primaryBtn-ZDLJL", ne = "lx-runtime-module-secondaryBtn-0U2no", n = {
  panel: $,
  card: z,
  row: j,
  body: K,
  title: X,
  desc: Z,
  summary: J,
  hint: Q,
  errorText: Y,
  progress: ee,
  actions: te,
  input: re,
  primaryBtn: oe,
  secondaryBtn: ne
}, B = "/git/runtime", A = "/git/runtime/download", se = "/config/current", ae = "/config/current/update";
function ie() {
  return {
    ok: !1,
    status: 0,
    errMsg: "宿主未开放后端接口能力"
  };
}
async function h(t, a, o) {
  if (!t) return ie();
  try {
    const i = await t.request(a);
    return i.ok ? i : {
      ok: !1,
      status: i.status,
      errMsg: i.errMsg || o
    };
  } catch (i) {
    return {
      ok: !1,
      status: 0,
      errMsg: i instanceof Error && i.message ? i.message : o
    };
  }
}
function le(t) {
  return h(t, { method: "GET", path: B }, "读取 Git 运行时状态失败");
}
function ue(t) {
  return h(t, { method: "POST", path: A }, "启动 Git 运行时下载失败");
}
function ce(t) {
  return h(t, { method: "DELETE", path: A }, "取消 Git 运行时下载失败");
}
function de(t) {
  return h(t, { method: "DELETE", path: B }, "卸载 Git 运行时失败");
}
async function fe(t) {
  const a = await h(
    t,
    { method: "GET", path: se },
    "读取工作树目录失败"
  );
  return a.ok ? { ok: !0, status: a.status, data: { worktreePath: a.data?.gitWorktreePath ?? null } } : { ok: !1, status: a.status, errMsg: a.errMsg };
}
function pe(t, a) {
  return h(
    t,
    { method: "POST", path: ae, body: { gitWorktreePath: a } },
    "保存工作树目录失败"
  );
}
function S(t) {
  if (!t || t <= 0 || !Number.isFinite(t)) return "0 B";
  const a = ["B", "KB", "MB", "GB"];
  let o = t, i = 0;
  for (; o >= 1024 && i < a.length - 1; )
    o /= 1024, i += 1;
  return `${o.toFixed(o >= 100 || i === 0 ? 0 : 1)} ${a[i]}`;
}
const me = 1e3;
function N(t) {
  return typeof t != "number" || !Number.isFinite(t) ? 0 : Math.max(0, Math.min(100, Math.round(t)));
}
function ve(t, a) {
  if (!t)
    return a ? "正在读取状态" : "未安装";
  if (t.status === "INSTALLED")
    return `已安装${t.version ? ` ${t.version}` : ""}（占用 ${S(Math.max(0, t.diskBytes))}）`;
  if (t.status === "DOWNLOADING") {
    const o = N(t.percent);
    return t.totalBytes > 0 ? `下载中 ${o}%（${S(t.downloadedBytes)} / ${S(t.totalBytes)}）` : `下载中 ${o}%`;
  }
  return t.status === "FAILED" ? "下载失败" : "未安装";
}
function he(t) {
  return t ? t.unavailableReason ? { text: t.unavailableReason, isError: !1 } : t.status === "FAILED" && t.error ? { text: t.error, isError: !0 } : { text: "", isError: !1 } : { text: "", isError: !1 };
}
function ye(t, a) {
  return _({
    name: "GitVersionControlTab",
    setup() {
      const o = p(null), i = p(!0), d = p(!1), l = p(""), E = p(""), y = p(""), m = p(!1), v = p("");
      let g = null, b = !1, x = 0;
      const c = () => !b && !a.isDisposed(), T = () => {
        g != null && (clearTimeout(g), g = null);
      }, R = () => {
        T(), !(!c() || o.value?.status !== "DOWNLOADING") && (g = setTimeout(() => {
          g = null, M();
        }, me));
      }, D = (r) => {
        o.value = r, l.value = "", R();
      }, M = async () => {
        if (!c()) return;
        const r = ++x, u = await le(t);
        if (!(!c() || r !== x)) {
          if (i.value = !1, u.ok && u.data) {
            D(u.data);
            return;
          }
          T(), l.value = u.errMsg || "读取 Git 运行时状态失败";
        }
      }, k = async (r) => {
        if (d.value || !c()) return;
        d.value = !0, l.value = "", T();
        const u = ++x;
        try {
          const f = await r();
          if (!c() || u !== x) return;
          if (f.ok && f.data) {
            D(f.data);
            return;
          }
          l.value = f.errMsg || "操作失败", R();
        } finally {
          c() && (d.value = !1);
        }
      }, I = (r) => {
        E.value = r.worktreePath ?? "", y.value = E.value, v.value = "";
      }, C = async () => {
        if (!c()) return;
        const r = await fe(t);
        if (c()) {
          if (r.ok && r.data) {
            I(r.data);
            return;
          }
          v.value = r.errMsg || "读取工作树目录失败";
        }
      }, O = async () => {
        if (!(m.value || !c())) {
          m.value = !0, v.value = "";
          try {
            const r = await pe(t, y.value.trim());
            if (!c()) return;
            if (!r.ok) {
              v.value = r.errMsg || "保存工作树目录失败";
              return;
            }
            await C();
          } finally {
            m.value = !1;
          }
        }
      }, G = a.onDispose(() => {
        T();
      });
      q(() => {
        M(), C();
      }), U(() => {
        b = !0, T(), G();
      });
      const L = w(() => o.value?.status === "DOWNLOADING"), P = w(() => N(o.value?.percent)), V = w(() => ve(o.value, i.value)), W = w(() => he(o.value)), F = w(() => y.value.trim() !== E.value), H = () => {
        const r = o.value;
        if (r?.status === "DOWNLOADING")
          return s(
            "button",
            {
              type: "button",
              class: n.secondaryBtn,
              disabled: d.value,
              onClick: () => {
                k(() => ce(t));
              }
            },
            "取消"
          );
        if (r?.status === "INSTALLED")
          return s(
            "button",
            {
              type: "button",
              class: n.secondaryBtn,
              disabled: d.value,
              onClick: () => {
                k(() => de(t));
              }
            },
            "卸载"
          );
        const u = r?.status === "FAILED", f = d.value || i.value || !r?.downloadable;
        return s(
          "button",
          {
            type: "button",
            class: n.primaryBtn,
            disabled: f,
            onClick: () => {
              k(() => ue(t));
            }
          },
          u ? "重试" : "下载"
        );
      };
      return () => {
        const r = W.value, u = l.value && l.value !== r.text ? l.value : "";
        return s("div", { class: n.panel }, [
          s("section", { class: n.card, "aria-label": "Git 运行时" }, [
            s("div", { class: n.row }, [
              s("div", { class: n.body }, [
                s("h5", { class: n.title }, "Git 运行时"),
                s(
                  "p",
                  { class: n.desc },
                  "版本控制功能依赖独立的 Git 运行时，由应用按需下载到本机数据目录，不随安装包分发。"
                ),
                s("p", { class: n.summary, role: "status", "aria-live": "polite" }, V.value),
                r.text ? s("p", { class: r.isError ? n.errorText : n.hint }, r.text) : null,
                u ? s("p", { class: n.errorText, role: "alert" }, u) : null,
                L.value ? s("progress", {
                  class: n.progress,
                  value: P.value,
                  max: 100,
                  role: "progressbar",
                  "aria-valuemin": 0,
                  "aria-valuemax": 100,
                  "aria-valuenow": P.value,
                  "aria-label": "Git 运行时下载进度"
                }) : null
              ]),
              s("div", { class: n.actions }, [H()])
            ])
          ]),
          s("section", { class: n.card, "aria-label": "工作树目录" }, [
            s("div", { class: n.row }, [
              s("div", { class: n.body }, [
                s("h5", { class: n.title }, "工作树目录"),
                s(
                  "p",
                  { class: n.desc },
                  "新建工作树落在该目录下的「仓库名/lx_仓库名_小时分钟」；留空保存则回到默认目录。"
                ),
                s("input", {
                  class: n.input,
                  type: "text",
                  value: y.value,
                  placeholder: "留空使用默认目录",
                  "aria-label": "工作树根目录",
                  spellcheck: !1,
                  disabled: m.value,
                  onInput: (f) => {
                    y.value = f.target.value;
                  }
                }),
                v.value ? s("p", { class: n.errorText, role: "alert" }, v.value) : null
              ]),
              s("div", { class: n.actions }, [
                s(
                  "button",
                  {
                    type: "button",
                    class: n.primaryBtn,
                    disabled: m.value || !F.value,
                    onClick: () => {
                      O();
                    }
                  },
                  m.value ? "保存中" : "保存"
                )
              ])
            ])
          ])
        ]);
      };
    }
  });
}
const ge = "M6 3v12M21 6a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM9 18a3 3 0 1 1-6 0a3 3 0 0 1 6 0ZM18 9a9 9 0 0 1-9 9";
function Te(t) {
  let a = !1;
  const o = /* @__PURE__ */ new Set(), i = {
    isDisposed: () => a,
    onDispose: (l) => a ? (l(), () => {
    }) : (o.add(l), () => {
      o.delete(l);
    })
  }, d = t.registerSettingsTab({
    id: "version-control",
    title: "版本控制",
    iconPath: ge,
    order: 200,
    component: ye(t.api, i)
  });
  return () => {
    if (!a) {
      a = !0;
      for (const l of [...o])
        l();
      o.clear(), d();
    }
  };
}
export {
  Te as activate,
  Te as default
};
