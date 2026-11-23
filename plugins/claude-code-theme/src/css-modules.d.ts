/** CSS Modules 的类型声明：构建期类名被哈希，运行时按 key 取到真实类名。 */
declare module '*.module.css' {
  const classes: Readonly<Record<string, string>>;
  export default classes;
}
