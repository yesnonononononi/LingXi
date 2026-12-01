package com.summit.dp.turn.domain.model;

import com.summit.dp.shared.exception.ClientException;

/**
 * 本次请求的发送意图。
 *
 * <p>它是**轮次快照**，不是可变的界面状态：一条消息发出去时是什么模式，
 * 历史回看就必须永远是什么模式。</p>
 *
 * <p>三个值共用一条只读链路（{@link #isReadOnly()}），差异只在于额外的私货：
 * {@link #PLAN} 额外拿到 {@code create_plan} 并等用户确认；{@link #ASK} 反过来
 * 剔除计划卡、选择卡、执行清单与子代理协作，只留只读问答所需的能力。</p>
 */
public enum SubmitMode {

    /** 普通提问：权限档位沿用用户配置，工具集不做额外裁剪。 */
    AUTO,

    /** 先出方案再动手：只读档 + {@code create_plan}，等用户批准。 */
    PLAN,

    /** 只读问答：与 {@link #PLAN} 同样收口到只读档，但不给任何出方案与派活的能力。 */
    ASK;

    /**
     * 严格解析接口入参：非法值明确失败，绝不静默回退。
     *
     * <p>与 {@link #parse(String)} 分工：那个给库里的历史行兜底，这个是入口校验 ——
     * 入口悄悄把拼错的模式当成 {@code AUTO}，用户会得到一次「明明选了只读却在改文件」。</p>
     *
     * @param raw 原始模式值；空白表示未指定
     * @return 解析出的模式；空白为 {@link #AUTO}
     */
    public static SubmitMode parseStrict(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        for (SubmitMode mode : values()) {
            if (mode.name().equalsIgnoreCase(raw.trim())) {
                return mode;
            }
        }
        throw new ClientException("不支持的发送模式: " + raw);
    }

    /** 落库值非法时的兜底：看不见的模式按普通提问处理，绝不让读取抛异常把历史打挂。 */
    public static SubmitMode parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return AUTO;
        }
        for (SubmitMode mode : values()) {
            if (mode.name().equalsIgnoreCase(raw.trim())) {
                return mode;
            }
        }
        return AUTO;
    }

    /** 是否要求本轮全程禁止写入（文件写工具、终端工具与沙箱可写性一并收口）。 */
    public boolean isReadOnly() {
        return this == PLAN || this == ASK;
    }

    /** 是否先出方案等确认：决定是否补 {@code create_plan}。 */
    public boolean isPlan() {
        return this == PLAN;
    }

    /** 是否只读问答：决定是否剔除计划卡、选择卡、执行清单与子代理协作。 */
    public boolean isAsk() {
        return this == ASK;
    }

    /** 是否需要在界面上标出；普通提问不标 —— 每条都挂个 /auto 只是噪音。 */
    public boolean isMarked() {
        return this != AUTO;
    }
}
