/**
 * 插件包资源协议 `lx-plugin://<插件ID>/<相对路径>`。
 *
 * <p><b>为什么必须有它：</b>包形态插件的入口要能 `import './chunk.js'`，相对说明符靠 URL 解析。
 * Blob / data URL 没有路径概念，相对引用一律失败；而插件源码里再包一层改写等于自己实现打包器。
 * 自定义协议让入口就是一个真实 URL，相对 import 与 CSS 里的相对引用都由浏览器自己解析。</p>
 *
 * <p><b>裸包名不在这里解析：</b>`import 'node-pty'` 属于 node 侧依赖，由插件自带的
 * `deps/node_modules` 在 utilityProcess 里 require；前端产物必须自包含（构建期内联），
 * 否则就是「声明的依赖」和「实际用到的依赖」两套账。</p>
 *
 * <p><b>安全边界：</b>只读已安装插件目录内的白名单扩展名；拒绝点开头的段（`.source.json`、
 * `deps/node_modules/.bin` 都不给）；任何越界路径一律 404。</p>
 */
const fs = require('node:fs');
const path = require('node:path');

const SCHEME = 'lx-plugin';

/** 插件 id 形态，与 plugins-manager 的 PLUGIN_ID_PATTERN 保持一致（host 会被转小写）。 */
const PLUGIN_ID_PATTERN = /^[a-z0-9](?:[a-z0-9.-]{0,61}[a-z0-9])?$/;

/**
 * 允许读的扩展名。白名单而不是黑名单：插件目录里会混进 `package.json`、锁文件、源码，
 * 放开等于把整个目录暴露给渲染层。
 */
const ALLOWED_EXTENSIONS = new Set([
  '.js',
  '.mjs',
  '.css',
  '.json',
  '.png',
  '.jpg',
  '.jpeg',
  '.webp',
  '.gif',
  '.svg',
  '.woff',
  '.woff2',
  '.ttf',
  '.wasm',
]);

const MIME_TYPES = {
  '.js': 'text/javascript; charset=utf-8',
  '.mjs': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.gif': 'image/gif',
  '.svg': 'image/svg+xml',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.wasm': 'application/wasm',
};

/**
 * 解析插件 URL：返回插件 id 与相对路径，非法返回 null。
 *
 * <p>点开头的段一律拒绝 —— 那是安装元数据与依赖工具目录，不属于插件前端资源。</p>
 *
 * <p>注意点段不会传到这里：WHATWG URL 会把明文与编码形态的 `.`/`..` 段一并规范化掉
 * （`demo/%2e%2e/x` 变成 `demo/x`）。下面的段检查因此是防御性冗余，真正的越界兜底是
 * {@link resolvePluginAsset} 里按根目录做的前缀校验。</p>
 */
function parsePluginUrl(rawUrl) {
  let url;
  try {
    url = new URL(String(rawUrl));
  } catch {
    return null;
  }
  if (url.protocol !== `${SCHEME}:`) return null;
  const id = url.host.toLowerCase();
  if (!PLUGIN_ID_PATTERN.test(id)) return null;
  let decoded;
  try {
    decoded = decodeURIComponent(url.pathname);
  } catch {
    // 百分号编码非法（注入常见手法）：直接拒绝
    return null;
  }
  const segments = decoded.split(/[\\/]+/).filter(segment => segment.length > 0);
  if (segments.length === 0) return null;
  if (segments.some(segment => segment === '.' || segment === '..' || segment.startsWith('.'))) return null;
  return {id, relative: segments.join('/')};
}

function mimeTypeFor(filePath) {
  return MIME_TYPES[path.extname(String(filePath)).toLowerCase()] ?? 'application/octet-stream';
}

/**
 * 在候选根目录里找出插件资源。
 *
 * <p>顺序即语义：内置插件与用户安装目录同 id 时以内置为准，与 `plugins:list` 的覆盖规则一致；
 * 两边规则一旦不一致，就会出现「列表显示内置版、实际加载用户版」这种最难查的错。</p>
 *
 * @param roots 根目录绝对路径列表（按优先级）
 * @param relative 归一化后的相对路径
 * @returns 命中的绝对路径；都不命中返回 null
 */
function resolvePluginAsset(roots, relative) {
  for (const root of Array.isArray(roots) ? roots : []) {
    if (typeof root !== 'string' || root.length === 0) continue;
    const base = path.resolve(root);
    const candidate = path.resolve(base, relative.split('/').join(path.sep));
    if (!candidate.startsWith(base + path.sep)) continue;
    if (!ALLOWED_EXTENSIONS.has(path.extname(candidate).toLowerCase())) continue;
    try {
      if (!fs.statSync(candidate).isFile()) continue;
    } catch {
      continue;
    }
    return candidate;
  }
  return null;
}

function errorResponse(status, reason) {
  return new Response(reason, {
    status,
    headers: {'Content-Type': 'text/plain; charset=utf-8'},
  });
}

/**
 * 注册 `lx-plugin://` 的请求处理器（必须在 app ready 之后调用）。
 *
 * @param options.pluginsRoot 用户安装的插件根（`<userData>/plugins`）
 * @param options.builtinRoot 内置插件根；没有内置插件时传 null
 */
function registerPluginProtocol({pluginsRoot, builtinRoot}) {
  const {protocol} = require('electron');
  const builtin = typeof builtinRoot === 'string' && builtinRoot.length > 0 ? builtinRoot : null;
  protocol.handle(SCHEME, async request => {
    const parsed = parsePluginUrl(request.url);
    if (!parsed) return errorResponse(400, '插件资源路径非法');
    const roots = [builtin ? path.join(builtin, parsed.id) : null, path.join(String(pluginsRoot), parsed.id)];
    const filePath = resolvePluginAsset(roots, parsed.relative);
    if (!filePath) return errorResponse(404, `插件资源不存在：${parsed.id}/${parsed.relative}`);
    try {
      const data = await fs.promises.readFile(filePath);
      return new Response(data, {
        status: 200,
        headers: {
          'Content-Type': mimeTypeFor(filePath),
          // 开发态改完插件要能立刻看到效果；插件体积都很小，不缓存更省心
          'Cache-Control': 'no-cache',
          // 渲染进程 origin 与该协议不同源，跨源 ES module / CSS 加载需要这个头
          'Access-Control-Allow-Origin': '*',
        },
      });
    } catch (err) {
      return errorResponse(500, `插件资源读取失败：${(err && err.message) || err}`);
    }
  });
  return {scheme: SCHEME};
}

module.exports = {
  SCHEME,
  PLUGIN_ID_PATTERN,
  ALLOWED_EXTENSIONS,
  parsePluginUrl,
  mimeTypeFor,
  resolvePluginAsset,
  registerPluginProtocol,
};
