/**
 * browser_fill 的兜底写值：复用 lxLocateTarget 与 lxApplyElementValue。
 */

const located = lxLocateTarget({
  ref: args.rawRef,
  selector: args.selector,
  label: args.label,
  placeholder: args.placeholder,
  within: args.within,
  index: args.index,
});
if (located.error) {
  return {ok: false, error: located.error, matchedCount: located.matchedCount};
}
const el = located.el;
el.scrollIntoView({block: 'center', inline: 'center', behavior: 'instant'});
if (typeof el.focus === 'function') el.focus();
lxApplyElementValue(el, args.textValue, args.clear);
return {ok: true, ...lxDescribe(el)};
