package com.summit.dp.workflow.infrastructure.tools.memory;

import com.summit.dp.shared.exception.ClientException;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Stream;

/** 目录在进程内按项目复用，每次读取对比目录指纹，文件增删改或重命名后无需重启即可可见。 */
@Component
public class MemoryWikiIndexCache {
    private final ConcurrentMap<Path, CachedIndex> indexes = new ConcurrentHashMap<>();

    public Index load(Path projectRoot, Path directory) throws IOException {
        ScanSnapshot snapshot = scan(projectRoot, directory);
        CachedIndex cached = indexes.compute(directory, (key, existing) -> {
            if (existing != null && existing.fingerprint().equals(snapshot.fingerprint())) {
                return existing;
            }
            return new CachedIndex(snapshot.fingerprint(), snapshot.index());
        });
        return cached.index();
    }

    /** 显式清除指定 wiki 目录缓存，供写工具落盘后立即触发重建。 */
    public void invalidate(Path directory) {
        if (directory != null) {
            indexes.remove(directory);
        }
    }

    private ScanSnapshot scan(Path projectRoot, Path directory) throws IOException {
        if (!Files.exists(directory)) {
            return new ScanSnapshot("", new Index(directory, Map.of()));
        }
        throwIf(!Files.isDirectory(directory), "记忆 wiki 目录配置指向了文件，请配置目录路径");
        Path realProjectRoot = projectRoot.toRealPath();
        Path realDirectory = directory.toRealPath();
        throwIf(!realDirectory.startsWith(realProjectRoot) || realDirectory.equals(realProjectRoot),
                "记忆 wiki 目录不能指向项目工作目录外部");

        List<Path> markdownFiles;
        try (Stream<Path> walk = Files.walk(realDirectory)) {
            // 不跟随符号链接，子目录相同文件名仍以相对路径区分。
            markdownFiles = walk.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> path.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(path -> realDirectory.relativize(path).toString().replace('\\', '/')))
                    .toList();
        }
        Map<String, Path> loaded = new LinkedHashMap<>();
        StringBuilder fingerprint = new StringBuilder();
        for (Path path : markdownFiles) {
            String relPath = realDirectory.relativize(path).toString().replace('\\', '/');
            BasicFileAttributes attrs = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            loaded.put(relPath, path);
            fingerprint.append(relPath)
                    .append('|')
                    .append(attrs.size())
                    .append('|')
                    .append(attrs.lastModifiedTime().toMillis())
                    .append('\n');
        }
        return new ScanSnapshot(fingerprint.toString(), new Index(realDirectory, loaded));
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    private record CachedIndex(String fingerprint, Index index) {
    }

    private record ScanSnapshot(String fingerprint, Index index) {
    }

    /** 只缓存索引，正文始终经本次工作空间桥接读取，不能共享权限。 */
    public record Index(Path root, Map<String, Path> wikis) {
        public Index {
            // 保留扫描时按相对路径排好的顺序：Map.copyOf 的迭代序带每次启动随机的盐，
            // 同一份目录在不同进程里会排出不同顺序，目录与检索结果跟着抖。
            wikis = Collections.unmodifiableMap(new LinkedHashMap<>(wikis));
        }
    }
}
