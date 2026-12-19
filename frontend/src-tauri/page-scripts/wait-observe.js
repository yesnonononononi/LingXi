/**
 * browser_wait 的页面侧事件监听实现：用 MutationObserver 合并回调替代高频跨进程轮询，
 * 仅在纯 CSS 可见性切换场景辅以低频兜底探测。
 */

const rawSelector = args.rawSelector || '';
const rawText = args.rawText || '';
const timeoutMs = Number.isFinite(args.timeoutMs) && args.timeoutMs > 0 ? args.timeoutMs : 10000;

if (rawSelector) {
  try {
    document.querySelectorAll(rawSelector);
  } catch {
    return {
      matched: false,
      url: window.location.href,
      title: document.title,
      error: '选择器不合法: ' + rawSelector,
    };
  }
}

function isConditionMet() {
  let selectorOk = !rawSelector;
  if (rawSelector) {
    selectorOk = Array.from(document.querySelectorAll(rawSelector)).some(lxIsVisible);
  }
  let textOk = !rawText;
  if (rawText) {
    const body = document.body;
    const rawContent = (body && body.textContent) || '';
    if (!rawContent.includes(rawText)) {
      textOk = false;
    } else {
      const visibleText = (body && body.innerText) || '';
      textOk = visibleText.includes(rawText);
    }
  }
  return selectorOk && textOk;
}

if (isConditionMet()) {
  return {matched: true, url: window.location.href, title: document.title};
}

return await new Promise(resolve => {
  let settled = false;
  let debounceTimer = null;
  let fallbackTimer = null;
  let timeoutTimer = null;
  let observer = null;

  const finish = matched => {
    if (settled) return;
    settled = true;
    clearTimeout(debounceTimer);
    clearInterval(fallbackTimer);
    clearTimeout(timeoutTimer);
    if (observer) observer.disconnect();
    resolve({
      matched,
      timedOut: !matched,
      url: window.location.href,
      title: document.title,
    });
  };

  const probe = () => {
    if (settled) return;
    if (isConditionMet()) finish(true);
  };

  const target = document.documentElement || document.body || document;
  if (typeof MutationObserver === 'function' && target) {
    observer = new MutationObserver(() => {
      if (settled || debounceTimer) return;
      debounceTimer = setTimeout(() => {
        debounceTimer = null;
        probe();
      }, 25);
    });
    observer.observe(target, {
      childList: true,
      subtree: true,
      attributes: true,
      characterData: true,
    });
  }

  fallbackTimer = setInterval(probe, 250);
  timeoutTimer = setTimeout(() => finish(false), timeoutMs);
});
