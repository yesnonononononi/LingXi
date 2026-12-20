/**
 * 页面语义快照核心实现（供 browser_query、动作后增量快照与 browser_evaluate lx.snapshot 共享单真源）。
 *
 * 特性：
 * 1. 通过 common.js 穿透 Open Shadow DOM 与同源 iframe。
 * 2. 默认输出紧凑层级语义树（format="tree"），保留 dialog/form/nav/table/row 等容器上下文，大幅降低 Token。
 * 3. 支持 within 作用域过滤、onlyInViewport 过滤与 changedOnly 增量上报。
 */

function lxBuildSnapshot(rawArgs) {
  const opts = rawArgs || {};
  const defaultSelector = opts.defaultSelector
    || 'a, button, input:not([type="hidden"]), textarea, select, summary, [contenteditable="true"], [contenteditable=""], [role="button"], [role="link"], [role="tab"], [role="menuitem"], [role="option"], [role="checkbox"], [role="radio"], [role="switch"], [role="combobox"], [role="textbox"], [role="searchbox"], [tabindex]:not([tabindex="-1"])';
  const customSelector = lxNormalizeText(opts.customSelector || opts.selector);
  const targetSelector = customSelector || defaultSelector;
  const maxItems = typeof opts.maxItems === 'number' && opts.maxItems > 0 ? Math.min(100, opts.maxItems) : 60;
  const includeDetails = Boolean(opts.includeDetails);
  const format = opts.format === 'json' || includeDetails ? 'json' : 'tree';
  const changedOnly = Boolean(opts.changedOnly);
  const onlyInViewport = Boolean(opts.onlyInViewport);
  const needFullSelectorHint = includeDetails || Boolean(customSelector);

  const scope = lxResolveScope(opts.within);
  if (scope.error) {
    return {
      ok: false,
      error: scope.error,
      staleRef: Boolean(scope.staleRef),
      url: window.location.href,
      title: document.title,
    };
  }

  let nodes = [];
  try {
    nodes = lxQueryAll(targetSelector, scope.root);
  } catch (err) {
    return {
      ok: false,
      error: err && err.message ? err.message : '选择器不合法: ' + targetSelector,
      url: window.location.href,
      title: document.title,
    };
  }

  const viewportWidth = window.innerWidth || document.documentElement.clientWidth || 0;
  const viewportHeight = window.innerHeight || document.documentElement.clientHeight || 0;

  const snapshotFingerprint = item => {
    const stable = {...item};
    delete stable.inViewport;
    delete stable.index;
    delete stable.className;
    delete stable.selectorHint;
    return JSON.stringify(stable);
  };

  const isUnique = sel => {
    try {
      return document.querySelectorAll(sel).length === 1;
    } catch {
      return false;
    }
  };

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

  const inViewNodes = [];
  const outViewNodes = [];
  for (let i = 0; i < nodes.length; i++) {
    const el = nodes[i];
    if (!lxIsVisible(el)) continue;
    const rect = lxGetViewportRect(el);
    const inViewport = rect.bottom > 0 && rect.right > 0 && rect.top < viewportHeight && rect.left < viewportWidth;
    if (onlyInViewport && !inViewport) continue;
    if (inViewport || customSelector) inViewNodes.push({el, inViewport});
    else outViewNodes.push({el, inViewport});
  }
  const ordered = customSelector ? inViewNodes : inViewNodes.concat(outViewNodes);

  lxPruneRefs();
  const store = lxRefStore();

  const items = [];
  const itemEntries = [];
  for (let i = 0; i < ordered.length && items.length < maxItems; i++) {
    const {el, inViewport} = ordered[i];
    const refId = lxBindRef(el);
    const tag = el.tagName.toLowerCase();
    const type = el.getAttribute('type') || '';
    const role = lxInferRole(el);
    const ariaLabel = el.getAttribute('aria-label') || '';
    const label = lxResolveLabel(el);
    const placeholder = el.getAttribute('placeholder') || '';
    const href = el.getAttribute('href') || '';
    const value = lxResolveValue(el);
    const text = lxNormalizeText(el.innerText || el.textContent).slice(0, 100);
    const name = el.getAttribute('name') || '';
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
    if (role && role !== tag) item.role = role;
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
    if (format === 'json') {
      const selectorHint = buildSelectorHint(el, needFullSelectorHint);
      if (selectorHint) item.selectorHint = selectorHint;
    }

    if (tag === 'input' && (type === 'checkbox' || type === 'radio')) {
      item.checked = Boolean(el.checked);
    } else if (ariaChecked === 'true' || ariaChecked === 'false') {
      item.checked = ariaChecked === 'true';
    }
    if (ariaSelected === 'true' || ariaSelected === 'false') item.selected = ariaSelected === 'true';
    if (ariaExpanded === 'true' || ariaExpanded === 'false') item.expanded = ariaExpanded === 'true';

    const fingerprint = snapshotFingerprint(item);
    if (changedOnly && store.reported.get(refId) === fingerprint) continue;
    store.reported.set(refId, fingerprint);
    items.push(item);
    itemEntries.push({el, item, role});
  }

  /** 沿 DOM / ShadowRoot / 同源 iframe 向上收集语义容器链（如 dialog/form/nav/table/row）。 */
  const CONTAINER_ROLES = new Set([
    'dialog', 'alertdialog', 'form', 'navigation', 'main', 'region',
    'tabpanel', 'menu', 'listbox', 'table', 'row', 'listitem', 'article',
  ]);
  const parentAcrossBoundaries = node => {
    if (!node) return null;
    if (node.parentElement) return node.parentElement;
    const root = typeof node.getRootNode === 'function' ? node.getRootNode() : null;
    if (root && root.host) return root.host;
    const win = node.ownerDocument ? node.ownerDocument.defaultView : null;
    if (win && win !== window) {
      try { return win.frameElement || null; } catch { return null; }
    }
    return null;
  };
  const describeContainer = el => {
    const r = lxInferRole(el);
    if (!CONTAINER_ROLES.has(r)) return null;
    let cname = lxNormalizeText(el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title')));
    if (!cname && (r === 'dialog' || r === 'alertdialog' || r === 'region' || r === 'article')) {
      const heading = el.querySelector && el.querySelector('h1, h2, h3, [role="heading"]');
      if (heading) cname = lxNormalizeText(heading.innerText || heading.textContent).slice(0, 48);
    }
    if (!cname && r === 'row') {
      const firstCell = el.querySelector && el.querySelector('th, td');
      if (firstCell) cname = lxNormalizeText(firstCell.innerText || firstCell.textContent).slice(0, 36);
    }
    return {role: r, name: cname.slice(0, 48)};
  };
  const escapeInline = s => String(s || '').replace(/"/g, '\\"').slice(0, 72);
  const formatLeafLine = ({item, role}) => {
    const displayName = item.label || item.text || item.placeholder || item.ariaLabel || item.name || item.id || '';
    const parts = [role];
    if (displayName) parts.push('"' + escapeInline(displayName) + '"');
    parts.push('[ref=' + item.ref + ']');
    if (item.value !== undefined && item.value !== '') parts.push('value="' + escapeInline(item.value) + '"');
    if (item.placeholder && item.placeholder !== displayName) parts.push('placeholder="' + escapeInline(item.placeholder) + '"');
    if (item.checked === true) parts.push('checked');
    if (item.selected === true) parts.push('selected');
    if (item.expanded === true) parts.push('expanded');
    if (item.disabled) parts.push('disabled');
    if (!item.inViewport) parts.push('offscreen');
    return parts.join(' ');
  };

  const renderTree = () => {
    const rootNode = {children: [], byEl: new Map()};
    for (let i = 0; i < itemEntries.length; i++) {
      const entry = itemEntries[i];
      const chain = [];
      let cur = parentAcrossBoundaries(entry.el);
      while (cur && cur !== scope.root && cur !== document.body && cur !== document.documentElement) {
        const desc = describeContainer(cur);
        if (desc) chain.unshift({el: cur, desc});
        cur = parentAcrossBoundaries(cur);
      }
      let cursor = rootNode;
      for (let c = 0; c < chain.length; c++) {
        const {el: cel, desc} = chain[c];
        let child = cursor.byEl.get(cel);
        if (!child) {
          child = {
            kind: 'container',
            label: desc.name ? desc.role + ' "' + escapeInline(desc.name) + '"' : desc.role,
            children: [],
            byEl: new Map(),
          };
          cursor.byEl.set(cel, child);
          cursor.children.push(child);
        }
        cursor = child;
      }
      cursor.children.push({kind: 'leaf', line: formatLeafLine(entry)});
    }
    const lines = [];
    const emit = (node, depth) => {
      const indent = '  '.repeat(depth);
      for (let i = 0; i < node.children.length; i++) {
        const child = node.children[i];
        if (child.kind === 'leaf') {
          lines.push(indent + '- ' + child.line);
        } else {
          lines.push(indent + '- ' + child.label + ':');
          emit(child, depth + 1);
        }
      }
    };
    emit(rootNode, 0);
    return lines.join('\n');
  };

  const extractViewportText = () => {
    const root = scope.root === document ? document.body : scope.root;
    if (!root || typeof document.createTreeWalker !== 'function' || typeof NodeFilter === 'undefined') return '';
    const parts = [];
    let totalLen = 0;
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    let node = walker.nextNode();
    while (node && totalLen < 1200) {
      const parent = node.parentElement;
      if (parent && !['SCRIPT', 'STYLE', 'NOSCRIPT'].includes(parent.tagName)) {
        const normalized = lxNormalizeText(node.nodeValue);
        if (normalized) {
          const rect = lxGetViewportRect(parent);
          if (rect.width > 0 && rect.height > 0 && rect.bottom > 0 && rect.top < viewportHeight) {
            parts.push(normalized);
            totalLen += normalized.length + 1;
          }
        }
      }
      node = walker.nextNode();
    }
    return parts.join(' ').slice(0, 1200);
  };

  const scrollRoot = document.scrollingElement || document.documentElement;
  const scrollY = Math.round((scrollRoot && scrollRoot.scrollTop) || window.scrollY || 0);
  const scrollHeight = Math.round((scrollRoot && scrollRoot.scrollHeight) || 0);
  const clientHeight = Math.round((scrollRoot && scrollRoot.clientHeight) || viewportHeight || 0);
  const atBottom = scrollHeight > 0 ? (scrollY + clientHeight >= scrollHeight - 2) : true;

  let textExcerpt = '';
  if (!changedOnly) {
    if (scrollY > 50 || scope.root !== document) {
      textExcerpt = extractViewportText();
    }
    if (!textExcerpt) {
      const textRoot = scope.root === document ? document.body : scope.root;
      textExcerpt = lxNormalizeText(textRoot && textRoot.innerText).slice(0, 1200);
    }
  }

  const removedRefs = store.removed.splice(0, store.removed.length);
  const base = {
    url: window.location.href,
    title: document.title,
    format,
    totalMatched: nodes.length,
    visibleCount: ordered.length,
    scroll: {
      y: scrollY,
      height: scrollHeight,
      viewportHeight: clientHeight,
      atBottom,
    },
    ...(changedOnly ? {changedOnly: true} : {textExcerpt}),
    ...(removedRefs.length ? {removedRefs} : {}),
    truncated: ordered.length > items.length,
  };

  if (format === 'tree') {
    base.tree = renderTree();
    base.elementCount = items.length;
  } else {
    base.elements = items;
  }
  return base;
}
