/**
 * 页面内公共件：以文本方式拼进每个 page-script 的函数体，不是 Node 模块。
 *
 *拼装由 mcp/page-scripts.cjs 完成，所以这里只能用 function 声明（提升可见），
 * 不要用 import/export，也不要 require。所有名字加 lx 前缀，避免与页面全局冲突。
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
 *
 * {@code reported} 是每个 ref 上一次回报给模型的元素指纹，{@code removed} 是离场时攒下的待通报 ref——
 * 两者一起支撑「动作后只报变化」，模型不用为了看结果再单独查一次页面。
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

/**
 * 取元素的稳定 ref：同一元素跨多次 query 复用同一 id，只有没见过的元素才发新号。
 *
 * 号段只增不回填，元素离场后它的 ref 永久失效（lxResolveRef 返回 null），
 * 不会被后到的新元素顶替——模型手里的旧 ref 最坏只是过期，不会指到别人身上。
 */
function lxBindRef(el) {
  const store = lxRefStore();
  let refId = store.byElement.get(el);
  if (!refId) {
    refId = 'e' + store.nextNumber;
    store.nextNumber += 1;
    store.byElement.set(el, refId);
  }
  // 元素脱附被回收后又被接回文档时会重新挂上来，此时 byRef 里可能已经没有这条
  const known = store.byRef.get(refId);
  if (!known || known.deref() !== el) {
    store.byRef.set(refId, typeof WeakRef === 'function' ? new WeakRef(el) : {deref: () => el});
  }
  return refId;
}

/** 回收已脱附（或被 GC）元素的 ref，避免长驻页面里只增不减；回报过的 ref 同时记进离场名单。 */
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

/** 按 refId 取回仍在文档中的元素；已脱附或被 GC 则回收并返回 null。 */
function lxResolveRef(refId) {
  const store = lxRefStore();
  const ref = store.byRef.get(refId);
  if (!ref) return null;
  const el = ref.deref();
  if (!el || !el.isConnected) {
    store.byRef.delete(refId);
    // 模型已经拿到 REF_STALE，不必再进离场名单，只需把已上报指纹一起清掉
    store.reported.delete(refId);
    return null;
  }
  return el;
}

/** 元素是否可见（display/visibility/尺寸三重判断）。 */
function lxIsVisible(el) {
  if (!el) return false;
  const style = window.getComputedStyle(el);
  if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') return false;
  const rect = el.getBoundingClientRect();
  return rect.width > 0 && rect.height > 0;
}

/** 元素几何中心，供原生鼠标事件定位。 */
function lxCenter(el) {
  const rect = el.getBoundingClientRect();
  return {
    x: Math.round(rect.left + rect.width / 2),
    y: Math.round(rect.top + rect.height / 2),
  };
}

/**
 * 按 ref 或 selector 定位元素，ref 优先。
 *
 * @param rawRef 上一次 browser_query 返回的 ref
 * @param rawSelector 模型给的 CSS 选择器
 * @returns {el, error} 二者取其一；error 已是给模型看的文案
 */
function lxLocate(rawRef, rawSelector) {
  if (rawRef) {
    const el = lxResolveRef(rawRef);
    return el
      ? {el, staleRef: false, error: ''}
      : {el: null, staleRef: true, error: 'ref ' + rawRef + ' 已失效（页面可能已刷新或元素已移除），请重新调用 browser_query'};
  }
  if (!rawSelector) return {el: null, staleRef: false, error: 'ref 与 selector 至少要给一个'};
  try {
    return {el: document.querySelector(rawSelector), staleRef: false, error: ''};
  } catch (error) {
    return {el: null, staleRef: false, error: '选择器不合法: ' + rawSelector};
  }
}

/**
 * 按 ref 或 selector + index 定位元素，供 fill / pressKey 复用。
 *
 * @param rawRef 上一次 browser_query 返回的 ref
 * @param rawSelector CSS 选择器
 * @param index 同选择器多命中时的序号
 */
function lxLocateIndexed(rawRef, rawSelector, index) {
  if (rawRef) {
    const located = lxLocate(rawRef, '');
    return {el: located.el, staleRef: Boolean(located.staleRef), error: located.error, matchedCount: located.el ? 1 : 0};
  }
  if (!rawSelector) return {el: null, staleRef: false, error: 'ref 与 selector 至少要给一个', matchedCount: 0};
  let nodes = [];
  try {
    nodes = Array.from(document.querySelectorAll(rawSelector));
  } catch {
    return {el: null, staleRef: false, error: '选择器不合法: ' + rawSelector, matchedCount: 0};
  }
  const picked = lxPickIndexed(nodes, index);
  return {
    el: picked.el,
    staleRef: false,
    error: picked.el ? '' : '未找到匹配元素: ' + rawSelector,
    matchedCount: picked.matchedCount,
  };
}

/** 按序号挑元素：优先可见元素，index 越界返回 null。 */
function lxPickIndexed(nodes, index) {
  const visible = nodes.filter(lxIsVisible);
  const candidates = visible.length > 0 ? visible : nodes;
  return {el: candidates[index] || null, matchedCount: nodes.length, visibleCount: visible.length};
}

/** 元素的值长度，用于校验输入是否真的写进去了。 */
function lxValueLength(el) {
  const value = el.value != null ? el.value : el.textContent;
  return String(value == null ? '' : value).length;
}

/** 元素摘要，回给模型做确认。 */
function lxDescribe(el) {
  return {
    tag: el.tagName.toLowerCase(),
    id: el.id || '',
    className: typeof el.className === 'string' ? el.className : '',
    valueLength: lxValueLength(el),
  };
}
