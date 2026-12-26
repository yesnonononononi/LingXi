package com.summit.lx.workflow.application.lifecycle;

/**
 * 一次恢复请求：恢复谁、谁触发的。
 *
 * <p>执行归属会话不在这里传：消费端从执行检查点读回（{@code ExecutionIdentity.sessionId}），
 * 两处各带一份只会多出「以谁为准」的问题。</p>
 */
public final class ResumeRequest {

    private final String executionId;
    private final ResumeTriggerType triggerType;

    private ResumeRequest(String executionId, ResumeTriggerType triggerType) {
        if (executionId == null || executionId.isBlank()) {
            throw new IllegalArgumentException("恢复请求必须带执行标识");
        }
        if (triggerType == null) {
            throw new IllegalArgumentException("恢复请求必须带触发来源");
        }
        this.executionId = executionId;
        this.triggerType = triggerType;
    }

    /** 构造一次恢复请求。 */
    public static ResumeRequest create(String executionId, ResumeTriggerType triggerType) {
        return new ResumeRequest(executionId, triggerType);
    }

    public String executionId() {
        return executionId;
    }

    public ResumeTriggerType triggerType() {
        return triggerType;
    }
}
