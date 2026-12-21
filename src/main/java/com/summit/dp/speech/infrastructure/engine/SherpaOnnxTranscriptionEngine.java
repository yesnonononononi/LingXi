package com.summit.dp.speech.infrastructure.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.dp.shared.event.TranscriptionConfigChangedEvent;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.model.TranscriptionMode;
import com.summit.dp.speech.application.service.LocalTranscriptionEngine;
import com.summit.dp.speech.domain.model.SpeechModelManifest;
import com.summit.dp.speech.domain.model.SpeechPlatform;
import com.summit.dp.speech.infrastructure.catalog.ClasspathSpeechModelCatalog;
import com.summit.dp.speech.infrastructure.download.LocalSpeechModelManager;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 基于 {@code sherpa-onnx-offline-websocket-server} 的常驻离线识别引擎。
 *
 * <p>官方预编译包中的 {@code sherpa-onnx-offline} 为一次性 CLI，每次调用都会冷加载模型；
 * 这里拉起官方常驻离线服务进程并通过 JDK 21 内置 WebSocket 收发音频帧与 JSON 识别结果，
 * 避免重复加载数百 MB 模型且不引入任何额外运行时依赖。</p>
 *
 * <p><b>常驻子进程生命周期</b>：
 * <ul>
 *   <li>置位：首个本地识别请求在 {@link #workerLock} 下拉起并写入 {@link #activeWorker}；</li>
 *   <li>清除①：空闲超过 5 分钟由 {@link #idleEvictor} 优雅关闭；</li>
 *   <li>清除②：监听 {@link TranscriptionConfigChangedEvent}，模式离开 LOCAL 或模型/语言变化时关闭；</li>
 *   <li>清除③：删除模型前由 {@link #stopIfModel(String)} 同步关闭并等待退出；</li>
 *   <li>清除④：Spring {@link #shutdown()} 关闭调度器、优雅退出子进程并注销 JVM 关闭钩子；</li>
 *   <li>清除⑤：JVM 关闭钩子兜底 {@code destroyForcibly()}，避免异常退出留下孤儿进程。</li>
 * </ul></p>
 */
@Component
@Slf4j
public class SherpaOnnxTranscriptionEngine implements LocalTranscriptionEngine {

    private static final String ENGINE_SENSE_VOICE = "sherpa-onnx-sense-voice";
    private static final String ENGINE_WHISPER = "sherpa-onnx-whisper";
    private static final Set<String> SENSE_VOICE_LANGUAGES = Set.of("auto", "zh", "en", "ja", "ko", "yue");

    private static final long IDLE_TIMEOUT_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final long EVICT_INTERVAL_SECONDS = 30L;
    private static final long STARTUP_TIMEOUT_MS = 30_000L;
    private static final long REQUEST_TIMEOUT_SECONDS = 120L;
    private static final long GRACEFUL_WAIT_SECONDS = 3L;
    private static final long FORCE_WAIT_SECONDS = 2L;
    private static final int WS_CHUNK_BYTES = 64 * 1024;
    private static final int MAX_LOG_TAIL = 16;

    private final ClasspathSpeechModelCatalog catalog;
    private final LocalSpeechModelManager modelManager;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    private final ReentrantLock workerLock = new ReentrantLock();
    private final ScheduledExecutorService idleEvictor = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().name("sherpa-onnx-evictor").factory());
    private final Thread shutdownHook;
    private volatile ActiveWorker activeWorker;

    private static final class ActiveWorker {
        final String modelId;
        final String effectiveLanguage;
        final int port;
        final Process process;
        volatile long lastUsedNanos = System.nanoTime();

        ActiveWorker(String modelId, String effectiveLanguage, int port, Process process) {
            this.modelId = modelId;
            this.effectiveLanguage = effectiveLanguage;
            this.port = port;
            this.process = process;
        }

        boolean matches(String modelId, String effectiveLanguage) {
            return Objects.equals(this.modelId, modelId)
                    && Objects.equals(this.effectiveLanguage, effectiveLanguage);
        }

        boolean isAlive() {
            return process.isAlive();
        }
    }

    public SherpaOnnxTranscriptionEngine(
            ClasspathSpeechModelCatalog catalog,
            LocalSpeechModelManager modelManager,
            ObjectMapper objectMapper) {
        this.catalog = catalog;
        this.modelManager = modelManager;
        this.objectMapper = objectMapper;
        this.shutdownHook = new Thread(this::destroyForciblyQuietly, "sherpa-onnx-shutdown-hook");
        Runtime.getRuntime().addShutdownHook(this.shutdownHook);
        this.idleEvictor.scheduleWithFixedDelay(this::evictIfIdle,
                EVICT_INTERVAL_SECONDS, EVICT_INTERVAL_SECONDS, TimeUnit.SECONDS);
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
        if (!isRuntimeInstalled() || !isModelInstalled(modelId)) {
            throw new ClientException("本地语音模型或推理运行时尚未安装，请前往「其它模型配置」下载");
        }
        WavPcmReader.PcmFloat32 pcm = WavPcmReader.read(wavBytes);

        workerLock.lock();
        try {
            boolean reused = activeWorker != null
                    && activeWorker.isAlive()
                    && activeWorker.matches(modelId, effectiveLang);
            ActiveWorker worker = ensureWorker(model, effectiveLang);
            try {
                String text = sendAudio(worker, pcm);
                worker.lastUsedNanos = System.nanoTime();
                return text;
            } catch (IOException failure) {
                if (!reused) {
                    stopWorkerLocked();
                    throw new ClientException("本地语音识别失败: " + failure.getMessage(), failure);
                }
                log.warn("复用的本地语音进程通信失败，重启一次后重试: modelId={}, reason={}",
                        modelId, failure.getMessage());
                stopWorkerLocked();
                ActiveWorker restarted = ensureWorker(model, effectiveLang);
                try {
                    String text = sendAudio(restarted, pcm);
                    restarted.lastUsedNanos = System.nanoTime();
                    return text;
                } catch (IOException retryFailure) {
                    stopWorkerLocked();
                    throw new ClientException("本地语音识别失败: " + retryFailure.getMessage(), retryFailure);
                }
            }
        } finally {
            workerLock.unlock();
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

    @Override
    public void stopWorker() {
        workerLock.lock();
        try {
            stopWorkerLocked();
        } finally {
            workerLock.unlock();
        }
    }

    @Override
    public void stopIfModel(String modelId) {
        workerLock.lock();
        try {
            if (activeWorker != null && Objects.equals(activeWorker.modelId, modelId)) {
                stopWorkerLocked();
            }
        } finally {
            workerLock.unlock();
        }
    }

    @Override
    public WorkerStatus workerStatus() {
        ActiveWorker worker = activeWorker;
        if (worker == null || !worker.isAlive()) {
            return WorkerStatus.IDLE;
        }
        return new WorkerStatus(true, worker.modelId);
    }

    /** 配置切换时若模式离开 LOCAL 或模型/语言变更，先优雅关闭旧进程。 */
    @EventListener
    public void onTranscriptionConfigChanged(TranscriptionConfigChangedEvent event) {
        if (event == null) {
            return;
        }
        ActiveWorker worker = activeWorker;
        if (worker == null) {
            return;
        }
        if (event.mode() != TranscriptionMode.LOCAL) {
            stopWorker();
            return;
        }
        String nextModelId = event.localModelId();
        if (!Objects.equals(worker.modelId, nextModelId)) {
            stopWorker();
            return;
        }
        SpeechModelManifest.ModelSpec model = catalog.findModel(nextModelId).orElse(null);
        String nextLang = model == null ? null : resolveEffectiveLanguage(model, normalizeLanguage(event.language()));
        if (!Objects.equals(worker.effectiveLanguage, nextLang)) {
            stopWorker();
        }
    }

    /** Spring 容器停机收尾：停调度器、优雅关闭进程并反注册 JVM 钩子。 */
    @PreDestroy
    public void shutdown() {
        idleEvictor.shutdownNow();
        stopWorker();
        try {
            Runtime.getRuntime().removeShutdownHook(shutdownHook);
        } catch (IllegalStateException ignored) {
            // JVM 已处于关闭流程，无需反注册。
        }
    }

    private void evictIfIdle() {
        ActiveWorker current = activeWorker;
        if (current == null) {
            return;
        }
        if (System.nanoTime() - current.lastUsedNanos < IDLE_TIMEOUT_NANOS) {
            return;
        }
        if (!workerLock.tryLock()) {
            return;
        }
        try {
            if (activeWorker != null && System.nanoTime() - activeWorker.lastUsedNanos >= IDLE_TIMEOUT_NANOS) {
                log.info("本地语音识别进程空闲超过 5 分钟，自动关闭: modelId={}", activeWorker.modelId);
                stopWorkerLocked();
            }
        } finally {
            workerLock.unlock();
        }
    }

    private ActiveWorker ensureWorker(SpeechModelManifest.ModelSpec model, String effectiveLang) {
        ActiveWorker current = activeWorker;
        if (current != null && current.isAlive() && current.matches(model.id(), effectiveLang)) {
            return current;
        }
        stopWorkerLocked();
        ActiveWorker started = startWorker(model, effectiveLang);
        activeWorker = started;
        return started;
    }

    private ActiveWorker startWorker(SpeechModelManifest.ModelSpec model, String effectiveLang) {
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

        int port = allocateLoopbackPort();
        List<String> command = buildCommand(executable, port, model, effectiveLang);
        ProcessBuilder builder = new ProcessBuilder(command)
                .directory(runtimeDir.toFile())
                .redirectErrorStream(true);
        configureLibraryPath(builder, runtimeDir.resolve("lib"));

        Process process;
        try {
            process = builder.start();
        } catch (IOException failure) {
            throw new ClientException("启动本地语音推理进程失败: " + failure.getMessage(), failure);
        }

        CountDownLatch readyLatch = new CountDownLatch(1);
        Deque<String> logTail = new ConcurrentLinkedDeque<>();
        startLogReader(process, model.id(), readyLatch, logTail);

        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(STARTUP_TIMEOUT_MS);
        try {
            while (System.nanoTime() < deadlineNanos) {
                if (readyLatch.await(200, TimeUnit.MILLISECONDS)) {
                    log.info("本地语音推理进程已就绪: modelId={}, lang={}, port={}",
                            model.id(), effectiveLang, port);
                    return new ActiveWorker(model.id(), effectiveLang, port, process);
                }
                if (!process.isAlive()) {
                    throw new ClientException("本地语音推理进程提前退出: " + joinTail(logTail));
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            destroyProcess(process);
            throw new ClientException("等待本地语音推理进程启动被中断", interrupted);
        }
        destroyProcess(process);
        throw new ClientException("本地语音推理进程启动超时: " + joinTail(logTail));
    }

    private List<String> buildCommand(Path executable, int port,
                                      SpeechModelManifest.ModelSpec model, String effectiveLang) {
        int threads = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        List<String> cmd = new ArrayList<>();
        cmd.add(executable.toString());
        cmd.add("--port=" + port);
        cmd.add("--num-io-threads=1");
        cmd.add("--num-work-threads=1");
        cmd.add("--max-batch-size=1");
        cmd.add("--max-utterance-length=700");
        cmd.add("--num-threads=" + threads);
        cmd.add("--provider=cpu");
        cmd.add("--log-file=" + SpeechPlatform.nullDevicePath());

        Path modelDir = modelManager.modelDir(model.id());
        if (ENGINE_SENSE_VOICE.equals(model.engineType())) {
            cmd.add("--tokens=" + modelDir.resolve("tokens.txt"));
            cmd.add("--sense-voice-model=" + modelDir.resolve("model.int8.onnx"));
            cmd.add("--sense-voice-use-itn=true");
            cmd.add("--sense-voice-language=" + (effectiveLang == null ? "auto" : effectiveLang));
            return cmd;
        }
        if (ENGINE_WHISPER.equals(model.engineType())) {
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
            return cmd;
        }
        throw new ClientException("不支持的本地语音引擎类型: " + model.engineType());
    }

    private String sendAudio(ActiveWorker worker, WavPcmReader.PcmFloat32 pcm) throws IOException {
        CompletableFuture<String> responseFuture = new CompletableFuture<>();
        StringBuilder textBuffer = new StringBuilder();
        WebSocket.Listener listener = new WebSocket.Listener() {
            @Override
            public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
                textBuffer.append(data);
                if (last) {
                    responseFuture.complete(textBuffer.toString());
                    textBuffer.setLength(0);
                }
                webSocket.request(1);
                return null;
            }

            @Override
            public void onError(WebSocket webSocket, Throwable error) {
                responseFuture.completeExceptionally(error);
            }

            @Override
            public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
                if (!responseFuture.isDone()) {
                    responseFuture.completeExceptionally(new IOException("推理连接提前关闭: " + reason));
                }
                return null;
            }
        };

        WebSocket socket = null;
        try {
            socket = httpClient.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .buildAsync(URI.create("ws://127.0.0.1:" + worker.port), listener)
                    .get(10, TimeUnit.SECONDS);

            byte[] audio = pcm.littleEndianFloatBytes();
            ByteBuffer header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
            header.putInt(pcm.sampleRate());
            header.putInt(audio.length);

            int firstChunkLen = Math.min(WS_CHUNK_BYTES - 8, audio.length);
            byte[] firstPacket = new byte[8 + firstChunkLen];
            System.arraycopy(header.array(), 0, firstPacket, 0, 8);
            System.arraycopy(audio, 0, firstPacket, 8, firstChunkLen);
            socket.sendBinary(ByteBuffer.wrap(firstPacket), true).get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);

            int offset = firstChunkLen;
            while (offset < audio.length) {
                int len = Math.min(WS_CHUNK_BYTES, audio.length - offset);
                socket.sendBinary(ByteBuffer.wrap(audio, offset, len), true)
                        .get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                offset += len;
            }

            String json = responseFuture.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            return extractText(json);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            throw new IOException(cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage(),
                    cause);
        } finally {
            if (socket != null) {
                try {
                    socket.sendText("Done", true).get(2, TimeUnit.SECONDS);
                } catch (Exception ignored) {
                    // 连接已断开时无需再处理关闭通知。
                }
                socket.abort();
            }
        }
    }

    private String extractText(String json) throws IOException {
        if (json == null || json.isBlank()) {
            return "";
        }
        JsonNode root = objectMapper.readTree(json);
        JsonNode text = root.get("text");
        return text == null || text.isNull() ? "" : text.asText("").strip();
    }

    private void stopWorkerLocked() {
        ActiveWorker worker = activeWorker;
        activeWorker = null;
        if (worker != null) {
            destroyProcess(worker.process);
        }
    }

    private void destroyForciblyQuietly() {
        ActiveWorker worker = activeWorker;
        activeWorker = null;
        if (worker != null && worker.process.isAlive()) {
            worker.process.destroyForcibly();
        }
    }

    private static void destroyProcess(Process process) {
        if (process == null || !process.isAlive()) {
            return;
        }
        process.destroy();
        try {
            if (!process.waitFor(GRACEFUL_WAIT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(FORCE_WAIT_SECONDS, TimeUnit.SECONDS);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        }
    }

    private static void startLogReader(Process process, String modelId,
                                       CountDownLatch readyLatch, Deque<String> logTail) {
        Thread reader = Thread.ofPlatform().daemon().name("sherpa-onnx-log-" + modelId).start(() -> {
            try (BufferedReader lines = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = lines.readLine()) != null) {
                    logTail.addLast(line);
                    while (logTail.size() > MAX_LOG_TAIL) {
                        logTail.pollFirst();
                    }
                    if (line.contains("Started!")) {
                        readyLatch.countDown();
                    }
                    log.debug("sherpa-onnx[{}]: {}", modelId, line);
                }
            } catch (IOException ignored) {
                // 子进程退出后管道关闭属正常收尾。
            }
        });
        reader.setPriority(Thread.NORM_PRIORITY);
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

    private static int allocateLoopbackPort() {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        } catch (IOException failure) {
            throw new ClientException("分配本地语音服务端口失败: " + failure.getMessage(), failure);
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

    private static String joinTail(Deque<String> logTail) {
        if (logTail.isEmpty()) {
            return "无输出";
        }
        return String.join(" | ", logTail);
    }
}
