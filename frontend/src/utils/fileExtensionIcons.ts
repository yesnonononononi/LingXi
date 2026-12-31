/**
 * 文件后缀名 / 特殊文件名 → SVG 图标的唯一真源（Scheme A · 16×16 符号极简风格）。
 *
 * <p>判别与矢量描述留在纯 TS 层，与 Vue 组件（`components/common/FileExtensionIcon.vue`）解耦：
 * 目录树、预览标签栏、`@` 文件提及与改动清单均可共用同一份规则，避免各自维护一套后缀映射。</p>
 */

/** 支持的 SVG 基础图元标签。 */
export type FileIconShapeTag = 'path' | 'circle' | 'rect' | 'ellipse' | 'polygon';

/** 单个 SVG 图元定义（以结构化属性声明，渲染端无需 `v-html`）。 */
export interface FileIconShape {
  readonly tag: FileIconShapeTag;
  readonly attrs: Readonly<Record<string, string | number>>;
}

/** 单个文件图标的完整规格（16×16 视框，12×12 视觉安全区）。 */
export interface FileIconSpec {
  /** 稳定图标标识（非展示文案）。 */
  readonly id: string;
  /** 暗色主题语义前景色。 */
  readonly colorDark: string;
  /** 亮色主题语义前景色（对高明度黄/青等色相已收深，保障 ≥3:1 对比度）。 */
  readonly colorLight: string;
  /** 构成该符号的 SVG 图元列表。 */
  readonly shapes: readonly FileIconShape[];
}

interface FileIconEntry extends FileIconSpec {
  /** 匹配的后缀列表（不含前导点；含点号视为双后缀如 `test.ts`、`d.ts`）。 */
  readonly exts?: readonly string[];
  /** 精确匹配的特殊文件名（小写）。 */
  readonly names?: readonly string[];
}

const STROKE_BASE = {
  fill: 'none',
  stroke: 'currentColor',
  'stroke-linecap': 'round',
  'stroke-linejoin': 'round',
} as const;

const path = (d: string, strokeWidth = 1.4, extra?: Record<string, string | number>): FileIconShape => ({
  tag: 'path',
  attrs: { d, ...STROKE_BASE, 'stroke-width': strokeWidth, ...extra },
});

const fillPath = (d: string): FileIconShape => ({
  tag: 'path',
  attrs: { d, fill: 'currentColor' },
});

const circle = (cx: number, cy: number, r: number, extra?: Record<string, string | number>): FileIconShape => ({
  tag: 'circle',
  attrs: { cx, cy, r, ...extra },
});

const rect = (
  x: number,
  y: number,
  width: number,
  height: number,
  extra?: Record<string, string | number>,
): FileIconShape => ({
  tag: 'rect',
  attrs: { x, y, width, height, ...extra },
});

const ellipse = (
  cx: number,
  cy: number,
  rx: number,
  ry: number,
  extra?: Record<string, string | number>,
): FileIconShape => ({
  tag: 'ellipse',
  attrs: { cx, cy, rx, ry, ...extra },
});

const polygon = (points: string, strokeWidth = 1.35): FileIconShape => ({
  tag: 'polygon',
  attrs: { points, ...STROKE_BASE, 'stroke-width': strokeWidth },
});

const ICON_ENTRIES: readonly FileIconEntry[] = [
  // ---------- Web 前端 ----------
  {
    id: 'html',
    exts: ['html', 'htm', 'xhtml'],
    colorDark: '#e8592c',
    colorLight: '#c94318',
    shapes: [path('M5.75 3.5 2 8l3.75 4.5M10.25 3.5 14 8l-3.75 4.5', 1.65)],
  },
  {
    id: 'css',
    exts: ['css'],
    colorDark: '#4ea8f5',
    colorLight: '#1d6ec9',
    shapes: [path('M6.2 2.75 4.8 13.25M11.2 2.75 9.8 13.25M3 6h10.5M2.5 10H13', 1.5)],
  },
  {
    id: 'scss',
    exts: ['scss', 'sass', 'less', 'styl'],
    colorDark: '#e56aa8',
    colorLight: '#b83576',
    shapes: [path('M11.4 4.2c-1.8-1.4-5.2-1.2-6.2.8-.8 1.6 1.2 2.4 3.1 2.9 2.1.5 3.7 1.3 3.1 3.1-.7 2-3.9 2.6-6.2 1.2', 1.55)],
  },
  {
    id: 'js',
    exts: ['js', 'mjs', 'cjs'],
    colorDark: '#f2c94c',
    colorLight: '#a87900',
    shapes: [
      path(
        'M6.5 3.5v6.4C6.5 11.55 5.55 12.5 4.1 12.5C3.2 12.5 2.5 12.2 2 11.7M13.85 5.1C13.35 4.05 12.45 3.5 11.3 3.5C9.95 3.5 9.05 4.25 9.05 5.35C9.05 6.5 9.9 7.05 11.5 7.55C13.15 8.05 14.1 8.75 14.1 10.1C14.1 11.55 12.95 12.5 11.3 12.5C9.9 12.5 8.9 11.9 8.35 10.85',
        1.55,
      ),
    ],
  },
  {
    id: 'ts',
    exts: ['ts', 'mts', 'cts', 'd.ts'],
    colorDark: '#4fa3f7',
    colorLight: '#1d68c4',
    shapes: [
      path(
        'M1.75 3.5h5.8M4.65 3.5v9M13.75 5.1C13.25 4.05 12.35 3.5 11.2 3.5C9.85 3.5 8.95 4.25 8.95 5.35C8.95 6.5 9.8 7.05 11.4 7.55C13.05 8.05 14 8.75 14 10.1C14 11.55 12.85 12.5 11.2 12.5C9.8 12.5 8.8 11.9 8.25 10.85',
        1.55,
      ),
    ],
  },
  {
    id: 'jsx',
    exts: ['tsx', 'jsx'],
    colorDark: '#58d0f5',
    colorLight: '#0d7ea8',
    shapes: [
      circle(8, 8, 1.35, { fill: 'currentColor' }),
      ellipse(8, 8, 6, 2.4, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.2 }),
      ellipse(8, 8, 6, 2.4, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.2, transform: 'rotate(60 8 8)' }),
      ellipse(8, 8, 6, 2.4, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.2, transform: 'rotate(120 8 8)' }),
    ],
  },
  {
    id: 'vue',
    exts: ['vue'],
    colorDark: '#42b883',
    colorLight: '#1f8a5b',
    shapes: [
      path('M2.2 3.5h2.55L8 9.25 11.25 3.5h2.55L8 13.5 2.2 3.5Z', 1.35),
      path('M5.4 3.5 8 8.1 10.6 3.5', 1.35),
    ],
  },
  {
    id: 'svelte',
    exts: ['svelte', 'astro'],
    colorDark: '#ff5d38',
    colorLight: '#cc3614',
    shapes: [
      path(
        'M11.6 3.4c-1.4-.9-3.4-.6-4.4.6L4.6 7c-.8 1-.6 2.5.4 3.2l.4.3-.6.8c-.7 1-.4 2.4.7 3 1.4.9 3.4.6 4.4-.6l2.6-3c.8-1 .6-2.5-.4-3.2l-.4-.3.6-.8c.7-1 .4-2.4-.7-3Z',
        1.35,
      ),
    ],
  },

  // ---------- 后端与系统语言 ----------
  {
    id: 'java',
    exts: ['java', 'jar', 'class', 'gradle'],
    colorDark: '#ef6b4a',
    colorLight: '#c24124',
    shapes: [
      path('M4 6.75h6.5v3.2a3.25 3.25 0 0 1-6.5 0v-3.2Z', 1.4),
      path('M10.5 7.5h1.35a1.4 1.4 0 0 1 0 2.8H10.5M3.5 13.5h8M6.25 4.4c0-.9 1-1.15 1-2.05M8.75 4.4c0-.9 1-1.15 1-2.05', 1.35),
    ],
  },
  {
    id: 'kotlin',
    exts: ['kt', 'kts'],
    colorDark: '#a77bfa',
    colorLight: '#6d3ed1',
    shapes: [
      path('M3.25 3.25h9.5l-4.75 4.75 4.75 4.75h-9.5v-9.5Z', 1.45),
      path('M3.25 12.75 8 8', 1.35),
    ],
  },
  {
    id: 'python',
    exts: ['py', 'pyi', 'pyw', 'ipynb'],
    colorDark: '#5aa7f7',
    colorLight: '#246ab5',
    shapes: [
      path('M5.5 5.2V3.8c0-.9.8-1.55 2.5-1.55s2.5.65 2.5 1.55v2.45c0 .9-.7 1.5-1.6 1.5H6.2c-1.2 0-2 .8-2 2v1.05', 1.4),
      path('M10.5 10.8v1.4c0 .9-.8 1.55-2.5 1.55s-2.5-.65-2.5-1.55V9.75c0-.9.7-1.5 1.6-1.5h2.7c1.2 0 2-.8 2-2V5.2', 1.4),
      circle(6.9, 4.2, 0.7, { fill: 'currentColor' }),
      circle(9.1, 11.8, 0.7, { fill: 'currentColor' }),
    ],
  },
  {
    id: 'rust',
    exts: ['rs'],
    colorDark: '#e68452',
    colorLight: '#b8501c',
    shapes: [
      circle(8, 8, 4.2, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.4 }),
      circle(8, 8, 1.4, { fill: 'currentColor' }),
      path('M8 2v1.6M8 12.4V14M2 8h1.6M12.4 8H14M3.75 3.75l1.15 1.15M11.1 11.1l1.15 1.15M12.25 3.75 11.1 4.9M4.9 11.1l-1.15 1.15', 1.35),
    ],
  },
  {
    id: 'go',
    exts: ['go', 'mod', 'sum'],
    colorDark: '#4ad1e6',
    colorLight: '#0b8299',
    shapes: [path('M7.5 5.6a3.1 3.1 0 1 0 0 4.8V8.1H5.4M12 4.9a3.1 3.1 0 1 0 0 6.2 3.1 3.1 0 0 0 0-6.2Z', 1.45)],
  },
  {
    id: 'cpp',
    exts: ['c', 'h', 'cc', 'cpp', 'cxx', 'hpp', 'hh'],
    colorDark: '#6d9ef8',
    colorLight: '#2b5ec4',
    shapes: [path('M8.4 4.8a3.8 3.8 0 1 0 0 6.4M10.5 8h3.5M12.25 6.25v3.5', 1.5)],
  },
  {
    id: 'csharp',
    exts: ['cs', 'csproj'],
    colorDark: '#88c057',
    colorLight: '#4d8221',
    shapes: [path('M8.2 4.8a3.8 3.8 0 1 0 0 6.4M10.7 5.8l-.6 4.4M13.2 5.8l-.6 4.4M9.6 7.1h4.2M9.4 8.9h4.2', 1.35)],
  },
  {
    id: 'ruby',
    exts: ['rb', 'erb', 'gemspec'],
    names: ['gemfile', 'rakefile'],
    colorDark: '#ea526f',
    colorLight: '#bf2644',
    shapes: [
      path('M4.5 3.25h7L13.75 6.5 8 13.25 2.25 6.5 4.5 3.25Z', 1.4),
      path('M2.5 6.5h11M8 13.25 6.1 6.5 8 3.25l1.9 3.25L8 13.25Z', 1.1),
    ],
  },
  {
    id: 'php',
    exts: ['php'],
    colorDark: '#938cf0',
    colorLight: '#554cc2',
    shapes: [
      ellipse(8, 8, 6.2, 3.7, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M5.1 9.8V6.2h1.35a1 1 0 0 1 0 2H5.1M9.2 9.8V6.2h1.35a1 1 0 0 1 0 2H9.2', 1.25),
    ],
  },
  {
    id: 'swift',
    exts: ['swift'],
    colorDark: '#f57642',
    colorLight: '#c74c1a',
    shapes: [
      path(
        'M3 10.6c2.6 2.5 7 2.4 9.5-.2.5.4.9.9 1.1 1.5.5-2.6-.7-5.6-3.2-7.5 1.1 1.7 1.3 3.4.5 4.7-1.6-1.1-3.3-2.6-4.7-4.4.9 1.8 2 3.4 3.3 4.6-2-.8-3.8-2.1-5.1-3.6 1 2 2.4 3.7 4.2 4.7-1.9.5-3.9.4-5.6.2Z',
        1.25,
      ),
    ],
  },

  // ---------- 配置与数据 ----------
  {
    id: 'json',
    exts: ['json', 'jsonc', 'json5', 'ndjson'],
    colorDark: '#e6b84c',
    colorLight: '#9e720a',
    shapes: [
      path(
        'M5.5 3.25c-1.1 0-1.5.65-1.5 1.6v1.6c0 .85-.5 1.3-1.25 1.55.75.25 1.25.7 1.25 1.55v1.6c0 .95.4 1.6 1.5 1.6M10.5 3.25c1.1 0 1.5.65 1.5 1.6v1.6c0 .85.5 1.3 1.25 1.55-.75.25-1.25.7-1.25 1.55v1.6c0 .95-.4 1.6-1.5 1.6',
        1.5,
      ),
    ],
  },
  {
    id: 'yaml',
    exts: ['yml', 'yaml'],
    colorDark: '#e06c88',
    colorLight: '#b53456',
    shapes: [
      path('M3 4.5h3.5M8.5 4.5h4.5M5 8h2.5M9.5 8H13M5 11.5h3.5M10.5 11.5H13', 1.55),
      circle(3.3, 8, 0.85, { fill: 'currentColor' }),
      circle(3.3, 11.5, 0.85, { fill: 'currentColor' }),
    ],
  },
  {
    id: 'toml',
    exts: ['toml'],
    colorDark: '#9ca8ba',
    colorLight: '#526075',
    shapes: [path('M4.75 3.25H3v9.5h1.75M11.25 3.25H13v9.5h-1.75M5.75 5.5h4.5M8 5.5v5.5', 1.45)],
  },
  {
    id: 'xml',
    exts: ['xml', 'pom', 'plist', 'xaml', 'xsd', 'xsl'],
    colorDark: '#e89643',
    colorLight: '#b56310',
    shapes: [path('M5 4.75 2.25 8 5 11.25M11 4.75 13.75 8 11 11.25M9.1 3.5 6.9 12.5', 1.45)],
  },
  {
    id: 'sql',
    exts: ['sql', 'db', 'sqlite', 'sqlite3', 'h2'],
    colorDark: '#52b8e8',
    colorLight: '#1477a8',
    shapes: [
      ellipse(8, 4.25, 4.75, 1.85, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.4 }),
      path('M3.25 4.25v7.5c0 1.02 2.13 1.85 4.75 1.85s4.75-.83 4.75-1.85v-7.5M3.25 8c0 1.02 2.13 1.85 4.75 1.85s4.75-.83 4.75-1.85', 1.4),
    ],
  },
  {
    id: 'env',
    exts: ['env'],
    names: ['.env', '.env.local', '.env.development', '.env.production', '.env.example'],
    colorDark: '#d4b44a',
    colorLight: '#8c6d07',
    // 滑杆按圆点断开绘制，无需用底色遮盖横线，明暗/悬停/激活底色下都保持通透。
    shapes: [
      path('M3.5 5.25h1.2M7.3 5.25h5.2M3.5 8h5.4M11.5 8h1M3.5 10.75h2.2M8.3 10.75h4.2', 1.35),
      circle(6, 5.25, 1.25, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(10.2, 8, 1.25, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(7, 10.75, 1.25, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
    ],
  },
  {
    id: 'config',
    exts: ['properties', 'ini', 'conf', 'cfg', 'editorconfig'],
    names: ['.editorconfig', '.npmrc', '.nvmrc'],
    colorDark: '#99a3b5',
    colorLight: '#525c70',
    shapes: [
      circle(8, 8, 2.2, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.4 }),
      path('M8 2.4v1.5M8 12.1v1.5M2.4 8h1.5M12.1 8h1.5M4.05 4.05l1.05 1.05M10.9 10.9l1.05 1.05M11.95 4.05 10.9 5.1M5.1 10.9l-1.05 1.05', 1.4),
    ],
  },
  {
    id: 'graphql',
    exts: ['graphql', 'gql', 'proto'],
    colorDark: '#e558a5',
    colorLight: '#b82575',
    shapes: [
      polygon('8,2.4 13,5.2 13,10.8 8,13.6 3,10.8 3,5.2', 1.35),
      polygon('8,2.4 13,10.8 3,10.8', 1.15),
    ],
  },
  {
    id: 'csv',
    exts: ['csv', 'tsv'],
    colorDark: '#46c47e',
    colorLight: '#1d8a4e',
    shapes: [
      rect(2.5, 3, 11, 10, { rx: 1.6, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M2.5 6.3h11M2.5 9.7h11M6.3 6.3V13M10 6.3V13', 1.2),
    ],
  },

  // ---------- 文档与办公 ----------
  {
    id: 'markdown',
    exts: ['md', 'markdown', 'mdx'],
    colorDark: '#60a5fa',
    colorLight: '#2264c4',
    shapes: [
      rect(2, 3.5, 12, 9, { rx: 1.6, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M4.2 10V6l1.75 2.15L7.7 6v4M10.7 6v3.7M9.35 8.45 10.7 9.9l1.35-1.45', 1.25),
    ],
  },
  {
    id: 'pdf',
    exts: ['pdf'],
    colorDark: '#f25757',
    colorLight: '#c42727',
    shapes: [
      path('M4 2.5h5.2L12.5 5.8v7.7a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1v-10a1 1 0 0 1 1-1Z', 1.35),
      path('M9 2.5v3.5h3.5M5.2 9.5h5.6M5.2 11.7h3.6', 1.25),
    ],
  },
  {
    id: 'word',
    exts: ['doc', 'docx', 'odt', 'rtf'],
    colorDark: '#5794f2',
    colorLight: '#245cb5',
    shapes: [path('M3 3.75 5.1 12.25 8 5.75l2.9 6.5L13 3.75', 1.55)],
  },
  {
    id: 'excel',
    exts: ['xls', 'xlsx', 'ods'],
    colorDark: '#3ec477',
    colorLight: '#168547',
    shapes: [
      rect(2.5, 2.75, 11, 10.5, { rx: 1.6, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M5.6 5.6 10.4 10.4M10.4 5.6 5.6 10.4', 1.45),
    ],
  },
  {
    id: 'ppt',
    exts: ['ppt', 'pptx', 'odp', 'key'],
    colorDark: '#eb7444',
    colorLight: '#bd4c1e',
    shapes: [
      rect(2.5, 3, 11, 7.5, { rx: 1.4, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M8 10.5v2.75M5.5 13.25h5M6.2 8.2V5.4h1.6a1.1 1.1 0 0 1 0 2.2H6.2', 1.3),
    ],
  },
  {
    id: 'text',
    exts: ['txt', 'log', 'out'],
    colorDark: '#a1a1aa',
    colorLight: '#5c5c66',
    shapes: [path('M3.25 4.25h9.5M3.25 7.25h9.5M3.25 10.25h6.5M3.25 13h4.5', 1.45)],
  },

  // ---------- 脚本与工程 ----------
  {
    id: 'shell',
    exts: ['sh', 'bash', 'zsh', 'fish', 'ps1', 'bat', 'cmd'],
    colorDark: '#52cf85',
    colorLight: '#1d8a4b',
    shapes: [
      rect(2, 3, 12, 10, { rx: 1.8, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M4.6 6.2 6.8 8 4.6 9.8M8.2 9.8h3', 1.4),
    ],
  },
  {
    id: 'docker',
    exts: ['dockerfile', 'dockerignore'],
    names: ['dockerfile', 'docker-compose.yml', 'docker-compose.yaml', 'compose.yml', 'compose.yaml'],
    colorDark: '#4ba3f7',
    colorLight: '#1a6cc4',
    shapes: [
      path('M2.25 9c0 2.5 1.85 4 4.85 4 3.45 0 5.9-1.7 6.55-4.4-.75-.15-1.3-.1-1.75.15-.2-.75-.7-1.2-1.3-1.45-.35.55-.45 1.2-.2 1.7H2.25Z', 1.3),
      fillPath('M4.2 6.7h1.6v1.4H4.2zM6.4 6.7H8v1.4H6.4zM8.6 6.7h1.6v1.4H8.6zM6.4 4.6H8V6H6.4z'),
    ],
  },
  {
    id: 'git',
    exts: ['gitignore', 'gitattributes', 'gitmodules'],
    names: ['.gitignore', '.gitattributes', '.gitmodules'],
    colorDark: '#f05a3e',
    colorLight: '#c73a20',
    shapes: [
      circle(5, 4.2, 1.45, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(5, 11.8, 1.45, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(11, 7, 1.45, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M5 5.65v4.7M6.3 11.1c2.5-.6 4.7-1.1 4.7-2.65', 1.35),
    ],
  },
  {
    id: 'npm',
    names: ['package.json', 'tsconfig.json', 'pnpm-workspace.yaml'],
    colorDark: '#e85656',
    colorLight: '#bd2b2b',
    shapes: [
      path('M8 2.25 13.25 5.1v5.8L8 13.75 2.75 10.9V5.1L8 2.25Z', 1.35),
      path('M2.9 5.2 8 8l5.1-2.8M8 8v5.6', 1.25),
    ],
  },
  {
    id: 'lock',
    exts: ['lock'],
    names: ['package-lock.json', 'pnpm-lock.yaml', 'yarn.lock', 'cargo.lock', 'bun.lockb'],
    colorDark: '#b89a56',
    colorLight: '#7d6323',
    shapes: [
      rect(3.5, 7, 9, 6.25, { rx: 1.4, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M5.5 7V5.25a2.5 2.5 0 0 1 5 0V7', 1.35),
      circle(8, 10.1, 0.85, { fill: 'currentColor' }),
    ],
  },
  {
    id: 'license',
    exts: ['pem', 'crt', 'key'],
    names: ['license', 'license.md', 'license.txt', 'copying', 'security.md'],
    colorDark: '#d6a84f',
    colorLight: '#946d1c',
    shapes: [
      path('M8 2.4 12.75 4.2v3.7c0 2.95-2 4.85-4.75 5.75-2.75-.9-4.75-2.8-4.75-5.75V4.2L8 2.4Z', 1.35),
      path('M6.1 8.1 7.45 9.45 10.1 6.7', 1.35),
    ],
  },
  {
    id: 'test',
    exts: ['test.ts', 'spec.ts', 'test.js', 'spec.js', 'test.tsx', 'spec.tsx', 'test.jsx', 'spec.jsx', 'test.vue', 'spec.vue'],
    colorDark: '#4ad49d',
    colorLight: '#16875b',
    shapes: [
      path('M6 2.75h4M6.75 2.75v3.4L3.6 11.9a1.2 1.2 0 0 0 1.05 1.75h6.7a1.2 1.2 0 0 0 1.05-1.75L9.25 6.15v-3.4', 1.35),
      path('M5.1 9.8h5.8', 1.25),
    ],
  },

  // ---------- 媒体与资产 ----------
  {
    id: 'svg',
    exts: ['svg'],
    colorDark: '#f2a93b',
    colorLight: '#b87209',
    shapes: [
      path('M3.2 11.8C3.2 7 6.5 4.2 12.8 4.2', 1.35),
      path('M3.2 4.2h4.2M12.8 11.8H8.6', 1.15, { 'stroke-dasharray': '1.5 1.5' }),
      circle(3.2, 11.8, 1.45, { fill: 'currentColor' }),
      circle(12.8, 4.2, 1.45, { fill: 'currentColor' }),
      rect(6.7, 6.7, 2.6, 2.6, { rx: 0.5, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.25 }),
    ],
  },
  {
    id: 'image',
    exts: ['png', 'jpg', 'jpeg', 'webp', 'gif', 'bmp', 'ico', 'avif'],
    colorDark: '#b084f5',
    colorLight: '#7442c4',
    shapes: [
      rect(2.25, 3, 11.5, 10, { rx: 1.7, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(5.6, 6.1, 1.1, { fill: 'currentColor' }),
      path('M2.6 11.4 6.2 8.2l2.4 2.1 1.7-1.5 3.1 2.6', 1.3),
    ],
  },
  {
    id: 'video',
    exts: ['mp4', 'webm', 'mov', 'mkv', 'avi'],
    colorDark: '#f26a92',
    colorLight: '#bf2e5a',
    shapes: [
      rect(2.25, 3.25, 11.5, 9.5, { rx: 1.7, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      fillPath('M6.7 6.1 10.3 8 6.7 9.9V6.1Z'),
    ],
  },
  {
    id: 'audio',
    exts: ['mp3', 'wav', 'flac', 'ogg', 'm4a', 'aac', 'opus'],
    colorDark: '#48c9b0',
    colorLight: '#168570',
    shapes: [
      path('M6.5 11.2V4.4l6-1.2v6.8', 1.35),
      circle(5, 11.5, 1.5, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      circle(11, 10.3, 1.5, { fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
    ],
  },
  {
    id: 'font',
    exts: ['woff', 'woff2', 'ttf', 'otf', 'eot'],
    colorDark: '#e07a7a',
    colorLight: '#b03e3e',
    shapes: [path('M3.2 12.5 7.4 3.25h1.2l4.2 9.25M5.1 9.1h5.8', 1.45)],
  },
  {
    id: 'archive',
    exts: ['zip', 'tar', 'gz', 'tgz', '7z', 'rar', 'xz'],
    colorDark: '#c99c63',
    colorLight: '#8c622b',
    shapes: [
      rect(2.75, 2.75, 10.5, 10.5, { rx: 1.6, fill: 'none', stroke: 'currentColor', 'stroke-width': 1.35 }),
      path('M8 2.9v2M8 6.4v1.5M7 9.4h2v2.1H7z', 1.3),
    ],
  },
];

/** 目录折叠态图标。 */
export const FOLDER_ICON_SPEC: FileIconSpec = {
  id: 'folder',
  colorDark: '#9ca3af',
  colorLight: '#646b78',
  shapes: [
    path('M2.25 4.75a1.25 1.25 0 0 1 1.25-1.25h3.1l1.35 1.5h4.55a1.25 1.25 0 0 1 1.25 1.25v5.5a1.25 1.25 0 0 1-1.25 1.25h-9a1.25 1.25 0 0 1-1.25-1.25v-7Z', 1.35),
  ],
};

/** 目录展开态图标。 */
export const FOLDER_OPEN_ICON_SPEC: FileIconSpec = {
  id: 'folder-open',
  colorDark: '#c4cbd6',
  colorLight: '#454c59',
  shapes: [
    path('M2.25 11.75v-7A1.25 1.25 0 0 1 3.5 3.5h3l1.3 1.4h4.2a1.1 1.1 0 0 1 1.1 1.1v1.2M2.25 11.75 3.6 7.4a1 1 0 0 1 .95-.7h8.7a.85.85 0 0 1 .82 1.1l-1.22 4.15a1 1 0 0 1-.95.7H3.2a.95.95 0 0 1-.95-.9Z', 1.3),
  ],
};

/** 未知后缀兜底文档图标。 */
export const DEFAULT_FILE_ICON_SPEC: FileIconSpec = {
  id: 'file',
  colorDark: '#8b92a1',
  colorLight: '#646b78',
  shapes: [
    path('M4.25 2.5h5L12.5 5.75v7.5a1 1 0 0 1-1 1h-7.25a1 1 0 0 1-1-1v-9.75a1 1 0 0 1 1-1Z', 1.35),
    path('M9 2.5v3.5h3.5', 1.3),
  ],
};

const ICON_BY_ID = new Map<string, FileIconSpec>();
const NAME_MAP = new Map<string, FileIconSpec>();
const COMPOUND_EXT_MAP = new Map<string, FileIconSpec>();
const EXT_MAP = new Map<string, FileIconSpec>();

for (const entry of ICON_ENTRIES) {
  ICON_BY_ID.set(entry.id, entry);
  if (entry.names) {
    for (const name of entry.names) NAME_MAP.set(name.toLowerCase(), entry);
  }
  if (entry.exts) {
    for (const ext of entry.exts) {
      const lower = ext.toLowerCase();
      if (lower.includes('.')) COMPOUND_EXT_MAP.set(lower, entry);
      else EXT_MAP.set(lower, entry);
    }
  }
}

export interface ResolveFileIconOptions {
  /** 是否为目录项。 */
  dir?: boolean;
  /** 目录是否处于展开态（仅 `dir` 为真时生效）。 */
  open?: boolean;
}

/**
 * 按文件名或路径解析对应的 SVG 图标规格。
 *
 * <p>匹配优先级：目录标记 → 精确特殊文件名（如 `Dockerfile`、`package.json`）→
 * 特殊前缀（`.env.*`、`dockerfile.*`）→ 双后缀（如 `.test.ts`、`.d.ts`）→
 * 单后缀 → 通用文档兜底。</p>
 */
export function resolveFileExtensionIcon(
  nameOrPath: string | null | undefined,
  options?: ResolveFileIconOptions,
): FileIconSpec {
  const raw = (nameOrPath ?? '').trim();
  if (options?.dir || (raw.endsWith('/') && raw.length > 1)) {
    return options?.open ? FOLDER_OPEN_ICON_SPEC : FOLDER_ICON_SPEC;
  }

  const normalized = raw.replace(/\\/g, '/').replace(/\/+$/, '');
  const base = (normalized.split('/').pop() ?? '').toLowerCase();
  if (!base) return DEFAULT_FILE_ICON_SPEC;

  const byName = NAME_MAP.get(base);
  if (byName) return byName;

  if (base.startsWith('.env.')) return ICON_BY_ID.get('env') ?? DEFAULT_FILE_ICON_SPEC;
  if (base.startsWith('dockerfile.')) return ICON_BY_ID.get('docker') ?? DEFAULT_FILE_ICON_SPEC;

  const parts = base.split('.');
  if (parts.length >= 3) {
    const compound = parts.slice(-2).join('.');
    const byCompound = COMPOUND_EXT_MAP.get(compound);
    if (byCompound) return byCompound;
  }

  if (parts.length >= 2) {
    const ext = parts[parts.length - 1];
    const byExt = EXT_MAP.get(ext);
    if (byExt) return byExt;
  }

  return DEFAULT_FILE_ICON_SPEC;
}

const escapeAttr = (value: string | number): string =>
  String(value)
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');

/**
 * 将后缀图标规格序列化为行内 SVG 字符串，供 Markdown 渲染链路复用同一真源。
 *
 * <p>明暗色仍通过 CSS 变量 `--lx-fi-dark / --lx-fi-light` 由样式表响应主题切换，
 * 避免切换明暗主题时被迫重跑 markdown-it 解析。</p>
 */
export function renderFileExtensionIconSvg(
  nameOrPath: string | null | undefined,
  options?: ResolveFileIconOptions & { className?: string },
): string {
  const spec = resolveFileExtensionIcon(nameOrPath, options);
  const className = options?.className ?? 'lx-local-file-icon';
  const shapesHtml = spec.shapes
    .map((shape) => {
      const attrs = Object.entries(shape.attrs)
        .map(([key, val]) => `${key}="${escapeAttr(val)}"`)
        .join(' ');
      return `<${shape.tag} ${attrs} />`;
    })
    .join('');
  return `<svg class="${escapeAttr(className)}" viewBox="0 0 16 16"`
    + ` style="--lx-fi-dark:${spec.colorDark};--lx-fi-light:${spec.colorLight}"`
    + ` data-file-icon="${spec.id}" aria-hidden="true" focusable="false">${shapesHtml}</svg>`;
}
