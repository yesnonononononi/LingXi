#!/usr/bin/env node
/**
 * 插件悬浮窗口的**资产与渲染**探针（手动跑，不进 CI：需要真实应用在跑）。
 *
 * <p>解决的两个问题：</p>
 * <ol>
 *   <li>渲染链路坏在哪儿分不清：资产 URL 404、样式没生效、装的那份插件是旧产物缺文件、
 *       透明窗口底色不透 —— 肉眼只能看出「图坏了」。这里把每个 `&lt;img&gt;` 的 src / complete /
 *       naturalWidth、body 与 html 的计算背景色、样式表 href、失败请求逐条列出来。</li>
 *   <li><b>不复制宿主逻辑</b>：旧版是自建一个 Electron 主进程、自己注册 `lx-plugin://`、
 *       自己攒 preload，测的是「探针版的协议实现」而不是宿主那份。新版直接挂在**真机应用的
 *       WebView2** 上（`--remote-debugging-port`），页面里跑的就是真实的 `lx-plugin://` 协议、
 *       真实的 Rust 路径解析与真实的容器页引导脚本。</li>
 * </ol>
 *
 * <p>用法（在 frontend 目录）：</p>
 * <pre>
 *   ① 带调试端口启动应用（PowerShell）：
 *        $env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS='--remote-debugging-port=9222'
 *        npm run app:dev
 *   ② 打开目标插件窗口（托盘 / 插件面板均可），然后：
 *        node scripts/plugin-window-assets-probe.mjs --plugin &lt;插件 id&gt; [--window float] [--port 9222]
 * </pre>
 *
 * <p>退出码：0 资产全部可用；1 有坏图或失败请求；2 基础设施（端口连不上 / 找不到窗口 target）。</p>
 */
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {connectBrowser} from './visual/cdp.mjs';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND_ROOT = path.resolve(HERE, '..');

/** 采样前的静默等待（毫秒）：让窗口页的异步资产（雪碧图、样式表）落定。 */
const SETTLE_MS = 2500;

/**
 * 读取 `--key value` 参数。
 *
 * @param {string[]} args 参数数组。
 * @param {string} key 键名。
 * @param {string} fallback 默认值。
 * @returns {string} 值。
 */
function argOf(args, key, fallback) {
  const index = args.indexOf(`--${key}`);
  return index >= 0 && args[index + 1] ? args[index + 1] : fallback;
}

/** 页面内采集脚本：镜像、背景、样式表一次取齐（与宿主同一份真实 DOM）。 */
const COLLECT_SCRIPT = `(() => {
  const imgs = [...document.querySelectorAll('img')].map((img) => {
    const rect = img.getBoundingClientRect();
    const style = getComputedStyle(img);
    return {
      src: img.currentSrc || img.src,
      complete: img.complete,
      natural: [img.naturalWidth, img.naturalHeight],
      rect: [Math.round(rect.x), Math.round(rect.y), Math.round(rect.width), Math.round(rect.height)],
      display: style.display,
      opacity: style.opacity,
      objectFit: style.objectFit,
      alt: img.alt,
      data: Object.fromEntries([...img.attributes].filter((a) => a.name.startsWith('data-')).map((a) => [a.name, a.value])),
    };
  });
  const styleSheets = [...document.styleSheets].map((sheet) => sheet.href || '(inline)');
  const inlineStyles = [...document.querySelectorAll('style')].map((node) => (node.id || '(no id)') + ':' + (node.textContent || '').length + 'B');
  return {
    location: location.href,
    bodyBackground: getComputedStyle(document.body).backgroundColor,
    htmlBackground: getComputedStyle(document.documentElement).backgroundColor,
    bodyBox: [document.body.scrollWidth, document.body.scrollHeight],
    rootHtml: (document.getElementById('app')?.innerHTML || '').slice(0, 400),
    imageCount: imgs.length,
    imgs,
    styleSheets,
    inlineStyles,
  };
})()`;

/**
 * 在 target 清单里挑出插件窗口页：URL 命中容器页且 `plugin=` 参数等于目标插件。
 *
 * @param {Array<object>} targets CDP 目标清单。
 * @param {string} pluginId 插件 id。
 * @returns {object|null} 命中的 target。
 */
function findWindowTarget(targets, pluginId) {
  const candidates = targets.filter(item => String(item.url || '').includes('plugin-window.html'));
  if (pluginId === '') return candidates[0] ?? null;
  return candidates.find(item => {
    const query = String(item.url || '').split('?')[1] ?? '';
    return new URLSearchParams(query).get('plugin') === pluginId;
  }) ?? null;
}

/**
 * 探针主流程。
 */
async function main() {
  const args = process.argv.slice(2);
  const port = Number(argOf(args, 'port', '9222'));
  const pluginId = argOf(args, 'plugin', '');
  const windowId = argOf(args, 'window', '');
  if (!Number.isFinite(port) || port <= 0) {
    console.error(`--port 必须是正整数，收到 ${argOf(args, 'port', '')}`);
    process.exit(2);
  }

  const browser = connectBrowser(port);
  let targets = [];
  try {
    targets = await browser.targets();
  } catch (error) {
    console.error(`连不上调试端口 ${port}：${error.message}\n`
      + '先带调试端口启动应用：$env:WEBVIEW2_ADDITIONAL_BROWSER_ARGUMENTS=\'--remote-debugging-port=9222\'; npm run app:dev');
    process.exit(2);
  }
  const target = findWindowTarget(targets, pluginId);
  if (!target) {
    const seen = targets.map(item => `${item.type} ${item.url}`).join('\n  ') || '(空)';
    console.error(`没有找到插件窗口 ${pluginId || '(任意)'}${windowId ? `/${windowId}` : ''} 的 target。当前 target：\n  ${seen}\n`
      + '请确认插件窗口已打开（托盘 / 插件面板入口），且应用是用 --remote-debugging-port 启动的。');
    process.exit(2);
  }

  const page = await browser.attach(target);
  console.log(`探针目标：${target.title || '(无标题)'}`);
  console.log(`容器页：${target.url}`);
  try {
    await page.send('Runtime.enable').catch(() => {});
    await page.send('Network.enable').catch(() => {});
    await new Promise(resolve => { setTimeout(resolve, SETTLE_MS); });
    const report = await page.evaluate(COLLECT_SCRIPT);

    console.log(`\n=== 背景（透明窗口的底色）===\nhtml=${report.htmlBackground} body=${report.bodyBackground}`);
    console.log(`\n=== 样式表 ===\n${report.styleSheets.join('\n') || '(无外部样式表)'}`);
    console.log(`内联 style：${report.inlineStyles.join(', ') || '(无)'}`);
    console.log(`\n=== 图片 ${report.imageCount} 张 ===`);
    for (const img of report.imgs) {
      // 空 src 是设计内的占位（双缓冲的第二张、尚未换帧的姿态图），不算坏图
      const empty = !img.src;
      const ok = empty || (img.complete && img.natural[0] > 0);
      console.log(
        `${empty ? 'EMPTY' : ok ? 'OK  ' : 'FAIL'} ${img.src}\n     natural=${img.natural.join('x')} rect=${img.rect.join(',')} display=${img.display} opacity=${img.opacity} objectFit=${img.objectFit} alt=${JSON.stringify(img.alt)} ${JSON.stringify(img.data)}`,
      );
    }
    const failedRequests = page.consoleErrors.filter(line => /lx-plugin/.test(line));
    console.log(`\n=== 失败请求 / 协议报错 ===\n${failedRequests.join('\n') || '(无)'}`);
    console.log(`\n=== 控制台错误 ===\n${page.consoleErrors.join('\n') || '(无)'}`);
    console.log(`\n=== #app 片段 ===\n${report.rootHtml}`);

    const badImages = report.imgs.filter(img => img.src && (!img.complete || img.natural[0] === 0)).length;
    console.log(`\n汇总：坏图 ${badImages}/${report.imageCount} · 控制台错误 ${page.consoleErrors.length}`);
    process.exitCode = badImages > 0 || failedRequests.length > 0 ? 1 : 0;
  } finally {
    page.close();
  }
}

main().catch(error => {
  console.error(`探针失败：${error && error.stack ? error.stack : error}`);
  process.exit(2);
});
