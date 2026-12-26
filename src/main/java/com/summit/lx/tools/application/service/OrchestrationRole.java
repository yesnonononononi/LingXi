package com.summit.lx.tools.application.service;

/**
 * 执行在协作链路里扮演的角色：决定它能拿到哪些协作工具、走哪一份话术。
 *
 * <p><b>为什么是枚举而不是布尔</b>：被委派的子执行有两种语义完全不同的身份。团队成员可以发邮件
 * 与队友、主理人协调；通用子代理既没有队友也没有团队，给了邮件工具，提示词里就只能写出
 * 「你看不到成员名单，但可以发信给队友」这种自相矛盾的话。用 {@code member} 布尔表达三态，
 * 最后必然演变成 {@code member && !solo && teamId != null} 这类四处各写一份的判据。</p>
 *
 * <p>同一份角色同时驱动提示词渲染（{@code TeamPromptComposer}）与工具授权
 * （{@code ToolListProcessor}）—— 两处共用它，否则「说自己是独任执行者、却拿到团队成员的工具」
 * 这类错配迟早出现。</p>
 */
public enum OrchestrationRole {

    /** 根执行：团队指挥者或单 Agent 会话。唯一可能持有委派权的角色。 */
    ROOT,

    /** 团队成员：可发邮件协调，没有委派权。 */
    MEMBER,

    /** 通用子代理：非团队会话委派出来的执行，无委派权与队友名单，但可通过邮件与主理人双向通信。 */
    SOLO;

    /**
     * 是否为根档：未显式声明角色（只测某一条分支的构造点）按根执行处理。
     *
     * <p>「没声明」与「不是子执行」在这里是同一件事 —— 子执行身份必须由委派方显式给出，
     * 不会因为漏填就变成默认值。</p>
     */
    public static boolean isRoot(OrchestrationRole role) {
        return role == null || role == ROOT;
    }
}
