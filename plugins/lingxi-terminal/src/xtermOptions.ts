import type {ITerminalOptions} from '@xterm/xterm';
import {resolveTerminalTheme, TERMINAL_MIN_CONTRAST_RATIO} from './xtermTheme';

/**
 * xterm 的初始配置只留这一份。
 *
 * <p>面板只管生命周期（连接、resize、销毁），配色与对比度兜底全在这里，主题切换时重算一次
 * `resolveTerminalTheme()` 就够了。放成独立函数是为了让用例能脱离浏览器验证这些值 ——
 * 塞在 `new Terminal({...})` 里就只能靠翻代码肉眼确认。</p>
 *
 * @param styles 取令牌的样式来源，默认读文档根
 * @returns 可直接交给 `new Terminal()` 的配置
 */
export function resolveTerminalOptions(
  styles?: Pick<CSSStyleDeclaration, 'getPropertyValue'>,
): ITerminalOptions {
  return {
    fontFamily: '"Cascadia Mono", Consolas, "Microsoft YaHei Mono", monospace',
    fontSize: 13,
    lineHeight: 1.2,
    cursorBlink: true,
    scrollback: 5000,
    theme: resolveTerminalTheme(styles),
    // 调色板只管 16 色，程序自己挑的 256 色/真彩色仍可能撞背景，这层兜住可读性
    minimumContrastRatio: TERMINAL_MIN_CONTRAST_RATIO,
  };
}
