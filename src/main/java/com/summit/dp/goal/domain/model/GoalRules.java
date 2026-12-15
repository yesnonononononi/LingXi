package com.summit.dp.goal.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 目标的长度与轮次约束集中在这里。
 *
 * <p>散落在服务、拦截器、文案渲染三处各写一个数字，改上限时必然漏一处，
 * 于是「表里存得下但注入时爆上下文」这类问题会在线上才暴露。</p>
 */
public final class GoalRules {

    /** 单次目标最多判定多少轮，用尽即挂起等人工，不再自动续跑。 */
    public static final int MAX_ROUNDS = 20;

    /**
     * 审查型验收的独立轮次上限：远低于命令型。
     *
     * <p>命令报错文本稳定，停滞检测能接住；模型评审每次换一种措辞就能绕过文本归一化，
     * 只能靠硬轮次预算收住费用。</p>
     */
    public static final int MAX_REVIEW_ROUNDS = 4;

    /** 同一失败原因的连续上限：达到即判为原地打转。 */
    public static final int MAX_STALL = 3;

    public static final int MAX_TEXT = 2000;
    public static final int MAX_COMMAND = 1000;
    public static final int MAX_GAP = 800;
    public static final int MAX_FINGERPRINT = 64;

    private GoalRules() { }

    /** 该验收方式的轮次上限：审查型单独一档。 */
    public static int roundLimit(GoalAcceptKind kind) {
        return kind == GoalAcceptKind.REVIEW ? MAX_REVIEW_ROUNDS : MAX_ROUNDS;
    }

    /** 归一化目标正文：去首尾空白，空正文直接拒绝。 */
    static String requireText(String text) {
        String trimmed = text == null ? "" : text.trim();
        if (trimmed.isEmpty()) {
            throw new ClientException("目标内容不能为空");
        }
        return cap(trimmed, MAX_TEXT);
    }

    /** 命令型验收必须有命令；手工型由调用方传 {@code null}。 */
    static String requireCommand(String command) {
        String trimmed = command == null ? "" : command.trim();
        if (trimmed.isEmpty()) {
            throw new ClientException("命令型验收必须给出验收命令");
        }
        return cap(trimmed, MAX_COMMAND);
    }

    /** 截断到上限，超出部分用省略号表示，绝不静默丢内容。 */
    public static String cap(String value, int limit) {
        if (value == null) {
            return null;
        }
        return value.length() <= limit ? value : value.substring(0, limit) + "…";
    }

    /**
     * 失败原因指纹：剥掉数字、盘符路径与空白差异后取前若干字符。
     *
     * <p>直接对原文取指纹没有意义：模型每轮换个说法、编译器每行带不同行号，
     * 「同一个错误」会被算成新错误，停滞检测永远不触发。</p>
     */
    public static String fingerprint(String gap) {
        String flattened = gap == null ? "" : gap
                .replaceAll("[0-9]+", "#")
                .replaceAll("[A-Za-z]:[\\\\/]\\S*", "#")
                .replaceAll("\\s+", " ")
                .trim();
        return cap(flattened, MAX_FINGERPRINT);
    }
}
