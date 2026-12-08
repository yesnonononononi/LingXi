import DOMPurify from 'dompurify';
import {normalizeSequenceParticipants} from './mermaidSequence';

let sequence = 0;
let queue: Promise<unknown> = Promise.resolve();

// Mermaid 12 默认将 wrappingWidth 设为 120px，导致 htmlLabels=false 下的 SVG 节点标签频繁换行并按字符硬切长标识符。
const DIAGRAM_WRAPPING_WIDTH = 320;

export function renderMermaid(source: string, dark: boolean): Promise<string> {
  // Mermaid 的配置是全局状态，初始化与渲染必须成对串行，避免多图串色。
  const task = queue.then(async () => {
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
    return DOMPurify.sanitize(svg, { USE_PROFILES: { svg: true, svgFilters: true } });
  });
  // 一张图的语法错误不能阻断后面的图。
  queue = task.catch(() => undefined);
  return task;
}
