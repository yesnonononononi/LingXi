/**
 * browser_fill 的页面侧回读：确认文本真的写进去了（优先复用 prepare 回传的 resolvedRef）。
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
return {ok: true, ...lxDescribe(located.el)};
