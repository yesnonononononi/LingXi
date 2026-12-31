import type {Token} from 'markdown-it';
import MarkdownIt from 'markdown-it';
import DOMPurify from 'dompurify';
import {t} from '../i18n';
import {capturePendingCodeLangs, highlightCodeSync, resolveFenceLang} from './codeHighlight';
import {renderLatexToMathml} from './latexMath';
import {
    formatLocalFileLocation,
    LOCAL_FILE_DIR_ATTR,
    LOCAL_FILE_LINE_ATTR,
    LOCAL_FILE_LINE_BADGE_ATTR,
    LOCAL_FILE_LINE_END_ATTR,
    LOCAL_FILE_LINK_CLASS,
    LOCAL_FILE_PATH_ATTR,
    LOCAL_IMAGE_FRAME_CLASS,
    type LocalFileLinkTarget,
    mentionsLine,
    parseLocalFileLink,
    resolveRelativePath
} from './localFileLink';
import {IMAGE_MENU_NAME_ATTR, IMAGE_MENU_TARGET_ATTR} from './contextMenu';

export interface MermaidDiagram {
  source: string;
  complete: boolean;
}

export interface MarkdownDocument {
  html: string;
  diagrams: MermaidDiagram[];
  /** 本次渲染里因为语法包还没就绪而退化成纯文本的语言；调用方加载完把这些语言补上色即可。 */
  pendingLangs: string[];
}

interface DiagramEnvironment {
  [key: PropertyKey]: unknown;
  diagrams: MermaidDiagram[];
  lines: string[];
  streaming: boolean;
  /** 当前文档的本机绝对路径；没有它就不解析相对地址（聊天正文等）。 */
  basePath?: string;
}

/** 渲染上下文：只有落在盘上的文档（文件预览）才有，相对地址按它所在目录解析。 */
export interface MarkdownRenderContext {
  basePath?: string;
}

/**
 * Markdown 语法产出的图片标记。
 *
 * <p>`MarkdownContent` 靠它区分「Markdown 图片」（走带外框、可点开的 `MessageImage`）与
 * 原始 HTML 里的 `<img>`（保持标签原样，尺寸与对齐由属性决定）。</p>
 */
export const MARKDOWN_IMAGE_ATTR = 'data-lx-md-image';

/**
 * 围栏代码块的 HTML。
 *
 * <p>着色是同步的（见 `utils/codeHighlight.ts`）：Markdown 的 highlight 回调不能返回 Promise，
 * 变成异步就只能把代码块摘出流式逐字显现。语法包还没就绪时这里先出纯文本，
 * 由 `MarkdownRenderer` 加载完再重渲染一次补色。</p>
 *
 * <p>着色主题跟着 `isDark` 走，与外框底色 `--lx-code-block-bg` 同一套明暗 —— 亮色主题下是
 * 浅底 + github-light，暗色主题下是深底 + github-dark。纯文本回退的前景色由 markdown.css
 * 的 `pre code` 取 `--lx-code-text` 兜住，那条注释也随主题分叉。</p>
 */
interface FenceMeta {
  title?: string;
  highlightLines: Set<number>;
}

/**
 * 解析围栏代码块 info 行中的 `title="..."` 与 `{1,3-5}` 高亮行元数据。
 */
function parseFenceMeta(info: string): FenceMeta {
  const titleMatch = /\btitle=(?:"([^"]+)"|'([^']+)')/.exec(info);
  const title = titleMatch ? (titleMatch[1] ?? titleMatch[2] ?? '').trim() : undefined;
  const highlightLines = new Set<number>();
  const rangeBlock = /\{([0-9,\s-]+)\}/.exec(info);
  if (rangeBlock?.[1]) {
    for (const part of rangeBlock[1].split(',')) {
      const token = part.trim();
      if (!token) continue;
      const span = /^(\d+)(?:-(\d+))?$/.exec(token);
      if (!span) continue;
      const start = Number(span[1]);
      const end = span[2] ? Number(span[2]) : start;
      if (start < 1 || end < start || end - start > 200) continue;
      for (let line = start; line <= end; line++) highlightLines.add(line);
    }
  }
  return {title: title || undefined, highlightLines};
}

/**
 * 按行包裹高亮与 diff 状态：仅在存在高亮行元数据或原始语言标识为 diff 时启用，
 * 普通代码块保持原有着色结构不变。
 */
function decorateCodeLines(md: Md, code: string, rawLang: string, highlighted: string, meta: FenceMeta): string {
  const isDiff = rawLang === 'diff';
  if (!isDiff && meta.highlightLines.size === 0) return highlighted;
  if (isDiff) {
    const rawLines = code.replace(/\n$/, '').split('\n');
    return rawLines.map((line) => {
      let cls = 'lx-code-line';
      if (line.startsWith('+') && !line.startsWith('+++')) cls += ' lx-diff-add';
      else if (line.startsWith('-') && !line.startsWith('---')) cls += ' lx-diff-del';
      return `<span class="${cls}">${md.utils.escapeHtml(line) || ' '}</span>`;
    }).join('');
  }
  const highlightedLines = highlighted.replace(/\n$/, '').split('\n');
  return highlightedLines.map((lineHtml, idx) => {
    const cls = meta.highlightLines.has(idx + 1) ? 'lx-code-line lx-code-line--highlight' : 'lx-code-line';
    return `<span class="${cls}">${lineHtml || ' '}</span>`;
  }).join('');
}

const TERMINAL_LANGS = new Set(['bash', 'sh', 'shell', 'zsh', 'powershell', 'pwsh', 'ps1', 'cmd', 'bat']);

function renderFence(md: Md, code: string, info: string, isDark: boolean): string {
  const rawLang = info.trim().split(/\s+/)[0]?.toLowerCase() || '';
  const language = resolveFenceLang(info);
  const meta = parseFenceMeta(info);
  const highlighted = highlightCodeSync(code, language, isDark);
  const bodyHtml = decorateCodeLines(md, code, rawLang, highlighted, meta);
  const displayLang = language || info.trim().split(/\s+/)[0] || 'code';
  const encodedCode = encodeURIComponent(code);
  const isTerminal = TERMINAL_LANGS.has((language || rawLang).toLowerCase());
  const copyTitle = t('markdown.copyCode');
  const copyLabel = t('markdown.copy');
  const termConfirm = isTerminal
    ? `<div class="lx-term-confirm" hidden>`
      + `<span class="lx-term-confirm-text">将在终端执行 ${md.utils.escapeHtml(displayLang)} 命令，确认继续？</span>`
      + `<span class="lx-term-confirm-actions">`
        + `<button type="button" class="term-action-btn lx-term-cancel-btn">取消</button>`
        + `<button type="button" class="lx-term-confirm-go" data-code="${encodedCode}" data-shell="${md.utils.escapeHtml(displayLang)}">确认执行</button>`
      + `</span>`
      + `</div>`
    : '';
  const actionsHtml = isTerminal
    ? `<div class="lx-term-menu-wrap">`
      + `<button type="button" class="term-menu-btn" aria-label="命令操作" aria-haspopup="menu" aria-expanded="false" title="更多操作">`
        + `<svg class="term-menu-icon" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true">`
          + `<circle cx="8" cy="3.2" r="1.35"></circle>`
          + `<circle cx="8" cy="8" r="1.35"></circle>`
          + `<circle cx="8" cy="12.8" r="1.35"></circle>`
        + `</svg>`
      + `</button>`
      + `<div class="lx-term-menu" role="menu" hidden>`
        + `<button type="button" class="lx-term-menu-item term-insert-btn" role="menuitem" data-code="${encodedCode}" data-shell="${md.utils.escapeHtml(displayLang)}">填入终端</button>`
        + `<button type="button" class="lx-term-menu-item term-run-btn" role="menuitem" data-shell="${md.utils.escapeHtml(displayLang)}">执行</button>`
        + `<button type="button" class="lx-term-menu-item copy-code-btn" role="menuitem" data-code="${encodedCode}" title="${md.utils.escapeHtml(copyTitle)}"><span class="copy-text">${md.utils.escapeHtml(copyLabel)}</span></button>`
      + `</div>`
      + `</div>`
    : `<button type="button" class="copy-code-btn" data-code="${encodedCode}" title="${md.utils.escapeHtml(copyTitle)}">`
      + `<svg class="copy-icon w-3.5 h-3.5" fill="none" stroke="currentColor" viewBox="0 0 24 24">`
        + `<path stroke-linecap="round" stroke-linejoin="round" stroke-width="1.8" d="M8 16H6a2 2 0 01-2-2V6a2 2 0 012-2h8a2 2 0 012 2v2m-6 12h8a2 2 0 002-2v-8a2 2 0 00-2-2h-8a2 2 0 00-2 2v8a2 2 0 002 2z" />`
      + `</svg>`
      + `<span class="copy-text">${md.utils.escapeHtml(copyLabel)}</span>`
      + `</button>`;
  const toolbar = `<div class="block-toolbar block-toolbar--code">` +
      `<span class="lang-badge">${md.utils.escapeHtml(displayLang)}</span>` +
      actionsHtml +
    `</div>`;
  let headerHtml = '';
  if (meta.title) {
    const fileTarget = parseLocalFileLink(meta.title);
    const titleContent = fileTarget
      ? `<a class="${LOCAL_FILE_LINK_CLASS} lx-code-title" role="link" tabindex="0"`
        + ` ${LOCAL_FILE_PATH_ATTR}="${md.utils.escapeHtml(fileTarget.path)}"`
        + (fileTarget.line ? ` ${LOCAL_FILE_LINE_ATTR}="${fileTarget.line}"` : '')
        + (fileTarget.endLine ? ` ${LOCAL_FILE_LINE_END_ATTR}="${fileTarget.endLine}"` : '')
        + ` title="${md.utils.escapeHtml(formatLocalFileLocation(fileTarget))}">`
        + `${LOCAL_FILE_ICON}${md.utils.escapeHtml(meta.title)}</a>`
      : `<span class="lx-code-title">${md.utils.escapeHtml(meta.title)}</span>`;
    headerHtml = `<div class="code-block-header">${titleContent}</div>`;
  }
  const hasMetaClass = meta.title ? ' code-block--titled' : '';
  return `<div class="content-block code-block${hasMetaClass}">` +
    headerHtml +
    toolbar +
    `<pre><code class="lx-code ${md.utils.escapeHtml(language || 'plaintext')}">${bodyHtml}</code></pre>` +
    termConfirm +
  `</div>`;
}

/**
 * 本地文件图标：与预览面板标签页同一造型，让「这里能点开」和「面板里那个标签」看起来是同一类东西。
 *
 * <p>行内 SVG 而不是 emoji：颜色跟随 currentColor，深浅两个主题都不用另配资源。</p>
 */
const LOCAL_FILE_ICON = '<svg class="lx-local-file-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor"'
  + ' stroke-width="1.8" aria-hidden="true" focusable="false">'
  + '<path stroke-linecap="round" stroke-linejoin="round" d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8zM14 2v6h6" />'
  + '</svg>';

const LOCAL_DIR_ICON = '<svg class="lx-local-file-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor"'
  + ' stroke-width="1.8" aria-hidden="true" focusable="false">'
  + '<path stroke-linecap="round" stroke-linejoin="round" d="M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z" />'
  + '</svg>';

/**
 * 本地文件或目录链接开标签：不写 href 与 target。
 *
 * <p>没有 href 就不会被浏览器当成需要跳转的链接 —— 中键、Ctrl+点击、键盘激活都不会另开一个
 * 桌面窗口，行为只剩 MarkdownRenderer 的点击委托。少了 href 也意味着必须自己补
 * `role`/`tabindex`，否则键盘用户永远点不到它。</p>
 *
 * <p>行号徽标走 CSS `::after` + 属性，而不是塞进标签内容：`link_close` 才是链接文本的收尾，
 * 在这里加节点会跑到文字前面。徽标文案由渲染期决定（见 {@link resolveLineBadge}）。</p>
 */
function renderLocalFileLinkOpen(md: Md, target: LocalFileLinkTarget, linkText: string): string {
  const line = target.line ? ` ${LOCAL_FILE_LINE_ATTR}="${target.line}"` : '';
  const lineEnd = target.endLine ? ` ${LOCAL_FILE_LINE_END_ATTR}="${target.endLine}"` : '';
  const dirAttr = target.isDir ? ` ${LOCAL_FILE_DIR_ATTR}="true"` : '';
  const badge = resolveLineBadge(target, linkText);
  const badgeAttr = badge ? ` ${LOCAL_FILE_LINE_BADGE_ATTR}="${md.utils.escapeHtml(badge)}"` : '';
  const icon = target.isDir ? LOCAL_DIR_ICON : LOCAL_FILE_ICON;
  return `<a class="${LOCAL_FILE_LINK_CLASS}" role="link" tabindex="0"`
    + ` ${LOCAL_FILE_PATH_ATTR}="${md.utils.escapeHtml(target.path)}"${line}${lineEnd}${dirAttr}${badgeAttr}`
    + ` title="${md.utils.escapeHtml(formatLocalFileLocation(target))}">${icon}`;
}

/**
 * 行号徽标文案；不该显示时返回空串。
 *
 * <p>模型写链接时经常自己带上「(line 34)」，此时再补徽标就是同一件事说两遍。</p>
 */
function resolveLineBadge(target: LocalFileLinkTarget, linkText: string): string {
  if (target.isDir || !target.line) return '';
  if (target.endLine) {
    if (mentionsLine(linkText, target.line) && mentionsLine(linkText, target.endLine)) return '';
    return `L${target.line}–${target.endLine}`;
  }
  if (mentionsLine(linkText, target.line)) return '';
  return t('markdown.localFileLine', {line: target.line});
}

/**
 * 链接可见文本：从 `link_open` 之后扫到配对的 `link_close`。
 *
 * <p>规则拿不到渲染结果，只能这样回看 token；嵌套链接在 Markdown 里不成立，因此遇到第一个
 * `link_close` 就是本链接的结尾。</p>
 */
function resolveLinkText(tokens: Token[], index: number): string {
  let text = '';
  for (let cursor = index + 1; cursor < tokens.length; cursor++) {
    const token = tokens[cursor]!;
    if (token.type === 'link_close') break;
    if (token.type === 'text' || token.type === 'code_inline') text += token.content;
  }
  return text;
}

/**
 * 本地图片框：`![说明](/D:/x/shot.png)` 渲染成一个可点击的图框。
 *
 * <p>`src` 故意留空：字节只有主进程读得到，渲染期同步塞 `file://` 在 http 源下必失败。
 * 由 `MarkdownRenderer` 在流式结束后按 {@link LOCAL_FILE_PATH_ATTR} 拉一次缩略地址回填，
 * 拉不到时框体自己显示文件名占位。</p>
 *
 * <p>框上同时带图片菜单与本地文件路径两组属性：右键走全站唯一的菜单，复制/另存为来自图片那组，
 * 「在文件管理器中打开」来自路径那组，不为本地图片另造一套菜单。</p>
 */
function renderLocalImageFrame(md: Md, target: LocalFileLinkTarget, alt: string, title: string | null): string {
  const name = target.path.split('/').pop() || target.path;
  const tooltip = title || formatLocalFileLocation(target);
  return `<span class="${LOCAL_IMAGE_FRAME_CLASS}" role="link" tabindex="0"`
    + ` ${LOCAL_FILE_PATH_ATTR}="${md.utils.escapeHtml(target.path)}"`
    + ` ${IMAGE_MENU_TARGET_ATTR} ${IMAGE_MENU_NAME_ATTR}="${md.utils.escapeHtml(name)}"`
    + ` title="${md.utils.escapeHtml(tooltip)}">`
    + `<img class="lx-local-image" alt="${md.utils.escapeHtml(alt)}">`
    + `<span class="lx-local-image-caption">${md.utils.escapeHtml(name)}</span>`
    + `</span>`;
}

/**
 * 在 `](` 之后扫出宽容的绝对路径目的地；认不出来返回 undefined。
 *
 * <p>CommonMark 的链接目的地不允许裸空格，裸 `)` 还会把目的地提前收尾，而模型写的绝对路径
 * 两样都常带（`/D:/ide/Antigravity IDE/x.js:9`、`…/Program Files (x86)/…`）。默认 link / image
 * 规则遇到这种写法一个 token 都不产出，整条链接掉成纯文本。这里按括号配对找真正的收尾 `)`，
 * 再把目的地交回 {@link parseLocalFileLink} 判定——判据仍然只有那一份：认不出来就返回 undefined，
 * 让默认规则照常处理，`%20` 与尖括号 `<…>` 这些合法写法的行为完全不变。</p>
 *
 * <p>目的地不跨行：链接语法只认单行（见 docs/line-comment-review.md），跨行的形态不在这里接。</p>
 *
 * @param state markdown-it 的 inline 状态：原文与上界都在里面。
 * @param labelEnd 标签收尾 `]` 的下标。
 * @returns 命中的目的地，`href` 原样带行号（与 parseLocalFileLink 的入参口径一致）。
 */
function matchAbsoluteDestination(state: any, labelEnd: number): {closeParen: number; href: string; title: string} | undefined {
  const src: string = state.src;
  const max: number = state.posMax;
  let cursor = labelEnd + 1;
  if (src.charCodeAt(cursor) !== 0x28 /* ( */) return undefined;
  cursor += 1;
  while (src.charCodeAt(cursor) === 0x20 /* 空格 */) cursor += 1;
  const destinationStart = cursor;
  let depth = 0;
  for (; cursor < max; cursor += 1) {
    const code = src.charCodeAt(cursor);
    if (code === 0x0a /* 换行 */) return undefined;
    if (code === 0x28 /* ( */) {
      depth += 1;
    } else if (code === 0x29 /* ) */ && depth > 0) {
      depth -= 1;
    } else if (code === 0x29 /* ) */) {
      break;
    }
  }
  if (cursor >= max) return undefined;
  const supplied = src.slice(destinationStart, cursor).trim();
  // `[文本](/D:/a.ts "标题")`：引号包起来的尾巴是标题，不是路径的一部分。
  const titleMatch = /\s+(?:"([^"]*)"|'([^']*)')$/.exec(supplied);
  const href = titleMatch ? supplied.slice(0, titleMatch.index) : supplied;
  if (!parseLocalFileLink(href)) return undefined;
  return {closeParen: cursor, href, title: titleMatch?.[1] ?? titleMatch?.[2] ?? ''};
}

/**
 * 注册本地文件链接与图片的宽容规则：只接管默认规则认不出的写法。
 *
 * <p>两条规则都注册在 markdown-it 自带规则之前，命中即返回 true，未命中返回 false 交回默认规则，
 * 所以竞争面只有「绝对路径目的地带裸空格或裸括号」这一类写法</p>
 */
function registerLocalFileLinkRules(md: Md): void {
  // 链接：token 形态与自带 link 规则同构（标签在同一层 tokenize 到 open 与 close 之间），
  // 这样 link_open 规则的 resolveLinkText 才扫得到链接文字。
  md.inline.ruler.before('link', 'local_file_link', (state: any, silent: boolean) => {
    if (state.src.charCodeAt(state.pos) !== 0x5b /* [ */) return false;
    const labelEnd = md.helpers.parseLinkLabel(state, state.pos, true);
    if (labelEnd < 0) return false;
    const found = matchAbsoluteDestination(state, labelEnd);
    if (!found) return false;
    if (silent) return true;
    const max = state.posMax;
    state.pos += 1;
    state.posMax = labelEnd;
    const token = state.push('link_open', 'a', 1);
    token.attrs = found.title
      ? [['href', found.href], ['title', found.title]]
      : [['href', found.href]];
    state.linkLevel += 1;
    md.inline.tokenize(state);
    state.linkLevel -= 1;
    state.push('link_close', 'a', -1);
    state.pos = found.closeParen + 1;
    state.posMax = max;
    return true;
  });

  // 图片：标签文字塞进 token.children —— image 规则就是靠它取 alt 文字。
  md.inline.ruler.before('image', 'local_file_image', (state: any, silent: boolean) => {
    if (state.src.charCodeAt(state.pos) !== 0x21 /* ! */
      || state.src.charCodeAt(state.pos + 1) !== 0x5b /* [ */) return false;
    const labelEnd = md.helpers.parseLinkLabel(state, state.pos + 1, false);
    if (labelEnd < 0) return false;
    const found = matchAbsoluteDestination(state, labelEnd);
    if (!found) return false;
    if (silent) return true;
    const label = state.src.slice(state.pos + 2, labelEnd);
    const children: any[] = [];
    md.inline.parse(label, md, state.env, children);
    const token = state.push('image', 'img', 0);
    token.attrs = found.title
      ? [['src', found.href], ['alt', ''], ['title', found.title]]
      : [['src', found.href], ['alt', '']];
    token.children = children;
    token.content = label;
    state.pos = found.closeParen + 1;
    return true;
  });
}

/**
 * 渲染器实例：一个主题一个。
 *
 * <p>主题必须进到实例里，因为着色结果内联了颜色，而不是交给 CSS。围栏高亮是热路径（流式每帧重渲染），
 * 每次现建 MarkdownIt 不划算，所以按主题缓存，最多两个。</p>
 *
 * <p>类型只能这样取：markdown-it 的默认导出是构造函数，没有独立的实例类型。</p>
 */
type Md = InstanceType<typeof MarkdownIt>;
const renderers = new Map<boolean, Md>();

const CALLOUT_HEADER = /^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\](?:\s*|\n)/i;
const TASK_PREFIX = /^\[([ xX])\]\s+/;

/**
 * 注册受控告警块（`> [!NOTE]` 等）与任务列表（`- [ ]` / `- [x]`）规则。
 *
 * <p>两者都在 core 阶段改写 token；原始 HTML 的 XSS 边界统一在 `renderMarkdownDocument`
 * 的 DOMPurify 白名单处收口。</p>
 */
function registerCalloutAndTaskListRules(md: Md): void {
  md.core.ruler.after('inline', 'github_callouts', (state: any) => {
    const tokens = state.tokens;
    for (let i = 0; i < tokens.length - 2; i++) {
      if (tokens[i].type !== 'blockquote_open') continue;
      const paraOpen = tokens[i + 1];
      const inlineToken = tokens[i + 2];
      if (!paraOpen || paraOpen.type !== 'paragraph_open' || !inlineToken || inlineToken.type !== 'inline') continue;
      const match = CALLOUT_HEADER.exec(inlineToken.content);
      if (!match?.[1]) continue;

      const kind = match[1].toLowerCase();
      const existingClass = tokens[i].attrGet('class') || '';
      tokens[i].attrSet('class', `${existingClass} lx-callout lx-callout--${kind}`.trim());

      const firstChild = inlineToken.children?.[0];
      if (firstChild?.type === 'text') {
        firstChild.content = firstChild.content.replace(/^\[!(?:NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*/i, '');
        if (!firstChild.content && inlineToken.children[1]?.type === 'softbreak') {
          inlineToken.children.splice(0, 2);
        }
      }
      inlineToken.content = inlineToken.content.replace(/^\[!(?:NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*/i, '');

      const titleOpen = new state.Token('paragraph_open', 'p', 1);
      titleOpen.attrSet('class', 'lx-callout-title');
      const titleText = new state.Token('text', '', 0);
      titleText.content = kind.toUpperCase();
      const titleClose = new state.Token('paragraph_close', 'p', -1);
      tokens.splice(i + 1, 0, titleOpen, titleText, titleClose);
      i += 3;
    }
  });

  md.core.ruler.after('github_callouts', 'task_lists', (state: any) => {
    const tokens = state.tokens;
    const listStack: number[] = [];
    for (let i = 0; i < tokens.length; i++) {
      const token = tokens[i];
      if (token.type === 'bullet_list_open') {
        listStack.push(i);
      } else if (token.type === 'bullet_list_close') {
        listStack.pop();
      } else if (token.type === 'list_item_open') {
        const inlineToken = tokens[i + 2];
        if (!inlineToken || inlineToken.type !== 'inline') continue;
        const firstChild = inlineToken.children?.[0];
        if (!firstChild || firstChild.type !== 'text') continue;
        const match = TASK_PREFIX.exec(firstChild.content);
        if (!match) continue;

        const checked = match[1]?.toLowerCase() === 'x';
        firstChild.content = firstChild.content.slice(match[0].length);
        const checkbox = new state.Token('html_inline', '', 0);
        checkbox.content = `<input type="checkbox" class="lx-task-checkbox"${checked ? ' checked' : ''} disabled aria-label="Task item">`;
        inlineToken.children.unshift(checkbox);

        token.attrSet('class', `lx-task-item${checked ? ' is-checked' : ''}`);
        const parentListIdx = listStack[listStack.length - 1];
        if (parentListIdx !== undefined) {
          tokens[parentListIdx].attrSet('class', 'lx-task-list');
        }
      }
    }
  });
}

/**
 * 注册块级（`$$...$$`）与行内（`$...$`）LaTeX 数学公式规则。
 *
 * <p>行内规则对金额场景（如 `$10` 和 `$20`）做防误伤校验：
 * 开头 `$` 后或结尾 `$` 前不得为空白，且纯数字金额区间不接管。</p>
 */
function registerMathRules(md: Md): void {
  md.block.ruler.before('fence', 'math_block', (state: any, startLine: number, endLine: number, silent: boolean) => {
    const startPos = state.bMarks[startLine] + state.tShift[startLine];
    const maxPos = state.eMarks[startLine];
    const firstLine = state.src.slice(startPos, maxPos).trim();
    if (!firstLine.startsWith('$$')) return false;

    let content = '';
    let nextLine = startLine;
    if (firstLine.length > 2 && firstLine.endsWith('$$')) {
      content = firstLine.slice(2, -2).trim();
      nextLine = startLine + 1;
    } else {
      let found = false;
      for (let line = startLine + 1; line < endLine; line++) {
        const lineStart = state.bMarks[line] + state.tShift[line];
        const lineEnd = state.eMarks[line];
        const lineText = state.src.slice(lineStart, lineEnd);
        if (lineText.trim().endsWith('$$')) {
          const inner = state.src.slice(state.bMarks[startLine + 1], lineStart) + lineText.replace(/\$\$\s*$/, '');
          content = inner.trim();
          nextLine = line + 1;
          found = true;
          break;
        }
      }
      if (!found) return false;
    }
    if (!content) return false;
    if (silent) return true;

    const token = state.push('math_block', 'div', 0);
    token.block = true;
    token.content = content;
    token.map = [startLine, nextLine];
    state.line = nextLine;
    return true;
  });

  md.inline.ruler.after('escape', 'math_inline', (state: any, silent: boolean) => {
    if (state.src.charCodeAt(state.pos) !== 0x24 /* $ */) return false;
    if (state.src.charCodeAt(state.pos + 1) === 0x24 /* $$ */) return false;
    const prev = state.pos > 0 ? state.src.charCodeAt(state.pos - 1) : 0;
    if (prev === 0x5c /* \ */) return false;

    const start = state.pos + 1;
    const nextChar = state.src[start];
    if (!nextChar || /\s/.test(nextChar)) return false;

    let close = state.src.indexOf('$', start);
    while (close > start && state.src.charCodeAt(close - 1) === 0x5c) {
      close = state.src.indexOf('$', close + 1);
    }
    if (close < 0) return false;

    const expr = state.src.slice(start, close);
    if (!expr || /\s/.test(expr[expr.length - 1]!) || expr.includes('\n')) return false;
    // 跳过常见金额写法（如 "$10 至 $20"）
    if (/^\d+(?:[.,]\d+)?$/.test(expr) && /[a-zA-Z\u4e00-\u9fa5]/.test(state.src.slice(close + 1, close + 4))) {
      return false;
    }
    if (/^\d+(?:[.,]\d+)?\s+[\u4e00-\u9fa5a-zA-Z]+/.test(expr)) return false;

    if (silent) return true;
    const token = state.push('math_inline', 'span', 0);
    token.content = expr;
    state.pos = close + 1;
    return true;
  });

  md.renderer.rules.math_block = (tokens: any[], idx: number) =>
    `<div class="lx-math-block">${renderLatexToMathml(tokens[idx].content, true)}</div>\n`;
  md.renderer.rules.math_inline = (tokens: any[], idx: number) =>
    `<span class="lx-math-inline">${renderLatexToMathml(tokens[idx].content, false)}</span>`;
}

/**
 * 标题锚点：给每个 `#` 标题写 GitHub 口径的 `id`，文档里的 `#片段` 链接才跳得到。
 *
 * <p>口径与 GitHub 一致：小写、去掉标点、空白转 `-`，重名依次补 `-1`、`-2`。</p>
 */
function registerHeadingAnchorRule(md: Md): void {
  md.core.ruler.after('inline', 'heading_anchor', (state: any) => {
    const used = new Map<string, number>();
    const tokens = state.tokens;
    for (let i = 0; i < tokens.length - 1; i++) {
      if (tokens[i].type !== 'heading_open') continue;
      const inline = tokens[i + 1];
      if (inline?.type !== 'inline') continue;
      const slug = headingSlug(plainInlineText(inline));
      if (!slug) continue;
      const seen = used.get(slug) ?? 0;
      used.set(slug, seen + 1);
      tokens[i].attrSet('id', seen ? `${slug}-${seen}` : slug);
    }
  });
}

/** 标题文本（只取文字，丢弃强调、链接等标记）。 */
function plainInlineText(token: Token): string {
  let text = '';
  for (const child of token.children ?? []) {
    if (child.type === 'text' || child.type === 'code_inline') text += child.content;
    else if (child.type === 'softbreak' || child.type === 'hardbreak') text += ' ';
  }
  return text;
}

/** GitHub 口径的标题锚点：小写、去标点、空白转 `-`。 */
function headingSlug(text: string): string {
  return text.trim().toLowerCase()
    .replace(/[^\p{L}\p{N}\s_-]/gu, '')
    .replace(/\s+/g, '-');
}

/**
 * 链接 / 图片目的地的本机目标：绝对路径直接接管，相对路径按当前文档目录解析；其余返回 undefined。
 *
 * <p>两条路径共用 {@link parseLocalFileLink} 与 {@link resolveRelativePath} 两个判据，
 * 不在渲染规则里重写一份路径识别。</p>
 */
function resolveLocalTarget(href: string | null | undefined, environment: unknown): LocalFileLinkTarget | undefined {
  const absolute = parseLocalFileLink(href);
  if (absolute) return absolute;
  const basePath = (environment as DiagramEnvironment | undefined)?.basePath;
  const relative = resolveRelativePath(basePath, href);
  if (!relative) return undefined;
  return relative.endsWith('/') ? {path: relative, isDir: true} : {path: relative};
}

function rendererOnce(isDark: boolean): Md {
  const cached = renderers.get(isDark);
  if (cached) return cached;

  // 不传 `highlight` 选项：它的返回值只有以 `<pre` 开头才会被原样放行，否则 markdown-it 会
  // 再包一层 `<pre><code>`，代码块就变成 `pre>code>div.content-block>pre>code` —— 外层 pre 的
  // 内边距和内层外框叠在一起，整块看着又宽又偏。围栏一律由下面的 fence 规则自己产出完整结构。
  const md = new MarkdownIt({
    // 原始 HTML 与 GitHub 渲染保持一致，XSS 由 renderMarkdownDocument 的 DOMPurify 白名单兜底。
    html: true,
    linkify: true,
    breaks: true,
    typographer: true
  });

  registerLocalFileLinkRules(md);
  registerCalloutAndTaskListRules(md);
  registerMathRules(md);
  registerHeadingAnchorRule(md);

  md.renderer.rules.fence = (tokens, index, _options, environment) => {
    const env = environment as DiagramEnvironment | undefined;
    const token = tokens[index]!;
    const lang = token.info.trim().split(/\s+/)[0]?.toLowerCase();
    const isClosed = () => {
      // Markdown 允许围栏在正文末尾隐式结束，但流式末尾仍可能继续收到源码。
      const lastLine = env?.lines[(token.map?.[1] ?? 0) - 1] ?? '';
      const closing = lastLine.trim().replace(/^(?:>\s*)+/, '').trim();
      return closing.length >= token.markup.length && [...closing].every(char => char === token.markup[0]);
    };

    if (env?.diagrams && lang === 'mermaid') {
      const diagramIndex = env.diagrams.push({source: token.content, complete: isClosed() || !env.streaming}) - 1;
      return `<div data-mermaid-index="${diagramIndex}"></div>\n`;
    }

    return renderFence(md, token.content, token.info, isDark);
  };

  md.renderer.rules.link_open = function (tokens: any[], idx: number, options: any, environment: any) {
    const href = tokens[idx].attrGet('href');
    const localFile = resolveLocalTarget(href, environment);
    if (localFile) return renderLocalFileLinkOpen(md, localFile, resolveLinkText(tokens, idx));
    // 页内锚点（`#标题`）不新开窗口，该怎么滚动由 MarkdownRenderer 决定。
    if (href?.startsWith('#')) return md.renderer.renderToken(tokens, idx, options);

    const aIndex = tokens[idx].attrIndex('target');
    if (aIndex < 0) {
      tokens[idx].attrPush(['target', '_blank']);
    } else {
      tokens[idx].attrs![aIndex][1] = '_blank';
    }
    const relIndex = tokens[idx].attrIndex('rel');
    if (relIndex < 0) {
      tokens[idx].attrPush(['rel', 'noopener noreferrer']);
    } else {
      tokens[idx].attrs![relIndex][1] = 'noopener noreferrer';
    }
    return md.renderer.renderToken(tokens, idx, options);
  };

  /**
   * 图片：本机绝对路径与相对路径都接管，其余原样交回默认行为（外链图片行为完全不变）。
   *
   * <p>路径识别复用 {@link resolveLocalTarget}：`![x](D:/a.png)` 与 `[x](D:/a.png)` 走同一套
   * 口径，不给图片另写一条正则。</p>
   */
  md.renderer.rules.image = function (tokens: any[], idx: number, options: any, environment: any, self: any) {
    const token = tokens[idx];
    const localImage = resolveLocalTarget(token.attrGet('src'), environment);
    const alt = self.renderInlineAsText(token.children ?? [], options, environment);
    if (localImage) return renderLocalImageFrame(md, localImage, alt, token.attrGet('title'));

    const altIndex = token.attrIndex('alt');
    if (altIndex >= 0) token.attrs[altIndex][1] = alt;
    token.attrSet(MARKDOWN_IMAGE_ATTR, '');
    return self.renderToken(tokens, idx, options);
  };

  renderers.set(isDark, md);
  return md;
}

/**
 * 渲染正文但不过 DOMPurify：解析是纯 markdown-it，净化需要浏览器 DOM。
 *
 * <p>生产调用方一律走 {@link renderMarkdownDocument}；只有脱离浏览器的契约测试
 * （`tests/renderSyntaxSample.test.ts` 校提示词样例真能渲染成组件）会直接用这里。
 */
export function renderMarkdownHtml(
  content: string,
  streaming: boolean,
  isDark: boolean,
  context?: MarkdownRenderContext
): MarkdownDocument {
  const md = rendererOnce(isDark);
  const env: DiagramEnvironment = {
    diagrams: [],
    lines: content.replace(/\r\n?/g, '\n').split('\n'),
    streaming,
    basePath: context?.basePath,
  };
  // 待加载语言跟着「这一次渲染」走：多个渲染器（聊天气泡、过程段、导出预览）各自渲染同一段正文时，
  // 谁也不会把别人的待加载语言抢走，各自按自己那份结果决定要不要补色。
  const {result: html, pending: pendingLangs} = capturePendingCodeLangs(() => md.render(content, env));
  return {html, diagrams: env.diagrams, pendingLangs};
}

/**
 * 净化白名单：DOMPurify 默认表里没有、但本渲染器自己产出的标签与属性在这里补上。
 *
 * <p>代码块按钮、数学公式 MathML、锚点 id 与各类 `data-*` 标记；原始 HTML 能存活哪些标签
 * 与属性一律以 DOMPurify 默认表为准，不在这里另开一份。</p>
 */
const SANITIZE_CONFIG = {
  ADD_ATTR: [
    'target', 'rel', 'data-code', 'data-shell', 'hidden', 'data-mermaid-index',
    'type', 'checked', 'disabled', 'aria-label', 'aria-haspopup', 'aria-expanded', 'role', 'cx', 'cy', 'r', 'display',
    LOCAL_FILE_PATH_ATTR, LOCAL_FILE_LINE_ATTR, LOCAL_FILE_LINE_END_ATTR, LOCAL_FILE_DIR_ATTR, LOCAL_FILE_LINE_BADGE_ATTR,
    IMAGE_MENU_TARGET_ATTR, IMAGE_MENU_NAME_ATTR,
  ],
  ADD_TAGS: [
    'button', 'svg', 'path', 'circle', 'span', 'input',
    'math', 'mrow', 'mi', 'mn', 'mo', 'msup', 'msub', 'msubsup',
    'mfrac', 'msqrt', 'munderover', 'munder', 'mover', 'mtext',
  ]
};

/**
 * 净化渲染结果，并把原始 HTML 里的链接与图片拉回同一套口径。
 *
 * <p>「同一套口径」只有两条：外链一律新窗口打开（页内锚点交给 `MarkdownRenderer` 滚动），
 * 带文档基路径时相对地址按文档目录解成本机文件（与 Markdown 语法产出的本地链接、本地图框
 * 共用 `data-local-file-path` 属性，点击仍由 `MarkdownRenderer` 的既有委托处理）。</p>
 */
function sanitizeHtml(html: string, basePath?: string): string {
  const handleElement = (node: Element): void => {
    if (node.localName === 'a') {
      const href = node.getAttribute('href');
      if (!href) return;
      if (href.startsWith('#')) {
        node.removeAttribute('target');
        node.removeAttribute('rel');
        return;
      }
      const relative = resolveRelativePath(basePath, href);
      if (relative) {
        node.removeAttribute('href');
        node.removeAttribute('target');
        node.removeAttribute('rel');
        node.setAttribute(LOCAL_FILE_PATH_ATTR, relative);
        node.setAttribute('role', 'link');
        node.setAttribute('tabindex', '0');
        return;
      }
      node.setAttribute('target', '_blank');
      node.setAttribute('rel', 'noopener noreferrer');
      return;
    }
    if (node.localName === 'img') {
      const relative = resolveRelativePath(basePath, node.getAttribute('src'));
      if (!relative) return;
      // 字节只能由主进程读盘，src 改由 MarkdownRenderer 按路径回填。
      node.removeAttribute('src');
      node.setAttribute(LOCAL_FILE_PATH_ATTR, relative);
    }
  };
  DOMPurify.addHook('afterSanitizeAttributes', handleElement);
  try {
    return DOMPurify.sanitize(html, SANITIZE_CONFIG);
  } finally {
    DOMPurify.removeHook('afterSanitizeAttributes', handleElement);
  }
}

/** 渲染整篇文档；`isDark` 决定围栏代码的着色主题。 */
export function renderMarkdownDocument(
  content: string,
  streaming: boolean,
  isDark: boolean,
  context?: MarkdownRenderContext
): MarkdownDocument {
  const rendered = renderMarkdownHtml(content, streaming, isDark, context);
  return {
    html: sanitizeHtml(rendered.html, context?.basePath),
    diagrams: rendered.diagrams,
    pendingLangs: rendered.pendingLangs,
  };
}
