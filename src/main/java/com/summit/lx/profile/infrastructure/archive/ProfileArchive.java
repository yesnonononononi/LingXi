package com.summit.lx.profile.infrastructure.archive;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.ddd.infrastructure.repository.file.AtomicFileWriter;
import com.summit.lx.shared.exception.ClientException;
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
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 配置包的归档层：读取本机受管配置、打包/解包、剥离与回填机器相关字段。
 *
 * <p><b>配置根目录</b>取 {@code lingxi.config.settings.path} 的父目录。各配置文件虽有独立的
 * {@code lingxi.config.*.path} 覆盖项，但只有测试会改写其中某一个；真实运行一律落在同一目录。
 * 若将来某个文件被单独指到别处，导出会漏掉它 —— 这是刻意选择的简单口径，改动覆盖项时需同步此处。</p>
 *
 * <p><b>受管配置文件与用户记忆</b>：受管 JSON 文件均为同构记录数组，覆盖偏好设置、模型、提供商、
 * 智能体、团队、MCP、个性化、外部 ACP 智能体与三类沙箱安全规则。另有用户级跨项目长期记忆
 * {@code user-memory.md}（对应 {@code lingxi.memory.user.location}），以 UTF-8 Markdown 原样纳入离线配置包
 * （不进入 SSH {@code RemoteConfigBundle} 的 {@code readManaged()} 口径，避免写进远端 {@code config/}）。
 * 以下记录或文件明确排除：</p>
 * <ul>
 *   <li>{@code mcp-auth.json} —— OAuth 运行期凭据，落盘形态是对象而非数组，且令牌会随刷新反复变化，
 *       它的持有方首次读盘后常驻内存、任何刷新都会把导入的内容回写覆盖，搬过去也只是个会被下一秒抹掉的假象；</li>
 *   <li>{@code workspaces.json} —— 记录的是本机目录映射，{@code hostDir} 换机器必然失效，而工作区
 *       既没有重绑路径的接口、缺目录又无法打开，导入只会得到一批不可用也改不了的僵尸记录；</li>
 *   <li>{@code mcp.json} 中 {@code source = "HOST"} 的记录 —— 内置浏览器与插件 MCP 网关登记的
 *       本机临时回环端点与随机令牌，只对当前宿主机当前进程有效；导出与 SSH 同步时剔除，
 *       导入时保留目标机原有的宿主记录（ID 冲突时重新分配），避免跨机出现死端口僵尸记录。</li>
 * </ul>
 *
 * <p><b>包内容只用 UTF-8 文本</b>：与 {@code JsonListCodec} 落盘格式一致，导入后可直接覆盖，
 * 不会出现「仓储读得懂、归档读不懂」的两份解析。</p>
 */
@Component
public class ProfileArchive {

    /** 受管配置文件：换机器要带走的全部配置（顺序即包内顺序，便于人工核对）。 */
    private static final List<String> MANAGED_FILES = List.of(
            "settings.json",
            "models.json",
            "providers.json",
            "agents.json",
            "teams.json",
            "mcp.json",
            "personalization.json",
            "acp-peers.json",
            "sandbox-security-rule-files.json",
            "sandbox-security-rule-terminal.json",
            "sandbox-security-rule-net.json");

    /** 包内用户级跨项目长期记忆条目名（对应 {@code lingxi.memory.user.location} 的 Markdown 文件）。 */
    public static final String USER_MEMORY_FILE = "user-memory.md";

    /** 包内清单文件名；它不是受管配置，导入时不落盘。 */
    public static final String MANIFEST_FILE = "manifest.json";

    private static final String MCP_FILE = "mcp.json";
    private static final String MCP_HOST_SOURCE = "HOST";

    /** 导入前的备份目录（相对配置根目录）。 */
    private static final String BACKUP_DIR = ".backup";

    /** 单个条目上限：正常配置是几百 KB 级，超过这个量级只可能是选错了文件。 */
    private static final int MAX_ENTRY_BYTES = 8 * 1024 * 1024;

    /** 解压后总上限：拦住高压缩比的恶意包把磁盘写满。 */
    private static final int MAX_TOTAL_BYTES = 64 * 1024 * 1024;

    private final Path configDir;
    private final Path userMemoryFile;
    private final ObjectMapper mapper;

    @Autowired
    public ProfileArchive(
            @Value("${lingxi.config.settings.path:${user.home}/.lingxi/config/settings.json}") String settingsPath,
            @Value("${lingxi.memory.user.location:${lingxi.home:${user.home}/.lingxi}/memory/user/memory.md}") String userMemoryPath) {
        this(Path.of(settingsPath).toAbsolutePath().normalize().getParent(),
                Path.of(userMemoryPath).toAbsolutePath().normalize());
    }

    public ProfileArchive(String settingsPath) {
        this(Path.of(settingsPath).toAbsolutePath().normalize().getParent(), null);
    }

    ProfileArchive(Path configDir, Path userMemoryFile) {
        this.configDir = configDir;
        this.userMemoryFile = userMemoryFile;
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

    /** 读取离线配置包全部内容：受管 JSON 配置与用户级长期记忆（若存在）。 */
    public Map<String, String> readProfileFiles() {
        Map<String, String> files = readManaged();
        if (userMemoryFile != null && Files.isRegularFile(userMemoryFile)) {
            try {
                files.put(USER_MEMORY_FILE, Files.readString(userMemoryFile, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ClientException("读取现有配置失败：" + USER_MEMORY_FILE, e);
            }
        }
        return files;
    }

    /** 只保留受管文件与用户级长期记忆：包内可能夹带其它条目，不该让它们进入报告或落盘。清单文件保留，它不落盘。 */
    public Map<String, String> restrictToManaged(Map<String, String> files) {
        Map<String, String> managed = new LinkedHashMap<>();
        String manifest = files.get(MANIFEST_FILE);
        if (manifest != null) {
            managed.put(MANIFEST_FILE, manifest);
        }
        for (String name : MANAGED_FILES) {
            String content = files.get(name);
            if (content != null) {
                managed.put(name, content);
            }
        }
        String memoryContent = files.get(USER_MEMORY_FILE);
        if (memoryContent != null) {
            managed.put(USER_MEMORY_FILE, memoryContent);
        }
        return managed;
    }

    /** 覆盖写入包里携带的受管配置与用户级长期记忆；包里没有的文件保持本机原样。 */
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
        String memoryContent = files.get(USER_MEMORY_FILE);
        if (userMemoryFile != null && memoryContent != null) {
            try {
                Path parent = userMemoryFile.getParent();
                if (parent != null) {
                    Files.createDirectories(parent);
                }
                AtomicFileWriter.write(userMemoryFile,
                        temporary -> Files.writeString(temporary, memoryContent, StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new ClientException("写入配置失败：" + USER_MEMORY_FILE, e);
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
     * 剥离机器相关字段与宿主瞬态记录：导出与导入共用同一份判据。
     *
     * @return 剥离后的内容，以及实际被清掉的字段标识（供导入报告展示）
     */
    public StrippedPayload strip(Map<String, String> files) {
        Map<String, String> stripped = new LinkedHashMap<>();
        Set<String> cleared = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            String name = entry.getKey();
            List<MachineLocalField> rules = MachineLocalField.ofFile(name);
            boolean isMcp = MCP_FILE.equals(name);
            if (rules.isEmpty() && !isMcp) {
                stripped.put(name, entry.getValue());
                continue;
            }
            List<Map<String, Object>> rows = readRows(name, entry.getValue());
            if (isMcp) {
                rows.removeIf(ProfileArchive::isHostMcp);
            }
            for (Map<String, Object> row : rows) {
                for (MachineLocalField rule : rules) {
                    if (removeField(row, rule.path())) {
                        cleared.add(rule.label());
                    }
                }
            }
            stripped.put(name, writeRows(rows));
        }
        return new StrippedPayload(stripped, List.copyOf(cleared));
    }

    /**
     * 回填本机原有的机器相关字段。
     *
     * <p><b>为什么必须回填</b>：剥离只是「不要把来源机器的路径带过来」，不等于「把目标机的路径抹掉」。
     * 目标机一旦自定义过数据目录，覆盖后该字段变空，下次启动就会回落默认目录 —— 用户原有会话库
     * 表现为凭空消失，而界面上什么提示都没有。保留原位才是这个字段的正确语义。</p>
     *
     * <p>工作区目录无法回填（来源记录与目标机没有对应关系），因此 {@code workspaces.json}
     * 不在配置包内，见类注释。</p>
     *
     * @param imported 包内内容（已剥离）
     * @param existing 本机现有内容
     */
    public Map<String, String> retainMachineLocalFields(Map<String, String> imported, Map<String, String> existing) {
        Map<String, String> merged = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : imported.entrySet()) {
            String name = entry.getKey();
            String previous = existing.get(name);
            merged.put(name, previous == null ? entry.getValue() : retainMachineLocalFields(name, entry.getValue(), previous));
        }
        return merged;
    }

    private String retainMachineLocalFields(String fileName, String imported, String existing) {
        if (MCP_FILE.equals(fileName)) {
            return retainHostMcpEntries(fileName, imported, existing);
        }
        List<MachineLocalField> rules = MachineLocalField.ofFile(fileName);
        if (rules.isEmpty()) {
            return imported;
        }
        List<Map<String, Object>> importedRows = readRows(fileName, imported);
        List<Map<String, Object>> existingRows = readRows(fileName, existing);
        for (Map<String, Object> row : importedRows) {
            Map<String, Object> source = existingRows.stream()
                    .filter(candidate -> Objects.equals(candidate.get("id"), row.get("id")))
                    .findFirst()
                    .orElse(null);
            if (source == null) {
                continue;
            }
            for (MachineLocalField rule : rules) {
                if (readField(row, rule.path()) == null) {
                    Object previous = readField(source, rule.path());
                    if (previous != null) {
                        writeField(row, rule.path(), previous);
                    }
                }
            }
        }
        return writeRows(importedRows);
    }

    /** 保留目标机原有的宿主自建 MCP 记录；若 ID 与包内记录冲突则重新分配。 */
    private String retainHostMcpEntries(String fileName, String imported, String existing) {
        List<Map<String, Object>> existingRows = readRows(fileName, existing);
        List<Map<String, Object>> hostRows = existingRows.stream()
                .filter(ProfileArchive::isHostMcp)
                .toList();
        if (hostRows.isEmpty()) {
            return imported;
        }
        List<Map<String, Object>> importedRows = readRows(fileName, imported);
        Set<Long> usedIds = new LinkedHashSet<>();
        long maxId = 0L;
        for (Map<String, Object> row : importedRows) {
            Long id = toLongId(row.get("id"));
            if (id != null) {
                usedIds.add(id);
                if (id > maxId) {
                    maxId = id;
                }
            }
        }
        for (Map<String, Object> hostRow : hostRows) {
            Map<String, Object> copy = new LinkedHashMap<>(hostRow);
            Long id = toLongId(copy.get("id"));
            if (id == null || !usedIds.add(id)) {
                long reassigned = ++maxId;
                copy.put("id", reassigned);
                usedIds.add(reassigned);
            }
            importedRows.add(copy);
        }
        return writeRows(importedRows);
    }

    private static boolean isHostMcp(Map<String, Object> row) {
        return row.get("source") instanceof String s && MCP_HOST_SOURCE.equalsIgnoreCase(s.trim());
    }

    private static Long toLongId(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    /** 配置是嵌套 JSON：机器相关字段按记录内的路径定位，中间缺层即视为没有该字段。 */
    private static Object readField(Map<String, Object> row, List<String> path) {
        Map<String, Object> parent = parentOf(row, path);
        return parent == null ? null : parent.get(last(path));
    }

    private static boolean removeField(Map<String, Object> row, List<String> path) {
        Map<String, Object> parent = parentOf(row, path);
        return parent != null && parent.remove(last(path)) != null;
    }

    /** 写入带回填的值：中间层级缺失时按需建出，否则值会凭空落到路径之外。 */
    private static void writeField(Map<String, Object> row, List<String> path, Object value) {
        Map<String, Object> parent = row;
        for (String key : path.subList(0, path.size() - 1)) {
            parent = childOrCreate(parent, key);
        }
        parent.put(last(path), value);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parentOf(Map<String, Object> row, List<String> path) {
        Map<String, Object> parent = row;
        for (String key : path.subList(0, path.size() - 1)) {
            Object child = parent.get(key);
            if (!(child instanceof Map<?, ?>)) {
                return null;
            }
            parent = (Map<String, Object>) child;
        }
        return parent;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> childOrCreate(Map<String, Object> parent, String key) {
        Object child = parent.get(key);
        if (child instanceof Map<?, ?>) {
            return (Map<String, Object>) child;
        }
        Map<String, Object> created = new LinkedHashMap<>();
        parent.put(key, created);
        return created;
    }

    private static String last(List<String> path) {
        return path.get(path.size() - 1);
    }

    /** 各受管文件的记录条数；同时完成 JSON 合法性校验，导入必须在写盘之前调用它。 */
    public Map<String, Integer> countsOf(Map<String, String> files) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : files.entrySet()) {
            if (USER_MEMORY_FILE.equals(entry.getKey())) {
                counts.put(entry.getKey(), 1);
                continue;
            }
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
