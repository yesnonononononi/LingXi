/* #bundle-source-hash: faf3114167d4870f0205ee9ce5bfb959520ee22b */
const r = "lx-dial-module-root---HkR", u = "lx-dial-module-trigger-XL18Z", c = "lx-dial-module-triggerOpen-BzLjT", p = "lx-dial-module-triggerMaxed-cHYeO", g = "lx-dial-module-pip-DUZAz", f = "lx-dial-module-panel-InIZy", x = "lx-dial-module-head-Ea9rj", v = "lx-dial-module-title-uoYSr", m = "lx-dial-module-value-69xkY", h = "lx-dial-module-steps-cEsjY", y = "lx-dial-module-step-QQHqK", b = "lx-dial-module-stepActive-gqb40", B = "lx-dial-module-stepBar-c1hdY", C = "lx-dial-module-stepLabel-dE9xI", L = "lx-dial-module-hint-WFy7w", t = {
  root: r,
  trigger: u,
  triggerOpen: c,
  triggerMaxed: p,
  pip: g,
  panel: f,
  head: x,
  title: v,
  value: m,
  steps: h,
  step: y,
  stepActive: b,
  stepBar: B,
  stepLabel: C,
  hint: L
};
function k() {
  const n = globalThis.LingXi;
  if (!n?.vue) throw new Error("思考强度刻度盘: 宿主没有暴露 globalThis.LingXi.vue");
  return n.vue;
}
function O(n) {
  const { defineComponent: s, h: l } = k(), i = s({
    name: "ReasoningEffortDial",
    props: {
      isDark: { type: Boolean, default: !0 },
      effort: { type: String, default: "low" },
      options: { type: Array, default: () => [] },
      pending: { type: Boolean, default: !1 },
      open: { type: Boolean, default: !1 },
      maxed: { type: Boolean, default: !1 },
      onChange: { type: Function, required: !0 },
      onOpenChange: { type: Function, required: !0 },
      onCloseFocus: { type: Function, required: !0 }
    },
    setup(e) {
      const o = () => e.options.find((a) => a.value === e.effort)?.label ?? "";
      return () => l("span", { class: t.root }, [
        l(
          "button",
          {
            type: "button",
            class: [t.trigger, e.open ? t.triggerOpen : "", e.maxed ? t.triggerMaxed : ""],
            "aria-label": "思考强度",
            "aria-expanded": e.open,
            "data-max": e.maxed ? "" : void 0,
            onClick: () => e.onOpenChange(!e.open)
          },
          [l("i", { class: t.pip, "aria-hidden": "true" }), l("span", null, o())]
        ),
        e.open ? l(
          "div",
          {
            class: t.panel,
            role: "dialog",
            "aria-label": "思考强度",
            tabindex: "-1",
            onKeydown: (a) => {
              a.key === "Escape" && e.onCloseFocus();
            }
          },
          [
            l("div", { class: t.head }, [
              l("span", { class: t.title }, "思考强度"),
              l("span", { class: t.value }, e.pending ? "同步中…" : o())
            ]),
            l(
              "div",
              { class: t.steps },
              e.options.map(
                (a, d) => l(
                  "button",
                  {
                    key: a.value,
                    type: "button",
                    class: [t.step, a.value === e.effort ? t.stepActive : ""],
                    "aria-pressed": a.value === e.effort,
                    title: a.label,
                    onClick: () => e.onChange(a.value)
                  },
                  [
                    l("i", { class: t.stepBar, style: { height: `${8 + d * 4}px` } }),
                    l("span", { class: t.stepLabel }, a.label)
                  ]
                )
              )
            ),
            l("div", { class: t.hint }, "点一档即生效 · 落库由宿主负责")
          ]
        ) : null
      ]);
    }
  });
  return n.slots.contribute("conversation.input.effort", {
    key: "effort-dial",
    component: i
  });
}
export {
  O as activate,
  O as default
};
