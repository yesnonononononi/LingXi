package com.summit.lx.profile.application.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.profile.api.vo.ProfileImportReportVO;
import com.summit.lx.profile.infrastructure.archive.ProfileArchive;
import com.summit.lx.profile.infrastructure.crypto.ProfileCipher;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 配置包导出与导入的编排。
 *
 * <p><b>导入是整包覆盖</b>：包里带的受管配置直接替换本机同名文件，不做逐条合并。因此
 * 「覆盖前备份」不是可选装饰 —— 没有它，一次点错就无法回到导入前，属于不可恢复的失败。</p>
 *
 * <p><b>写完不等于生效</b>：覆盖写盘后，模型运行时连接、MCP 连接以及前端已加载的设置仍持有内存态，
 * 因此导入完成后需要提示用户重启应用以重新加载。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProfileArchiveService {

    /** 包格式版本：客户端只接受不高于此值的包，更高版本明确拒绝而不是尽力解析。 */
    private static final int FORMAT_VERSION = 1;

    private static final int MIN_PASSWORD_LENGTH = 12;

    /** 备份保留份数：够回退到最近几次，也不至于越积越多。 */
    private static final int KEEP_BACKUPS = 3;

    private static final String BACKUP_PREFIX = "import-";
    private static final String FILE_NAME_PREFIX = "lingxi-profile-";
    private static final String FILE_NAME_SUFFIX = ".lxprofile";
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");
    /** 备份目录名精度到毫秒：同一秒内重复导入也不会撞名。 */
    private static final DateTimeFormatter BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");

    private final ProfileArchive archive;
    private final ProfileCipher cipher;
    private final ObjectMapper objectMapper;

    /** 包文件名：带导出时间，便于用户区分多个历史包。 */
    public String fileName() {
        return FILE_NAME_PREFIX + LocalDateTime.now().format(FILE_STAMP) + FILE_NAME_SUFFIX;
    }

    /** 导出：读本机配置 → 剥离机器相关字段 → 打 zip → 口令加密。 */
    public byte[] export(String password) {
        requirePassword(password);
        Map<String, String> managed = archive.readProfileFiles();
        if (managed.isEmpty()) {
            throw new ClientException("当前没有可导出的配置");
        }
        ProfileArchive.StrippedPayload stripped = archive.strip(managed);
        Map<String, String> files = new LinkedHashMap<>(stripped.files());
        files.put(ProfileArchive.MANIFEST_FILE, manifest(stripped.files(), stripped.clearedFields()));
        return cipher.encrypt(archive.zip(files), password);
    }

    /** 导入：解密 → 解包 → 校验版本与内容 → 回填本机字段 → 备份 → 整包覆盖。 */
    public ProfileImportReportVO importArchive(MultipartFile file, String password) {
        requirePassword(password);
        Map<String, String> payload = archive.restrictToManaged(archive.unzip(cipher.decrypt(readBytes(file), password)));
        ManifestInfo manifest = readManifest(payload);
        Map<String, String> files = new LinkedHashMap<>(payload);
        files.remove(ProfileArchive.MANIFEST_FILE);
        // 导出端已剥离一次；这里再剥一次，挡住手工改包或旧版本包把老机路径写进新机。
        ProfileArchive.StrippedPayload stripped = archive.strip(files);
        // 写盘之前先校验并计数：任何一项内容是坏的，都不该让本机配置目录先被污染。
        Map<String, Integer> applied = archive.countsOf(stripped.files());
        // 剥离的是「来源机器的路径」，不是「目标机的路径」：目标机原有数据目录必须留住。
        Map<String, String> merged = archive.retainMachineLocalFields(stripped.files(), archive.readProfileFiles());
        Path backup = backupExisting();
        archive.writeManaged(merged);

        Set<String> cleared = new LinkedHashSet<>(manifest.clearedFields());
        cleared.addAll(stripped.clearedFields());
        return new ProfileImportReportVO(manifest.formatVersion(), applied, List.copyOf(cleared), backup.toString());
    }

    private String manifest(Map<String, String> files, List<String> clearedFields) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("formatVersion", FORMAT_VERSION);
        manifest.put("exportedAt", Instant.now().toString());
        manifest.put("clearedFields", clearedFields);
        manifest.put("counts", archive.countsOf(files));
        try {
            return objectMapper.writeValueAsString(manifest);
        } catch (JsonProcessingException e) {
            throw new ClientException("配置包清单生成失败", e);
        }
    }

    private ManifestInfo readManifest(Map<String, String> files) {
        String raw = files.get(ProfileArchive.MANIFEST_FILE);
        if (raw == null) {
            throw new ClientException("配置包缺少清单文件，无法确认格式版本");
        }
        JsonNode node;
        try {
            node = objectMapper.readTree(raw);
        } catch (IOException e) {
            throw new ClientException("配置包清单已损坏", e);
        }
        int version = node.path("formatVersion").asInt(0);
        if (version <= 0) {
            throw new ClientException("配置包清单缺少格式版本");
        }
        if (version > FORMAT_VERSION) {
            throw new ClientException("配置包格式版本 " + version + " 高于本客户端支持的 " + FORMAT_VERSION + "，请先升级客户端");
        }
        List<String> clearedFields = new ArrayList<>();
        node.path("clearedFields").forEach(item -> {
            if (item.isTextual()) {
                clearedFields.add(item.asText());
            }
        });
        return new ManifestInfo(version, List.copyOf(clearedFields));
    }

    private byte[] readBytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ClientException("请选择要导入的配置包");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw new ClientException("读取上传的配置包失败", e);
        }
    }

    /** 覆盖前把现有配置复制一份；备份失败即中止导入，不留「无法回退的覆盖」。 */
    private Path backupExisting() {
        Path target = archive.backupRoot().resolve(BACKUP_PREFIX + LocalDateTime.now().format(BACKUP_STAMP));
        try {
            Files.createDirectories(target);
            for (Map.Entry<String, String> entry : archive.readProfileFiles().entrySet()) {
                Files.writeString(target.resolve(entry.getKey()), entry.getValue(), StandardCharsets.UTF_8);
            }
        } catch (IOException e) {
            throw new ClientException("导入前备份现有配置失败，已中止导入", e);
        }
        pruneBackups();
        return target;
    }

    /** 只保留最近 {@link #KEEP_BACKUPS} 份；清理失败仅告警，不影响已经成功的导入。 */
    private void pruneBackups() {
        try (Stream<Path> children = Files.list(archive.backupRoot())) {
            List<Path> backups = children.filter(Files::isDirectory)
                    .filter(path -> path.getFileName().toString().startsWith(BACKUP_PREFIX))
                    .sorted(Comparator.comparing((Path path) -> path.getFileName().toString()).reversed())
                    .toList();
            int keep = Math.min(KEEP_BACKUPS, backups.size());
            for (Path stale : backups.subList(keep, backups.size())) {
                deleteRecursively(stale);
            }
        } catch (IOException e) {
            log.warn("清理旧备份失败，不影响本次导入", e);
        }
    }

    private void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    private void requirePassword(String password) {
        if (password == null || password.isBlank() || password.length() < MIN_PASSWORD_LENGTH) {
            throw new ClientException("口令至少 " + MIN_PASSWORD_LENGTH + " 位，且不能全为空白");
        }
    }

    /** 包清单里与导入决策相关的部分。 */
    private record ManifestInfo(int formatVersion, List<String> clearedFields) {
    }
}
