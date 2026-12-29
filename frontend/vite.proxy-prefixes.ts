/**
 * dev server 代理前缀的**单一真源**：前缀清单 + 匹配规则都只在这里写一次。
 *
 * <p>为什么从 `vite.config.ts` 挪出来：匹配规则本身也要能被用例验证。留一半在配置文件里、
 * 另一半在测试里重写一遍，那条断言就只能证明「测试自己想通了」，证明不了 dev server 的行为。</p>
 */

/** 后端 Controller 的 @RequestMapping 前缀清单（新增模块时在此追加）。 */
export const API_PREFIXES = [
  '/application',
  '/a',
  '/acp',
  '/agent',
  '/api',
  '/checklist',
  '/cli',
  '/config',
  '/email',
  '/execution',
  '/git',
  '/interaction-status',
  '/interaction',
  '/instruction',
  '/log',
  '/mcp',
  '/memory',
  '/model',
  '/personalization',
  '/profile',
  '/provider',
  '/remote',
  '/sandbox',
  '/scheduled-tasks',
  '/session',
  '/sessions',
  '/settings',
  '/skill',
  '/speech',
  '/ssh',
  '/startup',
  '/stats',
  '/storage',
  '/task',
  '/team',
  '/terminal',
  '/tool-call',
  '/tools',
  '/workspace',
  '/ws',
] as const;

/** 正则元字符转义：前缀都是字面量路径，不能让 `-` `.` 之类漏成通配。 */
const escapeRegExp = (value: string): string => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');

/**
 * 把一个前缀编译成「按路径段锚定」的正则串（供 vite 的 proxy 键使用）。
 *
 * <p><b>为什么必须锚到路径段而不是裸前缀</b>：vite 的字符串键是前缀匹配，`/a` 会连
 * `/activity` 一起吞掉——打开前端路由 `/activity` 会直接被代理到后端，拿回一份 404 JSON，
 * 界面白屏但控制台什么都不报。同类事故还有 `/api` 吞 `/api-docs` 之类。
 * 加上 `(/|\\?|$)` 之后，`/stats` 只认 `/stats`、`/stats?...` 与 `/stats/...`，前端路由不会再被吃掉。</p>
 *
 * @param prefix 后端前缀，如 `/stats`
 * @returns 以 `^` 开头的正则串，vite 会按 RegExp 处理
 */
export function toProxyPattern(prefix: string): string {
  return `^${escapeRegExp(prefix)}(/|\\?|$)`;
}

/** 编译后的代理表：键是锚定正则串，值是同一份转发配置（开启 ws 支持 WebSocket 升级）。 */
export function buildProxyMap(target: string): Record<string, {target: string; changeOrigin: boolean; ws: boolean}> {
  return Object.fromEntries(
    API_PREFIXES.map((prefix) => [toProxyPattern(prefix), {target, changeOrigin: true, ws: true}]),
  );
}

/**
 * 某个请求路径会不会被代理到后端。
 *
 * <p>用例与排错都用它：前端路由路径必须是 false，接口路径必须是 true。</p>
 *
 * @param pathname 请求路径（直接按 Vite `req.url` 原样含查询串匹配）
 * @returns true = 属于后端接口
 */
export function matchesApiPrefix(pathname: string): boolean {
  return API_PREFIXES.some((prefix) => new RegExp(toProxyPattern(prefix)).test(pathname));
}
