package com.summit.lx.git.application.service;

import com.summit.lx.git.application.vo.GitLogPageVO;
import com.summit.lx.git.domain.model.GitCommitDetail;
import com.summit.lx.git.domain.model.GitDiff;
import com.summit.lx.git.domain.model.GitLogEntry;
import com.summit.lx.git.domain.model.GitRefNames;
import com.summit.lx.git.infrastructure.parse.GitCommitDetailParser;
import com.summit.lx.git.infrastructure.parse.GitDiffParser;
import com.summit.lx.git.infrastructure.parse.GitLogParser;
import com.summit.lx.git.infrastructure.process.GitCommand;
import com.summit.lx.git.infrastructure.process.GitCommandExecutor;
import com.summit.lx.git.infrastructure.process.GitCommandResult;
import com.summit.lx.git.infrastructure.process.GitRepositoryLocator;
import com.summit.lx.shared.exception.ClientException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 提交历史：分页列表、单次提交详情与其文件差异。
 */
@Service
@RequiredArgsConstructor
public class GitLogService {

    private static final int DEFAULT_LIMIT = 30;
    private static final int MAX_LIMIT = 100;
    /** 提交差异不是工作区范围，scope 固定为该值。 */
    private static final String COMMIT_SCOPE = "commit";

    private final GitCommandExecutor executor;
    private final GitRepositoryLocator locator;

    /**
     * 读取提交历史。
     *
     * @param cwd      工作区目录
     * @param limit    返回条数，默认 30，上限 100
     * @param skip     跳过条数，默认 0
     * @param filePath 只看该文件的提交；可为空
     * @param ref      从该引用起回溯；为空时用当前分支
     * @return 分页结果
     */
    public GitLogPageVO log(String cwd, Integer limit, Integer skip, String filePath, String ref) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        if (!locator.hasHead(root)) {
            return new GitLogPageVO(List.of(), false);
        }
        int size = limit == null ? DEFAULT_LIMIT : Math.min(MAX_LIMIT, Math.max(1, limit));
        int offset = skip == null ? 0 : Math.max(0, skip);
        List<String> args = new ArrayList<>(List.of("log", "-n", String.valueOf(size + 1), "--skip=" + offset,
                "--format=" + GitLogParser.FORMAT));
        if (ref != null && !ref.isBlank()) {
            args.add(GitRefNames.requireRef(ref));
        }
        if (filePath != null && !filePath.isBlank()) {
            args.add("--");
            args.add(GitRepositoryLocator.relativePosix(root, filePath));
        }
        List<GitLogEntry> items = GitLogParser.parse(
                executor.executeOrThrow(GitCommand.local(root, args.toArray(String[]::new))));
        boolean hasMore = items.size() > size;
        return new GitLogPageVO(hasMore ? List.copyOf(items.subList(0, size)) : items, hasMore);
    }

    /**
     * 读取单次提交详情。
     *
     * @param cwd 工作区目录
     * @param sha 提交号
     * @return 提交元信息与变更文件清单
     */
    public GitCommitDetail detail(String cwd, String sha) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        String commit = GitRefNames.requireCommit(sha);
        String header = executor.executeOrThrow(GitCommand.local(root, "show", "--no-patch",
                "--format=" + GitCommitDetailParser.HEADER_FORMAT, commit));
        String numstat = executor.executeOrThrow(GitCommand.local(root, "show", "--numstat", "--format=", "-z", commit));
        String nameStatus = executor.executeOrThrow(
                GitCommand.local(root, "show", "--name-status", "--format=", "-z", commit));
        return GitCommitDetailParser.parse(header, numstat, nameStatus);
    }

    /**
     * 读取某次提交中单个文件的补丁。
     *
     * @param cwd      工作区目录
     * @param sha      提交号
     * @param filePath 相对仓库根的路径
     * @return 该文件在该提交里的差异
     */
    public GitDiff commitDiff(String cwd, String sha, String filePath) {
        Path root = locator.requireRoot(GitRepositoryLocator.directoryOf(cwd));
        String commit = GitRefNames.requireCommit(sha);
        String path = GitRepositoryLocator.relativePosix(root, filePath);
        GitCommandResult result = executor.execute(
                GitCommand.local(root, "show", commit, "--format=", "--", path));
        if (!result.isSuccess()) {
            throw new ClientException(result.failureReason());
        }
        String patch = result.output();
        GitDiffParser.PatchStats stats = GitDiffParser.count(patch);
        return new GitDiff(path, COMMIT_SCOPE, GitDiffParser.isBinary(patch), result.truncated(),
                stats.additions(), stats.deletions(), patch);
    }
}
