package com.summit.lx.profile.infrastructure.archive;

import java.util.Arrays;
import java.util.List;

/**
 * 配置里**属于某台机器**的字段：导出要剥掉，导入要清空。
 *
 * <p><b>为什么必须集中一处</b>：这类字段散落在不同文件里，逐个在业务代码里处理的结果是
 * 新增一处就漏一处。清单只有一个定义点，导出与导入两条路径共用，避免口径漂移。</p>
 *
 * <p><b>不带过去会怎样</b>：{@code storage.dataDir} 决定 H2 库位置，带过去会让新机器的库指向老机器
 * 的目录，表现为「数据全丢了」且不报错；{@code storage.skillDir} 指向不存在的目录，技能静默不可用。</p>
 *
 * <p>字段用「记录内的嵌套路径」定位（如 {@code settings.json} 单例记录里的 {@code storage.dataDir}）：
 * 配置文件都是嵌套 JSON，用扁平键名定位不到嵌套字段。</p>
 */
public enum MachineLocalField {

    /** 数据目录：决定 H2 库文件位置。 */
    DATA_DIR("settings.json", List.of("storage", "dataDir")),
    /** 技能目录：用户在设置页指定的本机路径。 */
    SKILL_DIR("settings.json", List.of("storage", "skillDir")),
    /** 桌面宿主行为（防休眠、关闭时隐藏到系统托盘）：只描述本机 Tauri 宿主，不跨设备携带。 */
    DESKTOP("settings.json", List.of("desktop"));

    private final String file;
    private final List<String> path;

    MachineLocalField(String file, List<String> path) {
        this.file = file;
        this.path = path;
    }

    public String file() {
        return file;
    }

    public List<String> path() {
        return path;
    }

    /** 报告与日志用的可读标识，例如 {@code settings.json:storage.dataDir}。 */
    public String label() {
        return file + ":" + String.join(".", path);
    }

    public static List<MachineLocalField> ofFile(String fileName) {
        return Arrays.stream(values())
                .filter(item -> item.file.equals(fileName))
                .toList();
    }
}
