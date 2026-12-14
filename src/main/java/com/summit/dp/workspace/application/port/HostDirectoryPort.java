package com.summit.dp.workspace.application.port;

import java.nio.file.Path;
import java.util.List;

/**
 * 后端机器目录枚举端口（端口反转）：应用层只描述「要哪些目录」，怎么读到盘上是基础设施的事，
 * 与 {@code WorkspaceSessionPurgePort} 同一手法。
 */
public interface HostDirectoryPort {

    /** 列出一个目录的直接子目录（跳过符号链接与噪音目录）。 */
    List<Path> subdirectories(Path dir);

    /** 文件系统根。 */
    List<Path> fileSystemRoots();

    /** 后端用户主目录；取不到返回 {@code null}。 */
    Path home();
}
