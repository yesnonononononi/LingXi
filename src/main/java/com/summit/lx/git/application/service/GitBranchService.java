package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitBranchDeleteCommand;
import com.summit.lx.git.application.command.GitBranchSwitchCommand;
import com.summit.lx.git.application.vo.GitBranchListVO;
import com.summit.lx.git.domain.model.GitBranch;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.domain.model.GitStatus;
import com.summit.lx.git.infrastructure.parse.GitBranchParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 分支：列表、切换/新建、删除。
 *
 * <p>默认走 {@code git branch -d} 安全删除（未合并时由 git 拒绝并透出原因）；
 * 仅当调用方显式指定 {@code force=true}（经用户二次确认后）才走 {@code git branch -D}。</p>
 */
@Service
@RequiredArgsConstructor
public class GitBranchService {

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;
    private final GitRepositoryService repositoryService;

    /**
     * 列出分支。
     *
     * @param cwd           工作区目录
     * @param includeRemote 是否包含远端分支
     * @return 分支列表与当前分支
     */
    public GitBranchListVO list(String cwd, boolean includeRemote) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        List<String> args = new ArrayList<>(List.of("branch", "--format=" + GitBranchParser.FORMAT));
        if (includeRemote) {
            args.add("-a");
        }
        List<GitBranch> items = GitBranchParser.parse(
                executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new))));
        String current = items.stream().filter(GitBranch::current).map(GitBranch::name).findFirst().orElse(null);
        return new GitBranchListVO(current, items);
    }

    /**
     * 切换或新建分支。
     *
     * @param command 分支名、新建标记与起点
     * @return 切换后的工作区状态
     */
    public GitStatus switchTo(GitBranchSwitchCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        String name = GitRefNames.requireBranch(command.name());
        List<String> args = new ArrayList<>(List.of("switch"));
        if (command.create()) {
            args.add("-c");
            args.add(name);
            if (command.startPoint() != null && !command.startPoint().isBlank()) {
                args.add(GitRefNames.requireRef(command.startPoint()));
            }
        } else {
            args.add(name);
        }
        executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        return repositoryService.status(command.cwd());
    }

    /**
     * 删除本地分支；{@code force=false} 走 {@code -d}，{@code force=true} 走 {@code -D}。
     *
     * @param command 分支名与强制标记
     * @return 删除后的分支列表
     */
    public GitBranchListVO delete(GitBranchDeleteCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        String name = GitRefNames.requireBranch(command.name());
        String flag = command.force() ? "-D" : "-d";
        executor.executeOrThrow(GitCommand.local(root, "branch", flag, name));
        return list(command.cwd(), true);
    }
}
