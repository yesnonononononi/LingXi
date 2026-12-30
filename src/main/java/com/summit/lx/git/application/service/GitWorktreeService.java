package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitCwdCommand;
import com.summit.lx.git.application.command.GitWorktreeAddCommand;
import com.summit.lx.git.application.command.GitWorktreeRemoveCommand;
import com.summit.lx.git.application.command.GitWorktreeSessionsQuery;
import com.summit.lx.git.application.port.CwdSessionPort;
import com.summit.lx.git.application.vo.GitWorktreeListVO;
import com.summit.lx.git.application.vo.GitWorktreeSessionsVO;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.domain.model.GitWorktree;
import com.summit.lx.git.infrastructure.parse.GitWorktreeParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 工作树管理：列表、创建、移除、清理失效记录。
 *
 * <p>主工作树不可移除；不带 {@code force} 时目标工作树有未提交改动或被锁定会失败，由 git 给出原因，
 * 带 {@code force} 时连锁定一并越过（git 的 {@code -f -f}）。目录名下的会话（cwd 指向该工作树）在移除前
 * 先扫出来交给用户，同意时随工作树一并清掉。</p>
 */
@Service
@RequiredArgsConstructor
public class GitWorktreeService {

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;
    private final GitWorktreePaths paths;
    private final CwdSessionPort sessions;

    /**
     * 列出工作树。
     *
     * @param cwd 工作区目录
     * @return 工作树列表，主工作树在最前
     */
    public GitWorktreeListVO list(String cwd) {
        return new GitWorktreeListVO(worktrees(locator.requireRoot(GitRepositoryLocator.directoryOf(cwd))));
    }

    /**
     * 创建工作树，落点用 {@link GitWorktreePaths} 生成的默认目录。
     *
     * @param command 工作区目录、分支与建支选项
     * @return 新建的工作树条目
     */
    public GitWorktree add(GitWorktreeAddCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        Path mainRoot = locator.mainRoot(root);
        Path target = paths.nextTarget(mainRoot);
        String branch = GitRefNames.requireBranch(command.branch());
        if (target.startsWith(root) || target.startsWith(mainRoot)) {
            throw new ClientException("新工作树目录不能在仓库内: " + target);
        }
        if (Files.exists(target)) {
            throw new ClientException("目标目录已存在: " + target);
        }
        List<String> args = new ArrayList<>(List.of("worktree", "add"));
        if (command.createBranch()) {
            args.addAll(List.of("-b", branch, target.toString()));
            if (command.startPoint() != null && !command.startPoint().isBlank()) {
                args.add(GitRefNames.requireRef(command.startPoint()));
            }
        } else {
            args.add(target.toString());
            args.add(branch);
        }
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        return worktrees(root).stream()
                .filter(item -> sameLocation(item.path(), target))
                .findFirst()
                .orElseThrow(() -> new ClientException("工作树已创建但未出现在列表中: " + target));
    }

    /**
     * 扫出 cwd 指向该工作树的会话，供移除前询问用户是否一并删除。
     *
     * <p>只认本仓库登记在册的工作树：路径先按工作树列表校验过，任意目录名换不来一份会话清单。
     * 主工作树与移除路径用同一道校验——它不可移除，也就没有「它名下的会话清单」可言。</p>
     *
     * @param query 工作区目录与工作树目录
     * @return 受影响会话清单；为空表示没有会话绑在这个目录上
     */
    public GitWorktreeSessionsVO affectedSessions(GitWorktreeSessionsQuery query) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(query.cwd()));
        Path target = targetDirectory(query.targetPath());
        requireRemovable(root, target);
        String directory = realPath(target).toString();
        return new GitWorktreeSessionsVO(sessions.findRootSessionsUnder(directory).stream()
                .map(bound -> new GitWorktreeSessionsVO.SessionRef(String.valueOf(bound.id()), bound.title()))
                .toList());
    }

    /**
     * 移除工作树；{@code deleteSessions} 为真时连带清掉 cwd 指向它的会话。
     *
     * <p><b>顺序不能倒：先移除工作树，再清会话。</b>倒过来的话，工作树本身没删成（有未提交改动、
     * 被锁）却已经把会话删掉，是不可挽回的删数据；现在的顺序里任何失败只留下「工作树已走、会话还在」，
     * 用户重试或手工删会话都还能收场。</p>
     *
     * <p>代价是会话的执行闸门会落在目录已经删掉之后，所以动 git 之前先用只读预检问一次
     * （{@link CwdSessionPort#requireNoUnfinishedUnder}）：有执行没走完当场拒绝，工作树仍在原处，
     * 用户处理完执行再回来。预检到真删之间仍可能被人插一脚，清理时那一次闸门照旧保留。</p>
     *
     * @param command 目标目录、强制标记与是否连带删会话
     * @return 移除后的工作树列表
     */
    public GitWorktreeListVO remove(GitWorktreeRemoveCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        Path target = targetDirectory(command.targetPath());
        GitWorktree entry = requireRemovable(root, target);
        // 会话落的 cwd 是目录的真实路径（建树时经 toRealPath 归一），所以必须在目录还在时先把真实路径算出来：
        // 移除后再算只能回落字面路径，父目录带联接点或大小写不一致时就对不上会话。
        String directory = realPath(target).toString();
        if (command.deleteSessions()) {
            sessions.requireNoUnfinishedUnder(directory);
        }
        List<String> args = new ArrayList<>(List.of("worktree", "remove"));
        if (command.force()) {
            args.add("--force");
            // 锁定的工作树 git 只认 -f -f（单个 -f 会说 use 'remove -f -f'）。先前单独 unlock 再 remove
            // 会在 remove 失败时白丢锁，锁原因也跟着没。
            if (entry.locked()) {
                args.add("--force");
            }
        }
        args.add(target.toString());
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        if (command.deleteSessions()) {
            sessions.purgeRootSessionsUnder(directory);
        }
        return new GitWorktreeListVO(worktrees(root));
    }

    /**
     * 清理已失效的工作树记录。
     *
     * @param command 工作区目录
     * @return 清理后的工作树列表
     */
    public GitWorktreeListVO prune(GitCwdCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        executor.executeOrThrow(GitCommand.local(root, "worktree", "prune"));
        return new GitWorktreeListVO(worktrees(root));
    }

    /** 按目录取本仓库登记的工作树；不在册即拒绝，不拿任意路径当工作树用。 */
    private GitWorktree requireWorktree(Path root, Path target) {
        return worktrees(root).stream()
                .filter(item -> sameLocation(item.path(), target))
                .findFirst()
                .orElseThrow(() -> new ClientException("未找到该工作树: " + target));
    }

    /** 可被移除的工作树：扫描与移除共用这一道校验，主工作树两个入口都过不去。 */
    private GitWorktree requireRemovable(Path root, Path target) {
        GitWorktree entry = requireWorktree(root, target);
        if (entry.isMain()) {
            throw new ClientException("主工作树不能移除");
        }
        return entry;
    }

    private List<GitWorktree> worktrees(Path root) {
        return GitWorktreeParser.parse(
                executor.executeOrThrow(GitCommand.local(root, "worktree", "list", "--porcelain")));
    }

    private static Path targetDirectory(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ClientException("缺少工作树目录");
        }
        Path path;
        try {
            path = Path.of(raw);
        } catch (InvalidPathException failure) {
            throw new ClientException("工作树目录不合法: " + raw, failure);
        }
        // 相对路径会隐式对到后端进程自己的工作目录上，结果不是用户想要的目录。
        if (!path.isAbsolute()) {
            throw new ClientException("工作树目录必须是绝对路径: " + raw);
        }
        return path.normalize();
    }

    /** 比较目录位置时先取真实路径：父目录是符号链接或联接点时，字面路径与 git 回报的不一致。 */
    private static boolean sameLocation(String reported, Path target) {
        return realPath(Path.of(reported)).equals(realPath(target));
    }

    private static Path realPath(Path path) {
        try {
            return path.toRealPath();
        } catch (IOException missing) {
            return path.toAbsolutePath().normalize();
        }
    }
}
