/** CSS Modules 的类型声明：构建期类名被哈希，运行时按 key 取到真实类名。 */
declare module '*.module.css' {
  const classes: Readonly<Record<string, string>>;
  export default classes;
}

/** 资源内联：构建期把图片/SVG 转成 data URL（产物里不得出现相对 url()）。 */
declare module '*?inline' {
  const dataUrl: string;
  export default dataUrl;
}
