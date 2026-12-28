/**
 * browser_scroll 的页面侧实现：整页或指定容器按方向滚动，并回报是否触底。
 */

const target = args.selector ? lxQueryOne(args.selector, document) : null;
if (args.selector && !target) return {ok: false, error: '未找到滚动目标元素: ' + args.selector};

const resolved = target ? {el: target, isDocument: false} : lxResolveScrollRoot();
const container = resolved.el || document.scrollingElement || document.documentElement;

if (target && !args.px && args.direction === 'down') {
  // 给了容器但没给步长：把容器滚到视口中间，这是「滚到这里」的直觉语义
  target.scrollIntoView({block: 'center', behavior: 'instant'});
} else {
  const step = args.px || Math.round(window.innerHeight * 0.8);
  if (args.direction === 'top') container.scrollTop = 0;
  else if (args.direction === 'bottom') container.scrollTop = container.scrollHeight;
  else if (args.direction === 'up') container.scrollTop = Math.max(0, container.scrollTop - step);
  else container.scrollTop = Math.min(container.scrollHeight, container.scrollTop + step);
}

const root = container;
return {
  ok: true,
  isDocumentScroll: resolved.isDocument,
  scrollTop: Math.round(root.scrollTop),
  scrollHeight: Math.round(root.scrollHeight),
  clientHeight: Math.round(root.clientHeight),
  atBottom: root.scrollTop + root.clientHeight >= root.scrollHeight - 2,
  url: window.location.href,
  title: document.title,
};
