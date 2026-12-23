package com.summit.lx.speech.infrastructure.engine;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.shared.artifact.ArtifactSpec;
import com.summit.lx.speech.domain.model.SpeechCapability;
import com.summit.lx.speech.domain.model.SpeechModelManifest;
import com.summit.lx.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import com.summit.lx.speech.infrastructure.download.LocalSpeechModelManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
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

/** 一次性 CLI 的命令行组装与结果解析：参数拼错或解析挑错行都会让识别或朗读失败。 */
class SherpaOnnxSpeechEngineTest {

    private static final Path ASR_EXE = Path.of("runtime", "bin", "sherpa-onnx-offline.exe");
    private static final Path TTS_EXE = Path.of("runtime", "bin", "sherpa-onnx-offline-tts.exe");
    private static final Path AUDIO = Path.of("workspace", "utterance-1", "audio.wav");
    private static final Path OUTPUT_WAV = Path.of("workspace", "utterance-1", "speech.wav");
    private static final Path WHISPER_DIR = Path.of("models", "whisper-tiny");
    private static final Path SENSE_VOICE_DIR = Path.of("models", "sense-voice-int8");
    private static final Path MELO_DIR = Path.of("models", "vits-melo-tts-zh_en");

    private final LocalSpeechModelManager modelManager = mock(LocalSpeechModelManager.class);
    private final SherpaOnnxSpeechEngine engine = new SherpaOnnxSpeechEngine(
            mock(ClasspathSpeechModelCatalog.class), modelManager, new ObjectMapper());

    @BeforeEach
    void modelDirs() {
        when(modelManager.modelDir("whisper-tiny")).thenReturn(WHISPER_DIR);
        when(modelManager.modelDir("sense-voice-int8")).thenReturn(SENSE_VOICE_DIR);
        when(modelManager.modelDir("vits-melo-tts-zh_en")).thenReturn(MELO_DIR);
    }

    @Test
    void whisperCommandPointsAtModelFilesAndEndsWithTheAudioFile() {
        SpeechModelManifest.ModelSpec model = model("whisper-tiny", "sherpa-onnx-whisper", SpeechCapability.ASR,
                List.of("tiny-encoder.int8.onnx", "tiny-decoder.int8.onnx", "tiny-tokens.txt"));

        List<String> cmd = engine.buildTranscribeCommand(ASR_EXE, model, "en", AUDIO);

        assertEquals(ASR_EXE.toString(), cmd.getFirst());
        assertTrue(cmd.contains("--tokens=" + WHISPER_DIR.resolve("tiny-tokens.txt")));
        assertTrue(cmd.contains("--whisper-encoder=" + WHISPER_DIR.resolve("tiny-encoder.int8.onnx")));
        assertTrue(cmd.contains("--whisper-decoder=" + WHISPER_DIR.resolve("tiny-decoder.int8.onnx")));
        assertTrue(cmd.contains("--whisper-language=en"));
        assertEquals(AUDIO.toString(), cmd.getLast());
    }

    @Test
    void senseVoiceCommandFallsBackToAutoLanguage() {
        SpeechModelManifest.ModelSpec model = model("sense-voice-int8", "sherpa-onnx-sense-voice", SpeechCapability.ASR,
                List.of("model.int8.onnx", "tokens.txt"));

        List<String> cmd = engine.buildTranscribeCommand(ASR_EXE, model, null, AUDIO);

        assertTrue(cmd.contains("--sense-voice-model=" + SENSE_VOICE_DIR.resolve("model.int8.onnx")));
        assertTrue(cmd.contains("--sense-voice-language=auto"));
        assertEquals(AUDIO.toString(), cmd.getLast());
    }

    @Test
    void vitsSynthesizeCommandPointsAtFp32ModelAndEndsWithText() {
        SpeechModelManifest.ModelSpec model = model("vits-melo-tts-zh_en", "sherpa-onnx-vits", SpeechCapability.TTS,
                List.of("model.onnx", "tokens.txt", "lexicon.txt"));

        List<String> cmd = engine.buildSynthesizeCommand(TTS_EXE, model, "-- 你好世界", OUTPUT_WAV);

        assertEquals(TTS_EXE.toString(), cmd.getFirst());
        assertTrue(cmd.stream().anyMatch(arg -> arg.startsWith("--num-threads=")));
        assertTrue(cmd.contains("--provider=cpu"));
        assertTrue(cmd.contains("--vits-model=" + MELO_DIR.resolve("model.onnx")));
        assertTrue(cmd.contains("--vits-tokens=" + MELO_DIR.resolve("tokens.txt")));
        assertTrue(cmd.contains("--vits-lexicon=" + MELO_DIR.resolve("lexicon.txt")));
        assertTrue(cmd.contains("--output-filename=" + OUTPUT_WAV));
        assertFalse(cmd.stream().anyMatch(arg -> arg.startsWith("--vits-data-dir")));
        assertEquals("--", cmd.get(cmd.size() - 2));
        assertEquals("-- 你好世界", cmd.getLast());
        assertFalse(cmd.stream().anyMatch(arg -> arg.startsWith("--tts-rule-fsts=")));
    }

    @Test
    void vitsSynthesizeCommandAttachesDeclaredRuleFstsInOrderAndSkipsMissing() throws IOException {
        Path modelDir = Files.createTempDirectory("vits-rules-");
        try {
            Files.writeString(modelDir.resolve("number.fst"), "n");
            Files.writeString(modelDir.resolve("date.fst"), "d");
            Files.writeString(modelDir.resolve("phone.fst"), "p");
            when(modelManager.modelDir("vits-melo-tts-zh_en")).thenReturn(modelDir);

            SpeechModelManifest.ModelSpec model = model("vits-melo-tts-zh_en", "sherpa-onnx-vits", SpeechCapability.TTS,
                    List.of("model.onnx", "tokens.txt", "lexicon.txt"),
                    List.of("phone.fst", "date.fst", "number.fst", "new_heteronym.fst"));
            List<String> cmd = engine.buildSynthesizeCommand(TTS_EXE, model, "2026年12月22日", OUTPUT_WAV);

            String expected = String.join(",",
                    modelDir.resolve("phone.fst").toString(),
                    modelDir.resolve("date.fst").toString(),
                    modelDir.resolve("number.fst").toString());
            assertTrue(cmd.contains("--tts-rule-fsts=" + expected));
        } finally {
            deleteRecursively(modelDir);
        }
    }

    @Test
    void vitsSynthesizeCommandIgnoresFstFilesWhenManifestDeclaresNone() throws IOException {
        Path modelDir = Files.createTempDirectory("vits-undeclared-rules-");
        try {
            Files.writeString(modelDir.resolve("rule.fst"), "r");
            Files.writeString(modelDir.resolve("number.fst"), "n");
            when(modelManager.modelDir("vits-icefall-zh-aishell3")).thenReturn(modelDir);

            SpeechModelManifest.ModelSpec model = model("vits-icefall-zh-aishell3", "sherpa-onnx-vits", SpeechCapability.TTS,
                    List.of("model.onnx", "tokens.txt", "lexicon.txt"));
            List<String> cmd = engine.buildSynthesizeCommand(TTS_EXE, model, "2026年12月22日", OUTPUT_WAV);

            assertFalse(cmd.stream().anyMatch(arg -> arg.startsWith("--tts-rule-fsts=")));
        } finally {
            deleteRecursively(modelDir);
        }
    }

    @Test
    void transcriptIsTakenFromTheJsonLineAndLogsAreIgnored() {
        String output = String.join(System.lineSeparator(),
                "OfflineRecognizerConfig(model_config=OfflineModelConfig(tokens=\"x\"))",
                "Started",
                "{\"lang\": \"en\", \"text\": \"  hello world  \", \"tokens\":[\" hello\"]}",
                "Elapsed seconds: 0.9 s");

        assertEquals("hello world", SherpaOnnxSpeechEngine.parseTranscript(output, new ObjectMapper()));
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

    @Test
    void readProcessOutputDecodesNonUtf8BytesWithoutThrowing() throws IOException {
        Path logFile = Files.createTempFile("sherpa-gbk-", ".log");
        try {
            byte[] gbkBytes = "本地语音引擎日志: 中文路径".getBytes(Charset.forName("GBK"));
            Files.write(logFile, gbkBytes);

            String decodedOnWin = SherpaOnnxSpeechEngine.decodeProcessOutput(gbkBytes, true);
            String decodedOnPosix = SherpaOnnxSpeechEngine.decodeProcessOutput(gbkBytes, false);
            String readFromDisk = SherpaOnnxSpeechEngine.readProcessOutput(logFile);

            assertEquals("本地语音引擎日志: 中文路径", decodedOnWin);
            assertFalse(decodedOnPosix.isBlank());
            assertFalse(readFromDisk.isBlank());
        } finally {
            Files.deleteIfExists(logFile);
        }
    }

    @Test
    void readProcessOutputCapsTailBytesToPreventOom() throws IOException {
        Path logFile = Files.createTempFile("sherpa-large-", ".log");
        try {
            String padding = "x".repeat(SherpaOnnxSpeechEngine.MAX_PROCESS_OUTPUT_BYTES + 40 * 1024);
            String tailJson = "{\"text\": \"你好世界\"}\n";
            Files.writeString(logFile, padding + "\n" + tailJson, StandardCharsets.UTF_8);

            String output = SherpaOnnxSpeechEngine.readProcessOutput(logFile);

            assertTrue(output.getBytes(StandardCharsets.UTF_8).length <= SherpaOnnxSpeechEngine.MAX_PROCESS_OUTPUT_BYTES);
            assertEquals("你好世界", SherpaOnnxSpeechEngine.parseTranscript(output, new ObjectMapper()));
        } finally {
            Files.deleteIfExists(logFile);
        }
    }

    private static SpeechModelManifest.ModelSpec model(String id, String engineType, SpeechCapability capability,
                                                       List<String> requiredFiles) {
        return model(id, engineType, capability, requiredFiles, List.of());
    }

    private static SpeechModelManifest.ModelSpec model(String id, String engineType, SpeechCapability capability,
                                                       List<String> requiredFiles, List<String> ruleFsts) {
        return new SpeechModelManifest.ModelSpec(id, id, null, engineType, capability, 1L, List.of(), Map.of(),
                new ArtifactSpec("https://example.test/" + id, null, "sha",
                        requiredFiles, List.of(), ruleFsts));
    }

    private static void deleteRecursively(Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }
}
