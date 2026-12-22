package com.summit.dp.speech.infrastructure.download;

import com.summit.dp.shared.artifact.ArtifactDownloader;
import com.summit.dp.shared.artifact.ArtifactSpec;
import com.summit.dp.speech.domain.model.SpeechCapability;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 模型与推理运行时的生命周期必须相互独立：下模型不代装运行时，卸运行时不动模型。 */
class LocalSpeechModelManagerTest {

    private static final String MODEL_ID = "whisper-tiny";

    @TempDir
    Path dataDir;

    private final ClasspathSpeechModelCatalog catalog = mock(ClasspathSpeechModelCatalog.class);
    private final ArtifactDownloader downloader = mock(ArtifactDownloader.class);
    private LocalSpeechModelManager manager;

    @BeforeEach
    void setUp() {
        when(catalog.findModel(MODEL_ID)).thenReturn(Optional.of(new SpeechModelManifest.ModelSpec(
                MODEL_ID, MODEL_ID, null, "sherpa-onnx-whisper", SpeechCapability.ASR, 10L, List.of(), Map.of(),
                new ArtifactSpec("https://example.test/model.tar.bz2", null, "sha",
                        List.of("tiny-tokens.txt"), List.of()))));
        when(catalog.runtimeForCurrentPlatform()).thenReturn(Optional.of(new SpeechModelManifest.PlatformRuntimeSpec(
                20L, "bin/sherpa-onnx-offline.exe", "bin/sherpa-onnx-offline-tts.exe",
                new ArtifactSpec("https://example.test/runtime.tar.bz2", null, "sha",
                        List.of("bin/sherpa-onnx-offline.exe"), List.of()))));
        manager = new LocalSpeechModelManager(catalog, downloader, dataDir.toString());
    }

    @AfterEach
    void tearDown() {
        manager.shutdown();
    }

    @Test
    void downloadingAModelNeverPullsTheRuntime() throws Exception {
        manager.startDownload(MODEL_ID, null);

        ArgumentCaptor<ArtifactDownloader.DownloadSpec> spec =
                ArgumentCaptor.forClass(ArtifactDownloader.DownloadSpec.class);
        verify(downloader, timeout(3000)).downloadAndInstall(spec.capture(), any(), any());
        assertEquals(MODEL_ID, spec.getValue().targetId());
        assertFalse(Files.exists(manager.runtimeDir()));
    }

    @Test
    void runtimeIsDownloadedThroughItsOwnEntryPoint() throws Exception {
        manager.startRuntimeDownload();

        ArgumentCaptor<ArtifactDownloader.DownloadSpec> spec =
                ArgumentCaptor.forClass(ArtifactDownloader.DownloadSpec.class);
        verify(downloader, timeout(3000)).downloadAndInstall(spec.capture(), any(), any());
        assertEquals(LocalSpeechModelManager.RUNTIME_DIR_NAME, spec.getValue().targetId());
    }

    @Test
    void startupPruneDropsUnusedFilesFromAnExistingInstall() throws Exception {
        SpeechModelManifest.ModelSpec aishell3 = new SpeechModelManifest.ModelSpec(
                "aishell3", "aishell3", null, "sherpa-onnx-vits", SpeechCapability.TTS, 1L, List.of(), Map.of(),
                new ArtifactSpec("https://example.test/a.tar.bz2", null, "sha",
                        List.of("tokens.txt"), List.of("rule.far")));
        when(catalog.models()).thenReturn(List.of(aishell3));
        Path dir = Files.createDirectories(manager.modelDir("aishell3"));
        Files.writeString(dir.resolve("tokens.txt"), "tokens");
        Files.writeString(dir.resolve("rule.far"), "huge rules");

        manager.cleanupOrphans();

        assertTrue(Files.isRegularFile(dir.resolve("tokens.txt")));
        assertFalse(Files.exists(dir.resolve("rule.far")));
    }

    @Test
    void uninstallingTheRuntimeLeavesInstalledModelsAlone() throws Exception {
        Path modelToken = Files.createDirectories(manager.modelDir(MODEL_ID)).resolve("tiny-tokens.txt");
        Files.writeString(modelToken, "tokens");
        Path runtimeExe = Files.createDirectories(manager.runtimeDir().resolve("bin")).resolve("sherpa-onnx-offline.exe");
        Files.writeString(runtimeExe, "bin");

        manager.uninstallRuntime();

        assertFalse(Files.exists(manager.runtimeDir()));
        assertTrue(Files.isRegularFile(modelToken));
    }
}
