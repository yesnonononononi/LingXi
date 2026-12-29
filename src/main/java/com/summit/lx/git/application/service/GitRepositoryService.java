package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitCommitCommand;
import com.summit.lx.git.application.command.GitDiscardCommand;
import com.summit.lx.git.application.command.GitPathsCommand;
import com.summit.lx.git.domain.model.GitCommit;
import com.summit.lx.git.domain.model.GitDiff;
import com.summit.lx.git.domain.model.GitStatus;
import com.summit.lx.git.infrastructure.parse.GitDiffParser;
import com.summit.lx.git.infrastructure.parse.GitStatusParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitCommandResult;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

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

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;

    /**
     * 读取工作区状态。
     *
     * @param cwd 工作区目录
     * @return 状态快照；目录不是 Git 仓库时 {@code isRepo=false}
     */
    public GitStatus status(String cwd) {
        Optional<Path> root = locator.findRoot(GitRepositoryLocator.directoryOf(cwd));
        return root.isEmpty() ? GitStatus.notRepository() : readStatus(root.get());
    }

    /**
     * 读取单个文件的差异。
     *
     * @param cwd           工作区目录
     * @param filePath      相对仓库根的路径
     * @param scope         {@code unstaged}（默认）/ {@code staged} / {@code all}
     * @param contextLines  上下文行数，默认 3，上限 20
     * @return 文件差异
     */
    public GitDiff diff(String cwd, String filePath, String scope, Integer contextLines) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        String path = GitRepositoryLocator.relativePosix(root, filePath);
        String effectiveScope = scope == null || scope.isBlank() ? SCOPE_UNSTAGED : scope.trim();
        List<String> scopes = List.of(SCOPE_UNSTAGED, SCOPE_STAGED, SCOPE_ALL);
        if (!scopes.contains(effectiveScope)) {
            throw new ClientException("不支持的差异范围: " + scope);
        }
        List<String> args = new ArrayList<>(List.of("diff", "-U" + contextLines(contextLines)));
        if (SCOPE_STAGED.equals(effectiveScope)) {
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

    /** 重新读取状态。 */
    private GitStatus readStatus(Path root) {
        String raw = executor.executeOrThrow(GitCommand.local(root, "status", "--porcelain=v2", "--branch", "-uall"));
        return GitStatusParser.parse(raw, root);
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
