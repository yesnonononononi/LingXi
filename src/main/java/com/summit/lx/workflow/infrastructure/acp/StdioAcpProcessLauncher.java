package com.summit.lx.workflow.infrastructure.acp;

import com.agentclientprotocol.sdk.client.AcpSyncClient;
import com.agentclientprotocol.sdk.client.transport.AgentParameters;
import com.agentclientprotocol.sdk.client.transport.StdioAcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpClientTransport;
import com.agentclientprotocol.sdk.spec.AcpSchema;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.shared.host.HostCommandResolver;
import lombok.extern.slf4j.Slf4j;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 外部标准 ACP stdio 子进程启动与回收器：收拢命令包装、客户端构建与优雅/强制关闭逻辑，
 * 使上层连接池与会话端点逻辑不感知传输层与操作系统细节。
 */
@Slf4j
final class StdioAcpProcessLauncher {

    static final Duration PROBE_TIMEOUT = Duration.ofSeconds(20);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(60);
    static final Duration SESSION_SETUP_TIMEOUT = Duration.ofSeconds(90);
    /** 交给 ACP SDK 的墙钟上限：实际空闲超时由上层看门狗判定。 */
    static final Duration SDK_PROMPT_TIMEOUT_CEILING = Duration.ofHours(24);

    private static final AcpSchema.Implementation CLIENT_INFO =
            new AcpSchema.Implementation("lingxi", "LingXi", "1.0.0");

    record ResolvedCommand(String command, List<String> args) {
    }

    private final StdioAcpClient.TransportFactory transportFactory;
    /** 独立的短生命周期关闭执行器：承接子进程阻塞关闭，禁止占用调度线程。 */
    private final ExecutorService closer = Executors.newCachedThreadPool(
            Thread.ofPlatform().daemon().name("acp-stdio-closer-", 0).factory());

    StdioAcpProcessLauncher(StdioAcpClient.TransportFactory transportFactory) {
        this.transportFactory = Objects.requireNonNull(transportFactory, "transportFactory");
    }

    AcpSyncClient buildProbeClient(AcpPeer peer) {
        AcpClientTransport transport = transportFactory.create(peer);
        return com.agentclientprotocol.sdk.client.AcpClient.sync(transport)
                .requestTimeout(PROBE_TIMEOUT)
                .sessionSetupTimeout(PROBE_TIMEOUT)
                .clientInfo(CLIENT_INFO)
                .build();
    }

    AcpSyncClient buildSessionClient(
            AcpPeer peer,
            Consumer<AcpSchema.SessionNotification> updateHandler,
            Function<AcpSchema.RequestPermissionRequest, AcpSchema.RequestPermissionResponse> permissionHandler) {
        AcpClientTransport transport = transportFactory.create(peer);
        return com.agentclientprotocol.sdk.client.AcpClient.sync(transport)
                .requestTimeout(REQUEST_TIMEOUT)
                .sessionSetupTimeout(SESSION_SETUP_TIMEOUT)
                .promptTimeout(SDK_PROMPT_TIMEOUT_CEILING)
                .clientInfo(CLIENT_INFO)
                .sessionUpdateHandler(updateHandler)
                .requestPermissionHandler(permissionHandler)
                .build();
    }

    void closeAsync(Runnable closeAction) {
        try {
            closer.execute(closeAction);
        } catch (RejectedExecutionException ignored) {
            closeAction.run();
        }
    }

    void shutdown() {
        closer.shutdown();
    }

    /**
     * 关闭外部 ACP 客户端与底层子进程：优先优雅关闭，超时或异常时回退到立即关闭。
     */
    static void closeQuietly(AcpSyncClient client, Object contextKey) {
        if (client == null) {
            return;
        }
        boolean closedGracefully = false;
        Exception gracefulError = null;
        try {
            closedGracefully = client.closeGracefully();
        } catch (Exception e) {
            gracefulError = e;
        }
        if (closedGracefully) {
            return;
        }
        if (gracefulError != null) {
            log.warn("优雅关闭外部 ACP 子进程异常，转为立即关闭: key={}, error={}", contextKey, gracefulError.toString());
        } else {
            log.warn("优雅关闭外部 ACP 子进程返回 false（超时或关闭失败），转为立即关闭: key={}", contextKey);
        }
        try {
            client.async().close();
        } catch (Exception forceError) {
            log.warn("立即关闭外部 ACP 子进程仍失败，原外部子进程可能残留: key={}, error={}",
                    contextKey, forceError.toString());
        }
    }

    /**
     * 构造官方 {@link StdioAcpClientTransport}；在 Windows 上自动兼容 {@code .cmd/.bat} 命令。
     */
    static AcpClientTransport defaultStdioTransport(AcpPeer peer) {
        String command = peer.getCommand().trim();
        List<String> args = new ArrayList<>(peer.safeArgs());
        ResolvedCommand resolved = resolveWindowsCommandIfNeeded(command, args);
        AgentParameters.Builder builder = AgentParameters.builder(resolved.command())
                .args(resolved.args())
                .inheritEnvironment(true);
        if (!peer.safeEnv().isEmpty()) {
            builder.env(peer.safeEnv());
        }
        StdioAcpClientTransport transport = new StdioAcpClientTransport(builder.build());
        transport.setStdErrorHandler(line -> log.debug("外部 ACP[{}] stderr: {}", peer.getPeerKey(), line));
        return transport;
    }

    /**
     * 判定命令是裸跑还是经 {@code cmd.exe /c} 包装：跟设置页本机扫描共用 {@link HostCommandResolver}，
     * 否则会出现「扫描说装了、实际拉不起来」。Windows 上自动兼容 {@code .cmd/.bat} 命令。
     */
    static ResolvedCommand resolveWindowsCommandIfNeeded(String command, List<String> args) {
        HostCommandResolver resolver = HostCommandResolver.ofProcess();
        if (!resolver.isWindows()) {
            return new ResolvedCommand(command, args);
        }
        String lower = command.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".exe")) {
            return new ResolvedCommand(command, args);
        }
        if (lower.endsWith(".cmd") || lower.endsWith(".bat")) {
            return wrapWithCmd(command, args);
        }
        if (command.contains("\\") || command.contains("/")) {
            return new ResolvedCommand(command, args);
        }
        Optional<Path> resolved = resolver.resolve(command);
        if (resolved.isEmpty()) {
            return new ResolvedCommand(command, args);
        }
        boolean nativeExecutable = resolved.get().getFileName().toString()
                .toLowerCase(Locale.ROOT).endsWith(".exe");
        return nativeExecutable ? new ResolvedCommand(command, args) : wrapWithCmd(command, args);
    }

    static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur.getCause() != null && cur.getCause() != cur) {
            cur = cur.getCause();
        }
        return cur.getMessage() != null && !cur.getMessage().isBlank()
                ? cur.getMessage() : cur.getClass().getSimpleName();
    }

    private static ResolvedCommand wrapWithCmd(String command, List<String> args) {
        List<String> wrapped = new ArrayList<>(args.size() + 2);
        wrapped.add("/c");
        wrapped.add(command);
        wrapped.addAll(args);
        return new ResolvedCommand("cmd.exe", wrapped);
    }
}
