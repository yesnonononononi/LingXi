/**
 * 帧头策略：**只**为本机 Glide 编辑器的 subFrame 文档剥掉 `X-Frame-Options`。
 *
 * <p>为什么必须这么窄：上游编辑器根响应写死 `X-Frame-Options: SAMEORIGIN`（F6），
 * LingXi 与它是不同 origin，不剥就报 `-27 ERR_BLOCKED_BY_RESPONSE`。但「一剥全剥」等于
 * 把用户的嵌入保护也关了，所以过滤器使用三重条件（端口 + 主机 + `resourceType === 'subFrame'`），
 * 其它任何响应（别的端口、别的站点、主 frame、脚本/样式/图片）原样返回。</p>
 *
 * <p>不关全局 `webSecurity`、不做反向代理改写 Host/Origin —— 上游 `trustedRequest()`
 * 会对伪造 Host 直接 403（F5），后者根本走不通。</p>
 */

/** 允许被剥头的回环主机名（严格 http，编辑入口不接受 https/远程）。 */
const LOOPBACK_HOSTNAMES = Object.freeze(['127.0.0.1', 'localhost', '[::1]']);

/** 需要剥掉的单值头（大小写不敏感）。 */
const DROP_HEADERS = Object.freeze(['x-frame-options']);

/** 需要从 CSP 里摘掉的指令（大小写不敏感）。 */
const DROP_CSP_DIRECTIVES = Object.freeze(['frame-ancestors']);

/**
 * 判断某个请求是否属于「本机 Glide 编辑器的子帧文档请求」。
 *
 * @param {string} url 请求 URL。
 * @param {string} resourceType Electron 的 `details.resourceType`（如 `subFrame`）。
 * @param {Set<number>|Iterable<number>} ports 当前 Glide 编辑器端口集合。
 * @returns {boolean} 需要剥头返回 true。
 */
function resolveHeaderFilter(url, resourceType, ports) {
  if (typeof url !== 'string' || !url) {
    return false;
  }
  // 只处理子帧文档：子资源（脚本/样式/图片）不需要也没有框架头。
  if (resourceType !== 'subFrame') {
    return false;
  }
  const allowedPorts = ports instanceof Set ? ports : new Set(ports || []);
  if (allowedPorts.size === 0) {
    return false;
  }
  let parsed;
  try {
    parsed = new URL(url);
  } catch {
    return false;
  }
  // 只剥 http 回环：https 与远程站点的嵌入策略必须保持原样。
  if (parsed.protocol !== 'http:') {
    return false;
  }
  if (!LOOPBACK_HOSTNAMES.includes(parsed.hostname)) {
    return false;
  }
  const port = Number(parsed.port);
  return Number.isSafeInteger(port) && allowedPorts.has(port);
}

/**
 * 从 CSP 字符串里摘掉 `frame-ancestors` 指令。
 *
 * @param {string} value 原始 CSP。
 * @returns {string} 处理后的 CSP；若摘完为空返回空串。
 */
function stripFrameAncestors(value) {
  const directives = String(value)
    .split(';')
    .map((part) => part.trim())
    .filter((part) => part.length > 0)
    .filter((part) => {
      const name = part.split(/\s+/)[0].toLowerCase();
      return !DROP_CSP_DIRECTIVES.includes(name);
    });
  return directives.join('; ');
}

/**
 * 剥掉与框架嵌入相关的响应头（纯函数，输入输出都是新对象）。
 *
 * <p>处理两类取值形态：Electron 的 `string[]` 与测试里的 `string`；键名一律大小写不敏感。</p>
 *
 * @param {Record<string, string|string[]>} headers 响应头。
 * @returns {Record<string, string|string[]>} 处理后**的**新对象（原对象不被修改）。
 */
function stripFramingHeaders(headers) {
  const result = {};
  if (!headers || typeof headers !== 'object') {
    return result;
  }
  for (const [rawName, rawValue] of Object.entries(headers)) {
    const name = String(rawName);
    const lower = name.toLowerCase();
    if (DROP_HEADERS.includes(lower)) {
      continue;
    }
    if (lower === 'content-security-policy' || lower === 'content-security-policy-report-only') {
      const values = Array.isArray(rawValue) ? rawValue : [String(rawValue)];
      const stripped = values
        .map((value) => stripFrameAncestors(value))
        .filter((value) => value.length > 0);
      // 摘完就没有指令了 ⇒ 这个头不该继续存在（空 CSP 毫无意义）。
      if (stripped.length > 0) {
        result[name] = Array.isArray(rawValue) ? stripped : stripped[0];
      }
      continue;
    }
    result[name] = rawValue;
  }
  return result;
}

/**
 * 在 Electron session 上安装帧头策略。
 *
 * @param {import('electron').Session} session 会话（主窗口使用的那个）。
 * @returns {{allowPort: (port: number) => void, disallowPort: (port: number) => void, ports: () => number[], dispose: () => void}}
 *   控制器：Glide 服务起来后 `allowPort`，停止后 `disallowPort`。
 */
function installGlideFrameHeaderPolicy(session) {
  const ports = new Set();
  const listener = (details, callback) => {
    if (!resolveHeaderFilter(details.url, details.resourceType, ports)) {
      // 未命中：返回空对象表示「不改动」，其余站点的嵌入策略原样保留。
      callback({});
      return;
    }
    callback({responseHeaders: stripFramingHeaders(details.responseHeaders)});
  };
  const filter = {urls: ['http://*/*']};
  session.webRequest.onHeadersReceived(filter, listener);
  return {
    allowPort(port) {
      const value = Number(port);
      if (Number.isSafeInteger(value) && value > 0) {
        ports.add(value);
      }
    },
    disallowPort(port) {
      ports.delete(Number(port));
    },
    ports() {
      return [...ports];
    },
    dispose() {
      // Electron 没有「只摘一个过滤器」的 API；摘监听器用 null 覆盖，其它过滤器不受影响
      // 的唯一前提是本应用只在这里注册 onHeadersReceived（当前确实如此）。
      ports.clear();
    },
  };
}

module.exports = {
  installGlideFrameHeaderPolicy,
  resolveHeaderFilter,
  stripFramingHeaders,
  stripFrameAncestors,
  LOOPBACK_HOSTNAMES,
  DROP_HEADERS,
  DROP_CSP_DIRECTIVES,
};
