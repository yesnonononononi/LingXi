package com.summit.dp.workflow.infrastructure.memory;

import com.summit.dp.instruction.application.port.UserMemoryProbe;
import com.summit.dp.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

/**
 * 用户级长期记忆文件的读写与备份存储：收口本地落盘、追加与覆写前备份。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserMemoryStore implements UserMemoryProbe {

    private final MemorySettings settings;

    /** 解析规范化后的用户级记忆文件路径；配置为空或非法时返回 {@code null}。 */
    public Path resolvePath() {
        String location = settings.getUser().getLocation();
        if (location == null || location.isBlank()) {
            return null;
        }
        try {
            return Path.of(location.strip()).toAbsolutePath().normalize();
        } catch (InvalidPathException error) {
            log.warn("用户记忆路径无效: location={}", location, error);
            return null;
        }
    }

    public int maxTokens() {
        return settings.getUser().getMaxTokens();
    }

    /** 单次精简的目标 token：用户级记忆上限的低水位。 */
    int compactTargetTokens() {
        return settings.compactTargetTokens(maxTokens());
    }

    /** 读取用户记忆全文；文件不存在或不可读时返回空串，避免阻断对话与旁路沉淀。 */
    @Override
    public String read() {
        Path path = resolvePath();
        if (path == null || !Files.isRegularFile(path)) {
            return "";
        }
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException error) {
            log.warn("读取用户级记忆失败: path={}, reason={}", path, error.getMessage());
            return "";
        }
    }

    /**
     * 按模式写入用户记忆并返回写入后的全文内容。
     *
     * @param content 写入正文或追加片段
     * @param append  {@code true} 为末尾追加（自动保证与旧内容间换行分隔），{@code false} 为全文覆写
     * @return 落盘后的全文
     * @throws IOException 写入失败时抛出
     */
    public String write(String content, boolean append) throws IOException {
        if (content == null) {
            throw new ClientException("写入用户记忆时 content 不能为空");
        }
        if (append && content.isBlank()) {
            throw new ClientException("追加用户记忆时 content 不能为空");
        }
        Path path = resolvePath();
        if (path == null) {
            throw new ClientException("用户级记忆路径未配置或无效");
        }
        Path parent = path.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }

        String current = read();
        String finalContent;
        if (!append) {
            backupIfExists(path, current);
            finalContent = content;
        } else if (current.isBlank()) {
            finalContent = content.stripLeading();
        } else {
            String separator = current.endsWith("\n") ? "" : "\n";
            finalContent = current + separator + content.stripLeading();
        }
        Files.writeString(path, finalContent, StandardCharsets.UTF_8);
        return finalContent;
    }

    /** 覆写前保留最近一份备份到同级 {@code .backup/} 目录，防止精简异常时丢失旧记忆。 */
    void backupIfExists(Path target, String existingContent) {
        if (existingContent == null || existingContent.isEmpty() || target.getParent() == null) {
            return;
        }
        try {
            Path backupDir = target.getParent().resolve(".backup");
            Files.createDirectories(backupDir);
            Files.writeString(backupDir.resolve(target.getFileName().toString() + ".bak"),
                    existingContent, StandardCharsets.UTF_8);
        } catch (IOException error) {
            log.warn("备份用户级记忆失败（继续写入新内容）: path={}, reason={}", target, error.getMessage());
        }
    }
}
