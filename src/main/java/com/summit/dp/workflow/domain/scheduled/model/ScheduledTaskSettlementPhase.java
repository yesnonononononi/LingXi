package com.summit.dp.workflow.domain.scheduled.model;

/**
 * 一次结算落定的阶段：聚合结算的返回值，也是 SSE 通知载荷里 {@code phase} 的取值来源。
 *
 * <p>用枚举而不是字符串，是为了让「新增阶段」在编译期就能追到所有消费方
 * （通知文案、失败摘要、前端映射），而不是靠 {@code equals("...")} 在运行期静默漏掉一支。</p>
 */
public enum ScheduledTaskSettlementPhase {
    /** 执行成功。 */
    SUCCEEDED,
    /** 失败但未耗尽连续重试，已排入短窗口重试。 */
    RETRY_SCHEDULED,
    /** 失败且重试已耗尽（或本就不重试），等下一正常周期。 */
    FAILED,
    /** 用户手动停止。 */
    CANCELLED
}
