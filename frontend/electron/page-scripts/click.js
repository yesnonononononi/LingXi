/**
 * browser_click 的页面侧实现：按 ref / selector / text 定位并滚动到可视区中心。
 *
 * <p>实际点击/悬停默认由主进程通过原生 {@code sendInputEvent} / CDP 派发（{@code isTrusted === true}）；
 * 仅在没有原生鼠标通道（{@code args.domFallback === true}）时才退回页面内合成事件。</p>
 */

let el = null;
let matchedNodes = [];
let visibleNodes = [];

if (args.rawRef) {
  const located = lxLocate(args.rawRef, '');
  if (located.error) {
    return {
      ok: false,
      error: located.error,
      staleRef: Boolean(located.staleRef),
      matchedCount: 0,
      visibleCount: 0,
    };
  }
  el = located.el;
  matchedNodes = [el];
  visibleNodes = [el];
} else {
  const baseSelector = args.rawSelector || args.defaultClickSelector;
  let nodes = [];
  try {
    nodes = Array.from(document.querySelectorAll(baseSelector));
  } catch {
    return {ok: false, error: '选择器不合法: ' + baseSelector, matchedCount: 0, visibleCount: 0};
  }
  if (args.rawText) {
    const needle = args.rawText.toLowerCase();
    nodes = nodes.filter(node => {
      const label = (node.innerText || node.textContent || node.getAttribute('aria-label') || node.value || '');
      return lxNormalizeText(label).toLowerCase().includes(needle);
    });
  }
  const picked = lxPickIndexed(nodes, args.targetIndex);
  matchedNodes = nodes;
  visibleNodes = nodes.filter(lxIsVisible);
  el = picked.el;
  if (!el) {
    const hint = args.rawSelector || args.rawText;
    return {
      ok: false,
      error: '未找到匹配元素: ' + hint + '（命中 ' + nodes.length + ' 个，可见 ' + visibleNodes.length + ' 个）。'
        + '可用 browser_query 查看当前页面的 selectorHint',
      matchedCount: nodes.length,
      visibleCount: visibleNodes.length,
    };
  }
}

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
const role = (el.getAttribute('role') || '').toLowerCase();
const inputType = tag === 'input' ? (el.getAttribute('type') || 'text').toLowerCase() : '';
const nonNavControl = ['checkbox', 'radio', 'switch', 'tab', 'option'].includes(role)
  || tag === 'select'
  || tag === 'textarea'
  || (tag === 'input' && !['submit', 'button', 'image', 'reset'].includes(inputType));

return {
  ok: true,
  hoverOnly: args.hoverOnly,
  nonNavControl,
  centerX: center.x,
  centerY: center.y,
  matchedCount: matchedNodes.length,
  visibleCount: visibleNodes.length,
  tag,
  id: el.id || '',
  className: typeof el.className === 'string' ? el.className : '',
  text: lxNormalizeText(el.innerText || el.textContent).slice(0, 120),
  currentUrl: window.location.href,
  currentTitle: document.title,
};
