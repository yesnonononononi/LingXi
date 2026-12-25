/**
 * 组件级视觉/状态验证的公共骨架。
 *
 * 为什么存在：`component-scenes.cjs`（静态态）与 `hover-states.cjs`（交互态）都要做
 * 「vite 构建迷你 App → 本地静态服务 + headless Chromium（CDP）载入 → 应用主题 → 采集 computed style」，
 * 复制两份 bootstrap 就是留技术债：主题语义一改（例如 data-theme 的写法）就得改两处，
 * 漏改一处就会产生「假基线」——图拍出来了、颜色其实没跟着主题走。
 * 因此主题相关的一切（令牌解析、主题断言）只在这里实现一次，供多套 suite 共用。
 *
 * 关键约束（都踩过坑）：
 *  - tokens.css 是「:root 即暗色默认，html.light / html[data-theme=light] 覆盖为亮色」，
 *    **只加 .dark 类不会得到暗色**，必须写 data-theme；写错就会拿亮色当暗色基线。
 *  - 主题是否真的翻转不能只靠「两态都拍了图」，必须断言：根节点标记位 + 令牌变量值 +
 *    Tailwind 映射后的 computed color 三者同时到位（assertThemeApplied）。
 */

const path = require('node:path');
const fs = require('node:fs');
const fsp = require('node:fs/promises');
const http = require('node:http');

const FRONTEND_ROOT = path.resolve(__dirname, '..', '..');
const REPO_ROOT = path.resolve(FRONTEND_ROOT, '..');
/** 运行时产物统一落在 .lingxi/tmp（不进 git、不进源码树）。 */
const ARTIFACT_ROOT = path.join(REPO_ROOT, '.lingxi', 'tmp', 'visual');
/** vite 构建迷你 App 的工作区，放在 node_modules 下避免污染源码树。 */
const SCENE_ROOT = path.join(FRONTEND_ROOT, 'node_modules', '.tmp', 'scenes');

const INDEX_HTML = '<!doctype html><html><head><meta charset="utf-8"></head>'
  + '<body><div id="app"></div><script type="module" src="./entry.js"></script></body></html>';

/** 每个 suite 一个独立工作区，互不覆盖构建产物。 */
function sceneDir(id) {
  return path.join(SCENE_ROOT, id);
}

/**
 * 构建迷你 App：把 suite 提供的 App.vue / entry.js 写进工作区并用 vite 打包。
 * @param {{id: string, appVue: string, entryJs: string}} suite
 * @returns {Promise<string>} 工作区路径（dist/index.html 就在其下）
 */
async function buildMiniApp({ id, appVue, entryJs }) {
  const workDir = sceneDir(id);
  await fsp.mkdir(workDir, { recursive: true });
  await fsp.writeFile(path.join(workDir, 'App.vue'), appVue);
  await fsp.writeFile(path.join(workDir, 'entry.js'), entryJs);
  await fsp.writeFile(path.join(workDir, 'index.html'), INDEX_HTML);
  const { build } = await import('vite');
  const { default: vue } = await import('@vitejs/plugin-vue');
  await build({
    configFile: false, root: workDir, base: './', plugins: [vue()], logLevel: 'error',
    // 与 vite.config.ts 对齐：源码高亮 Worker 懒加载 shiki 语言分包，必须输出 ES module；
    // 缺这一条时迷你 App 打包在 worker 阶段直接失败（iife 不支持 code-splitting）。
    worker: { format: 'es' },
    build: { target: 'esnext', outDir: path.join(workDir, 'dist'), emptyOutDir: true },
  });
  return workDir;
}

/** 相对工作区的 import 说明符（Windows 反斜杠转正斜杠）。 */
function relFrom(workDir, absPath) {
  return path.relative(workDir, absPath).split(String.fromCharCode(92)).join('/');
}

/** 静态服务的 MIME 表：目录里只有 Vite 产物（js/css/html/字体/图标）。 */
const CONTENT_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.woff': 'font/woff',
  '.woff2': 'font/woff2',
  '.ttf': 'font/ttf',
  '.ico': 'image/x-icon',
};

/** 每个构建产物目录一个本地静态服务（127.0.0.1 临时端口），同目录多次 openScene 复用。 */
const STATIC_SERVERS = new Map();

/**
 * 取（或启动）某个产物目录的静态服务。
 *
 * @param {string} distDir 构建产物目录（下有 index.html）
 * @returns {Promise<{url: string, close: Function}>} 服务句柄
 */
async function ensureStaticServer(distDir) {
  const existing = STATIC_SERVERS.get(distDir);
  if (existing) return existing;
  const server = http.createServer((request, response) => {
    const root = distDir;
    let pathname = '';
    try {
      pathname = decodeURIComponent(new URL(request.url, 'http://127.0.0.1').pathname);
    } catch {
      response.writeHead(400).end('bad request');
      return;
    }
    const file = path.resolve(root, pathname.replace(/^\/+/, ''));
    if (file !== root && !file.startsWith(root + path.sep)) {
      response.writeHead(403).end('forbidden');
      return;
    }
    let stat = null;
    try {
      stat = fs.statSync(file);
    } catch {
      stat = null;
    }
    if (!stat || !stat.isFile()) {
      response.writeHead(404).end('not found');
      return;
    }
    response.writeHead(200, {
      'content-type': CONTENT_TYPES[path.extname(file).toLowerCase()] || 'application/octet-stream',
      'cache-control': 'no-store',
    });
    fs.createReadStream(file).pipe(response);
  });
  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });
  const {port} = server.address();
  const handle = {
    url: `http://127.0.0.1:${port}/`,
    close: () => {
      try {
        server.close();
      } catch {
        /* 已关闭则忽略 */
      }
    },
  };
  STATIC_SERVERS.set(distDir, handle);
  return handle;
}

/** 共享的 headless Chromium：一页一场景仍复用同一个浏览器，不为每个场景起一个进程。 */
let BROWSER = null;
/** 浏览器启动中的 Promise（并发 openScene 不会启动两次）。 */
let BROWSER_PROMISE = null;

/**
 * 取共享浏览器实例（首次调用时启动）。
 *
 * @returns {Promise<object>} cdp.mjs 的 Browser 实例
 */
async function ensureBrowser() {
  if (!BROWSER) {
    if (!BROWSER_PROMISE) {
      BROWSER_PROMISE = import('./cdp.mjs')
        .then(({launchBrowser}) => launchBrowser())
        .then(browser => {
          BROWSER = browser;
          process.once('exit', () => {
            try {
              browser.close();
            } catch {
              /* 进程终止中，忽略 */
            }
          });
          return browser;
        });
    }
    await BROWSER_PROMISE;
  }
  return BROWSER;
}

/**
 * 开一个场景页：本地静态服务托 `dist/` → headless Chromium 导航 → 等入口把 window.ready 置真。
 *
 * <p><b>为什么起本地静态服务而不是 `file://`：</b>Vite 产物是 ES module，Chromium 对 `file://`
 * 的模块脚本按 `null` origin 处理直接 CORS 拦掉（不能直接用 file:// 加载）。
 * 静态服务只用 `node:http` + `node:fs`，零 npm 依赖。</p>
 *
 * <p><b>G-5 起支持 `query`：</b>每个场景一个独立 page（一页只挂一个场景容器），
 * 场景选择通过 URL query 传给迷你 App（`?scene=card-header`）。这样只构建一次，
 * 却能按场景开出互不影响的页面 —— 新增场景不再改动任何既有场景的文档高度与裁切源。</p>
 *
 * @param {string} workDir 构建工作区（`dist/index.html` 在其下）
 * @param {{width?: number, height?: number, query?: Record<string, string>, readyTimeoutMs?: number}} [options] 视口与场景参数
 * @returns {Promise<{session: object, evaluate: Function, close: Function}>} 页面句柄（`session` 是 `cdp.mjs` 的 PageSession）
 */
async function openScene(workDir, {width = 780, height = 760, query = null, readyTimeoutMs = 15000} = {}) {
  const distDir = path.resolve(workDir, 'dist');
  if (!fs.existsSync(path.join(distDir, 'index.html'))) {
    throw new Error(`场景产物缺少 index.html：${distDir}（先跑 buildMiniApp）`);
  }
  const server = await ensureStaticServer(distDir);
  const browser = await ensureBrowser();
  const page = await browser.newPage();
  const search = query ? `?${new URLSearchParams(query).toString()}` : '';
  const url = `${server.url}index.html${search}`;
  const evaluate = expression => page.evaluate(expression);
  try {
    await page.prepare({width, height});
    await page.navigate(url);
    const deadline = Date.now() + readyTimeoutMs;
    let ready = false;
    while (Date.now() < deadline) {
      ready = await evaluate('window.ready === true');
      if (ready) break;
      await new Promise(resolve => { setTimeout(resolve, 50); });
    }
    if (!ready) throw new Error(`场景入口未就绪：${url}（${readyTimeoutMs}ms 内 window.ready 未置真）`);
    return {session: page, evaluate, close: () => page.close()};
  } catch (error) {
    page.close();
    throw error;
  }
}


/** 解析 tokens.css：返回 { dark: {--lx-*: raw}, light: {...} }。 */
function readTokenValues() {
  const css = require('node:fs').readFileSync(path.join(FRONTEND_ROOT, 'src', 'theme', 'tokens.css'), 'utf8');
  // 注意：文件头注释里也出现了 `:root` 与 `html[data-theme="light"]` 字样，
  // 所以不能用 indexOf 找字符串（会把注释当块首）。这里按「行首选择器 + {」逐行匹配，
  // 顺带避开在模板里反复转义方括号这种高摩擦写法。
  const lines = css.split(/\r?\n/);
  const block = (selector) => {
    const start = lines.findIndex((l) => l.trim().startsWith(selector) && l.includes('{'));
    if (start < 0) throw new Error(`tokens.css 缺少块：${selector}`);
    const out = {};
    for (let i = start + 1; i < lines.length; i++) {
      if (lines[i].includes('}')) break;
      const kv = lines[i].match(/(--lx-[a-z0-9-]+)\s*:\s*([^;]+);/);
      if (kv) out[kv[1]] = kv[2].trim();
    }
    return out;
  };
  return {
    dark: block(':root'),
    light: block('html[data-theme="light"]'),
  };
}

/** '#e4e4e7' / 'rgba(...)' → 'rgb(228, 228, 231)'，用于和 computed style 比对。 */
function toCssRgb(raw) {
  const hex = raw.trim().match(/^#([0-9a-f]{6})$/i);
  if (hex) {
    const n = parseInt(hex[1], 16);
    return `rgb(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255})`;
  }
  return raw.trim();
}

/** 主题探针：同时验证「令牌变量」与「Tailwind 映射后」两层的取值。 */
const PROBE_JS = `(() => {
  let host = document.getElementById('lx-theme-probe');
  if (!host) {
    host = document.createElement('div');
    host.id = 'lx-theme-probe';
    host.style.position = 'fixed';
    host.style.left = '-9999px';
    host.style.top = '0';
    host.innerHTML = '<span data-probe="utility-secondary" class="text-lx-secondary">x</span>'
      + '<span data-probe="utility-primary" class="text-lx-primary">x</span>'
      + '<span data-probe="var-secondary" style="color: var(--lx-text-secondary)">x</span>';
    document.body.appendChild(host);
  }
  const read = (n) => {
    const el = host.querySelector('[data-probe="' + n + '"]');
    return el ? getComputedStyle(el).color : null;
  };
  return {
    theme: document.documentElement.getAttribute('data-theme'),
    hasLightClass: document.documentElement.classList.contains('light'),
    hasDarkClass: document.documentElement.classList.contains('dark'),
    varSecondary: getComputedStyle(document.documentElement).getPropertyValue('--lx-text-secondary').trim(),
    utilitySecondary: read('utility-secondary'),
    utilityPrimary: read('utility-primary'),
    varColor: read('var-secondary'),
  };
})()`;

/**
 * 断言「当前渲染确实处于 theme 主题」——这是防止假基线的核心护栏。
 * 四路同时校验：根节点标记位、令牌变量原文、Tailwind 映射后的 computed color、
 * 直接 var() 引用后的 computed color。任何一路没翻转都抛错。
 */
async function assertThemeApplied(evaluate, theme, tokens) {
  const expected = tokens[theme];
  if (!expected) throw new Error(`未知主题：${theme}`);
  const probe = await evaluate(PROBE_JS);
  const problems = [];
  if (probe.theme !== theme) problems.push(`根节点 data-theme=${probe.theme}，期望 ${theme}`);
  const wantLight = theme === 'light';
  if (wantLight && (!probe.hasLightClass || probe.hasDarkClass)) {
    problems.push(`根节点 class 未切到 light（light=${probe.hasLightClass}, dark=${probe.hasDarkClass}）`);
  }
  if (!wantLight && probe.hasLightClass) problems.push('暗色下根节点仍带 light 类');
  const wantVar = expected['--lx-text-secondary'];
  if (toCssRgb(probe.varSecondary) !== toCssRgb(wantVar)) {
    problems.push(`--lx-text-secondary=${probe.varSecondary}，期望 ${wantVar}`);
  }
  const wantColor = toCssRgb(wantVar);
  if (probe.utilitySecondary !== wantColor) {
    problems.push(`text-lx-secondary 计算色=${probe.utilitySecondary}，期望 ${wantColor}（Tailwind 映射未跟随主题）`);
  }
  if (probe.varColor !== wantColor) {
    problems.push(`var(--lx-text-secondary) 计算色=${probe.varColor}，期望 ${wantColor}`);
  }
  const wantPrimary = toCssRgb(expected['--lx-text-primary']);
  if (probe.utilityPrimary !== wantPrimary) {
    problems.push(`text-lx-primary 计算色=${probe.utilityPrimary}，期望 ${wantPrimary}`);
  }
  if (problems.length) {
    throw new Error(`[${theme}] 主题未真正生效（假基线风险）：\n  - ${problems.join('\n  - ')}`);
  }
  return probe;
}

/**
 * 断言场景页的画布底色等于当前主题的 `--lx-canvas`。
 *
 * <p><b>为什么必须断言（2026-11 的教训）：</b>场景页原来把底色写死成 `#18181b` / `#ffffff`，
 * 于是所有半透明表面（侧栏 `--lx-surface-sidebar`、浮层、backdrop-blur）都合成在一个
 * 产品里不存在的底色上，基线记下的是假像素。这种错**不会**被主题断言抓到 ——
 * 因为令牌、根标记位、文字色全都正确地翻转了，只有「画布」是另一处独立的硬编码。
 * 所以这里单独守一条：画布底色必须是令牌算出来的值，写死 hex 即以假基线为由当场失败。</p>
 *
 * @param {Function} evaluate 页面求值函数
 * @param {string} theme `dark` / `light`
 * @param {object} tokens `readTokenValues()` 的结果
 * @returns {Promise<string>} 实测画布底色
 */
async function assertCanvasBackground(evaluate, theme, tokens) {
  const expected = tokens[theme];
  if (!expected) throw new Error(`未知主题：${theme}`);
  const canvasToken = expected['--lx-canvas'];
  if (!canvasToken) throw new Error('tokens.css 缺少 --lx-canvas：场景页画布无从垫色');
  const actual = String(await evaluate('getComputedStyle(document.body).backgroundColor')).trim();
  const want = toCssRgb(canvasToken);
  if (actual !== want) {
    throw new Error(`[${theme}] 场景页画布底色=${actual}，期望 --lx-canvas=${want}（alpha 表面缺真实上下文，属假基线）`);
  }
  return actual;
}

/** 明暗两态的令牌计算值必须互不相同，避免「两态其实一样」也判绿。 */
function assertThemesDiffer(lightProbe, darkProbe) {
  const differ = lightProbe.utilitySecondary !== darkProbe.utilitySecondary
    || lightProbe.utilityPrimary !== darkProbe.utilityPrimary;
  if (!differ) {
    throw new Error('明暗两态 computed color 完全相同：主题翻转没有产生任何样式差异');
  }
}

// ─────────────────────────────────────────────────────────────────────────────
// G-5：截图原语与命名（两套 harness 共用，命名只写一份，避免「两套各起一套名字」）
// ─────────────────────────────────────────────────────────────────────────────

/**
 * 某场景的容器图文件名。
 *
 * <p>前缀 `scene-` 与元素 ROI 的 `<key>-roi.png` 形成两族，永不撞名；
 * 主题只体现在目录（`<theme>/scene-x.png`），文件名里不带主题，
 * 这样「同一场景两态」在同一个目录里按主题分层，人一眼能对上（旧的扁平
 * `<theme>-<key>.png` 排序后两态混在一起）。</p>
 *
 * @param {string} sceneKey 场景键（= `data-scene` 值）
 * @returns {string} 形如 `scene-card-header.png`
 */
function sceneImageName(sceneKey) {
  return `scene-${sceneKey}.png`;
}

/**
 * 元素级 ROI 的文件名（<b>路径与 G-5 之前完全一致</b>）。
 *
 * <p>不改名的理由：它是 G-4 oracle 的 `path` 键，改名等于把 42 条条目全部作废，
 * 白白丢掉「哪张 ROI 上次变过」的历史可比性；ROI 的语义也没变，只是裁切来源变了。</p>
 *
 * @param {string} key 目标键
 * @returns {string} 形如 `cardHeaderTitle-roi.png`
 */
function roiImageName(key) {
  return `${key}-roi.png`;
}

/**
 * hover 目标的截图文件名（G-5 起改分层：`<theme>/<key>.png`）。
 *
 * @param {'light'|'dark'} theme 主题
 * @param {string} key 目标键
 * @returns {string} 形如 `light/chat-copy.png`（`/` 分隔的相对路径）
 */
function hoverImageName(theme, key) {
  return `${theme}/${key}.png`;
}

/**
 * 把「主题子目录 + 文件名」拼成绝对路径，并保证目录存在。
 *
 * @param {string} dir 套件产物根目录（baseline / current）
 * @param {'light'|'dark'} theme 主题
 * @param {string} fileName 文件名
 * @returns {Promise<string>} 可写的绝对路径
 */
async function themeImagePath(dir, theme, fileName) {
  const themeDir = path.join(dir, theme);
  await fsp.mkdir(themeDir, { recursive: true });
  return path.join(themeDir, fileName);
}

/**
 * 每页截图器：CDP 直通（`Page.captureScreenshot` / `DOM.*` / `CSS.*` 走同一条通道）。
 *
 * <p>引擎使用 chrome-headless-shell（见 openScene），
 * 截图与命令通道全部走 CDP：截图结果是
 * 图像对象（`getSize() / toPNG() / decode()`），裁切由 `cropImage` 用 `compare.mjs` 同一份 PNG 编解码完成。</p>
 *
 * <p>容器图与 ROI 都走 `Page.captureScreenshot({clip})`：不再有 1032 px 的高度夹取，
 * 也不再需要「ROI 从视口图裁」这条历史分支（旧基线字节已随渲染器更换整体重生成）。</p>
 *
 * @param {{session: {send: Function}}} handle `openScene` 返回的页面句柄
 * @returns {{send: Function, viewport: Function, fullPage: Function, clip: Function, detach: Function}} 截图器
 */
function createCapturer(handle) {
  const session = handle.session;
  const shot = async params => {
    const result = await session.send('Page.captureScreenshot', {format: 'png', ...params});
    return imageFromPng(Buffer.from(result.data, 'base64'));
  };
  return {
    /** 直通 CDP 命令（hover 的 CSS.forcePseudoState / DOM.querySelector 也走这条通道）。 */
    send: (method, params) => session.send(method, params),
    /** 视口截图。 */
    viewport: () => shot({fromSurface: true, captureBeyondViewport: false}),
    /**
     * 整页截图（`captureBeyondViewport: true`）：ROI 的唯一裁切源。
     *
     * <p><b>为什么 ROI 必须裁整页图而不是视口图：</b>视口图只有当前视口那么大，页面下方的内容
     * 根本不在图里；拿它当 ROI 裁切源，一旦目标落到视口以下就会裁出一张「越界后的空白」，
     * 而比对仍然全绿 —— 这就是旧实现「有场景没覆盖」的假绿成因。整页图没有这个上限。</p>
     */
    fullPage: async () => {
      const metrics = await session.send('Page.getLayoutMetrics');
      const content = metrics.cssContentSize || metrics.contentSize;
      return shot({
        captureBeyondViewport: true,
        clip: {x: 0, y: 0, width: Math.ceil(content.width), height: Math.ceil(content.height), scale: 1},
      });
    },
    /**
     * 按 CSS 像素矩形截一张图（`scale:1`，输出尺寸 = 传入矩形取整后的 CSS 尺寸）。
     *
     * @param {{x: number, y: number, width: number, height: number}} rect 页面坐标
     * @returns {Promise<object>} 图像对象
     */
    clip: rect => {
      const width = Math.max(1, Math.ceil(rect.width));
      const height = Math.max(1, Math.ceil(rect.height));
      return shot({
        captureBeyondViewport: false,
        clip: {x: Math.max(0, rect.x), y: Math.max(0, rect.y), width, height, scale: 1},
      });
    },
    /** 页面关闭即断开，没有需要手动分离的调试器会话（保留空实现，让调用方的 finally 无需分支）。 */
    detach: () => {},
  };
}

/**
 * 把 CDP 返回的 PNG 包成图像对象。
 *
 * <p>`getSize() / toPNG()` 直接读 PNG 字节（IHDR 里就有宽高，不必解码像素），`decode()` 懒解码像素，
 * 供 ROI 裁切使用 —— 解码用的就是 `compare.mjs` 的 `decodePng`，不复制第二份 PNG 实现。</p>
 *
 * @param {Buffer} png PNG 字节
 * @returns {{getSize: Function, toPNG: Function, decode: Function}} 图像对象
 */
function imageFromPng(png) {
  if (png.length < 24 || png.readUInt32BE(0) !== 0x89504e47) throw new Error('CDP 截图不是合法 PNG');
  const width = png.readUInt32BE(16);
  const height = png.readUInt32BE(20);
  let decoded = null;
  return {
    getSize: () => ({width, height}),
    toPNG: () => png,
    /** 懒解码像素（`{width, height, channels, data}`），同一张图只解一次。 */
    decode: async () => {
      if (!decoded) {
        const {decodePng} = await import('./compare.mjs');
        decoded = decodePng(png);
      }
      return decoded;
    },
  };
}

/**
 * 从一张图里裁出元素矩形（图片像素坐标），并 clamp 到图内。
 *
 * <p>越界 crop 会返回空白或抛错，是「ROI 图全是空白」这一类事故的根因，
 * 所以这里统一做二次 clamp；clamp 后宽高不足 1 px 时返回 null，由调用方决定是否跳过。</p>
 *
 * @param {object} image 源图（`fullPage()` / `clip()` 返回的图像对象）
 * @param {{x: number, y: number, width: number, height: number}} rect CSS 像素矩形（页面坐标）
 * @param {number} ratio 图片像素 / CSS 像素
 * @returns {Promise<{image: object, rect: {x: number, y: number, width: number, height: number}}|null>} 裁切结果
 */
async function cropImage(image, rect, ratio) {
  const size = image.getSize();
  const x = Math.max(0, Math.round(rect.x * ratio));
  const y = Math.max(0, Math.round(rect.y * ratio));
  const width = Math.min(Math.max(1, Math.round(rect.width * ratio)), size.width - x);
  const height = Math.min(Math.max(1, Math.round(rect.height * ratio)), size.height - y);
  if (width < 1 || height < 1) return null;
  const source = await image.decode();
  const {encodePng} = await import('./compare.mjs');
  const rgb = Buffer.alloc(width * height * 3);
  for (let row = 0; row < height; row += 1) {
    for (let col = 0; col < width; col += 1) {
      const from = ((y + row) * source.width + (x + col)) * source.channels;
      const to = (row * width + col) * 3;
      rgb[to] = source.data[from];
      rgb[to + 1] = source.data[from + 1];
      rgb[to + 2] = source.data[from + 2];
    }
  }
  return {image: imageFromPng(encodePng(width, height, rgb)), rect: {x, y, width, height}};
}

/**
 * 图片像素与 CSS 像素的换算比（整页图按 devicePixelRatio 缩放，crop 用的是图片像素）。
 *
 * @param {object} image 图像对象
 * @param {number} pageWidth 页面宽度（CSS 像素，通常 `documentElement.scrollWidth`）
 * @returns {number} 换算比（pageWidth 非法时回落 1）
 */
function imageRatio(image, pageWidth) {
  const width = image.getSize().width;
  return pageWidth > 0 ? width / pageWidth : 1;
}

/**
 * 收尾并退出：先关共享浏览器与本地静态服务，再按给定退出码结束进程。
 *
 * <p>统一退出入口：两个 harness 的每条退出路径都归这里，
 * 退出码语义不变（0 通过 / 1 视觉差异或断言失败 / 2 基线或形态故障 / 3 基础设施故障）。</p>
 *
 * @param {number} code 退出码
 */
function exit(code) {
  try {
    if (BROWSER) BROWSER.close();
  } catch {
    /* 已退出则忽略 */
  }
  for (const server of STATIC_SERVERS.values()) server.close();
  STATIC_SERVERS.clear();
  process.exit(code);
}

module.exports = {
  FRONTEND_ROOT,
  REPO_ROOT,
  ARTIFACT_ROOT,
  INDEX_HTML,
  sceneDir,
  buildMiniApp,
  relFrom,
  openScene,
  readTokenValues,
  toCssRgb,
  PROBE_JS,
  assertThemeApplied,
  assertCanvasBackground,
  assertThemesDiffer,
  sceneImageName,
  roiImageName,
  hoverImageName,
  themeImagePath,
  createCapturer,
  cropImage,
  imageRatio,
  exit,
};
