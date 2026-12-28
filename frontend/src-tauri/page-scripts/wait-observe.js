/**
 * browser_wait 的页面侧事件监听实现：用 MutationObserver 合并回调替代高频跨进程轮询，
 * 支持条件等待（selector / text）以及流式内容稳定等待（stableMs）与文本回传（returnText）。
 */

const rawSelector = args.rawSelector || '';
const rawText = args.rawText || '';
const rawUrlContains = args.rawUrlContains || '';
const timeoutMs = Number.isFinite(args.timeoutMs) && args.timeoutMs > 0 ? args.timeoutMs : 10000;
const stableMs = Number.isFinite(args.stableMs) && args.stableMs > 0 ? Math.min(args.stableMs, 10000) : 0;
const returnText = Boolean(args.returnText);
const MAX_TEXT_CHARS = 4000;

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

function visibleMatchedNodes() {
  if (!rawSelector) return [];
  return Array.from(document.querySelectorAll(rawSelector)).filter(lxIsVisible);
}

/**
 * 过滤掉已被同集合祖先包含的子节点，避免 `[class*="ds-markdown"]` 这类模糊选择器
 * 同时命中外层正文容器与内层引用角标导致重复或误取末节点。
 */
function topLevelNodes(nodes) {
  if (nodes.length <= 1) return nodes;
  const set = new Set(nodes);
  return nodes.filter(node => {
    let cur = node.parentElement;
    while (cur) {
      if (set.has(cur)) return false;
      cur = cur.parentElement;
    }
    return true;
  });
}

function readObservedText() {
  if (rawSelector) {
    const roots = topLevelNodes(visibleMatchedNodes());
    if (roots.length > 0) {
      const parts = roots
        .map(el => (el.innerText || '').trim())
        .filter(Boolean);
      return parts.join('\n\n');
    }
  }
  return ((document.body && document.body.innerText) || '').trim();
}

function buildTextPayload() {
  if (!returnText) return {};
  const full = readObservedText();
  if (full.length > MAX_TEXT_CHARS) {
    return {
      textExcerpt: full.slice(0, MAX_TEXT_CHARS),
      textTruncated: true,
    };
  }
  return {
    textExcerpt: full,
    textTruncated: false,
  };
}

function normalizeText(s) {
  return String(s || '').replace(/\s+/g, ' ').trim();
}

function compactText(s) {
  return String(s || '').replace(/\s+/g, '');
}

const normalizedTarget = normalizeText(rawText);
const compactTarget = compactText(rawText);

/**
 * 提取两段文本之间的最小变动片段，并判定是否为播放进度/倒计时/在线数等微小数字抖动。
 * 仅在整页 body 等待（未传 selector）时启用，避免视频播放页每秒跳秒导致 stableMs 必然超时。
 */
function diffChangedChunks(prev, next) {
  let prefix = 0;
  const minLen = Math.min(prev.length, next.length);
  while (prefix < minLen && prev.charCodeAt(prefix) === next.charCodeAt(prefix)) {
    prefix += 1;
  }
  let suffix = 0;
  const maxSuffix = minLen - prefix;
  while (
    suffix < maxSuffix
    && prev.charCodeAt(prev.length - 1 - suffix) === next.charCodeAt(next.length - 1 - suffix)
  ) {
    suffix += 1;
  }
  return {
    oldChunk: prev.slice(prefix, prev.length - suffix),
    newChunk: next.slice(prefix, next.length - suffix),
  };
}

// 跨语言的纯数字/时间分隔符替换判据（diffChangedChunks 已剥离前后公共前缀/后缀，无需硬编码语种单位）
const NUMERIC_TICKER_PATTERN = /^[\d:.,]+$/;

function isMinorTickerChange(prev, next) {
  if (!prev || !next) return false;
  if (Math.abs(prev.length - next.length) > 4) return false;
  const {oldChunk, newChunk} = diffChangedChunks(prev, next);
  if (oldChunk.length > 12 || newChunk.length > 12) return false;
  const o = oldChunk.trim();
  const n = newChunk.trim();
  if (!o && !n) return true;
  // 纯追加（o 为空）或纯删减（n 为空）一律视为真实内容变化，避免数字流式输出被误判为计时抖动
  if (!o || !n) return false;
  return /\d/.test(o) && /\d/.test(n) && NUMERIC_TICKER_PATTERN.test(o) && NUMERIC_TICKER_PATTERN.test(n);
}

function isConditionMet() {
  let urlOk = !rawUrlContains;
  if (rawUrlContains) {
    urlOk = window.location.href.includes(rawUrlContains);
  }
  if (!urlOk) return false;
  let selectorOk = !rawSelector;
  if (rawSelector) {
    selectorOk = visibleMatchedNodes().length > 0;
  }
  let textOk = !rawText;
  if (rawText) {
    const body = document.body;
    if (normalizedTarget) {
      // 先用去空白 textContent 快速过滤（避免每次 DOM 变更都触发 innerText 布局回流），
      // 再用空白归一化后的 innerText 确认可见文本匹配，消除换行/多空格/NBSP 导致的假超时。
      const rawCompact = compactText(body && body.textContent);
      if (!rawCompact.includes(compactTarget)) {
        textOk = false;
      } else {
        const visibleText = normalizeText(body && body.innerText);
        textOk = visibleText.includes(normalizedTarget);
      }
    } else {
      const rawContent = (body && body.textContent) || '';
      textOk = rawContent.includes(rawText) && ((body && body.innerText) || '').includes(rawText);
    }
  }
  return selectorOk && textOk;
}

if (stableMs <= 0 && isConditionMet()) {
  return Object.assign(
    {matched: true, settled: true, url: window.location.href, title: document.title},
    buildTextPayload(),
  );
}

return await new Promise(resolve => {
  let done = false;
  let conditionMet = false;
  let lastText = '';
  let minorTickerIgnored = false;
  let lastChangingSnippet = '';
  let debounceTimer = null;
  let stableTimer = null;
  let fallbackTimer = null;
  let timeoutTimer = null;
  let observer = null;

  const finish = (matched, settled) => {
    if (done) return;
    done = true;
    clearTimeout(debounceTimer);
    clearTimeout(stableTimer);
    clearInterval(fallbackTimer);
    clearTimeout(timeoutTimer);
    if (observer) observer.disconnect();
    const extra = {};
    if (settled && minorTickerIgnored) extra.minorTickerIgnored = true;
    if (!settled && lastChangingSnippet) extra.changingSnippet = lastChangingSnippet;
    resolve(Object.assign(
      {
        matched,
        settled,
        timedOut: !matched || !settled,
        url: window.location.href,
        title: document.title,
      },
      extra,
      matched ? buildTextPayload() : {},
    ));
  };

  const recordTextChange = nowText => {
    const {oldChunk, newChunk} = diffChangedChunks(lastText, nowText);
    lastChangingSnippet = ((oldChunk || newChunk).trim()).slice(0, 80);
    if (!rawSelector && isMinorTickerChange(lastText, nowText)) {
      lastText = nowText;
      minorTickerIgnored = true;
      return false;
    }
    lastText = nowText;
    minorTickerIgnored = false;
    return true;
  };

  const armStableTimer = () => {
    clearTimeout(stableTimer);
    stableTimer = setTimeout(() => {
      if (done) return;
      const nowText = readObservedText();
      if (nowText !== lastText) {
        if (recordTextChange(nowText)) {
          armStableTimer();
          return;
        }
      }
      finish(true, true);
    }, stableMs);
  };

  const probe = () => {
    if (done) return;
    if (!conditionMet) {
      if (!isConditionMet()) return;
      conditionMet = true;
      if (stableMs <= 0) {
        finish(true, true);
        return;
      }
      lastText = readObservedText();
      armStableTimer();
      return;
    }
    if (stableMs > 0) {
      const nowText = readObservedText();
      if (nowText !== lastText && recordTextChange(nowText)) {
        armStableTimer();
      }
    }
  };

  const target = document.documentElement || document.body || document;
  if (typeof MutationObserver === 'function' && target) {
    observer = new MutationObserver(() => {
      if (done || debounceTimer) return;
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

  probe();
  fallbackTimer = setInterval(probe, 250);
  timeoutTimer = setTimeout(() => {
    // 条件已满足但流式内容在 timeoutMs 内仍在变化：返回已获取的正文并标记 settled=false，不丢弃结果
    if (conditionMet && stableMs > 0) {
      finish(true, false);
    } else {
      finish(false, false);
    }
  }, timeoutMs);
});
