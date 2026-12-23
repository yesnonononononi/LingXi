package com.summit.lx.workspace.infrastructure.fs;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * 后端机器上的目录枚举：只列目录、跳过忽略名单，主目录不可用时明确回 null。
 *
 * <p>主目录这一条是踩过的坑：容器镜像里的 {@code user.home} 可能是 {@code "?"} 这类
 * 不可用值，一路透传到起点页会让「后端主目录」点了就报错。</p>
 */
class HostDirectoryListerTest {

    @TempDir
    Path temporary;

    private final HostDirectoryLister lister = new HostDirectoryLister();

    @Test
    void listsOnlyRealSubdirectories() throws IOException {
        Path project = Files.createDirectory(temporary.resolve("project"));
        Files.createDirectory(project.resolve("Alpha"));
        Files.createDirectory(project.resolve("beta"));
        Files.createDirectory(project.resolve("node_modules"));
        Files.writeString(project.resolve("README.md"), "readme");

        List<Path> children = lister.subdirectories(project);

        assertEquals(List.of("Alpha", "beta"), children.stream().map(path -> path.getFileName().toString()).toList(),
                "忽略名单与预览树一致，文件不进候选");
    }

    @Test
    void keepsFileSystemRoots() {
        assertFalse(lister.fileSystemRoots().isEmpty(), "没有根就无处起步：起点页不能是空的");
    }

    @Test
    void acceptsExistingAbsoluteDirectoryAsHome() throws IOException {
        Path home = Files.createDirectory(temporary.resolve("home"));

        assertEquals(home, HostDirectoryLister.resolveHome(home.toString()));
    }

    @Test
    void rejectsUnusableHomeInsteadOfPassingItOn() throws IOException {
        Path file = Files.writeString(temporary.resolve("not-a-dir"), "");
        Path missing = temporary.resolve("missing");

        assertNull(HostDirectoryLister.resolveHome("?"));
        assertNull(HostDirectoryLister.resolveHome(""));
        assertNull(HostDirectoryLister.resolveHome(null));
        assertNull(HostDirectoryLister.resolveHome(file.toString()));
        assertNull(HostDirectoryLister.resolveHome(missing.toString()));
    }
}
