/**
 * browser_fill 的提交兜底：Enter 键盘事件 + form.requestSubmit。
 */

const located = lxLocateTarget({
  ref: args.rawRef,
  selector: args.selector,
  label: args.label,
  placeholder: args.placeholder,
  within: args.within,
  index: args.index,
});
if (located.error) return {ok: true, submitted: false, error: located.error};

const el = located.el;
const init = {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true};
el.dispatchEvent(new KeyboardEvent('keydown', init));
el.dispatchEvent(new KeyboardEvent('keypress', init));
el.dispatchEvent(new KeyboardEvent('keyup', init));

const form = el.form || (typeof el.closest === 'function' ? el.closest('form') : null);
const submitted = Boolean(form && typeof form.requestSubmit === 'function');
if (submitted) form.requestSubmit();
return {ok: true, submitted};
