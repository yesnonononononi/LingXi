/**
 * 书签浮层：用独立 WebContentsView 叠在网页视图之上，承载列表、打开与删除。
 *
 * <p>它必须是顶层视图而不是页面内元素——网页内容不可信，把书签入口注入页面等于
 * 把主进程的导航决定权交给外部 HTML。浮层内所有动作都通过自定义协议回到主进程判定。</p>
 */

const {CHANNELS} = require('./contract.cjs');

const BOOKMARK_PROTOCOL = 'lingxi-bookmark://';

const escapeHtml = value => String(value ?? '')
  .replace(/&/g, '&amp;')
  .replace(/</g, '&lt;')
  .replace(/>/g, '&gt;')
  .replace(/"/g, '&quot;')
  .replace(/'/g, '&#39;');

/** 只接受 http(s) 与内联图片，避免浮层替页面加载任意协议。 */
const sanitizeFavicon = url => {
  const raw = typeof url === 'string' ? url.trim() : '';
  return /^(https?:\/\/|data:image\/)/i.test(raw) ? raw : '';
};

function sendBookmarksAction(state, action, url) {
  if (!state.host.isDestroyed()) {
    state.host.send(CHANNELS.event, {
      type: 'bookmarks-action',
      generation: state.generation,
      action,
      ...(url ? {url} : {}),
    });
  }
}

function destroyBookmarksOverlay(state) {
  const view = state.bookmarksView;
  if (!view) return;
  state.bookmarksView = null;
  state.bookmarksItems = [];
  if (state.bookmarksBlur && state.window && !state.window.isDestroyed?.() && typeof state.window.removeListener === 'function') {
    state.window.removeListener('blur', state.bookmarksBlur);
  }
  state.bookmarksBlur = null;
  try { state.window?.contentView?.removeChildView(view); } catch {}
  try {
    if (view.webContents && !view.webContents.isDestroyed() && typeof view.webContents.close === 'function') {
      view.webContents.close();
    }
  } catch {}
}

/** 按锚点与条目数算浮层矩形：贴右边缘、不超出窗口，条目多了就滚动。 */
function computeBookmarksOverlayBounds(state, anchor, count) {
  const scale = state.host.getZoomFactor() || 1;
  const [contentWidth, contentHeight] = state.window.getContentSize();
  const cssWidth = Math.max(200, Math.floor(contentWidth / scale));
  const boxWidth = Math.min(268, Math.max(180, cssWidth - 32));
  const listHeight = count > 0 ? Math.min(220, count * 44 + 8) : 54;
  const boxHeight = 36 + listHeight;
  const right = Number.isFinite(anchor?.right) ? anchor.right : cssWidth - 16;
  const top = Number.isFinite(anchor?.top) ? anchor.top : 84;
  const left = Math.max(16, Math.min(cssWidth - boxWidth - 16, right - boxWidth));
  const x = Math.max(0, Math.round(left * scale));
  const y = Math.max(0, Math.round(top * scale));
  const width = Math.max(120, Math.round(boxWidth * scale));
  const height = Math.max(48, Math.min(Math.max(48, contentHeight - y - 8), Math.round(boxHeight * scale)));
  return {x, y, width, height};
}

function buildBookmarksOverlayHtml(items, labels, isDark) {
  const colorScheme = isDark ? 'dark' : 'light';
  const scrollbarThumb = isDark ? 'rgba(255,255,255,0.16)' : 'rgba(161,161,170,0.25)';
  const scrollbarThumbHover = isDark ? 'rgba(255,255,255,0.32)' : 'rgba(161,161,170,0.45)';
  const bg = isDark ? '#18181b' : '#ffffff';
  const ink = isDark ? '#f4f4f5' : '#18181b';
  const muted = isDark ? '#a1a1aa' : '#71717a';
  const line = isDark ? '#27272a' : '#e4e4e7';
  const hover = isDark ? '#27272a' : '#f4f4f5';
  const title = escapeHtml(labels?.title || 'Bookmarks');
  const emptyText = escapeHtml(labels?.emptyText || 'No bookmarks');
  const removeTpl = String(labels?.removeLabel || 'Remove {name}');
  const rowsHtml = items.length
    ? `<div class="list">${items.map((item, idx) => {
        const itemTitle = escapeHtml(item.title || item.url);
        const itemUrl = escapeHtml(item.url);
        const removeAria = escapeHtml(removeTpl.replace('{name}', item.title || item.url));
        const fav = sanitizeFavicon(item.favicon);
        const globeSvg = '<svg class="globe" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" aria-hidden="true"><circle cx="12" cy="12" r="9"/><path d="M3 12h18M12 3c5 5 5 13 0 18-5-5-5-13 0-18"/></svg>';
        const iconHtml = fav
          ? `<img class="fav" src="${escapeHtml(fav)}" alt="" referrerpolicy="no-referrer" onerror="this.style.display='none';this.nextElementSibling.style.display='block'">${globeSvg.replace('class="globe"', 'class="globe" style="display:none"')}`
          : globeSvg;
        return `<div class="row"><button type="button" class="open" title="${itemUrl}" onclick="location.href='${BOOKMARK_PROTOCOL}open?i=${idx}'">${iconHtml}<span class="meta"><span class="name">${itemTitle}</span><span class="url">${itemUrl}</span></span></button><button type="button" class="remove" aria-label="${removeAria}" onclick="event.stopPropagation();location.href='${BOOKMARK_PROTOCOL}remove?i=${idx}'">×</button></div>`;
      }).join('')}</div>`
    : `<div class="empty">${emptyText}</div>`;
  return `<!doctype html><html><head><meta charset="utf-8"><meta name="color-scheme" content="${colorScheme}"><style>
    :root{color-scheme:${colorScheme};--scrollbar-thumb:${scrollbarThumb};--scrollbar-thumb-hover:${scrollbarThumbHover};--scrollbar-track:transparent}
    *{box-sizing:border-box}html,body{margin:0;padding:0;width:100%;height:100%;overflow:hidden;background:transparent;font-family:-apple-system,BlinkMacSystemFont,"Segoe UI",Roboto,sans-serif;color:${ink}}
    .card{width:100%;height:100%;display:flex;flex-direction:column;background:${bg};border:1px solid ${line};border-radius:10px;overflow:hidden}
    .hdr{display:flex;align-items:center;justify-content:space-between;padding:8px 12px;font-size:12px;font-weight:600;color:${muted};border-bottom:1px solid ${line};flex-shrink:0}
    .cnt{font-weight:500}
    .list{flex:1;overflow-y:auto;padding:4px;display:flex;flex-direction:column;gap:2px;scrollbar-width:thin;scrollbar-color:var(--scrollbar-thumb) var(--scrollbar-track)}
    @supports not (scrollbar-color:auto){.list{scrollbar-width:auto}.list::-webkit-scrollbar{width:5px;height:5px}.list::-webkit-scrollbar-track{background:var(--scrollbar-track)}.list::-webkit-scrollbar-thumb{background:var(--scrollbar-thumb);border-radius:9999px}.list::-webkit-scrollbar-thumb:hover{background:var(--scrollbar-thumb-hover)}}
    .row{display:flex;align-items:center;gap:4px;border-radius:7px;padding-right:4px}
    .row:hover{background:${hover}}
    .open{display:flex;align-items:center;gap:8px;flex:1;min-width:0;padding:6px 8px;border:0;background:transparent;color:inherit;text-align:left;cursor:pointer;font:inherit}
    .fav,.globe{width:15px;height:15px;flex-shrink:0}
    .fav{border-radius:3px;object-fit:contain}
    .globe{color:${muted}}
    .meta{display:flex;flex-direction:column;min-width:0;flex:1;gap:1px}
    .name{font-size:12px;font-weight:500;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .url{font-size:11px;color:${muted};overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
    .remove{display:grid;place-items:center;width:20px;height:20px;padding:0;border:0;border-radius:6px;background:transparent;color:${muted};cursor:pointer;font-size:15px;line-height:1;flex-shrink:0}
    .remove:hover{background:${line};color:${ink}}
    .empty{padding:18px 12px;text-align:center;font-size:12px;color:${muted}}
  </style></head><body><div class="card" role="region" aria-label="${title}"><div class="hdr"><span>${title}</span><span class="cnt">${items.length}</span></div>${rowsHtml}</div><script>addEventListener('keydown',e=>{if(e.key==='Escape')location.href='${BOOKMARK_PROTOCOL}close';});</script></body></html>`;
}

/** 打开（或替换）书签浮层；再次打开会先销毁旧的，保证同时只有一个。 */
function openBookmarksOverlay(ctx, state, request) {
  destroyBookmarksOverlay(state);
  const items = Array.isArray(request.bookmarks)
    ? request.bookmarks.filter(item => item && typeof item.url === 'string' && item.url.trim())
    : [];
  const labels = request.labels && typeof request.labels === 'object' ? request.labels : {};
  const isDark = Boolean(request.isDark);
  const view = new ctx.deps.WebContentsView({webPreferences: {nodeIntegration: false, contextIsolation: true, sandbox: true}});
  if (typeof view.setBackgroundColor === 'function') {
    view.setBackgroundColor(isDark ? '#18181b' : '#ffffff');
  }
  state.bookmarksView = view;
  state.bookmarksItems = items;
  state.bookmarksAnchor = request.anchor;
  state.bookmarksLabels = labels;
  state.bookmarksIsDark = isDark;
  state.bookmarksBlur = () => {
    if (state.bookmarksView === view) {
      destroyBookmarksOverlay(state);
      sendBookmarksAction(state, 'close');
    }
  };
  if (typeof state.window?.on === 'function') {
    state.window.on('blur', state.bookmarksBlur);
  }
  view.webContents.on('will-navigate', (event, navUrl) => {
    if (!navUrl.startsWith(BOOKMARK_PROTOCOL)) return;
    event.preventDefault();
    if (state.bookmarksView !== view) return;
    try {
      const parsed = new URL(navUrl);
      const action = parsed.hostname;
      if (action === 'close') {
        destroyBookmarksOverlay(state);
        sendBookmarksAction(state, 'close');
        return;
      }
      const index = Number(parsed.searchParams.get('i'));
      const target = Number.isInteger(index) ? state.bookmarksItems[index] : null;
      if (!target) return;
      if (action === 'open') {
        destroyBookmarksOverlay(state);
        sendBookmarksAction(state, 'open', target.url);
      } else if (action === 'remove') {
        state.bookmarksItems = state.bookmarksItems.filter((_, i) => i !== index);
        sendBookmarksAction(state, 'remove', target.url);
        const nextBounds = computeBookmarksOverlayBounds(state, state.bookmarksAnchor, state.bookmarksItems.length);
        view.setBounds(nextBounds);
        const nextHtml = buildBookmarksOverlayHtml(state.bookmarksItems, state.bookmarksLabels, state.bookmarksIsDark);
        void view.webContents.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(nextHtml)}`);
      }
    } catch {}
  });
  state.window.contentView.addChildView(view);
  view.setBounds(computeBookmarksOverlayBounds(state, request.anchor, items.length));
  view.setVisible(true);
  const html = buildBookmarksOverlayHtml(items, labels, isDark);
  void view.webContents.loadURL(`data:text/html;charset=utf-8,${encodeURIComponent(html)}`);
}

module.exports = {openBookmarksOverlay, destroyBookmarksOverlay, sendBookmarksAction, computeBookmarksOverlayBounds};
