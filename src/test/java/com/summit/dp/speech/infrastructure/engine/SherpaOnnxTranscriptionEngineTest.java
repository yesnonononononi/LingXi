package com.summit.dp.speech.infrastructure.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import com.summit.dp.speech.infrastructure.download.LocalSpeechModelManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 一次性 CLI 的命令行组装与结果解析：参数拼错或解析挑错行都会让识别静默失败。 */
class SherpaOnnxTranscriptionEngineTest {

    private static final Path RUNTIME_EXE = Path.of("runtime", "bin", "sherpa-onnx-offline.exe");
    private static final Path AUDIO = Path.of("workspace", "utterance-1", "audio.wav");
    private static final Path WHISPER_DIR = Path.of("models", "whisper-tiny");
    private static final Path SENSE_VOICE_DIR = Path.of("models", "sense-voice-int8");

    private final LocalSpeechModelManager modelManager = mock(LocalSpeechModelManager.class);
    private final SherpaOnnxTranscriptionEngine engine = new SherpaOnnxTranscriptionEngine(
            mock(ClasspathSpeechModelCatalog.class), modelManager, new ObjectMapper());

    @BeforeEach
    void modelDirs() {
        when(modelManager.modelDir("whisper-tiny")).thenReturn(WHISPER_DIR);
        when(modelManager.modelDir("sense-voice-int8")).thenReturn(SENSE_VOICE_DIR);
    }

    @Test
    void whisperCommandPointsAtModelFilesAndEndsWithTheAudioFile() {
        SpeechModelManifest.ModelSpec model = model("whisper-tiny", "sherpa-onnx-whisper",
                List.of("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt"));

        List<String> cmd = engine.buildCommand(RUNTIME_EXE, model, "en", AUDIO);

        assertEquals(RUNTIME_EXE.toString(), cmd.getFirst());
        assertTrue(cmd.contains("--tokens=" + WHISPER_DIR.resolve("tiny-tokens.txt")));
        assertTrue(cmd.contains("--whisper-encoder=" + WHISPER_DIR.resolve("tiny-encoder.int8.onnx")));
        assertTrue(cmd.contains("--whisper-decoder=" + WHISPER_DIR.resolve("tiny-decoder.int8.onnx")));
        assertTrue(cmd.contains("--whisper-language=en"));
        // 音频文件是位置参数，必须落在最后。
        assertEquals(AUDIO.toString(), cmd.getLast());
    }

    @Test
    void senseVoiceCommandFallsBackToAutoLanguage() {
        SpeechModelManifest.ModelSpec model = model("sense-voice-int8", "sherpa-onnx-sense-voice",
                List.of("model.int8.onnx", "tokens.txt"));

        List<String> cmd = engine.buildCommand(RUNTIME_EXE, model, null, AUDIO);

        assertTrue(cmd.contains("--sense-voice-model=" + SENSE_VOICE_DIR.resolve("model.int8.onnx")));
        assertTrue(cmd.contains("--sense-voice-language=auto"));
        assertEquals(AUDIO.toString(), cmd.getLast());
    }

    @Test
    void transcriptIsTakenFromTheJsonLineAndLogsAreIgnored() {
        String output = String.join(System.lineSeparator(),
                "OfflineRecognizerConfig(model_config=OfflineModelConfig(tokens=\"x\"))",
                "Started",
                "{\"lang\": \"en\", \"text\": \"  hello world  \", \"tokens\":[\" hello\"]}",
                "Elapsed seconds: 0.9 s");

        assertEquals("hello world", SherpaOnnxTranscriptionEngine.parseTranscript(output, new ObjectMapper()));
    }

    @Test
    void orphanWorkspacesFromAnAbnormalExitAreSwept() throws IOException {
        Path root = Files.createTempDirectory("speech-models-");
        Path orphan = Files.createDirectory(root.resolve("utterance-123"));
        Files.writeString(orphan.resolve("audio.wav"), "stale");
        Path installedModel = Files.createDirectory(root.resolve("whisper-tiny"));
        when(modelManager.rootDir()).thenReturn(root);
        try {
            engine.cleanupOrphanWorkspaces();

            assertFalse(Files.exists(orphan));
            assertTrue(Files.isDirectory(installedModel));
        } finally {
            deleteRecursively(root);
        }
    }

    private static SpeechModelManifest.ModelSpec model(String id, String engineType, List<String> requiredFiles) {
        return new SpeechModelManifest.ModelSpec(id, id, null, engineType, 1L, List.of(), Map.of(),
                new SpeechModelManifest.ArtifactSpec("https://example.test/" + id, null, "sha", requiredFiles));
    }

    private static void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
