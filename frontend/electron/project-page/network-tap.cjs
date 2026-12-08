/**
 * 网页请求采集：两条通道，按是否拿到 CDP 自动择一。
 *
 * <p>webRequest 通道只看得到状态码与头，拿不到响应体；CDP Network 通道能取响应体，
 * 但每个标签要独占 debugger。两条通道写同一个环形缓冲，且<b>互斥</b>：
 * 标签一旦启用 CDP 通道，webRequest 回调就不再写日志，避免同一次请求记两遍。</p>
 */

const {
  MAX_STORED_RESPONSE_BODY_CHARS,
  appendRingBuffer,
  normalizeHeaders,
  resolveContentType,
} = require('../mcp/logs.cjs');
const {PARTITION} = require('./contract.cjs');

const WEB_REQUEST_NO_BODY = 'webRequest 通道不提供响应体（CDP Network 未启用）';

/**
 * 建立（或复用）远程内容专用分区，并把 webRequest 采集挂上去。
 *
 * <p>仅放行网页全屏权限，其余权限一律拒绝、下载一律拦截，与主页面的能力彻底隔离。</p>
 */
function ensurePreviewSession(ctx) {
  if (ctx.previewSession) return ctx.previewSession;
  const previewSession = ctx.deps.session.fromPartition(PARTITION);
  previewSession.setPermissionRequestHandler((_contents, permission, callback) => callback(permission === 'fullscreen'));
  previewSession.setPermissionCheckHandler((_contents, permission) => permission === 'fullscreen');
  previewSession.on('will-download', event => event.preventDefault());
  if (previewSession.webRequest && typeof previewSession.webRequest.onBeforeRequest === 'function') {
    previewSession.webRequest.onBeforeRequest((details, callback) => {
      if (details && details.webContentsId !== undefined && ctx.tabsByContentsId.has(details.webContentsId)) {
        ctx.pendingRequests.set(details.id, {
          method: details.method || 'GET',
          url: details.url || '',
          resourceType: details.resourceType || '',
          startedAt: Date.now(),
          webContentsId: details.webContentsId,
          requestHeaders: {},
        });
      }
      callback({});
    });
    if (typeof previewSession.webRequest.onBeforeSendHeaders === 'function') {
      previewSession.webRequest.onBeforeSendHeaders((details, callback) => {
        const pending = details ? ctx.pendingRequests.get(details.id) : null;
        if (pending && details.requestHeaders) {
          pending.requestHeaders = normalizeHeaders(details.requestHeaders);
        }
        callback({});
      });
    }
    if (typeof previewSession.webRequest.onCompleted === 'function') {
      previewSession.webRequest.onCompleted(details => {
        const pending = ctx.pendingRequests.get(details.id);
        ctx.pendingRequests.delete(details.id);
        const targetTab = ctx.tabsByContentsId.get(details.webContentsId);
        if (!targetTab || targetTab.cdpNetworkEnabled) return;
        const responseHeaders = normalizeHeaders(details.responseHeaders);
        appendRingBuffer(targetTab.networkLogs, {
          id: ctx.nextRequestId(),
          method: details.method || pending?.method || 'GET',
          url: details.url || pending?.url || '',
          resourceType: details.resourceType || pending?.resourceType || '',
          statusCode: Number.isFinite(details.statusCode) ? details.statusCode : 0,
          ok: Number.isFinite(details.statusCode) ? details.statusCode >= 200 && details.statusCode < 400 : true,
          durationMs: pending ? Math.max(0, Date.now() - pending.startedAt) : 0,
          error: '',
          timestamp: Date.now(),
          contentType: resolveContentType(responseHeaders),
          requestHeaders: pending?.requestHeaders || {},
          responseHeaders,
          requestBody: '',
          responseBody: '',
          base64Encoded: false,
          bodyLength: 0,
          bodyCaptured: false,
          bodyUnavailableReason: WEB_REQUEST_NO_BODY,
          _bodyPromise: null,
        });
      });
    }
    if (typeof previewSession.webRequest.onErrorOccurred === 'function') {
      previewSession.webRequest.onErrorOccurred(details => {
        const pending = ctx.pendingRequests.get(details.id);
        ctx.pendingRequests.delete(details.id);
        const targetTab = ctx.tabsByContentsId.get(details.webContentsId);
        if (!targetTab || targetTab.cdpNetworkEnabled) return;
        appendRingBuffer(targetTab.networkLogs, {
          id: ctx.nextRequestId(),
          method: details.method || pending?.method || 'GET',
          url: details.url || pending?.url || '',
          resourceType: details.resourceType || pending?.resourceType || '',
          statusCode: 0,
          ok: false,
          durationMs: pending ? Math.max(0, Date.now() - pending.startedAt) : 0,
          error: details.error || 'net::ERR_FAILED',
          timestamp: Date.now(),
          contentType: '',
          requestHeaders: pending?.requestHeaders || {},
          responseHeaders: {},
          requestBody: '',
          responseBody: '',
          base64Encoded: false,
          bodyLength: 0,
          bodyCaptured: false,
          bodyUnavailableReason: WEB_REQUEST_NO_BODY,
          _bodyPromise: null,
        });
      });
    }
  }
  ctx.previewSession = previewSession;
  return previewSession;
}

/**
 * 给标签挂上 CDP 采集通道（能取响应体）。
 *
 * <p>失败不抛：debugger 可能已被 DevTools 占用，此时退回 webRequest 通道继续记录。</p>
 */
function attachCdpNetworkTap(ctx, tab) {
  const contents = tab.contents;
  if (
    !contents?.debugger ||
    typeof contents.debugger.attach !== 'function' ||
    typeof contents.debugger.sendCommand !== 'function' ||
    typeof contents.debugger.on !== 'function'
  ) return;
  const dbg = contents.debugger;
  const cdpPending = new Map();
  try {
    if (typeof dbg.isAttached !== 'function' || !dbg.isAttached()) {
      dbg.attach('1.3');
    }
    tab.cdpNetworkEnabled = true;
    dbg.on('detach', () => {
      tab.cdpNetworkEnabled = false;
      cdpPending.clear();
    });
    dbg.on('message', (_event, method, params) => {
      if (!params || !params.requestId) return;
      if (method === 'Network.requestWillBeSent') {
        const req = params.request || {};
        cdpPending.set(params.requestId, {
          method: req.method || 'GET',
          url: req.url || '',
          resourceType: params.type || '',
          requestHeaders: normalizeHeaders(req.headers),
          requestBody: typeof req.postData === 'string' ? req.postData.slice(0, MAX_STORED_RESPONSE_BODY_CHARS) : '',
          responseHeaders: {},
          mimeType: '',
          statusCode: 0,
          startedAt: Date.now(),
        });
      } else if (method === 'Network.responseReceived') {
        const pending = cdpPending.get(params.requestId);
        if (!pending) return;
        const res = params.response || {};
        pending.statusCode = Number.isFinite(res.status) ? res.status : 0;
        pending.responseHeaders = normalizeHeaders(res.headers);
        pending.mimeType = typeof res.mimeType === 'string' ? res.mimeType : '';
        if (res.requestHeaders) {
          pending.requestHeaders = {...pending.requestHeaders, ...normalizeHeaders(res.requestHeaders)};
        }
      } else if (method === 'Network.loadingFinished') {
        const pending = cdpPending.get(params.requestId);
        cdpPending.delete(params.requestId);
        if (!pending) return;
        const entry = {
          id: ctx.nextRequestId(),
          method: pending.method,
          url: pending.url,
          resourceType: pending.resourceType,
          statusCode: pending.statusCode,
          ok: pending.statusCode > 0 ? pending.statusCode >= 200 && pending.statusCode < 400 : true,
          durationMs: Math.max(0, Date.now() - pending.startedAt),
          error: '',
          timestamp: Date.now(),
          contentType: resolveContentType(pending.responseHeaders, pending.mimeType),
          requestHeaders: pending.requestHeaders,
          responseHeaders: pending.responseHeaders,
          requestBody: pending.requestBody,
          responseBody: '',
          base64Encoded: false,
          bodyLength: 0,
          bodyCaptured: false,
          bodyUnavailableReason: '响应体尚未抓取完成',
          _bodyPromise: null,
        };
        appendRingBuffer(tab.networkLogs, entry);
        entry._bodyPromise = dbg.sendCommand('Network.getResponseBody', {requestId: params.requestId})
          .then(res => {
            if (res && typeof res.body === 'string') {
              entry.bodyLength = res.body.length;
              entry.base64Encoded = Boolean(res.base64Encoded);
              entry.responseBody = res.body.slice(0, MAX_STORED_RESPONSE_BODY_CHARS);
              entry.bodyCaptured = true;
              entry.bodyUnavailableReason = '';
            }
          })
          .catch(() => {
            entry.bodyCaptured = false;
            entry.bodyUnavailableReason = '响应体已不在 CDP 缓冲（Network 缓冲被裁剪或页面已导航）';
          })
          .finally(() => {
            entry._bodyPromise = null;
          });
      } else if (method === 'Network.loadingFailed') {
        const pending = cdpPending.get(params.requestId);
        cdpPending.delete(params.requestId);
        if (!pending) return;
        appendRingBuffer(tab.networkLogs, {
          id: ctx.nextRequestId(),
          method: pending.method,
          url: pending.url,
          resourceType: pending.resourceType,
          statusCode: pending.statusCode || 0,
          ok: false,
          durationMs: Math.max(0, Date.now() - pending.startedAt),
          error: params.errorText || 'net::ERR_FAILED',
          timestamp: Date.now(),
          contentType: resolveContentType(pending.responseHeaders, pending.mimeType),
          requestHeaders: pending.requestHeaders,
          responseHeaders: pending.responseHeaders,
          requestBody: pending.requestBody,
          responseBody: '',
          base64Encoded: false,
          bodyLength: 0,
          bodyCaptured: false,
          bodyUnavailableReason: '请求失败，没有响应体',
          _bodyPromise: null,
        });
      }
    });
    Promise.resolve(dbg.sendCommand('Network.enable', {
      maxTotalBufferSize: 10 * 1024 * 1024,
      maxResourceBufferSize: 5 * 1024 * 1024,
    })).catch(() => {
      tab.cdpNetworkEnabled = false;
    });
  } catch {
    tab.cdpNetworkEnabled = false;
  }
}

module.exports = {ensurePreviewSession, attachCdpNetworkTap};
