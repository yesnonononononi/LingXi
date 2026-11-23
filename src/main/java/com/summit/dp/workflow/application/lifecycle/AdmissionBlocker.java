package com.summit.dp.workflow.application.lifecycle;

/**
 * 根会话受理准入的阻断原因：一处定义，文案与判据都从这里取。
 *
 * <p>原先同一件事在三处各写一份中文提示（执行中 / 等待恢复 / 有待发送消息），
 * 前端无法区分，排障时也只能靠猜。枚举让「为什么被拦」成为可传递的事实。</p>
 */
public enum AdmissionBlocker {

    /** 该根会话已有在执行（或已受理未开跑）的执行。 */
    RUNNING("该会话正在执行中，请等待本轮结束或先停止"),

    /** 该根会话有等待审批 / 等待恢复的挂起执行。 */
    SUSPENDED("会话有等待恢复的执行，请先处理待审批事项或恢复执行"),

    /** 恢复协调器正在处理该会话，窗口内不接受新轮。 */
    RESUMING("会话正在恢复执行，请稍候再发送"),

    /** 该会话已有待发送消息排队，新消息只能排到队尾。 */
    QUEUED("会话有待发送消息，请先处理队列");

    private final String reason;

    AdmissionBlocker(String reason) {
        this.reason = reason;
    }

    /** 面向用户的业务文案。 */
    public String reason() {
        return reason;
    }
}
