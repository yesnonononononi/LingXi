package com.summit.dp.workflow.infrastructure.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** 组件布局由后端掌握，安装位置变化不需要启动器逐项配置。 */
public record SandboxRuntimeLayout(Path directory, boolean windows) {
    public static SandboxRuntimeLayout resolve(Path applicationDirectory) {
        Path root = applicationDirectory.toAbsolutePath().normalize();
        // 用源码清单识别开发布局，运行资源未准备时也不会误选安装包目录。
        Path directory = Files.isRegularFile(root.resolve("frontend/package.json"))
                ? root.resolve("frontend/build/runtime") : root.resolve("resources/runtime");
        return new SandboxRuntimeLayout(directory,
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("windows"));
    }

    public Path nodeExecutable() { return directory.resolve(windows ? "node/node.exe" : "node/node"); }

    /** 随包组件只有 Node（旧沙箱方案的 SRT / MXC SDK / PortableGit 已删除），其余命令走宿主 PATH。 */
    public Map<String, String> commandEnvironment(Map<String, String> overrides) {
        Map<String, String> result = new LinkedHashMap<>(overrides);
        boolean configuredPath = result.keySet().stream().anyMatch(key -> windows ? key.equalsIgnoreCase("PATH") : key.equals("PATH"));
        if (!configuredPath) {
            List<String> directories = new ArrayList<>(windows ? List.of(directory.resolve("node").toString(),
                    Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32").toString())
                    : List.of(directory.resolve("node").toString(), "/usr/bin", "/bin"));
            // 宿主 PATH 追加在末尾：否则 docker / python / java / git 这类宿主安装的 CLI 在沙箱里
            // 一律找不到。自带 Node 必须优先，能否读写/联网仍由沙箱策略裁决（绝对路径本来就能调用）。
            String inherited = System.getenv("PATH");
            if (windows && inherited != null && !inherited.isBlank()) directories.add(inherited);
            result.put("PATH", String.join(windows ? ";" : ":", directories));
        }
        return Map.copyOf(result);
    }
}
