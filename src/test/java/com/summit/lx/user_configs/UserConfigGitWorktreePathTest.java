package com.summit.lx.user_configs;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.model.application.service.ModelService;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.user_configs.application.command.UserConfigCommand;
import com.summit.lx.user_configs.application.service.DefaultSettingsProvider;
import com.summit.lx.user_configs.application.service.impl.UserConfigServiceImpl;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.user_configs.infrastructure.fs.SettingsDirectoryMigrator;
import com.summit.lx.user_configs.infrastructure.repository.UserConfigRepositoryImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@DisplayName("Git 工作树根目录设置项")
class UserConfigGitWorktreePathTest {

    private UserConfigRepository repository;
    private UserConfigServiceImpl service;
    private UserConfig config;

    @BeforeEach
    void setUp() {
        config = UserConfig.defaultConfig();
        repository = mock(UserConfigRepository.class);
        when(repository.findSingleton()).thenReturn(Optional.of(config));
        DefaultSettingsProvider settingsProvider = new DefaultSettingsProvider(repository, "", 10);
        service = new UserConfigServiceImpl(repository, mock(ModelService.class), settingsProvider,
                mock(SettingsDirectoryMigrator.class));
        ReflectionTestUtils.setField(service, "activeDataDir", "/data/current");
    }

    @Test
    @DisplayName("绝对路径落库，设置接口回显该生效值")
    void absolutePathIsPersistedAndEchoed() {
        service.update(command("D:/wt"));

        assertEquals("D:/wt", config.getGitWorktreePath());
        verify(repository).updateById(config);
        assertEquals("D:/wt", service.current().getData().getGitWorktreePath());
    }

    @Test
    @DisplayName("未设置时回显缺省根目录，不让前端猜缺省")
    void unsetPathFallsBackToDefaultRoot() {
        assertEquals(UserConfig.DEFAULT_GIT_WORKTREE_PATH, service.current().getData().getGitWorktreePath());
    }

    @Test
    @DisplayName("相对路径拒绝：不落库、配置保持原值")
    void relativePathIsRejectedWithoutPersisting() {
        assertThrows(ClientException.class, () -> service.update(command("wt/rel")));

        verify(repository, never()).updateById(any());
        assertNull(config.getGitWorktreePath());
    }

    @Test
    @DisplayName("显式空值回到缺省；不传该字段保持原值")
    void explicitBlankResetsAndOmittedKeepsValue() {
        config.changeGitWorktreePath("D:/wt");
        service.update(UserConfigCommand.builder().gitWorktreePath(null).gitWorktreePathPresent(true).build());
        assertNull(config.getGitWorktreePath());

        config.changeGitWorktreePath("D:/wt");
        service.update(UserConfigCommand.builder().build());
        assertEquals("D:/wt", config.getGitWorktreePath());
    }

    @Test
    @DisplayName("settings.json 的 git 分组往返不丢值")
    void settingsJsonRoundTripKeepsWorktreePath(@TempDir Path tempDir) throws Exception {
        Path settingsFile = tempDir.resolve("settings.json");
        UserConfigRepositoryImpl repo = new UserConfigRepositoryImpl(settingsFile.toString());
        UserConfig saved = UserConfig.defaultConfig();
        saved.changeGitWorktreePath("D:/wt");
        repo.save(saved);

        JsonNode gitNode = new ObjectMapper().readTree(Files.readString(settingsFile)).get(0).get("git");
        assertEquals("D:/wt", gitNode.get("worktreePath").asText());
        assertEquals("D:/wt", repo.findSingleton().orElseThrow().getGitWorktreePath());
    }

    private static UserConfigCommand command(String gitWorktreePath) {
        return UserConfigCommand.builder()
                .gitWorktreePath(gitWorktreePath)
                .gitWorktreePathPresent(true)
                .build();
    }
}
