/**
 * browser_fill 的页面侧预处理：复用 lxLocateTarget（支持 ref / selector / label / placeholder / within），
 * 滚动到位、聚焦并准备好选区，回传 resolvedRef 供后续回读/降级/提交精准复用同一元素。
 */

const located = lxLocateTarget({
  ref: args.rawRef,
  selector: args.selector,
  label: args.label,
  placeholder: args.placeholder,
  within: args.within,
  index: args.index,
  defaultSelector: args.defaultFillSelector || 'input:not([type="hidden"]), textarea, select, [contenteditable="true"], [contenteditable=""], [role="textbox"], [role="searchbox"], [role="combobox"]',
});

if (located.error) {
  return {
    ok: false,
    error: located.error,
    staleRef: Boolean(located.staleRef),
    matchedCount: located.matchedCount,
  };
}
const el = located.el;
const resolvedRef = lxBindRef(el);

el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
if (typeof el.focus === 'function') el.focus();

if (el.tagName === 'SELECT') {
  lxApplyElementValue(el, args.textValue, true);
  if (args.submit && el.form && typeof el.form.requestSubmit === 'function') el.form.requestSubmit();
  return {ok: true, handled: true, resolvedRef, ...lxDescribe(el)};
}

const valueLengthBefore = lxValueLength(el);
const isEmptyBefore = valueLengthBefore === 0;
if (el.isContentEditable) {
  const doc = el.ownerDocument || document;
  const win = doc.defaultView || window;
  const range = doc.createRange();
  range.selectNodeContents(el);
  if (!args.clear) range.collapse(false);
  const selection = win.getSelection();
  if (selection) {
    selection.removeAllRanges();
    selection.addRange(range);
  }
} else if (args.clear) {
  if (typeof el.select === 'function') el.select();
  else if (typeof el.setSelectionRange === 'function') el.setSelectionRange(0, (el.value || '').length);
} else if (typeof el.setSelectionRange === 'function') {
  const length = (el.value || '').length;
  el.setSelectionRange(length, length);
}

const rawCenter = lxCenter(el);
const vw = window.innerWidth || document.documentElement.clientWidth || 0;
const vh = window.innerHeight || document.documentElement.clientHeight || 0;
const centerX = vw > 0 ? Math.max(0, Math.min(vw - 1, rawCenter.x)) : rawCenter.x;
const centerY = vh > 0 ? Math.max(0, Math.min(vh - 1, rawCenter.y)) : rawCenter.y;

const isPassword = Boolean(
  el.tagName === 'INPUT' && String(el.type || '').toLowerCase() === 'password',
);

return {
  ok: true,
  handled: false,
  resolvedRef,
  isEmptyBefore,
  valueLengthBefore,
  centerX,
  centerY,
  isPassword,
};
