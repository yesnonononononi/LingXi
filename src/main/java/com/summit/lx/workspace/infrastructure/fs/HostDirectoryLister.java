package com.summit.lx.workspace.infrastructure.fs;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.workspace.application.port.HostDirectoryPort;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

/**
 * 后端机器的目录枚举：给「选工作区」用的目录框只看目录，不读文件内容。
 *
 * <p>符号链接一律跳过（{@code NOFOLLOW_LINKS}），否则一个目录联接就能把选择器带出用户以为的范围。</p>
 */
@Component
public class HostDirectoryLister implements HostDirectoryPort {

    /**
     * 与前端预览树的忽略名单一致：这些目录进去就是几万条，对「选项目根」没有帮助。
     * 需要指到它们时手输绝对路径即可 —— 校验口径不忽略。
     */
    private static final Set<String> IGNORED_NAMES = Set.of(
            "node_modules", ".git", ".svn", ".hg", "dist", "dist-check", "target", "build", "out", "coverage",
            ".idea", ".vscode", ".run", "logs", "__pycache__", ".gradle", ".cache", ".pytest_cache");

    /** 列出一个目录的直接子目录；读不了抛「无法读取目录」。 */
    @Override
    public List<Path> subdirectories(Path dir) {
        List<Path> result = new ArrayList<>();
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dir)) {
            for (Path child : stream) {
                if (IGNORED_NAMES.contains(child.getFileName().toString())) {
                    continue;
                }
                if (Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)) {
                    result.add(child);
                }
            }
        } catch (IOException | SecurityException error) {
            throw new ClientException("无法读取目录：" + dir);
        }
        return result;
    }

    /** 文件系统根（Windows 盘符 / POSIX 根）。 */
    @Override
    public List<Path> fileSystemRoots() {
        return Arrays.stream(File.listRoots()).map(File::toPath).toList();
    }

    /** 后端用户主目录；缺失或不可用时返回 {@code null}。 */
    @Override
    public Path home() {
        return resolveHome(System.getProperty("user.home", ""));
    }

    /**
     * 用户主目录的有效性判定：必须是绝对路径且真实存在。
     *
     * <p>部分容器镜像把 {@code user.home} 写成 {@code "?"} 这类不可用的值，
     * 直接当作没有主目录 —— 起点页只列文件系统根，别让一个坏起点把「后端主目录」整块按住。</p>
     *
     * @param userHome {@code user.home} 原文
     * @return 可用主目录；不可用时 {@code null}
     */
    static Path resolveHome(String userHome) {
        if (userHome == null || userHome.isBlank()) {
            return null;
        }
        Path path;
        try {
            path = Path.of(userHome);
        } catch (InvalidPathException error) {
            return null;
        }
        return path.isAbsolute() && Files.isDirectory(path) ? path : null;
    }
}
