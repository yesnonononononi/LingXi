/**
 * 页面脚本的加载与注入。
 *
 * <p>页面脚本住在 {@code electron/page-scripts/*.js}，通过 Isolated World（固定 {@code worldId}）
 * 执行，不污染目标页 Main World、不受目标页原型链劫持影响。只有 {@code browser_evaluate}
 * 需要读取页面自身 JS 状态，它在主进程用 {@code node:vm} 预编译检查语法后直接以函数体注入，
 * 避免页面内调用 {@code new Function} 触发 CSP {@code unsafe-eval} 违规。</p>
 */

const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const PAGE_SCRIPT_DIR = path.join(__dirname, '..', 'page-scripts');
const COMMON_FILE = 'common.js';
/** 内建脚本共用的 Chromium 隔离世界编号（与页面 Main World worldId=0 彻底隔离）。 */
const ISOLATED_WORLD_ID = 1001;

const bodyCache = new Map();
let commonSource = '';

/** 读入公共件（只需一次）。 */
function loadCommon() {
  if (!commonSource) {
    commonSource = fs.readFileSync(path.join(PAGE_SCRIPT_DIR, COMMON_FILE), 'utf8');
  }
  return commonSource;
}

/** 读入脚本体并缓存。 */
function loadBody(name) {
  if (!bodyCache.has(name)) {
    bodyCache.set(name, fs.readFileSync(path.join(PAGE_SCRIPT_DIR, `${name}.js`), 'utf8'));
  }
  return bodyCache.get(name);
}

/** 序列化参数；U+2028/U+2029 是 JS 字符串字面量里的坑，显式转义。 */
function serializeArgs(args) {
  return JSON.stringify(args)
    .replace(/\u2028/g, '\\u2028')
    .replace(/\u2029/g, '\\u2029');
}

/**
 * 拼出可直接执行的页面脚本。
 *
 * @param name 页面脚本名（不带扩展名）
 * @param args 传给脚本的参数对象
 * @returns 完整脚本文本
 */
function buildPageScript(name, args = {}) {
  return `(async function (args) {\n${loadCommon()}\n${loadBody(name)}\n})(${serializeArgs(args)})`;
}

/**
 * 在标签页里执行内建页面脚本：优先走 Chromium Isolated World，测试替身退回 executeJavaScript。
 *
 * @param contents WebContents
 * @param name 页面脚本名
 * @param args 参数
 * @param options 执行世界选择（默认 `'isolated'`）
 * @returns 脚本返回值
 */
async function runPageScript(contents, name, args = {}, {world = 'isolated'} = {}) {
  const canIsolated = world === 'isolated' && typeof contents?.executeJavaScriptInIsolatedWorld === 'function';
  const canMain = typeof contents?.executeJavaScript === 'function';
  if (!contents || contents.isDestroyed() || (!canIsolated && !canMain)) {
    throw new Error('当前网页标签不可执行脚本');
  }
  const script = buildPageScript(name, args);
  if (canIsolated) {
    return contents.executeJavaScriptInIsolatedWorld(ISOLATED_WORLD_ID, [{code: script}], true);
  }
  return contents.executeJavaScript(script, true);
}

/**
 * 在主进程用 vm.Script 预检表达式或函数体，生成无 new Function / eval 的 Main World 脚本。
 *
 * @param code 待求值的 JS 表达式或函数体
 * @returns 可直接在页面 Main World 执行的 async IIFE
 */
function buildEvaluateScript(code) {
  let invokeExpr = '';
  try {
    new vm.Script(`(async () => (\n${code}\n))`);
    invokeExpr = `(async () => (\n${code}\n))()`;
  } catch {
    try {
      new vm.Script(`(async function () {\n${code}\n})`);
      invokeExpr = `(async function () {\n${code}\n})()`;
    } catch (error) {
      throw new Error('代码既不是表达式也不是合法的函数体: ' + (error && error.message ? error.message : String(error)));
    }
  }
  return `(async function () {
  try {
    const value = await ${invokeExpr};
    let json;
    try {
      json = JSON.stringify(value);
    } catch {
      json = JSON.stringify(String(value));
    }
    if (json === undefined) json = 'undefined';
    const truncated = json.length > 16000;
    return {
      ok: true,
      valueType: value === null ? 'null' : typeof value,
      json: truncated ? json.slice(0, 16000) + '...(truncated)' : json,
      truncated,
      url: window.location.href,
      title: document.title,
    };
  } catch (error) {
    return {
      ok: false,
      error: error && error.message ? error.message : String(error),
      url: window.location.href,
      title: document.title,
    };
  }
})()`;
}

/**
 * 在页面 Main World 执行用户求值脚本（不触发页面内 unsafe-eval CSP）。
 *
 * @param contents WebContents
 * @param code 待求值的 JS 表达式或函数体
 */
async function runEvaluateScript(contents, code) {
  if (!contents || contents.isDestroyed() || typeof contents.executeJavaScript !== 'function') {
    throw new Error('当前网页标签不可执行脚本');
  }
  return contents.executeJavaScript(buildEvaluateScript(code), true);
}

module.exports = {
  PAGE_SCRIPT_DIR,
  ISOLATED_WORLD_ID,
  buildPageScript,
  runPageScript,
  buildEvaluateScript,
  runEvaluateScript,
};
