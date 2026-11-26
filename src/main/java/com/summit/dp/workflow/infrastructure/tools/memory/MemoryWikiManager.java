package com.summit.dp.workflow.infrastructure.tools.memory;

import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.dp.shared.exception.ClientException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 调用只绑定自己的工作空间与权限，目录索引由进程缓存按项目隔离。 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class MemoryWikiManager {
    private static final int DEFAULT_MAX_TOKENS = 3_000;
    private static final int MAX_SIMILAR_SUGGESTIONS = 3;

    private final String relativeLocation;
    private final MemoryWikiIndexCache indexes;
    private final int maxTokens;
    private Map<String, Path> wikis = Map.of();
    private Workspace workspace;
    private Path wikiRoot;

    public MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes) {
        this(relativeLocation, indexes, DEFAULT_MAX_TOKENS);
    }

    @Autowired
    public MemoryWikiManager(@Value("${lingxi.memory.wiki.relative-location:.lingxi/memory/wiki}") String relativeLocation,
                             MemoryWikiIndexCache indexes,
                             @Value("${lingxi.memory.wiki.max-tokens:${lingxi.memory.user.max-tokens:3000}}") int maxTokens) {
        this.relativeLocation = relativeLocation;
        this.indexes = indexes;
        this.maxTokens = maxTokens;
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    public List<String> getWikis() {
        return wikis.keySet().stream().sorted().toList();
    }

    public List<String> getLoadedWikis() {
        return MemoryWikiLimits.limitNames(getWikis());
    }

    /**
     * 目录快照，同时给出全部条数与本次返回条数。
     *
     * <p>只返回 {@code List} 会让裁剪变成静默截断：调用方看到的是 30 条，却无法判断库里是否还有更多。
     * {@code total} 与 {@code returned} 不同即说明被 {@link MemoryWikiLimits} 裁剪，调用方据此提示继续检索。</p>
     *
     * @return 目录快照，{@code wikis} 已按名称排序并受条数与字符预算约束；永不为 {@code null}
     */
    public Catalog catalog() {
        List<String> loaded = getLoadedWikis();
        return new Catalog(wikis.size(), loaded.size(), loaded);
    }

    public String findWikiDetail(String wiki) throws IOException {
        throwIf(wiki == null || wiki.isBlank(), "记忆 wiki 名称不能为空");
        Path path = wikis.get(wiki);
        if (path == null) return null;
        throwIf(!path.toRealPath().startsWith(wikiRoot), "记忆 wiki 文件不能指向目录外部");
        // 正文沿用文件工具的桥接入口，沙箱拒绝不能被宿主机直接读取绕过。
        return workspace.bridge().files().readString(path, StandardCharsets.UTF_8);
    }

    public void loadWikis(Workspace currentWorkspace) throws IOException {
        WikiLocation location = resolveWikiDirectory(currentWorkspace);
        // 绑定失败不能沿用上一次调用的项目索引。
        wikis = Map.of();
        workspace = currentWorkspace;
        wikiRoot = null;
        MemoryWikiIndexCache.Index index = indexes.load(location.projectRoot(), location.directory());
        wikiRoot = index.root();
        wikis = index.wikis();
    }

    /**
     * 写入或更新项目记忆 wiki，并在落盘后立即刷新目录缓存。
     *
     * @param currentWorkspace 当前工作空间
     * @param wikiName         相对 wiki 根目录的文件名（含 {@code .md}）
     * @param mode             写入模式（CREATE / OVERRIDE / APPEND）
     * @param content          写入内容
     * @return 落盘结果、更新后总数及疑似重名提示
     * @throws IOException 读写失败或沙箱拒绝时抛出
     */
    public WriteOutcome writeWiki(Workspace currentWorkspace, String wikiName, WriteMode mode, String content)
            throws IOException {
        throwIf(mode == null, "写入模式不能为空");
        throwIf(content == null, "写入记忆 wiki 时必须提供 content");

        WikiLocation location = resolveWikiDirectory(currentWorkspace);
        String normalizedName = normalizeWikiName(wikiName, location.relativeLocation());
        Path wikiDirectory = location.directory();
        Path target = wikiDirectory.resolve(normalizedName).normalize();
        throwIf(!target.startsWith(wikiDirectory) || target.equals(wikiDirectory),
                "记忆 wiki 文件不能指向目录外部");

        if (Files.exists(wikiDirectory)) {
            throwIf(!Files.isDirectory(wikiDirectory), "记忆 wiki 目录配置指向了文件，请配置目录路径");
            Path realRoot = wikiDirectory.toRealPath();
            throwIf(!realRoot.startsWith(location.projectRoot().toRealPath()), "记忆 wiki 目录不能指向项目工作目录外部");
            verifyExistingAncestorsInside(target, realRoot);
        }

        // 先读取既有目录用于新建重名检测（失败不应掩盖写入本身的校验）。
        List<String> existingNames = indexes.load(location.projectRoot(), wikiDirectory).wikis().keySet().stream()
                .sorted().toList();

        WorkspaceFiles files = currentWorkspace.bridge().files();
        boolean existed = files.exists(target);
        throwIf(mode == WriteMode.CREATE && existed,
                "记忆 wiki 已存在，全文更新请使用 OVERRIDE，末尾追加请使用 APPEND");
        throwIf(mode == WriteMode.APPEND && !existed,
                "记忆 wiki 不存在，新建请使用 CREATE 或 OVERRIDE");
        throwIf(mode == WriteMode.APPEND && content.isEmpty(),
                "追加记忆 wiki 时 content 不能为空");

        String finalContent = content;
        if (mode == WriteMode.APPEND) {
            String oldContent = files.readString(target, StandardCharsets.UTF_8);
            finalContent = oldContent + content;
        }

        Path parent = target.getParent();
        if (parent != null && !files.exists(parent)) {
            files.createDirectories(parent);
        }
        files.writeString(target, finalContent, StandardCharsets.UTF_8);

        // 落盘成功后再失效缓存并重载索引，保证写入失败时不污染现有缓存状态。
        indexes.invalidate(wikiDirectory);
        loadWikis(currentWorkspace);

        boolean created = !existed;
        List<String> similarNames = created ? findSimilarNames(normalizedName, existingNames) : List.of();
        return new WriteOutcome(normalizedName, created, finalContent, wikis.size(), similarNames);
    }

    private WikiLocation resolveWikiDirectory(Workspace currentWorkspace) {
        throwIf(currentWorkspace == null || currentWorkspace.workDir() == null
                || currentWorkspace.workDir().isBlank(), "读取记忆 wiki 需要绑定项目工作目录");
        Path projectRoot = Path.of(currentWorkspace.workDir()).normalize();

        throwIf(!projectRoot.isAbsolute(), "记忆 wiki 的项目工作目录必须是绝对路径");
        throwIf(relativeLocation == null || relativeLocation.isBlank(), "记忆 wiki 目录配置不能为空");

        String normalizedRelative = relativeLocation.replace('\\', '/').strip();
        Path relative = Path.of(normalizedRelative);
        Path directory = currentWorkspace.resolve(relativeLocation).normalize();
        throwIf(relative.isAbsolute() || !directory.startsWith(projectRoot) || directory.equals(projectRoot),
                "记忆 wiki 目录必须位于项目工作目录内");
        return new WikiLocation(projectRoot, directory, normalizedRelative);
    }

    private String normalizeWikiName(String rawName, String normalizedRelativeLocation) {
        throwIf(rawName == null || rawName.isBlank(), "记忆 wiki 名称不能为空");
        String normalized = rawName.strip().replace('\\', '/');
        throwIf(normalized.startsWith("/"), "记忆 wiki 名称必须是相对路径，不能以 / 开头");
        String prefix = normalizedRelativeLocation.endsWith("/")
                ? normalizedRelativeLocation : normalizedRelativeLocation + "/";
        throwIf(normalized.equals(normalizedRelativeLocation) || normalized.startsWith(prefix),
                "记忆 wiki 名称不要带 " + normalizedRelativeLocation + " 前缀");
        throwIf(!normalized.endsWith(".md") || normalized.equals(".md") || normalized.endsWith("/.md"),
                "记忆 wiki 名称必须以 .md 结尾");
        for (String segment : normalized.split("/")) {
            throwIf(segment.isEmpty() || ".".equals(segment) || "..".equals(segment),
                    "记忆 wiki 名称包含非法路径片段: " + rawName);
        }
        return normalized;
    }

    /** 若目标或其已存在的父目录在磁盘上已是符号链接指向外部，必须在写入前拒绝。 */
    private void verifyExistingAncestorsInside(Path target, Path realWikiRoot) throws IOException {
        Path cursor = target;
        while (cursor != null && !cursor.equals(realWikiRoot)) {
            if (Files.exists(cursor)) {
                throwIf(!cursor.toRealPath().startsWith(realWikiRoot), "记忆 wiki 文件不能指向目录外部");
                return;
            }
            cursor = cursor.getParent();
        }
    }

    private List<String> findSimilarNames(String createdName, List<String> existingNames) {
        String candidate = normalizeComparableKey(createdName);
        if (candidate.isEmpty()) return List.of();
        List<String> matches = new ArrayList<>();
        for (String existing : existingNames) {
            if (existing.equals(createdName)) continue;
            String existingKey = normalizeComparableKey(existing);
            if (existingKey.isEmpty()) continue;
            if (existingKey.equals(candidate) || existingKey.contains(candidate) || candidate.contains(existingKey)) {
                matches.add(existing);
                if (matches.size() >= MAX_SIMILAR_SUGGESTIONS) break;
            }
        }
        return List.copyOf(matches);
    }

    private String normalizeComparableKey(String wikiName) {
        String base = wikiName;
        int slash = base.lastIndexOf('/');
        if (slash >= 0) {
            base = base.substring(slash + 1);
        }
        if (base.endsWith(".md")) {
            base = base.substring(0, base.length() - 3);
        }
        return base.replaceAll("[\\s_\\-]+", "").toLowerCase(Locale.ROOT);
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    private record WikiLocation(Path projectRoot, Path directory, String relativeLocation) {
    }

    public enum WriteMode {
        CREATE,
        OVERRIDE,
        APPEND;

        public static WriteMode parse(String raw) {
            if (raw == null || raw.isBlank()) return OVERRIDE;
            try {
                return WriteMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException error) {
                throw new ClientException("不支持的写入模式: " + raw + "，仅支持 CREATE / OVERRIDE / APPEND");
            }
        }
    }

    public record WriteOutcome(String wikiName, boolean created, String finalContent,
                               int totalWikis, List<String> similarNames) {
        public WriteOutcome {
            similarNames = similarNames == null ? List.of() : List.copyOf(similarNames);
        }
    }

    /**
     * 目录快照：{@code total} 为全部 wiki 数，{@code returned} 为本次返回条数，两者不同即表示被裁剪。
     *
     * @param total    全部 wiki 数
     * @param returned 本次返回条数
     * @param wikis    本次返回的 wiki 名称，按名称排序
     */
    public record Catalog(int total, int returned, List<String> wikis) {
        public Catalog {
            wikis = wikis == null ? List.of() : List.copyOf(wikis);
        }
    }
}
