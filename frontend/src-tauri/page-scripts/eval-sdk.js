/**
 * browser_evaluate 页内高阶 Agent SDK（对象名 `lx`）。
 *
 * 直接复用 common.js 的稳定 ref 表、Shadow DOM / 同源 iframe 穿透定位器，以及 snapshot-lib.js 的
 * lxBuildSnapshot，使 Agent 可在一次 browser_evaluate 调用内完成条件判断、循环抓取与多步交互。
 */

const lx = Object.freeze({
  ref(id) {
    return lxResolveRef(lxNormalizeText(id));
  },
  find(target) {
    const spec = typeof target === 'string'
      ? (/^e\d+$/.test(target.trim()) ? {ref: target.trim()} : {selector: target})
      : (target || {});
    const located = lxLocateTarget(spec);
    return located.el || null;
  },
  findAll(selector, within) {
    const scope = lxResolveScope(within);
    if (scope.error || !scope.root) return [];
    return lxQueryAll(selector, scope.root);
  },
  snapshot(opts) {
    return lxBuildSnapshot(opts || {});
  },
  text(within) {
    const scope = lxResolveScope(within);
    const root = scope.root === document ? document.body : scope.root;
    return lxNormalizeText(root && (root.innerText || root.textContent));
  },
  click(target) {
    const el = lx.find(target);
    if (!el) throw new Error('lx.click 未找到目标元素');
    el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
    if (typeof el.focus === 'function') el.focus();
    el.click();
    return lxDescribe(el);
  },
  fill(target, value, opts) {
    const el = lx.find(target);
    if (!el) throw new Error('lx.fill 未找到目标元素');
    el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
    if (typeof el.focus === 'function') el.focus();
    lxApplyElementValue(el, value, !opts || opts.clear !== false);
    return lxDescribe(el);
  },
  async waitFor(opts) {
    const cfg = typeof opts === 'string' ? {selector: opts} : (opts || {});
    const timeoutMs = Math.max(100, Math.min(20000, Number(cfg.timeoutMs) || 5000));
    const stableMs = cfg.stableMs ? Math.max(100, Math.min(10000, Number(cfg.stableMs))) : 0;
    const deadline = Date.now() + timeoutMs;
    let lastText = '';
    let lastChanged = Date.now();
    while (Date.now() <= deadline) {
      if (stableMs > 0) {
        const curText = cfg.selector ? lxNormalizeText((lx.find(cfg.selector) || {}).innerText) : lx.text(cfg.within);
        if (curText !== lastText) {
          lastText = curText;
          lastChanged = Date.now();
        } else if (Date.now() - lastChanged >= stableMs) {
          return {ok: true, text: curText};
        }
      } else if (cfg.text && !cfg.selector && !cfg.role && !cfg.label) {
        if (lx.text(cfg.within).toLowerCase().includes(String(cfg.text).toLowerCase())) {
          return {ok: true};
        }
      } else {
        const el = lx.find(cfg);
        if (el && lxIsVisible(el)) return {ok: true, ...lxDescribe(el)};
      }
      await new Promise(resolve => window.setTimeout(resolve, 80));
    }
    throw new Error('lx.waitFor 超时（' + timeoutMs + 'ms）');
  },
});
