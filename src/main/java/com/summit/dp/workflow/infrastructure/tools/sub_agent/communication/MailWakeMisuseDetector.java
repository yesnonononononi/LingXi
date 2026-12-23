package com.summit.dp.workflow.infrastructure.tools.sub_agent.communication;

import com.summit.dp.execution.ExecutionAttributes;
import com.summit.dp.execution.application.service.ExecutionLocator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;

/**
 * 判定一次发信是不是「主理人拿邮件当唤醒/催办通道」的误用，供发信回执追加提醒。
 *
 * <p><b>为什么要在回执里提醒</b>：邮件没有唤醒语义 —— 只有协作根执行会驻留等待，队员结束即
 * 终态、不再被任何消息唤醒。主理人若用邮件叫一个已收工的队员做事，那封信只会永久停在待处理，
 * 而回执照旧报「已投递」，模型据此以为已经安排下去了。提示词里的禁令是软约束，这里补一次
 * 运行期反馈。</p>
 *
 * <p><b>判据两条，缺一都不是本提醒的适用面</b>：①发送方是根执行（根执行没有
 * {@code ROOT_EXECUTION_ID}，即主理人本人）；②收件子会话当前没有任何未终结执行。
 * 收件是根会话（主理人自己）或队员发信都不在此列。</p>
 */
@Component
@RequiredArgsConstructor
public class MailWakeMisuseDetector {

    private final ExecutionLocator executionLocator;

    /**
     * @param attributes         发信执行的受控属性
     * @param recipientSessionId 收件会话 id
     * @param rootSessionId      协作根会话 id
     * @return 提醒文案；不构成误用时为空
     */
    public Optional<String> detect(Map<String, Object> attributes, Long recipientSessionId, Long rootSessionId) {
        // 1, 只有根执行（主理人）发信才谈得上「用邮件唤醒队员」；成员发信不在适用面内。
        if (ExecutionAttributes.readLong(attributes, ExecutionAttributes.ROOT_EXECUTION_ID) != null) {
            return Optional.empty();
        }
        // 收件会话就是根会话（邮给自己）也不属适用面。
        if (recipientSessionId == null || rootSessionId == null || recipientSessionId.equals(rootSessionId)) {
            return Optional.empty();
        }

        // 2, 收件子会话肯定存在（邮箱归属会话），只看它当前有没有在跑的执行。
        if (!executionLocator.activeExecutionIds(recipientSessionId).isEmpty()) {
            return Optional.empty();
        }

        return Optional.of(String.format(
                "Note: You are attempting to delegate/wake a member incorrectly — sub-session %d has no active running execution, "
                        + "so this email will not be read. Once a teammate finishes execution it enters a terminal state and will not be woken by any message; "
                        + "use call_sub_agent to assign new work instead.", recipientSessionId));
    }
}
