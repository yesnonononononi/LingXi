/**
 * 预览面板的文档类型判定（按文件名或路径后缀，大小写不敏感）。
 *
 * <p>命中的文件在面板里具备「渲染 / 源码」两态：Markdown 渲染为富文本，HTML 渲染为页面；
 * 其余文本文件只有源码。</p>
 */
export function isMarkdownFile(nameOrPath: string | null | undefined): boolean {
  if (!nameOrPath) return false;
  return /\.(?:md|markdown)$/i.test(nameOrPath.trim());
}

/** HTML 文档：默认在沙箱 iframe 里渲染页面。 */
export function isHtmlFile(nameOrPath: string | null | undefined): boolean {
  if (!nameOrPath) return false;
  return /\.(?:html|htm)$/i.test(nameOrPath.trim());
}
