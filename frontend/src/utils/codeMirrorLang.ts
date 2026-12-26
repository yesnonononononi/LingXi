import {HighlightStyle, LanguageSupport, syntaxHighlighting} from '@codemirror/language';
import type {Extension} from '@codemirror/state';
import {EditorView} from '@codemirror/view';
import {tags as t} from '@lezer/highlight';

/**
 * 按文件名后缀懒加载对应的 CodeMirror 6 Lezer 语言包。
 *
 * <p>采用动态 import：首次打开某类源码才按需加载对应文法 chunk，不把所有语言打进首屏包。
 * 未收录的后缀返回 null，降级为纯文本（仍保留行号、搜索、高亮与行评论能力）。</p>
 */
export async function loadCodeMirrorLanguage(fileName: string): Promise<LanguageSupport | null> {
  const lower = fileName.trim().toLowerCase();
  const base = lower.split(/[\\/]/).pop() ?? '';
  const ext = base.includes('.') ? base.split('.').pop() ?? '' : '';

  switch (ext) {
    case 'js':
    case 'mjs':
    case 'cjs': {
      const {javascript} = await import('@codemirror/lang-javascript');
      return javascript();
    }
    case 'jsx': {
      const {javascript} = await import('@codemirror/lang-javascript');
      return javascript({jsx: true});
    }
    case 'ts':
    case 'mts':
    case 'cts': {
      const {javascript} = await import('@codemirror/lang-javascript');
      return javascript({typescript: true});
    }
    case 'tsx': {
      const {javascript} = await import('@codemirror/lang-javascript');
      return javascript({typescript: true, jsx: true});
    }
    case 'vue': {
      const {vue} = await import('@codemirror/lang-vue');
      return vue();
    }
    case 'java': {
      const {java} = await import('@codemirror/lang-java');
      return java();
    }
    case 'py':
    case 'pyi': {
      const {python} = await import('@codemirror/lang-python');
      return python();
    }
    case 'rs': {
      const {rust} = await import('@codemirror/lang-rust');
      return rust();
    }
    case 'go': {
      const {go} = await import('@codemirror/lang-go');
      return go();
    }
    case 'c':
    case 'h':
    case 'cc':
    case 'cpp':
    case 'cxx':
    case 'hpp':
    case 'hh': {
      const {cpp} = await import('@codemirror/lang-cpp');
      return cpp();
    }
    case 'json':
    case 'jsonc': {
      const {json} = await import('@codemirror/lang-json');
      return json();
    }
    case 'html':
    case 'htm': {
      const {html} = await import('@codemirror/lang-html');
      return html();
    }
    case 'css':
    case 'scss':
    case 'less': {
      const {css} = await import('@codemirror/lang-css');
      return css();
    }
    case 'md':
    case 'markdown':
    case 'mdx': {
      const {markdown} = await import('@codemirror/lang-markdown');
      return markdown();
    }
    case 'xml':
    case 'svg':
    case 'plist':
    case 'xaml':
    case 'pom': {
      const {xml} = await import('@codemirror/lang-xml');
      return xml();
    }
    case 'sql': {
      const {sql} = await import('@codemirror/lang-sql');
      return sql();
    }
    case 'yml':
    case 'yaml': {
      const {yaml} = await import('@codemirror/lang-yaml');
      return yaml();
    }
    default:
      return null;
  }
}

/** 亮色语法着色（对齐 github-light，保证与 Markdown / Diff 视觉一致）。 */
const lightHighlight = HighlightStyle.define([
  {tag: [t.keyword, t.modifier, t.controlKeyword, t.moduleKeyword, t.operatorKeyword], color: '#cf222e'},
  {tag: [t.string, t.special(t.string), t.regexp], color: '#0a3069'},
  {tag: [t.number, t.bool, t.null, t.atom, t.constant(t.name)], color: '#0550ae'},
  {tag: [t.comment, t.lineComment, t.blockComment, t.docComment], color: '#6e7781', fontStyle: 'italic'},
  {tag: [t.function(t.variableName), t.function(t.propertyName), t.definition(t.function(t.variableName))], color: '#8250df'},
  {tag: [t.typeName, t.className, t.namespace, t.tagName], color: '#116329'},
  {tag: [t.attributeName, t.propertyName], color: '#0550ae'},
  {tag: [t.variableName, t.self], color: '#24292f'},
  {tag: [t.operator, t.punctuation, t.bracket], color: '#57606a'},
  {tag: [t.meta, t.annotation, t.processingInstruction], color: '#953800'},
  {tag: t.heading, color: '#0550ae', fontWeight: '600'},
  {tag: t.emphasis, fontStyle: 'italic'},
  {tag: t.strong, fontWeight: '600'},
  {tag: t.link, color: '#0969da', textDecoration: 'underline'},
]);

/** 暗色语法着色（对齐 github-dark）。 */
const darkHighlight = HighlightStyle.define([
  {tag: [t.keyword, t.modifier, t.controlKeyword, t.moduleKeyword, t.operatorKeyword], color: '#ff7b72'},
  {tag: [t.string, t.special(t.string), t.regexp], color: '#a5d6ff'},
  {tag: [t.number, t.bool, t.null, t.atom, t.constant(t.name)], color: '#79c0ff'},
  {tag: [t.comment, t.lineComment, t.blockComment, t.docComment], color: '#8b949e', fontStyle: 'italic'},
  {tag: [t.function(t.variableName), t.function(t.propertyName), t.definition(t.function(t.variableName))], color: '#d2a8ff'},
  {tag: [t.typeName, t.className, t.namespace, t.tagName], color: '#7ee787'},
  {tag: [t.attributeName, t.propertyName], color: '#79c0ff'},
  {tag: [t.variableName, t.self], color: '#e6edf3'},
  {tag: [t.operator, t.punctuation, t.bracket], color: '#8b949e'},
  {tag: [t.meta, t.annotation, t.processingInstruction], color: '#ffa657'},
  {tag: t.heading, color: '#79c0ff', fontWeight: '600'},
  {tag: t.emphasis, fontStyle: 'italic'},
  {tag: t.strong, fontWeight: '600'},
  {tag: t.link, color: '#58a6ff', textDecoration: 'underline'},
]);

/**
 * 构建与全站 `--lx-preview-*` 令牌一致的 CodeMirror 主题与语法高亮扩展。
 */
export function buildCodeMirrorTheme(isDark: boolean): Extension[] {
  const baseTheme = EditorView.theme({
    '&': {
      height: '100%',
      backgroundColor: 'var(--lx-preview-surface)',
      color: 'var(--lx-preview-ink)',
      fontSize: '13px',
      fontFamily: "var(--font-lx-code, 'JetBrains Mono', 'Cascadia Mono', 'Fira Code', 'SF Mono', Consolas, Menlo, Monaco, 'Courier New', monospace)",
    },
    '&.cm-focused': {
      outline: 'none',
    },
    '.cm-scroller': {
      overflow: 'auto',
      lineHeight: '1.6',
      fontFamily: 'inherit',
      padding: '8px 0 16px',
    },
    '.cm-content': {
      padding: '0 16px 0 0',
      caretColor: 'var(--lx-preview-ink)',
    },
    '.cm-line': {
      padding: '0 4px 0 2px',
    },
    '.cm-gutters': {
      backgroundColor: 'var(--lx-preview-surface)',
      color: 'var(--lx-preview-muted)',
      borderRight: 'none',
      userSelect: 'none',
      paddingLeft: '4px',
    },
    '.cm-lineNumbers .cm-gutterElement': {
      minWidth: '40px',
      padding: '0 6px 0 4px',
      textAlign: 'right',
      opacity: '0.5',
      fontVariantNumeric: 'tabular-nums',
    },
    '.cm-foldGutter .cm-gutterElement': {
      width: '16px',
      padding: '0',
      display: 'flex',
      alignItems: 'center',
      justifyContent: 'center',
      cursor: 'pointer',
      color: 'var(--lx-preview-muted)',
      opacity: '0.55',
      transition: 'opacity 120ms, color 120ms',
    },
    '.cm-foldGutter .cm-gutterElement:hover': {
      opacity: '1',
      color: 'var(--lx-preview-ink)',
    },
    '.cm-foldPlaceholder': {
      backgroundColor: 'var(--lx-preview-tab)',
      border: '1px solid var(--lx-preview-line)',
      color: 'var(--lx-preview-muted)',
      borderRadius: '4px',
      padding: '0 4px',
      margin: '0 2px',
    },
    '.cm-selectionBackground, &.cm-focused .cm-selectionBackground': {
      backgroundColor: isDark ? 'rgba(88, 166, 255, 0.22)' : 'rgba(9, 105, 218, 0.16)',
    },
    '.cm-selectionMatch': {
      backgroundColor: isDark ? 'rgba(88, 166, 255, 0.16)' : 'rgba(9, 105, 218, 0.12)',
      outline: isDark ? '1px solid rgba(88, 166, 255, 0.30)' : '1px solid rgba(9, 105, 218, 0.24)',
      borderRadius: '2px',
    },
    '.cm-selectionMatch-main': {
      backgroundColor: isDark ? 'rgba(88, 166, 255, 0.26)' : 'rgba(9, 105, 218, 0.20)',
      outline: isDark ? '1px solid rgba(88, 166, 255, 0.46)' : '1px solid rgba(9, 105, 218, 0.36)',
      borderRadius: '2px',
    },
    '.cm-matchingBracket': {
      backgroundColor: isDark ? 'rgba(88, 166, 255, 0.18)' : 'rgba(9, 105, 218, 0.14)',
      outline: isDark ? '1px solid rgba(88, 166, 255, 0.45)' : '1px solid rgba(9, 105, 218, 0.38)',
      borderRadius: '2px',
    },
    // 页内搜索栏（Ctrl+F）：贴合 LingXi 极简风格
    '.cm-panels': {
      backgroundColor: 'var(--lx-preview-surface)',
      color: 'var(--lx-preview-ink)',
      borderBottom: '1px solid var(--lx-preview-line)',
    },
    '.cm-panels.cm-panels-top': {
      borderBottom: '1px solid var(--lx-preview-line)',
    },
    '.cm-search': {
      display: 'flex',
      flexWrap: 'wrap',
      alignItems: 'center',
      gap: '6px',
      padding: '6px 12px',
      fontSize: '12px',
      fontFamily: 'system-ui, -apple-system, sans-serif',
    },
    '.cm-search input.cm-textfield': {
      flex: '1 1 160px',
      minWidth: '120px',
      maxWidth: '280px',
      backgroundColor: 'var(--lx-preview-surface)',
      color: 'var(--lx-preview-ink)',
      border: '1px solid var(--lx-preview-line)',
      borderRadius: '6px',
      padding: '4px 8px',
      fontSize: '12px',
      outline: 'none',
    },
    '.cm-search input.cm-textfield:focus': {
      borderColor: 'var(--lx-preview-focus)',
    },
    '.cm-search .cm-search-count': {
      minWidth: '48px',
      color: 'var(--lx-preview-muted)',
      fontSize: '11px',
      fontVariantNumeric: 'tabular-nums',
      textAlign: 'center',
      userSelect: 'none',
    },
    '.cm-search .cm-search-count.is-empty': {
      color: 'var(--lx-danger, #dc2626)',
    },
    '.cm-search button.cm-button': {
      display: 'inline-flex',
      alignItems: 'center',
      justifyContent: 'center',
      minWidth: '24px',
      height: '24px',
      backgroundImage: 'none',
      backgroundColor: 'transparent',
      color: 'var(--lx-preview-muted)',
      border: '1px solid transparent',
      borderRadius: '5px',
      padding: '0 6px',
      fontSize: '12px',
      lineHeight: '1',
      cursor: 'pointer',
      transition: 'background-color 120ms, color 120ms, border-color 120ms',
    },
    '.cm-search button.cm-button:hover:not(:disabled)': {
      backgroundColor: 'var(--lx-preview-tab)',
      color: 'var(--lx-preview-ink)',
    },
    '.cm-search button.cm-button:disabled': {
      opacity: '0.35',
      cursor: 'default',
    },
    '.cm-search button.cm-button.is-active': {
      backgroundColor: 'color-mix(in srgb, var(--lx-info) 14%, transparent)',
      borderColor: 'color-mix(in srgb, var(--lx-info) 38%, transparent)',
      color: 'var(--lx-info)',
    },
    '.cm-search button[name="close"]': {
      marginLeft: 'auto',
      fontSize: '15px',
    },
    '.cm-searchMatch': {
      backgroundColor: 'color-mix(in srgb, var(--lx-warning, #f59e0b) 26%, transparent)',
      borderRadius: '2px',
    },
    '.cm-searchMatch.cm-searchMatch-selected': {
      backgroundColor: 'color-mix(in srgb, var(--lx-warning, #f59e0b) 50%, transparent)',
      outline: '1px solid color-mix(in srgb, var(--lx-warning, #f59e0b) 80%, transparent)',
    },
  }, {dark: isDark});

  return [baseTheme, syntaxHighlighting(isDark ? darkHighlight : lightHighlight)];
}
