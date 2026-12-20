/**
 * browser_click 的页面侧实现：复用 common.js 的 lxLocateTarget（支持 ref / selector / role / text / within 及 Shadow DOM / iframe 穿透）。
 */

const located = lxLocateTarget({
  ref: args.rawRef,
  selector: args.rawSelector,
  role: args.rawRole,
  text: args.rawText,
  within: args.within,
  index: args.targetIndex,
  defaultSelector: args.defaultClickSelector,
});

if (located.error) {
  return {
    ok: false,
    error: located.error,
    staleRef: Boolean(located.staleRef),
    matchedCount: located.matchedCount,
    visibleCount: located.visibleCount,
  };
}

const el = located.el;
el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
const rawCenter = lxCenter(el);
const vw = window.innerWidth || document.documentElement.clientWidth || 0;
const vh = window.innerHeight || document.documentElement.clientHeight || 0;
const center = {
  x: vw > 0 ? Math.max(0, Math.min(vw - 1, rawCenter.x)) : rawCenter.x,
  y: vh > 0 ? Math.max(0, Math.min(vh - 1, rawCenter.y)) : rawCenter.y,
};

if (args.domFallback) {
  if (args.hoverOnly) {
    el.dispatchEvent(new MouseEvent('mouseover', {bubbles: true, cancelable: true, clientX: center.x, clientY: center.y}));
    el.dispatchEvent(new MouseEvent('mouseenter', {bubbles: false, cancelable: false, clientX: center.x, clientY: center.y}));
  } else {
    if (typeof el.focus === 'function') el.focus();
    el.click();
  }
}

const tag = el.tagName.toLowerCase();
const role = lxInferRole(el);
const inputType = tag === 'input' ? (el.getAttribute('type') || 'text').toLowerCase() : '';
const nonNavControl = ['checkbox', 'radio', 'switch', 'tab', 'option'].includes(role)
  || tag === 'select'
  || tag === 'textarea'
  || (tag === 'input' && !['submit', 'button', 'image', 'reset'].includes(inputType));

return {
  ok: true,
  ref: lxBindRef(el),
  hoverOnly: args.hoverOnly,
  nonNavControl,
  centerX: center.x,
  centerY: center.y,
  matchedCount: located.matchedCount,
  visibleCount: located.visibleCount,
  tag,
  role,
  id: el.id || '',
  className: typeof el.className === 'string' ? el.className : '',
  text: lxNormalizeText(el.innerText || el.textContent).slice(0, 120),
  currentUrl: window.location.href,
  currentTitle: document.title,
};
