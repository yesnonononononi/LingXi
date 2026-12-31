package com.summit.lx.shared.host;

import java.io.IOException;

/**
 * 宿主子进程执行端口：业务模块只依赖它，不直接接触框架运行时对象。
 *
 * <p>实现由工作流层提供（框架进程层适配），因此超时打断与进程树清理的口径仍然只有一处。
 * 需要跑一次性命令的业务代码（宿主版本探测、机器标识、git 调用）一律经这个入口。</p>
 */
public interface HostProcessRunner {

    /**
     * 把命令跑到结束，无论成败都返回结果。
     *
     * @param request 命令与执行约束
     * @return 退出码、合并输出与截断/超时标记
     * @throws IOException          命令无法启动或其 I/O 失败
     * @throws InterruptedException 等待期间线程被中断（命令会先被停掉）
     */
    HostProcessResult run(HostProcessRequest request) throws IOException, InterruptedException;
}
