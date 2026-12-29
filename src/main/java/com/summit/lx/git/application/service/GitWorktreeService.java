package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitCwdCommand;
import com.summit.lx.git.application.command.GitWorktreeAddCommand;
import com.summit.lx.git.application.command.GitWorktreeRemoveCommand;
import com.summit.lx.git.application.vo.GitWorktreeListVO;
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
 * <p>主工作树不可移除；不带 {@code force} 时目标工作树有未提交改动会失败，由 git 给出原因。</p>
 */
@Service
@RequiredArgsConstructor
public class GitWorktreeService {

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;
    private final GitWorktreePaths paths;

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
     * 移除工作树。
     *
     * @param command 目标目录与强制标记
     * @return 移除后的工作树列表
     */
    public GitWorktreeListVO remove(GitWorktreeRemoveCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        Path target = targetDirectory(command.targetPath());
        GitWorktree entry = worktrees(root).stream()
                .filter(item -> sameLocation(item.path(), target))
                .findFirst()
                .orElseThrow(() -> new ClientException("未找到该工作树: " + command.targetPath()));
        if (entry.isMain()) {
            throw new ClientException("主工作树不能移除");
        }
        List<String> args = new ArrayList<>(List.of("worktree", "remove"));
        if (command.force()) {
            args.add("--force");
        }
        args.add(target.toString());
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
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
