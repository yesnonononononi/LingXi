/**
 * 画布标签的打开口径（插件内唯一真源）。
 *
 * <p>标签 id 按「一张画布」分配而不是固定一个：宿主的标签条本来就允许多开，
 * 用同一个 id 打开第二份稿件会把前一份就地覆盖掉。`replaceKey` 只在「顶掉空白新标签页」时出现。</p>
 */
import type {PluginCtx} from './contract';

export const PLUGIN_ID = 'design-prototype';
export const CONTENT_SLOT_KEY = 'design-prototype-canvas';
export const OVERLAY_SLOT_KEY = 'design-prototype-canvas-layer';
export const CARD_SLOT_KEY = 'design-prototype-new-tab-card';
export const ICON_PATH = 'M9.53 16.122a3 3 0 0 0-5.78 1.128 2.25 2.25 0 0 1-2.4 2.245 4.5 4.5 0 0 0 8.4-2.245c0-.399-.078-.78-.22-1.128Zm0 0a16 16 0 0 0 3.388-1.62m-5.043-.025a16 16 0 0 1 1.622-3.39m3.42 3.42a16 16 0 0 0 4.764-4.648l3.876-5.814a1.151 1.151 0 0 0-1.597-1.597L14.146 6.32a16 16 0 0 0-4.649 4.763m3.42 3.42a6.776 6.776 0 0 0-3.42-3.42';

/** 画布标签承载的业务数据：稿件内容与文件名由调用方给，插件不自己造文档。 */
export interface DesignCanvasData {
  readonly fileName?: string;
  readonly initialContent?: string;
}

let canvasSeq = 0;

export interface OpenCanvasOptions extends DesignCanvasData {
  /** 要顶掉的标签键（`new:<tabId>`）：让新标签页卡片原地变成画布。 */
  readonly replaceKey?: string;
  /** 复用的画布 id：同一份稿件再开一次不该多出一页。 */
  readonly id?: string;
}

export function openDesignCanvas(ctx: PluginCtx, options: OpenCanvasOptions = {}): string {
  const id = options.id ?? `canvas-${++canvasSeq}`;
  return ctx.previewTabs.open({
    id,
    title: options.fileName ? `设计原型 · ${options.fileName}` : '设计原型',
    iconPath: ICON_PATH,
    data: {fileName: options.fileName, initialContent: options.initialContent} satisfies DesignCanvasData,
    replaceKey: options.replaceKey,
  });
}
