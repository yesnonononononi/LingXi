package com.summit.lx.shared.host;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * 一次宿主子进程的完整描述：命令、期限、工作目录、输出保留上限与环境覆盖。
 *
 * <p>字段语义与框架进程层同口径（本端口由工作流层的适配器落到那一层）：</p>
 * <ul>
 *   <li>{@code timeout} 必须是正的期限，没有「不设期限」的调用场景；</li>
 *   <li>{@code maxOutputChars} 是<b>保留</b>的字符数，{@link Long#MAX_VALUE} 表示不限；</li>
 *   <li>{@code workDir} 为 {@code null} 时继承调用方的工作目录；</li>
 *   <li>{@code environment} 是覆盖集而不是完整环境：键同名即替换，其余变量原样继承。</li>
 * </ul>
 *
 * <p>输出一律按 UTF-8 解码，故不在这里再放一个字符集字段。</p>
 *
 * @param command        可执行文件与参数，不可为空
 * @param timeout        执行期限
 * @param workDir        子进程工作目录，{@code null} 表示继承
 * @param maxOutputChars 保留的输出字符数
 * @param environment    覆盖进子进程环境的变量
 */
public record HostProcessRequest(
        List<String> command,
        Duration timeout,
        Path workDir,
        long maxOutputChars,
        Map<String, String> environment) {

    public HostProcessRequest {
        command = List.copyOf(command);
        environment = environment == null ? Map.of() : Map.copyOf(environment);
    }

    /**
     * 最简请求：继承工作目录与环境、不限输出，只需命令与期限。
     *
     * @param command 可执行文件与参数
     * @param timeout 执行期限
     * @return 请求
     */
    public static HostProcessRequest of(List<String> command, Duration timeout) {
        return new HostProcessRequest(command, timeout, null, Long.MAX_VALUE, Map.of());
    }
}
