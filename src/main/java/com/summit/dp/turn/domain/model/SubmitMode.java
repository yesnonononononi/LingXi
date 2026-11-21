package com.summit.dp.turn.domain.model;

/**
 * 本次请求的发送意图。
 *
 * <p>它是**轮次快照**，不是可变的界面状态：一条消息发出去时是什么模式，
 * 历史回看就必须永远是什么模式。{@code AUTO} 表示普通提问；
 * {@code PLAN} 表示用户要求「先出方案再动手」（框架据此收窄工具与权限档位）。</p>
 */
public enum SubmitMode {

    AUTO,
    PLAN;

    /**
     * 由受理时的 requirePlan 旗标解析。
     *
     * @param requirePlan 是否要求先出计划；null / false 均为普通提问
     * @return 提交模式
     */
    public static SubmitMode resolve(Boolean requirePlan) {
        return Boolean.TRUE.equals(requirePlan) ? PLAN : AUTO;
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

    /** 是否需要在界面上标出；普通提问不标 —— 每条都挂个 /auto 只是噪音。 */
    public boolean isMarked() {
        return this == PLAN;
    }
}
