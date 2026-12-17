/**
 * browser_screenshot：截当前标签页图片（默认 jpeg 80 压缩减体积，可选 png/webp）。
 *
 *默认按标准桌面视口（1280x800）渲染，避免预览面板很窄时截出一张缩水图；
 * 需要真实面板宽度时传 viewportWidth: 0。
 */

const path = require('node:path');
const {normalizeBoolean, normalizeEnum, normalizeInt, normalizeText} = require('../args.cjs');

const MAX_DIMENSION = 4096;
const DEFAULT_VIEWPORT = Object.freeze({width: 1280, height: 800});
const FORMATS = ['jpeg', 'png', 'webp'];
const MIME_BY_FORMAT = Object.freeze({jpeg: 'image/jpeg', png: 'image/png', webp: 'image/webp'});

function resolveFormat(rawFormat, savePath) {
  if (rawFormat) return normalizeEnum(rawFormat, FORMATS, 'jpeg');
  if (savePath) {
    const ext = path.extname(savePath).toLowerCase();
    if (ext === '.png') return 'png';
    if (ext === '.webp') return 'webp';
    if (ext === '.jpg' || ext === '.jpeg') return 'jpeg';
  }
  return 'jpeg';
}

module.exports = {
  name: 'browser_screenshot',
  method: 'screenshot',
  description: 'Capture a screenshot of the current built-in browser tab (JPEG quality 80 by default to reduce size; supports png/webp). Use it only when you need visual or layout information: to find or target elements use browser_query instead, which is text based and costs a fraction of the tokens. By default, renders at a standard desktop viewport (1280x800) regardless of the preview panel width.',
  inputSchema: {
    type: 'object',
    properties: {
      tabId: {type: 'string', description: 'Optional tab ID. Defaults to the active tab.'},
      maxWidth: {type: 'integer', minimum: 1, maximum: MAX_DIMENSION, description: 'Resize width cap in pixels. Defaults to 1280.'},
      viewportWidth: {type: 'integer', minimum: 0, maximum: MAX_DIMENSION, description: 'Logical viewport width in pixels during capture (defaults to 1280). Pass 0 to use the current preview panel viewport (required when measuring x/y coordinates for browser_click).'},
      viewportHeight: {type: 'integer', minimum: 1, maximum: MAX_DIMENSION, description: 'Logical viewport height in pixels during capture (defaults to 800).'},
      fullPage: {type: 'boolean', description: 'Capture the full scrollable page beyond the viewport. Defaults to false.'},
      format: {type: 'string', enum: FORMATS, description: 'Image format: jpeg (default, smallest), png, or webp. Auto-inferred from savePath extension if omitted.'},
      quality: {type: 'integer', minimum: 1, maximum: 100, description: 'Compression quality (1-100) for jpeg/webp. Defaults to 80.'},
      savePath: {type: 'string', description: 'Optional absolute image file path (e.g. inside the workspace) where the screenshot should be saved. Missing parent directories are created automatically. If omitted, the image is saved to a system temporary directory outside the workspace — pass savePath directly whenever you want to save or deliver the screenshot in the workspace instead of copying it afterward.'},
    },
  },

  async run(host, args) {
    const state = await host.acquireState();
    const tab = host.resolveTab(state, normalizeText(args.tabId));
    const savePath = normalizeText(args.savePath);
    const format = resolveFormat(normalizeText(args.format), savePath);
    const quality = normalizeInt(args.quality, {fallback: 80, min: 1, max: 100});
    const captureOptions = {
      maxWidth: normalizeInt(args.maxWidth, {fallback: DEFAULT_VIEWPORT.width, min: 1, max: MAX_DIMENSION}),
      viewportWidth: normalizeInt(args.viewportWidth, {fallback: DEFAULT_VIEWPORT.width, min: 0, max: MAX_DIMENSION}),
      viewportHeight: normalizeInt(args.viewportHeight, {fallback: DEFAULT_VIEWPORT.height, min: 1, max: MAX_DIMENSION}),
      fullPage: normalizeBoolean(args.fullPage, false),
      format,
      quality,
    };

    return host.withAgentControl(tab, async () => {
      const shot = await host.captureScreenshot(tab, captureOptions);
      const actualFormat = shot.format || format;
      const filePath = await host.saveScreenshot(shot.buffer, savePath, actualFormat);
      const panelViewport = typeof host.getPanelViewport === 'function' ? host.getPanelViewport(tab) : null;
      return {
        images: [{data: shot.buffer.toString('base64'), mimeType: shot.mimeType || MIME_BY_FORMAT[actualFormat] || 'image/png'}],
        tabId: tab.id,
        url: tab.url,
        title: tab.title,
        width: shot.width,
        height: shot.height,
        format: actualFormat,
        ...(panelViewport ? {panelViewport} : {}),
        filePath,
      };
    });
  },
};
