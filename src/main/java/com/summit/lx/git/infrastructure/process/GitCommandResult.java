package com.summit.lx.git.infrastructure.process;

/**
 * 一次 git 调用的结果。
 *
 * <p>stdout 与 stderr 合并成 {@link #output()}：git 的诊断信息在 stderr 上，
 * 解析成功结果时用它，报错时同一份文本就是要给用户看的原因。</p>
 *
 * @param exitCode  进程退出码；{@link #timedOut()} 为真时无意义
 * @param output    合并后的输出，可能因超出保留上限被截断
 * @param truncated 输出是否超出保留上限
 * @param timedOut  是否因超时被终止
 */
public record GitCommandResult(int exitCode, String output, boolean truncated, boolean timedOut) {

    /** 命令是否成功结束。 */
    public boolean isSuccess() {
        return exitCode == 0 && !timedOut;
    }

    /**
     * 失败时的可读原因：优先透出 git 自身的输出，输出为空才退回退出码。
     *
     * @return 可直接展示给用户的原因
     */
    public String failureReason() {
        if (timedOut) {
            return "Git 命令执行超时";
        }
        String text = output == null ? "" : output.strip();
        return text.isEmpty() ? "Git 以退出码 " + exitCode + " 结束" : text;
    }
}
