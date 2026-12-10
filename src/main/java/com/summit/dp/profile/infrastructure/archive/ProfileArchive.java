package com.summit.dp.profile.infrastructure.archive;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.file.AtomicFileWriter;
import com.summit.dp.shared.exception.ClientException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 配置包的归档层：读取本机受管配置、打包/解包、剥离机器相关字段。
 *
 * <p><b>配置根目录</b>取 {@code lingxi.config.settings.path} 的父目录。各配置文件虽有独立的
 * {@code lingxi.config.*.path} 覆盖项，但只有测试会改写其中某一个；真实运行一律落在同一目录。
 * 若将来某个文件被单独指到别处，导出会漏掉它 —— 这是刻意选择的简单口径，改动覆盖项时需同步此处。</p>
 *
 * <p><b>包内容只用 UTF-8 文本</b>：与 {@code JsonListCodec} 落盘格式一致，导入后可直接覆盖，
 * 不会出现「仓储读得懂、归档读不懂」的两份解析。</p>
 */
@Component
public class ProfileArchive {

    /** 受管配置文件：换机器要带走的全部内容（顺序即包内顺序，便于人工核对）。 */
    private static final List<String> MANAGED_FILES = List.of(
            "settings.json",
            "models.json",
            "providers.json",
            "agents.json",
            "teams.json",
            "mcp.json",
            "mcp-auth.json",
            "personalization.json",
            "workspaces.json");

    /** 包内清单文件名；它不是受管配置，导入时不落盘。 */
    public static final String MANIFEST_FILE = "manifest.json";

    /** 导入前的备份目录（相对配置根目录）。 */
    private static final String BACKUP_DIR = ".backup";

    /** 单个条目上限：正常配置是几百 KB 级，超过这个量级只可能是选错了文件。 */
    private static final int MAX_ENTRY_BYTES = 8 * 1024 * 1024;

    /** 解压后总上限：拦住高压缩比的恶意包把磁盘写满。 */
    private static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;

    private final Path configDir;
    private final ObjectMapper mapper;

    @Autowired
    public ProfileArchive(
            @Value("${lingxi.config.settings.path:${user.home}/.lingxi/config/settings.json}") String settingsPath) {
        this(Path.of(settingsPath).toAbsolutePath().normalize().getParent());
    }

    ProfileArchive(Path configDir) {
        this.configDir = configDir;
        this.mapper = new ObjectMapper();
    }

    public static List<String> managedFiles() {
        return MANAGED_FILES;
    }

    /** 备份目录：导入前的现有配置副本。 */
    public Path backupRoot() {
        return configDir.resolve(BACKUP_DIR);
    }

    /** 读取本机现有受管配置；文件不存在即视为「本机没有这一项」，不是错误。 */
    public Map<String, String> readManaged() {
        Map<String, String> files = new LinkedHashMap<>();
        for (String name : MANAGED_FILES) {
            Path file = configDir.resolve(name);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try {
                files.put(name, Files.readString(file, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ClientException("读取现有配置失败：" + name, e);
            }
        }
        return files;
    }

    /** 覆盖写入包里携带的受管配置；包里没有的文件保持本机原样。 */
    public void writeManaged(Map<String, String> files) {
        for (String name : MANAGED_FILES) {
            String content = files.get(name);
            if (content == null) {
                continue;
            }
            try {
                AtomicFileWriter.write(configDir.resolve(name),
                        temporary -> Files.writeString(temporary, content, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ClientException("写入配置失败：" + name, e);
            }
        }
    }

    /** 打包成 zip；条目名即文件名。 */
    public byte[] zip(Map<String, String> files) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
            for (Map.Entry<String, String> entry : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        } catch (IOException e) {
            throw new ClientException("配置包打包失败", e);
        }
        return out.toByteArray();
    }

    /** 解包成「文件名 → 内容」。 */
    public Map<String, String> unzip(byte[] archive) {
        Map<String, String> files = new LinkedHashMap<>();
        long total = 0;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] bytes = zip.readNBytes(MAX_ENTRY_BYTES + 1);
                if (bytes.length > MAX_ENTRY_BYTES) {
                    throw new ClientException("配置包内单个文件过大：" + entry.getName());
                }
                total += bytes.length;
                if (total > MAX_TOTAL_BYTES) {
                    throw new ClientException("配置包解压后体积超出上限");
                }
                files.put(entry.getName(), new String(bytes, StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new ClientException("配置包解压失败", e);
        }
        return files;
    }

    /**
     * 剥离机器相关字段：导出与导入共用同一份判据。
     *
     * @return 剥离后的内容，以及实际被清掉的字段标识（供导入报告展示）
     */
    public StrippedPayload strip(Map<String, String> files) {
        Map<String, String> stripped = new LinkedHashMap<>();
        Set<String> cleared = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            String name = entry.getKey();
            List<MachineLocalField> rules = MachineLocalField.ofFile(name);
            if (rules.isEmpty()) {
                stripped.put(name, entry.getValue());
                continue;
            }
            List<Map<String, Object>> rows = readRows(name, entry.getValue());
            for (Map<String, Object> row : rows) {
                for (MachineLocalField rule : rules) {
                    if (row.remove(rule.field()) != null) {
                        cleared.add(rule.label());
                    }
                }
            }
            stripped.put(name, writeRows(rows));
        }
        return new StrippedPayload(stripped, List.copyOf(cleared));
    }

    /** 各受管文件的记录条数：导入报告用它说明「带进来了多少」。 */
    public Map<String, Integer> countsOf(Map<String, String> files) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            counts.put(entry.getKey(), readRows(entry.getKey(), entry.getValue()).size());
        }
        return counts;
    }

    private List<Map<String, Object>> readRows(String name, String content) {
        try {
            List<Map<String, Object>> rows = mapper.readValue(content,
                    new TypeReference<List<Map<String, Object>>>() {
                    });
            return rows == null ? new ArrayList<>() : new ArrayList<>(rows);
        } catch (IOException e) {
            throw new ClientException("配置文件不是合法的记录数组：" + name, e);
        }
    }

    private String writeRows(List<Map<String, Object>> rows) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsString(rows);
        } catch (IOException e) {
            throw new ClientException("配置文件序列化失败", e);
        }
    }

    /** 剥离结果。 */
    public record StrippedPayload(Map<String, String> files, List<String> clearedFields) {
    }
}
