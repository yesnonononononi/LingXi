/* #bundle-source-hash: a88092a6a30cb76401ef32549b6035b2c6f8393f */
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
const O = e.computed;
e.createApp;
e.createBlock;
e.createCommentVNode;
const b = e.createElementBlock, c = e.createElementVNode;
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
const z = e.defineComponent;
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
e.h;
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
const L = e.markRaw;
e.mergeDefaults;
e.mergeModels;
e.mergeProps;
e.nextTick;
e.nodeOps;
const r = e.normalizeClass;
e.normalizeProps;
e.normalizeStyle;
e.onActivated;
e.onBeforeMount;
const U = e.onBeforeUnmount;
e.onBeforeUpdate;
e.onDeactivated;
e.onErrorCaptured;
const K = e.onMounted;
e.onRenderTracked;
e.onRenderTriggered;
e.onScopeDispose;
e.onServerPrefetch;
e.onUnmounted;
e.onUpdated;
e.onWatcherCleanup;
const w = e.openBlock;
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
const j = e.toDisplayString;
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
const F = e.vModelText;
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
const W = e.withDirectives;
e.withKeys;
e.withMemo;
e.withModifiers;
e.withScopeId;
let g = null;
function X(s) {
  g = s;
}
function P() {
  if (!g) throw new Error("设计原型插件还没激活：hostContext 取不到工作区能力");
  return g;
}
function q() {
  g = null;
}
const G = ["srcdoc"], Q = ["value"], Z = `<!doctype html>
<html lang="zh-CN">
<head><meta charset="utf-8" /><title>设计原型</title></head>
<body style="margin:0;font-family:system-ui;display:grid;place-items:center;min-height:100vh;background:#fff">
  <main style="text-align:center">
    <h1 style="font-size:32px;margin:0 0 8px">设计原型</h1>
    <p style="color:#666;margin:0">改右边源码，保存到 .lingxi/design/</p>
  </main>
</body>
</html>`, J = /* @__PURE__ */ z({
  __name: "DesignPrototypeView",
  props: {
    isDark: { type: Boolean },
    sessionId: {},
    activeTabKey: {},
    tab: {},
    ensureSession: { type: Function },
    actions: {}
  },
  setup(s) {
    const a = s, l = m(V()), n = m(E()), p = m("preview"), i = m((n.value, "unbound")), f = m(""), u = m("");
    let v, h, y = "";
    const R = O(() => i.value === "saving" ? "保存中…" : i.value === "dirty" ? "有未保存改动" : i.value === "saved" ? u.value ? `已保存 · ${u.value}` : "已保存" : i.value === "error" ? f.value || "保存失败" : "未保存到工作区");
    function V() {
      return a.tab?.data?.fileName || "design-prototype";
    }
    function E() {
      return a.tab?.data?.initialContent || "";
    }
    function M(t) {
      return `.lingxi/design/${(t || "design-prototype").replace(/\.html?$/i, "").replace(/[^\w\u4e00-\u9fa5.-]+/g, "-").replace(/^[.-]+/, "") || "design-prototype"}.html`;
    }
    async function S() {
      if (y) return y;
      const t = a.sessionId;
      if (t != null && t !== "")
        return y = String(t), y;
      const o = await a.ensureSession?.(l.value);
      if (o == null || o === "") throw new Error("请先创建会话，再把设计原型交给 AI");
      return y = String(o), y;
    }
    function D() {
      const t = P().workspace;
      if (!t) throw new Error("当前宿主未提供工作区能力（仅内置插件可用）");
      return t;
    }
    async function k() {
      if (v || !u.value) return;
      const t = await S(), o = await D().watchFile({ sessionId: t, path: u.value }, (d) => {
        d !== n.value && (n.value = d, i.value = "saved", f.value = "");
      });
      await $(o.content), v = o.dispose;
    }
    async function $(t) {
      !n.value && t && (n.value = t, i.value = "saved");
    }
    async function N() {
      if (!n.value.trim()) {
        i.value = "error", f.value = "设计原型内容不能为空";
        return;
      }
      i.value = "saving", f.value = "";
      try {
        const t = await S();
        u.value || (u.value = M(l.value)), await D().writeDesignDocument({ sessionId: t, path: u.value, content: n.value }), i.value = "saved", await k();
      } catch (t) {
        i.value = "error", f.value = t instanceof Error ? t.message : "保存设计原型失败";
      }
    }
    function I() {
      n.value = Z, i.value = n.value ? "dirty" : "unbound", u.value = "", v?.(), v = void 0, p.value = "preview";
    }
    function A(t) {
      n.value = t.target.value, i.value !== "saving" && (i.value = "dirty");
    }
    function H() {
      const t = [
        `请基于这份设计原型（${l.value}）继续迭代。`,
        u.value ? `文件：${u.value}` : "（尚未保存到工作区）",
        "当前 HTML：",
        "```html",
        n.value,
        "```"
      ].join(`
`);
      a.actions?.sendToChat({ prompt: t, autoSend: !0 });
    }
    function B() {
      const t = P().designCanvas;
      t && (h = t.onRequest((o) => {
        try {
          if (o.action === "get_state") {
            const d = !!o.payload?.includeHtml;
            t.respond({
              requestId: o.requestId,
              ok: !0,
              data: {
                active: !0,
                fileName: l.value,
                boundPath: u.value,
                html: d ? n.value : void 0
              }
            });
            return;
          }
          t.respond({
            requestId: o.requestId,
            ok: !1,
            error: `插件版画布暂不支持该动作: ${o.action}`
          });
        } catch (d) {
          t.respond({
            requestId: o.requestId,
            ok: !1,
            error: d instanceof Error ? d.message : "画布处理 MCP 请求失败"
          });
        }
      }));
    }
    return K(() => {
      n.value || I(), B(), u.value && k();
    }), U(() => {
      v?.(), v = void 0, h?.(), h = void 0;
    }), (t, o) => (w(), b(
      "div",
      {
        class: r(["design-plugin", t.$style.root, { "is-dark": a.isDark }])
      },
      [
        c(
          "header",
          {
            class: r(t.$style.toolbar)
          },
          [
            W(c(
              "input",
              {
                "onUpdate:modelValue": o[0] || (o[0] = (d) => l.value = d),
                class: r(t.$style.name),
                "data-testid": "design-plugin-name",
                "aria-label": "设计原型文件名"
              },
              null,
              2
              /* CLASS */
            ), [
              [F, l.value]
            ]),
            c(
              "div",
              {
                class: r(t.$style.modes)
              },
              [
                c(
                  "button",
                  {
                    type: "button",
                    class: r([t.$style.btn, p.value === "preview" ? t.$style.btnOn : ""]),
                    onClick: o[1] || (o[1] = (d) => p.value = "preview")
                  },
                  "预览",
                  2
                  /* CLASS */
                ),
                c(
                  "button",
                  {
                    type: "button",
                    class: r([t.$style.btn, p.value === "code" ? t.$style.btnOn : ""]),
                    onClick: o[2] || (o[2] = (d) => p.value = "code")
                  },
                  "源码",
                  2
                  /* CLASS */
                )
              ],
              2
              /* CLASS */
            ),
            c(
              "span",
              {
                class: r(t.$style.spacer)
              },
              null,
              2
              /* CLASS */
            ),
            c(
              "button",
              {
                type: "button",
                class: r(t.$style.btn),
                "data-testid": "design-plugin-starter",
                onClick: I
              },
              "换成骨架",
              2
              /* CLASS */
            ),
            c(
              "button",
              {
                type: "button",
                class: r(t.$style.btn),
                "data-testid": "design-plugin-send",
                onClick: H
              },
              "发给 AI",
              2
              /* CLASS */
            ),
            c(
              "button",
              {
                type: "button",
                class: r([t.$style.btn, t.$style.btnPrimary]),
                "data-testid": "design-plugin-save",
                onClick: N
              },
              "保存",
              2
              /* CLASS */
            )
          ],
          2
          /* CLASS */
        ),
        c(
          "div",
          {
            class: r(t.$style.body)
          },
          [
            p.value === "preview" ? (w(), b("iframe", {
              key: 0,
              class: r(t.$style.frame),
              "data-testid": "design-plugin-frame",
              srcdoc: n.value,
              sandbox: "allow-same-origin",
              title: "设计原型预览"
            }, null, 10, G)) : (w(), b("textarea", {
              key: 1,
              class: r(t.$style.code),
              "data-testid": "design-plugin-code",
              value: n.value,
              spellcheck: "false",
              "aria-label": "设计原型源码",
              onInput: A
            }, null, 42, Q))
          ],
          2
          /* CLASS */
        ),
        c(
          "footer",
          {
            class: r(t.$style.status),
            "data-testid": "design-plugin-status"
          },
          j(R.value),
          3
          /* TEXT, CLASS */
        )
      ],
      2
      /* CLASS */
    ));
  }
}), Y = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-root-6VEjZ", _ = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-toolbar-LjYGz", ee = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-name-h8uNl", te = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-modes-vprNJ", ne = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-spacer-v0Jd7", oe = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-btn-pwLub", se = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-btnOn--jidx", ae = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-btnPrimary-Mz2Zb", re = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-body-xZQVc", ie = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-frame-QaWaA", le = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-code-XB83C", ue = "lx-DesignPrototypeView-vue-vue-type-style-index-0-lang-module-status-zjcxD", de = {
  root: Y,
  toolbar: _,
  name: ee,
  modes: te,
  spacer: ne,
  btn: oe,
  btnOn: se,
  btnPrimary: ae,
  body: re,
  frame: ie,
  code: le,
  status: ue
}, ce = (s, a) => {
  const l = s.__vccOpts || s;
  for (const [n, p] of a)
    l[n] = p;
  return l;
}, pe = {
  $style: de
}, ve = /* @__PURE__ */ ce(J, [["__cssModules", pe]]), C = "design-prototype", T = "canvas", he = `plugin:${C}:${T}`, ye = "M4 4h16v12H4z M8 20h8 M12 16v4", me = Object.freeze({ pluginId: C }), fe = null;
function ge(s) {
  return s.tab?.kind === "plugin" && s.tab.pluginId === C;
}
function x(s, a = {}) {
  return s.previewTabs.open({
    id: T,
    title: a.fileName ? `设计原型 · ${a.fileName}` : "设计原型",
    iconPath: ye,
    data: { fileName: a.fileName },
    replaceKey: a.replaceKey
  });
}
function be(s) {
  X(s);
  const a = [
    s.slots.contribute("preview.panel.content", {
      key: "design-prototype-canvas",
      priority: 10,
      select: (n) => ge(n) ? me : fe,
      component: L(ve)
    }),
    s.commands.register({
      key: "design-prototype.open",
      name: "设计原型（插件）",
      desc: "在右侧预览面板打开设计原型画布",
      run: () => {
        x(s);
      }
    })
  ], l = s.events?.on("preview/new-tab", (n) => n.type !== "design" ? !1 : (x(s, { replaceKey: n.tabId ? `new:${n.tabId}` : void 0 }), !0));
  return l && a.push(l), () => {
    for (; a.length > 0; ) a.pop()?.();
    s.previewTabs.close(T), q();
  };
}
export {
  C as PLUGIN_ID,
  he as TAB_KEY,
  be as activate,
  be as default,
  x as openCanvas
};
