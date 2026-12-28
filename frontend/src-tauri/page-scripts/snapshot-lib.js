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
      invalidSelector: true,
      error: (err && err.message ? err.message : '选择器不合法: ' + targetSelector)
        + '（仅支持标准 CSS 选择器，按可见文本定位请使用 browser_click({ text }) 或省略 selector）',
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
    const testId = el.getAttribute('data-e2e') || el.getAttribute('data-testid') || el.getAttribute('data-test');
    if (testId) {
      const attr = el.hasAttribute('data-e2e')
        ? 'data-e2e'
        : (el.hasAttribute('data-testid') ? 'data-testid' : 'data-test');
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

  // 针对现代 SPA（无 role/tabindex 的可点击卡片、Tab 与显式 testid 操作控件）补采视口内可交互节点；
  // 预算跟随调用方 maxItems，不写死常量，且主内容区优先于 header/nav/aside，避免导航栏吞光配额。
  if (!customSelector) {
    const existingSet = new Set(nodes);
    const maxSupplemental = maxItems;
    const supplemental = [];
    const supplementalSet = new Set();

    const hasCapturedAncestor = el => {
      let p = el.parentElement;
      while (p && p !== scope.root && p !== document.body) {
        if (existingSet.has(p) || supplementalSet.has(p)) return true;
        p = p.parentElement;
      }
      return false;
    };

    const hasCapturedDescendant = el => {
      for (let i = 0; i < supplemental.length; i++) {
        let p = supplemental[i].parentElement;
        while (p && p !== scope.root && p !== document.body) {
          if (p === el) return true;
          p = p.parentElement;
        }
      }
      return false;
    };

    const hasNativeInteractiveDescendant = el => {
      try {
        const inner = el.querySelector('a[href], button, input:not([type="hidden"]), textarea, select, [role="button"], [role="link"], [role="tab"]');
        return Boolean(inner && inner !== el && lxIsVisible(inner));
      } catch {
        return false;
      }
    };

    const canAddSupplemental = (el, requireNoInteractiveChild) => {
      if (!el || existingSet.has(el) || supplementalSet.has(el)) return false;
      if (!lxIsVisible(el)) return false;
      const rect = lxGetViewportRect(el);
      const inVp = rect.bottom > 0 && rect.right > 0 && rect.top < viewportHeight && rect.left < viewportWidth;
      if (!inVp) return false;
      if (rect.width < 16 || rect.height < 16) return false;
      if (viewportWidth > 0 && viewportHeight > 0 && rect.width > viewportWidth * 0.92 && rect.height > viewportHeight * 0.85) {
        return false;
      }
      if (hasCapturedAncestor(el)) return false;
      if (hasCapturedDescendant(el)) return false;
      if (requireNoInteractiveChild && hasNativeInteractiveDescendant(el)) return false;
      return true;
    };

    // 1) 高信号：显式 testid / onclick 交互控件（全量与增量快照均保留）
    let taggedNodes = [];
    try {
      taggedNodes = lxQueryAll('[data-testid], [data-test], [data-e2e], [onclick]', scope.root);
    } catch {
      taggedNodes = [];
    }
    for (let i = 0; i < taggedNodes.length && supplemental.length < maxSupplemental; i++) {
      const el = taggedNodes[i];
      if (!canAddSupplemental(el, true)) continue;
      supplemental.push(el);
      supplementalSet.add(el);
    }

    // 2) 次高信号：视口内声明了 cursor: pointer 的最外层卡片/标签（排除继承父级 pointer 的子元素）
    // 增量快照（changedOnly）跳过该全量扫描，避免高频动作后在超大 DOM 页做 O(N) 遍历；
    // 全量/视口快照中主内容区节点优先于 header/nav/aside 导航栏，防止顶部或侧栏占满配额。
    if (!changedOnly && supplemental.length < maxSupplemental) {
      let pointerCandidates = [];
      try {
        pointerCandidates = lxQueryAll('div, li, article, section, span', scope.root);
      } catch {
        pointerCandidates = [];
      }
      const primaryPointers = [];
      const chromePointers = [];
      for (let i = 0; i < pointerCandidates.length; i++) {
        const el = pointerCandidates[i];
        if (existingSet.has(el) || supplementalSet.has(el)) continue;
        const rect = lxGetViewportRect(el);
        if (rect.width < 20 || rect.height < 20) continue;
        if (rect.bottom <= 0 || rect.right <= 0 || rect.top >= viewportHeight || rect.left >= viewportWidth) continue;
        if (viewportWidth > 0 && viewportHeight > 0 && rect.width > viewportWidth * 0.9 && rect.height > viewportHeight * 0.85) {
          continue;
        }
        const win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
        const cs = win.getComputedStyle(el);
        if (cs.cursor !== 'pointer') continue;
        if (el.parentElement && el.parentElement !== document.body && win.getComputedStyle(el.parentElement).cursor === 'pointer') {
          continue;
        }
        const txt = lxNormalizeText(el.innerText || el.textContent);
        const labelHint = el.getAttribute('aria-label') || el.getAttribute('title') || '';
        if (!txt && !labelHint) continue;
        if (txt.length > 220) continue;
        const isChrome = typeof el.closest === 'function'
          && Boolean(el.closest('header, nav, aside, [role="navigation"], [role="banner"]'));
        if (isChrome) chromePointers.push(el);
        else primaryPointers.push(el);
      }
      const orderedPointers = primaryPointers.concat(chromePointers);
      for (let i = 0; i < orderedPointers.length && supplemental.length < maxSupplemental; i++) {
        const el = orderedPointers[i];
        if (!canAddSupplemental(el, true)) continue;
        supplemental.push(el);
        supplementalSet.add(el);
      }
    }

    if (supplemental.length > 0) {
      nodes = nodes.concat(supplemental);
    }
  }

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

  /**
   * 统一读取控件的标准 ARIA / 组件库语义与状态；
   * 针对 React/Vue/RN-Web 常见的「外层 tabindex/focus 包装节点 + 唯一语义子节点」模式，
   * 当节点自身缺失语义且不含多个交互后代时，向唯一浅层语义子节点或同尺寸直接父节点汇聚一次，跨站通用。
   */
  const readOwnSemantics = node => {
    if (!node || !node.getAttribute) {
      return {ariaLabel: '', testId: '', state: '', ariaPressed: null, ariaCurrent: null};
    }
    return {
      ariaLabel: lxNormalizeText(node.getAttribute('aria-label')).slice(0, 80),
      testId: lxNormalizeText(
        node.getAttribute('data-testid') || node.getAttribute('data-test') || node.getAttribute('data-e2e'),
      ).slice(0, 60),
      state: lxNormalizeText(
        node.getAttribute('data-state') || node.getAttribute('data-e2e-state'),
      ).slice(0, 48),
      ariaPressed: node.getAttribute('aria-pressed'),
      ariaCurrent: node.getAttribute('aria-current'),
    };
  };

  const mergeMissingSemantics = (base, src) => {
    if (!base.ariaLabel && src.ariaLabel) base.ariaLabel = src.ariaLabel;
    if (!base.testId && src.testId) base.testId = src.testId;
    if (!base.state && src.state) base.state = src.state;
    if (base.ariaPressed == null && src.ariaPressed != null) base.ariaPressed = src.ariaPressed;
    if (base.ariaCurrent == null && src.ariaCurrent != null) base.ariaCurrent = src.ariaCurrent;
  };

  const resolveControlSemantics = el => {
    const sem = readOwnSemantics(el);
    const hasMissing = !sem.ariaLabel || !sem.testId || !sem.state || sem.ariaPressed == null;
    if (!hasMissing) return sem;

    // 仅对单控件薄包装层向下汇聚：存在多个不同交互子控件时不向下借用，避免容器串味
    let multiControl = false;
    try {
      const innerInteractive = el.querySelectorAll('a[href], button, input:not([type="hidden"]), textarea, select, [role="button"], [role="link"], [role="tab"]');
      multiControl = innerInteractive.length > 1;
    } catch {
      multiControl = false;
    }
    if (!multiControl && el.children && el.children.length > 0) {
      const semanticChildren = [];
      const inspectShallow = (node, depth) => {
        if (depth > 2 || semanticChildren.length > 2) return;
        const kids = node.children || [];
        for (let k = 0; k < kids.length; k++) {
          const child = kids[k];
          const cs = readOwnSemantics(child);
          if (cs.testId || cs.state || cs.ariaPressed != null || cs.ariaLabel) {
            semanticChildren.push(cs);
          }
          inspectShallow(child, depth + 1);
        }
      };
      inspectShallow(el, 1);
      if (semanticChildren.length === 1) {
        mergeMissingSemantics(sem, semanticChildren[0]);
      }
    }

    // 若直接父节点与当前元素几乎等大（±6px）且只包一层，同样汇聚父级上的 testid/state/aria-pressed
    const parent = el.parentElement;
    if (parent && parent !== document.body && parent !== document.documentElement) {
      const er = el.getBoundingClientRect();
      const pr = parent.getBoundingClientRect();
      if (Math.abs(pr.width - er.width) <= 6 && Math.abs(pr.height - er.height) <= 6) {
        mergeMissingSemantics(sem, readOwnSemantics(parent));
      }
    }
    return sem;
  };

  const items = [];
  const itemEntries = [];
  for (let i = 0; i < ordered.length && items.length < maxItems; i++) {
    const {el, inViewport} = ordered[i];
    const refId = lxBindRef(el);
    const tag = el.tagName.toLowerCase();
    const type = el.getAttribute('type') || '';
    const role = lxInferRole(el);
    const sem = resolveControlSemantics(el);
    const ariaLabel = sem.ariaLabel;
    const label = lxResolveLabel(el) || ariaLabel;
    const placeholder = el.getAttribute('placeholder') || '';
    const href = el.getAttribute('href') || '';
    const value = lxResolveValue(el);
    const text = lxNormalizeText(el.innerText || el.textContent).slice(0, 100);
    const name = el.getAttribute('name') || '';
    const ariaChecked = el.getAttribute('aria-checked');
    const ariaSelected = el.getAttribute('aria-selected');
    const ariaExpanded = el.getAttribute('aria-expanded');
    const testId = sem.testId;
    const controlState = sem.state;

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
    if (testId) item.testId = testId;
    if (controlState) item.state = controlState;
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
    if (sem.ariaPressed === 'true' || sem.ariaPressed === 'false') {
      item.pressed = sem.ariaPressed === 'true';
    } else if (sem.ariaPressed === 'mixed') {
      item.pressed = 'mixed';
    }
    if (sem.ariaCurrent && sem.ariaCurrent !== 'false') {
      item.current = sem.ariaCurrent === 'true' ? true : sem.ariaCurrent;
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
    if (item.testId && item.testId !== displayName) parts.push('testid="' + escapeInline(item.testId) + '"');
    if (item.state) parts.push('state="' + escapeInline(item.state) + '"');
    if (item.checked === true) parts.push('checked');
    if (item.pressed === true) parts.push('pressed');
    else if (item.pressed === 'mixed') parts.push('pressed="mixed"');
    if (item.current === true) parts.push('current');
    else if (typeof item.current === 'string') parts.push('current="' + escapeInline(item.current) + '"');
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

  const extractViewportText = skipFooter => {
    const root = scope.root === document ? document.body : scope.root;
    if (!root || typeof document.createTreeWalker !== 'function' || typeof NodeFilter === 'undefined') return '';
    const parts = [];
    let totalLen = 0;
    let visited = 0;
    const MAX_VISITED_TEXT_NODES = 1500;
    const visibleCache = new Map();
    const isParentVisible = el => {
      if (visibleCache.has(el)) return visibleCache.get(el);
      const ok = lxIsVisible(el);
      visibleCache.set(el, ok);
      return ok;
    };
    const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
    let node = walker.nextNode();
    while (node && totalLen < 1200 && visited < MAX_VISITED_TEXT_NODES) {
      visited += 1;
      const parent = node.parentElement;
      if (parent && !['SCRIPT', 'STYLE', 'NOSCRIPT'].includes(parent.tagName)) {
        if (skipFooter && typeof parent.closest === 'function' && parent.closest('footer, [role="contentinfo"]')) {
          node = walker.nextNode();
          continue;
        }
        const normalized = lxNormalizeText(node.nodeValue);
        if (normalized) {
          // 先用轻量视口包围盒初筛，再查缓存的祖先可见性，避免隐藏旧路由文本逐个跑 12 层样式检查
          const rect = lxGetViewportRect(parent);
          if (
            rect.width > 0
            && rect.height > 0
            && rect.bottom > 0
            && rect.top < viewportHeight
            && rect.right > 0
            && rect.left < viewportWidth
            && isParentVisible(parent)
          ) {
            parts.push(normalized);
            totalLen += normalized.length + 1;
          }
        }
      }
      node = walker.nextNode();
    }
    return parts.join(' ').slice(0, 1200);
  };

  const scrollInfo = lxResolveScrollRoot();
  const scrollRoot = scrollInfo.el || document.scrollingElement || document.documentElement;
  const scrollY = Math.round(
    scrollInfo.isDocument
      ? ((scrollRoot && scrollRoot.scrollTop) || window.scrollY || 0)
      : ((scrollRoot && scrollRoot.scrollTop) || 0),
  );
  const scrollHeight = Math.round((scrollRoot && scrollRoot.scrollHeight) || 0);
  const clientHeight = Math.round((scrollRoot && scrollRoot.clientHeight) || viewportHeight || 0);
  const atBottom = scrollHeight > 0 ? (scrollY + clientHeight >= scrollHeight - 2) : true;
  const scrollPayload = {
    y: scrollY,
    height: scrollHeight,
    viewportHeight: clientHeight,
    atBottom,
  };
  if (!scrollInfo.isDocument && scrollRoot) {
    scrollPayload.container = buildSelectorHint(scrollRoot, false) || scrollRoot.tagName.toLowerCase();
  }

  let textExcerpt = '';
  if (!changedOnly) {
    textExcerpt = extractViewportText(true);
    if (!textExcerpt) {
      textExcerpt = extractViewportText(false);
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
    scroll: scrollPayload,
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
