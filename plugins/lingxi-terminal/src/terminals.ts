import type {PluginCtx} from './contract';
import {SHELL_PREF_KEY, TERMINAL_ICON} from './host';
import {t} from './i18n';

/**
 * 终端标签的打开口径（插件内唯一真源）。
 *
 * <p>标签 id 按「一页终端」分配，而不是固定一个：宿主的标签条本来就允许多开，用同一个 id
 * 打开第二次是**就地覆盖并激活** —— 表现就是「在新标签页里点终端，又跳回原来那页」，
 * 第二个 pty 永远生不出来。`replaceKey` 只在「顶掉当前空白页」时出现。</p>
 *
 * <p>两个入口语义不同，不要合并：{@link createTerminal} 是无条件新建，
 * {@link openTerminal} 是幂等的打开/切换（快捷键连按不该越开越多）。</p>
 */

let seq = 0;
/** 还活着的终端标签 id（按打开顺序）：`openTerminal` 靠它决定切回哪一个。 */
const liveIds: string[] = [];
/** 运行中的终端写入器：tabId -> pty.write 包装函数。 */
const writers = new Map<string, (data: string) => void>();
/** 终端刚创建、pty 尚未就绪前收到的命令队列，connect 完成后立即刷出。 */
const pendingCommands = new Map<string, string[]>();

function open(ctx: PluginCtx, id: string, replaceKey?: string): string {
  return ctx.previewTabs.open({
    id,
    title: t('terminalPlugin.tabTitle', undefined, '终端'),
    iconPath: TERMINAL_ICON,
    data: {shell: ctx.storage.get<string>(SHELL_PREF_KEY, '')},
    replaceKey,
  });
}

/** 新建一页终端：每次分配独立 id，可指定顶掉的空白页。 */
export function createTerminal(ctx: PluginCtx, options: {replaceKey?: string} = {}): string {
  const id = `t${++seq}`;
  liveIds.push(id);
  return open(ctx, id, options.replaceKey);
}

/** 打开/切换终端：已有终端标签时切回最近那页，不再叠一条 pty。 */
export function openTerminal(ctx: PluginCtx): string {
  const last = liveIds[liveIds.length - 1];
  return last ? open(ctx, last) : createTerminal(ctx);
}

/** 注册当前标签页的 pty 写入器。 */
export function registerTerminalWriter(id: string, write: (data: string) => void): void {
  writers.set(id, write);
}

/** 注销当前标签页的 pty 写入器。 */
export function unregisterTerminalWriter(id: string): void {
  writers.delete(id);
}

/** 取出并清空等待 pty 就绪的命令队列。 */
export function drainTerminalCommands(id: string): string[] {
  const items = pendingCommands.get(id);
  if (!items) return [];
  pendingCommands.delete(id);
  return items;
}

/**
 * 将聊天代码块派发的命令送到当前终端（没有则新建并切到终端标签）。
 *
 * <p>pty 尚未启动完时先入队，等 `TerminalPane` 连接成功后再写入，避免首次点击丢命令。</p>
 */
export function dispatchTerminalCommand(
  ctx: PluginCtx,
  payload: {action: 'insert' | 'run'; command: string},
): void {
  if (!payload.command) return;
  openTerminal(ctx);
  const id = liveIds[liveIds.length - 1];
  if (!id) return;
  // markdown-it 围栏 token.content 末尾恒带换行，填入时必须先去掉尾换行，否则会被当成回车立即执行
  const normalized = payload.command.replace(/[\r\n]+$/, '').replace(/\r?\n/g, '\r');
  if (!normalized) return;
  const data = payload.action === 'run' ? `${normalized}\r` : normalized;
  const writer = writers.get(id);
  if (writer) {
    writer(data);
    return;
  }
  const queue = pendingCommands.get(id);
  if (queue) queue.push(data);
  else pendingCommands.set(id, [data]);
}

/**
 * 注销一页终端：由 `TerminalPane` 卸载时调用（关标签、插件停用）。
 *
 * <p>不清会留一个「点不回来」的 id 在账上，切回时就又开一页新的。</p>
 */
export function releaseTerminal(id: string): void {
  writers.delete(id);
  pendingCommands.delete(id);
  const index = liveIds.indexOf(id);
  if (index >= 0) liveIds.splice(index, 1);
}
