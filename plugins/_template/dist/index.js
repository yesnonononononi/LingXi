/* #bundle-source-hash: f8872205a02d1baa89263a1d5633da81459fff84 */
const a = "lx-template-module-card-jrCD0", i = "lx-template-module-title-8j0Mb", r = "lx-template-module-hint-0MTyS", n = {
  card: a,
  title: i,
  hint: r
};
function c() {
  const t = globalThis.LingXi;
  if (!t?.vue) throw new Error("插件模板: 宿主没有暴露 globalThis.LingXi.vue");
  return t.vue;
}
function d(t) {
  const { defineComponent: s, h: e } = c(), l = s({
    name: "TemplateCard",
    setup() {
      return () => e("div", { class: n.card }, [
        e("span", { class: n.title }, "插件模板"),
        e("span", { class: n.hint }, "样式由 manifest.frontend.styles 声明，宿主注入 dist/index.css")
      ]);
    }
  }), o = t.registerSettingsTab?.({
    key: "lx-plugin-template",
    label: "插件模板",
    component: l
  });
  return () => o?.();
}
export {
  d as apply,
  d as default
};
