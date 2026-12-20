/**
 * 源码逐行高亮 Worker：将重语法（如含内嵌 JS/CSS 的 HTML）的首次正则编译与全文切片移出主线程。
 */
import {createShikiEngineRuntime, plainLines} from './codeHighlightCore';

interface HighlightWorkerRequest {
  id: number;
  normalized: string;
  language: string;
  isDark: boolean;
}

interface HighlightWorkerResponse {
  id: number;
  lines?: string[];
  error?: string;
}

const runtime = createShikiEngineRuntime();

self.onmessage = async (event: MessageEvent<HighlightWorkerRequest>): Promise<void> => {
  const {id, normalized, language, isDark} = event.data;
  try {
    await runtime.preloadLang(language);
    const lines = !language || !runtime.registeredLangs.has(language)
      ? plainLines(normalized)
      : runtime.renderLines(normalized, language, isDark);
    const reply: HighlightWorkerResponse = {id, lines};
    self.postMessage(reply);
  } catch (error) {
    const reply: HighlightWorkerResponse = {
      id,
      error: error instanceof Error ? error.message : String(error),
    };
    self.postMessage(reply);
  }
};
