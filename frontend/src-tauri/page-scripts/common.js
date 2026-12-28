/**
 * 页面内公共件：以文本方式拼进每个 page-script 的函数体，不是 Node 模块。
 *
 * 所有辅助函数加 lx 前缀，避免与页面全局冲突；统一提供：
 * 1. Open Shadow DOM + 同源 iframe 穿透遍历（lxCollectRoots / lxQueryAll / lxQueryOne）
 * 2. 跨 iframe 视口坐标修正（lxGetViewportRect / lxCenter / lxIsVisible）
 * 3. 无侵入稳定 ref 表（lxBindRef / lxResolveRef / lxPruneRefs）
 * 4. 语义角色/标签/值解析与统一元素定位器（lxLocateTarget）
 */

/** 折叠空白并裁掉首尾。 */
function lxNormalizeText(value) {
  return String(value == null ? '' : value).trim().replace(/\s+/g, ' ');
}

/** 转义成可安全放进属性选择器的文本。 */
function lxEscapeAttr(value) {
  return String(value).replace(/\\/g, '\\\\').replace(/"/g, '\\"');
}

/**
 * 隔离世界内的元素引用表：元素 → ref 用 WeakMap，ref → 元素用 WeakRef；不往目标页 DOM 写任何属性。
 */
function lxRefStore() {
  const key = '__lx_isolated_refs__';
  if (!globalThis[key]) {
    Object.defineProperty(globalThis, key, {
      value: {byElement: new WeakMap(), byRef: new Map(), nextNumber: 1, reported: new Map(), removed: []},
      configurable: false,
      writable: false,
    });
  }
  return globalThis[key];
}

function lxBindRef(el) {
  const store = lxRefStore();
  let refId = store.byElement.get(el);
  if (!refId) {
    refId = 'e' + store.nextNumber;
    store.nextNumber += 1;
    store.byElement.set(el, refId);
  }
  const known = store.byRef.get(refId);
  if (!known || known.deref() !== el) {
    store.byRef.set(refId, typeof WeakRef === 'function' ? new WeakRef(el) : {deref: () => el});
  }
  return refId;
}

function lxPruneRefs() {
  const store = lxRefStore();
  for (const [refId, ref] of store.byRef) {
    const el = ref.deref();
    if (!el || !el.isConnected) {
      store.byRef.delete(refId);
      if (store.reported.delete(refId)) store.removed.push(refId);
    }
  }
}

function lxResolveRef(refId) {
  const store = lxRefStore();
  const ref = store.byRef.get(refId);
  if (!ref) return null;
  const el = ref.deref();
  if (!el || !el.isConnected) {
    store.byRef.delete(refId);
    store.reported.delete(refId);
    return null;
  }
  return el;
}

/** 递归收集主文档、Open Shadow DOM 与同源 iframe 的可查询根节点（自动跳过跨域 iframe）。 */
function lxCollectRoots(scopeRoot) {
  const start = scopeRoot || document;
  const roots = [];
  const seen = new Set();
  const visit = root => {
    if (!root || seen.has(root)) return;
    seen.add(root);
    roots.push(root);
    if (root.nodeType === 1 && root.shadowRoot) {
      visit(root.shadowRoot);
    }
    let all = [];
    try {
      all = root.querySelectorAll('*');
    } catch {
      return;
    }
    for (let i = 0; i < all.length; i++) {
      const node = all[i];
      if (node.shadowRoot) visit(node.shadowRoot);
      const tag = node.tagName;
      if (tag === 'IFRAME' || tag === 'FRAME') {
        try {
          if (node.contentDocument) visit(node.contentDocument);
        } catch {
          // 跨域 iframe 忽略
        }
      }
    }
  };
  visit(start);
  return roots;
}

/** 穿透 Shadow DOM 与同源 iframe 执行 querySelectorAll，按文档顺序去重返回。 */
function lxQueryAll(selector, scopeRoot) {
  const roots = lxCollectRoots(scopeRoot);
  const out = [];
  const seen = new Set();
  for (let r = 0; r < roots.length; r++) {
    const root = roots[r];
    if (r === 0 && scopeRoot && scopeRoot.nodeType === 1) {
      try {
        if (typeof scopeRoot.matches === 'function' && scopeRoot.matches(selector)) {
          seen.add(scopeRoot);
          out.push(scopeRoot);
        }
      } catch {
        throw new Error('选择器不合法: ' + selector);
      }
    }
    let matched;
    try {
      matched = root.querySelectorAll(selector);
    } catch {
      throw new Error('选择器不合法: ' + selector);
    }
    for (let i = 0; i < matched.length; i++) {
      const el = matched[i];
      if (!seen.has(el)) {
        seen.add(el);
        out.push(el);
      }
    }
  }
  return out;
}

function lxQueryOne(selector, scopeRoot) {
  const list = lxQueryAll(selector, scopeRoot);
  return list.length > 0 ? list[0] : null;
}

/** 计算元素所在同源 iframe 链相对顶层视口的累积偏移量。 */
function lxFrameOffset(el) {
  let dx = 0;
  let dy = 0;
  let curWin = el && el.ownerDocument ? el.ownerDocument.defaultView : window;
  let guard = 0;
  while (curWin && curWin !== window && guard < 12) {
    guard += 1;
    let frameEl = null;
    try {
      frameEl = curWin.frameElement;
    } catch {
      break;
    }
    if (!frameEl) break;
    const rect = frameEl.getBoundingClientRect();
    dx += rect.left;
    dy += rect.top;
    curWin = frameEl.ownerDocument ? frameEl.ownerDocument.defaultView : null;
  }
  return {dx, dy};
}

/** 元素在顶层视口坐标系下的包围盒（自动补偿同源 iframe 偏移）。 */
function lxGetViewportRect(el) {
  const rect = el.getBoundingClientRect();
  const {dx, dy} = lxFrameOffset(el);
  return {
    left: rect.left + dx,
    top: rect.top + dy,
    right: rect.right + dx,
    bottom: rect.bottom + dy,
    width: rect.width,
    height: rect.height,
  };
}

/** 元素是否可见（display/visibility/opacity/尺寸与祖先裁切判断，兼容 iframe 内部 window）。 */
function lxIsVisible(el) {
  if (!el || !el.isConnected) return false;
  const win = (el.ownerDocument && el.ownerDocument.defaultView) || window;
  const style = win.getComputedStyle(el);
  if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
  const rect = el.getBoundingClientRect();
  if (rect.width <= 0 || rect.height <= 0) return false;

  // 向上检查非滚动裁切与透明祖先（过滤 SPA 缓存旧路由、折叠面板与 opacity:0 容器）
  // 遵循 CSS 包含块规则：position:fixed 逃逸常规裁切；position:absolute 逃逸非定位（static）祖先的 overflow 裁切
  let skipOverflowClip = style.position === 'fixed';
  let inAbsoluteEscape = style.position === 'absolute';
  let cur = el.parentElement;
  let depth = 0;
  while (cur && cur.tagName !== 'BODY' && cur.tagName !== 'HTML' && depth < 12) {
    depth += 1;
    const cs = win.getComputedStyle(cur);
    if (cs.display === 'none' || cs.visibility === 'hidden' || cs.opacity === '0') return false;
    const curPos = cs.position || 'static';
    if (!skipOverflowClip) {
      if (inAbsoluteEscape && curPos === 'static') {
        // 绝对定位元素的包含块在该 static 祖先之上，该祖先的 overflow 不会裁切它
      } else {
        inAbsoluteEscape = false;
        const ox = cs.overflowX || cs.overflow;
        const oy = cs.overflowY || cs.overflow;
        const clipX = ox === 'hidden' || ox === 'clip';
        const clipY = oy === 'hidden' || oy === 'clip';
        if (clipX || clipY) {
          const cr = cur.getBoundingClientRect();
          if (clipX && (cr.width <= 0 || rect.right <= cr.left + 0.5 || rect.left >= cr.right - 0.5)) {
            return false;
          }
          if (clipY && (cr.height <= 0 || rect.bottom <= cr.top + 0.5 || rect.top >= cr.bottom - 0.5)) {
            return false;
          }
        }
        if (curPos === 'fixed') skipOverflowClip = true;
        else if (curPos === 'absolute') inAbsoluteEscape = true;
      }
    }
    cur = cur.parentElement;
  }
  return true;
}

/**
 * 解析当前页面的主滚动容器：文档存在明显可滚余量时优先文档根；若文档不可滚或仅有微溢出
 * （如 SPA 布局 2-3px 边框溢出），则择优定位视口内面积最大且可滚距离更大的可见垂直滚动容器。
 */
function lxResolveScrollRoot() {
  const docRoot = document.scrollingElement || document.documentElement;
  const vw = window.innerWidth || (document.documentElement && document.documentElement.clientWidth) || 0;
  const vh = window.innerHeight || (document.documentElement && document.documentElement.clientHeight) || 0;
  const docScrollable = docRoot ? Math.max(0, (docRoot.scrollHeight || 0) - (docRoot.clientHeight || 0)) : 0;
  if (docRoot && docScrollable > Math.max(40, vh * 0.15)) {
    return {el: docRoot, isDocument: true};
  }
  if (vw <= 0 || vh <= 0 || !document.body) {
    return {el: docRoot, isDocument: true};
  }
  const minW = Math.min(200, vw * 0.35);
  const minH = Math.min(200, vh * 0.35);
  let best = null;
  let bestArea = 0;
  const candidates = document.body.querySelectorAll('div, main, section, article, aside, ul, ol');
  for (let i = 0; i < candidates.length; i++) {
    const el = candidates[i];
    const elScrollable = el.scrollHeight - el.clientHeight;
    if (elScrollable <= Math.max(10, docScrollable + 40)) continue;
    if (el.clientWidth < minW || el.clientHeight < minH) continue;
    const rect = el.getBoundingClientRect();
    const visW = Math.min(rect.right, vw) - Math.max(rect.left, 0);
    const visH = Math.min(rect.bottom, vh) - Math.max(rect.top, 0);
    if (visW < minW || visH < minH) continue;
    const area = visW * visH;
    if (area <= bestArea) continue;
    const cs = window.getComputedStyle(el);
    const oy = cs.overflowY || cs.overflow || '';
    if (oy !== 'auto' && oy !== 'scroll' && oy !== 'overlay') continue;
    if (!lxIsVisible(el)) continue;
    best = el;
    bestArea = area;
  }
  return best ? {el: best, isDocument: false} : {el: docRoot, isDocument: true};
}

/** 元素在顶层视口中的几何中心，供原生 CDP 鼠标事件定位。 */
function lxCenter(el) {
  const rect = lxGetViewportRect(el);
  return {
    x: Math.round(rect.left + rect.width / 2),
    y: Math.round(rect.top + rect.height / 2),
  };
}

/** 推断元素的显式或隐式语义角色。 */
function lxInferRole(el) {
  const explicit = lxNormalizeText(el.getAttribute && el.getAttribute('role')).toLowerCase();
  if (explicit) return explicit;
  const tag = (el.tagName || '').toLowerCase();
  if (tag === 'a' && el.hasAttribute('href')) return 'link';
  if (tag === 'button' || tag === 'summary') return 'button';
  if (tag === 'textarea') return 'textbox';
  if (tag === 'select') return 'combobox';
  if (tag === 'dialog') return 'dialog';
  if (tag === 'form') return 'form';
  if (tag === 'nav') return 'navigation';
  if (tag === 'main') return 'main';
  if (tag === 'table') return 'table';
  if (tag === 'tr') return 'row';
  if (tag === 'li') return 'listitem';
  if (tag === 'input') {
    const t = (el.getAttribute('type') || 'text').toLowerCase();
    if (t === 'checkbox') return 'checkbox';
    if (t === 'radio') return 'radio';
    if (t === 'search') return 'searchbox';
    if (t === 'button' || t === 'submit' || t === 'reset' || t === 'image') return 'button';
    return 'textbox';
  }
  if (el.isContentEditable) return 'textbox';
  return tag;
}

/** 取元素的可读标签：关联 label > aria-labelledby > aria-label > placeholder > title。 */
function lxResolveLabel(el) {
  if (!el) return '';
  if (el.labels && el.labels.length > 0) {
    const text = lxNormalizeText(el.labels[0].innerText || el.labels[0].textContent);
    if (text) return text.slice(0, 80);
  }
  const labelledBy = el.getAttribute && el.getAttribute('aria-labelledby');
  if (labelledBy) {
    const rootNode = typeof el.getRootNode === 'function' ? el.getRootNode() : el.ownerDocument;
    const doc = el.ownerDocument || document;
    const refText = labelledBy
      .split(/\s+/)
      .map(id => (rootNode && typeof rootNode.getElementById === 'function' ? rootNode.getElementById(id) : null) || doc.getElementById(id))
      .filter(Boolean)
      .map(node => lxNormalizeText(node.innerText || node.textContent))
      .filter(Boolean)
      .join(' ');
    if (refText) return refText.slice(0, 80);
  }
  const ariaLabel = lxNormalizeText(el.getAttribute && el.getAttribute('aria-label'));
  if (ariaLabel) return ariaLabel.slice(0, 80);
  const placeholder = lxNormalizeText(el.getAttribute && el.getAttribute('placeholder'));
  if (placeholder) return placeholder.slice(0, 80);
  const title = lxNormalizeText(el.getAttribute && el.getAttribute('title'));
  if (title) return title.slice(0, 80);
  return '';
}

/** 密码输入框判据：只读浏览器归一的 type，不看 name/id/placeholder 等文案线索。 */
function lxIsPasswordInput(el) {
  return Boolean(el && el.tagName === 'INPUT' && String(el.type || '').toLowerCase() === 'password');
}

/** 取元素当前值；密码只暴露是否已填。 */
function lxResolveValue(el) {
  if (!el) return '';
  const tag = (el.tagName || '').toLowerCase();
  const type = (el.getAttribute && el.getAttribute('type')) || '';
  if (tag === 'input') {
    if (lxIsPasswordInput(el)) return el.value ? '***' : '';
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
}

/** 解析 within 容器作用域（支持 ref 如 e8 或 CSS 选择器）。 */
function lxResolveScope(within) {
  const raw = lxNormalizeText(within);
  if (!raw) return {root: document, error: '', staleRef: false};
  if (/^e\d+$/.test(raw)) {
    const el = lxResolveRef(raw);
    if (!el) {
      return {root: null, error: 'within ref ' + raw + ' 已失效，请重新调用 browser_query', staleRef: true};
    }
    return {root: el, error: '', staleRef: false};
  }
  try {
    const el = lxQueryOne(raw, document);
    if (!el) return {root: null, error: '未找到 within 容器: ' + raw, staleRef: false};
    return {root: el, error: '', staleRef: false};
  } catch (err) {
    return {root: null, error: err && err.message ? err.message : 'within 选择器不合法: ' + raw, staleRef: false};
  }
}

/** 按序号挑元素：优先可见元素，index 越界返回 null。 */
function lxPickIndexed(nodes, index) {
  const visible = nodes.filter(lxIsVisible);
  const candidates = visible.length > 0 ? visible : nodes;
  return {el: candidates[index] || null, matchedCount: nodes.length, visibleCount: visible.length};
}

/**
 * 统一语义定位器（供 click / fill / press_key / evaluate.lx 复用，避免多处漂移）。
 *
 * 支持：{ ref, selector, text, role, name, label, placeholder, within, index, defaultSelector }
 */
function lxLocateTarget(spec) {
  const opts = spec || {};
  const rawRef = lxNormalizeText(opts.ref);
  if (rawRef) {
    const el = lxResolveRef(rawRef);
    return el
      ? {el, staleRef: false, error: '', matchedCount: 1, visibleCount: lxIsVisible(el) ? 1 : 0}
      : {
          el: null,
          staleRef: true,
          error: 'ref ' + rawRef + ' 已失效（页面可能已刷新或元素已移除），请重新调用 browser_query',
          matchedCount: 0,
          visibleCount: 0,
        };
  }

  const scope = lxResolveScope(opts.within);
  if (scope.error) {
    return {el: null, staleRef: Boolean(scope.staleRef), error: scope.error, matchedCount: 0, visibleCount: 0};
  }

  const rawSelector = lxNormalizeText(opts.selector);
  const rawRole = lxNormalizeText(opts.role).toLowerCase();
  const rawLabel = lxNormalizeText(opts.label).toLowerCase();
  const rawPlaceholder = lxNormalizeText(opts.placeholder).toLowerCase();
  const rawText = lxNormalizeText(opts.text || opts.name).toLowerCase();
  const baseSelector = rawSelector || opts.defaultSelector || '*';

  if (!rawSelector && !rawRole && !rawLabel && !rawPlaceholder && !rawText) {
    return {
      el: null,
      staleRef: false,
      error: 'ref、selector、role、label、placeholder、text 不能同时为空',
      matchedCount: 0,
      visibleCount: 0,
    };
  }

  let nodes = [];
  try {
    nodes = lxQueryAll(baseSelector, scope.root);
  } catch (err) {
    return {
      el: null,
      staleRef: false,
      error: err && err.message ? err.message : '选择器不合法: ' + baseSelector,
      matchedCount: 0,
      visibleCount: 0,
    };
  }

  if (rawRole) {
    nodes = nodes.filter(node => lxInferRole(node) === rawRole);
  }
  if (rawLabel) {
    nodes = nodes.filter(node => lxResolveLabel(node).toLowerCase().includes(rawLabel));
  }
  if (rawPlaceholder) {
    nodes = nodes.filter(node => lxNormalizeText(node.getAttribute && node.getAttribute('placeholder')).toLowerCase().includes(rawPlaceholder));
  }
  if (rawText) {
    nodes = nodes.filter(node => {
      const hay = [
        node.innerText || node.textContent || '',
        lxResolveLabel(node),
        node.value != null ? String(node.value) : '',
      ].map(lxNormalizeText).join(' ').toLowerCase();
      return hay.includes(rawText);
    });
  }

  const targetIndex = typeof opts.index === 'number' && opts.index >= 0 ? opts.index : 0;
  const picked = lxPickIndexed(nodes, targetIndex);
  if (!picked.el) {
    const hint = rawSelector || rawLabel || rawPlaceholder || rawText || rawRole;
    return {
      el: null,
      staleRef: false,
      error: '未找到匹配元素: ' + hint + '（命中 ' + picked.matchedCount + ' 个，可见 ' + picked.visibleCount + ' 个）。可用 browser_query 查看当前页面快照',
      matchedCount: picked.matchedCount,
      visibleCount: picked.visibleCount,
    };
  }
  return {
    el: picked.el,
    staleRef: false,
    error: '',
    matchedCount: picked.matchedCount,
    visibleCount: picked.visibleCount,
  };
}

/** 兼容旧调用的薄包装。 */
function lxLocate(rawRef, rawSelector) {
  return lxLocateTarget({ref: rawRef, selector: rawSelector});
}

function lxLocateIndexed(rawRef, rawSelector, index) {
  return lxLocateTarget({ref: rawRef, selector: rawSelector, index});
}

/** 元素的值长度，用于校验输入是否真的写进去了。 */
function lxValueLength(el) {
  const value = el.value != null ? el.value : el.textContent;
  return String(value == null ? '' : value).length;
}

/** 元素摘要，回给模型做确认。 */
function lxDescribe(el) {
  return {
    ref: lxBindRef(el),
    tag: el.tagName.toLowerCase(),
    role: lxInferRole(el),
    id: el.id || '',
    className: typeof el.className === 'string' ? el.className : '',
    valueLength: lxValueLength(el),
  };
}

/** 统一向 input / textarea / select / contenteditable 写值并派发 input/change 事件（供 fill 降级与 lx.fill 共享）。 */
function lxApplyElementValue(el, value, clear) {
  const textValue = value == null ? '' : String(value);
  const shouldClear = clear !== false;
  if (el.isContentEditable) {
    el.textContent = shouldClear ? textValue : ((el.textContent || '') + textValue);
    el.dispatchEvent(new InputEvent('input', {bubbles: true, data: textValue, inputType: 'insertText'}));
    return;
  }
  if (el.tagName === 'SELECT') {
    const options = Array.from(el.options || []);
    const hit = options.find(o => o.value === textValue)
      || options.find(o => lxNormalizeText(o.textContent) === textValue)
      || options.find(o => lxNormalizeText(o.textContent).includes(textValue));
    const resolved = hit ? hit.value : textValue;
    const desc = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value');
    if (desc && desc.set) desc.set.call(el, resolved);
    else el.value = resolved;
    el.dispatchEvent(new Event('input', {bubbles: true}));
    el.dispatchEvent(new Event('change', {bubbles: true}));
    return;
  }
  const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  const desc = Object.getOwnPropertyDescriptor(proto, 'value');
  const nextVal = shouldClear ? textValue : ((el.value || '') + textValue);
  if (desc && desc.set) desc.set.call(el, nextVal);
  else el.value = nextVal;
  el.dispatchEvent(new Event('input', {bubbles: true}));
  el.dispatchEvent(new Event('change', {bubbles: true}));
}
