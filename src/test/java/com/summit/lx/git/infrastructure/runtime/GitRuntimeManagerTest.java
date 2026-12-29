package com.summit.lx.git.infrastructure.runtime;

import com.summit.lx.git.domain.model.GitRuntimeManifest;
import com.summit.lx.git.infrastructure.catalog.ClasspathGitRuntimeCatalog;
import com.summit.lx.shared.artifact.ArtifactDownloader;
import com.summit.lx.shared.artifact.ArtifactSpec;
import com.summit.lx.shared.artifact.InstallStatus;
import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Git 运行时套件挂在共享安装状态机上：下载落盘位置、已装判定、平台缺失拒绝。 */
class GitRuntimeManagerTest {

    @TempDir
    Path dataDir;

    private final ClasspathGitRuntimeCatalog catalog = mock(ClasspathGitRuntimeCatalog.class);
    private final ArtifactDownloader downloader = mock(ArtifactDownloader.class);
    private GitRuntimeManager manager;

    @BeforeEach
    void setUp() {
        when(catalog.currentPlatformId()).thenReturn("win-x64");
        when(catalog.runtimeForCurrentPlatform()).thenReturn(Optional.of(new GitRuntimeManifest.PlatformSpec(
                30L, new ArtifactSpec("https://example.test/git.zip", null, "sha",
                List.of("cmd/git.exe"), List.of()))));
        manager = new GitRuntimeManager(catalog, downloader, dataDir.toString());
    }

    @AfterEach
    void tearDown() {
        manager.shutdown();
    }

    @Test
    void startDownloadGoesThroughSharedManagerIntoGitRuntimeRoot() throws Exception {
        manager.startDownload();

        ArgumentCaptor<ArtifactDownloader.DownloadSpec> spec =
                ArgumentCaptor.forClass(ArtifactDownloader.DownloadSpec.class);
        verify(downloader, timeout(3000)).downloadAndInstall(spec.capture(), any(), any());
        assertEquals(GitRuntimeManager.RUNTIME_DIR_NAME, spec.getValue().targetId());
        assertEquals(dataDir.resolve("git-runtime"), spec.getValue().rootDir());
    }

    @Test
    void installedSuiteIsRecognisedFromDiskAndRemovedByUninstall() throws Exception {
        Path gitExe = Files.createDirectories(manager.runtimeDir().resolve("cmd")).resolve("git.exe");
        Files.writeString(gitExe, "bin");
        assertEquals(InstallStatus.INSTALLED, manager.state().status());

        manager.uninstall();

        assertFalse(Files.exists(manager.runtimeDir()));
        assertEquals(InstallStatus.NOT_INSTALLED, manager.state().status());
    }

    @Test
    void missingPlatformEntryRejectsDownload() {
        when(catalog.runtimeForCurrentPlatform()).thenReturn(Optional.empty());

        ClientException failure = assertThrows(ClientException.class, () -> manager.startDownload());

        assertTrue(failure.getMessage().contains("当前平台暂未提供 Git 运行时"));
        assertEquals(InstallStatus.NOT_INSTALLED, manager.state().status());
    }
}
