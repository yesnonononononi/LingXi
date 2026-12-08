/**
 * 项目内网页预览的对外契约：IPC 通道、共享常量、选择器与纯校验函数。
 *
 * <p>本文件不引入 Electron，也不持有任何状态，可脱离主进程单独单测；
 * 上层模块只从这里取常量与判据，避免同一条规则在多处各写一遍。</p>
 */

const {buildPageScript} = require('../mcp/page-scripts.cjs');

const CHANNELS = Object.freeze({
  command: 'project-page:command',
  layout: 'project-page:layout',
  labels: 'project-page:labels',
  event: 'project-page:event',
  showWithAgent: 'project-page:show-with-agent',
  ensureOpen: 'project-page:ensure-open',
});
const PARTITION = 'persist:lingxi-project-pages';
const PROJECT_PAGE_LOAD_TIMEOUT_MS = 15000;
/** 原生视图底色与面板 `--file-bg` 对齐，避免暗色模式下重排或重绘瞬间透出默认白底。 */
const VIEW_BG_COLORS = Object.freeze({dark: '#0c0c0c', light: '#ffffff'});
/** 右键菜单兜底文案：渲染层来不及推送语言时，菜单也只能是单语言，不能中英混排。 */
const DEFAULT_MENU_LABELS = Object.freeze({
  showWithAgent: '让 Agent 分析此页面',
  showWithAgentWithSelection: '让 Agent 分析选中文本与页面',
  back: '后退',
  forward: '前进',
  reload: '重新加载',
});
const MENU_LABEL_KEYS = Object.keys(DEFAULT_MENU_LABELS);

const DEFAULT_INTERACTIVE_SELECTOR = [
  'a',
  'button',
  'input:not([type="hidden"])',
  'textarea',
  'select',
  'summary',
  '[contenteditable="true"]',
  '[contenteditable=""]',
  '[role="button"]',
  '[role="link"]',
  '[role="tab"]',
  '[role="menuitem"]',
  '[role="option"]',
  '[role="checkbox"]',
  '[role="radio"]',
  '[role="switch"]',
  '[role="combobox"]',
  '[role="textbox"]',
  '[role="searchbox"]',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

const DEFAULT_CLICK_SELECTOR = [
  'button',
  'a',
  'summary',
  'input[type="button"]',
  'input[type="submit"]',
  'input[type="reset"]',
  'input[type="checkbox"]',
  'input[type="radio"]',
  '[role="button"]',
  '[role="link"]',
  '[role="tab"]',
  '[role="menuitem"]',
  '[role="option"]',
  '[role="checkbox"]',
  '[role="radio"]',
  '[role="switch"]',
  '[tabindex]:not([tabindex="-1"])',
].join(', ');

const DEFAULT_SCREENSHOT_VIEWPORT = Object.freeze({width: 1280, height: 800});
/**
 * 幕后宿主窗口里的视图尺寸：面板收起时网页按这块桌面视口排版。
 *
 * <p>视图必须挂在一个不显示的窗口里才有真实视口——留在主窗口里一旦不可见，
 * Chromium 就把视口算成 0×0。</p>
 */
const HIDDEN_VIEW_SIZE = Object.freeze({width: 1280, height: 800});

/**
 * browser_query 的页面脚本。
 *
 * <p>脚本体在 electron/page-scripts/query.js：这里只保留入口名，既有调用点与测试继续可用。</p>
 */
function buildQueryScript({customSelector = '', maxItems = 40, defaultSelector = DEFAULT_INTERACTIVE_SELECTOR} = {}) {
  return buildPageScript('query', {customSelector, maxItems, defaultSelector});
}

function normalizeMenuLabels(request) {
  const labels = {...DEFAULT_MENU_LABELS};
  if (!request || typeof request !== 'object') return labels;
  for (const key of MENU_LABEL_KEYS) {
    const value = request[key];
    if (typeof value === 'string' && value.trim() && value.length <= 200) labels[key] = value.trim();
  }
  return labels;
}

function normalizeTargetUrl(value) {
  if (typeof value !== 'string' || !value.trim()) throw new Error('目标页面地址不能为空');
  let url;
  try { url = new URL(value.trim()); } catch { throw new Error('目标页面地址格式不正确'); }
  if (!['http:', 'https:'].includes(url.protocol)) throw new Error('页面地址必须使用 http/https 协议');
  if (url.username || url.password) throw new Error('页面地址不能包含账号密码');
  return url.href;
}

function normalizeTargetOrigin(value) {
  return new URL(normalizeTargetUrl(value)).origin;
}

function normalizeGeneration(value) {
  if (!Number.isSafeInteger(value) || value <= 0) throw new Error('页面预览序号不正确');
  return value;
}

function normalizeLayout(request) {
  const bounds = request && request.bounds;
  if (!bounds || !['x', 'y', 'width', 'height'].every(key => Number.isFinite(bounds[key]) && Math.abs(bounds[key]) <= 100000)) {
    throw new Error('页面预览区域尺寸不正确');
  }
  if (bounds.width < 0 || bounds.height < 0 || typeof request.visible !== 'boolean') throw new Error('页面预览区域状态不正确');
  return {visible: request.visible, bounds: {
    x: Math.round(bounds.x), y: Math.round(bounds.y), width: Math.round(bounds.width), height: Math.round(bounds.height),
  }};
}

function readPngDimensions(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 24) return null;
  if (buffer.subarray(12, 16).toString('ascii') !== 'IHDR') return null;
  return {width: buffer.readUInt32BE(16), height: buffer.readUInt32BE(20)};
}

/** 解析 JPEG SOF0/SOF1/SOF2 帧头尺寸。 */
function readJpegDimensions(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 4 || buffer[0] !== 0xff || buffer[1] !== 0xd8) return null;
  let offset = 2;
  while (offset + 4 <= buffer.length) {
    if (buffer[offset] !== 0xff) break;
    const marker = buffer[offset + 1];
    if (marker === 0xd9 || marker === 0xda) break;
    if (marker === 0x00 || marker === 0x01 || (marker >= 0xd0 && marker <= 0xd7)) {
      offset += 2;
      continue;
    }
    const segLen = buffer.readUInt16BE(offset + 2);
    if (segLen < 2 || offset + 2 + segLen > buffer.length) break;
    if ((marker >= 0xc0 && marker <= 0xc3) || (marker >= 0xc5 && marker <= 0xc7)
      || (marker >= 0xc9 && marker <= 0xcb) || (marker >= 0xcd && marker <= 0xcf)) {
      if (offset + 9 <= buffer.length) {
        return {height: buffer.readUInt16BE(offset + 5), width: buffer.readUInt16BE(offset + 7)};
      }
      break;
    }
    offset += 2 + segLen;
  }
  return null;
}

/** 解析 WebP VP8 / VP8L / VP8X 帧头尺寸。 */
function readWebpDimensions(buffer) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 30) return null;
  if (buffer.subarray(0, 4).toString('ascii') !== 'RIFF' || buffer.subarray(8, 12).toString('ascii') !== 'WEBP') {
    return null;
  }
  const chunk = buffer.subarray(12, 16).toString('ascii');
  if (chunk === 'VP8X' && buffer.length >= 30) {
    const wMinus1 = buffer[24] | (buffer[25] << 8) | (buffer[26] << 16);
    const hMinus1 = buffer[27] | (buffer[28] << 8) | (buffer[29] << 16);
    return {width: wMinus1 + 1, height: hMinus1 + 1};
  }
  if (chunk === 'VP8 ' && buffer.length >= 30) {
    return {width: buffer.readUInt16LE(26) & 0x3fff, height: buffer.readUInt16LE(28) & 0x3fff};
  }
  if (chunk === 'VP8L' && buffer.length >= 25) {
    const bits = buffer.readUInt32LE(21);
    return {width: (bits & 0x3fff) + 1, height: ((bits >> 14) & 0x3fff) + 1};
  }
  return null;
}

/** 读取 PNG / JPEG / WebP 图片尺寸。 */
function readImageDimensions(buffer) {
  return readPngDimensions(buffer) || readJpegDimensions(buffer) || readWebpDimensions(buffer);
}

/**
 * Agent 光晕是否处于激活态。
 *
 * <p>纯判据，快照与遮罩注入共用同一份口径，避免两处各写一半导致状态漂移。</p>
 */
function isAgentGlowActive(tab) {
  return Boolean(tab?.openedByAgent && !tab?.agentGlowDismissed);
}

/**
 * 当前标签是否应屏蔽用户键鼠输入：Agent 处于接管态（光晕或忙碌）且未暂停、
 * 且此时不是 Agent 自己正在派发输入。
 */
function isAgentShieldActive(tab) {
  if (!tab || tab.agentPaused || tab.agentDispatching) return false;
  return isAgentGlowActive(tab) || Boolean(tab.agentBusy);
}

module.exports = {
  CHANNELS,
  PARTITION,
  PROJECT_PAGE_LOAD_TIMEOUT_MS,
  VIEW_BG_COLORS,
  DEFAULT_MENU_LABELS,
  MENU_LABEL_KEYS,
  DEFAULT_INTERACTIVE_SELECTOR,
  DEFAULT_CLICK_SELECTOR,
  DEFAULT_SCREENSHOT_VIEWPORT,
  HIDDEN_VIEW_SIZE,
  buildQueryScript,
  normalizeMenuLabels,
  normalizeTargetUrl,
  normalizeTargetOrigin,
  normalizeGeneration,
  normalizeLayout,
  readPngDimensions,
  readImageDimensions,
  isAgentGlowActive,
  isAgentShieldActive,
};
