/**
 * 预览标签地址的绝对化与反向还原。
 *
 * <p><b>为什么需要</b>：预览标签一旦建好，就不能再依赖「当前会话的工作目录」去解析相对地址 ——
 * 用户切到别的工作区后，同一个标签的相对地址会落到另一个目录（读错文件、行评论送到错的目录）。
 * 所以打开标签时就按当时的会话工作目录把它拼成绝对地址，之后读盘、监听、送审都只认这一个地址。</p>
 *
 * <p>判据与预览器、行评论读盘同一口径（`file_preview.rs` 的 `Path::is_absolute`、
 * `SourceLineReader#resolve`）：盘符根、UNC 与 POSIX 根算绝对地址。</p>
 *
 * <p>已经是绝对地址的入参<b>一字不改</b>：它往往与服务端落库的文件地址同形（Windows 上是反斜杠），
 * 而差异档位按字符串精确匹配，归一化会把同一个文件判成两个。</p>
 */

/** 绝对地址判据：盘符根、UNC 与 POSIX 根。 */
export const isAbsolutePreviewPath = (path: string): boolean => /^(?:[a-zA-Z]:[\\/]|\\\\|\/)/.test(path);

/** 去掉尾部分隔符的目录写法（正斜杠）。 */
const trimDir = (dir: string): string => dir.replace(/\\/g, '/').replace(/\/+$/, '');

/**
 * 把相对地址锚定到工作目录。
 *
 * @param path 标签地址；已是绝对地址时原样返回
 * @param rootDir 会话工作目录；为空时无从锚定，原样返回
 * @returns 拼好的正斜杠绝对地址，或原样地址
 */
export const resolvePreviewPath = (path: string, rootDir?: string | null): string => {
  if (isAbsolutePreviewPath(path)) return path;
  const root = trimDir(rootDir ?? '');
  if (!root) return path;
  return `${root}/${path.replace(/\\/g, '/').replace(/^\.\//, '')}`;
};

/**
 * 同一个文件的判定口径：摊成正斜杠并忽略大小写（Windows 上盘符与目录名不区分大小写）。
 *
 * <p>“源码跳转发现定义就在当前文件”与“历史回退发现上一跳就在当前文件”必须同一个判据，
 * 否则一处当同文件、另一处当跳文件，回退就会白白多读一遍盘。</p>
 */
export const isSamePreviewFile = (a: string, b: string): boolean =>
  a.replace(/\\/g, '/').toLowerCase() === b.replace(/\\/g, '/').toLowerCase();

/**
 * 绝对地址在给定工作目录内的相对路径（工作区目录树高亮用）。
 *
 * <p>同源判断忽略大小写：Windows 上盘符与目录名不区分大小写，严格比较会把同一个文件判成两个。
 * 不在目录内返回空串 —— 宁可不高亮，也不能点亮另一个目录里的同名相对路径。</p>
 *
 * @param path 标签地址；本身是相对地址时原样返回
 * @param rootDir 会话工作目录
 * @returns 工作区内的相对路径（正斜杠），不在目录内为空串
 */
export const relativePreviewPath = (path: string, rootDir?: string | null): string => {
  const normalized = path.replace(/\\/g, '/');
  if (!isAbsolutePreviewPath(path)) return normalized;
  const root = trimDir(rootDir ?? '');
  if (!root) return '';
  const prefix = `${root.toLowerCase()}/`;
  return normalized.toLowerCase().startsWith(prefix) ? normalized.slice(prefix.length) : '';
};
