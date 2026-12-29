package com.summit.lx.git.infrastructure.process;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

/**
 * 一次 git 调用的参数、工作目录与超时。
 *
 * <p>只描述 git 自己的 argv：可执行文件、固定的 {@code -c} 选项与统一环境变量由
 * {@link GitCommandExecutor} 装配，调用方不必逐处重复。</p>
 *
 * @param args    传给 git 的参数，不含可执行文件本身
 * @param workDir git 的工作目录，命令在该目录执行
 * @param timeout 执行超时
 */
public record GitCommand(List<String> args, Path workDir, Duration timeout) {

    /** 本地读写命令的超时：本地仓库操作不应耗时更久。 */
    public static final Duration LOCAL_TIMEOUT = Duration.ofSeconds(20);

    /** 远端网络命令的超时：含凭据协商与对象传输。 */
    public static final Duration NETWORK_TIMEOUT = Duration.ofSeconds(120);

    public GitCommand {
        args = List.copyOf(args);
    }

    /**
     * 构造一条本地命令。
     *
     * @param workDir git 的工作目录
     * @param args    传给 git 的参数
     * @return 使用 {@link #LOCAL_TIMEOUT} 的命令
     */
    public static GitCommand local(Path workDir, String... args) {
        return new GitCommand(Arrays.asList(args), workDir, LOCAL_TIMEOUT);
    }

    /**
     * 构造一条远端网络命令。
     *
     * @param workDir git 的工作目录
     * @param args    传给 git 的参数
     * @return 使用 {@link #NETWORK_TIMEOUT} 的命令
     */
    public static GitCommand network(Path workDir, String... args) {
        return new GitCommand(Arrays.asList(args), workDir, NETWORK_TIMEOUT);
    }

    /**
     * 换一个超时。
     *
     * @param timeout 新的执行超时
     * @return 参数与工作目录不变、超时替换后的命令
     */
    public GitCommand withTimeout(Duration timeout) {
        return new GitCommand(args, workDir, timeout);
    }
}
