package com.summit.lx.workflow.infrastructure.tools.file.search;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
import com.summit.core.exception.OutWorkSpaceException;
import com.summit.core.runtime.workspace.Workspace;
import com.summit.core.runtime.workspace.WorkspaceFiles;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.sandbox_security.application.FileRuleMatcher;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.shared.model.AgentPermissionMode;
import com.summit.lx.workflow.infrastructure.tools.arguments.SearchFilesRequest;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import com.summit.lx.workflow.infrastructure.tools.file.PathFileToolExecutor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

@Slf4j
@Component
@Tool(
    id = ToolCatalog.SEARCH_FILES,
    name = ToolCatalog.SEARCH_FILES,
    executor = SearchFilesToolExecutor.class,
    description = """
            Search file contents inside the workspace by regular expression and return `path:line: content` hits.
            Always pass the narrowest `path` that holds the target (a module, package or source directory, not the workspace root):
            an unscoped search walks every file in the workspace, and the noise it collects fills the result budget before it
            reaches the lines you actually wanted.
            Add `glob` when you know the file type. VCS, dependency and build directories are skipped; `glob` matches the file
            name only (e.g. `*.java`).
            When the result reports that the limit was reached, narrow `path` or `glob` instead of raising maxResults.
            """,
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "pattern", value = @Value(
                type = ValueType.STRING,
                description = "Java regular expression matched against each line")),
            @ToolProperty(key = "path", value = @Value(
                type = ValueType.STRING,
                description = "Directory to search, relative to the workspace root. Name the directory that contains the target instead of relying on the default: omitting `path` searches the whole workspace, where most files are unrelated to the task. A path outside the workspace is rejected unless the session runs with full access")),
            @ToolProperty(key = "glob", value = @Value(
                type = ValueType.STRING,
                description = "Optional file name glob such as `*.java`; matched against the name, not the path")),
            @ToolProperty(key = "ignoreCase", value = @Value(
                type = ValueType.BOOLEAN,
                description = "Match case-insensitively; defaults to false")),
            @ToolProperty(key = "maxResults", value = @Value(
                type = ValueType.INTEGER,
                description = "Maximum hits to return, 1-500; defaults to 100",
                integerValue = @IntegerValue(minimum = 1)))
        },
        required = {"pattern"}),
    concurrentPolicy = ConcurrentPolicy.CONCURRENT,
    hasSideEffects = false,
    maxOutput = 6_000,
    timeout = 60_000L)
public class SearchFilesToolExecutor implements PathFileToolExecutor {
    /** 命中上限的硬顶：再多也只能挤掉后面的上下文，不如让模型收窄范围。 */
    private static final int MAX_RESULTS_LIMIT = 500;

    /**
     * 扫描目录属于只读访问。
     *
     * <p>{@code path} 在这里是目录而非文件，但拒绝清单同样要能挡住「不许读的目录」。</p>
     */
    @Override
    public FileRuleMatcher.Operation fileOperation() {
        return FileRuleMatcher.Operation.READ;
    }

    private static final int DEFAULT_MAX_RESULTS = 100;
    /** 单文件超过这个体积就跳过：编码噪音与压缩产物里的匹配没有检索价值。 */
    private static final int MAX_FILE_BYTES = 1024 * 1024;
    private static final int SNIFF_BYTES = 8 * 1024;
    private static final int MAX_LINE_CHARS = 200;
    /**
     * 依赖、构建与缓存目录：不是本项目源码，扫进来只会灌满上下文。
     *
     * <p>不按语言筛选——同一工作区可能同时有 npm、Maven、Python 与 .NET 产物，只认 Java 那几项等于换个技术栈就失灵。
     * 刻意不收 packages：JS monorepo 里它是源码目录，误剪就是自伤。</p>
     */
    private static final Set<String> SKIPPED_DIRECTORIES = Set.of(
            // 版本库、编辑器与 AI 代理运行时状态
            ".git", ".svn", ".hg", ".idea", ".vscode", ".vs", ".eclipse", ".settings",
            ".lingxi", ".cursor", ".claude", ".codex", ".windsurf",
            // JVM 构建
            ".mvn", ".gradle", "target", "out",
            // 通用构建产物与缓存
            "build", "dist", "coverage", ".cache", ".vite",
            // .NET / C/C++ / Apple / Mobile
            "bin", "obj", "CMakeFiles", "Pods", "DerivedData", ".dart_tool", ".expo",
            // JS 系依赖与框架缓存
            "node_modules", "bower_components", ".yarn", ".pnpm-store",
            ".next", ".nuxt", ".svelte-kit", ".turbo", ".parcel-cache", ".angular", ".vercel", ".netlify",
            // Python、基础设施与其它包管理
            ".venv", "venv", "__pycache__", ".tox", ".mypy_cache", ".pytest_cache", ".ruff_cache",
            "vendor", ".terraform", ".serverless", ".aws-sam",
            // 日志与临时
            "logs", "tmp", "temp");

    private final ObjectMapper objectMapper;

    public SearchFilesToolExecutor(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        try {
            SearchFilesRequest request = ToolArgumentReader.read(toolExecution.getArgs(), SearchFilesRequest.class);
            throwIf(request == null, "Search files arguments cannot be empty");
            throwIf(request.getPattern() == null || request.getPattern().isBlank(), "Search pattern cannot be empty");
            int maxResults = request.getMaxResults() == null ? DEFAULT_MAX_RESULTS : request.getMaxResults();
            throwIf(maxResults < 1 || maxResults > MAX_RESULTS_LIMIT,
                    "maxResults must be between 1 and " + MAX_RESULTS_LIMIT);

            Pattern pattern = compile(request);
            Workspace workspace = toolExecution.getWorkspace();
            // 边界与链接复核交给框架，必须在遍历前拦：越界读本身就是信息泄露。
            Path root = resolveRoot(toolExecution, workspace, request.getPath());
            log.info("检索文件: root={}, pattern={}, glob={}, maxResults={}", root, request.getPattern(), request.getGlob(), maxResults);

            WorkspaceFiles files = workspace.bridge().files();
            PathMatcher nameMatcher = globMatcher(request.getGlob());
            List<WorkspaceFiles.Entry> candidates = files.walk(root, this::isSkippedDirectory);
            candidates.sort(Comparator.comparing(left -> left.path().toString()));

            List<String> hits = new ArrayList<>();
            boolean limitReached = false;
            SkipCounters skipped = new SkipCounters();
            for (WorkspaceFiles.Entry candidate : candidates) {
                if (hits.size() >= maxResults) {
                    limitReached = true;
                    break;
                }
                if (nameMatcher != null && !nameMatcher.matches(candidate.path().getFileName())) {
                    continue;
                }
                collectHits(files, root, candidate.path(), pattern, maxResults, hits, skipped);
            }
            if (skipped.failed > 0) {
                // 逐文件记日志会刷屏，路径留在 debug 里，这里只给一条汇总。
                log.warn("检索文件跳过读取失败的文件: count={}", skipped.failed);
            }
            return ToolExecuteResult.success(render(root, request, maxResults,
                    new ScanSummary(hits, limitReached, candidates.size(), skipped)));
        } catch (PatternSyntaxException e) {
            return ToolExecuteResult.err("Invalid search regex: " + e.getMessage());
        } catch (OutWorkSpaceException outsideWorkspace) {
            return ToolExecuteResult.err("File search is restricted to the workspace; switch to Full Access mode to search directories outside the project");
        } catch (Exception e) {
            return ToolExecuteResult.err("Failed to search files: " + e.getMessage());
        }
    }

    /**
     * 逐个文件扫行，命中即收：命中数由外层的 maxResults 兜住，不必在这里再判上限。
     *
     * <p>跳过原因必须回传：静默跳过会让「未找到」同时代表「真的没有」和「压根没扫」，
     * 模型据此下的结论无法自证。超限优先于二进制判定，免得大文件被误报成含 NUL。</p>
     *
     * <p>单个文件读不出来（被占用、坏链接、扫到一半被删）只累加计数，不打断整次检索：
     * 一个坏文件不该让整轮报废；但也不能装作扫过了，所以异常数要一并回传给模型。</p>
     */
    private void collectHits(WorkspaceFiles files, Path root, Path file, Pattern pattern,
                             int maxResults, List<String> hits, SkipCounters skipped) {
        Optional<byte[]> bounded;
        try {
            bounded = files.readBytes(file, MAX_FILE_BYTES);
        } catch (OutWorkSpaceException rejected) {
            // 越界是安全拦截，吞掉就等于在工作区外给出「没找到」，必须放穿由 execute 转成错误。
            throw rejected;
        } catch (IOException | UncheckedIOException unreadable) {
            log.debug("检索文件读取失败: path={}, cause={}", file, unreadable.toString());
            skipped.failed++;
            return;
        }
        if (bounded.isEmpty()) {
            skipped.oversize++;
            return;
        }
        byte[] bytes = bounded.get();
        if (isBinary(bytes)) {
            skipped.binary++;
            return;
        }
        // 检索用宽松解码：单个非 UTF-8 文件不该让整次检索失败，替换符也不会命中正常正则。
        String content = new String(bytes, StandardCharsets.UTF_8);
        List<String> lines = content.lines().toList();
        String name = relativize(root, file);
        for (int index = 0; index < lines.size() && hits.size() < maxResults; index++) {
            String line = lines.get(index);
            if (pattern.matcher(line).find()) {
                hits.add(name + ":" + (index + 1) + ": " + abbreviate(line));
            }
        }
    }

    private String render(Path root, SearchFilesRequest request, int maxResults, ScanSummary summary) {
        String skipped = describeSkipped(summary.skipped());
        StringBuilder output = new StringBuilder();
        if (request.getPath() == null || request.getPath().isBlank()) {
            // 未给范围时必须自曝口径：否则模型会把「整仓扫出来的头部命中」当成目标目录的全部匹配。
            output.append("No path specified: searching the entire workspace root (")
                    .append(summary.candidateFiles())
                    .append(" candidate files); narrow path or glob to avoid unrelated hits\n");
        }
        if (summary.hits().isEmpty()) {
            output.append("No matches found: pattern=").append(request.getPattern())
                    .append(", scope=").append(relativize(root, root)).append(".")
                    .append(skipped.isEmpty() ? "" : " " + skipped);
            return output.toString();
        }
        output.append(String.join("\n", summary.hits()));
        if (summary.limitReached()) {
            // 明确说出截断：静默截断会被当成「就这么多」。
            output.append("\nReached the limit of ").append(maxResults).append(" results; more matches may exist, narrow path or glob");
        }
        if (!skipped.isEmpty()) {
            // 有命中也要说：否则模型会以为范围内的文件全扫过了，据此下的「只有这些」结论是错的。
            output.append("\n").append(skipped);
        }
        return output.toString();
    }

    /** 跳过说明供模型判读「没找到」的可信度；没跳过时返回空串，不污染正常输出。 */
    private String describeSkipped(SkipCounters skipped) {
        List<String> reasons = new ArrayList<>();
        if (skipped.binary > 0) {
            reasons.add(skipped.binary + " binary (NUL-containing) file(s)");
        }
        if (skipped.oversize > 0) {
            reasons.add(skipped.oversize + " file(s) exceeding " + MAX_FILE_BYTES / 1024 / 1024 + "MB");
        }
        if (skipped.failed > 0) {
            // 异常跳过的文件最容易被忽略：模型必须知道「这里是盲区」，不能当成扫过没命中。
            reasons.add(skipped.failed + " unreadable file(s)");
        }
        return reasons.isEmpty() ? "" : "Also skipped: " + String.join(", ", reasons);
    }

    /** 空路径即工作区根；其余按访问档位解析，非完全访问档由框架拒绝越界。 */
    private Path resolveRoot(ToolExecution toolExecution, Workspace workspace, String path) {
        if (path == null || path.isBlank()) {
            return Path.of(workspace.workDir()).toAbsolutePath().normalize();
        }
        return AgentPermissionMode.from(toolExecution.getAttributes()).allowsOutsideWorkspace()
                ? workspace.resolve(path).normalize()
                : workspace.resolveInside(path).normalize();
    }

    private Pattern compile(SearchFilesRequest request) {
        int flags = Boolean.TRUE.equals(request.getIgnoreCase()) ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE : 0;
        return Pattern.compile(request.getPattern(), flags);
    }

    /** glob 只匹配文件名：跨目录的 `**` 在 Windows 反斜杠路径上没有一致行为，先说清口径。 */
    private PathMatcher globMatcher(String glob) {
        return glob == null || glob.isBlank()
                ? null
                : FileSystems.getDefault().getPathMatcher("glob:" + glob);
    }

    private boolean isSkippedDirectory(Path path) {
        Path name = path.getFileName();
        if (name == null) {
            return false;
        }
        String directory = name.toString();
        // *.egg-info 之类带后缀的产物目录，精确名匹配不到，只能按后缀判。
        return SKIPPED_DIRECTORIES.contains(directory) || directory.endsWith(".egg-info");
    }

    private boolean isBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, SNIFF_BYTES);
        for (int index = 0; index < limit; index++) {
            if (bytes[index] == 0) {
                return true;
            }
        }
        return false;
    }

    private String relativize(Path root, Path path) {
        if (root.equals(path)) {
            return ".";
        }
        return root.relativize(path).toString().replace('\\', '/');
    }

    private String abbreviate(String line) {
        return line.length() <= MAX_LINE_CHARS ? line : line.substring(0, MAX_LINE_CHARS) + "…";
    }

    private void throwIf(boolean condition, String err) {
        if (condition) {
            throw new ClientException(err);
        }
    }

    /**
     * 单次检索的跳过统计表：原因只会越加越多，用可变容器跨调用累加，
     * 免得每加一类跳过原因就再改一次方法签名。
     */
    private static final class SkipCounters {
        private int binary;
        private int oversize;
        private int failed;
    }

    /** 一次检索的汇总；把计数与命中一起传给渲染，避免 render 参数膨胀。 */
    private record ScanSummary(List<String> hits, boolean limitReached, int candidateFiles, SkipCounters skipped) {
    }

}
