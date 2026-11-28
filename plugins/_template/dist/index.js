/* #bundle-source-hash: 4ea85191cc27ddf25a4d68eb227b6b2112d447f4 */
const o = "lx-template-module-card-jrCD0", i = "lx-template-module-title-8j0Mb", a = "lx-template-module-hint-0MTyS", n = {
  card: o,
  title: i,
  hint: a
}, r = "M4 6h16M4 12h16M4 18h10";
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
  });
  return t.registerSettingsTab({
    id: "template",
    title: "插件模板",
    iconPath: r,
    order: 100,
    component: l
  });
}
export {
  d as apply,
  d as default
};
