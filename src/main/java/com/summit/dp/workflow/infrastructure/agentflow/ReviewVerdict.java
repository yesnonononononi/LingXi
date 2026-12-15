package com.summit.dp.workflow.infrastructure.agentflow;

/**
 * 只读审查的结论。
 *
 * <p><b>裁判说「没做到」和「裁判自己没判成」是两件事</b>：前者是业务不通过，该走失败分支；
 * 后者是裁判故障，把已经做好的节点退回重写只会越修越坏，因此必须单独标出来交给调度方停机。</p>
 *
 * @param passed     是否通过
 * @param reason     不通过的原因或差距；通过时可为空
 * @param judgeFault 是否因裁判自身故障而无结论（调用失败、超时、结论解析不出）
 */
public record ReviewVerdict(boolean passed, String reason, boolean judgeFault) {

    public static ReviewVerdict ok() {
        return new ReviewVerdict(true, null, false);
    }

    /** 裁判正常判定的不通过：走失败分支。 */
    public static ReviewVerdict failed(String reason) {
        return new ReviewVerdict(false, reason, false);
    }

    /** 裁判自己没判成：不通过，但不许当成业务失败去分流。 */
    public static ReviewVerdict fault(String reason) {
        return new ReviewVerdict(false, reason, true);
    }
}
