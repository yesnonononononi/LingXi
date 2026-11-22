#!/usr/bin/env node
/**
 * 主题令牌等价性门禁（M3 等价性验收的唯一机器判据）。
 *
 * ────────────────────────────────────────────────────────────────
 * 它到底在检查什么（三层，缺一层就会放过真实缺陷）
 * ────────────────────────────────────────────────────────────────
 * 第 1 层 · 静态可达性（**不需要 git，任何树都能跑，CI 里这一层才有意义**）
 *   源码里出现的每个令牌类（`bg-lx-*` / `text-lx-*` / `border-lx-*` …）必须在
 *   构建产物里能解析到真实取值。解析不到 = Tailwind 不产出规则 = **组件像没写**
 *   （静默失效）。写错一个字母就属于这一层，判死。
 *   **例外（2026-10-30，字号令牌化 S2；2026-10-30 评审后收窄；2026-11-09 补形态类）**：
 *   字号令牌类（`text-lx-fs-*`）与形态令牌类（`shadow-lx-*` / `blur-lx-panel`）的取值天然不是颜色，
 *   解析不出颜色属设计使然，故只在「类名以显式前缀开头 + `@theme inline` 桥能反查到真实令牌 +
 *   该令牌在 tokens.css 有定义」三条同时成立时放行（判据见 isNonColorTokenClass / isShapeTokenClass）。
 *   写错档位（`text-lx-fs-smm`、`shadow-lx-9`）仍旧判死；两条豁免的覆盖面前缀都是写死的，
 *   不靠「类名恰等于桥键名」的巧合；未放宽任何 compare 容差。
 *
 * 第 2 层 · 颜色等价（三元分支 vs 三元分支，按数值 RGBA 带容差比）
 *   `isDark ? 'text-zinc-400' : 'text-gray-500'` 换成令牌后，暗/亮两侧的真实取值
 *   必须分别与改造前相等。容差写在 TOL 里可审计：
 *     RGB 每通道 ≤ 8（v4 调色板 hex 化 + oklch 反算的实测最大差）
 *     alpha ≤ 0.01（8 位量化误差）
 *
 * 第 3 层 · 非颜色类字面量（多重集严格比）
 *   非颜色类（`flex` / `mb-2.5` / `text-[10px]`）一变就是行为变更，不做容差，直接报。
 *
 * ────────────────────────────────────────────────────────────────
 * 第 4 层 · 令牌数值（`--check-token-values`，**不需要 git 基线**）
 *   第 1~3 层都在比「源码里写的类名」，没有一层在比「令牌自己的取值对不对」。
 *   已证实的假绿：`tests/themeTokens.test.ts` 17 条只守结构一致性，把 `--lx-text-muted`
 *   改回错值 `#71717a` 时 17/17 全绿逃逸。本层把「令牌当前值」与「代言类名在 dist 产物
 *   里的真实取值」归一化后逐条比对（容差同 TOL），真值源在
 *   `frontend/scripts/theme-spec/token-value-spec.json`。产物缺失/过期一律判 1，不静默通过。
 *
 * ────────────────────────────────────────────────────────────────
 * 为什么退出码是 0 / 2 * 为什么退出码是 0 / 2
 * ────────────────────────────────────────────────────────────────
 *   0 = 零漂移（可合）
 *   2 = 有漂移/告警（不许合，需人工确认或修回去）
 *   1 = 无法执行（产物缺失之类的基础设施问题，**不是**「等价」，必须与 2 区分开：
 *       把「环境没准备好」伪装成「通过」是历史事故的根源）
 *
 * ────────────────────────────────────────────────────────────────
 * 前置
 * ────────────────────────────────────────────────────────────────
 *   `cd frontend && npm run build`（或 `npx vite build`）产出 frontend/dist/assets/*.css。
 *   改造后不重新 build，产物里没有新的令牌类 → 第 1 层会把合法改造判成「不可解析」。
 *
 * ────────────────────────────────────────────────────────────────
 * 路径自解析（历史坑，别改回去）
 * ────────────────────────────────────────────────────────────────
 * 本文件在 frontend/scripts/ 下，**用 import.meta.url 推仓库根**，既不用
 * `path.resolve('.', '..', ...)`（依赖 cwd，从仓库根跑就指向 D:\ ），也不用
 * 「往上数 3 层」（换个目录就指向 D:\frontend）。任意 cwd 调用结果一致。
 *
 * 用法：
 *   node scripts/check-theme-equivalence.mjs                          # 全量 58 个 .vue，默认 --base HEAD
 *   node scripts/check-theme-equivalence.mjs src/views/settings/tabs/AboutTab.vue
 *   node scripts/check-theme-equivalence.mjs ..\src\views\settings\tabs\AboutTab.vue   # frontend 下相对路径
 *   node scripts/check-theme-equivalence.mjs frontend/src/x.vue --base HEAD             # 仓库根下相对路径
 *   node scripts/check-theme-equivalence.mjs --base origin/develop                     # PR 门禁
 *   node scripts/check-theme-equivalence.mjs --static-only                             # 只跑第 1 层（CI 用）
 *   node scripts/check-theme-equivalence.mjs --selftest
 *   node scripts/check-theme-equivalence.mjs --check-token-values          # 第 4 层：令牌数值校验
 *   node scripts/check-theme-equivalence.mjs --check-token-values --allow-stale
 */

import fs from 'node:fs';
import path from 'node:path';
import {execFileSync} from 'node:child_process';
import {fileURLToPath} from 'node:url';
import {
    DIST_ASSETS_DIR,
    FRONTEND_ROOT,
    loadThemeContext,
    loadThemeMapFromText,
    loadTokensFromText,
    normalizeColor,
    parseRgba,
    resolveClass
} from './check-theme-colors.mjs';

/** 本文件所在目录 = frontend/scripts */
const __dirname = path.dirname(fileURLToPath(import.meta.url));
/** 仓库根：frontend/scripts → frontend → 仓库根 */
const REPO_ROOT = path.resolve(__dirname, '..', '..');
/** 令牌定义文件（相对仓库根），用于取基线版本 */
const TOKENS_REL = 'frontend/src/theme/tokens.css';
/** Tailwind 入口（@theme inline 桥接层，相对仓库根） */
const STYLE_REL = 'frontend/src/style.css';
/** 源码根：只扫这里，不扫 node_modules / dist */
const SRC_ROOT = path.join(FRONTEND_ROOT, 'src');

/**
 * 判等容差（可审计，不许随手改大）。
 * rgb：Tailwind v4 调色板 hex 化 + 本仓 oklch→sRGB 反算的 42 色交叉校验实测最大通道差 = 8。
 * alpha：8 位 hex 的量化误差上限（1/255 ≈ 0.0039），取 0.01 留余量。
 */
const TOL = { rgb: 8, alpha: 0.01 };

/** 令牌工具类前缀：命中但它解析不到，就是「写错令牌名」的静默失效 */
const TOKEN_CLASS_RE = /^(?:bg|text|border|border-[tb]|from|to|via|ring|fill|stroke|divide|placeholder|outline|shadow|accent|caret|decoration)-(?:lx|color-lx)-/;

/**
 * Tailwind 内置调色板名（灰阶统一迁移的主角都在其中）。
 *
 * <p>为什么要把名单写死而不是用「任意单词」：护栏必须**窄**，否则 `text-xs`、`text-lx-faint`、
 * `bg-[#151b26]` 这类非调色板/任意值会被误判成「解析不到的调色板类」，一改就假红一片。</p>
 */
const PALETTE_NAMES = new Set([
  'slate', 'gray', 'zinc', 'neutral', 'stone',
  'red', 'orange', 'amber', 'yellow', 'lime', 'green', 'emerald', 'teal', 'cyan', 'sky',
  'blue', 'indigo', 'violet', 'purple', 'fuchsia', 'pink', 'rose',
]);

/**
 * 判据：`{prop}-{paletteName}-{tier}` 形状的类（G-7 护栏的输入）。
 *
 * <p>tier 用 `\d{2,3}` 而不是枚举 50…950：像 `bg-zinc-999` 这种**不存在的档位**必须被判成
 * 「形如调色板类但解析不到」，否则护栏在变异测试里会哑火（那正是本护栏要防的情形）。
 * 合法性由 `resolveClass` 判断，不用正则枚举档位。</p>
 */
const PALETTE_CLASS_RE = new RegExp(
  '^(?:bg|text|border|border-[trblxyse]|ring|from|via|to|fill|stroke|divide|placeholder|outline|shadow|accent|caret|decoration)'
  + '-([a-z]+)-(\\d{2,3})$'
);

/**
 * 判断一个类名是否为「形如调色板类」。
 * @param {string} cls 类名（不含变体前缀）
 * @returns {boolean} true = 形如调色板类
 */
const looksLikePaletteClass = (cls) => {
  const m = PALETTE_CLASS_RE.exec(cls);
  return m !== null && PALETTE_NAMES.has(m[1]);
};

/**
 * 解释「为什么解析不到」，供报错打印（要能直接指导修法）。
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @param {string} base 基础类名（已剥变体）
 * @param {boolean} presentInArtifact 类名是否作为整词出现在产物 CSS 里
 * @returns {string} 原因说明
 */
const whyUnresolved = (ctx, base, presentInArtifact) => {
  if (ctx.built.classes.has(base)) {
    return '类在产物里有规则，但颜色值无法解析（如 oklch(… none) 这类未支持的语法，或引用到缺失变量）';
  }
  if (!presentInArtifact) {
    return '产物里根本没有这个类：档位/调色板名拼错，或该类未被 Tailwind 生成（构建过期 / 被 purge）';
  }
  return '产物里有该类名但解析上下文未收录（已知索引边界，本条已被护栏过滤，不应出现在报错里）';
};

/**
 * 类名是否出现在 `@apply ...;` 声明体里。
 *
 * <p>为什么需要：`@apply` 里的类**不会**在产物中生成同名工具类（Tailwind 只把属性内联到宿主规则），
 * 所以「产物里没有这个类」在 @apply 场景下完全正常；把它当失败会假红一片。</p>
 *
 * @param {string} source 文件源码
 * @param {string} cls 类名（不含变体前缀）
 * @returns {boolean} true = 该类的使用点在 @apply 内
 */
const insideApplyBody = (source, cls) => {
  const bodies = String(source).match(/@apply[^;{}]*/g) ?? [];
  if (bodies.length === 0) return false;
  const esc = cls.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  const re = new RegExp(`(?:^|[^\\w-])${esc}(?![\\w-])`);
  return bodies.some((b) => re.test(b));
};

/**
 * 产物 CSS 全文（懒加载并缓存）：用于区分「类压根没生成」与「生成了但解析器没收录」。
 * @type {string|null}
 */
let artifactCssCache = null;
const artifactCss = () => {
  if (artifactCssCache !== null) return artifactCssCache;
  try {
    const dir = DIST_ASSETS_DIR;
    const parts = fs.readdirSync(dir).filter((f) => f.endsWith('.css'));
    artifactCssCache = parts.map((f) => fs.readFileSync(path.join(dir, f), 'utf8')).join('\n');
  } catch {
    artifactCssCache = '';
  }
  return artifactCssCache;
};

/**
 * 类名是否**作为整词**出现在产物 CSS 里（`zinc-50` 不得命中 `zinc-500`）。
 * @param {string} cls 类名
 * @returns {boolean} true = 产物中存在（或产物不可读时返回 true，避免假红）
 */
const presentInArtifact = (cls) => {
  const css = artifactCss();
  if (css === '') return true;
  const esc = cls.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  return new RegExp(`(?:^|[^\\w-])${esc}(?![\\w-])`).test(css);
};


/**
 * 是否是「像工具类」的 token（用于把字符串字面量里的类名挑出来）。
 * 目的不是完整复刻 Tailwind，而是让 `flex`/`mb-2.5` 这类非颜色类也进第 3 层严格比对。
 * @param {string} t 候选串
 * @returns {boolean} true = 当作工具类处理
 */
const isClassLike = (t) =>
  /^[a-z]/.test(t) && /[a-z]/.test(t) && !t.includes('(') &&
  /^(bg|text|border|from|to|via|ring|shadow|fill|stroke|divide|placeholder|outline|rounded|opacity|w|h|p|m|px|py|pt|pb|pl|pr|mx|my|mt|mb|ml|mr|gap|flex|grid|items|justify|font|leading|tracking|absolute|relative|fixed|sticky|overflow|truncate|select|transition|duration|cursor|pointer|inset|top|left|right|bottom|z|min|max|space|whitespace|break|col|row|order|self|content|aspect|object|align|line|indicator|animate|scale|rotate|translate|drop|backdrop|blur|sr|group|peer|hover|focus|active|disabled|dark|appearance|resize|accent|caret|decoration|underline|uppercase|lowercase|capitalize|italic|antialiased|subpixel|list|block|inline|hidden|contents|static|table|isolate|pointer-events|snap|touch|will|contain|backface|perspective|origin|transform)-/.test(t) ||
  /^(block|inline|flex|grid|hidden|contents|static|relative|absolute|fixed|sticky|truncate|italic|underline|uppercase|lowercase|capitalize|antialiased|transition|transform|pointer-events-none|select-none|rounded|border|shadow|ring|outline-none|opacity-0|table|list-none|appearance-none|resize-none|isolate|overflow-hidden|overflow-auto|overflow-y-auto|overflow-x-auto|sr-only)$/.test(t);

/**
 * 从一个字符串字面量里收出颜色类与字面量类。
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @param {string} lit 字面量内容（如 `text-zinc-400 flex` ）
 * @param {'dark'|'light'} mode 明暗模式
 * @returns {{colors: Array<{prop: string, value: string, cls: string, token: boolean}>, raw: string[]}} 颜色项（含是否令牌类）+ 非颜色类名
 */
/**
 * 变体前缀解析：`dark:hover:bg-white/10` → { variants: ['dark','hover'], base: 'bg-white/10' }。
 *
 * 为什么需要：dist 产物里**根本没有 `dark:` 变体类**（实测 keys 中 hover:/placeholder: 有，dark: 为空），
 * 而 `isClassLike` 只认 `dark-` 不认 `dark:`，导致所有变体类既不进颜色组也不进字面量多重集——
 * 删掉一个 `dark:text-zinc-400` 这种真实渲染变化，门禁会判「等价」。这里把变体剥掉后按基础类解析，
 * 再由 `collect` 按「dark: 只暗态生效 + 覆盖同属性基础类」重建明暗有效集。
 * @param {string} cls 原始类名
 * @returns {{variants: string[], base: string}} 变体列表与基础类
 */
const splitVariant = (cls) => {
  const i = cls.lastIndexOf(':');
  if (i <= 0 || i === cls.length - 1) return { variants: [], base: cls };
  return { variants: cls.slice(0, i).split(':'), base: cls.slice(i + 1) };
};

/** 非主题色关键字：取值与主题无关，不应进入颜色组。 */
const NON_THEME_COLOR_RE = /-(transparent|current|inherit)$/;

const collect = (ctx, lit, mode) => {
  /** @type {Array<{prop: string, value: string, cls: string, token: boolean, isDark: boolean, state: string}>} */
  const entries = [];
  const colors = [];
  /** @type {string[]} */
  const raw = [];
  for (const cls of String(lit).split(/\s+/)) {
    if (cls === '') continue;
    const { variants, base } = splitVariant(cls);
    if (!isClassLike(base) && !isClassLike(cls)) continue;
    // 主题（dark）与状态（hover/focus/active…）是两个正交维度，必须各自独立参与「模式过滤」与「同状态覆盖」：
    //   - 只要带 dark，就只在暗态渲染（`dark:hover:x` 在明态_绝不_出现，旧模型正是漏了这条）；
    //   - dark 声明覆盖**同状态桶内**同属性声明（`hover:a dark:hover:b`：亮态悬停取 a、暗态悬停取 b）。
    // 历史缺陷：旧模型把 darkOnly 限定为「带 dark 且无任何 state」，导致 `dark:hover:` 被当成普通 hover
    // 声明在明暗两态都进入候选集——明态被污染，且把 base+dark:hover 折叠成单令牌会误报「数量不一致」。
    const stateVariants = variants.filter((v) => v !== 'dark');
    const isDark = variants.includes('dark');
    // transparent / current / inherit 不是「可换肤颜色」：任何主题下取值都一样，
    // 没有可映射的令牌（`border-t-transparent` 是转圈动画的固定写法）。
    // 计入颜色组会让残余基线被噪音占满，真正该清的裸色反而看不出变化。
    if (NON_THEME_COLOR_RE.test(base)) {
      raw.push(cls);
      continue;
    }
    const r = resolveClass(ctx, base, mode) ?? resolveClass(ctx, cls, mode);
    if (!r || !parseRgba(r.value)) {
      raw.push(cls);
      continue;
    }
    entries.push({ prop: r.prop, value: r.value, cls, token: TOKEN_CLASS_RE.test(base), isDark, state: stateVariants.sort().join(':') });
  }
  // 明暗有效集：`dark:` 变体只在暗态生效，且暗态覆盖同属性的基础类取值
  // （这正是 `text-gray-500 dark:text-zinc-400` 的真实语义：亮取 gray-500、暗取 zinc-400）。
  // 明暗有效集：`dark:` 变体只在暗态生效，且暗态覆盖**同状态桶内**同属性的基础类取值
  // （这正是 `text-gray-500 dark:text-gray-400` 的真实语义：亮取 gray-500、暗取 zinc-400）。
  // 状态桶必须分开算：`hover:text-x` 与 `hover:dark:text-y` 是悬停态自己的覆盖关系，
  // 不能拿 `dark:hover:` 去覆盖非悬停的基础色。
  /** @type {Map<string, Set<string>>} state -> 该状态下有纯 dark 覆盖的属性集 */
  const darkPropsByState = new Map();
  for (const e of entries) {
    if (!e.isDark) continue;
    const set = darkPropsByState.get(e.state) ?? new Set();
    set.add(e.prop);
    darkPropsByState.set(e.state, set);
  }
  for (const e of entries) {
    if (e.isDark && mode !== 'dark') continue;
    const overridden = darkPropsByState.get(e.state) ?? new Set();
    if (!e.isDark && mode === 'dark' && overridden.has(e.prop)) continue;
    colors.push({ prop: e.prop, value: e.value, cls: e.cls, token: e.token, state: e.state });
  }
  return { colors, raw };
};

/** 三元配对（暗侧/亮侧各一个单引号字面量） */
const TERNARY_RE = /\?\s*'([^'\\\n]*)'\s*:\s*'([^'\\\n]*)'/g;
/**
 * 字符串字面量：单引号优先，其次双引号（属性值也是「字符串字面量」，与 class='...' 同权）。
 *
 * 长度上限 2000（原为 400）：`src/components/common/SpecularButton.vue:276` 是 632 字符的单引号
 * 类串，被 400 上限整行漏掉 ⇒ 该行里的 `border-gray-200` 对门禁完全不可见（变异 M5 逃逸）。
 * 修法是放宽门禁自己的上限，**不是**把生产代码的字面量拆开去迁就门禁（主理人裁决 D2）。
 */
const LITERAL_RE = /'([^'\\\n]{1,2000})'|"([^"\\\n]{1,2000})"/g;

/**
 * 扫一段源码文本，把三元分支 / 中性字面量 / 字面量类分别累积进分组结果。
 *
 * 关键点（都是踩过的坑）：
 *   1. **属性值容器**：`:class="isDark ? 'a' : 'b'"` 会被双引号分支整体命中，内容里既有单引号又有三元。
 *      直接当字面量 split 会产出 `text-zinc-400'` 这类**带引号的幽灵类名**（假漂移噪音），
 *      而且要是在本层跳过整段，就会连 `['text-xs', …]` 里的 `text-xs` 一起看不见（漏检）。
 *      所以：内容含单引号的双引号命中一律视为**容器**，只向内递归一层，本层不重复计。
 *   2. 同一份文本里，落在容器内的三元由递归负责计数，本层必须跳过，否则双重计数。
 *   3. 令牌类必须按「主题相关」处理：暗侧值进 dark 组、亮侧值进 light 组（详见下方注释）。
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @param {string} src 待扫文本
 * @param {{dark: Array<{prop: string, value: string}>, light: Array<{prop: string, value: string}>, neutral: Array<{prop: string, d: string|null, l: string|null}>, raw: string[], counters: {darkBranch: number, lightBranch: number, neutral: number}}} g 累积目标
 * @param {number} depth 递归深度（容器最多再进 3 层，防止病态嵌套）
 * @returns {void}
 */
const scanText = (ctx, src, g, depth) => {
  /** @type {Array<[number, number]>}「属性值容器」区间（双引号命中且内容含单引号） */
  const containers = [];
  for (const m of src.matchAll(LITERAL_RE)) {
    if (m[1] === undefined && (m[2] ?? '').includes("'")) {
      const start = m.index ?? 0;
      containers.push([start, start + m[0].length]);
    }
  }
  const withinContainers = (start, len) =>
    containers.some(([s, e]) => start >= s && start + len <= e);

  /** @type {Array<[number, number]>} 本层已归属三元的区间 */
  const consumed = [];
  for (const m of src.matchAll(TERNARY_RE)) {
    const start = m.index ?? 0;
    const len = m[0].length;
    if (withinContainers(start, len)) continue; // 交给递归计，避免双重计数
    consumed.push([start, start + len]);
    const d = collect(ctx, m[1], 'dark');
    const l = collect(ctx, m[2], 'light');
    g.dark.push(...d.colors);
    g.light.push(...l.colors);
    g.rawDark.push(...d.raw);
    g.rawLight.push(...l.raw);
    if (d.colors.length > 0) g.counters.darkBranch += 1;
    if (l.colors.length > 0) g.counters.lightBranch += 1;
  }
  const inTernary = (start, len) => consumed.some(([s, e]) => start < e && start + len > s);

  for (const m of src.matchAll(LITERAL_RE)) {
    const start = m.index ?? 0;
    const content = m[1] ?? m[2] ?? '';
    if (m[1] === undefined && content.includes("'")) {
      if (depth < 3) scanText(ctx, content, g, depth + 1);
      continue;
    }
    if (inTernary(start, m[0].length)) continue;
    // 统一模型：任何颜色贡献都按「明暗两态各自的生效值」归属，不再有「中性字面量要求暗亮同值」这一层。
    // 理由：渲染等价 = 明态集合等价 且 暗态集合等价，这是唯一有意义的判据；
    // 旧的中性模型既误杀令牌类（暗亮本就不同值），又看不见 dark: 变体（变体类根本没进候选集）。
    const d = collect(ctx, content, 'dark');
    const l = collect(ctx, content, 'light');
    g.rawDark.push(...d.raw);
    g.rawLight.push(...d.raw);
    if (d.colors.length === 0 && l.colors.length === 0) continue;
    g.counters.neutral += 1;
    g.dark.push(...d.colors);
    g.light.push(...l.colors);
  }
};

/**
 * CSS `@apply` 的函数体。
 *
 * 为什么需要：`@apply` 里的类不是字符串字面量，抽取器原本看不见，于是「样式块里的类」
 * 无论怎么改都不会被等价门禁验证——这是个静默的验证黑洞（实测项目里有 2 处）。
 * 把函数体提升成合成字面量后，它和模板里的 `class="..."` 走完全相同的判定路径。
 */
const APPLY_BODY_RE = /@apply\s+([^;{}'"`]+);/g;

/**
 * 把 `@apply` 函数体注入为字符串字面量（只保留类串，丢掉 `@apply` 与分号）。
 *
 * @param {string} src 源码文本
 * @returns {string} 注入后的文本
 */
const injectApplyBodies = (src) => src.replace(APPLY_BODY_RE, (_whole, body) => `'${body.trim()}'`);

const groupsOf = (ctx, source) => {
  /** @type {{dark: Array<{prop: string, value: string}>, light: Array<{prop: string, value: string}>, neutral: Array<{prop: string, d: string|null, l: string|null}>, raw: string[], unknown: string[], counters: {darkBranch: number, lightBranch: number, neutral: number}}} */
  const g = {
    dark: [],
    light: [],
    neutral: [],
    raw: [],
    rawDark: [],
    rawLight: [],
    unknown: [],
    counters: { darkBranch: 0, lightBranch: 0, neutral: 0 }
  };
  scanText(ctx, injectApplyBodies(String(source)), g, 0);
  // 第 1 层：命中令牌前缀却解析不到的，就是写错/不存在的令牌类
  g.raw = [...g.rawDark, ...g.rawLight];
  g.unknown = [...new Set(g.raw)].filter((c) => TOKEN_CLASS_RE.test(c));
  // G-7 护栏：形如调色板类、却解析不到的类（灰阶迁移期最容易出现的静默失效）。
  // 历史盲区：`oklch(… none)` 解析失败 ⇒ 类被丢进 raw ⇒ raw 只参与「两侧多重集比对」，
  // 于是「整族 zinc-50 从未进入 residual 统计」这件事在门禁里完全无声。
  // 判据要**窄**（避免假红一片）：
  //   (a) 类在产物里有规则、解析上下文也收录了，但取值解析失败 → 真缺陷（G-7 形态）；
  //   (b) 类名压根没出现在产物 CSS 里 → 拼错档位/调色板名（变异测试要抓的就是这种）。
  // 「产物里有该类名但索引未收录」是解析器的已知边界（divide-*、组合选择器类等），
  // 那类既存情形不在此报红（不是本次迁移引入的，硬报会造成几十处假红）。
  g.unresolvedPalette = [...new Set(g.raw)]
    .map((cls) => ({ cls, base: splitVariant(cls).base }))
    .filter((it) => looksLikePaletteClass(it.base))
    .map((it) => {
      const present = presentInArtifact(it.base);
      const indexed = ctx.built.classes.has(it.base);
      return {
        cls: it.cls,
        base: it.base,
        present,
        indexed,
        reason: whyUnresolved(ctx, it.base, present),
      };
    })
    // 判据要窄（否则假红一片），用两个条件排除三类非缺陷情形：
    //   1) `indexed=true`：产物里有该类的**单类规则**，却仍然取不到颜色 ⇒ 一定是解析失败（G-7 形态）。
    //   2) `!present`：产物里根本没有这个类名 ⇒ 拼错调色板名/档位（变异测试要抓的就是这种）。
    // 被排除的只有：产物里有类名但解析器未建索引（组合选择器 `divide-*`、`:where(.dark …)` 包裹等
    // 已知边界，实测本仓 29 处，均非本次迁移引入）；以及 @apply 内的类名（Tailwind 只内联属性、
    // 不生成工具类本身，属正常）。
    .filter((it) => it.indexed || !it.present)
    .filter((it) => it.indexed || !insideApplyBody(source, it.base));
  return g;
};

/**
 * alpha 是否在容差内相等。
 * @param {string} a 归一化颜色
 * @param {string} b 归一化颜色
 * @returns {boolean} true = 相等
 */
const closeAlpha = (a, b) => {
  const pa = parseRgba(a);
  const pb = parseRgba(b);
  if (!pa || !pb) return a === b;
  return Math.abs(pa.a - pb.a) <= TOL.alpha;
};

/**
 * RGB 最大通道差。
 * @param {string} a 归一化颜色
 * @param {string} b 归一化颜色
 * @returns {number} 最大通道差；非颜色可比时返回 999
 */
const rgbDelta = (a, b) => {
  const pa = parseRgba(a);
  const pb = parseRgba(b);
  if (!pa || !pb) return a === b ? 0 : 999;
  return Math.max(Math.abs(pa.r - pb.r), Math.abs(pa.g - pb.g), Math.abs(pa.b - pb.b));
};

/**
 * 带容差的颜色相等判定。
 * @param {string} a 归一化颜色
 * @param {string} b 归一化颜色
 * @returns {boolean} true = 等价
 */
const near = (a, b) => closeAlpha(a, b) && rgbDelta(a, b) <= TOL.rgb;

/**
 * 按 CSS 属性分组 + 数值排序后配对比较（等价于带容差的多重集比对）。
 * @param {string} label 输出标签
 * @param {Array<{prop: string, value: string}>} A 旧
 * @param {Array<{prop: string, value: string}>} B 新
 * @returns {string[]} 问题列表
 */
/**
 * 两个颜色项是否等价（容差只对「令牌 vs 产物」生效）：
 * - 任一侧是令牌类 → 带容差：令牌值来自 tokens.css，产物值是 oklch 反算，高饱和色实测最大差 8/255；
 * - 两侧都是普通产物类 → 严格相等：同一个 Tailwind 类的取值是确定的，容差只会掩盖真实漂移
 *   （实测 `#9f9fa9`(zinc-400) 与 `#99a1af`(gray-400) 只差 6/255，被 8 的容差整条放过 = 漏检）。
 * @param {{prop: string, value: string, token?: boolean}} a 左侧项
 * @param {{prop: string, value: string, token?: boolean}} b 右侧项
 * @returns {boolean} true = 等价
 */
const sameEntry = (a, b) =>
  a.token || b.token ? near(a.value, b.value) : closeAlpha(a.value, b.value) && rgbDelta(a.value, b.value) === 0;

const compareColorGroups = (label, A, B) => {
  /** @param {Array<{prop: string, value: string}>} list */
  const bucketize = (list) => {
    /** @type {Map<string, Array<{prop: string, value: string}>>} */
    const m = new Map();
    for (const e of list) {
      const key = `${e.prop}|${e.state ?? ''}`;
      const arr = m.get(key) ?? [];
      arr.push(e);
      m.set(key, arr);
    }
    for (const arr of m.values()) {
      arr.sort((x, y) => {
        const px = parseRgba(x.value);
        const py = parseRgba(y.value);
        if (!px || !py) return String(x.value).localeCompare(String(y.value));
        return px.r - py.r || px.g - py.g || px.b - py.b || px.a - py.a;
      });
    }
    return m;
  };
  const ma = bucketize(A);
  const mb = bucketize(B);
  const problems = [];
  for (const prop of new Set([...ma.keys(), ...mb.keys()])) {
    const la = ma.get(prop) ?? [];
    const lb = mb.get(prop) ?? [];
    if (la.length !== lb.length) {
      problems.push(`[${label}] ${prop} 数量不一致：旧 ${la.length} / 新 ${lb.length}`);
      continue;
    }
    // 配对必须「按值匹配」而不是「按下标配对」。
    // 反例（真实踩过）：把 `text-gray-500 dark:text-gray-400` 折成 `text-lx-muted` 后，暗组里
    // 同时存在令牌的 #9f9fa9 和一个原生 `text-zinc-400` 的 #9f9fa9；旧组是 #99a1af + #9f9fa9。
    // 排序后按下标配对会把「旧 #99a1af」配给「新 zinc-400」，两个都不是令牌 → 严格比 → 假红。
    // 所以：每个旧项优先找「完全相等」的新项，找不到再找「容差内等价」的新项，配到就消耗掉。
    /** @type {Array<{prop: string, value: string, token?: boolean}>} */
    const pool = [...lb];
    for (const a of la) {
      let exactIdx = -1;
      let nearIdx = -1;
      for (let j = 0; j < pool.length; j += 1) {
        const b = pool[j];
        if (exactIdx < 0 && closeAlpha(a.value, b.value) && rgbDelta(a.value, b.value) === 0) exactIdx = j;
        else if (nearIdx < 0 && sameEntry(a, b)) nearIdx = j;
      }
      const hit = exactIdx >= 0 ? exactIdx : nearIdx;
      if (hit >= 0) {
        pool.splice(hit, 1);
      } else {
        if (process.env.GATE_DEBUG) console.error('PAIR', label, JSON.stringify(a), JSON.stringify(pool));
        problems.push(`[${label}] ${prop} 值漂移：旧 ${a.value} → 新（无可匹配项）`);
      }
    }
    for (const b of pool) problems.push(`[${label}] ${prop} 值漂移：旧（无可匹配项） → 新 ${b.value}`);
  }
  return problems;
};

/**
 * 中性字面量比较（模块级单一取值，不分明暗）。
 * @param {Array<{prop: string, d: string|null, l: string|null}>} A 旧
 * @param {Array<{prop: string, d: string|null, l: string|null}>} B 新
 * @returns {string[]} 问题列表
 */
const compareNeutral = (A, B) => {
  const key = (e) => e.prop + '|' + (e.d ?? '') + '|' + (e.l ?? '');
  const sortFn = (x, y) => key(x).localeCompare(key(y));
  const la = [...A].sort(sortFn);
  const lb = [...B].sort(sortFn);
  const problems = [];
  if (la.length !== lb.length) problems.push(`[neutral] 数量不一致：旧 ${la.length} / 新 ${lb.length}`);
  const n = Math.min(la.length, lb.length);
  for (let i = 0; i < n; i += 1) {
    const x = la[i];
    const y = lb[i];
    const okD = x.d === null || y.d === null ? x.d === y.d : near(x.d, y.d);
    const okL = x.l === null || y.l === null ? x.l === y.l : near(x.l, y.l);
    if (x.prop !== y.prop || !okD || !okL) {
      problems.push(`[neutral] ${x.prop} 旧(${x.d} / ${x.l}) → 新(${y.prop} ${y.d} / ${y.l})`);
    }
  }
  return problems;
};

/**
 * 非颜色类多重集严格比较。
 * @param {string[]} A 旧
 * @param {string[]} B 新
 * @returns {string[]} 问题列表
 */
const compareRaw = (A, B) => {
  /** @param {string[]} list */
  const count = (list) => {
    /** @type {Map<string, number>} */
    const m = new Map();
    for (const c of list) m.set(c, (m.get(c) ?? 0) + 1);
    return m;
  };
  const ma = count(A);
  const mb = count(B);
  const problems = [];
  for (const [k, v] of ma) if ((mb.get(k) ?? 0) < v) problems.push(`[raw] 少了 ${v - (mb.get(k) ?? 0)}x ${k}`);
  for (const [k, v] of mb) if ((ma.get(k) ?? 0) < v) problems.push(`[raw] 多了 ${v - (ma.get(k) ?? 0)}x ${k}`);
  return problems;
};

/**
 * 令牌改名台账（可选文件）。
 *
 * 为什么需要：门禁拿「HEAD 基线源码」与「工作树源码」比对，但两侧都用**当前**令牌表解析颜色。
 * 一旦把令牌改名（值不变），基线源码里的旧类名就解析不到，只能报「数量不一致」——
 * 改名本身无法被验证。这里按台账把基线侧的旧类名替换成新名后再解析，
 * 使「改名」变成可验证的等价操作。台账入仓（`frontend/scripts/theme-spec/token-renames.json`），可审计可清理。
 * @type {Array<{from: string, to: string}>}
 */
const RENAMES = (() => {
  const file = path.join(FRONTEND_ROOT, 'scripts', 'theme-spec', 'token-renames.json');
  try {
    const parsed = JSON.parse(fs.readFileSync(file, 'utf8'));
    return Array.isArray(parsed.renames) ? parsed.renames.filter((r) => r && r.from && r.to) : [];
  } catch {
    return [];
  }
})();

/**
 * 把基线源码里的旧令牌类名替换成新名（仅用于基线侧，工作树侧不动）。
 *
 * **必须带「档位边界」**：`from` 之后不允许紧跟数字。历史实现用
 * `acc.split(r.from).join(r.to)`（无锚点、无边界），登记 `gray-50` 时会把基线的
 * `gray-500` 一起改写成 `zinc-500`（尾部 `0` 保留），而工作树这一批仍写着 `gray-500`
 * ⇒ 基线侧 #71717b(zinc-500) 与工作树 #6a7282(gray-500) 对不上 ⇒ 灰阶第 1 档（gray-50）
 * 在 16 个文件里报出 92 处**伪红**（实测：这 16 个文件全部含 `gray-500`、全部不含 `gray-50`）。
 * 加 `(?!\d)` 后 `gray-50` 只命中真正的 50 档（`gray-50`、`gray-50/70`），
 * 既不影响既有两条 `lx-*` 台账（它们后面从不跟数字），也不放宽任何判定（只是收窄改写范围）。
 *
 * `renames` 默认取全局台账 `RENAMES`；可显式传入**合成台账**，让「档位边界」这类用例
 * 不耦合会持续增长的全局状态——否则每加一条台账（如登记 gray-500）就会废掉一条旧用例。
 *
 * @param {string} src 基线源码
 * @param {Array<{from: string, to: string}>} [renames] 台账（默认全局 RENAMES）
 * @returns {string} 替换后的源码
 */
const escapeRegExp = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const applyRenamesWith = (src, renames) => renames.reduce(
  (acc, r) => acc.replace(new RegExp(escapeRegExp(r.from) + '(?!\\d)', 'g'), () => r.to),
  String(src)
);
const applyRenames = (src, renames = RENAMES) => applyRenamesWith(src, renames);

/**
 * 从 git 取某文件在指定基线版本的内容。
 * @param {string} relPath 相对仓库根的路径（正斜杠）
 * @param {string} base git ref
 * @returns {string | null} 内容；null = 该基线里没有此文件（新增文件）
 */
const readBaseFile = (relPath, base) => {
  try {
    return execFileSync('git', ['show', `${base}:${relPath}`], {
      cwd: REPO_ROOT,
      encoding: 'utf8',
      maxBuffer: 64 * 1024 * 1024,
      stdio: ['ignore', 'pipe', 'ignore']
    });
  } catch {
    return null;
  }
};

/**
 * 文件移动配对声明的路径（入仓，可 code review）。
 *
 * <p>要解决的事故：把 `Sidebar.vue` 的 397 行模板搬进两个新组件后，逐文件比对的账就平了不了——
 * 源文件「少了 172 处类名」被判漂移，而三个文件的类名总数一个不多一个不少。这类**纯重构**
 * （拆分/合并）会把门禁打成假红，于是大家学会「红了就重跑或忽略」，这才是门禁可信度的根问题。</p>
 *
 * <p>为此增加一条**显式声明**的通道：只有在「聚合后类名多重集完全相等」时，才豁免该组的逐文件比对。
 * 任何真实颜色/字面量变化仍然报红（判据完全复用现成的 `compareColorGroups` / `compareNeutral` /
 * `compareRaw`，一个字都没放宽）。未声明的拆分、声明后仍对不上账的拆分，一律还是红。</p>
 */
const MOVES_REL = 'frontend/scripts/theme-spec/theme-moves.json';
const MOVES_FILE = path.join(__dirname, 'theme-spec', 'theme-moves.json');

/**
 * 多重集聚合的初值。
 * @returns {{dark: Array<object>, light: Array<object>, neutral: Array<object>, rawDark: string[], rawLight: string[]}} 空聚合
 */
const emptyAggregate = () => ({ dark: [], light: [], neutral: [], rawDark: [], rawLight: [] });

/**
 * 把若干个 `groupsOf` 结果聚合成一个多重集（数组拼接 = 多重集并集）。
 *
 * <p>为什么按「组」聚合而不是把源码字符串拼起来再扫：字符串拼接会在文件边界处造出
 * 原本不存在的字面量（前一个文件结尾的引号 + 后一个文件开头的引号），凭空产生假类名。</p>
 *
 * @param {Array<ReturnType<typeof groupsOf>>} list 各组
 * @returns {{dark: Array<object>, light: Array<object>, neutral: Array<object>, rawDark: string[], rawLight: string[]}} 聚合结果
 */
const mergeAggregates = (list) => list.reduce((acc, g) => ({
  dark: acc.dark.concat(g.dark),
  light: acc.light.concat(g.light),
  neutral: acc.neutral.concat(g.neutral),
  rawDark: acc.rawDark.concat(g.rawDark),
  rawLight: acc.rawLight.concat(g.rawLight)
}), emptyAggregate());

/**
 * 移动配对的**聚合等价**判定（纯函数，自检可以直接喂源码串）。
 *
 * <p>口径（与逐文件比对完全同一套判据，只是把多重集先并起来）：</p>
 * <ul>
 *   <li>`base` 侧 = 所有 `from` 文件在基线版本里的聚合多重集（照旧过一遍 `applyRenames` 台账）；</li>
 *   <li>`work` 侧 = 工作树里 `to + from` 的聚合多重集；</li>
 *   <li>然后跑 `compareColorGroups` / `compareNeutral` / `compareRaw`，**一条 problem 都不许有**。</li>
 * </ul>
 *
 * <p>由此自然得到两条性质，不需要额外写例外：`to` 侧凭空多出的颜色类会成为「多了 x」的原子差异；
 * 拆分时改错一档会成为「值漂移」。所以豁免只覆盖「账不平」，不覆盖任何真实变化。</p>
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 当前解析上下文（工作树侧）
 * @param {ReturnType<typeof loadThemeContext>} baseCtx 基线解析上下文
 * @param {{baseSources: string[], workSources: string[]}} sources 两侧源码串
 * @returns {{problems: string[], countBase: number, countWork: number}} 问题列表与两侧类名总数
 */
const compareMoveAggregate = (ctx, baseCtx, sources) => {
  const baseSources = Array.isArray(sources?.baseSources) ? sources.baseSources : [];
  const workSources = Array.isArray(sources?.workSources) ? sources.workSources : [];
  const A = mergeAggregates(baseSources.map((src) => groupsOf(baseCtx, applyRenames(String(src)))));
  const B = mergeAggregates(workSources.map((src) => groupsOf(ctx, String(src))));
  const problems = [
    ...compareColorGroups('dark', A.dark, B.dark),
    ...compareColorGroups('light', A.light, B.light),
    ...compareNeutral(A.neutral, B.neutral),
    ...compareRaw(A.rawDark, B.rawDark),
    ...compareRaw(A.rawLight, B.rawLight)
  ];
  return {
    problems,
    countBase: A.rawDark.length + A.rawLight.length,
    countWork: B.rawDark.length + B.rawLight.length
  };
};

/**
 * 校验声明清单的**结构**（纯函数）：id 唯一、from/to 非空、from 与 to 不得有交集、可读字段齐全。
 *
 * @param {unknown} spec 解析后的 JSON
 * @returns {string[]} 错误列表（空 = 合法）
 */
const validateMoveSpec = (spec) => {
  if (spec === null || typeof spec !== 'object' || Array.isArray(spec)) {
    return ['顶层必须是对象（形如 {"moves": [...]}）'];
  }
  /** @type {unknown} */
  const moves = spec.moves;
  if (!Array.isArray(moves)) return ['缺少 moves 数组'];
  /** @type {string[]} */
  const errors = [];
  /** @type {Map<string, number>} */
  const seen = new Map();
  moves.forEach((move, index) => {
    const at = `moves[${index}]`;
    if (move === null || typeof move !== 'object' || Array.isArray(move)) {
      errors.push(`${at} 不是对象`);
      return;
    }
    const id = typeof move.id === 'string' ? move.id.trim() : '';
    if (!id) {
      errors.push(`${at} 缺少唯一 id`);
    } else if (seen.has(id)) {
      errors.push(`id 重复：${id}（第 ${seen.get(id) + 1} 条与第 ${index + 1} 条）`);
    } else {
      seen.set(id, index);
    }
    const label = id || at;
    for (const field of ['from', 'to']) {
      const list = move[field];
      if (!Array.isArray(list) || list.length === 0) {
        errors.push(`${label}: ${field} 必须是非空数组`);
        continue;
      }
      list.forEach((p, i) => {
        if (typeof p !== 'string' || p.trim() === '') errors.push(`${label}: ${field}[${i}] 必须是非空字符串路径`);
        else if (p.includes('\\')) errors.push(`${label}: ${field}[${i}] 必须用正斜杠（${p}）`);
      });
    }
    const from = Array.isArray(move.from) ? move.from : [];
    const to = Array.isArray(move.to) ? move.to : [];
    if (from.length > 0 && to.length > 0) {
      const both = from.filter((p) => to.includes(p));
      if (both.length > 0) errors.push(`${label}: from 与 to 不得有交集（${both.join(', ')}）`);
      if (from.length === to.length && from.every((p) => to.includes(p))) {
        errors.push(`${label}: from 与 to 完全相同，不构成移动（等于自证等价，会变成假绿通道）`);
      }
    }
    if (typeof move.reason !== 'string' || move.reason.trim() === '') errors.push(`${label}: 缺少人可读 reason`);
    if (typeof move.authorizedBy !== 'string' || move.authorizedBy.trim() === '') errors.push(`${label}: 缺少 authorizedBy（授权人）`);
  });
  return errors;
};

/**
 * 读取并校验声明清单：结构 + **路径存在性**（声明写错等于把豁免权扔进黑洞，必须报红）。
 *
 * <p>路径口径（两条都必要）：</p>
 * <ul>
 *   <li>`to` 必须在工作树存在（拆出去的文件就该在当前树上，写错即报红）；</li>
 *   <li>`from` 必须在工作树**或**基线里存在——合并场景下 `from` 文件本来就被删了，
 *       强制要求它在工作树存在会把「合并」这种合法重构锁死。</li>
 * </ul>
 *
 * @param {string} base git 基线 ref
 * @returns {{moves: Array<{id: string, from: string[], to: string[], reason: string, authorizedBy: string}>, errors: string[], exists: boolean}} 加载结果
 */
const loadMoveSpec = (base) => {
  /** @type {string} */
  let raw;
  try {
    raw = fs.readFileSync(MOVES_FILE, 'utf8');
  } catch {
    // 没有声明文件 = 没有任何豁免（不是错误，也不放宽任何判据）
    return { moves: [], errors: [], exists: false };
  }
  /** @type {any} */
  let parsed;
  try {
    parsed = JSON.parse(raw);
  } catch (e) {
    return { moves: [], errors: [`不是合法 JSON：${e.message}`], exists: true };
  }
  const errors = validateMoveSpec(parsed);
  /** @type {Array<{id: string, from: string[], to: string[], reason: string, authorizedBy: string}>} */
  const moves = (Array.isArray(parsed?.moves) ? parsed.moves : [])
    .filter((m) => m && typeof m === 'object' && Array.isArray(m.from) && Array.isArray(m.to))
    .map((m) => ({
      id: String(m.id ?? '').trim(),
      from: m.from.map((p) => String(p).trim()),
      to: m.to.map((p) => String(p).trim()),
      reason: String(m.reason ?? ''),
      authorizedBy: String(m.authorizedBy ?? '')
    }));
  for (const move of moves) {
    const label = move.id || '(无 id)';
    for (const relPath of move.to) {
      if (!fs.existsSync(path.join(REPO_ROOT, relPath))) {
        errors.push(`${label}: to 路径在工作树不存在（${relPath}）—— 声明写错会让豁免形同虚设`);
      }
    }
    for (const relPath of move.from) {
      const inWorktree = fs.existsSync(path.join(REPO_ROOT, relPath));
      if (!inWorktree && readBaseFile(relPath, base) === null) {
        errors.push(`${label}: from 路径在工作树与基线 ${base} 里都不存在（${relPath}）`);
      }
    }
  }
  return { moves, errors, exists: true };
};

/**
 * 对一条移动声明做聚合等价判定（读盘 + 读 git 基线）。
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 当前解析上下文
 * @param {ReturnType<typeof loadThemeContext>} baseCtx 基线解析上下文
 * @param {{id: string, from: string[], to: string[], reason: string, authorizedBy: string}} move 声明
 * @param {string} base git 基线 ref
 * @returns {{id: string, problems: string[], countBase: number, countWork: number, fromCount: number, toCount: number, missingBase: string[]}} 判定结果
 */
const evaluateMove = (ctx, baseCtx, move, base) => {
  /** @type {string[]} */
  const baseSources = [];
  /** @type {string[]} */
  const missingBase = [];
  for (const relPath of move.from) {
    const src = readBaseFile(relPath, base);
    if (src === null) missingBase.push(relPath);
    else baseSources.push(src);
  }
  /** @type {string[]} */
  const workSources = [];
  for (const relPath of [...move.from, ...move.to]) {
    const abs = path.join(REPO_ROOT, relPath);
    if (fs.existsSync(abs)) workSources.push(fs.readFileSync(abs, 'utf8'));
  }
  const agg = compareMoveAggregate(ctx, baseCtx, { baseSources, workSources });
  const problems = [...agg.problems];
  // 基线里没有 from 文件时无法做聚合判定：宁可报红，也不能把「无从比较」当成「等价」。
  for (const relPath of missingBase) {
    problems.push(`from 文件在基线 ${base} 中不存在，无法做聚合比对：${relPath}`);
  }
  return {
    id: move.id,
    problems,
    countBase: agg.countBase,
    countWork: agg.countWork,
    fromCount: move.from.length,
    toCount: move.to.length,
    missingBase
  };
};

/**
 * 取「相对基线更像是被 `git mv` 重命名出来」的工作树路径集合。
 *
 * <p>用途：新增文件告警要能区分两种「基线里没有的新文件」——</p>
 * <ul>
 *   <li>`git mv` 改名的结果：内容没变，git 自己会配对，不需要在移动声明里登记；</li>
 *   <li>拆分/合并/全新文件：内容是新写的，需要显式声明或人工确认。</li>
 * </ul>
 *
 * @param {string} base git 基线 ref
 * @returns {Set<string>} 重命名后的新路径集合（相对仓库根、正斜杠）
 */
const gitRenamedTargets = (base) => {
  /** @type {Set<string>} */
  const targets = new Set();
  try {
    const out = execFileSync('git', ['diff', '--find-renames', '--name-status', '--diff-filter=R', base, '--'], {
      cwd: REPO_ROOT,
      encoding: 'utf8',
      maxBuffer: 64 * 1024 * 1024,
      stdio: ['ignore', 'pipe', 'ignore']
    });
    for (const line of String(out).split(/\r?\n/)) {
      const parts = line.split('\t');
      if (parts.length >= 3 && /^R/.test(parts[0])) targets.add(parts[2]);
    }
  } catch {
    // 取不到就当作「没有重命名」：只会让告警更啰嗦，不会漏报
  }
  return targets;
};

/**
 * 把一个用户传入的路径规范成「相对仓库根的正斜杠路径」。
 * 同时接受相对 cwd、相对 frontend/、相对仓库根三种写法。
 * @param {string} input 原始参数
 * @returns {string} 相对仓库根的路径
 * @throws {Error} 路径落在仓库外或文件不存在时抛出
 */
const toRepoRelative = (input) => {
  const raw = path.resolve(process.cwd(), input);
  const rel = path.relative(REPO_ROOT, raw);
  if (rel === '' || rel.startsWith('..') || path.isAbsolute(rel)) {
    throw new Error(`路径不在仓库内：${input}`);
  }
  return rel.split(path.sep).join('/');
};

/**
 * 递归列出 src 下全部 .vue 文件。
 * @param {string} dir 目录
 * @returns {string[]} 绝对路径列表（已排序）
 */
const listVueFiles = (dir) => {
  /** @type {string[]} */
  const out = [];
  const walk = (d) => {
    for (const entry of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, entry.name);
      if (entry.isDirectory()) walk(p);
      else if (entry.isFile() && entry.name.endsWith('.vue')) out.push(p);
    }
  };
  walk(dir);
  return out.sort();
};

/**
 * 字号令牌类的类名前缀。**豁免面就收窄到这个前缀**（评审 C2(a)）。
 *
 * <p>为什么不写成「任何能在 `@theme` 桥里反查到键的类」：`loadThemeMapFromText` 的键是桥里的
 * 变量名（`--color-lx-primary` → `color-lx-primary`，`--text-lx-fs-sm` → `text-lx-fs-sm`），
 * 字号类能命中**只是因为 Tailwind 的 `--text-*` 命名空间让键名与工具类名恰好同名**。
 * 靠命名巧合做豁免，会把 `shadow-lx-1` / `blur-lx-panel` 这类形态令牌一并放行（评审 §2a 实测 true）。
 * 显式写死前缀后，豁免面 = 8 档 `--lx-font-size-*`，多一个都不给。</p>
 */
const FONT_SIZE_CLASS_PREFIX = 'text-lx-fs-';

/**
 * 形态令牌类的类名前缀：取值是阴影 / 模糊，天然没有颜色值。
 *
 * <p>只收 `@theme` 桥里真实存在的两个命名空间：`--shadow-lx-*` 与 `--blur-lx-panel`。
 * 不加 `backdrop-blur-` 是因为 {@link TOKEN_CLASS_RE} 不匹配它，压根进不了候选集；
 * 写进来只会造成「以为覆盖了、其实另一条路径在管」的错觉。</p>
 */
const SHAPE_CLASS_PREFIXES = ['shadow-lx-', 'blur-lx-'];

/**
 * 形态令牌类（`shadow-lx-3`）的合法性判定。
 *
 * <p>为什么需要：{@link staticProblems} 的判据是「命中令牌前缀却解析不到<b>颜色</b>取值 ⇒ 判为写错」。
 * 阴影与模糊本来就不是颜色，`normalizeColor` 必然失败，于是被误报成「令牌名写错」。
 * 实测证据（2026-11-09）：`TokenAuditPanel.vue` 用 `shadow-lx-3`，三要素齐全
 * （桥有映射、`tokens.css` 明暗两套有定义、产物 `main-*.css` 里确有 `.shadow-lx-3` 规则），
 * 门禁仍报红——这是一处**假红**，而假红与假绿同样有害：连续几次「这个红是假的」之后，
 * 团队就会习惯性 `--allow-stale`，真正的问题随之被一起放过。</p>
 *
 * <p>判据与字号豁免**逐条对齐，不放宽任何一条**：
 * ① 类名以 {@link SHAPE_CLASS_PREFIXES} 之一开头；
 * ② `@theme` 桥能反查到目标令牌，<b>且</b>该令牌在 `tokens.css` 明/暗两套里真有定义。
 * 因此 `shadow-lx-9`（写错档位）反查不到 → 仍旧报红；
 * 桥里有键而 tokens.css 无定义 → 仍旧报红。</p>
 *
 * @param {any} ctx 解析上下文（只用到 themeMap 与 tokens 两个字段）
 * @param {string} cls 原始类名（可带 `dark:` / `hover:` 等变体前缀）
 * @returns {boolean} true = 这是一个有真实令牌定义的形态令牌类
 */
const isShapeTokenClass = (ctx, cls) => {
  const base = splitVariant(cls).base;
  if (!SHAPE_CLASS_PREFIXES.some(prefix => base.startsWith(prefix))) return false;
  const target = ctx.themeMap.get(base);
  if (!target) return false;
  return ctx.tokens.dark['--' + target] !== undefined || ctx.tokens.light['--' + target] !== undefined;
};

/**
 * 字号等「非颜色令牌类」的合法性判定（2026-10-30 新增，随字号令牌化 S2 引入）。
 *
 * <p>为什么需要：{@link staticCheck} 会把「命中令牌前缀却解析不到取值」的类判成写错令牌名。
 * 该判据默认成立的前提是**令牌类一定有颜色取值**。字号令牌（`@theme` 桥
 * `--text-lx-fs-sm: var(--lx-font-size-sm)` → 类名 `text-lx-fs-sm`）天然没有颜色取值：
 * `resolveClass` 取到的是 `calc(11px * var(--lx-font-scale, 1))`，归一化失败 → 落进 raw →
 * 被 TOKEN_CLASS_RE 命中 → 误判成拼错。
 * 实测证据（只登记 token-renames 台账、只改 SettingsSelect.vue 一个文件）：
 * raw 多重集已判等，但仍报 `[static] text-lx-fs-sm —— 产物里解析不到该令牌类`。</p>
 *
 * <p>判据两条必须同时成立（缺一条就判死）：
 * ① 类名以 {@link FONT_SIZE_CLASS_PREFIX} 开头（豁免面见常量注释）；
 * ② `@theme inline` 桥能反查到目标令牌，**且**该令牌在 tokens.css 明/暗两套里真有定义。
 * 因此：写错档位（`text-lx-fs-smm`）反查不到 → 仍旧报红；颜色令牌类压根不会进 unknown，
 * 与本条无关；**没有放宽任何 compare 容差**。另注：字号类即使写在 `@apply` 里
 * （Tailwind 只内联属性、不产工具类）也能通过——本判据查的是 `@theme` 桥而不是产物规则表。</p>
 *
 * <p><b>已知缺口（评审 §2b 点名，留痕不掩盖）</b>：这一支不再验产物是否真有该类规则，
 * 也不校验取值形态（颜色通道会过 normalizeColor/parseRgba，字号通道不会）。
 * 风险量化为低：门禁扫描集 ⊆ Tailwind 自动扫描集；字号类在源码里都是字面量；
 * 实测产物里确有 `.text-lx-fs-sm`。后续加强见评审 C4。</p>
 *
 * @param {any} ctx 解析上下文（只用到 themeMap 与 tokens 两个字段，故合成上下文也能测）
 * @param {string} cls 原始类名（可带 `dark:` / `hover:` 等变体前缀）
 * @returns {boolean} true = 这是一个有真实令牌定义的字号令牌类
 */
const isNonColorTokenClass = (ctx, cls) => {
  const base = splitVariant(cls).base;
  if (!base.startsWith(FONT_SIZE_CLASS_PREFIX)) return false;
  const target = ctx.themeMap.get(base);
  if (!target) return false;
  return ctx.tokens.dark['--' + target] !== undefined || ctx.tokens.light['--' + target] !== undefined;
};

/**
 * 把「写错令牌名」的候选集过滤成真正要报的问题（纯函数，可直接在自检里断言）。
 *
 * <p>抽出来的目的不只是整洁：豁免逻辑一旦被摘掉（`staticCheck` 里漏掉这一步，或本函数退化成
 * `return unknown`），自检里的集成断言会立刻变红——否则「守卫自己被摘掉」是无声的。</p>
 *
 * <p>两条豁免各管一类「没有颜色取值」的令牌类：字号（{@link isNonColorTokenClass}）与
 * 形态/阴影（{@link isShapeTokenClass}）。两者判据同构，且都要求令牌在 tokens.css 真有定义。</p>
 *
 * @param {any} ctx 解析上下文
 * @param {string[]} unknown `groupsOf` 收出的候选类名
 * @returns {string[]} 仍需报为「写错令牌名」的类名
 */
const filterUnknown = (ctx, unknown) =>
  unknown.filter(cls => !isNonColorTokenClass(ctx, cls) && !isShapeTokenClass(ctx, cls)
    && !isCompoundColorTokenClass(ctx, cls));

/**
 * 复合选择器 / 透明度修饰的令牌类前缀（2026-11-22 新增）。
 *
 * <p>为什么需要：产物里这些工具类的规则**确实存在**，但规则表是按「选择器恰好是
 * `.类名`」索引的，而它们不是：
 * `divide-*` 产出 `.divide-lx-border-subtle > :not([hidden]) ~ :not([hidden])`，
 * `from-` / `via-` / `to-` 只写 `--tw-gradient-*` 自定义属性，
 * `ring-lx-<令牌>/30` 经 `@apply` 解析成 `--tw-ring-color: color-mix(...)`，连类名都不出现。
 * 于是 `resolveClass` 取不到颜色值 → 落 raw → 命中令牌前缀 → 误报「令牌名写错」。
 * 实测（2026-11-22）：`gate:theme:static` 报 23 处，逐条回查 `dist/assets/main-*.css`
 * 全部真实生成，属解析器盲区。</p>
 *
 * <p>判据与字号/形态豁免同构，不放宽任何一条：前缀合格 + `@theme` 桥能反查到
 * `color-lx-<令牌>` + 该令牌在 `tokens.css` 明/暗两套里真有定义。
 * 令牌名写错（`divide-lx-border-subtle2`）反查不到 → 仍旧报红。</p>
 */
const COMPOUND_CLASS_PREFIXES = ['divide-lx-', 'from-lx-', 'via-lx-', 'to-lx-', 'ring-lx-', 'ring-offset-lx-'];

/**
 * 复合选择器家族的令牌类（`divide-lx-border-subtle`、`ring-lx-accent/30`）合法性判定。
 * @param {any} ctx 解析上下文（只用到 themeMap 与 tokens 两个字段）
 * @param {string} cls 原始类名（可带变体前缀与 `/30` 透明度修饰）
 * @returns {boolean} true = 这是一个有真实令牌定义的复合家族令牌类
 */
const isCompoundColorTokenClass = (ctx, cls) => {
  const base = splitVariant(cls).base;
  const prefix = COMPOUND_CLASS_PREFIXES.find(p => base.startsWith(p));
  if (!prefix) return false;
  const token = base.slice(prefix.length).replace(/\/.*$/, '');
  if (!token) return false;
  const target = ctx.themeMap.get('color-lx-' + token);
  if (!target) return false;
  return ctx.tokens.dark['--' + target] !== undefined || ctx.tokens.light['--' + target] !== undefined;
};

/**
 *
 * <p>与 {@link staticCheck} 拆开是为了让自检能直接喂合成源码（不必落临时文件），
 * 从而断言「豁免已真正接入静态层」这件事本身。</p>
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @param {string} source 源码文本
 * @param {string} relPath 相对仓库根的路径（只用于报错文案）
 * @returns {string[]} 问题列表
 */
const staticProblems = (ctx, source, relPath = '<inline>') => {
  const g = groupsOf(ctx, source);
  const problems = [];
  for (const c of filterUnknown(ctx, g.unknown)) {
    problems.push(`[static] ${c} —— 产物里解析不到该令牌类（Tailwind 不产出规则，等于没写；多半是令牌名写错）`);
  }
  // G-7 护栏：形如调色板类却解析不到 ⇒ 硬失败（打印文件 / 类名 / 原因）。
  // 为什么单列一条而不是并进 unknown：unknown 只看令牌前缀（lx-/color-lx-），
  // 而这次漏的是**整族灰阶调色板类**（zinc-50 全族因 oklch hue=none 解析失败被静默丢弃 41 项）。
  for (const it of g.unresolvedPalette) {
    problems.push(`[static] ${relPath} · ${it.cls} —— 形如调色板类但解析不到：${it.reason}`);
  }
  return problems;
};

/**
 * 第 1 层：静态令牌可达性（不需要 git 基线，CI 里唯一有意义的一层）。
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @param {string} relPath 相对仓库根的路径
 * @returns {string[]} 问题列表
 */
const staticCheck = (ctx, relPath) => {
  const abs = path.join(REPO_ROOT, relPath);
  if (!fs.existsSync(abs)) return [`[static] 文件不存在：${relPath}`];
  return staticProblems(ctx, fs.readFileSync(abs, 'utf8'), relPath);
};

/** 
 * 构造「基线侧」的解析上下文：令牌表与桥接层都取基线版本。
 *
 * 为什么必须这样：若两侧都用当前 tokens.css，令牌取值被改错时两侧一起变，
 * 漂移会被静默吞掉（「改坏令牌值」这条变异就抓不到）。产物变量表（Tailwind 调色板）
 * 与 dist 仍共用当前构建产物 —— 调色板是框架常量，不随本次改造变化。
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 当前上下文
 * @param {string} base git 基线 ref
 * @returns {ReturnType<typeof loadThemeContext>} 基线上下文
 */
const buildBaseContext = (ctx, base) => {
  const tokensText = readBaseFile(TOKENS_REL, base);
  const styleText = readBaseFile(STYLE_REL, base);
  /**
   * 基线令牌表的键名也要过改名台账（注意结构是 { dark: {...}, light: {...} } 两层）。
   * @param {Record<string, any>} tokens 令牌表
   * @returns {Record<string, any>} 键名规范化后的令牌表
   */
  const renameTokenKeys = (tokens) => {
    if (RENAMES.length === 0) return tokens;
    /** @param {Record<string, string>} side @returns {Record<string, string>} */
    const one = (side) => {
      /** @type {Record<string, string>} */
      const out = {};
      for (const [k, v] of Object.entries(side ?? {})) out[applyRenames(k)] = v;
      return out;
    };
    return { ...tokens, dark: one(tokens.dark), light: one(tokens.light) };
  };
  /**
   * @theme 桥（`color-lx-primary` → `lx-text-primary`）也要过改名台账：
   * 只改令牌键不改桥，基线侧仍然只有旧桥键，令牌类照样解析不到。
   * @param {Map<string, string>} themeMap 桥接层
   * @returns {Map<string, string>} 键值都规范化后的桥接层
   */
  const renameThemeMap = (themeMap) => {
    if (RENAMES.length === 0) return themeMap;
    /** @type {Map<string, string>} */
    const out = new Map();
    for (const [k, v] of themeMap.entries()) out.set(applyRenames(k), applyRenames(v));
    return out;
  };
  return {
    ...ctx,
    tokens: tokensText === null ? ctx.tokens : renameTokenKeys(loadTokensFromText(tokensText)),
    themeMap: styleText === null ? ctx.themeMap : renameThemeMap(loadThemeMapFromText(styleText))
  };
};

/**
 * 令牌表漂移检查：基线 vs 当前，同名令牌取值变化即报告。
 *
 * 为什么单独查：令牌是被所有组件共享的「公共契约」，改它等于全局视觉变更。
 * 新增令牌不算漂移（纯增量），改值/删值必须显式暴露出来由人确认。
 *
 * @param {ReturnType<typeof loadThemeContext>} baseCtx 基线上下文
 * @param {ReturnType<typeof loadThemeContext>} ctx 当前上下文
 * @returns {string[]} 问题列表
 */
const compareTokenTables = (baseCtx, ctx) => {
  const problems = [];
  for (const mode of ['dark', 'light']) {
    const a = baseCtx.tokens[mode];
    const b = ctx.tokens[mode];
    for (const key of Object.keys(a)) {
      if (!(key in b)) {
        problems.push(`[token:${mode}] 令牌被删除：${key}（旧 ${a[key]}）`);
        continue;
      }
      const va = normalizeColor(a[key]);
      const vb = normalizeColor(b[key]);
      if (va !== null && vb !== null) {
        if (!near(va, vb)) problems.push(`[token:${mode}] 令牌取值漂移：${key} 旧 ${va} → 新 ${vb}`);
      } else if (String(a[key]).trim() !== String(b[key]).trim()) {
        // 非颜色令牌（圆角/阴影/模糊）：严格字符串比，不留容差
        problems.push(`[token:${mode}] 令牌取值漂移：${key} 旧 ${String(a[key]).trim()} → 新 ${String(b[key]).trim()}`);
      }
    }
  }
  return problems;
};

/**
 * 递归取目录内最新 mtime（毫秒）。
 * @param {string} dir 目录
 * @returns {{time: number, file: string}} 最新 mtime 与对应文件（相对仓库根）
 */
const newestMtime = (dir) => {
  let time = 0;
  let file = '';
  const walk = (d) => {
    for (const entry of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, entry.name);
      if (entry.isDirectory()) {
        walk(p);
        continue;
      }
      if (!entry.isFile()) continue;
      const st = fs.statSync(p);
      if (st.mtimeMs > time) {
        time = st.mtimeMs;
        file = path.relative(REPO_ROOT, p).split(path.sep).join('/');
      }
    }
  };
  walk(dir);
  return { time, file };
};

/**
 * 产物过期检测（第 -1 层）。
 *
 * 为什么必须有：门禁读的是 `frontend/dist/assets/*.css`。若有人改了组件却忘了
 * `vite build`，门禁会拿**旧产物**去解析，源码里的新令牌类在旧产物里当然不存在
 * —— 反过来，源码改回旧类名时旧产物也「恰好对得上」，于是**假绿**。
 * 一个会假绿的门禁等于没有门禁，所以这里直接判 1（基础设施问题），不判 0（等价）。
 *
 * mtime 可靠性说明：git clone 时源码全为 checkout 时间、而 dist 不入库，是先 checkout
 * 后 build，顺序天然正确；CI 里 dist 由同一次 `npm run build` 产出，也正确。
 * 若在特殊环境（如制品还原导致 mtime 乱序）确实需要放行，用 `--allow-stale` 显式声明。
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @returns {{stale: boolean, cssTime: number, srcTime: number, cssFile: string, srcFile: string}} 判定结果
 */
const checkFreshness = (ctx) => {
  const cssList = ctx.built.filePaths;
  let cssTime = 0;
  let cssFile = '';
  for (const p of cssList) {
    const st = fs.statSync(p);
    if (st.mtimeMs > cssTime) {
      cssTime = st.mtimeMs;
      cssFile = path.relative(REPO_ROOT, p).split(path.sep).join('/');
    }
  }
  const newestSrc = newestMtime(SRC_ROOT);
  return {
    stale: newestSrc.time > cssTime,
    cssTime,
    srcTime: newestSrc.time,
    cssFile,
    srcFile: newestSrc.file
  };
};

// ---------------------------------------------------------------------------
// 第 4 层 · 令牌值 == 代言类名产物真实值（数值校验）
// ---------------------------------------------------------------------------
//
// 为什么必须有这一层（已证实的假绿漏洞）：
//   `tests/themeTokens.test.ts` 只守**结构**一致性（令牌名存在、桥接层有条目、明暗都有值）。
//   把 `--lx-text-muted` 改回错值 `#71717a` 时，那 17 条用例 **17/17 全绿**照样逃逸——
//   「令牌值对不对」过去只能人工 audit。
//   本层把「令牌当前值」与「代言类名在 dist 产物里的真实取值」逐条比对，才是机器判据。
//
// 真值源：frontend/scripts/theme-spec/token-value-spec.json
//   （由 .lingxi/tmp/m3/m3a-class-map.json 迁入；运行期不依赖 .lingxi 或任何仓库外路径）
//
// 比对口径：**归一化后比 + 容差**
//   归一化：rgba() ⇄ #rrggbb@a、#rgb ⇄ #rrggbb、alpha 补足三位小数、oklch 反算、color-mix 按 8 位量化。
//   容差：沿用 TOL（rgb ≤ 8、alpha ≤ 0.01）。高饱和色（cyan/amber）在「设计侧字面量」
//   与「产物侧 hex」两条独立推导间必然差几个通道，那是解析精度不是设计漂移；
//   拿严格字符串判等会在合法树上误红，而 TOL=8 对「改错值」这类真实漂移（例如
//   #9f9fa9 → #71717a 差 46）依然必红。

/** 真值源（相对仓库根，仅用于日志展示） */
const SPEC_REL = 'frontend/scripts/theme-spec/token-value-spec.json';
/** 真值源绝对路径：用 import.meta.url 解析，从 frontend/ 或仓库根调用结果一致 */
const SPEC_FILE = path.join(__dirname, 'theme-spec', 'token-value-spec.json');
/** 真值源每条记录必须具备的字段（缺字段 = 真值源损坏，必须显式报错而不是跳过） */
const SPEC_FIELDS = [
  'token',
  'name',
  'group',
  'status',
  'darkClass',
  'lightClass',
  'expectedDark',
  'expectedLight',
  'themeKey',
  'utilityClass'
];

/**
 * 把「已经是归一化口径」的字符串补成规范形式（alpha 三位小数，≥1 视为不透明）。
 * 必须先认这个分支：`normalizeColor()` 只吃 CSS 原串，**不认** `#rrggbb@a` 这种本仓
 * 自定义口径，直接喂给它会被判成「不是颜色」→ 误报「代言类名不可解析」（踩过）。
 *
 * @param {string} s 候选串
 * @returns {string | null} 规范形式，或 null（不是归一化口径）
 */
const canonicalColor = (s) => {
  const m = s.match(/^(#[0-9a-f]{6})(?:@([\d.]+))?$/);
  if (!m) return null;
  if (m[2] === undefined) return m[1];
  const a = Number(m[2]);
  if (!Number.isFinite(a) || a >= 1) return m[1];
  return m[1] + '@' + a.toFixed(3);
};

/**
 * 颜色归一化（严格口径，供数值校验使用）。
 * 与原型 `.lingxi/tmp/m3/verify-token-values.mjs` 的 `norm()` 同口径，
 * 但底层复用 `color-resolver`（check-theme-colors.mjs）的 `normalizeColor`，
 * 因此 `oklch()` / `color-mix()` 也能归一化，不必另写一套解析器。
 *
 * @param {unknown} raw 任意 CSS 颜色原串（也接受已归一化的 `#rrggbb[@a]`）
 * @returns {string | null} `#rrggbb` 或 `#rrggbb@0.xxx`；null = 无法归一化（不是颜色）
 */
const normColor = (raw) => {
  if (typeof raw === 'string') {
    const canonical = canonicalColor(raw.trim().toLowerCase());
    if (canonical !== null) return canonical;
  }
  const n = normalizeColor(raw);
  if (n === null) return null;
  return canonicalColor(n);
};

/**
 * 两条归一化颜色之间的距离，用于打印「差了多少」。
 * @param {string | null} want 期望（归一化）
 * @param {string | null} got 实际（归一化）
 * @returns {{rgb: number, alpha: number}} rgb = 最大通道差，alpha = |Δα|
 */
const colorGap = (want, got) => {
  const a = parseRgba(want);
  const b = parseRgba(got);
  if (!a || !b) return { rgb: Number.POSITIVE_INFINITY, alpha: Number.POSITIVE_INFINITY };
  return {
    rgb: Math.max(Math.abs(a.r - b.r), Math.abs(a.g - b.g), Math.abs(a.b - b.b)),
    alpha: Math.abs(a.a - b.a)
  };
};

/**
 * 读入并校验真值源。
 *
 * 校验为什么这么严：真值源被改坏（少一条令牌、字段改名）时若静默跳过，
 * 门禁就会「少检一条却仍然绿」——又一个假绿入口。
 *
 * @returns {{schemaVersion: number, tokens: Array<Record<string, string>>, compareContract: object, provenance: object}} 真值源
 * @throws {Error} 文件缺失 / JSON 损坏 / 结构不合法 / 令牌重复 时抛出
 */
const loadTokenValueSpec = () => {
  if (!fs.existsSync(SPEC_FILE)) {
    throw new Error(`真值源不存在：${SPEC_REL}`);
  }
  let parsed;
  try {
    parsed = JSON.parse(fs.readFileSync(SPEC_FILE, 'utf8'));
  } catch (e) {
    throw new Error(`真值源 JSON 解析失败（${SPEC_REL}）：${e.message}`);
  }
  if (parsed === null || typeof parsed !== 'object') {
    throw new Error(`真值源结构不合法（${SPEC_REL}）：顶层必须是对象`);
  }
  if (parsed.schemaVersion !== 1) {
    throw new Error(`真值源 schemaVersion 必须是 1，实际 ${String(parsed.schemaVersion)}`);
  }
  if (!Array.isArray(parsed.tokens) || parsed.tokens.length === 0) {
    throw new Error('真值源 tokens 必须是非空数组');
  }
  const seen = new Set();
  for (const [i, row] of parsed.tokens.entries()) {
    if (row === null || typeof row !== 'object') {
      throw new Error(`真值源 tokens[${i}] 不是对象`);
    }
    for (const field of SPEC_FIELDS) {
      if (typeof row[field] !== 'string' || row[field] === '') {
        throw new Error(`真值源 tokens[${i}] 缺少字段 ${field}`);
      }
    }
    if (!/^--lx-[a-z0-9-]+$/.test(row.token)) {
      throw new Error(`真值源 tokens[${i}].token 命名不合法：${row.token}`);
    }
    if (seen.has(row.token)) {
      throw new Error(`真值源令牌重复：${row.token}`);
    }
    seen.add(row.token);
  }
  return parsed;
};

/**
 * 第 4 层：令牌值 == 代言类名产物真实值 的数值校验。
 *
 * 每条令牌分暗/亮两侧做三件事（任何一件不成立都判非 0）：
 *   1. 令牌必须存在于 tokens.css 对应模式（否则门禁无从比对）；
 *   2. 代言类名必须能在全部 dist chunk 里解析出真实取值（解析不到 = 产物过期/类名写错，判死）；
 *   3. 令牌当前值 与 产物真实值、以及产物真实值 与 真值源 expected 必须在容差内一致。
 *
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文（dist 全 chunk + 令牌双套 + 桥接层）
 * @param {string[]} args 命令行参数（支持 --quiet / --allow-stale）
 * @returns {number} 退出码：0=全部一致，2=有 mismatch，1=无法执行（产物/真值源问题）
 */
const checkTokenValues = (ctx, args) => {
  const quiet = args.includes('--quiet');
  const allowStale = args.includes('--allow-stale');

  console.log('[gate:theme] 令牌数值校验（令牌值 == 代言类名产物真实值）');
  console.log('  仓库根    : ' + REPO_ROOT);
  console.log('  cwd       : ' + process.cwd());
  console.log('  真值源    : ' + SPEC_REL);
  console.log('  产物 chunk: ' + ctx.built.files.join(', ') + '（共 ' + ctx.built.files.length + ' 个）');
  console.log('  令牌 暗/亮: ' + Object.keys(ctx.tokens.dark).length + ' / ' + Object.keys(ctx.tokens.light).length);
  console.log('  容差      : rgb ≤ ' + TOL.rgb + '/255，alpha ≤ ' + TOL.alpha);

  // ---------- 前置 1：产物新鲜度（旧产物会让「令牌被改错」看起来没变 → 假绿） ----------
  const fresh = checkFreshness(ctx);
  const fmt = (t) => new Date(t).toLocaleString('zh-CN', { hour12: false });
  console.log('  产物最新  : ' + fmt(fresh.cssTime) + '  (' + fresh.cssFile + ')');
  console.log('  源码最新  : ' + fmt(fresh.srcTime) + '  (' + fresh.srcFile + ')');
  if (fresh.stale) {
    if (allowStale) {
      console.log('  ⚠ 产物早于源码，已按 --allow-stale 放行（结论可能是假绿，自行确认）');
    } else {
      console.error('\n[gate:theme] 构建产物早于源码，令牌数值校验拒绝判定。');
      console.error(`  源码最新 ${fmt(fresh.srcTime)}  →  ${fresh.srcFile}`);
      console.error(`  产物最新 ${fmt(fresh.cssTime)}  →  ${fresh.cssFile}`);
      console.error('  本校验读的是 dist 产物；旧产物会让「令牌被改成错值」看起来仍然一致，这是假绿。');
      console.error('  请先 `npm run build`（或 `npm run gate:theme:values:build`）。');
      return 1;
    }
  }

  // ---------- 前置 2：真值源可读且结构合法 ----------
  let spec;
  try {
    spec = loadTokenValueSpec();
  } catch (e) {
    console.error('\n[gate:theme] 无法加载令牌数值真值源：' + e.message);
    console.error('  真值源缺失/损坏时本校验无法判定，返回 1（无法执行）而不是 0（一致）。');
    return 1;
  }
  console.log('  真值源条目: ' + spec.tokens.length + ' 条');

  /**
   * 不一致明细（每条都带齐「令牌名 / 期望值 / 实际值 / 代言类名」四要素，便于直接定位）
   * @type {Array<{token: string, cls: string, want: string, got: string, note: string}>}
   */
  const problems = [];
  /** 两侧在容差内但不完全相等（高饱和色的解析精度差异），单独记录不算错 */
  /** @type {string[]} */
  const nearRows = [];
  let checked = 0;

  for (const row of spec.tokens) {
    for (const mode of ['dark', 'light']) {
      checked += 1;
      const cls = mode === 'dark' ? row.darkClass : row.lightClass;
      const expectedRaw = mode === 'dark' ? row.expectedDark : row.expectedLight;
      const want = normColor(ctx.tokens[mode][row.token]);
      const expected = normColor(expectedRaw);
      const resolved = resolveClass(ctx, cls, mode);
      const got = resolved === null ? null : normColor(resolved.value);
      const label = `${row.token} [${mode}]`;

      if (ctx.tokens[mode][row.token] === undefined) {
        problems.push({
          token: label,
          cls,
          want: '(tokens.css 缺失该令牌)',
          got: got ?? '(不可解析)',
          note: '令牌在 tokens.css 中不存在，门禁无从比对'
        });
        continue;
      }
      if (got === null) {
        problems.push({
          token: label,
          cls,
          want: want ?? String(ctx.tokens[mode][row.token]),
          got: '(产物中解析不到该代言类名)',
          note: '代言类名不可解析 = 产物过期或类名写错（Tailwind 不产出规则 = 静默失效），判死'
        });
        continue;
      }
      if (want === null) {
        problems.push({
          token: label,
          cls,
          want: '(令牌值无法归一化：' + String(ctx.tokens[mode][row.token]) + ')',
          got,
          note: '令牌取值不是可识别的颜色字面量'
        });
        continue;
      }
      if (expected === null) {
        problems.push({
          token: label,
          cls,
          want,
          got,
          note: '真值源 expected 无法归一化：' + String(expectedRaw)
        });
        continue;
      }

      // 1) 令牌当前值 vs 代言类名产物真实值（本层的主判据）
      if (!near(want, got)) {
        const gap = colorGap(want, got);
        problems.push({
          token: label,
          cls,
          want,
          got,
          note: `令牌值与代言类名产物真实值不一致（rgb 最大通道差 ${gap.rgb}，alpha 差 ${gap.alpha.toFixed(3)}，容差 rgb≤${TOL.rgb}/alpha≤${TOL.alpha}）`
        });
        continue;
      }
      if (want !== got) {
        const gap = colorGap(want, got);
        nearRows.push(`${label}  ${want} ≈ ${got}  (rgb 差 ${gap.rgb}，alpha 差 ${gap.alpha.toFixed(3)}，代言 ${cls}，在容差内)`);
      }

      // 2) 产物真实值 vs 真值源 expected（防止真值源或产物被悄悄改动后「共同漂移」）
      if (!near(expected, got)) {
        const gap = colorGap(expected, got);
        problems.push({
          token: label,
          cls,
          want: expected,
          got,
          note: `真值源 expected 与产物真实值不一致（rgb 最大通道差 ${gap.rgb}，alpha 差 ${gap.alpha.toFixed(3)}）；要么产物/调色板变了，要么真值源被改，二者必须一致`
        });
      }
    }
  }

  if (!quiet && nearRows.length > 0) {
    console.log('\n≈ 以下 ' + nearRows.length + ' 项在容差内（解析精度差异，不是漂移）：');
    for (const r of nearRows) console.log('    ' + r);
  }

  if (problems.length > 0) {
    console.log('\n✗ 令牌数值不一致：' + problems.length + ' 处。格式：令牌名 / 期望值 / 实际值 / 代言类名');
    for (const p of problems) {
      console.log('  ✗ ' + p.token);
      console.log('      令牌名  : ' + p.token);
      console.log('      期望值  : ' + p.want);
      console.log('      实际值  : ' + p.got);
      console.log('      代言类名: ' + p.cls);
      console.log('      说明    : ' + p.note);
    }
    console.log('\n== 结论：令牌数值校验未通过（' + problems.length + ' / ' + checked + ' 处不一致） ==');
    return 2;
  }

  console.log('\n✓ 全部 ' + spec.tokens.length + ' 条令牌（' + checked + ' 侧）与代言类名产物真实值一致');
  console.log('== 结论：令牌数值校验通过 ==');
  return 0;
};

/**
 * 完整检查单个文件：第 1 层 + 第 2/3 层（与基线比较）。
 * @param {ReturnType<typeof loadThemeContext>} ctx 当前解析上下文
 * @param {ReturnType<typeof loadThemeContext>} baseCtx 基线解析上下文
 * @param {string} relPath 相对仓库根路径
 * @param {string} base git 基线 ref
 * @param {boolean} staticOnly 只跑第 1 层
 * @returns {{problems: string[], drift: number, notes: string[]}} 结果
 */
/**
 * ===== 第 5 层：残余存量基线（约束而非清零目标）=====
 *
 * 背景（2026-10-23 拍板）：无法等价迁移的颜色残余视为**存量基线**，不再以清零为验收目标。
 * 但「不清零」不等于「可以随便涨」——新代码把颜色写死会让令牌化持续腐烂。
 * 因此把基线固化成可执行约束：
 *   - 当前残余 > 基线 → 红（本次改动新增了未令牌化颜色，必须令牌化或显式说明）
 *   - 当前残余 < 基线 → 绿，并提示可下调基线（收敛是好事，但要显式登记，避免下次「莫名变绿」）
 * 口径：按「明暗两态各自生效的非令牌颜色项」计数（复用等价门禁的解析与覆盖模型），
 * 与历史 census 的「原子出现次数」口径不同，两者数字不可混用比较。
 */
const RESIDUAL_REL = 'frontend/scripts/theme-spec/residual-baseline.json';
const RESIDUAL_FILE = path.join(__dirname, 'theme-spec', 'residual-baseline.json');

/** 残余普查要扫的源码文件：模板、脚本、样式块里的颜色都算。 */
const listResidualFiles = (dir) => {
  /** @type {string[]} */
  const out = [];
  const walk = (d) => {
    for (const entry of fs.readdirSync(d, { withFileTypes: true })) {
      const p = path.join(d, entry.name);
      if (entry.isDirectory()) walk(p);
      else if (entry.isFile() && /\.(vue|ts|css)$/.test(entry.name)) out.push(p);
    }
  };
  walk(dir);
  return out.sort();
};

/**
 * 统计当前残余：非令牌颜色项按明暗两态各计一次。
 * @param {ReturnType<typeof loadThemeContext>} ctx
 */
const collectResidual = (ctx) => {
  /** @type {Record<string, {dark: number, light: number}>} */
  const files = {};
  /** @type {Array<{file: string, cls: string, reason: string}>} */
  const unresolvedPalette = [];
  let dark = 0;
  let light = 0;
  for (const abs of listResidualFiles(SRC_ROOT)) {
    const rel = path.relative(REPO_ROOT, abs).split(path.sep).join('/');
    const g = groupsOf(ctx, fs.readFileSync(abs, 'utf8'));
    for (const it of g.unresolvedPalette) {
      unresolvedPalette.push({ file: rel, cls: it.cls, reason: it.reason });
    }
    const d = g.dark.filter((e) => !e.token).length;
    const l = g.light.filter((e) => !e.token).length;
    if (d > 0 || l > 0) files[rel] = { dark: d, light: l };
    dark += d;
    light += l;
  }
  return { dark, light, total: dark + light, files, unresolvedPalette };
};

/**
 * 残余基线校验 / 更新。
 * @param {ReturnType<typeof loadThemeContext>} ctx
 * @param {string[]} args
 * @returns {number} 退出码
 */
const checkResidual = (ctx, args) => {
  const allowStale = args.includes('--allow-stale');
  const fresh = checkFreshness(ctx);
  if (fresh.stale && !allowStale) {
    console.error('[gate:theme:residual] 构建产物早于源码，拒绝判定（先 npm run build）。');
    return 1;
  }
  const now = collectResidual(ctx);

  // 先打印读数（即使随后要拒绝，也要让人看到数字，便于对账），再判准入。
  if (fs.existsSync(RESIDUAL_FILE)) {
    const basePeek = JSON.parse(fs.readFileSync(RESIDUAL_FILE, 'utf8'));
    console.log('[gate:theme:residual] 无法等价迁移的颜色残余（存量基线）');
    console.log(`  基线 : total=${basePeek.total}（dark=${basePeek.dark} / light=${basePeek.light}，${basePeek.updatedAt}）`);
    console.log(`  当前 : total=${now.total}（dark=${now.dark} / light=${now.light}）`);
  }

  // 准入闸门（G-7）：只要有「形如调色板类却解析不到」的类，残余统计本身就是失明的，
  // 这时写基线等于把读数错误固化成「合规」；连只读判定也不许绿——否则「残余不涨」会被当成验收依据。
  if (now.unresolvedPalette.length > 0) {
    console.error(`\n[gate:theme:residual] 拒绝判定/写基线：${now.unresolvedPalette.length} 处调色板类解析不到（统计会失明）`);
    for (const it of now.unresolvedPalette.slice(0, 40)) {
      console.error(`  ✗ ${it.file} · ${it.cls} —— ${it.reason}`);
    }
    if (now.unresolvedPalette.length > 40) {
      console.error(`  … 其余 ${now.unresolvedPalette.length - 40} 处省略`);
    }
    console.error('  先修好解析（如 oklch hue=none）或改对类名，再执行 --update-residual。');
    return 1;
  }

  if (args.includes('--update-residual')) {
    const payload = {
      note: '无法等价迁移的颜色残余存量基线。只允许「不得上涨」；下跌时用 --update-residual 显式下调。',
      caliber: '按「明暗两态各自生效的非令牌颜色项」计数（复用等价门禁覆盖模型），与 census 的原子计数口径不同。',
      updatedAt: new Date().toISOString().slice(0, 10),
      total: now.total,
      dark: now.dark,
      light: now.light,
      files: now.files
    };
    fs.writeFileSync(RESIDUAL_FILE, JSON.stringify(payload, null, 2) + '\n');
    console.log(`[gate:theme:residual] 已写入基线：${RESIDUAL_REL}（total=${now.total}, dark=${now.dark}, light=${now.light}）`);
    return 0;
  }

  if (!fs.existsSync(RESIDUAL_FILE)) {
    console.error(`[gate:theme:residual] 基线不存在：${RESIDUAL_REL}`);
    console.error('  首次建立基线请执行：node scripts/check-theme-equivalence.mjs --update-residual');
    return 1;
  }
  const base = JSON.parse(fs.readFileSync(RESIDUAL_FILE, 'utf8'));
  console.log('[gate:theme:residual] 无法等价迁移的颜色残余（存量基线）');
  console.log(`  基线 : total=${base.total}（dark=${base.dark} / light=${base.light}，${base.updatedAt}）`);
  console.log(`  当前 : total=${now.total}（dark=${now.dark} / light=${now.light}）`);
  if (now.total > base.total) {
    const deltas = [];
    for (const [rel, v] of Object.entries(now.files)) {
      const b = (base.files && base.files[rel]) || { dark: 0, light: 0 };
      const dd = v.dark - b.dark;
      const dl = v.light - b.light;
      if (dd > 0 || dl > 0) deltas.push(`  ${rel}  +dark ${dd} / +light ${dl}`);
    }
    console.error(`\n✗ 残余相对基线上涨 ${now.total - base.total} 项：`);
    for (const d of deltas) console.error(d);
    if (deltas.length === 0) {
      console.error('  （没有单文件涨幅：说明基线文件的 total 与各文件明细不自洽，多半是被人手改过 —— 请用 --update-residual 重写）');
    }
    console.error('  新增颜色必须令牌化，或在评审中显式说明为何无法等价迁移；');
    console.error('  确认属于合理的存量扩张后，用 --update-residual 显式上调基线（不要偷偷改）。');
    return 2;
  }
  if (now.total < base.total) {
    console.log(`\n✓ 未超基线，且已下降 ${base.total - now.total} 项；收敛值得登记：`);
    console.log('  node scripts/check-theme-equivalence.mjs --update-residual');
    return 0;
  }
  console.log('\n== 结论：残余与存量基线一致（本批次不以清零为目标） ==');
  return 0;
};

/**
 * 逐原子（类名）结构化差异：把「旧侧有、新侧无」与「新侧有、旧侧无」的颜色项按 prop+state 配对。
 *
 * <p>为什么按类名而不是按色值配对：预期变色清单要回答的是「哪一行哪个类被换成了哪个类」，
 * 色值只是附加信息；按色值配对在两档颜色恰好相等时会给出模棱两可的对应关系。</p>
 *
 * @param {Array<{prop: string, value: string, cls: string, state?: string}>} A 旧侧颜色项
 * @param {Array<{prop: string, value: string, cls: string, state?: string}>} B 新侧颜色项
 * @returns {Array<{prop: string, state: string, oldCls: string|null, oldValue: string|null, newCls: string|null, newValue: string|null}>} 原子差异
 */
const atomColorDiff = (A, B) => {
  const sig = (e) => `${e.prop}|${e.state ?? ''}|${e.cls}`;
  const pool = [...B];
  const removed = [];
  for (const a of A) {
    const i = pool.findIndex((b) => sig(b) === sig(a));
    if (i >= 0) pool.splice(i, 1);
    else removed.push(a);
  }
  const added = pool;
  const out = [];
  const used = new Set();
  for (const a of removed) {
    const i = added.findIndex((b, idx) => !used.has(idx) && b.prop === a.prop && (b.state ?? '') === (a.state ?? ''));
    if (i >= 0) {
      used.add(i);
      out.push({ prop: a.prop, state: a.state ?? '', oldCls: a.cls, oldValue: a.value, newCls: added[i].cls, newValue: added[i].value });
    } else {
      out.push({ prop: a.prop, state: a.state ?? '', oldCls: a.cls, oldValue: a.value, newCls: null, newValue: null });
    }
  }
  added.forEach((b, idx) => {
    if (used.has(idx)) return;
    out.push({ prop: b.prop, state: b.state ?? '', oldCls: null, oldValue: null, newCls: b.cls, newValue: b.value });
  });
  return out;
};

/**
 * 在源码里定位某个类名首次出现的行号（1 基）。
 * @param {string} src 源码
 * @param {string|null} cls 类名
 * @returns {number} 行号；找不到返回 0
 */
const lineOfClass = (src, cls) => {
  if (!cls) return 0;
  const lines = String(src).split(/\r?\n/);
  for (let i = 0; i < lines.length; i += 1) if (lines[i].includes(cls)) return i + 1;
  return 0;
};

const checkFile = (ctx, baseCtx, relPath, base, staticOnly, jsonOut = false) => {
  const staticProblems = staticCheck(ctx, relPath);
  const problems = [...staticProblems];
  const notes = [];
  if (staticOnly) return { problems, staticProblems, driftProblems: [], drift: problems.length, notes };

  const abs = path.join(REPO_ROOT, relPath);
  if (!fs.existsSync(abs)) {
    // 工作树里没有这个文件（被合并掉了）。逐文件比对无从谈起，先记 1 处漂移；
    // 若它属于某条声明过的移动配对，聚合判定会把「内容搬走了」和「内容丢了」区分开。
    return { problems, staticProblems, driftProblems: [`（工作树中不存在该文件）`], drift: problems.length + 1, notes, removed: true };
  }
  const nextSrc = fs.readFileSync(abs, 'utf8');
  const prevSrc = readBaseFile(relPath, base);
  if (prevSrc === null) {
    notes.push(`基线 ${base} 中无此文件（新增文件，跳过等价性比较，仅做静态检查）`);
    return { problems, staticProblems, driftProblems: [], drift: problems.length, notes, newFile: true };
  }
  if (prevSrc === nextSrc) {
    notes.push('与基线逐字节相同');
    return { problems, staticProblems, driftProblems: [], drift: problems.length, notes };
  }

  if (process.env.GATE_DEBUG) {
    console.error('RENAMES=', JSON.stringify(RENAMES), 'baseTokensHasFaint=', baseCtx.tokens['--lx-text-faint'] ?? '(none)', 'hasDisabled=', baseCtx.tokens['--lx-text-disabled'] ?? '(none)');
  }
  const A = groupsOf(baseCtx, applyRenames(prevSrc));
  /**
   * 工作树侧**也必须过同一份改名台账**。
   *
   * <p>只在基线侧改名会制造一个永久性假红：台账里 `text-[10px] → text-lx-fs-xs` 这类「同值换名」
   * 一旦登记，任何**被碰过一行**的文件，其中还没换名的 `text-[10px]` 在基线侧被改写、工作树侧没有，
   * 于是报「少了 1x text-lx-fs-xs / 多了 1x text-[10px]」—— 与本次改动毫无关系，而且永远消不掉
   * （2026-11-21 实测：只把一个写错的类名改对，PacksTab 多出 4 条、PluginHarnessPanel 多出 8 条幻影）。
   * 两侧同改后，这类「同值换名」在比对里彻底隐形，而真实取值变化照旧由颜色分组判据抓。</p>
   */
  const B = groupsOf(ctx, applyRenames(nextSrc));
  if (process.env.GATE_DEBUG) {
    console.error('SIDE', relPath, 'A.rawDark=', JSON.stringify(A.rawDark.slice(0, 6)), 'B.rawDark=', JSON.stringify(B.rawDark.slice(0, 6)), 'A.dark=', A.dark.length, 'B.dark=', B.dark.length);
  }
  notes.push('三元计数 旧=' + JSON.stringify(A.counters) + ' 新=' + JSON.stringify(B.counters));

  const driftProblems = [
    ...compareColorGroups('dark', A.dark, B.dark),
    ...compareColorGroups('light', A.light, B.light),
    ...compareNeutral(A.neutral, B.neutral),
    ...compareRaw(A.rawDark, B.rawDark),
    ...compareRaw(A.rawLight, B.rawLight)
  ];
  /**
   * 预期变色清单（只给 --json 用）：按类名配对出的原子差异 + 源码行号。
   *
   * <p>行号以**当前工作树源码**为准（清单的读者是「将要实施替换的人」，他要找的是现在的代码）；
   * 旧类名若在当前源码里已不存在，行号记 0 并在 CSV 里显式标注，不编造。</p>
   */
  const inventory = jsonOut
    ? atomColorDiff([...A.dark, ...A.light], [...B.dark, ...B.light]).map((d) => ({
      file: relPath,
      line: lineOfClass(nextSrc, d.newCls) || lineOfClass(prevSrc, d.oldCls),
      prop: d.prop,
      state: d.state,
      oldClass: d.oldCls,
      oldValue: d.oldValue,
      newClass: d.newCls,
      newValue: d.newValue,
    }))
    : [];
  return { problems: [...problems, ...driftProblems], staticProblems, driftProblems, drift: problems.length + driftProblems.length, notes, inventory };
};

/**
 * 门禁自检：用构造出来的源码串验证「能红也能绿」。
 * 门禁脚本自身写错 → 永远绿 → 是最坏的情况，所以必须自检。
 * @param {ReturnType<typeof loadThemeContext>} ctx 解析上下文
 * @returns {number} 0 = PASS，1 = FAIL
 */
const selftest = (ctx) => {
  let bad = 0;
  /**
   * @param {string} label 用例名
   * @param {boolean} ok 是否通过
   * @param {string} extra 附注
   */
  const check = (label, ok, extra = '') => {
    console.log((ok ? 'OK  ' : 'FAIL') + '  ' + label + (extra ? '  ' + extra : ''));
    if (!ok) bad += 1;
  };

  console.log('容差 RGB≤' + TOL.rgb + ' alpha≤' + TOL.alpha);

  // ---- G-7：oklch hue=none（灰阶整族计量失明的根因）----
  // Tailwind v4 的灰阶全用 `oklch(98.5% 0 none)` 形式（彩度 0 ⇒ 色相角无意义，规范允许 none）。
  // 旧正则只认 `([\d.]+)`，遇到 none 整条匹配失败 ⇒ normalizeColor=null ⇒ 类被丢进 raw
  // ⇒ 永不进 colors ⇒ residual 少算整族（实测 41 项）。这条用例把精确值钉死。
  check(
    'oklch hue=none 解析为 #fafafa（zinc-50 的真实取值）',
    normalizeColor('oklch(98.5% 0 none)') === '#fafafa',
    String(normalizeColor('oklch(98.5% 0 none)'))
  );
  check(
    'oklch hue=none 与 hue=0 结果一致（C=0 时色相无意义）',
    normalizeColor('oklch(98.5% 0 none)') === normalizeColor('oklch(98.5% 0 0)'),
    `${normalizeColor('oklch(98.5% 0 none)')} vs ${normalizeColor('oklch(98.5% 0 0)')}`
  );
  check(
    'oklch 仍在其它色相下正常解析（回归：不得因放宽正则而错算彩度色）',
    normalizeColor('oklch(64.5% 0.246 16.439)') !== null
      && normalizeColor('oklch(64.5% 0.246 16.439)') !== normalizeColor('oklch(64.5% 0.246 120)'),
    String(normalizeColor('oklch(64.5% 0.246 16.439)'))
  );

  // ---- G-7 护栏：unresolvedPalette ----
  const gUnres = groupsOf(ctx, "const c = 'bg-zinc-999 text-zinc-100'");
  check(
    '不存在的调色板类 → unresolvedPalette 报出（变异守卫生效）',
    gUnres.unresolvedPalette.length === 1 && gUnres.unresolvedPalette[0].base === 'bg-zinc-999',
    JSON.stringify(gUnres.unresolvedPalette.map((x) => x.cls))
  );
  const gClean = groupsOf(ctx, "const c = 'bg-[#151b26] text-lx-faint text-xs bg-zinc-100'");
  check(
    'arbitrary 值 / 令牌类 / 非颜色类 → 不进 unresolvedPalette（不假红）',
    gClean.unresolvedPalette.length === 0,
    JSON.stringify(gClean.unresolvedPalette.map((x) => x.cls))
  );
  const gApply = groupsOf(ctx, '.x{ @apply bg-sky-400; }');
  check(
    '@apply 里的类名 → 不进 unresolvedPalette（@apply 不生成工具类，属正常）',
    gApply.unresolvedPalette.length === 0,
    JSON.stringify(gApply.unresolvedPalette.map((x) => x.cls))
  );

  const before = "const c = isDark ? 'text-zinc-400' : 'text-gray-500'";
  const same = "const c = isDark ? 'text-zinc-400' : 'text-gray-500'";
  const moved = "const c = isDark ? 'text-lx-primary' : 'text-gray-500'";

  // 绿：完全没改
  const g0 = groupsOf(ctx, before);
  const g0b = groupsOf(ctx, same);
  check(
    '未改动 → 零漂移',
    [compareColorGroups('dark', g0.dark, g0b.dark), compareColorGroups('light', g0.light, g0b.light), compareRaw(g0.raw, g0b.raw)].every((x) => x.length === 0)
  );

  // 红：令牌替换后取值不等
  const g1 = groupsOf(ctx, moved);
  check('不等值令牌替换 → 报漂移', compareColorGroups('dark', g0.dark, g1.dark).length > 0, JSON.stringify(compareColorGroups('dark', g0.dark, g1.dark)));

  // 红：令牌名写错 → 静默失效
  const g2 = groupsOf(ctx, "const c = isDark ? 'text-lx-nope' : 'text-gray-500'");
  check('写错令牌名 → 报不可解析', g2.unknown.length === 1, JSON.stringify(g2.unknown));

  // ---- 非颜色令牌类（字号）不得被误判成写错令牌名（2026-10-30 新增，字号令牌化 S2）----
  // 字号类解析不出颜色是设计使然；豁免必须收窄到「text-lx-fs- 前缀 + 桥能反查到真实令牌 +
  // tokens.css 真有定义」，否则这条豁免会变成「任何 text-lx-* 拼错都绿」的假绿通道。
  check('字号令牌类 → 不算写错令牌名', isNonColorTokenClass(ctx, 'text-lx-fs-sm') === true);
  check('字号令牌类带变体前缀也能识别', isNonColorTokenClass(ctx, 'hover:text-lx-fs-sm') === true);
  check('字号档位写错 → 仍报不可解析', isNonColorTokenClass(ctx, 'text-lx-fs-smm') === false);
  check('颜色令牌类不被这条豁免吞掉', isNonColorTokenClass(ctx, 'text-lx-primary') === false);

  // ---- C1-1 集成断言：豁免必须真的接在过滤这一步上（守卫被摘 ⇒ 这里立刻变红）----
  // 只断言 isNonColorTokenClass 是不够的：把它从 staticCheck 的过滤链里摘掉，或让 filterUnknown
  // 退化成 return unknown，判据本身仍然正确，问题却会照旧误报。所以这里断的是「过滤后的结果」。
  const filtered = filterUnknown(ctx, ['text-lx-fs-sm', 'text-lx-fs-smm']);
  check(
    'filterUnknown 只放行真令牌、留下拼错档位',
    filtered.length === 1 && filtered[0] === 'text-lx-fs-smm',
    JSON.stringify(filtered)
  );
  // 更强一档：直接喂合成源码给静态层本体，断言问题条数与内容（这条连「staticCheck 里漏掉过滤」也抓得住）
  const ghostProblems = staticProblems(ctx, "const c = 'text-lx-fs-sm text-lx-fs-smm'");
  check(
    '静态层只对拼错档位报 problem（豁免已接入 staticCheck 本体）',
    ghostProblems.length === 1 && ghostProblems[0].includes('text-lx-fs-smm'),
    JSON.stringify(ghostProblems)
  );

  // ---- C1-2 判据后半段断言：桥里有键、tokens.css 里没定义 ⇒ 必须不放行 ----
  // 少了这条，把后半段削成「只要桥里有键就 true」也能全绿（评审 §2c 实测）。
  const ghostCtx = { themeMap: new Map([['text-lx-ghost', 'lx-ghost']]), tokens: { dark: {}, light: {} } };
  check('桥里有键但 tokens.css 无定义 → 不放行', isNonColorTokenClass(ghostCtx, 'text-lx-ghost') === false);
  // ⚠️ C2(a) 收窄后，上一条已被前缀检查先拦下（`text-lx-ghost` 不以 `text-lx-fs-` 开头），
  // 单靠它测不到「判据后半段」。所以补一条**前缀合格**的同构用例：桥里有键、tokens.css 无定义。
  const ghostFsCtx = { themeMap: new Map([['text-lx-fs-ghost', 'lx-ghost']]), tokens: { dark: {}, light: {} } };
  check('字号前缀合格但 tokens.css 无定义 → 不放行', isNonColorTokenClass(ghostFsCtx, 'text-lx-fs-ghost') === false);

  // ---- C2(a) 豁免面收窄：形态类不再被**字号**豁免吞掉（此前靠「类名恰等于桥键名」的巧合命中）----
  check('形态类 shadow-lx-1 不被字号豁免吞掉', isNonColorTokenClass(ctx, 'shadow-lx-1') === false);

  // ---- 形态令牌类（阴影 / 模糊）不得被误判成写错令牌名（2026-11-09 新增）----
  // 实测来由：TokenAuditPanel.vue 的 shadow-lx-3 三要素齐全却被报红（假红）。
  // 判据与字号同构：前缀合格 + 桥能反查 + tokens.css 真有定义，三条缺一不可。
  check('形态令牌类 → 不算写错令牌名', isShapeTokenClass(ctx, 'shadow-lx-3') === true);
  check('形态令牌类带变体前缀也能识别', isShapeTokenClass(ctx, 'dark:shadow-lx-3') === true);
  check('模糊形态令牌类同样放行', isShapeTokenClass(ctx, 'blur-lx-panel') === true);
  check('形态档位写错 → 仍报不可解析', isShapeTokenClass(ctx, 'shadow-lx-9') === false);
  check('颜色令牌类不被形态豁免吞掉', isShapeTokenClass(ctx, 'text-lx-primary') === false);
  // 判据后半段：桥里有键、tokens.css 无定义 ⇒ 必须不放行（少了这条，削掉后半段也能全绿）
  const ghostShapeCtx = { themeMap: new Map([['shadow-lx-ghost', 'lx-ghost']]), tokens: { dark: {}, light: {} } };
  check('形态前缀合格但 tokens.css 无定义 → 不放行', isShapeTokenClass(ghostShapeCtx, 'shadow-lx-ghost') === false);
  // 集成断言：豁免必须真的接在过滤这一步上（守卫被摘 ⇒ 这里立刻变红）
  const filteredShape = filterUnknown(ctx, ['shadow-lx-3', 'shadow-lx-9']);
  check(
    'filterUnknown 只放行真形态令牌、留下写错档位',
    filteredShape.length === 1 && filteredShape[0] === 'shadow-lx-9',
    JSON.stringify(filteredShape)
  );
  const shapeProblems = staticProblems(ctx, "const c = 'shadow-lx-3 shadow-lx-9'");
  check(
    '静态层只对写错的形态档位报 problem（豁免已接入 staticCheck 本体）',
    shapeProblems.length === 1 && shapeProblems[0].includes('shadow-lx-9'),
    JSON.stringify(shapeProblems)
  );

  // ---- 复合家族（divide / from / to / via / ring）不得被误判成写错令牌名（2026-11-22 新增）----
  // 实测来由：`gate:theme:static` 报 23 处，逐条回查产物 CSS 全部真实生成，属解析器盲区。
  check('复合家族令牌类 → 不算写错令牌名', isCompoundColorTokenClass(ctx, 'divide-lx-border-subtle') === true);
  check('复合家族带透明度修饰也放行', isCompoundColorTokenClass(ctx, 'ring-lx-accent/30') === true);
  check('复合家族带变体前缀也放行', isCompoundColorTokenClass(ctx, 'dark:hover:to-lx-info') === true);
  check('复合家族令牌名写错 → 仍报红', isCompoundColorTokenClass(ctx, 'divide-lx-border-subtle2') === false);
  check('普通颜色令牌类不被复合豁免吞掉', isCompoundColorTokenClass(ctx, 'text-lx-primary') === false);
  const ghostCompoundCtx = { themeMap: new Map([['color-lx-ghost', 'lx-ghost']]), tokens: { dark: {}, light: {} } };
  check('复合前缀合格但 tokens.css 无定义 → 不放行', isCompoundColorTokenClass(ghostCompoundCtx, 'divide-lx-ghost') === false);
  const filteredCompound = filterUnknown(ctx, ['divide-lx-border-subtle', 'divide-lx-border-subtle2']);
  check('filterUnknown 只放行真复合令牌、留下写错令牌名',
    filteredCompound.length === 1 && filteredCompound[0] === 'divide-lx-border-subtle2', JSON.stringify(filteredCompound));
  const compoundProblems = staticProblems(ctx, "const c = 'divide-lx-border-subtle divide-lx-border-subtle2'");
  check('静态层只对写错的复合令牌报 problem（豁免已接入 staticCheck 本体）',
    compoundProblems.length === 1 && compoundProblems[0].includes('divide-lx-border-subtle2'), JSON.stringify(compoundProblems));

  // 红：非颜色类改动也要报
  const g3 = groupsOf(ctx, "const c = 'flex mb-2.5'");
  const g4 = groupsOf(ctx, "const c = 'flex mb-3'");
  check('非颜色类改动 → 报字面量差异', compareRaw(g3.raw, g4.raw).length > 0, JSON.stringify(compareRaw(g3.raw, g4.raw)));

  // alpha 差异必须能抓到（不能因为只看 RGB 就放过半透明变化）
    // ---- dark: 变体通道（2026-10-21 新增）----
  // 历史盲区：变体类（dark:/hover:/focus:）根本进不了候选集，删掉一个 dark:text-zinc-400 也判「等价」。
  // 下面 5 条锁死新模型：折叠成令牌类必须绿，删/改变体必须红，近色不得被容差放过。
  const eqPair = (a, b) => {
    const ga = groupsOf(ctx, a);
    const gb = groupsOf(ctx, b);
    return [
      compareColorGroups('dark', ga.dark, gb.dark),
      compareColorGroups('light', ga.light, gb.light),
      compareRaw(ga.raw, gb.raw)
    ].every((x) => x.length === 0);
  };
  check('dark: 通道折叠成令牌类 → 判等绿', eqPair("const c = 'text-gray-500 dark:text-zinc-400'", "const c = 'text-lx-muted'"));
  check('删掉 dark: 变体 → 必红', !eqPair("const c = 'text-gray-500 dark:text-zinc-400'", "const c = 'text-gray-500'"));
  check('dark: 变体改值 → 必红', !eqPair("const c = 'text-gray-500 dark:text-zinc-400'", "const c = 'text-gray-500 dark:text-zinc-500'"));
  check('状态变体 hover: 改值 → 必红', !eqPair("const c = 'hover:bg-black/5'", "const c = 'hover:bg-black/10'"));
  // 近色严格不等：`text-zinc-400`(#9f9fa9) 与 `text-gray-400`(#99a1af) 实测最大通道差 Δ=6/255，
  // 两者都**仍在产物里**（未随迁移消失：gray 调色板仍被 @theme 发射）。这一对证明「产物 vs 产物」
  // 比较是**严格相等**、不会被 8/255 的令牌容差放过——否则 Δ≤8 的近色会被当成没改。
  check('近色不得被容差放过（text-zinc-400 vs text-gray-400，实测 Δ=6/255，均在产物）',
    !eqPair("const c = 'text-zinc-400'", "const c = 'text-gray-400'"));

  // ---- 超长字面量（>400 字符）里的类必须可见（2026-10-27 修门禁根因，裁决 D2）----
  // 历史盲区：`LITERAL_RE` 上限曾是 {1,400}，而 `SpecularButton.vue:276` 是 632 字符的单引号类串，
  // 该行命中 0 次 ⇒ 里面的 `border-gray-200` 对门禁完全不可见（变异 M5 逃逸，改档也抓不到）。
  // 修法是放宽上限（不是拆生产代码的字面量）。这条用例把结论钉死：上限一旦被改回 <632 它立刻变红。
  const longPad = 'tracking-wide '.repeat(40).trim();
  const longCase = "const c = 'border-gray-200 " + longPad + "'";
  const gLong = groupsOf(ctx, longCase);
  check(
    '超长字面量（>' + 400 + ' 字符）内的灰阶类必须被解析出来',
    longCase.length > 400 && gLong.light.length === 1 && gLong.light[0].cls === 'border-gray-200',
    'literalLen=' + longCase.length + ' light=' + JSON.stringify(gLong.light.map((e) => [e.cls, e.value]))
  );

  // ---- 台账替换的「档位边界」（2026-10-27 补，灰阶第 1 档暴露的缺陷）----
  // applyRenames 原用 split(from).join(to)（无边界）：登记 gray-50 会把基线里的 gray-500
  // 一起改成 zinc-500，与工作树仍是 gray-500 的行对不上 ⇒ 第 1 档在 16 个文件里报 92 处伪红。
  // 这两条把「不吞更长档位」与「仍命中本档（含 /alpha 后缀）」一起钉死。
  // 用例不能耦合「会持续增长的全局台账」：下面两条用**合成台账**（只含 gray-50 → zinc-50）验证
  // 档位边界与 /alpha 后缀命中，与真实 RENAMES 里登记了多少档无关。否则每加一条台账
  // （如本批登记 gray-500）都会让「gray-500 必须原样」的前提失效，废掉一条用例。
  const synthRenames = [{ from: 'gray-50', to: 'zinc-50' }];
  check(
    '台账替换不吞更长档位（合成台账：gray-50 不得命中 gray-500）',
    applyRenamesWith("'text-gray-500 border-gray-500/20'", synthRenames) === "'text-gray-500 border-gray-500/20'",
    applyRenamesWith("'text-gray-500 border-gray-500/20'", synthRenames)
  );
  check(
    '台账替换仍命中本档（合成台账：含 /alpha 后缀与词尾）',
    applyRenamesWith("'bg-gray-50/70 text-gray-50'", synthRenames) === "'bg-zinc-50/70 text-zinc-50'",
    applyRenamesWith("'bg-gray-50/70 text-gray-50'", synthRenames)
  );
  // 真实台账下 gray-500 有自己的条目 ⇒ 应被正确改写为 zinc-500（这是迁移后的真实事实）。
  // 守卫：仅当台账确实登记了 gray-500 时才断言，避免将来撤销该档时误红。
  const hasGray500 = RENAMES.some((r) => r.from === 'gray-500');
  check(
    '真实台账下 gray-500 被自己的条目正确改写为 zinc-500',
    !hasGray500 || applyRenames("'text-gray-500 border-gray-500/20'") === "'text-zinc-500 border-zinc-500/20'",
    applyRenames("'text-gray-500 border-gray-500/20'")
  );

  // ---------- G-1：声明式「文件移动配对」（拆分/合并的账不平豁免） ----------
  // 背景事故：把 Sidebar.vue 的 397 行模板搬进两个新组件后，逐文件账不平 ⇒ 全量门禁 172 处假红，
  // 而三文件类名合计 564 == HEAD 的 564、零真实颜色变化。新能力只在「聚合多重集完全相等」时豁免，
  // 判据仍复用 compareColorGroups/compareNeutral/compareRaw（一个字都没放宽）。
  //
  // 注意 fixture 必须「整块搬」：一个元素的基础色与它的 `dark:` 覆盖**必须一起搬**，
  // 否则暗侧语义真的变了（下面最后一条用例专门锁这个——门禁在这种情形下必须红，不许豁免）。
  const splitBase = "const a = 'flex mb-2.5 text-zinc-600 dark:text-zinc-400 border-zinc-200 dark:border-zinc-800';";
  const splitFrom = "const a = 'flex mb-2.5';";
  const splitToTree = "const c = 'text-zinc-600 dark:text-zinc-400';";
  const splitToFooter = "const d = 'border-zinc-200 dark:border-zinc-800';";
  const s1Declared = compareMoveAggregate(ctx, ctx, {
    baseSources: [splitBase],
    workSources: [splitFrom, splitToTree, splitToFooter],
  });
  check(
    'S1 声明式拆分搬走 → 聚合多重集相等，豁免（零问题）',
    s1Declared.problems.length === 0,
    JSON.stringify(s1Declared.problems) + ' 聚合类名 ' + s1Declared.countBase + ' == ' + s1Declared.countWork
  );
  const s1Undeclared = compareMoveAggregate(ctx, ctx, { baseSources: [splitBase], workSources: [splitFrom] });
  check(
    'S1 反证：没有声明（只比 from 单个文件）→ 必红',
    s1Undeclared.problems.length > 0,
    JSON.stringify(s1Undeclared.problems.slice(0, 3))
  );
  const s2WrongTier = compareMoveAggregate(ctx, ctx, {
    baseSources: [splitBase],
    workSources: [splitFrom, "const c = 'text-zinc-500 dark:text-zinc-400';", splitToFooter],
  });
  check(
    'S2 拆分时顺手改错一档（text-zinc-600→text-zinc-500；等价于事故里的 gray-600→gray-500）→ 有声明也必须红',
    s2WrongTier.problems.length > 0,
    JSON.stringify(s2WrongTier.problems.slice(0, 3))
  );
  const s3ExtraColor = compareMoveAggregate(ctx, ctx, {
    baseSources: [splitBase],
    workSources: [splitFrom, splitToTree, "const d = 'border-zinc-200 dark:border-zinc-800 text-sky-500';"],
  });
  check(
    'S3 to 侧凭空多一个颜色类 → 有声明也必须红（不吞新增）',
    s3ExtraColor.problems.length > 0,
    JSON.stringify(s3ExtraColor.problems.slice(0, 3))
  );
  const s4SplitPairApart = compareMoveAggregate(ctx, ctx, {
    baseSources: [splitBase],
    workSources: [splitFrom, "const c = 'text-gray-600';", "const d = 'dark:text-zinc-400 border-zinc-200 dark:border-zinc-800';"],
  });
  check(
    'S4 拆散「基础色 + dark: 覆盖」这一对（把暗侧覆盖留在原地）→ 有声明也必须红',
    s4SplitPairApart.problems.length > 0,
    JSON.stringify(s4SplitPairApart.problems.slice(0, 3))
  );

  // 声明清单自身的校验（写错声明 = 把豁免权扔进黑洞，必须报错）
  const okMove = { id: 'm1', from: ['a.vue'], to: ['b.vue'], reason: '拆分', authorizedBy: 'summit' };
  check('声明校验：合法声明 → 零错误', validateMoveSpec({ moves: [okMove] }).length === 0, JSON.stringify(validateMoveSpec({ moves: [okMove] })));
  check(
    '声明校验：id 重复 → 报错',
    validateMoveSpec({ moves: [okMove, { ...okMove }] }).length > 0,
    JSON.stringify(validateMoveSpec({ moves: [okMove, { ...okMove }] }))
  );
  check(
    '声明校验：from 与 to 有交集 → 报错',
    validateMoveSpec({ moves: [{ ...okMove, to: ['a.vue'] }] }).length > 0,
    JSON.stringify(validateMoveSpec({ moves: [{ ...okMove, to: ['a.vue'] }] }))
  );
  check(
    '声明校验：缺 reason / authorizedBy → 至少两条错误',
    validateMoveSpec({ moves: [{ id: 'm2', from: ['a.vue'], to: ['b.vue'] }] }).length >= 2,
    JSON.stringify(validateMoveSpec({ moves: [{ id: 'm2', from: ['a.vue'], to: ['b.vue'] }] }))
  );
  check(
    '声明校验：顶层缺 moves / 非对象 → 报错',
    validateMoveSpec({}).length > 0 && validateMoveSpec(null).length > 0 && validateMoveSpec([]).length > 0,
    JSON.stringify([validateMoveSpec({}), validateMoveSpec(null), validateMoveSpec([])])
  );

  // ---- 同前缀（hover:）相邻对折叠（2026-10-23 补）----  // ---- 同前缀（hover:）相邻对折叠（2026-10-23 补）----
  // 「等价折叠必须绿」已由上方 base+dark:hover / base+dark:focus 两条覆盖；
  // 这里补的是**反面**：跨档拼接、以及折叠后丢掉暗侧声明，都必须红——
  // 否则「变体前缀折叠」这条放宽就会变成新的假绿通道。
  check('hover: 跨档拼接折成单令牌 → 必红（亮侧 gray-600 ≠ secondary 亮值）', !eqPair(
    "const c = 'hover:text-gray-600 dark:hover:text-gray-200'",
    "const c = 'hover:text-lx-secondary'"));
  check('hover: 折叠后丢掉暗侧声明 → 必红', !eqPair(
    "const c = 'hover:text-gray-700 dark:hover:text-zinc-200'",
    "const c = 'hover:text-gray-700'"));


const a1 = groupsOf(ctx, "const c = isDark ? 'bg-white/10' : 'bg-white'");
  const a2 = groupsOf(ctx, "const c = isDark ? 'bg-white' : 'bg-white'");
  check('alpha 变化 → 报漂移', compareColorGroups('dark', a1.dark, a2.dark).length > 0);

  // 容差边界：相等即绿（防止容差被写死成 0 导致误红）
  check('同值不同写法 → 判等价', near('#e4e4e7', '#e4e4e7'));
  check('超出容差 → 判不等', !near('#e4e4e7', '#d4d4d8'));

  // 第 0 层：令牌表改值必须被单独抓到（两侧共用当前令牌表会互相抵消 → 假绿）
  const fakeBaseCtx = {
    ...ctx,
    tokens: {
      dark: { ...ctx.tokens.dark, '--lx-text-tertiary': '#a1a1aa' },
      light: { ...ctx.tokens.light }
    }
  };
  const fakeCtx = {
    ...ctx,
    tokens: {
      dark: { ...ctx.tokens.dark, '--lx-text-tertiary': '#71717a' },
      light: { ...ctx.tokens.light }
    }
  };
  check('令牌表改值 → 报令牌漂移', compareTokenTables(fakeBaseCtx, fakeCtx).length > 0, JSON.stringify(compareTokenTables(fakeBaseCtx, fakeCtx)));
  check('令牌表未改 → 零令牌漂移', compareTokenTables(fakeCtx, fakeCtx).length === 0);

  // ---------- 第 4 层语义之外的模型自检：令牌类在「字面量」里也要被正确配对 ----------
  // 背景：M3 的合法改造形态是「三元 → 单个令牌类字面量」（规格书 §2.5 例 1/2/4）。
  // 令牌类编译成 var(--lx-*)，暗亮自动不同；若把它当中性字面量比，任何合法改造都会红，
  // 自检必须同时证明「合法折叠判绿」与「折叠到错令牌/单侧不等值判红」，否则这个放宽就是新假绿。
  const foldBase = "const c = isDark ? 'text-zinc-400' : 'text-gray-500'";
  const foldOk = "const c = 'text-lx-muted'";
  const foldBadToken = "const c = 'text-lx-tertiary'";
  const foldBadLight = "const c = 'text-lx-muted'";
  const foldOneSide = "const c = isDark ? 'text-zinc-400' : 'text-gray-400'";
  const foldAttr = ':class="\'text-lx-muted\'"';
  const foldAttrBase = ':class="isDark ? \'text-zinc-400\' : \'text-gray-500\'"';

  /** @param {string} a @param {string} b */
  const eqOf = (a, b) => {
    const A = groupsOf(ctx, a);
    const B = groupsOf(ctx, b);
    return [
      ...compareColorGroups('dark', A.dark, B.dark),
      ...compareColorGroups('light', A.light, B.light),
      ...compareNeutral(A.neutral, B.neutral),
      ...compareRaw(A.rawDark, B.rawDark),
    ...compareRaw(A.rawLight, B.rawLight)
    ];
  };

  check('三元 → 等价令牌类字面量：判等价', eqOf(foldBase, foldOk).length === 0, JSON.stringify(eqOf(foldBase, foldOk)));
  check('三元 → 不等价令牌类字面量：必红', eqOf(foldBase, foldBadToken).length > 0, JSON.stringify(eqOf(foldBase, foldBadToken)));
  check('同令牌但亮侧不等价：必红（防止整个模型无脑放绿）', eqOf(foldOneSide, foldBadLight).length > 0, JSON.stringify(eqOf(foldOneSide, foldBadLight)));
  check(':class="\'...\'"（属性值内套单引号）也能取到类名', eqOf(foldAttrBase, foldAttr).length === 0, JSON.stringify(eqOf(foldAttrBase, foldAttr)));
  check('带引号的幽灵类名不再进 raw（历史假漂移噪音）', groupsOf(ctx, foldAttrBase).raw.every((c) => !c.includes("'")), JSON.stringify(groupsOf(ctx, foldAttrBase).raw));

  // ---------- 第 4 层自检：配对与状态分桶（两次真实假红的回归锁） ----------
  // 假红一：把 `text-gray-500 dark:text-gray-400` 折成令牌后，同组里还存在另一个「同值非令牌」项，
  // 按下标配对会把旧 #99a1af 配给新的 zinc-400 → 严格比 → 假红。必须按值配对（先精确后容差）。
  const pairOld = "const a = 'text-gray-500 dark:text-gray-400'; const b = 'dark:text-zinc-400';";
  const pairNew = "const a = 'text-lx-muted'; const b = 'dark:text-zinc-400';";
  check('同值非令牌共存时，令牌小差折叠仍判绿（配对按值不按下标）', eqOf(pairOld, pairNew).length === 0, JSON.stringify(eqOf(pairOld, pairNew)));
  // 假红二：`dark:hover:` 曾被当成「暗态基础色覆盖」而把基础色吞掉，导致数量不一致。
  // 状态变体与暗色变体是两个维度，必须分桶。
  const hoverOld = "const c = 'text-gray-600 dark:text-zinc-300 hover:text-gray-900 dark:hover:text-white';";
  const hoverNew = "const c = 'text-lx-tertiary hover:text-gray-900 dark:hover:text-white';";
  check('dark:hover: 不得吞掉基础色（状态与暗色分桶）', eqOf(hoverOld, hoverNew).length === 0, JSON.stringify(eqOf(hoverOld, hoverNew)));
  check('状态分桶不得放过真实悬停色漂移', eqOf(hoverOld, "const c = 'text-lx-tertiary hover:text-gray-500 dark:hover:text-white';").length > 0, 'hover 色被改必须红');

  // ---------- 第 5 层自检：主题×状态二维覆盖（2026-10-23 模型修正） ----------
  // 修的是：带 dark 的声明必须只在暗态生效，且覆盖同状态桶内同属性。下面把「合法折叠必绿 +
  // 三类腐败必红」都锁死；其中第一条原本会误报（旧模型把 dark:hover 漏进明态致数量不一致），
  // 是本次修复的回归护栏——一旦有人把 isDark 退回 darkOnly，这条立刻变红。
  const prefBase = "const c = 'hover:text-gray-700 dark:hover:text-zinc-200'";
  check('base+dark:hover 折叠成令牌 → 判等价（旧模型此处误红）', eqOf(prefBase, "const c = 'hover:text-lx-secondary'").length === 0, JSON.stringify(eqOf(prefBase, "const c = 'hover:text-lx-secondary'")));
  check('折叠后亮态悬停色改错 → 必红', eqOf(prefBase, "const c = 'hover:text-gray-600 dark:hover:text-gray-200'").length > 0);
  check('折叠后暗态悬停色改错 → 必红', eqOf(prefBase, "const c = 'hover:text-gray-700 dark:hover:text-gray-300'").length > 0);
  check('删掉暗态悬停覆盖 → 必红', eqOf(prefBase, "const c = 'hover:text-gray-700'").length > 0);
  // focus 与 hover 同为状态变体，走同一覆盖规则：合法折叠绿、改错亮/暗 focus 必红。
  const focBase = "const c = 'focus:text-gray-600 dark:focus:text-zinc-300'";
  check('base+dark:focus 折叠成令牌 → 判等价', eqOf(focBase, "const c = 'focus:text-lx-tertiary'").length === 0, JSON.stringify(eqOf(focBase, "const c = 'focus:text-lx-tertiary'")));
  check('折叠后亮态 focus 改错 → 必红', eqOf(focBase, "const c = 'focus:text-gray-500 dark:focus:text-gray-300'").length > 0);
  check('折叠后暗态 focus 改错 → 必红', eqOf(focBase, "const c = 'focus:text-gray-600 dark:focus:text-gray-400'").length > 0);


  // ---------- 第 4 层自检：@apply 函数体也必须进等价模型 ----------
  // 背景：@apply 里的类不是字符串字面量，若不注入就永远是验证黑洞（改了也没人管）。
  // 三条一起证明：注入生效、合法折叠判绿、折叠到错令牌判红。
  const applyBase = ".a { @apply text-xs text-gray-800 dark:text-zinc-100; }";
  const applyOk = ".a { @apply text-xs text-lx-primary-soft; }";
  const applyBad = ".a { @apply text-xs text-lx-secondary; }";
  check(
    '@apply 函数体被提升为字面量（含 dark: 变体）',
    injectApplyBodies(applyBase).includes("'text-xs text-gray-800 dark:text-zinc-100'"),
    injectApplyBodies(applyBase)
  );
  check('@apply 内 → 等价令牌类：判等价', eqOf(applyBase, applyOk).length === 0, JSON.stringify(eqOf(applyBase, applyOk)));
  check('@apply 内 → 不等价令牌类：必红', eqOf(applyBase, applyBad).length > 0, JSON.stringify(eqOf(applyBase, applyBad)));

  // ---------- 第 4 层自检：归一化 + 容差 + 真值源结构 ----------
  check('归一化 rgba() ⇄ #rrggbb@a', normColor('rgba(255, 255, 255, 0.102)') === normColor('#ffffff1a'), normColor('rgba(255, 255, 255, 0.102)'));
  check('归一化 #rgb ⇄ #rrggbb', normColor('#fff') === '#ffffff', String(normColor('#fff')));
  check('归一化 oklch() 可识别', normColor('oklch(70.5% .015 286.067)') === '#9f9fa9', String(normColor('oklch(70.5% .015 286.067)')));
  check('非颜色值必须是 null（不得当成相等）', normColor('12px') === null && normColor('0 1px 2px rgba(0,0,0,.4)') === null);
  check(
    '令牌值改错 → 数值校验必红（历史假绿：#9f9fa9 → #71717a）',
    !near(normColor('#9f9fa9'), normColor('#71717a')),
    'rgb 差 ' + colorGap(normColor('#9f9fa9'), normColor('#71717a')).rgb
  );
  check('a 通道极小的改动也要红', !near(normColor('#ffffff@0.102'), normColor('#ffffff@0.05')));
  check('高饱和色两条推导路径在容差内 → 判绿', near(normColor('#00d2ef'), normColor('#00d3f2')));

  let spec = null;
  try {
    spec = loadTokenValueSpec();
    check('真值源可加载', spec.tokens.length > 0 && spec.tokens.length === spec.provenance.tokenCount, 'tokens=' + spec.tokens.length + ' declared=' + spec.provenance.tokenCount);
  } catch (e) {
    check('真值源可加载', false, e.message);
  }
  if (spec !== null) {
    const unresolvable = [];
    const missingTokens = [];
    for (const row of spec.tokens) {
      if (ctx.tokens.dark[row.token] === undefined) missingTokens.push(row.token + '(dark)');
      if (ctx.tokens.light[row.token] === undefined) missingTokens.push(row.token + '(light)');
      if (resolveClass(ctx, row.darkClass, 'dark') === null) unresolvable.push(row.darkClass);
      if (resolveClass(ctx, row.lightClass, 'light') === null) unresolvable.push(row.lightClass);
    }
    check('真值源的令牌都在 tokens.css 里', missingTokens.length === 0, JSON.stringify(missingTokens));
    check('真值源的代言类名都能在产物里解析', unresolvable.length === 0, JSON.stringify(unresolvable));
  }

  console.log(bad === 0 ? '\nSELFTEST PASS' : '\nSELFTEST FAIL count=' + bad);
  return bad === 0 ? 0 : 1;
};

/**
 * 打印用法。
 * @returns {void}
 */
const printUsage = () => {
  console.log(
    [
      '用法：node scripts/check-theme-equivalence.mjs [选项] [文件...]',
      '',
      '选项：',
      '  --base <ref>     等价性比较的基线，默认 HEAD',
      '  --static-only    只跑第 1 层（令牌类可达性，不需要 git 基线）',
      '  --check-token-values  第 4 层数值校验：令牌值 == 代言类名产物真实值（不需要 git 基线）',
      '  --residual       第 5 层残余存量基线：残余不得上涨（不清零，但也不许偷偷变多）',
      '  --update-residual  重写残余基线（收敛后显式下调；上涨需在评审中说明）',
      '  --allow-stale    产物早于源码时仍继续（默认拒绝：旧产物会导致假绿）',
      '  --json           额外输出一行 [JSON] 结构化报告（逐文件逐原子的旧类/旧值/新类/新值），供 visual:expect-inventory 消费',
      '                   追加字段：moves（移动配对裁决）、newFilesUndeclared / warnings（未声明的新增文件）',
      '  --quiet          只输出汇总与问题',
      '  --selftest       跑门禁自检',
      '  --help           显示本帮助',
      '',
      '不传文件 = 全量扫描 frontend/src 下所有 .vue。',
      '退出码：0=零漂移，2=有漂移，1=无法执行。',
      '',
      '拆分/合并的「账不平」：在 frontend/scripts/theme-spec/theme-moves.json 里显式登记 from/to，',
      '  仅当聚合类名多重集完全相等时才豁免该组的逐文件比对（任何真实变化仍报红）；未声明的一律照旧报红。',
      '',
      '示例：',
      '  node scripts/check-theme-equivalence.mjs --check-token-values   # 令牌数值 vs 代言类名产物真实值',
      '  npm run gate:theme:values                                       # 同上（需先 build）',
      '  npm run gate:theme:values:build                                 # build + 数值校验'
    ].join('\n')
  );
};

/**
 * 主流程。
 * @returns {number} 进程退出码
 */
const main = () => {
  const args = process.argv.slice(2);
  if (args.includes('--help') || args.includes('-h')) {
    printUsage();
    return 0;
  }

  let ctx;
  try {
    ctx = loadThemeContext();
  } catch (e) {
    console.error('[gate:theme] 无法加载构建产物：' + e.message);
    console.error('  等价门禁的前置是 `npm run build` 的产物；产物缺失时本门禁无法判定，');
    console.error('  因此返回 1（无法执行）而**不是** 0（等价）——把环境没准备好伪装成通过是历史事故的根源。');
    return 1;
  }

  if (args.includes('--selftest')) return selftest(ctx);
  // 第 4 层单独成模式：只做「令牌值 == 代言类名产物真实值」的数值校验，不需要 git 基线
  if (args.includes('--check-token-values')) return checkTokenValues(ctx, args);
  // 第 5 层单独成模式：残余存量基线（不清零，但不得上涨）
  if (args.includes('--residual') || args.includes('--update-residual')) return checkResidual(ctx, args);

  const staticOnly = args.includes('--static-only');
  const quiet = args.includes('--quiet');
  /**
   * `--json`：把逐文件逐原子的「旧类 / 旧值 / 新类 / 新值」结构化输出到 stdout。
   *
   * <p>为什么要加在门禁里而不是在外面重写一套：等价判定（三元配对、dark: 变体覆盖、
   * 令牌解析、容差）全在这里，复制一份解析逻辑就是再造一个会漂移的真值源。
   * `visual:expect-inventory` 只是这份报告的一层「按文件分组的 CSV 渲染」。</p>
   */
  const jsonOut = args.includes('--json');
  const baseIdx = args.indexOf('--base');
  const base = baseIdx >= 0 ? args[baseIdx + 1] : 'HEAD';
  if (baseIdx >= 0 && (base === undefined || base.startsWith('--'))) {
    console.error('[gate:theme] --base 需要一个 git ref 参数');
    return 1;
  }
  if (!staticOnly) {
    try {
      execFileSync('git', ['rev-parse', '--verify', base], { cwd: REPO_ROOT, stdio: 'ignore' });
    } catch {
      console.error(`[gate:theme] 基线 ref 无法解析：${base}（请先 git fetch，或用 --static-only）`);
      return 1;
    }
  }

  const positional = args.filter((a, i) => !a.startsWith('--') && args[i - 1] !== '--base');
  /** @type {string[]} */
  let targets;
  if (positional.length > 0) {
    targets = positional.map(toRepoRelative);
  } else {
    targets = listVueFiles(SRC_ROOT).map((p) => path.relative(REPO_ROOT, p).split(path.sep).join('/'));
  }

  console.log('[gate:theme] 主题令牌等价门禁');
  console.log('  仓库根   : ' + REPO_ROOT);
  console.log('  cwd      : ' + process.cwd());
  console.log('  产物 chunk: ' + ctx.built.files.join(', '));
  console.log('  令牌 暗/亮: ' + Object.keys(ctx.tokens.dark).length + ' / ' + Object.keys(ctx.tokens.light).length);
  console.log('  基线     : ' + (staticOnly ? '(仅静态检查)' : base));
  console.log('  目标文件 : ' + targets.length + ' 个');

  // ---------- 第 -1 层：产物新鲜度（否则门禁会拿旧产物比对 → 假绿） ----------
  const fresh = checkFreshness(ctx);
  const allowStale = args.includes('--allow-stale');
  const fmt = (t) => new Date(t).toLocaleString('zh-CN', { hour12: false });
  console.log('  产物最新 : ' + fmt(fresh.cssTime) + '  (' + fresh.cssFile + ')');
  console.log('  源码最新 : ' + fmt(fresh.srcTime) + '  (' + fresh.srcFile + ')');
  if (fresh.stale) {
    if (allowStale) {
      console.log('  ⚠ 产物早于源码，已按 --allow-stale 放行（结论可能是假绿，自行确认）');
    } else {
      console.error('\n[gate:theme] 构建产物早于源码，门禁拒绝判定。');
      console.error(`  源码最新 ${fmt(fresh.srcTime)}  →  ${fresh.srcFile}`);
      console.error(`  产物最新 ${fmt(fresh.cssTime)}  →  ${fresh.cssFile}`);
      console.error('  门禁读的是 dist 产物；源码比产物新时，旧的 dist 会让源码改动「看起来没变」，');
      console.error('  这是假绿。请先 `npm run build`（或 `npm run gate:theme:build`）。');
      console.error('  确实需要放行（如制品还原导致 mtime 乱序）时用 --allow-stale 显式声明。');
      return 1;
    }
  }

  let totalDrift = 0;
  let affected = 0;

  // ---------- 第 0 层：令牌表公共契约（改令牌 = 全局视觉变更，必须显式暴露） ----------
  const baseCtx = staticOnly ? ctx : buildBaseContext(ctx, base);
  if (!staticOnly) {
    const tokenProblems = compareTokenTables(baseCtx, ctx);
    if (tokenProblems.length > 0) {
      totalDrift += tokenProblems.length;
      affected += 1;
      console.log('\n✗ 令牌表（' + TOKENS_REL + '）  （' + tokenProblems.length + ' 处取值变化）');
      for (const p of tokenProblems) console.log('    ' + p);
    } else if (!quiet) {
      console.log('✓ 令牌表（' + TOKENS_REL + '）取值与基线一致');
    }
  }

  // ---------- 移动配对声明（第 2/3 层内的显式豁免通道，不影响第 1/4/5 层） ----------
  const moveSpec = staticOnly ? { moves: [], errors: [], exists: false } : loadMoveSpec(base);
  if (!staticOnly) {
    if (moveSpec.errors.length > 0) {
      // 声明本身非法：报红（exit 2）。声明写错等于把豁免权扔进黑洞，必须挡住。
      totalDrift += moveSpec.errors.length;
      affected += 1;
      console.log('\n✗ 移动声明（' + MOVES_REL + '）  （' + moveSpec.errors.length + ' 处声明非法）');
      for (const e of moveSpec.errors) console.log('    ' + e);
    } else if (!quiet) {
      console.log('✓ 移动声明（' + MOVES_REL + '）：'
        + (moveSpec.moves.length === 0 ? '无（不做任何豁免）' : moveSpec.moves.length + ' 条'));
    }
  }

  // 逐文件结果先全部算完，再做「移动配对」裁决，最后统一打印——
  // 否则被豁免的文件会先把 172 处「账不平」刷屏打印出来，再被撤销，审计者只会看到红。
  /** @type {Map<string, ReturnType<typeof checkFile>>} */
  const results = new Map();
  /** @type {Array<object>} */
  const inventoryRows = [];
  for (const relPath of targets) {
    const r = checkFile(ctx, baseCtx, relPath, base, staticOnly, jsonOut);
    results.set(relPath, r);
    if (jsonOut && Array.isArray(r.inventory)) inventoryRows.push(...r.inventory);
  }

  /** 已生效的配对：relPath → move id */
  const excused = new Map();
  /** 进入配对判定但未生效：relPath → move id（逐文件问题不再重复打印，由组级差异解释） */
  const pairingFailed = new Map();
  /** @type {Array<{id: string, problems: string[], countBase: number, countWork: number, fromCount: number, toCount: number, applied: boolean, participants: string[]}>} */
  const moveReports = [];

  for (const move of moveSpec.moves) {
    const participants = [...move.from, ...move.to];
    const scanned = participants.filter((p) => results.has(p));
    if (scanned.length === 0) continue; // 本组不在本次扫描范围（单文件模式等）
    const groupStatic = scanned.reduce((n, p) => n + (results.get(p)?.staticProblems?.length ?? 0), 0);
    const groupDrift = scanned.reduce((n, p) => n + (results.get(p)?.drift ?? 0), 0);
    // 干净组：完全不进入配对判定，行为逐字节不变（不打日志、不豁免）。
    if (groupDrift === 0) continue;
    // 第 1 层（静态可达性）红了不是「账不平」而是真缺陷，原样报红，绝不豁免。
    if (groupStatic > 0) continue;
    const evaluated = evaluateMove(ctx, baseCtx, move, base);
    const applied = evaluated.problems.length === 0;
    moveReports.push({ ...evaluated, applied, participants: scanned });
    if (applied) {
      for (const p of scanned) excused.set(p, move.id);
    } else {
      for (const p of scanned) pairingFailed.set(p, move.id);
      totalDrift += evaluated.problems.length;
      affected += 1;
    }
  }

  for (const report of moveReports) {
    const arrow = report.fromCount + ' 个 from → ' + report.toCount + ' 个 to';
    if (report.applied) {
      console.log('\n↔ 移动配对生效 ' + report.id + ': ' + arrow
        + '，聚合类名 ' + report.countBase + ' == ' + report.countWork + '，零原子差异');
      console.log('    依据：聚合多重集在现有判据（compareColorGroups/compareNeutral/compareRaw）下完全相等');
      console.log('    参与：' + report.participants.join(', '));
    } else {
      console.log('\n✗ 移动配对失败 ' + report.id + ': ' + arrow
        + '，聚合类名 ' + report.countBase + ' != ' + report.countWork
        + '（' + report.problems.length + ' 处原子差异，声明不放宽真实变化）');
      console.log('    参与：' + report.participants.join(', '));
      for (const p of report.problems) console.log('    ' + p);
    }
  }

  for (const relPath of targets) {
    const r = results.get(relPath);
    if (excused.has(relPath)) {
      // 不允许静默豁免：逐个文件也留痕，指向上面的组级日志。
      console.log('✓ ' + relPath + '  [↔ 移动配对 ' + excused.get(relPath) + '：逐文件账不平已由聚合等价解释]');
      continue;
    }
    if (pairingFailed.has(relPath)) continue; // 组级差异已逐条打印，不重复刷屏
    if (r.problems.length > 0) {
      totalDrift += r.problems.length;
      affected += 1;
      console.log('\n✗ ' + relPath + '  （' + r.problems.length + ' 处问题）');
      for (const p of r.problems) console.log('    ' + p);
    } else if (!quiet) {
      console.log('✓ ' + relPath + (r.notes.length > 0 ? '  [' + r.notes.join('；') + ']' : ''));
    }
  }

  // ---------- 未声明的新文件：从「静默跳过」改为「醒目告警但不阻断」 ----------
  // 历史行为：基线里没有该文件 ⇒ 跳过等价性比较且不报错，等于**新增文件的整套类名没人管**。
  // 这里只加告警（退出码不变），因为升级成 exit 2 会打爆其他并行分支；是否升级见交付说明的建议。
  const declaredTargets = new Set(moveSpec.moves.flatMap((m) => m.to));
  const newFiles = [...results].filter(([, r]) => r.newFile).map(([relPath]) => relPath);
  const undeclaredNew = newFiles.filter((relPath) => !declaredTargets.has(relPath));
  // `git mv` 的新路径不算「未声明的新增」：它不是拆分，内容由 git 自己配对。
  const renamedTargets = undeclaredNew.length > 0 && !staticOnly ? gitRenamedTargets(base) : new Set();
  const warnings = undeclaredNew.filter((relPath) => !renamedTargets.has(relPath));
  if (warnings.length > 0) {
    console.log('\n⚠ 以下新增文件在基线 ' + base + ' 中不存在，逐文件等价性比较被跳过（这些文件的类名目前无人看守）：');
    for (const relPath of warnings) console.log('    ' + relPath);
    console.log('  若它们是拆分/合并出来的：请在 ' + MOVES_REL + ' 里登记 from/to（登记后聚合等价才豁免）；');
    console.log('  若确实是全新文件：请在评审中确认其类名（本次仅告警，不改变退出码）。');
  }

  if (jsonOut) {
    // 机读输出：只放一行 JSON（人类可读报告仍走 stderr 之外的常规输出），
    // 由 visual:expect-inventory 消费，避免它再造一套等价判定逻辑。
    console.log('\n[JSON] ' + JSON.stringify({
      base,
      fileCount: targets.length,
      totalDrift,
      affected,
      atoms: inventoryRows,
      // 以下为追加字段（向后兼容：既有字段一个不改名、不删除）
      moves: moveReports.map((r) => ({
        id: r.id,
        applied: r.applied,
        fromCount: r.fromCount,
        toCount: r.toCount,
        countBase: r.countBase,
        countWork: r.countWork,
        participants: r.participants,
        problems: r.problems,
      })),
      newFilesUndeclared: warnings,
      warnings,
    }));
  }

  console.log('\n== 结论：' + (totalDrift === 0 ? '等价（零漂移）' : `存在 ${totalDrift} 处漂移/告警（${affected} 个文件），需人工确认`) + ' ==');
  if (warnings.length > 0) {
    console.log('   （另有 ' + warnings.length + ' 个新增文件未声明为移动配对：仅告警，不改变退出码）');
  }
  return totalDrift === 0 ? 0 : 2;
};

process.exit(main());

