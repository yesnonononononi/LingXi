package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 只读审查的结论。
 *
 * @param passed 是否通过
 * @param reason 不通过的原因或差距；通过时可为空
 */
public record ReviewVerdict(boolean passed, String reason) {

    public static ReviewVerdict ok() {
        return new ReviewVerdict(true, null);
    }

    public static ReviewVerdict failed(String reason) {
        return new ReviewVerdict(false, reason);
    }
}
