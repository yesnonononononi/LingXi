package com.summit.dp.workflow.application.lifecycle;

/**
 * 根会话受理准入的结果：放行，或给出唯一阻断原因。
 *
 * <p>调用方按场景消费：受理入口见到阻断就入队，立即执行入口见到阻断就报错。
 * 判据本身只有一份，见 {@link RootAdmission}。</p>
 *
 * @param allowed 是否放行
 * @param blocker 阻断原因；放行时为 {@code null}
 */
public record AdmissionResult(boolean allowed, AdmissionBlocker blocker) {

    public static AdmissionResult allow() {
        return new AdmissionResult(true, null);
    }

    public static AdmissionResult blocked(AdmissionBlocker blocker) {
        return new AdmissionResult(false, blocker);
    }

    /** 阻断原因的业务文案；放行时返回空串，调用方不该在放行时取用。 */
    public String reason() {
        return blocker == null ? "" : blocker.reason();
    }
}
