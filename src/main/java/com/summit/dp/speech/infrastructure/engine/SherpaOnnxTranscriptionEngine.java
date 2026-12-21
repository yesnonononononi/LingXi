package com.summit.dp.speech.infrastructure.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.speech.application.service.LocalTranscriptionEngine;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.domain.model.SpeechPlatform;
import com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import com.summit.dp.speech.infrastructure.download.LocalSpeechModelManager;
import com.summit.dp.speech.infrastructure.download.SpeechArtifactDownloader;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 基于 {@code sherpa-onnx-offline} 一次性 CLI 的本地离线识别引擎。
 *
 * <p>官方预编译包里只有一次性 CLI 与常驻 websocket 服务两种形态：websocket 服务没有
 * bind 参数、只能监听所有网卡，会把一个无鉴权的识别端口暴露到局域网，因此这里选一次性 CLI ——
 * 每次请求冷加载模型、跑完即退，不占端口也不留进程。冷加载耗时可忽略（whisper-tiny 实测约 1 秒）。</p>
 *
 * <p>任务目录 {@code speech-models/utterance-*} 由 {@link #transcribe} 自建、finally 内清理：
 * 里面放本次的 WAV 与进程输出，进程输出重定向到文件，避免管道写满导致子进程卡死。</p>
 */
@Component
@Slf4j
public class SherpaOnnxTranscriptionEngine implements LocalTranscriptionEngine {

    private static final String ENGINE_SENSE_VOICE = "sherpa-onnx-sense-voice";
    private static final String ENGINE_WHISPER = "sherpa-onnx-whisper";
    private static final Set<String> SENSE_VOICE_LANGUAGES = Set.of("auto", "zh", "en", "ja", "ko", "yue");

    /** 一次识别的进程预算：冷加载 + 长录音推理，须小于前端 180 秒的请求超时。 */
    private static final long RUN_TIMEOUT_SECONDS = 150L;
    /** 失败时回传给用户看的输出尾部行数。 */
    private static final int MAX_LOG_TAIL_LINES = 5;
    /** 单次识别的临时工作目录名前缀。 */
    private static final String WORKSPACE_PREFIX = "utterance-";

    private final ClasspathSpeechModelCatalog catalog;
    private final LocalSpeechModelManager modelManager;
    private final ObjectMapper objectMapper;

    public SherpaOnnxTranscriptionEngine(ClasspathSpeechModelCatalog catalog,
                                         LocalSpeechModelManager modelManager,
                                         ObjectMapper objectMapper) {
        this.catalog = catalog;
        this.modelManager = modelManager;
        this.objectMapper = objectMapper;
    }

    /** 应用启动时清理上次异常退出遗留的工作目录（内含当时那次录音的 WAV）。 */
    @PostConstruct
    void cleanupOrphanWorkspaces() {
        Path rootDir = modelManager.rootDir();
        if (!Files.isDirectory(rootDir)) {
            return;
        }
        try (Stream<Path> children = Files.list(rootDir)) {
            for (Path child : children.toList()) {
                if (child.getFileName().toString().startsWith(WORKSPACE_PREFIX)) {
                    deleteWorkspace(child);
                }
            }
        } catch (IOException failure) {
            log.warn("清理本地语音识别残留工作目录失败: dir={}, reason={}", rootDir, failure.getMessage());
        }
    }

    @Override
    public String transcribe(byte[] wavBytes, String modelId, String language) {
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId)
                .orElseThrow(() -> new ClientException("未找到本地语音模型: " + modelId + "，请前往「其它模型配置」重新选择"));
        String normalizedLang = normalizeLanguage(language);
        if (model.isLanguageUnsupported(normalizedLang)) {
            throw new ClientException("当前模型「" + model.name() + "」不支持所选识别语言: " + normalizedLang);
        }
        String effectiveLang = resolveEffectiveLanguage(model, normalizedLang);
        if (!isRuntimeInstalled()) {
            throw new ClientException("本地语音推理运行时尚未安装，请先在「其它模型配置」中安装运行时");
        }
        if (!isModelInstalled(modelId)) {
            throw new ClientException("本地语音模型尚未安装，请先在「其它模型配置」中下载");
        }
        WavPcmValidator.validate(wavBytes);

        Path workspace = null;
        try {
            workspace = Files.createTempDirectory(modelManager.rootDir(), WORKSPACE_PREFIX);
            Path audioFile = workspace.resolve("audio.wav");
            Path outputFile = workspace.resolve("run.log");
            Files.write(audioFile, wavBytes);
            Process process = startProcess(model, effectiveLang, audioFile, outputFile);
            int exitCode = awaitExit(process);
            String output = Files.exists(outputFile)
                    ? Files.readString(outputFile, StandardCharsets.UTF_8) : "";
            if (exitCode != 0) {
                throw new ClientException("本地语音识别失败: " + tailLines(output, model.id()));
            }
            return parseTranscript(output, objectMapper);
        } catch (IOException failure) {
            throw new ClientException("本地语音识别失败: " + failure.getMessage(), failure);
        } finally {
            deleteWorkspace(workspace);
        }
    }

    @Override
    public boolean isModelInstalled(String modelId) {
        return modelManager.isModelInstalled(modelId);
    }

    @Override
    public boolean isRuntimeInstalled() {
        return modelManager.isRuntimeInstalled();
    }

    private Process startProcess(SpeechModelManifest.ModelSpec model, String effectiveLang,
                                 Path audioFile, Path outputFile) throws IOException {
        SpeechModelManifest.PlatformRuntimeSpec runtimeSpec = catalog.runtimeForCurrentPlatform()
                .orElseThrow(() -> new ClientException("当前平台暂未提供本地推理运行时: " + catalog.currentPlatformId()));
        Path runtimeDir = modelManager.runtimeDir();
        Path executable = runtimeDir.resolve(runtimeSpec.executable()).normalize();
        if (!Files.isRegularFile(executable)) {
            throw new ClientException("本地推理运行时可执行文件缺失，请重新下载模型");
        }
        if (!SpeechPlatform.isWindows()) {
            executable.toFile().setExecutable(true, false);
        }
        ProcessBuilder builder = new ProcessBuilder(buildCommand(executable, model, effectiveLang, audioFile))
                .directory(runtimeDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(outputFile.toFile());
        configureLibraryPath(builder, runtimeDir.resolve("lib"));
        try {
            return builder.start();
        } catch (IOException failure) {
            throw new ClientException("启动本地语音推理进程失败: " + failure.getMessage(), failure);
        }
    }

    private int awaitExit(Process process) {
        try {
            if (process.waitFor(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return process.exitValue();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new ClientException("本地语音识别被中断，请重试", interrupted);
        }
        process.destroyForcibly();
        throw new ClientException("本地语音识别超时（超过 " + RUN_TIMEOUT_SECONDS + " 秒），请缩短录音后重试");
    }

    List<String> buildCommand(Path executable, SpeechModelManifest.ModelSpec model,
                                      String effectiveLang, Path audioFile) {
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        List<String> cmd = new ArrayList<>();
        cmd.add(executable.toString());
        cmd.add("--num-threads=" + threads);
        cmd.add("--provider=cpu");

        Path modelDir = modelManager.modelDir(model.id());
        if (ENGINE_SENSE_VOICE.equals(model.engineType())) {
            cmd.add("--tokens=" + modelDir.resolve("tokens.txt"));
            cmd.add("--sense-voice-model=" + modelDir.resolve("model.int8.onnx"));
            cmd.add("--sense-voice-use-itn=true");
            cmd.add("--sense-voice-language=" + (effectiveLang == null ? "auto" : effectiveLang));
        } else if (ENGINE_WHISPER.equals(model.engineType())) {
            List<String> files = model.artifacts().requiredFiles();
            String encoder = findRequiredBySuffix(files, "-encoder.int8.onnx");
            String decoder = findRequiredBySuffix(files, "-decoder.int8.onnx");
            String tokens = findRequiredBySuffix(files, "-tokens.txt");
            cmd.add("--tokens=" + modelDir.resolve(tokens));
            cmd.add("--whisper-encoder=" + modelDir.resolve(encoder));
            cmd.add("--whisper-decoder=" + modelDir.resolve(decoder));
            cmd.add("--whisper-task=transcribe");
            if (effectiveLang != null) {
                cmd.add("--whisper-language=" + effectiveLang);
            }
        } else {
            throw new ClientException("不支持的本地语音引擎类型: " + model.engineType());
        }
        cmd.add(audioFile.toString());
        return cmd;
    }

    /** 结果在 stdout 的最后一行 JSON 里（实测整份 stdout 只有这一行）；其余行是模型日志，按 text 字段取舍。 */
    static String parseTranscript(String output, ObjectMapper objectMapper) {
        String transcript = "";
        for (String line : output.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("{")) {
                continue;
            }
            try {
                JsonNode text = objectMapper.readTree(trimmed).get("text");
                if (text != null && !text.isNull()) {
                    transcript = text.asText("").strip();
                }
            } catch (JsonProcessingException notAResult) {
                // 日志里也会出现花括号，认不出的行当日志跳过。
            }
        }
        return transcript;
    }

    private String tailLines(String output, String modelId) {
        String[] lines = output.split("\\R");
        int from = Math.max(0, lines.length - MAX_LOG_TAIL_LINES);
        String tail = String.join(" | ", List.of(lines).subList(from, lines.length)).strip();
        return tail.isBlank() ? "推理进程没有输出（modelId=" + modelId + "）" : tail;
    }

    private void deleteWorkspace(Path workspace) {
        if (workspace == null) {
            return;
        }
        try {
            SpeechArtifactDownloader.deleteRecursively(workspace);
        } catch (IOException failure) {
            log.warn("清理本地语音识别临时目录失败: path={}, reason={}", workspace, failure.getMessage());
        }
    }

    private static void configureLibraryPath(ProcessBuilder builder, Path libDir) {
        if (!Files.isDirectory(libDir)) {
            return;
        }
        String libPath = libDir.toAbsolutePath().normalize().toString();
        if (SpeechPlatform.isMac()) {
            builder.environment().merge("DYLD_LIBRARY_PATH", libPath, (oldVal, newVal) -> newVal + ":" + oldVal);
        } else if (SpeechPlatform.isLinux()) {
            builder.environment().merge("LD_LIBRARY_PATH", libPath, (oldVal, newVal) -> newVal + ":" + oldVal);
        }
    }

    private static String normalizeLanguage(String raw) {
        if (raw == null || raw.isBlank() || "auto".equalsIgnoreCase(raw.trim())) {
            return null;
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static String resolveEffectiveLanguage(SpeechModelManifest.ModelSpec model, String normalizedLang) {
        if (ENGINE_SENSE_VOICE.equals(model.engineType())) {
            String lang = normalizedLang == null ? "auto" : normalizedLang;
            if (!SENSE_VOICE_LANGUAGES.contains(lang)) {
                throw new ClientException("SenseVoice 不支持的识别语言: " + lang);
            }
            return lang;
        }
        if (normalizedLang == null) {
            return null;
        }
        return "yue".equals(normalizedLang) ? "zh" : normalizedLang;
    }

    private static String findRequiredBySuffix(List<String> files, String suffix) {
        return files.stream()
                .filter(name -> name.endsWith(suffix))
                .findFirst()
                .orElseThrow(() -> new ClientException("模型清单缺少必需文件: *" + suffix));
    }
}
