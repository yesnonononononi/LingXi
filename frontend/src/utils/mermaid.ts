import DOMPurify from 'dompurify';
import {normalizeSequenceParticipants} from './mermaidSequence';

let sequence = 0;
let queue: Promise<unknown> = Promise.resolve();

// Mermaid 12 默认将 wrappingWidth 设为 120px，导致 htmlLabels=false 下的 SVG 节点标签频繁换行并按字符硬切长标识符。
const DIAGRAM_WRAPPING_WIDTH = 320;

/**
 * 已渲染 SVG 的 LRU 缓存：虚拟滚动卸载并重新挂载历史消息时，同步命中缓存首帧即呈现完整图表，
 * 避免退回骨架占位再异步撑高数百像素导致视口重排与滚动锚点抖动。
 */
const MAX_SVG_CACHE = 64;
const svgCache = new Map<string, string>();

function cacheKey(source: string, dark: boolean): string {
  return `${dark ? 'd' : 'l'}\0${source}`;
}

function writeSvgCache(key: string, svg: string): void {
  if (svgCache.has(key)) svgCache.delete(key);
  svgCache.set(key, svg);
  while (svgCache.size > MAX_SVG_CACHE) {
    const oldest = svgCache.keys().next().value;
    if (oldest === undefined) break;
    svgCache.delete(oldest);
  }
}

/** 同步读取已渲染的 Mermaid SVG 缓存；命中时顺带刷新 LRU 顺序。 */
export function getCachedMermaidSvg(source: string, dark: boolean): string | undefined {
  const key = cacheKey(source, dark);
  const cached = svgCache.get(key);
  if (cached !== undefined) {
    svgCache.delete(key);
    svgCache.set(key, cached);
  }
  return cached;
}

export function renderMermaid(source: string, dark: boolean): Promise<string> {
  const key = cacheKey(source, dark);
  const cached = getCachedMermaidSvg(source, dark);
  if (cached !== undefined) return Promise.resolve(cached);

  // Mermaid 的配置是全局状态，初始化与渲染必须成对串行，避免多图串色。
  const task = queue.then(async () => {
    const hit = getCachedMermaidSvg(source, dark);
    if (hit !== undefined) return hit;
    const { default: mermaid } = await import('mermaid');
    mermaid.initialize({
      startOnLoad: false,
      securityLevel: 'strict',
      suppressErrorRendering: true,
      theme: dark ? 'dark' : 'default',
      htmlLabels: false,
      flowchart: { wrappingWidth: DIAGRAM_WRAPPING_WIDTH },
      state: { wrappingWidth: DIAGRAM_WRAPPING_WIDTH },
      agentflow: { wrappingWidth: DIAGRAM_WRAPPING_WIDTH },
      usecase: { wrappingWidth: DIAGRAM_WRAPPING_WIDTH },
    });
    const { svg } = await mermaid.render(`lx-mermaid-${++sequence}`, normalizeSequenceParticipants(source));
    const sanitized = DOMPurify.sanitize(svg, { USE_PROFILES: { svg: true, svgFilters: true } });
    writeSvgCache(key, sanitized);
    return sanitized;
  });
  // 一张图的语法错误不能阻断后面的图。
  queue = task.catch(() => undefined);
  return task;
}
