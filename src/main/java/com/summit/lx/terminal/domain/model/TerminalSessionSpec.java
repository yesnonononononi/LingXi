package com.summit.lx.terminal.domain.model;

/**
 * 创建终端会话的规整参数。
 *
 * @param shell 请求的 Shell 类型标识；为空时选用默认可用项
 * @param cols  初始列数（规整到 10~500，缺省 80）
 * @param rows  初始行数（规整到 4~200，缺省 24）
 * @param cwd   期望工作目录；非法或不存在时由启动层回落用户家目录
 */
public record TerminalSessionSpec(String shell, int cols, int rows, String cwd) {

    public static final int DEFAULT_COLS = 80;
    public static final int DEFAULT_ROWS = 24;
    public static final int MIN_COLS = 10;
    public static final int MAX_COLS = 500;
    public static final int MIN_ROWS = 4;
    public static final int MAX_ROWS = 200;

    public TerminalSessionSpec {
        shell = shell == null ? "" : shell.trim();
        cols = clampDimension(cols, DEFAULT_COLS, MIN_COLS, MAX_COLS);
        rows = clampDimension(rows, DEFAULT_ROWS, MIN_ROWS, MAX_ROWS);
        cwd = cwd == null ? "" : cwd.trim();
    }

    /** 规整单个终端尺寸：非正数回落缺省值，其余钳制在合理区间内。 */
    public static int clampDimension(int value, int fallback, int min, int max) {
        if (value <= 0) {
            return fallback;
        }
        return Math.max(min, Math.min(max, value));
    }
}
