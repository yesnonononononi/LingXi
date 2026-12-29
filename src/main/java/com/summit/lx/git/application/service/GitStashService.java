package com.summit.lx.git.application.service;

import com.summit.lx.git.application.command.GitStashApplyCommand;
import com.summit.lx.git.application.command.GitStashDropCommand;
import com.summit.lx.git.application.command.GitStashPushCommand;
import com.summit.lx.git.application.vo.GitStashListVO;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.domain.model.GitStash;
import com.summit.lx.git.infrastructure.parse.GitStashParser;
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
 * stash 管理：列表、保存、应用、删除。
 */
@Service
@RequiredArgsConstructor
public class GitStashService {

    /** 工作区没有改动时 {@code git stash push} 仍以 0 退出，只能从这句话判定没存下东西。 */
    private static final String NO_LOCAL_CHANGES = "No local changes to save";

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;

    /**
     * 列出 stash。
     *
     * @param cwd 工作区目录
     * @return stash 列表，最新的在最前
     */
    public GitStashListVO list(String cwd) {
        return new GitStashListVO(parse(locator.requireRoot(GitRepositoryLocator.directoryOf(cwd))));
    }

    /**
     * 保存当前改动为 stash。
     *
     * @param command 描述与是否包含未跟踪文件
     * @return 保存后的 stash 列表
     */
    public GitStashListVO push(GitStashPushCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        List<String> args = new ArrayList<>(List.of("stash", "push"));
        if (command.includeUntracked()) {
            args.add("-u");
        }
        if (command.message() != null && !command.message().isBlank()) {
            args.add("-m");
            args.add(command.message().strip());
        }
        String output = executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new)));
        // 按整行比对：用户自己写的 stash 描述里含有这句话时不能被当成「没改动」。
        if (output.lines().anyMatch(line -> line.strip().equals(NO_LOCAL_CHANGES))) {
            throw new ClientException("没有可保存的本地改动");
        }
        return new GitStashListVO(parse(root));
    }

    /**
     * 应用 stash。
     *
     * @param command stash 引用与是否应用后删除
     * @return 应用后的 stash 列表
     */
    public GitStashListVO apply(GitStashApplyCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        String ref = GitRefNames.requireStashRef(command.ref());
        executor.executeOrThrow(GitCommand.local(root, "stash", command.pop() ? "pop" : "apply", ref));
        return new GitStashListVO(parse(root));
    }

    /**
     * 删除 stash。
     *
     * @param command stash 引用
     * @return 删除后的 stash 列表
     */
    public GitStashListVO drop(GitStashDropCommand command) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(command.cwd()));
        String ref = GitRefNames.requireStashRef(command.ref());
        executor.executeOrThrow(GitCommand.local(root, "stash", "drop", ref));
        return new GitStashListVO(parse(root));
    }

    private List<GitStash> parse(Path root) {
        return GitStashParser.parse(
                executor.executeOrThrow(GitCommand.local(root, "stash", "list", "--format=" + GitStashParser.FORMAT)));
    }
}
