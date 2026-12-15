package com.summit.dp.session.application.service;

import com.summit.core.conversation.message.UserMessageEntity;

/**
 * 执行中断后补进模型上下文的那条提示：运行异常兜底与崩溃重启合入共用的唯一文案来源。
 *
 * <p><b>为什么是带 {@code pendingCompaction} 标记的用户消息</b>：中途插入 {@code system} 角色会让
 * Anthropic 重排/缓存失效，也会被 OpenAI 兼容网关拒收；标记位让它在下次压缩时自然退出上下文。</p>
 */
public final class InterruptionNotice {

    /** 唯一文案：比较与构造都用它，避免两处各抄一份导致判重失效。 */
    public static final String TEXT =
            "[System Notice] The previous execution was interrupted before completion; "
                    + "all progress and tool work above are preserved.";

    private InterruptionNotice() {
    }

    /** 构造一条新的中断提示消息。 */
    public static UserMessageEntity notice() {
        return UserMessageEntity.from(TEXT).markPendingCompaction();
    }
}
