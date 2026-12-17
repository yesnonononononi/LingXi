package com.summit.dp.workflow.infrastructure.tools.file.record;

import com.summit.dp.workflow.application.filerecord.FilePresenceProbe;
import com.summit.dp.workflow.application.filerecord.RollbackFileAccess;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 回滚的磁盘动作（UTF-8 整文件读写），同时充当改动清单的存在性探测。
 *
 * <p>基线与原文件都是工具以 UTF-8 写下的，这里不做编码探测也不做换行归一 —— 回填要的是字节级还原。
 * 但读的是字节：生图产物那类二进制文件也要能校验与备份，文本由调用方自己解码。
 * 只认常规文件：目录、符号链接都当作「不存在」，避免顺着链接写到盘上别处；清单侧的
 * {@link FilePresenceProbe} 用同一份判据，两个调用点不会在「什么算存在」上分叉。</p>
 */
@Component
public class LocalRollbackFileAccess implements RollbackFileAccess, FilePresenceProbe {

    @Override
    public boolean exists(String absolutePath) {
        return absolutePath != null && Files.isRegularFile(Path.of(absolutePath));
    }

    @Override
    public Optional<byte[]> read(String absolutePath) {
        if (!this.exists(absolutePath)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Files.readAllBytes(Path.of(absolutePath)));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    @Override
    public void write(String absolutePath, String content) {
        try {
            Files.writeString(Path.of(absolutePath), content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("写入回滚内容失败: " + absolutePath, e);
        }
    }

    @Override
    public void delete(String absolutePath) {
        try {
            Files.deleteIfExists(Path.of(absolutePath));
        } catch (IOException e) {
            throw new UncheckedIOException("删除回滚目标失败: " + absolutePath, e);
        }
    }
}
