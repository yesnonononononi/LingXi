/**
 * browser_query 的页面侧实现：列出可见交互元素、稳定 ref、角色状态与页面文本摘要。
 *
 *ref 按元素身份保持稳定：同一元素在后续 query 里还是同一个号，只有新元素才发新号，
 * 号段不回填，旧 ref 最坏只是过期。
 *注入方式见 mcp/page-scripts.cjs：本文件是函数体，拼接 common.js 后作为一个 IIFE 执行。
 */

const targetSelector = args.customSelector || args.defaultSelector;
const nodes = Array.from(document.querySelectorAll(targetSelector));
const viewportWidth = window.innerWidth || document.documentElement.clientWidth || 0;
const viewportHeight = window.innerHeight || document.documentElement.clientHeight || 0;
const includeDetails = Boolean(args.includeDetails);
const needFullSelectorHint = includeDetails || Boolean(args.customSelector);

/** 选择器是否唯一命中，用来判断能不能拿它当稳定 hint。 */
const isUnique = sel => {
  try {
    return document.querySelectorAll(sel).length === 1;
  } catch {
    return false;
  }
};

/** 逐级尝试 #id / data-testid / name / aria-label；仅细节模式才回退三级标签路径。 */
const buildSelectorHint = (el, full) => {
  const tag = el.tagName.toLowerCase();
  if (el.id) {
    const escapedId = typeof CSS !== 'undefined' && CSS.escape ? CSS.escape(el.id) : el.id;
    const idSel = '#' + escapedId;
    if (document.getElementById(el.id) === el && isUnique(idSel)) return idSel;
  }
  const testId = el.getAttribute('data-testid') || el.getAttribute('data-test');
  if (testId) {
    const attr = el.hasAttribute('data-testid') ? 'data-testid' : 'data-test';
    const sel = '[' + attr + '="' + lxEscapeAttr(testId) + '"]';
    if (isUnique(sel)) return sel;
  }
  const name = el.getAttribute('name');
  if (name) {
    const sel = tag + '[name="' + lxEscapeAttr(name) + '"]';
    if (isUnique(sel)) return sel;
  }
  const ariaLabel = el.getAttribute('aria-label');
  if (ariaLabel && ariaLabel.length <= 60) {
    const sel = tag + '[aria-label="' + lxEscapeAttr(ariaLabel) + '"]';
    if (isUnique(sel)) return sel;
  }
  if (!full) return '';
  const parts = [];
  let current = el;
  for (let depth = 0; current && current.nodeType === 1 && depth < 3; depth++) {
    const currentTag = current.tagName.toLowerCase();
    if (currentTag === 'html' || currentTag === 'body') break;
    const parent = current.parentElement;
    if (!parent) {
      parts.unshift(currentTag);
      break;
    }
    const sameTagSiblings = Array.from(parent.children).filter(sibling => sibling.tagName === current.tagName);
    parts.unshift(sameTagSiblings.length > 1
      ? currentTag + ':nth-of-type(' + (sameTagSiblings.indexOf(current) + 1) + ')'
      : currentTag);
    const candidate = parts.join(' > ');
    if (isUnique(candidate)) return candidate;
    current = parent;
  }
  return parts.join(' > ') || tag;
};

/** 取元素的可读标签：优先关联 label，其次 aria-labelledby。 */
const resolveLabel = el => {
  if (el.labels && el.labels.length > 0) {
    const text = lxNormalizeText(el.labels[0].innerText || el.labels[0].textContent);
    if (text) return text.slice(0, 80);
  }
  const labelledBy = el.getAttribute('aria-labelledby');
  if (labelledBy) {
    const refText = labelledBy
      .split(/\s+/)
      .map(id => document.getElementById(id))
      .filter(Boolean)
      .map(node => lxNormalizeText(node.innerText || node.textContent))
      .filter(Boolean)
      .join(' ');
    if (refText) return refText.slice(0, 80);
  }
  return '';
};

/** 取元素当前值；密码只暴露是否已填。 */
const resolveValue = (el, tag, type) => {
  if (tag === 'input') {
    if (type === 'password') return el.value ? '***' : '';
    if (type === 'checkbox' || type === 'radio') return '';
    return String(el.value || '').slice(0, 100);
  }
  if (tag === 'textarea') return String(el.value || '').slice(0, 100);
  if (tag === 'select') {
    const option = el.options && el.selectedIndex >= 0 ? el.options[el.selectedIndex] : null;
    return lxNormalizeText(option ? (option.textContent || option.value) : el.value).slice(0, 100);
  }
  if (el.isContentEditable) return lxNormalizeText(el.innerText || el.textContent).slice(0, 100);
  return '';
};

const inViewNodes = [];
const outViewNodes = [];
for (let i = 0; i < nodes.length; i++) {
  const el = nodes[i];
  if (!lxIsVisible(el)) continue;
  const rect = el.getBoundingClientRect();
  const inViewport = rect.bottom > 0 && rect.right > 0 && rect.top < viewportHeight && rect.left < viewportWidth;
  if (inViewport || args.customSelector) inViewNodes.push({el, inViewport});
  else outViewNodes.push({el, inViewport});
}
const ordered = args.customSelector ? inViewNodes : inViewNodes.concat(outViewNodes);

// 先回收已离场元素的 ref；本轮可见元素沿用稳定表里的号，不往目标页 DOM 写任何属性
lxPruneRefs();

const items = [];
for (let i = 0; i < ordered.length && items.length < args.maxItems; i++) {
  const {el, inViewport} = ordered[i];
  const refId = lxBindRef(el);
  const tag = el.tagName.toLowerCase();
  const type = el.getAttribute('type') || '';
  const role = el.getAttribute('role') || '';
  const ariaLabel = el.getAttribute('aria-label') || '';
  const label = resolveLabel(el);
  const placeholder = el.getAttribute('placeholder') || '';
  const href = el.getAttribute('href') || '';
  const value = resolveValue(el, tag, type);
  const text = lxNormalizeText(el.innerText || el.textContent).slice(0, 100);
  const name = el.getAttribute('name') || '';
  const selectorHint = buildSelectorHint(el, needFullSelectorHint);
  const ariaChecked = el.getAttribute('aria-checked');
  const ariaSelected = el.getAttribute('aria-selected');
  const ariaExpanded = el.getAttribute('aria-expanded');

  const item = {
    ref: refId,
    tag,
    inViewport,
  };
  if (includeDetails) {
    item.index = items.length;
    if (typeof el.className === 'string' && el.className.trim()) {
      item.className = el.className.trim();
    }
  }
  if (role) item.role = role;
  if (el.id) item.id = el.id;
  if (type) item.type = type;
  if (name) item.name = name;
  if (placeholder) item.placeholder = placeholder;
  if (label) item.label = label;
  if (ariaLabel && ariaLabel !== label && ariaLabel !== text) item.ariaLabel = ariaLabel;
  if (href) item.href = href.slice(0, 160);
  if (value !== '') item.value = value;
  if (text) item.text = text;
  if (el.disabled || el.getAttribute('aria-disabled') === 'true') item.disabled = true;
  if (selectorHint) item.selectorHint = selectorHint;

  if (tag === 'input' && (type === 'checkbox' || type === 'radio')) {
    item.checked = Boolean(el.checked);
  } else if (ariaChecked === 'true' || ariaChecked === 'false') {
    item.checked = ariaChecked === 'true';
  }
  if (ariaSelected === 'true' || ariaSelected === 'false') item.selected = ariaSelected === 'true';
  if (ariaExpanded === 'true' || ariaExpanded === 'false') item.expanded = ariaExpanded === 'true';
  items.push(item);
}

/** 滚动后优先提取当前视口内可见文本，避免只看到页头。 */
const extractViewportText = () => {
  const root = document.body;
  if (!root || typeof document.createTreeWalker !== 'function' || typeof NodeFilter === 'undefined') return '';
  const parts = [];
  let totalLen = 0;
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
  let node = walker.nextNode();
  while (node && totalLen < 1500) {
    const parent = node.parentElement;
    if (parent && !['SCRIPT', 'STYLE', 'NOSCRIPT'].includes(parent.tagName)) {
      const normalized = lxNormalizeText(node.nodeValue);
      if (normalized) {
        const rect = parent.getBoundingClientRect();
        if (rect.width > 0 && rect.height > 0 && rect.bottom > 0 && rect.top < viewportHeight) {
          parts.push(normalized);
          totalLen += normalized.length + 1;
        }
      }
    }
    node = walker.nextNode();
  }
  return parts.join(' ').slice(0, 1500);
};

const scrollRoot = document.scrollingElement || document.documentElement;
const scrollY = Math.round((scrollRoot && scrollRoot.scrollTop) || window.scrollY || 0);
const scrollHeight = Math.round((scrollRoot && scrollRoot.scrollHeight) || 0);
const clientHeight = Math.round((scrollRoot && scrollRoot.clientHeight) || viewportHeight || 0);
const atBottom = scrollHeight > 0 ? (scrollY + clientHeight >= scrollHeight - 2) : true;

let textExcerpt = '';
if (scrollY > 50) {
  textExcerpt = extractViewportText();
}
if (!textExcerpt) {
  textExcerpt = lxNormalizeText(document.body && document.body.innerText).slice(0, 1500);
}

return {
  url: window.location.href,
  title: document.title,
  totalMatched: nodes.length,
  visibleCount: ordered.length,
  scroll: {
    y: scrollY,
    height: scrollHeight,
    viewportHeight: clientHeight,
    atBottom,
  },
  elements: items,
  textExcerpt,
  truncated: ordered.length > items.length,
};
