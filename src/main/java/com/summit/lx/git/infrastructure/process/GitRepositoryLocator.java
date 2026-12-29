package com.summit.lx.git.infrastructure.process;

import com.summit.lx.shared.exception.ClientException;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;

/**
 * 工作目录与仓库范围的解析：把调用方给的 {@code cwd} 归位成仓库根，并守住路径边界。
 *
 * <p>所有返回给前端的文件路径都是相对仓库根的 POSIX 路径（{@code /} 分隔）；
 * 传入的路径一律归一后校验仍在仓库根内，越界直接拒绝。</p>
 */
@Component
public class GitRepositoryLocator {

    /** git 在「当前目录不在仓库内」时的固定说法（输出固定为英文）。 */
    private static final String NOT_REPOSITORY = "not a git repository";

    private final GitCommandExecutor executor;

    public GitRepositoryLocator(GitCommandExecutor executor) {
        this.executor = executor;
    }

    /**
     * 解析目录所属仓库的根目录。
     *
     * @param cwd 工作区目录
     * @return 仓库根；该目录不是 Git 仓库时返回空
     * @throws ClientException 目录不存在或 Git 不可用
     */
    public Optional<Path> findRoot(Path cwd) {
        GitCommandResult result = executor.execute(GitCommand.local(requireDirectory(cwd), "rev-parse", "--show-toplevel"));
        if (!result.isSuccess()) {
            // 不是仓库时 git 用这句说明拒绝；超时、safe.directory 拒绝等其它失败必须报出来，
            // 否则用户会看到「普通文件夹」而不是真正的错误。
            if (!result.timedOut() && result.output().contains(NOT_REPOSITORY)) {
                return Optional.empty();
            }
            throw new ClientException(result.failureReason());
        }
        // 输出可能夹带 git 的提示行：只认存在的目录行。
        return result.output().lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .map(GitRepositoryLocator::existingDirectory)
                .filter(Optional::isPresent)
                .map(Optional::get)
                .findFirst();
    }

    /**
     * 解析目录所属仓库的根目录，并要求它确实是 Git 仓库。
     *
     * @param cwd 工作区目录
     * @return 仓库根
     * @throws ClientException 不是 Git 仓库时抛出可恢复业务错误
     */
    public Path requireRoot(Path cwd) {
        return findRoot(cwd).orElseThrow(() -> new ClientException("当前目录不是 Git 仓库: " + cwd));
    }

    /**
     * 解析工作树所属的主仓库根目录（经 {@code rev-parse --git-common-dir} 的父目录）。
     *
     * <p>从链接工作树里再建工作树时，用主仓库根而非当前工作树根来生成落点目录名，
     * 避免出现 {@code lx_LingXi_14h30/lx_lx_LingXi_14h30_...} 的套娃目录。</p>
     *
     * @param repoRoot 已由 {@link #requireRoot} 解析出的仓库/工作树根
     * @return 主仓库根目录；若为裸仓或无法反推出父目录则回落 {@code repoRoot}
     */
    public Path mainRoot(Path repoRoot) {
        GitCommandResult result = executor.execute(GitCommand.local(repoRoot, "rev-parse", "--git-common-dir"));
        if (!result.isSuccess()) {
            return repoRoot;
        }
        return result.output().lines()
                .map(String::strip)
                .filter(line -> !line.isEmpty())
                .findFirst()
                .map(raw -> resolveCommonDirMainRoot(repoRoot, raw))
                .orElse(repoRoot);
    }

    /** 把 {@code --git-common-dir} 的输出（相对或绝对路径）还原为主仓库根。 */
    private static Path resolveCommonDirMainRoot(Path repoRoot, String raw) {
        try {
            Path commonDir = repoRoot.resolve(raw).toAbsolutePath().normalize();
            Path parent = commonDir.getParent();
            if (parent != null && Files.isDirectory(parent)
                    && commonDir.getFileName() != null && ".git".equals(commonDir.getFileName().toString())) {
                return parent;
            }
            return repoRoot;
        } catch (InvalidPathException invalid) {
            return repoRoot;
        }
    }

    /**
     * 仓库是否已有提交（空仓库尚未产生 HEAD）。
     *
     * <p>没有 HEAD 时 {@code git diff HEAD}、{@code git restore --staged} 与 {@code git log}
     * 都会失败，调用方据此选另一条命令或直接返回空结果。</p>
     *
     * @param repoRoot 仓库根
     * @return 存在 HEAD 时为真
     */
    public boolean hasHead(Path repoRoot) {
        return executor.execute(GitCommand.local(repoRoot, "rev-parse", "--verify", "HEAD")).isSuccess();
    }

    /**
     * 把调用方给的路径归一到仓库根内，并转成相对仓库根的 POSIX 路径。
     *
     * @param repoRoot 仓库根，由 {@link #requireRoot} 解析得到
     * @param rawPath  调用方传入的路径，可为绝对路径或相对仓库根的路径
     * @return 相对仓库根的 POSIX 路径
     * @throws ClientException 路径为空、指向仓库根本身或越出仓库根
     */
    public static String relativePosix(Path repoRoot, String rawPath) {
        if (rawPath == null || rawPath.isBlank()) {
            throw new ClientException("路径不能为空");
        }
        Path requested;
        try {
            requested = Path.of(rawPath);
        } catch (InvalidPathException failure) {
            throw new ClientException("路径不合法: " + rawPath, failure);
        }
        Path resolved = (requested.isAbsolute() ? requested : repoRoot.resolve(requested)).normalize();
        if (!resolved.startsWith(repoRoot)) {
            throw new ClientException("路径越出仓库范围: " + rawPath);
        }
        if (resolved.equals(repoRoot)) {
            throw new ClientException("路径不能是仓库根目录: " + rawPath);
        }
        return repoRoot.relativize(resolved).toString().replace('\\', '/');
    }

    /**
     * 把请求里的工作区目录转成存在且归一的目录。
     *
     * @param cwd 请求里的目录文本
     * @return 归一后的绝对路径
     * @throws ClientException 目录为空、不存在或不是目录
     */
    public static Path directoryOf(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            throw new ClientException("缺少工作区目录");
        }
        try {
            return requireDirectory(Path.of(cwd));
        } catch (InvalidPathException failure) {
            throw new ClientException("工作区目录不合法: " + cwd, failure);
        }
    }

    /** 把一行 git 输出当成目录路径读；不是路径或不存在的目录返回空。 */
    private static Optional<Path> existingDirectory(String line) {
        try {
            Path path = Path.of(line);
            return Files.isDirectory(path) ? Optional.of(path) : Optional.empty();
        } catch (InvalidPathException notAPath) {
            return Optional.empty();
        }
    }

    /**
     * 校验目录存在且确实是目录，返回归一后的绝对路径。
     *
     * @param directory 调用方传入的目录
     * @return 归一后的绝对路径
     * @throws ClientException 目录为空、不存在或不是目录
     */
    public static Path requireDirectory(Path directory) {
        if (directory == null) {
            throw new ClientException("缺少工作区目录");
        }
        Path normalized = directory.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalized)) {
            throw new ClientException("目录不存在: " + directory);
        }
        return normalized;
    }
}
