package com.summit.dp.workflow.infrastructure.memory;

import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditorResult;
import com.summit.dp.workflow.infrastructure.tools.file.write.FileWriter;
import com.summit.dp.workflow.infrastructure.tools.file.write.WriteType;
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
 *
 * <p>正文与行号的计算复用文件工具的纯内核 {@code FileWriter}：整文件写入只有一份口径，
 * 写入结果里的行号区间因此与 {@code write_file} 同形。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserMemoryStore {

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
    public String read() {
        try {
            String existing = readExisting();
            return existing == null ? "" : existing;
        } catch (IOException error) {
            log.warn("读取用户级记忆失败: path={}, reason={}", resolvePath(), error.getMessage());
            return "";
        }
    }

    /**
     * 写入前的旧全文。
     *
     * <p>「文件不存在」与「文件存在但内容为空」在登记基线上是两回事：前者是新建，后者只是把空文件
     * 写了点东西，所以这里用 {@code null} 区分，而不是像 {@link #read()} 那样两者都给空串。</p>
     *
     * @return 旧全文；文件不存在时为 {@code null}
     * @throws IOException 读取失败时抛出，由写入方决定如何对外报错
     */
    public String readExisting() throws IOException {
        Path path = resolvePath();
        if (path == null || !Files.isRegularFile(path)) {
            return null;
        }
        return Files.readString(path, StandardCharsets.UTF_8);
    }

    /**
     * 按模式写入用户记忆。
     *
     * @param content 写入正文或追加片段
     * @param append  {@code true} 为末尾追加（自动保证与旧内容间换行分隔），{@code false} 为全文覆写
     * @return 落盘结果：写入前全文（原本不存在时为 {@code null}）、落盘后全文与行号区间
     * @throws IOException 写入失败时抛出
     */
    public FileEditorResult.ContentInfo write(String content, boolean append) throws IOException {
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

        String existing = readExisting();
        String current = existing == null ? "" : existing;
        // 空内容上的追加与新建同形：没有旧行可保留，新内容直接成为正文。
        WriteType type = !append ? WriteType.OVERRIDE
                : current.isBlank() ? WriteType.CREATE : WriteType.APPEND;
        FileEditorResult computed = FileWriter.write(type, append ? appended(content, current) : content, current);
        if (!computed.isSuccess()) {
            throw new ClientException(computed.getErrMsg());
        }
        if (!append) {
            backupIfExists(path, current);
        }
        FileEditorResult.ContentInfo written = computed.getData();
        Files.writeString(path, written.newContent(), StandardCharsets.UTF_8);
        return new FileEditorResult.ContentInfo(existing, written.newContent(), written.ranges());
    }

    /** 追加片段：旧内容不以换行结尾时先补一个分隔换行，否则新条目会接在上一行尾巴上。覆写不经过这里。 */
    private String appended(String content, String current) {
        if (current.isBlank()) {
            return content.stripLeading();
        }
        String separator = current.endsWith("\n") ? "" : "\n";
        return separator + content.stripLeading();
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
