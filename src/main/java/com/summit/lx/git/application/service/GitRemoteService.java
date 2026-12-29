package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitFetchCommand;
import com.summit.lx.git.application.command.GitPullCommand;
import com.summit.lx.git.application.command.GitPushCommand;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.domain.model.GitRemote;
import com.summit.lx.git.domain.model.GitSyncResult;
import com.summit.lx.git.infrastructure.parse.GitRemoteParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 远端同步：远端列表、fetch、快进式 pull、push。
 *
 * <p>拉取固定 {@code --ff-only}、推送不提供强制：分叉或需要强推时由 git 拒绝并把原因透出，
 * 界面不制造半截冲突现场，也不静默丢提交。</p>
 */
@Service
@RequiredArgsConstructor
public class GitRemoteService {

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;

    /**
     * 列出远端。
     *
     * @param cwd 工作区目录
     * @return 远端列表
     */
    public List<GitRemote> remotes(String cwd) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        return GitRemoteParser.parse(executor.executeOrThrow(GitCommand.local(root, "remote", "-v")));
    }

    /**
     * 拉取远端引用。
     *
     * @param command 远端名与是否清理失效引用
     * @return 操作结果
     */
    public GitSyncResult fetch(GitFetchCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> args = new ArrayList<>(List.of("fetch"));
        if (command.prune()) {
            args.add("--prune");
        }
        String remote = optionalRemote(command.remote());
        if (remote != null) {
            args.add(remote);
        }
        return new GitSyncResult(remote, null,
                executor.executeOrThrow(GitCommand.network(root, args.toArray(String[]::new))).strip());
    }

    /**
     * 拉取并快进当前分支。
     *
     * @param command 远端名与分支名，均为空时用上游配置
     * @return 操作结果
     */
    public GitSyncResult pull(GitPullCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> args = new ArrayList<>(List.of("pull", "--ff-only"));
        String remote = optionalRemote(command.remote());
        String branch = optionalBranch(command.branch());
        requireRemoteForBranch(remote, branch);
        if (remote != null) {
            args.add(remote);
        }
        if (branch != null) {
            args.add(branch);
        }
        return new GitSyncResult(remote, branch,
                executor.executeOrThrow(GitCommand.network(root, args.toArray(String[]::new))).strip());
    }

    /**
     * 推送当前分支。
     *
     * @param command 远端名、分支名与是否设置上游
     * @return 操作结果
     */
    public GitSyncResult push(GitPushCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> args = new ArrayList<>(List.of("push"));
        if (command.setUpstream()) {
            args.add("-u");
        }
        String remote = optionalRemote(command.remote());
        String branch = optionalBranch(command.branch());
        requireRemoteForBranch(remote, branch);
        if (remote != null) {
            args.add(remote);
        }
        if (branch != null) {
            args.add(branch);
        }
        return new GitSyncResult(remote, branch,
                executor.executeOrThrow(GitCommand.network(root, args.toArray(String[]::new))).strip());
    }

    /** 只给分支不给远端时，git 会把分支名当成远端/仓库参数，必须在这里挡住。 */
    private static void requireRemoteForBranch(String remote, String branch) {
        if (branch != null && remote == null) {
            throw new ClientException("指定分支时必须同时指定远端");
        }
    }

    private static String optionalRemote(String remote) {
        return remote == null || remote.isBlank() ? null : GitRefNames.requireRemote(remote);
    }

    private static String optionalBranch(String branch) {
        return branch == null || branch.isBlank() ? null : GitRefNames.requireBranch(branch);
    }
}
