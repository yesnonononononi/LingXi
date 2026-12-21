package com.summit.dp.speech.infrastructure.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.speech.application.service.LocalSpeechEngine;
import com.summit.dp.speech.domain.model.SpeechCapability;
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
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * 基于 {@code sherpa-onnx} 一次性 CLI 的本地离线语音引擎（识别与朗读共用）。
 *
 * <p>识别调用 {@code sherpa-onnx-offline}，朗读调用 {@code sherpa-onnx-offline-tts}：
 * 每次请求冷加载模型、跑完即退，不占端口也不留常驻进程。</p>
 *
 * <p>任务目录 {@code speech-models/utterance-*} 由每次调用自建并在 {@code finally} 内清理：
 * 里面存放本次输入/输出音频与进程日志，进程输出重定向到文件，避免管道写满导致子进程阻塞。</p>
 */
@Component
@Slf4j
public class SherpaOnnxSpeechEngine implements LocalSpeechEngine {

    private static final String ENGINE_SENSE_VOICE = "sherpa-onnx-sense-voice";
    private static final String ENGINE_WHISPER = "sherpa-onnx-whisper";
    private static final String ENGINE_VITS = "sherpa-onnx-vits";
    private static final Set<String> SENSE_VOICE_LANGUAGES = Set.of("auto", "zh", "en", "ja", "ko", "yue");

    /** 单次推理进程预算：冷加载 + 推理，须小于前端 180 秒的请求超时。 */
    private static final long RUN_TIMEOUT_SECONDS = 150L;
    /** 失败时回传给用户看的输出尾部行数。 */
    private static final int MAX_LOG_TAIL_LINES = 5;
    /** 单次推理的临时工作目录名前缀。 */
    private static final String WORKSPACE_PREFIX = "utterance-";

    private final ClasspathSpeechModelCatalog catalog;
    private final LocalSpeechModelManager modelManager;
    private final ObjectMapper objectMapper;

    public SherpaOnnxSpeechEngine(ClasspathSpeechModelCatalog catalog,
                                  LocalSpeechModelManager modelManager,
                                  ObjectMapper objectMapper) {
        this.catalog = catalog;
        this.modelManager = modelManager;
        this.objectMapper = objectMapper;
    }

    /** 应用启动时清理上次异常退出遗留的工作目录。 */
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
            log.warn("清理本地语音残留工作目录失败: dir={}, reason={}", rootDir, failure.getMessage());
        }
    }

    @Override
    public String transcribe(byte[] wavBytes, String modelId, String language) {
        SpeechModelManifest.ModelSpec model = requireInstalledModel(modelId, SpeechCapability.ASR, "本地语音识别");
        String normalizedLang = normalizeLanguage(language);
        if (model.isLanguageUnsupported(normalizedLang)) {
            throw new ClientException("当前模型「" + model.name() + "」不支持所选识别语言: " + normalizedLang);
        }
        String effectiveLang = resolveEffectiveLanguage(model, normalizedLang);
        WavPcmValidator.validate(wavBytes);

        return withWorkspace("本地语音识别", workspace -> {
            Path audioFile = workspace.resolve("audio.wav");
            Path outputFile = workspace.resolve("run.log");
            Files.write(audioFile, wavBytes);
            Path executable = resolveExecutable(SpeechModelManifest.PlatformRuntimeSpec::executable);
            List<String> command = buildTranscribeCommand(executable, model, effectiveLang, audioFile);
            CliRunResult result = runProcess(modelManager.runtimeDir(), command, outputFile, "本地语音识别");
            if (result.exitCode() != 0) {
                throw new ClientException("本地语音识别失败: " + tailLines(result.output(), model.id()));
            }
            return parseTranscript(result.output(), objectMapper);
        });
    }

    @Override
    public byte[] synthesize(String text, String modelId) {
        if (text == null || text.isBlank()) {
            throw new ClientException("没有可朗读的正文");
        }
        SpeechModelManifest.ModelSpec model = requireInstalledModel(modelId, SpeechCapability.TTS, "本地语音朗读");

        return withWorkspace("本地语音朗读", workspace -> {
            Path outputWav = workspace.resolve("speech.wav");
            Path outputLog = workspace.resolve("run.log");
            Path executable = resolveExecutable(SpeechModelManifest.PlatformRuntimeSpec::synthesisExecutable);
            List<String> command = buildSynthesizeCommand(executable, model, text, outputWav);
            CliRunResult result = runProcess(modelManager.runtimeDir(), command, outputLog, "本地语音朗读");
            if (result.exitCode() != 0) {
                throw new ClientException("本地语音朗读失败: " + tailLines(result.output(), model.id()));
            }
            if (!Files.isRegularFile(outputWav) || Files.size(outputWav) == 0L) {
                throw new ClientException("本地语音朗读未产出音频文件: " + tailLines(result.output(), model.id()));
            }
            return Files.readAllBytes(outputWav);
        });
    }

    @Override
    public boolean isModelInstalled(String modelId) {
        return modelManager.isModelInstalled(modelId);
    }

    @Override
    public boolean isRuntimeInstalled() {
        return modelManager.isRuntimeInstalled();
    }

    private SpeechModelManifest.ModelSpec requireInstalledModel(String modelId,
                                                                SpeechCapability expectedCapability,
                                                                String actionLabel) {
        SpeechModelManifest.ModelSpec model = catalog.findModel(modelId)
                .orElseThrow(() -> new ClientException("未找到本地语音模型: " + modelId + "，请前往「其它模型配置」重新选择"));
        if (model.capability() != expectedCapability) {
            throw new ClientException("当前模型「" + model.name() + "」不适用于" + actionLabel);
        }
        if (!isRuntimeInstalled()) {
            throw new ClientException("本地语音推理运行时尚未安装，请先在「其它模型配置」中安装运行时");
        }
        if (!isModelInstalled(modelId)) {
            throw new ClientException("本地语音模型尚未安装，请先在「其它模型配置」中下载");
        }
        return model;
    }

    private <T> T withWorkspace(String actionLabel, WorkspaceTask<T> task) {
        Path workspace = null;
        try {
            workspace = Files.createTempDirectory(modelManager.rootDir(), WORKSPACE_PREFIX);
            return task.run(workspace);
        } catch (IOException failure) {
            throw new ClientException(actionLabel + "失败: " + failure.getMessage(), failure);
        } finally {
            deleteWorkspace(workspace);
        }
    }

    private Path resolveExecutable(Function<SpeechModelManifest.PlatformRuntimeSpec, String> selector) {
        SpeechModelManifest.PlatformRuntimeSpec runtimeSpec = catalog.runtimeForCurrentPlatform()
                .orElseThrow(() -> new ClientException("当前平台暂未提供本地推理运行时: " + catalog.currentPlatformId()));
        String relativePath = selector.apply(runtimeSpec);
        if (relativePath == null || relativePath.isBlank()) {
            throw new ClientException("当前平台运行时清单缺少可执行文件配置，请更新后重试");
        }
        Path runtimeDir = modelManager.runtimeDir();
        Path executable = runtimeDir.resolve(relativePath).normalize();
        if (!Files.isRegularFile(executable)) {
            throw new ClientException("本地推理运行时可执行文件缺失，请重新安装运行时");
        }
        if (!SpeechPlatform.isWindows()) {
            executable.toFile().setExecutable(true, false);
        }
        return executable;
    }

    private CliRunResult runProcess(Path runtimeDir, List<String> command, Path outputFile,
                                    String actionLabel) throws IOException {
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(runtimeDir.toFile())
                .redirectErrorStream(true)
                .redirectOutput(outputFile.toFile());
        configureLibraryPath(builder, runtimeDir.resolve("lib"));
        Process process;
        try {
            process = builder.start();
        } catch (IOException failure) {
            throw new ClientException("启动本地语音推理进程失败: " + failure.getMessage(), failure);
        }
        int exitCode = awaitExit(process, actionLabel);
        String output = Files.exists(outputFile)
                ? Files.readString(outputFile, StandardCharsets.UTF_8) : "";
        return new CliRunResult(exitCode, output);
    }

    private int awaitExit(Process process, String actionLabel) {
        try {
            if (process.waitFor(RUN_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                return process.exitValue();
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
            throw new ClientException(actionLabel + "被中断，请重试", interrupted);
        }
        process.destroyForcibly();
        throw new ClientException(actionLabel + "超时（超过 " + RUN_TIMEOUT_SECONDS + " 秒），请缩短内容后重试");
    }

    List<String> buildTranscribeCommand(Path executable, SpeechModelManifest.ModelSpec model,
                                        String effectiveLang, Path audioFile) {
        List<String> cmd = baseCommand(executable);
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

    List<String> buildSynthesizeCommand(Path executable, SpeechModelManifest.ModelSpec model,
                                        String text, Path outputWav) {
        List<String> cmd = baseCommand(executable);
        Path modelDir = modelManager.modelDir(model.id());
        if (ENGINE_VITS.equals(model.engineType())) {
            // 仅使用 fp32 model.onnx，避免 int8 在 v2.0.4 win-x64 下崩溃。
            cmd.add("--vits-model=" + modelDir.resolve("model.onnx"));
            cmd.add("--vits-tokens=" + modelDir.resolve("tokens.txt"));
            cmd.add("--vits-lexicon=" + modelDir.resolve("lexicon.txt"));
        } else {
            throw new ClientException("不支持的本地朗读引擎类型: " + model.engineType());
        }
        cmd.add("--output-filename=" + outputWav);
        // 用 -- 终止选项解析，避免以 -- 开头的回复正文被 CLI 误判为非法参数。
        cmd.add("--");
        cmd.add(text);
        return cmd;
    }

    private static List<String> baseCommand(Path executable) {
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        List<String> cmd = new ArrayList<>();
        cmd.add(executable.toString());
        cmd.add("--num-threads=" + threads);
        cmd.add("--provider=cpu");
        return cmd;
    }

    /** 结果在 stdout 的最后一行 JSON 里（其余行是模型日志），按 text 字段取舍。 */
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
            log.warn("清理本地语音临时目录失败: path={}, reason={}", workspace, failure.getMessage());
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

    private record CliRunResult(int exitCode, String output) {
    }

    @FunctionalInterface
    private interface WorkspaceTask<T> {
        T run(Path workspace) throws IOException;
    }
}
