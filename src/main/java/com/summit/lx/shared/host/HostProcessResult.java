package com.summit.lx.shared.host;

/**
 * 一次宿主子进程的结果。
 *
 * <p>stdout 与 stderr 合并成 {@link #output()}：只读探针靠它取版本号，git 的诊断信息也在这份文本里。</p>
 *
 * @param exitCode  进程退出码；{@link #timedOut()} 为真时无意义
 * @param output    合并后的输出，可能因超出保留上限被截断
 * @param truncated 输出是否超出保留上限
 * @param timedOut  是否因超时被终止
 */
public record HostProcessResult(int exitCode, String output, boolean truncated, boolean timedOut) {

    /**
     * 命令是否以退出码 0 结束。
     *
     * <p>与框架同口径：只看退出码，超时须由调用方先看 {@link #timedOut()}。</p>
     *
     * @return 退出码是否为 0
     */
    public boolean isSuccess() {
        return exitCode == 0;
    }
}
