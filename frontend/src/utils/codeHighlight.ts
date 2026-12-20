/**
 * 代码着色（全项目唯一真源）。
 *
 * <p>为什么整份切片而不是逐行：逐行喂高亮库时看不见跨行结构（块注释、模板字符串、
 * `.vue` 的 `<script>` 段），一行一行独立解析出来的结果本来就不对。历史实现还把 `.vue`
 * 映射成 `xml` 语法，`<script>` 里的 TS 一个 token 都拿不到——整屏黑字就是这么来的。</p>
 *
 * <p>为什么是「同步围栏 + Worker 整文件」：Markdown 围栏的 `highlight` 回调只能是同步的，
 * 变成异步就等于把整块代码从流式逐字显现里摘出去；而文件预览与差异视图的 `highlightCodeLines`
 * 面向整份源码，将其移入 Web Worker 可避免 HTML/CSS/JS 等重语法首次编译阻塞主线程（不支持 Worker
 * 的测试环境自动回落到主线程）。</p>
 *
 * <p>颜色随主题内联下发（github-light / github-dark），调用方不再维护手写的 token 配色表，
 * 也不必和主题包抢选择器优先级。</p>
 */
import {
  createShikiEngineRuntime,
  escapeCodeHtml,
  LANG_ALIASES,
  LANG_LOADERS,
  plainLines,
} from './codeHighlightCore';

export {escapeCodeHtml, plainLines};

/** 主线程引擎实例：供 Markdown 围栏同步着色，以及无 Worker 环境兜底。 */
const mainRuntime = createShikiEngineRuntime();

/** 围栏着色结果缓存上限：一个代码块一条，够覆盖一屏对话。 */
const MAX_FENCE_CACHE = 128;
const fenceCache = new Map<string, string>();

/** 整文件逐行着色缓存上限：切换文件标签时无需重复切片。 */
const MAX_LINES_CACHE = 24;
const linesCache = new Map<string, string[]>();

/** 因语法未就绪而退化成纯文本的语言：只在一次渲染的捕获作用域内收集（见 capturePendingCodeLangs）。 */
let pendingSink: Set<string> | null = null;

interface HighlightWorkerReply {
  id: number;
  lines?: string[];
  error?: string;
}

interface PendingWorkerJob {
  resolve: (lines: string[]) => void;
  reject: (reason: unknown) => void;
}

let highlightWorker: Worker | null = null;
let workerUnavailable = false;
let workerJobSeq = 0;
const workerPendingJobs = new Map<number, PendingWorkerJob>();

function getHighlightWorker(): Worker | null {
  if (workerUnavailable || typeof Worker === 'undefined') return null;
  if (highlightWorker) return highlightWorker;
  try {
    const worker = new Worker(new URL('./codeHighlight.worker.ts', import.meta.url), {type: 'module'});
    worker.onmessage = (event: MessageEvent<HighlightWorkerReply>) => {
      const {id, lines, error} = event.data;
      const job = workerPendingJobs.get(id);
      if (!job) return;
      workerPendingJobs.delete(id);
      if (lines) job.resolve(lines);
      else job.reject(new Error(error || 'highlight worker failed'));
    };
    worker.onerror = (event) => {
      workerUnavailable = true;
      highlightWorker = null;
      worker.terminate();
      const failure = new Error(event.message || 'highlight worker error');
      for (const job of workerPendingJobs.values()) job.reject(failure);
      workerPendingJobs.clear();
    };
    highlightWorker = worker;
    return worker;
  } catch {
    workerUnavailable = true;
    return null;
  }
}

function highlightLinesInWorker(normalized: string, language: string, isDark: boolean): Promise<string[]> | null {
  const worker = getHighlightWorker();
  if (!worker) return null;
  const id = ++workerJobSeq;
  return new Promise<string[]>((resolve, reject) => {
    workerPendingJobs.set(id, {resolve, reject});
    worker.postMessage({id, normalized, language, isDark});
  });
}

async function highlightLinesOnMainThread(normalized: string, language: string, isDark: boolean): Promise<string[]> {
  await preloadCodeLang(language);
  if (!language || !mainRuntime.registeredLangs.has(language)) return plainLines(normalized);
  return mainRuntime.renderLines(normalized, language, isDark);
}

function writeLinesCache(key: string, lines: string[]): void {
  if (linesCache.size >= MAX_LINES_CACHE) {
    const oldest = linesCache.keys().next().value;
    if (oldest !== undefined) linesCache.delete(oldest);
  }
  linesCache.set(key, lines);
}

/**
 * 在一次渲染外面开一个「待加载语言」捕获作用域。
 *
 * <p>为什么不是全局集合 + take 走：那样多个渲染器会互相抢。谁先把集合取空谁才拿到补渲染的机会，
 * 另一个渲染器在语法注册完成前渲染出的纯文本就永远不会更新（表现为代码块永久没有颜色）。
 * 捕获作用域把「本次渲染需要哪些语言」和渲染结果绑在一起，调用方各管各的。</p>
 *
 * <p>渲染本身是同步的，作用域内不会交叉执行；嵌套调用靠 previous 还原，不会串到外层。</p>
 */
export function capturePendingCodeLangs<T>(run: () => T): {result: T; pending: string[]} {
  const previous = pendingSink;
  const sink = new Set<string>();
  pendingSink = sink;
  try {
    return {result: run(), pending: [...sink]};
  } finally {
    pendingSink = previous;
  }
}

/** 异步注册语法。返回的 Promise 只在调用方需要「等它就绪再重渲染」时才用得上。 */
export async function preloadCodeLang(language: string): Promise<void> {
  return mainRuntime.preloadLang(language);
}

/** 文件名 → shiki 语言 id；未知返回空串，调用方按纯文本渲染。 */
export function resolveCodeLang(fileName: string): string {
  const matched = /\.([a-z0-9_-]+)$/.exec(fileName.toLowerCase());
  return (matched && LANG_ALIASES[matched[1]!]) || '';
}

/** 围栏语言标识（`ts`、`sh`、`Python`、`js title="x"`）→ shiki 语言 id；认不出返回空串。 */
export function resolveFenceLang(info: string): string {
  const tag = info.trim().split(/\s+/)[0]?.toLowerCase() ?? '';
  return LANG_ALIASES[tag] ?? '';
}

/**
 * 同步着色，供 Markdown 围栏使用。
 *
 * <p>语言还没注册时返回转义纯文本，并把语言登记进待加载集合 —— 首帧不闪空白，
 * 加载完调用方重渲染一次就带上颜色。</p>
 */
export function highlightCodeSync(code: string, language: string, isDark: boolean): string {
  const normalized = code.replace(/\r\n/g, '\n');
  if (!language || !mainRuntime.registeredLangs.has(language)) {
    if (language && LANG_LOADERS[language]) pendingSink?.add(language);
    return escapeCodeHtml(normalized);
  }
  // 流式渲染每帧都会把整篇文档重渲染一遍，围栏回调自然每帧都进来：没有缓存就等于每个 Token
  // 重跑一次整块语法分析。缓存按 (主题, 语言, 代码) 命中，超出上限丢最老的。
  const key = `${isDark ? 'd' : 'l'}|${language}|${normalized}`;
  const cached = fenceCache.get(key);
  if (cached !== undefined) {
    fenceCache.delete(key);
    fenceCache.set(key, cached);
    return cached;
  }
  const html = mainRuntime.renderCode(normalized, language, isDark);
  if (fenceCache.size >= MAX_FENCE_CACHE) {
    const oldest = fenceCache.keys().next().value;
    if (oldest !== undefined) fenceCache.delete(oldest);
  }
  fenceCache.set(key, html);
  return html;
}

/**
 * 整份代码 → 逐行 HTML（带内联颜色的 `<span>`），行数与入参完全一致，可直接逐行 `v-html`。
 *
 * <p>行数一致是调用方的对齐前提：差异视图按行取用，多一行少一行都会把颜色错到别行上。</p>
 */
export async function highlightCodeLines(code: string, language: string, isDark: boolean): Promise<string[]> {
  const normalized = code.replace(/\r\n/g, '\n');
  if (!language || !LANG_LOADERS[language]) return plainLines(normalized);

  const key = `${isDark ? 'd' : 'l'}|${language}|${normalized}`;
  const cached = linesCache.get(key);
  if (cached !== undefined) {
    linesCache.delete(key);
    linesCache.set(key, cached);
    return cached;
  }

  let lines: string[];
  const workerPromise = highlightLinesInWorker(normalized, language, isDark);
  if (workerPromise) {
    try {
      lines = await workerPromise;
    } catch {
      lines = await highlightLinesOnMainThread(normalized, language, isDark);
    }
  } else {
    lines = await highlightLinesOnMainThread(normalized, language, isDark);
  }
  writeLinesCache(key, lines);
  return lines;
}
