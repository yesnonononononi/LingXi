package com.summit.lx.git.application.service;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.UserConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalTime;
import java.util.regex.Pattern;

/**
 * 新工作树的落点规则：根目录取 Git 设置（缺省 {@code ~/.lingxi/worktrees}），
 * 目标目录为 {@code <根>/<仓库目录名>/lx_<仓库目录名>_HHmm}。
 *
 * <p>落点由后端自己算，不接受调用方指定目录。同一仓库同一分钟两次创建会撞到同一个名字，
 * 由 {@code GitWorktreeService} 报「目标目录已存在」，不静默改名换落点。</p>
 */
@Component
public class GitWorktreePaths {

    /** 仓库目录名里不能做文件名的字符一律换成下划线。 */
    private static final Pattern ILLEGAL_NAME_CHARS = Pattern.compile("[\\\\/:*?\"<>|\\s]");

    private final SettingsProvider settingsProvider;
    private final Clock clock;

    @Autowired
    public GitWorktreePaths(SettingsProvider settingsProvider) {
        this(settingsProvider, Clock.systemDefaultZone());
    }

    GitWorktreePaths(SettingsProvider settingsProvider, Clock clock) {
        this.settingsProvider = settingsProvider;
        this.clock = clock;
    }

    /**
     * 新建工作树的默认落点。
     *
     * @param repositoryRoot 仓库根目录
     * @return 绝对路径 {@code <worktreePath>/<仓库名>/lx_<仓库名>_HHmm}；是否已被占用由调用方判
     */
    public Path nextTarget(Path repositoryRoot) {
        String workspace = workspaceName(repositoryRoot);
        LocalTime now = LocalTime.now(clock);
        String directory = String.format("lx_%s_%02dh%02d", workspace, now.getHour(), now.getMinute());
        return worktreeRoot().resolve(workspace).resolve(directory);
    }

    /** 工作树根目录：设置行的 {@code git.worktreePath}，未设置时取设置提供方给出的缺省。 */
    public Path worktreeRoot() {
        String configured = settingsProvider.current()
                .map(SettingsView::gitWorktreePath)
                .orElse(UserConfig.DEFAULT_GIT_WORKTREE_PATH);
        return Path.of(configured).toAbsolutePath().normalize();
    }

    /** 仓库目录名取仓库根的目录名；盘符根目录这类没有名字的仓库直接明确失败，不编一个名字出来。 */
    private static String workspaceName(Path repositoryRoot) {
        Path name = repositoryRoot.getFileName();
        if (name == null) {
            throw new ClientException("仓库目录没有名字，无法生成工作树落点: " + repositoryRoot);
        }
        return ILLEGAL_NAME_CHARS.matcher(name.toString()).replaceAll("_");
    }
}
