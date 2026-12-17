package com.summit.dp.workflow.infrastructure.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 沙箱配置：安装位置、可写状态目录与沙箱内命令的环境。
 *
 * <p>applicationDirectory 只作安装位置身份（随包文档与技能路径据此解析），不参与 PATH 组装；
 * Windows 使用原生双账号沙箱。</p>
 */
@ConfigurationProperties("lingxi.sandbox")
public record SandboxProperties(
        Path applicationDirectory,
        Path stateDirectory,
        Duration startupTimeout,
        Duration fileTimeout,
        Map<String, String> environment
) {
    public SandboxProperties {
        applicationDirectory = applicationDirectory == null ? null : applicationDirectory.toAbsolutePath().normalize();
        stateDirectory = (stateDirectory == null ? Path.of(System.getProperty("user.home"), ".lingxi", "sandbox")
                : stateDirectory).toAbsolutePath().normalize();
        startupTimeout = startupTimeout == null ? Duration.ofSeconds(30) : startupTimeout;
        fileTimeout = fileTimeout == null ? Duration.ofSeconds(30) : fileTimeout;
        environment = commandEnvironment(environment == null ? Map.of() : environment);
    }

    /**
     * 沙箱内命令环境：PATH 只有系统目录与宿主 PATH（应用不随包分发任何命令行工具）。
     *
     * <p>Windows 先放 System32 兜底（沙箱账号下 PATH 缺失时 cmd、whoami 这类系统命令仍要能找到），
     * 再把宿主 PATH 追加在末尾——否则 docker / python / git 这类宿主装的 CLI 在沙箱里一律找不着。
     * 调用方显式给了 PATH 就整份用调用方的，不叠加；类 Unix 只保留系统目录，不继承宿主 PATH。</p>
     */
    private static Map<String, String> commandEnvironment(Map<String, String> overrides) {
        Map<String, String> result = new LinkedHashMap<>(overrides);
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows");
        boolean configured = result.keySet().stream().anyMatch(key -> windows ? key.equalsIgnoreCase("PATH") : key.equals("PATH"));
        if (configured) {
            return Map.copyOf(result);
        }
        List<String> directories = new ArrayList<>(windows
                ? List.of(Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32").toString())
                : List.of("/usr/bin", "/bin"));
        String inherited = System.getenv("PATH");
        if (windows && inherited != null && !inherited.isBlank()) {
            directories.add(inherited);
        }
        result.put("PATH", String.join(windows ? ";" : ":", directories));
        return Map.copyOf(result);
    }
}
