import MarkdownIt from 'markdown-it';
import DOMPurify from 'dompurify';

/** 正文排版白名单：只放行排版标签，禁止执行远端内容。 */
const ALLOWED_TAGS = [
  'p', 'br', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'ul', 'ol', 'li', 'strong', 'em', 's',
  'a', 'pre', 'code', 'blockquote', 'hr', 'table', 'thead', 'tbody', 'tr', 'th', 'td',
];

/** 说明文档：换行只是排版折行，不该被当成 `<br>`。 */
const markdownDoc = new MarkdownIt({html: true, linkify: true});

/** 更新说明：一条一行，换行要真的换行。 */
const markdownNotes = new MarkdownIt({html: true, breaks: true, linkify: true});

export interface StaticMarkdownOptions {
  /** 是否把单个换行当成 `<br>`；默认按说明文档处理（折行不换行）。 */
  breaks?: boolean;
}

/**
 * 静态 Markdown 渲染成可安全 `v-html` 的 HTML。
 *
 * <p>设置页里的说明内容（更新说明、外部接入文档）都走这一个出口：先渲染，再过白名单净化，
 * 外层链接统一新窗口打开。净化后没有正文就返回空串，调用方据此不渲染空壳。</p>
 */
export function renderStaticMarkdown(source: string, options?: StaticMarkdownOptions): string {
  if (!source) return '';
  const markdown = options?.breaks ? markdownNotes : markdownDoc;
  const html = DOMPurify.sanitize(markdown.render(source), {
    ALLOWED_TAGS,
    ALLOWED_ATTR: ['href', 'title'],
  });
  const document = new DOMParser().parseFromString(html, 'text/html');
  if (!document.body.textContent?.trim()) return '';
  for (const link of document.querySelectorAll('a')) {
    link.setAttribute('target', '_blank');
    link.setAttribute('rel', 'noopener noreferrer');
  }
  return document.body.innerHTML;
}
