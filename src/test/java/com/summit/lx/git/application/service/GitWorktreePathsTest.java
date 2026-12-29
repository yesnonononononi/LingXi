package com.summit.lx.git.application.service;

import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.UserConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

@DisplayName("新工作树落点：<worktreePath>/<仓库名>/lx_<仓库名>_HHmm")
class GitWorktreePathsTest {

    private static final Clock AT_22_05_UTC = Clock.fixed(Instant.parse("2026-12-29T22:05:00Z"), ZoneOffset.UTC);

    @Test
    @DisplayName("未配置工作树根目录：落在 ~/.lingxi/worktrees 下的 <仓库名>/lx_<仓库名>_HHmm")
    void defaultsToUserProfileLingxiWorktrees() {
        GitWorktreePaths paths = new GitWorktreePaths(provider(null), AT_22_05_UTC);

        assertEquals(
                Path.of(UserConfig.DEFAULT_GIT_WORKTREE_PATH, "LingXi", "lx_LingXi_22h05").toAbsolutePath().normalize(),
                paths.nextTarget(Path.of("D:/Code/LingXi")));
    }

    @Test
    @DisplayName("配置了 git.worktreePath：落在该目录下，不再用缺省根")
    void configuredRootReplacesDefault() {
        GitWorktreePaths paths = new GitWorktreePaths(provider("D:/wt"), AT_22_05_UTC);

        assertEquals(Path.of("D:/wt/LingXi/lx_LingXi_22h05"), paths.nextTarget(Path.of("D:/Code/LingXi")));
    }

    @Test
    @DisplayName("仓库目录名含空格等非法文件名字符：换成下划线")
    void illegalNameCharsAreReplaced() {
        GitWorktreePaths paths = new GitWorktreePaths(provider("D:/wt"), AT_22_05_UTC);

        assertEquals(Path.of("D:/wt/my_repo/lx_my_repo_22h05"), paths.nextTarget(Path.of("D:/Code/my repo")));
    }

    private static SettingsProvider provider(String worktreePath) {
        return () -> Optional.of(SettingsView.builder().gitWorktreePath(worktreePath).build());
    }
}
