package com.summit.dp.workflow.infrastructure.tools.memory;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.user_configs.application.service.SettingsProvider;
import com.summit.dp.user_configs.application.vo.SettingsView;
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
import java.util.Optional;

/** 调用只绑定自己的工作空间与权限，目录索引由进程缓存按项目隔离。 */
@Component
@Scope(ConfigurableBeanFactory.SCOPE_PROTOTYPE)
public class MemoryWikiManager {
    private static final int MAX_SIMILAR_SUGGESTIONS = 3;
    /** 局部修改回执里的模式标识：它不属于整篇写入模式，只用于让模型分清是哪种写入。 */
    private static final String EDIT_RECEIPT_MODE = "EDIT";
    /** 局部修改失败时回给模型的重叠命中上下文行数，与 edit_file 保持一致。 */
    private static final int LOCAL_EDIT_AROUND_LINES = 3;


    private final String relativeLocation;
    private final MemoryWikiIndexCache indexes;
    private final MemorySettings settings;
    /** 用户在设置里配的容量（篇数上限 / 单篇上限）；读不到设置行时回落 yaml 缺省。 */
    private final SettingsProvider settingsProvider;
    private Map<String, Path> wikis = Map.of();
    private Workspace workspace;
    private Path wikiRoot;

    /** 直接构造的调用方（测试、仅覆盖根目录的装配）不接设置行：容量一律取 yaml 缺省。 */
    private static final SettingsProvider NO_SETTINGS = Optional::empty;

    /** 仅覆盖 wiki 根目录的局部装配入口，上限与低水位仍取默认记忆配置。 */
    public MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes) {
        this(relativeLocation, indexes, new MemorySettings(), NO_SETTINGS);
    }

    @Autowired
    public MemoryWikiManager(MemoryWikiIndexCache indexes, MemorySettings settings, SettingsProvider settingsProvider) {
        this(settings.getWiki().getRelativeLocation(), indexes, settings, settingsProvider);
    }

    MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes, MemorySettings settings) {
        this(relativeLocation, indexes, settings, NO_SETTINGS);
    }

    MemoryWikiManager(String relativeLocation, MemoryWikiIndexCache indexes, MemorySettings settings,
                      SettingsProvider settingsProvider) {
        this.relativeLocation = relativeLocation;
        this.indexes = indexes;
        this.settings = settings;
        this.settingsProvider = settingsProvider;
    }

    /** 单篇 wiki 高水位：设置行优先，未配则用 yaml 缺省。 */
    public int getMaxTokens() {
        return settingsProvider.current().map(SettingsView::wikiMaxTokens)
                .orElseGet(settings::effectiveWikiMaxTokens);
    }

    /** 目录篇数上限：设置行优先，未配则用 yaml 缺省。 */
    public int getMaxEntries() {
        return settingsProvider.current().map(SettingsView::wikiMaxEntries)
                .orElseGet(settings::effectiveWikiMaxEntries);
    }

    /** 单篇 wiki 超限后的低水位目标 token，与用户级记忆共用同一比例配置。 */
    public int getCompactTargetTokens() {
        return settings.compactTargetTokens(getMaxTokens());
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
        List<String> listed = MemoryWikiLimits.limitNames(all, getMaxEntries());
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
     * 整篇写入项目记忆 wiki（新建 / 全文覆盖 / 末尾追加），落盘后立即刷新目录缓存。
     *
     * <p>正文计算复用文件工具的纯内核 {@link FileWriter}：它不碰文件系统，于是参数不合法
     * 这类判断全部发生在落盘之前。局部修改走 {@link #editWiki}，两者共享同一条落盘链路。</p>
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

        Prepared prepared = prepare(currentWorkspace, wikiName);
        throwIf(mode == WriteMode.CREATE && prepared.existed(),
                "记忆 wiki 已存在，全文更新请使用 OVERRIDE，末尾追加请使用 APPEND，局部修改请使用 edit_wiki");
        throwIf(mode != WriteMode.CREATE && !prepared.existed(),
                "记忆 wiki 不存在，新建请使用 CREATE 或 OVERRIDE");

        FileEditorResult computed = FileWriter.write(mode.writeType(), content, prepared.oldContent());
        throwIf(!computed.isSuccess(), computed.getErrMsg());
        return complete(currentWorkspace, prepared, computed.getData(), mode.name());
    }

    /**
     * 局部修改已有 wiki 的一小段。
     *
     * <p>定位与替换复用 {@link FileEditor}：替换、前后插入、删除与 {@code edit_file} 完全同构。
     * 匹配失败只报错、不落盘 —— 内容计算是纯函数，校验天然发生在写入之前。</p>
     *
     * @param currentWorkspace 当前工作空间
     * @param wikiName         相对 wiki 根目录的文件名（含 {@code .md}）
     * @param localEdit        局部改动意图（type / anchor / oldText / newText）
     * @return 落盘结果，回执里的 {@code mode} 为 {@code EDIT}
     * @throws IOException 读写失败或沙箱拒绝时抛出
     */
    public WriteOutcome editWiki(Workspace currentWorkspace, String wikiName, EditFileRequest localEdit)
            throws IOException {
        throwIf(localEdit == null, "局部修改参数不能为空");

        Prepared prepared = prepare(currentWorkspace, wikiName);
        throwIf(!prepared.existed(), "记忆 wiki 不存在，局部修改只能作用于已有篇目；新建请使用 write_wiki");

        FileEditorResult computed = FileEditor.edit(localEdit, prepared.oldContent(),
                StandardCharsets.UTF_8, LOCAL_EDIT_AROUND_LINES);
        throwIf(!computed.isSuccess(), computed.getErrMsg());
        return complete(currentWorkspace, prepared, computed.getData(), EDIT_RECEIPT_MODE);
    }

    /**
     * 写入前置校验与既有内容读取：路径归属、命名规范、目录边界、符号链接、存在性与目录快照。
     *
     * <p>目录快照必须在落盘前取，否则新建篇目的重名检测会把自己算进去。</p>
     */
    private Prepared prepare(Workspace currentWorkspace, String wikiName) throws IOException {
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

        List<String> existingNames = indexes.load(location.projectRoot(), wikiDirectory).wikis().keySet().stream()
                .sorted().toList();

        WorkspaceFiles files = currentWorkspace.bridge().files();
        boolean existed = files.exists(target);
        return new Prepared(normalizedName, wikiDirectory, target, files, existed,
                existed ? files.readString(target, StandardCharsets.UTF_8) : "", existingNames);
    }

    /** 落盘与索引刷新：先写文件再失效缓存，写入失败时不污染现有索引。 */
    private void persist(Workspace currentWorkspace, Prepared prepared, String newContent) throws IOException {
        Path parent = prepared.target().getParent();
        if (parent != null && !prepared.files().exists(parent)) {
            prepared.files().createDirectories(parent);
        }
        prepared.files().writeString(prepared.target(), newContent, StandardCharsets.UTF_8);
        indexes.invalidate(prepared.directory());
        loadWikis(currentWorkspace);
    }

    /**
     * 落盘并组装结果。
     *
     * <p>行号区间由内核给出；旧侧正文统一校正为「写入前全文」，{@code null} 表示本次新建 ——
     * 整篇内核用空串表示插入语义，原样拿去登记会让差异基线少掉原文。</p>
     */
    private WriteOutcome complete(Workspace currentWorkspace, Prepared prepared,
                                  FileEditorResult.ContentInfo raw, String receiptMode) throws IOException {
        FileEditorResult.ContentInfo content = new FileEditorResult.ContentInfo(
                prepared.existed() ? prepared.oldContent() : null,
                raw.newContent(), raw.oldStartLine(), raw.oldEndLine(), raw.newStartLine(), raw.newEndLine());
        persist(currentWorkspace, prepared, content.newContent());

        boolean created = !prepared.existed();
        List<String> similarNames = created
                ? MemoryWikiNames.similarTo(prepared.normalizedName(), prepared.existingNames(), MAX_SIMILAR_SUGGESTIONS)
                : List.of();
        return new WriteOutcome(prepared.normalizedName(), prepared.target().toAbsolutePath().normalize(),
                receiptMode, created, content, wikis.size(), similarNames);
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
        CREATE,
        OVERRIDE,
        APPEND;

        /** 与 {@link WriteType} 同名一一对应：wiki 不做头插，因此不直接暴露文件工具的枚举。 */
        public WriteType writeType() {
            return WriteType.valueOf(name());
        }

        public static WriteMode parse(String raw) {
            if (raw == null || raw.isBlank()) return OVERRIDE;
            try {
                return WriteMode.valueOf(raw.strip().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException error) {
                throw new ClientException("不支持的写入模式: " + raw + "，仅支持 CREATE / OVERRIDE / APPEND");
            }
        }
    }

    /** 写入前置结果：目标、既有正文与写入前的目录快照。 */
    private record Prepared(String normalizedName, Path directory, Path target, WorkspaceFiles files,
                            boolean existed, String oldContent, List<String> existingNames) {
    }

    /**
     * 落盘结果。
     *
     * @param path    目标文件绝对路径，供差异登记与前端定位复用
     * @param mode    回执用的模式标识：整篇写入取 {@link WriteMode} 名，局部修改为 {@code EDIT}
     * @param content 落盘前后的正文与行号区间；{@code oldContent} 为 {@code null} 表示本次新建
     */
    public record WriteOutcome(String wikiName, Path path, String mode, boolean created,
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
