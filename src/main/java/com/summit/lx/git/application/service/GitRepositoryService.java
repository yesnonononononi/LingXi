package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitCommitCommand;
import com.summit.lx.git.application.command.GitDiscardCommand;
import com.summit.lx.git.application.command.GitPathsCommand;
import com.summit.lx.git.domain.model.GitChange;
import com.summit.lx.git.domain.model.GitCommit;
import com.summit.lx.git.domain.model.GitDiff;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.domain.model.GitStatus;
import com.summit.lx.git.infrastructure.parse.GitDiffParser;
import com.summit.lx.git.infrastructure.parse.GitNameStatusParser;
import com.summit.lx.git.infrastructure.parse.GitNumstatParser;
import com.summit.lx.git.infrastructure.parse.GitStatusParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitCommandResult;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 工作区与提交：状态、文件差异、暂存/取消暂存、丢弃改动、创建提交。
 *
 * <p>写操作成功后一律回读一次状态返回，前端不必再发一轮 status。</p>
 */
@Service
@RequiredArgsConstructor
public class GitRepositoryService {

    private static final String SCOPE_UNSTAGED = "unstaged";
    private static final String SCOPE_STAGED = "staged";
    private static final String SCOPE_ALL = "all";
    private static final int DEFAULT_CONTEXT_LINES = 3;
    private static final int MAX_CONTEXT_LINES = 20;
    /** 未跟踪文件超过该体积就直接标记为二进制，不再拼文本差异。 */
    private static final long MAX_UNTRACKED_BYTES = 5L * 1024 * 1024;
    /** 未跟踪文件拼出的补丁文本上限。 */
    private static final int MAX_UNTRACKED_CHARS = 512 * 1024;
    /** 变更文件超过该上限时跳过逐文件 stat（mtime），避免超大仓库同步请求阻塞。 */
    private static final int MAX_FILES_FOR_MTIME = 500;
    /** status 阶段流式数行的未跟踪文件数量上限，防止误放万级未跟踪目录拖慢查询。 */
    private static final int MAX_UNTRACKED_COUNT_FILES = 200;
    /** 流式数行缓冲区大小（恒定 8KB 堆占用，杜绝整文件读入引发 OOM）。 */
    private static final int LINE_COUNT_BUFFER_BYTES = 8192;

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;

    /**
     * 读取工作区状态（默认对比 HEAD）。
     *
     * @param cwd 工作区目录
     * @return 状态快照；目录不是 Git 仓库时 {@code isRepo=false}
     */
    public GitStatus status(String cwd) {
        return status(cwd, null);
    }

    /**
     * 读取工作区状态；指定非 HEAD 的 {@code baseRef} 时返回工作区相对该基线的完整改动列表。
     *
     * @param cwd     工作区目录
     * @param baseRef 基线引用（缺省或 {@code HEAD} 表示常规工作区状态）
     * @return 状态快照；目录不是 Git 仓库时 {@code isRepo=false}
     */
    public GitStatus status(String cwd, String baseRef) {
        Optional<Path> root = locator.findRoot(GitRepositoryLocator.directoryOf(cwd));
        if (root.isEmpty()) {
            return GitStatus.notRepository();
        }
        String normalizedBase = normalizeBaseRef(baseRef);
        return normalizedBase == null ? readStatus(root.get()) : readStatusAgainstBase(root.get(), normalizedBase);
    }

    /**
     * 读取单个文件的差异（默认相对 HEAD）。
     */
    public GitDiff diff(String cwd, String filePath, String scope, Integer contextLines) {
        return diff(cwd, filePath, scope, contextLines, null);
    }

    /**
     * 读取单个文件的差异；传入非 HEAD 的 {@code baseRef} 时对比工作区与该基线引用。
     *
     * @param cwd          工作区目录
     * @param filePath     相对仓库根的路径
     * @param scope        {@code unstaged}（默认）/ {@code staged} / {@code all}
     * @param contextLines 上下文行数，默认 3，上限 20
     * @param baseRef      可选基线引用（如 {@code origin/main}）
     * @return 文件差异
     */
    public GitDiff diff(String cwd, String filePath, String scope, Integer contextLines, String baseRef) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        String path = GitRepositoryLocator.relativePosix(root, filePath);
        String normalizedBase = normalizeBaseRef(baseRef);
        String effectiveScope = normalizedBase != null
                ? SCOPE_ALL
                : (scope == null || scope.isBlank() ? SCOPE_UNSTAGED : scope.trim());
        List<String> scopes = List.of(SCOPE_UNSTAGED, SCOPE_STAGED, SCOPE_ALL);
        if (!scopes.contains(effectiveScope)) {
            throw new ClientException("不支持的差异范围: " + scope);
        }
        List<String> args = new ArrayList<>(List.of("diff", "-U" + contextLines(contextLines)));
        if (normalizedBase != null) {
            args.add(normalizedBase);
        } else if (SCOPE_STAGED.equals(effectiveScope)) {
            args.add("--cached");
        } else if (SCOPE_ALL.equals(effectiveScope)) {
            args.add(locator.hasHead(root) ? "HEAD" : "--cached");
        }
        args.add("--");
        args.add(path);

        GitCommandResult result = executor.execute(GitCommand.local(root, args.toArray(String[]::new)));
        if (!result.isSuccess()) {
            throw new ClientException(result.failureReason());
        }
        String patch = result.output();
        // 未跟踪文件不进 diff 也进不了暂存区，只有在 unstaged/all 下且 git 无话可说时才读盘拼新增补丁。
        if (patch.isBlank() && !SCOPE_STAGED.equals(effectiveScope) && isUntracked(root, path)) {
            return untrackedDiff(root, path, effectiveScope);
        }
        boolean binary = GitDiffParser.isBinary(patch);
        // 二进制不给补丁也不给行数：看不了的内容不拿出一个看起来像统计的数字。
        GitDiffParser.PatchStats stats = binary ? new GitDiffParser.PatchStats(0, 0) : GitDiffParser.count(patch);
        return new GitDiff(path, effectiveScope, binary, result.truncated(),
                stats.additions(), stats.deletions(), binary ? null : patch);
    }

    /**
     * 暂存指定路径或全部改动。
     *
     * @param command 路径与全量标记
     * @return 更新后的状态
     */
    public GitStatus stage(GitPathsCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> args = new ArrayList<>(List.of("add"));
        if (command.all()) {
            requireNoPaths(command.paths());
            args.add("-A");
        } else {
            args.add("--");
            args.addAll(relativePaths(root, command.paths(), "缺少要暂存的路径"));
        }
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        return readStatus(root);
    }

    /**
     * 取消暂存指定路径或全部改动。
     *
     * @param command 路径与全量标记
     * @return 更新后的状态
     */
    public GitStatus unstage(GitPathsCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        boolean hasHead = locator.hasHead(root);
        List<String> args = new ArrayList<>(hasHead ? List.of("restore", "--staged") : List.of("rm", "--cached"));
        if (command.all()) {
            requireNoPaths(command.paths());
            if (!hasHead) {
                args.add("-r");
            }
            args.add("--");
            args.add(".");
        } else {
            args.add("--");
            args.addAll(relativePaths(root, command.paths(), "缺少要取消暂存的路径"));
        }
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        return readStatus(root);
    }

    /**
     * 丢弃工作区改动。
     *
     * @param command 路径与模式
     * @return 更新后的状态
     */
    public GitStatus discard(GitDiscardCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> paths = relativePaths(root, command.paths(), "必须指定要丢弃的路径");
        String mode = command.mode() == null ? "" : command.mode().trim();
        List<String> args = new ArrayList<>();
        if ("tracked".equals(mode)) {
            args.addAll(List.of("restore", "--worktree", "--"));
        } else if ("untracked".equals(mode)) {
            args.addAll(List.of("clean", "-f", "--"));
        } else {
            throw new ClientException("不支持的丢弃方式: " + command.mode());
        }
        args.addAll(paths);
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        return readStatus(root);
    }

    /**
     * 创建提交。
     *
     * @param command 提交信息与改写标记
     * @return 新提交的标识与标题
     */
    public GitCommit commit(GitCommitCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        String message = command.message() == null ? "" : command.message().strip();
        if (message.isEmpty()) {
            throw new ClientException("提交信息不能为空");
        }
        if (!command.amend() && executor.execute(GitCommand.local(root, "diff", "--cached", "--quiet")).isSuccess()) {
            throw new ClientException("没有已暂存的改动可提交");
        }
        List<String> args = new ArrayList<>(List.of("commit", "-m", message));
        if (command.amend()) {
            args.add("--amend");
        }
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));

        String[] created = executor.executeOrThrow(GitCommand.local(root, "log", "-1", "--format=%H%x1f%h%x1f%s"))
                .strip().split("\u001f", -1);
        String branch = executor.executeOrThrow(GitCommand.local(root, "rev-parse", "--abbrev-ref", "HEAD")).strip();
        return new GitCommit(created[0], created[1], created[2], "HEAD".equals(branch) ? null : branch);
    }

    /** 重新读取状态并补齐每条改动的暂存/未暂存增删行数与最后修改时间。 */
    private GitStatus readStatus(Path root) {
        String raw = executor.executeOrThrow(GitCommand.local(root, "status", "--porcelain=v2", "--branch", "-uall"));
        GitStatus parsed = GitStatusParser.parse(raw, root);
        if (parsed.entries().isEmpty()) {
            return parsed;
        }
        return enrichLineStats(root, parsed);
    }

    /** 读取工作区相对指定基线引用（如 {@code origin/main}）的全部变更：已跟踪差异 + 未跟踪文件。 */
    private GitStatus readStatusAgainstBase(Path root, String baseRef) {
        String rawStatus = executor.executeOrThrow(GitCommand.local(root, "status", "--porcelain=v2", "--branch", "-uall"));
        GitStatus header = GitStatusParser.parse(rawStatus, root);
        String nameStatusRaw = executor.executeOrThrow(GitCommand.local(root, "diff", "--name-status", "-z", baseRef));
        List<GitNameStatusParser.Entry> diffEntries = GitNameStatusParser.parseZ(nameStatusRaw);
        Map<String, GitDiffParser.PatchStats> numstats = diffEntries.isEmpty()
                ? Map.of()
                : readNumstat(root, "diff", "--numstat", "-z", baseRef);

        Set<String> seenPaths = new HashSet<>(diffEntries.size() * 2);
        List<GitChange> rawEntries = new ArrayList<>(diffEntries.size());
        for (GitNameStatusParser.Entry item : diffEntries) {
            seenPaths.add(item.path());
            GitDiffParser.PatchStats stat = numstats.get(item.path());
            int add = stat != null ? stat.additions() : 0;
            int del = stat != null ? stat.deletions() : 0;
            rawEntries.add(new GitChange(item.path(), item.originalPath(), ".", item.status(),
                    false, true, false, false, 0, 0, add, del, null));
        }

        int untrackedCounted = 0;
        for (GitChange entry : header.entries()) {
            if (!entry.untracked() || seenPaths.contains(entry.path())) {
                continue;
            }
            int add = untrackedCounted < MAX_UNTRACKED_COUNT_FILES ? countUntrackedLines(root, entry.path()) : 0;
            untrackedCounted++;
            rawEntries.add(new GitChange(entry.path(), null, "?", "?",
                    false, false, true, false, 0, 0, add, 0, null));
        }

        boolean readMtime = rawEntries.size() <= MAX_FILES_FOR_MTIME;
        List<GitChange> finalEntries = readMtime ? attachModifiedTimes(root, rawEntries) : rawEntries;
        return new GitStatus(header.isRepo(), header.repoRoot(), header.branch(), header.headOid(),
                header.detached(), header.upstream(), header.ahead(), header.behind(),
                header.hasConflicts(), finalEntries);
    }

    /** 一次性用 numstat 拉齐暂存区与工作区增删行，并在文件数量安全上限内补充 mtime。 */
    private GitStatus enrichLineStats(Path root, GitStatus status) {
        boolean hasStaged = status.entries().stream().anyMatch(GitChange::staged);
        boolean hasUnstaged = status.entries().stream().anyMatch(GitChange::unstaged);
        Map<String, GitDiffParser.PatchStats> stagedStats = hasStaged
                ? readNumstat(root, "diff", "--cached", "--numstat", "-z")
                : Map.of();
        Map<String, GitDiffParser.PatchStats> unstagedStats = hasUnstaged
                ? readNumstat(root, "diff", "--numstat", "-z")
                : Map.of();
        boolean readMtime = status.entries().size() <= MAX_FILES_FOR_MTIME;
        int untrackedCounted = 0;

        List<GitChange> enriched = new ArrayList<>(status.entries().size());
        for (GitChange entry : status.entries()) {
            GitDiffParser.PatchStats staged = entry.staged() ? stagedStats.get(entry.path()) : null;
            int stagedAdd = staged != null ? staged.additions() : 0;
            int stagedDel = staged != null ? staged.deletions() : 0;

            int unstagedAdd = 0;
            int unstagedDel = 0;
            if (entry.untracked()) {
                if (untrackedCounted < MAX_UNTRACKED_COUNT_FILES) {
                    unstagedAdd = countUntrackedLines(root, entry.path());
                }
                untrackedCounted++;
            } else if (entry.unstaged()) {
                GitDiffParser.PatchStats unstaged = unstagedStats.get(entry.path());
                if (unstaged != null) {
                    unstagedAdd = unstaged.additions();
                    unstagedDel = unstaged.deletions();
                }
            }
            Long modifiedAt = readMtime && !isDeletedInWorktree(entry)
                    ? readLastModifiedMillis(root, entry.path())
                    : null;
            enriched.add(entry.withStats(stagedAdd, stagedDel, unstagedAdd, unstagedDel, modifiedAt));
        }
        return new GitStatus(status.isRepo(), status.repoRoot(), status.branch(), status.headOid(),
                status.detached(), status.upstream(), status.ahead(), status.behind(),
                status.hasConflicts(), enriched);
    }

    private List<GitChange> attachModifiedTimes(Path root, List<GitChange> entries) {
        List<GitChange> updated = new ArrayList<>(entries.size());
        for (GitChange entry : entries) {
            Long modifiedAt = isDeletedInWorktree(entry) ? null : readLastModifiedMillis(root, entry.path());
            updated.add(entry.withStats(entry.stagedAdditions(), entry.stagedDeletions(),
                    entry.unstagedAdditions(), entry.unstagedDeletions(), modifiedAt));
        }
        return updated;
    }

    private static boolean isDeletedInWorktree(GitChange entry) {
        return "D".equals(entry.worktreeStatus()) || ("D".equals(entry.indexStatus()) && ".".equals(entry.worktreeStatus()));
    }

    private Long readLastModifiedMillis(Path root, String path) {
        Path file = root.resolve(path);
        if (!readableInside(root, file)) {
            return null;
        }
        try {
            return Files.getLastModifiedTime(file).toMillis();
        } catch (IOException ignored) {
            return null;
        }
    }

    private static String normalizeBaseRef(String baseRef) {
        if (baseRef == null || baseRef.isBlank()) {
            return null;
        }
        String trimmed = baseRef.trim();
        return "HEAD".equals(trimmed) ? null : GitRefNames.requireRef(trimmed);
    }

    private Map<String, GitDiffParser.PatchStats> readNumstat(Path root, String... args) {
        GitCommandResult result = executor.execute(GitCommand.local(root, args));
        return result.isSuccess() ? GitNumstatParser.parseZ(result.output()) : Map.of();
    }

    /**
     * 以固定 8KB 缓冲区流式统计单个未跟踪文本文件的行数。
     *
     * <p>不把整个文件读进堆内存，杜绝大文件或大量未跟踪文件导致 OOM；
     * 首块发现 NUL 字节即按二进制返回 0。</p>
     */
    private int countUntrackedLines(Path root, String path) {
        Path file = root.resolve(path);
        if (!readableInside(root, file) || !Files.isRegularFile(file)) {
            return 0;
        }
        try {
            long size = Files.size(file);
            if (size == 0 || size > MAX_UNTRACKED_BYTES) {
                return 0;
            }
            byte[] buffer = new byte[LINE_COUNT_BUFFER_BYTES];
            int lines = 0;
            int lastByte = -1;
            boolean firstChunk = true;
            try (InputStream in = Files.newInputStream(file)) {
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (firstChunk) {
                        firstChunk = false;
                        int probe = Math.min(read, 8000);
                        for (int i = 0; i < probe; i++) {
                            if (buffer[i] == 0) {
                                return 0;
                            }
                        }
                    }
                    for (int i = 0; i < read; i++) {
                        if (buffer[i] == '\n') {
                            lines++;
                        }
                    }
                    lastByte = buffer[read - 1];
                }
            }
            return lastByte == '\n' ? lines : lines + 1;
        } catch (IOException ignored) {
            return 0;
        }
    }

    /** 文件是否尚未被 git 跟踪（只列节点里没有、工作区里有的路径）。 */
    private boolean isUntracked(Path root, String path) {
        GitCommandResult result = executor.execute(
                GitCommand.local(root, "ls-files", "--others", "--exclude-standard", "--", path));
        return result.isSuccess() && !result.output().isBlank();
    }

    /** 未跟踪文件的差异：直接读盘拼成"全新增"补丁。 */
    private GitDiff untrackedDiff(Path root, String path, String scope) {
        Path file = root.resolve(path);
        if (!readableInside(root, file)) {
            // 未跟踪的符号链接可以指向仓库外任一文件，不能顺着读；指向仓库外的也一概不读。
            return new GitDiff(path, scope, true, false, 0, 0, null);
        }
        try {
            if (Files.size(file) > MAX_UNTRACKED_BYTES) {
                return new GitDiff(path, scope, false, true, 0, 0, null);
            }
            byte[] bytes = Files.readAllBytes(file);
            if (isBinary(bytes)) {
                return new GitDiff(path, scope, true, false, 0, 0, null);
            }
            List<String> lines = new String(bytes, StandardCharsets.UTF_8).lines().toList();
            String patch = addedPatch(path, lines);
            boolean truncated = patch.length() > MAX_UNTRACKED_CHARS;
            return new GitDiff(path, scope, false, truncated, lines.size(), 0,
                    truncated ? patch.substring(0, MAX_UNTRACKED_CHARS) : patch);
        } catch (IOException failure) {
            throw new ClientException("读取未跟踪文件失败: " + path, failure);
        }
    }

    /** 待读文件必须是仓库内的常规文件。 */
    private static boolean readableInside(Path root, Path file) {
        try {
            return !Files.isSymbolicLink(file) && file.toRealPath().startsWith(root.toRealPath());
        } catch (IOException unavailable) {
            return false;
        }
    }

    private static String addedPatch(String path, List<String> lines) {
        StringBuilder patch = new StringBuilder();
        patch.append("diff --git a/").append(path).append(" b/").append(path).append('\n');
        patch.append("new file mode 100644\n--- /dev/null\n+++ b/").append(path).append('\n');
        patch.append("@@ -0,0 +1,").append(lines.size()).append(" @@\n");
        for (String line : lines) {
            patch.append('+').append(line).append('\n');
        }
        return patch.toString();
    }

    private static boolean isBinary(byte[] bytes) {
        int limit = Math.min(bytes.length, 8000);
        for (int index = 0; index < limit; index++) {
            if (bytes[index] == 0) {
                return true;
            }
        }
        return false;
    }

    private static int contextLines(Integer requested) {
        if (requested == null) {
            return DEFAULT_CONTEXT_LINES;
        }
        return Math.min(MAX_CONTEXT_LINES, Math.max(0, requested));
    }

    /** 全量操作不接受同时给路径：两种语义混在一起只会得到误操作的暂存结果。 */
    private static void requireNoPaths(List<String> paths) {
        if (paths != null && !paths.isEmpty()) {
            throw new ClientException("all 与 paths 只能二选一");
        }
    }

    /** 归一路径列表；为空时给出可读错误。 */
    private static List<String> relativePaths(Path root, List<String> paths, String emptyMessage) {
        if (paths == null || paths.isEmpty()) {
            throw new ClientException(emptyMessage);
        }
        List<String> normalized = new ArrayList<>(paths.size());
        for (String path : paths) {
            normalized.add(GitRepositoryLocator.relativePosix(root, path));
        }
        return normalized;
    }
}
