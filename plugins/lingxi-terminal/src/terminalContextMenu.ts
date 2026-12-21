import type {TerminalEditCommand} from './contract';

/** 右键菜单用到的 xterm 最小能力子集：解耦真实 DOM 实例，方便单测直接验证行为。 */
export interface TerminalSelectionTarget {
  clearSelection: () => void;
  selectAll: () => void;
  focus: () => void;
}

export interface TerminalMenuActionDeps {
  /** 右键那一刻冻结的选区原文（与宿主冻结快照同口径，避免弹窗到点击之间选区变化）。 */
  readonly selectedText: string;
  readonly term: TerminalSelectionTarget;
  readonly writeClipboard?: (text: string) => Promise<boolean>;
  /** 将终端输出发给模型分析的动作（由 TerminalPane 传入冻结快照闭包）。 */
  readonly onAnalyze?: () => void | Promise<void>;
}

/**
 * 写入系统剪贴板。
 *
 * <p>复制与剪切共用这一路；失败只打日志并返回 false，避免剪切在写入失败时误清选区。</p>
 */
async function defaultWriteClipboard(text: string): Promise<boolean> {
  if (!text || typeof navigator === 'undefined' || !navigator.clipboard?.writeText) {
    return false;
  }
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch (err) {
    console.error('终端写入剪贴板失败:', err);
    return false;
  }
}

/**
 * 按终端当前状态计算右键菜单可用命令（顺序：剪切 → 复制 → 粘贴 → 全选 → 分析）。
 *
 * <p>只出此刻能执行的项：有选区才给复制，终端运行中且有选区才给剪切，终端运行中才给粘贴，
 * 可回填对话且有内容时才给分析。</p>
 */
export function resolveTerminalMenuCommands(input: {
  readonly hasSelection: boolean;
  readonly canWrite: boolean;
  readonly canAnalyze?: boolean;
}): TerminalEditCommand[] {
  const commands: TerminalEditCommand[] = [];
  if (input.hasSelection && input.canWrite) commands.push('cut');
  if (input.hasSelection) commands.push('copy');
  if (input.canWrite) commands.push('paste');
  commands.push('selectAll');
  if (input.canAnalyze) commands.push('analyzeOutput');
  return commands;
}

/**
 * 构造终端右键菜单的自定义动作表。
 *
 * <p>`paste` 刻意不写在这里：由宿主统一走 `runTextEditCommand('paste')`（桌面端调主进程
 * `webContents.paste()`），把原生粘贴事件直接送到已聚焦的 xterm 隐藏 textarea，
 * 既免去 `file://` 下 `clipboard.readText` 权限问题，也保留 xterm 的 bracketed paste 处理。</p>
 */
export function createTerminalMenuActions(
  deps: TerminalMenuActionDeps,
): Partial<Record<TerminalEditCommand, () => void | Promise<void>>> {
  const writeClipboard = deps.writeClipboard ?? defaultWriteClipboard;
  const copySelection = async (clearAfter: boolean): Promise<void> => {
    const ok = await writeClipboard(deps.selectedText);
    if (ok && clearAfter) {
      deps.term.clearSelection();
    }
    deps.term.focus();
  };

  return {
    copy: () => copySelection(false),
    cut: () => copySelection(true),
    selectAll: () => {
      deps.term.selectAll();
      deps.term.focus();
    },
    ...(deps.onAnalyze ? {analyzeOutput: deps.onAnalyze} : {}),
  };
}
