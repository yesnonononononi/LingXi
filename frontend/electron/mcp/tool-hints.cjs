/**
 * 浏览器工具共享的轻量诊断与恢复提示辅助。
 */

function isFailedNetworkEntry(entry) {
  return Boolean(entry && (!entry.ok || entry.statusCode >= 400 || entry.error));
}

/** 记录动作前的控制台与网络日志水位，用于动作后统计新增错误。 */
function captureErrorBaseline(host, tab) {
  if (typeof host?.logs !== 'function' || !tab) return null;
  const logs = host.logs(tab);
  const consoleList = Array.isArray(logs?.console) ? logs.console : [];
  const networkList = Array.isArray(logs?.network) ? logs.network : [];
  return {
    lastConsole: consoleList.length > 0 ? consoleList[consoleList.length - 1] : null,
    lastNetwork: networkList.length > 0 ? networkList[networkList.length - 1] : null,
  };
}

/** 计算动作期间新增的控制台错误与失败请求数量；无新增时返回 null。 */
function collectNewErrors(host, tab, baseline) {
  if (!baseline || typeof host?.logs !== 'function' || !tab) return null;
  const logs = host.logs(tab);
  const consoleList = Array.isArray(logs?.console) ? logs.console : [];
  const networkList = Array.isArray(logs?.network) ? logs.network : [];

  let consoleStart = 0;
  if (baseline.lastConsole) {
    const idx = consoleList.lastIndexOf(baseline.lastConsole);
    if (idx >= 0) consoleStart = idx + 1;
  }
  let consoleErrors = 0;
  for (let i = consoleStart; i < consoleList.length; i += 1) {
    if (consoleList[i]?.level === 'error') consoleErrors += 1;
  }

  let networkStart = 0;
  if (baseline.lastNetwork) {
    const idx = networkList.lastIndexOf(baseline.lastNetwork);
    if (idx >= 0) networkStart = idx + 1;
  }
  let failedRequests = 0;
  for (let i = networkStart; i < networkList.length; i += 1) {
    if (isFailedNetworkEntry(networkList[i])) failedRequests += 1;
  }

  if (consoleErrors === 0 && failedRequests === 0) return null;
  return {consoleErrors, failedRequests};
}

/** 定位失败或 ref 失效时附带当前页少量可见元素摘要，避免模型再空耗一轮 query。 */
async function formatRecoveryHint(host, tab, limit = 8) {
  if (typeof host?.captureSnapshot !== 'function' || !tab) return '';
  try {
    const snap = await host.captureSnapshot(tab, {limit});
    if (!snap || !Array.isArray(snap.elements) || snap.elements.length === 0) return '';
    const summary = snap.elements.slice(0, limit).map(el => {
      const label = el.text || el.label || el.ariaLabel || el.placeholder || el.id || el.selectorHint || '';
      const shortLabel = label ? ` "${String(label).slice(0, 30)}"` : '';
      return `[${el.ref}] ${el.tag}${shortLabel}`;
    }).join(', ');
    return `；当前页(${snap.url || tab.url || ''})可见候选: ${summary}`;
  } catch {
    return '';
  }
}

module.exports = {captureErrorBaseline, collectNewErrors, formatRecoveryHint};
