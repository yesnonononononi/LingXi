package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.workflow.infrastructure.memory.MemorySettings;
import com.summit.dp.workflow.infrastructure.tools.arguments.EditFileRequest;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditor;
import com.summit.dp.workflow.infrastructure.tools.file.edit.FileEditorResult;
import com.summit.dp.workflow.infrastructure.tools.file.write.FileWriter;
import com.summit.dp.workflow.infrastructure.tools.file.write.WriteType;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableBeanFactory;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 调用只绑定自己的工作空间与权限，目录索引由进程缓存按项目隔离。 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class MemoryWikiManager {
    private static final int MAX_SIMILAR_SUGGESTIONS = 3;
    /** 局部修改失败时回给模型的重叠命中上下文行数，与 edit_file 保持一致。 */
    private static final int LOCAL_EDIT_AROUND_LINES = 3;

    private final String relativeLocation;
    private final MemoryWikiIndexCache indexes;
    private final MemorySettings settings;
    private final int maxTokens;
    private Map<String, Path> wikis = Map.of();
    private Workspace workspace;
    private Path wikiRoot;

    /** 仅覆盖 wiki 根目录的局部装配入口，上限与低水位仍取默认记忆配置。 */
    public MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes) {
        this(relativeLocation, indexes, new MemorySettings());
    }

    @Autowired
    public MemoryWikiManager(MemoryWikiIndexCache indexes, MemorySettings settings) {
        this(settings.getWiki().getRelativeLocation(), indexes, settings);
    }

    MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes, MemorySettings settings) {
        this.relativeLocation = relativeLocation;
        this.indexes = indexes;
        this.settings = settings;
        this.maxTokens = settings.effectiveWikiMaxTokens();
    }

    public int getMaxTokens() {
        return maxTokens;
    }

    /** 单篇 wiki 超限后的低水位目标 token，与用户级记忆共用同一比例配置。 */
    public int getCompactTargetTokens() {
        return settings.compactTargetTokens(maxTokens);
    }

    public List<String> getWikis() {
        return wikis.keySet().stream().sorted().toList();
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
        List<String> all = getWikis();
        List<String> listed = MemoryWikiLimits.limitNames(all);
        return new Catalog(all.size(), listed.size(), listed, buildMergeReminder(all, listed.size()));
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
     * <p>正文计算复用文件工具的纯内核：整篇写入走 {@link FileWriter}，局部修改走 {@link FileEditor}——
     * 两者都不碰文件系统，于是定位失败、片段不合法这类校验全部发生在落盘之前，磁盘零副作用。
     * wiki 侧只保留路径归属、命名规范与存在性这类领域校验。</p>
     *
     * @param currentWorkspace 当前工作空间
     * @param command          写入意图（名称、模式、整篇内容或局部定位片段）
     * @return 落盘结果、更新后总数及疑似重名提示
     * @throws IOException 读写失败或沙箱拒绝时抛出
     */
    public WriteOutcome writeWiki(Workspace currentWorkspace, WriteCommand command) throws IOException {
        throwIf(command == null || command.mode() == null, "写入模式不能为空");
        WriteMode mode = command.mode();

        WikiLocation location = resolveWikiDirectory(currentWorkspace);
        String normalizedName = normalizeWikiName(command.wikiName(), location.relativeLocation());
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
                "记忆 wiki 已存在，全文更新请使用 OVERRIDE，末尾追加请使用 APPEND，局部修改请使用 EDIT");
        throwIf(mode != WriteMode.CREATE && !existed,
                mode.localEdit() ? "记忆 wiki 不存在，局部修改只能作用于已有篇目"
                        : "记忆 wiki 不存在，新建请使用 CREATE 或 OVERRIDE");

        String oldContent = existed ? files.readString(target, StandardCharsets.UTF_8) : "";
        FileEditorResult computed = mode.localEdit()
                ? FileEditor.edit(command.localEdit(), oldContent, StandardCharsets.UTF_8, LOCAL_EDIT_AROUND_LINES)
                : FileWriter.write(mode.wholeType(), command.content(), oldContent);
        throwIf(!computed.isSuccess(), computed.getErrMsg());

        // 行号区间由内核给出；旧侧正文统一校正为「落盘前全文」：整篇内核用空串表示插入语义，
        // 原样拿去登记会让差异基线少掉原文。
        FileEditorResult.ContentInfo raw = computed.getData();
        FileEditorResult.ContentInfo content = new FileEditorResult.ContentInfo(
                existed ? oldContent : null,
                raw.newContent(), raw.oldStartLine(), raw.oldEndLine(), raw.newStartLine(), raw.newEndLine());

        Path parent = target.getParent();
        if (parent != null && !files.exists(parent)) {
            files.createDirectories(parent);
        }
        files.writeString(target, content.newContent(), StandardCharsets.UTF_8);

        // 落盘成功后再失效缓存并重载索引，保证写入失败时不污染现有缓存状态。
        indexes.invalidate(wikiDirectory);
        loadWikis(currentWorkspace);

        boolean created = !existed;
        List<String> similarNames = created
                ? MemoryWikiNames.similarTo(normalizedName, existingNames, MAX_SIMILAR_SUGGESTIONS)
                : List.of();
        return new WriteOutcome(normalizedName, target.toAbsolutePath().normalize(), mode, created,
                content, wikis.size(), similarNames);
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

    /**
     * 目录回执的合并提醒：仅在目录被裁剪或存在疑似重复篇目时给出。
     *
     * <p>只进本次回执，不写进系统提示词索引 —— 改写历史消息会打穿前缀缓存。</p>
     *
     * @param allNames 全部篇目名称
     * @param listed   本次实际列出的条数
     * @return 提醒文案；目录完整且无重复时返回 {@code null}
     */
    private String buildMergeReminder(List<String> allNames, int listed) {
        List<List<String>> similarGroups = MemoryWikiNames.similarGroups(allNames, MAX_SIMILAR_SUGGESTIONS);
        if (listed >= allNames.size() && similarGroups.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        if (listed < allNames.size()) {
            sb.append("当前项目共有 ").append(allNames.size()).append(" 篇 wiki，本次仅列出 ").append(listed).append(" 篇");
        }
        if (!similarGroups.isEmpty()) {
            if (!sb.isEmpty()) sb.append("，且");
            sb.append("存在疑似重复/同主题篇目：");
            for (int i = 0; i < similarGroups.size(); i++) {
                if (i > 0) sb.append("；");
                sb.append("[").append(String.join("、", similarGroups.get(i))).append("]");
            }
        }
        sb.append("；建议顺手用 write_wiki 按域合并并精简冗余篇目。");
        String reminder = sb.toString();
        if (reminder.length() <= MemoryWikiLimits.MAX_MERGE_REMINDER_CHARS) {
            return reminder;
        }
        return reminder.substring(0, MemoryWikiLimits.MAX_MERGE_REMINDER_CHARS - 1) + "…";
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }

    private record WikiLocation(Path projectRoot, Path directory, String relativeLocation) {
    }

    public enum WriteMode {
        CREATE(WriteType.CREATE),
        OVERRIDE(WriteType.OVERRIDE),
        APPEND(WriteType.APPEND),
        /** 局部修改：正文在既有全文上计算，没有对应的整篇写入类型。 */
        EDIT(null);

        private final WriteType wholeType;

        WriteMode(WriteType wholeType) {
            this.wholeType = wholeType;
        }

        /** 整篇写入类型；仅 {@link #EDIT} 返回 {@code null}，调用前先按 {@link #localEdit()} 分支。 */
        public WriteType wholeType() {
            return wholeType;
        }

        public boolean localEdit() {
            return wholeType == null;
        }

        public static WriteMode parse(String raw) {
            if (raw == null || raw.isBlank()) return OVERRIDE;
            try {
                return WriteMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException error) {
                throw new ClientException("不支持的写入模式: " + raw + "，仅支持 CREATE / OVERRIDE / APPEND / EDIT");
            }
        }
    }

    /**
     * 一次 wiki 写入意图：整篇模式用 {@code content}，局部模式用 {@code localEdit}。
     *
     * <p>{@code localEdit} 承载的是文件工具的纯数据 DTO，不是执行器：wiki 侧只复用「编辑内核」，
     * 不继承 {@code edit_file} 的参数校验、回执格式与异常文案。</p>
     */
    public record WriteCommand(String wikiName, WriteMode mode, String content, EditFileRequest localEdit) {
    }

    /**
     * 落盘结果。
     *
     * @param path    目标文件绝对路径，供差异登记与前端定位复用
     * @param content 落盘前后的正文与行号区间；{@code oldContent} 为 {@code null} 表示本次新建
     */
    public record WriteOutcome(String wikiName, Path path, WriteMode mode, boolean created,
                               FileEditorResult.ContentInfo content, int totalWikis, List<String> similarNames) {
        public WriteOutcome {
            similarNames = similarNames == null ? List.of() : List.copyOf(similarNames);
        }
    }

    /**
     * 目录快照：{@code total} 为全部 wiki 数，{@code returned} 为本次返回条数，两者不同即表示被裁剪。
     *
     * @param total         全部 wiki 数
     * @param returned      本次返回条数
     * @param wikis         本次返回的 wiki 名称，按名称排序
     * @param mergeReminder 目录超限或存在疑似重复篇目时的轻量合并提醒；无异常时为 {@code null} 且不序列化输出
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Catalog(int total, int returned, List<String> wikis, String mergeReminder) {
        public Catalog {
            wikis = wikis == null ? List.of() : List.copyOf(wikis);
            mergeReminder = mergeReminder == null || mergeReminder.isBlank() ? null : mergeReminder;
        }
    }
}
