package com.summit.lx.shared.artifact;

import com.summit.lx.shared.exception.ClientException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/** 安装状态机的目标级契约：幂等、失败可重试、取消清临时产物、下载中拒绝卸载。 */
class ArtifactInstallManagerTest {

    private static final String TARGET_ID = "m";

    @TempDir
    Path dataDir;

    private final ArtifactDownloader downloader = mock(ArtifactDownloader.class);
    private ArtifactInstallManager manager;

    @BeforeEach
    void setUp() {
        ArtifactTarget target = target();
        manager = ArtifactInstallManager.builder()
                .downloader(downloader)
                .catalog(() -> List.of(target))
                .rootDir(dataDir)
                .label("test")
                .build();
    }

    @AfterEach
    void tearDown() {
        manager.shutdown();
    }

    @Test
    void installedTargetIsNotDownloadedAgain() throws Exception {
        Path dir = Files.createDirectories(manager.targetDir(TARGET_ID));
        Files.writeString(dir.resolve("tokens.txt"), "tokens");

        manager.start(target(), null);

        verify(downloader, after(200).never()).downloadAndInstall(any(), any(), any());
        assertEquals(InstallStatus.INSTALLED, manager.state(target()).status());
    }

    @Test
    void failureIsReportedAndRetryStartsANewTask() throws Exception {
        doThrow(new IOException("boom")).when(downloader).downloadAndInstall(any(), any(), any());

        manager.start(target(), null);

        awaitTrue(() -> manager.state(target()).status() == InstallStatus.FAILED);
        assertEquals("boom", manager.state(target()).error());
        manager.start(target(), null);
        verify(downloader, timeout(3000).times(2)).downloadAndInstall(any(), any(), any());
    }

    @Test
    void cancelRemovesTaskAndTempArtifacts() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        doAnswer(invocation -> {
            Files.writeString(dataDir.resolve(TARGET_ID + ".part"), "partial");
            entered.countDown();
            new CountDownLatch(1).await();
            return null;
        }).when(downloader).downloadAndInstall(any(), any(), any());

        manager.start(target(), null);
        assertTrue(entered.await(3, TimeUnit.SECONDS));
        manager.cancel(TARGET_ID);

        awaitTrue(() -> !Files.exists(dataDir.resolve(TARGET_ID + ".part")));
        assertEquals(InstallStatus.NOT_INSTALLED, manager.state(target()).status());
    }

    @Test
    void uninstallIsRejectedWhileDownloading() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
            entered.countDown();
            release.await(3, TimeUnit.SECONDS);
            return null;
        }).when(downloader).downloadAndInstall(any(), any(), any());

        manager.start(target(), null);
        assertTrue(entered.await(3, TimeUnit.SECONDS));

        ClientException failure = assertThrows(ClientException.class, () -> manager.uninstall(TARGET_ID, "模型"));
        assertTrue(failure.getMessage().contains("正在下载中"));
        assertEquals(InstallStatus.DOWNLOADING, manager.state(target()).status());
        release.countDown();
    }

    private ArtifactTarget target() {
        ArtifactSpec artifact = new ArtifactSpec(
                "https://example.test/model.tar.bz2", null, "sha", List.of("tokens.txt"), List.of());
        return new ArtifactTarget(TARGET_ID, "模型", artifact, 10L);
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(20L);
        }
        assertTrue(condition.getAsBoolean());
    }
}
