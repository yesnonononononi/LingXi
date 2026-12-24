package com.summit.lx.ssh.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.profile.infrastructure.archive.ProfileArchive;
import com.summit.lx.shared.build.AppBuildInfo;
import com.summit.lx.ssh.application.BundleLayerSource;
import com.summit.lx.ssh.application.LocalBackendBundle;
import com.summit.lx.ssh.application.RemoteConfigBundle;
import com.summit.lx.ssh.application.RemotePlatformProbe;
import com.summit.lx.ssh.application.ResolvedBundle;
import com.summit.lx.ssh.application.SshRemoteCommands;
import com.summit.lx.ssh.application.port.BackendBundleResolver;
import com.summit.lx.ssh.application.port.BackendBundleResolver.BundleResolveException;
import com.summit.lx.ssh.application.port.SshRemoteDeployer;
import com.summit.lx.ssh.domain.model.ConfigSyncMode;
import com.summit.lx.ssh.domain.model.ConfigSyncReport;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import com.summit.lx.ssh.domain.model.RemoteDeployResult;
import com.summit.lx.ssh.domain.model.RemoteDeployStage;
import com.summit.lx.ssh.domain.model.SshProbeResult.HostKeyStatus;
import com.summit.lx.ssh.domain.model.SshTarget;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.channel.ChannelExec;
import org.apache.sshd.client.channel.ClientChannelEvent;
import org.apache.sshd.client.session.ClientSession;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * 用 SSH 把本机随包的后端产物装到远端并跑到就绪（远端部署执行器）。
 *
 * <p>做法：一次短连接把该干的活干完（探测 → 按层上传 → 启动），再开一条独立的本地端口转发
 * 把远端 {@code 127.0.0.1:<port>} 映射到本机；等 {@code /startup/ready} 返回 200，读后端身份与
 * 启动期接入码，交给客户端完成接入与切换。远端后端只绑回环，不经隧道不对外开放。</p>
 *
 * <p>幂等：远端 {@code manifest.json} 里记着已装的 app/runtime 指纹，对得上就不重传、不重启。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SshdRemoteDeployer implements SshRemoteDeployer {

    private static final long CONNECT_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(10);
    private static final long EXEC_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(60);
    private static final long UPLOAD_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(300);
    private static final long READY_TIMEOUT_MILLIS = TimeUnit.SECONDS.toMillis(120);
    private static final long READY_POLL_MILLIS = 500;
    private static final int REMOTE_PORT_BASE = 18088;
    private static final String DEFAULT_JAVA = "java";
    private static final String BUNDLED_JAVA = "./runtime/bin/java";
    private static final DateTimeFormatter BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
    private static final ObjectMapper JSON = new ObjectMapper();

    private final SshTunnelRegistry tunnels;
    private final BackendBundleResolver bundleResolver;
    private final RemoteConfigBundle configBundle;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

    private record DeployContext(SshTarget target, String profile, String label, String remoteRoot,
                                 Path knownHostsFile, ConfigSyncMode configSyncMode) {
    }

    private record PayloadPlan(ResolvedBundle bundle, String targetPlatform,
                               boolean appChanged, boolean runtimeChanged) {
    }

    private record SyncOutcome(ConfigSyncReport report, boolean wroteConfig, boolean stoppedProcess) {
    }

    private record StreamTarget(String command, RemoteDeployStage stage, RemoteDeployFailureCode code,
                                String action) {
    }

    @PreDestroy
    void closeHttp() {
        http.close();
    }

    @Override
    public RemoteDeployResult deploy(DeploySpec spec) {
        SshTarget target = spec.target();
        String profile = spec.profile();
        Path knownHostsFile = spec.knownHostsFile();
        ConfigSyncMode mode = spec.configSyncMode() == null ? ConfigSyncMode.SEED_IF_EMPTY : spec.configSyncMode();
        DeployContext ctx = new DeployContext(target, profile, describe(target),
                SshRemoteCommands.remoteRoot(profile), knownHostsFile, mode);
        if (target.proxyJump() != null) {
            return failure(ctx, RemoteDeployStage.PROBE, RemoteDeployFailureCode.PROXY_JUMP_UNSUPPORTED,
                    "暂不支持经跳板机部署: ProxyJump=" + target.proxyJump());
        }
        SshClientSetup.RecordingVerifier verifier =
                new SshClientSetup.RecordingVerifier(SshClientSetup.knownHostsVerifier(knownHostsFile));
        SshClient client = SshClientSetup.newClient(verifier);
        try {
            client.start();
            ClientSession session = SshClientSetup.connect(client, target, CONNECT_TIMEOUT_MILLIS);
            try (session) {
                return run(session, ctx);
            }
        } catch (Aborted aborted) {
            return failure(ctx, aborted.stage, aborted.code, aborted.getMessage());
        } catch (IOException e) {
            return failure(ctx, RemoteDeployStage.PROBE,
                    classifyOpenFailure(target, knownHostsFile, verifier), SshClientSetup.messageOf(e));
        } finally {
            if (client.isStarted()) {
                client.stop();
            }
        }
    }

    private record RemoteIdentitySnapshot(String instanceId, String fingerprint,
                                          String appVersion, int protocolVersion) {
    }

    enum ReadyProbe {
        READY,
        STARTING,
        UNEXPECTED
    }

    @Override
    public TunnelResult openTunnel(TunnelSpec spec) {
        SshTarget target = spec.target();
        String profile = spec.profile();
        String label = describe(target);
        if (target.proxyJump() != null) {
            return tunnelFailure(label, RemoteDeployStage.PROBE, RemoteDeployFailureCode.PROXY_JUMP_UNSUPPORTED,
                    "暂不支持经跳板机建立隧道: ProxyJump=" + target.proxyJump());
        }
        int remotePort = remotePort(profile);
        String key = tunnelKey(target, profile);
        SshClientSetup.RecordingVerifier verifier =
                new SshClientSetup.RecordingVerifier(SshClientSetup.knownHostsVerifier(spec.knownHostsFile()));
        int localPort;
        try {
            localPort = tunnels.open(key, target, spec.knownHostsFile(), remotePort, verifier);
        } catch (IOException e) {
            RemoteDeployFailureCode code = verifier.rejectedKey()
                    ? classifyOpenFailure(target, spec.knownHostsFile(), verifier)
                    : RemoteDeployFailureCode.TUNNEL_FAILED;
            return tunnelFailure(label, RemoteDeployStage.TUNNEL, code,
                    "建立 SSH 本地转发失败: " + SshClientSetup.messageOf(e));
        }
        boolean succeeded = false;
        try {
            String baseUrl = "http://127.0.0.1:" + localPort;
            probeTunnelReady(baseUrl);
            RemoteIdentitySnapshot identity = verifyRemoteIdentity(baseUrl);
            // 先开并验证新隧道成功，再关闭其他主机的旧隧道，避免切 B 失败误杀正在使用的 A 隧道
            tunnels.closeExcept(key);
            succeeded = true;
            return new TunnelResult(label, baseUrl, identity.instanceId(), identity.fingerprint(),
                    identity.appVersion(), identity.protocolVersion(), null);
        } catch (Aborted aborted) {
            return tunnelFailure(label, aborted.stage, aborted.code, aborted.getMessage());
        } finally {
            if (!succeeded) {
                tunnels.close(key);
            }
        }
    }

    @Override
    public void closeAllTunnels() {
        tunnels.closeAll();
    }

    private RemoteDeployResult run(ClientSession session, DeployContext ctx) throws Aborted {
        RemotePlatformProbe.Platform platform =
                RemotePlatformProbe.parse(execQuiet(session, SshRemoteCommands.probe()));
        RemoteDeployFailureCode platformFailure = RemotePlatformProbe.evaluate(platform);
        if (platformFailure != null) {
            throw new Aborted(RemoteDeployStage.PLATFORM_CHECK, platformFailure,
                    platformProblem(platformFailure, platform));
        }

        ResolvedBundle bundle;
        try {
            bundle = bundleResolver.resolve(platform);
        } catch (BundleResolveException e) {
            throw new Aborted(RemoteDeployStage.BUNDLE_RESOLVE, e.code(), e.getMessage());
        }
        boolean useBundledRuntime = bundle.runtimeLayer() != null;
        String profile = ctx.profile();
        LocalBackendBundle.Manifest remoteManifest =
                parseManifest(execQuiet(session, SshRemoteCommands.readManifest(profile)));
        boolean appChanged = remoteManifest == null
                || !Objects.equals(bundle.appLayer().sha256(), remoteManifest.appSha256());
        boolean runtimeChanged = useBundledRuntime
                && (remoteManifest == null
                || !Objects.equals(bundle.runtimeLayer().sha256(), remoteManifest.runtimeSha256()));
        boolean restartNeeded = appChanged || runtimeChanged;
        boolean running = "running".equals(execQuiet(session, SshRemoteCommands.processState(profile)).trim());

        execRequired(session, SshRemoteCommands.prepareRoot(profile), RemoteDeployStage.UPLOAD,
                RemoteDeployFailureCode.UPLOAD_FAILED, "创建远端安装目录");
        PayloadPlan plan = new PayloadPlan(bundle, platform.platformKey(), appChanged, runtimeChanged);
        boolean stoppedProcess = false;
        if (restartNeeded) {
            replacePayload(session, ctx, plan);
            stoppedProcess = true;
        }
        SyncOutcome sync = syncConfig(session, ctx, !stoppedProcess);
        stoppedProcess = stoppedProcess || sync.stoppedProcess();

        int remotePort = remotePort(profile);
        if (restartNeeded || !running || sync.wroteConfig() || stoppedProcess) {
            if (!stoppedProcess) {
                execRequired(session, SshRemoteCommands.stop(profile), RemoteDeployStage.START,
                        RemoteDeployFailureCode.START_FAILED, "清理远端残留进程");
            }
            String javaCommand = useBundledRuntime ? BUNDLED_JAVA : DEFAULT_JAVA;
            execRequired(session, SshRemoteCommands.start(profile, javaCommand, bundle.jvmArgs(),
                            remotePort), RemoteDeployStage.START, RemoteDeployFailureCode.START_FAILED,
                    "启动远端后端");
        }

        String key = tunnelKey(ctx.target(), profile);
        int localPort;
        try {
            localPort = tunnels.open(key, ctx.target(), ctx.knownHostsFile(), remotePort);
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.TUNNEL, RemoteDeployFailureCode.TUNNEL_FAILED,
                    "建立 SSH 本地转发失败: " + SshClientSetup.messageOf(e));
        }
        boolean succeeded = false;
        try {
            String baseUrl = "http://127.0.0.1:" + localPort;
            waitReady(session, profile, baseUrl);
            RemoteIdentitySnapshot identity = verifyRemoteIdentity(baseUrl);
            String code = execQuiet(session, SshRemoteCommands.readBootstrapCode(profile)).trim();
            succeeded = true;
            return new RemoteDeployResult(ctx.label(), ctx.remoteRoot(), baseUrl,
                    identity.instanceId(), identity.fingerprint(), identity.appVersion(),
                    identity.protocolVersion(), code.isEmpty() ? null : code, sync.report(), null);
        } finally {
            if (!succeeded) {
                tunnels.close(key);
            }
        }
    }

    /** 按同步模式把本机受管配置写入远端 config 目录：覆盖前强制备份并保留远端本机路径字段。 */
    private SyncOutcome syncConfig(ClientSession session, DeployContext ctx, boolean stopBeforeWrite) throws Aborted {
        ConfigSyncMode mode = ctx.configSyncMode();
        if (mode == ConfigSyncMode.NONE) {
            return new SyncOutcome(new ConfigSyncReport(ConfigSyncReport.Status.SKIPPED_DISABLED,
                    Map.of(), List.of(), null), false, false);
        }
        RemoteConfigBundle.Prepared initial;
        try {
            initial = configBundle.prepare(Map.of());
        } catch (RuntimeException e) {
            throw new Aborted(RemoteDeployStage.SYNC_CONFIG, RemoteDeployFailureCode.CONFIG_SYNC_FAILED,
                    "读取或校验本机配置失败: " + SshClientSetup.messageOf(e));
        }
        if (initial.files().isEmpty()) {
            return new SyncOutcome(new ConfigSyncReport(ConfigSyncReport.Status.SKIPPED_EMPTY_LOCAL,
                    Map.of(), List.of(), null), false, false);
        }
        String profile = ctx.profile();
        List<String> managedFiles = ProfileArchive.managedFiles();
        boolean remotePresent = "present".equals(
                execQuiet(session, SshRemoteCommands.hasRemoteConfig(profile, managedFiles)).trim());
        if (remotePresent && mode == ConfigSyncMode.SEED_IF_EMPTY) {
            return new SyncOutcome(new ConfigSyncReport(ConfigSyncReport.Status.SKIPPED_EXISTING,
                    Map.of(), List.of(), null), false, false);
        }

        boolean stopped = false;
        if (stopBeforeWrite) {
            execRequired(session, SshRemoteCommands.stop(profile), RemoteDeployStage.SYNC_CONFIG,
                    RemoteDeployFailureCode.CONFIG_SYNC_FAILED, "同步配置前停止远端后端");
            stopped = true;
        }
        RemoteConfigBundle.Prepared prepared = initial;
        String backupPath = null;
        if (remotePresent) {
            String remoteSettings = execQuiet(session,
                    SshRemoteCommands.readRemoteConfigFile(profile, "settings.json"));
            if (!remoteSettings.isBlank()) {
                try {
                    prepared = configBundle.prepare(Map.of("settings.json", remoteSettings));
                } catch (RuntimeException e) {
                    throw new Aborted(RemoteDeployStage.SYNC_CONFIG, RemoteDeployFailureCode.CONFIG_SYNC_FAILED,
                            "保留远端本机路径字段失败: " + SshClientSetup.messageOf(e));
                }
            }
            String stamp = LocalDateTime.now().format(BACKUP_STAMP);
            backupPath = execRequired(session, SshRemoteCommands.backupRemoteConfig(profile, stamp, managedFiles),
                    RemoteDeployStage.SYNC_CONFIG, RemoteDeployFailureCode.CONFIG_SYNC_FAILED,
                    "备份远端配置").trim();
        }
        Map<String, String> filesToWrite = prepared.files();
        streamToRemote(session,
                new StreamTarget(SshRemoteCommands.unpackConfigFromStdin(profile),
                        RemoteDeployStage.SYNC_CONFIG, RemoteDeployFailureCode.CONFIG_SYNC_FAILED,
                        "同步本机配置"),
                remoteIn -> RemoteConfigBundle.writeConfigTarGz(filesToWrite, remoteIn));
        ConfigSyncReport.Status status = remotePresent
                ? ConfigSyncReport.Status.OVERWRITTEN
                : ConfigSyncReport.Status.SYNCED;
        return new SyncOutcome(new ConfigSyncReport(status, prepared.counts(), prepared.clearedFields(), backupPath),
                true, stopped);
    }

    /** 只有非 musl、平台键一致且本机带完整 runtime 目录时，才能复用随包运行时镜像。 */
    static boolean isLocalRuntimeUsable(LocalBackendBundle bundle, RemotePlatformProbe.Platform platform) {
        return !"musl".equals(platform.libc())
                && bundle.manifest().hasRuntime()
                && Files.isDirectory(bundle.runtimeDir())
                && Objects.equals(bundle.manifest().platform(), platform.platformKey());
    }

    /** 替换远端载荷：先停旧进程，再按层上传（app、runtime），最后写清单。 */
    private void replacePayload(ClientSession session, DeployContext ctx, PayloadPlan plan) throws Aborted {
        String profile = ctx.profile();
        ResolvedBundle bundle = plan.bundle();
        execRequired(session, SshRemoteCommands.stop(profile), RemoteDeployStage.UPLOAD,
                RemoteDeployFailureCode.UPLOAD_FAILED, "停止远端后端");
        if (plan.appChanged()) {
            uploadLayer(session, "app", bundle.appLayer(), profile);
        }
        if (plan.runtimeChanged()) {
            uploadLayer(session, "runtime", bundle.runtimeLayer(), profile);
        }
        try {
            writeRemoteFile(session, profile, "manifest.json",
                    JSON.writeValueAsString(bundle.installedManifest(plan.targetPlatform())));
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.UPLOAD, RemoteDeployFailureCode.UPLOAD_FAILED,
                    "写入远端清单失败: " + SshClientSetup.messageOf(e));
        }
    }

    /** 把某一层后端产物以 tar.gz 流经 SSH stdin 管道送过去，并发排空远端输出防止通道死锁。 */
    private void uploadLayer(ClientSession session, String entry, BundleLayerSource layer, String profile)
            throws Aborted {
        streamToRemote(session,
                new StreamTarget(SshRemoteCommands.replaceLayerFromStdin(profile, entry),
                        RemoteDeployStage.UPLOAD, RemoteDeployFailureCode.UPLOAD_FAILED,
                        "上传 " + entry + "（" + layer.description() + "）"),
                layer.writer());
    }

    /** 通用的 stdin tar.gz 流式传输入口：并发排空远端 stdout/stderr 防止 SSH channel 窗口死锁。 */
    private void streamToRemote(ClientSession session, StreamTarget target, BundleLayerSource.TarWriter writer)
            throws Aborted {
        ChannelExec channel = null;
        try {
            channel = session.createExecChannel(SshRemoteCommands.wrapPosix(target.command()));
            channel.open().verify(UPLOAD_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            Thread outReader = startReader(channel.getInvertedOut(), stdout, "ssh-stream-out");
            Thread errReader = startReader(channel.getInvertedErr(), stderr, "ssh-stream-err");
            try (OutputStream remoteIn = channel.getInvertedIn()) {
                writer.writeTo(remoteIn);
            }
            Set<ClientChannelEvent> events =
                    channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), UPLOAD_TIMEOUT_MILLIS);
            if (!events.contains(ClientChannelEvent.CLOSED)) {
                throw new IOException("远端解包超时");
            }
            joinQuietly(outReader);
            joinQuietly(errReader);
            Integer exit = channel.getExitStatus();
            if (exit == null || exit != 0) {
                String detail = stderr.toString(StandardCharsets.UTF_8);
                if (detail.isBlank()) {
                    detail = stdout.toString(StandardCharsets.UTF_8);
                }
                throw new IOException("远端解包失败（exit=" + exit + "）: " + snippet(detail));
            }
        } catch (IOException e) {
            throw new Aborted(target.stage(), target.code(), target.action() + "失败: " + SshClientSetup.messageOf(e));
        } finally {
            if (channel != null) {
                channel.close(true);
            }
        }
    }

    /**
     * 把 {@code stageDir/entry} 按确定性顺序打成 POSIX tar.gz 流写入目标输出流。
     *
     * <p>避免调用宿主外部 tar（Windows bsdtar 默认写入 LIBARCHIVE.xattr 扩展头，会让 GNU tar 狂刷告警），
     * 并显式保留可执行权限位。</p>
     */
    static void writeTarGz(Path stageDir, String entry, OutputStream out) throws IOException {
        Path root = stageDir.resolve(entry);
        if (!Files.isDirectory(root)) {
            throw new IOException("待打包目录不存在: " + root);
        }
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.comparing(path -> stageDir.relativize(path).toString())).toList();
        }
        try (GzipCompressorOutputStream gzip = new GzipCompressorOutputStream(out);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(gzip)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            tar.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
            for (Path path : paths) {
                String relative = stageDir.relativize(path).toString().replace('\\', '/');
                boolean dir = Files.isDirectory(path);
                String entryName = dir && !relative.endsWith("/") ? relative + "/" : relative;
                TarArchiveEntry archiveEntry = new TarArchiveEntry(path.toFile(), entryName);
                archiveEntry.setMode(dir ? 0755 : isExecutable(path, relative) ? 0755 : 0644);
                tar.putArchiveEntry(archiveEntry);
                if (!dir) {
                    Files.copy(path, tar);
                }
                tar.closeArchiveEntry();
            }
            tar.finish();
        }
    }

    private static boolean isExecutable(Path file, String relative) {
        if (relative.startsWith("runtime/bin/")) {
            return true;
        }
        try {
            return Files.getPosixFilePermissions(file).contains(PosixFilePermission.OWNER_EXECUTE);
        } catch (UnsupportedOperationException | IOException ignored) {
            return false;
        }
    }

    /** 统一判定 {@code /startup/ready} 响应状态，避免部署与隧道两条路径口径漂移。 */
    static ReadyProbe classifyReadyStatus(int statusCode) {
        if (statusCode == 200) {
            return ReadyProbe.READY;
        }
        if (statusCode == 503) {
            return ReadyProbe.STARTING;
        }
        return ReadyProbe.UNEXPECTED;
    }

    /** 执行一次 {@code /startup/ready} 探测；连接失败视为尚未就绪，非预期状态码明确报错。 */
    private ReadyProbe probeReadyOnce(String baseUrl, Duration timeout, String interruptedMessage) throws Aborted {
        try {
            HttpResponse<Void> response = http.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/startup/ready"))
                            .timeout(timeout).GET().build(),
                    HttpResponse.BodyHandlers.discarding());
            ReadyProbe state = classifyReadyStatus(response.statusCode());
            if (state == ReadyProbe.UNEXPECTED) {
                throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                        "隧道后面不是 LingXi 后端: HTTP " + response.statusCode());
            }
            return state;
        } catch (IOException ignored) {
            return ReadyProbe.STARTING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.READY_TIMEOUT,
                    interruptedMessage);
        }
    }

    /** 经隧道轮询 {@code /startup/ready}；期间远端进程退出就立刻停手，不等满超时。 */
    private void waitReady(ClientSession session, String profile, String baseUrl) throws Aborted {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MILLIS;
        int polls = 0;
        while (System.currentTimeMillis() < deadline) {
            ReadyProbe state = probeReadyOnce(baseUrl, Duration.ofSeconds(2), "等待就绪被打断");
            if (state == ReadyProbe.READY) {
                if ("stopped".equals(execQuiet(session, SshRemoteCommands.processState(profile)).trim())) {
                    throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.START_FAILED,
                            "远端后端已退出，但目标端口仍有响应（可能被其他进程占用）: "
                                    + snippet(execQuiet(session, SshRemoteCommands.tailLog(profile))));
                }
                return;
            }
            if (++polls % 6 == 0
                    && "stopped".equals(execQuiet(session, SshRemoteCommands.processState(profile)).trim())) {
                throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.START_FAILED,
                        "远端后端启动后退出: " + snippet(execQuiet(session, SshRemoteCommands.tailLog(profile))));
            }
            sleepQuietly(READY_POLL_MILLIS);
        }
        throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.READY_TIMEOUT,
                "等待远端后端就绪超时（" + TimeUnit.MILLISECONDS.toSeconds(READY_TIMEOUT_MILLIS) + " 秒）");
    }

    /** 临时隧道快速探活：远端没在跑时几秒内明确失败，避免等满部署超时。 */
    private void probeTunnelReady(String baseUrl) throws Aborted {
        for (int attempt = 0; attempt < 3; attempt++) {
            if (probeReadyOnce(baseUrl, Duration.ofSeconds(3), "探测远端隧道被打断") == ReadyProbe.READY) {
                return;
            }
            if (attempt < 2) {
                sleepQuietly(300);
            }
        }
        throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.READY_TIMEOUT,
                "远端后端未在运行或不可达，请先通过 SSH 部署启动");
    }

    /** 读取并校验远端后端身份与接入协议版本（部署与临时隧道共用）。 */
    private RemoteIdentitySnapshot verifyRemoteIdentity(String baseUrl) throws Aborted {
        JsonNode identity = fetchIdentity(baseUrl);
        int protocolVersion = identity.path("protocolVersion").asInt(-1);
        if (protocolVersion != AppBuildInfo.PROTOCOL_VERSION) {
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.PROTOCOL_INCOMPATIBLE,
                    "远端后端接入协议版本为 " + protocolVersion + "，本客户端支持 "
                            + AppBuildInfo.PROTOCOL_VERSION + "，两边需一起升级");
        }
        return new RemoteIdentitySnapshot(
                text(identity, "instanceId"),
                text(identity, "fingerprint"),
                text(identity, "appVersion"),
                protocolVersion);
    }

    private JsonNode fetchIdentity(String baseUrl) throws Aborted {
        try {
            HttpResponse<String> response = http.send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/remote/identity"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                        "读取远端后端身份失败: HTTP " + response.statusCode());
            }
            JsonNode data = JSON.readTree(response.body()).path("data");
            if (data.isMissingNode() || !data.hasNonNull("instanceId")) {
                throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                        "远端后端身份响应缺少 instanceId");
            }
            return data;
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                    "读取远端后端身份失败: " + SshClientSetup.messageOf(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                    "读取身份被打断");
        }
    }

    // ------------------------------------------------------------------ 远端命令执行

    private record ExecResult(int exitStatus, String stdout, String stderr) {
        String errorText() {
            return stderr != null && !stderr.isBlank() ? stderr : stdout;
        }
    }

    /** 执行一条必须在成功的命令：非零退出或通道错误按给定阶段与失败码上报。 */
    private String execRequired(ClientSession session, String command, RemoteDeployStage stage,
                                RemoteDeployFailureCode code, String action) throws Aborted {
        ExecResult result;
        try {
            result = exec(session, command, EXEC_TIMEOUT_MILLIS, null);
        } catch (IOException e) {
            throw new Aborted(stage, code, action + "失败: " + SshClientSetup.messageOf(e));
        }
        if (result.exitStatus() != 0) {
            throw new Aborted(stage, code, action + "失败: " + snippet(result.errorText()));
        }
        return result.stdout();
    }

    /** 只读探测类命令：失败按空串处理，不改变流程走向。 */
    private String execQuiet(ClientSession session, String command) {
        try {
            return exec(session, command, EXEC_TIMEOUT_MILLIS, null).stdout();
        } catch (IOException e) {
            log.debug("远端只读命令失败: {}", SshClientSetup.messageOf(e));
            return "";
        }
    }

    private ExecResult exec(ClientSession session, String command, long timeoutMillis, byte[] stdin)
            throws IOException {
        ChannelExec channel = session.createExecChannel(SshRemoteCommands.wrapPosix(command));
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        try {
            channel.open().verify(timeoutMillis, TimeUnit.MILLISECONDS);
            Thread outReader = startReader(channel.getInvertedOut(), stdout, "ssh-exec-out");
            Thread errReader = startReader(channel.getInvertedErr(), stderr, "ssh-exec-err");
            if (stdin != null) {
                try (OutputStream remoteIn = channel.getInvertedIn()) {
                    remoteIn.write(stdin);
                }
            }
            Set<ClientChannelEvent> events =
                    channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), timeoutMillis);
            if (!events.contains(ClientChannelEvent.CLOSED)) {
                throw new IOException("远端命令执行超时");
            }
            joinQuietly(outReader);
            joinQuietly(errReader);
            Integer exit = channel.getExitStatus();
            return new ExecResult(exit == null ? -1 : exit,
                    stdout.toString(StandardCharsets.UTF_8),
                    stderr.toString(StandardCharsets.UTF_8));
        } finally {
            channel.close(true);
        }
    }

    /** 把 stdin 写进远端某个相对安装根的文件。 */
    private void writeRemoteFile(ClientSession session, String profile, String relativePath, String content)
            throws IOException {
        ExecResult result = exec(session, SshRemoteCommands.writeFile(profile, relativePath),
                EXEC_TIMEOUT_MILLIS, content.getBytes(StandardCharsets.UTF_8));
        if (result.exitStatus() != 0) {
            throw new IOException("写远端文件失败: " + snippet(result.errorText()));
        }
    }

    private static Thread startReader(InputStream input, ByteArrayOutputStream target, String name) {
        return Thread.ofVirtual().name(name).start(() -> {
            try (input) {
                input.transferTo(target);
            } catch (IOException ignored) {
                // 通道关闭或超时中断时读端结束即可
            }
        });
    }

    private static void joinQuietly(Thread thread) {
        try {
            thread.join(2_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ 小工具与失败归因

    private static RemoteDeployFailureCode classifyOpenFailure(SshTarget target, Path knownHostsFile,
                                                                SshClientSetup.RecordingVerifier verifier) {
        if (verifier.rejectedKey()) {
            return SshClientSetup.classifyHostKey(target, knownHostsFile) == HostKeyStatus.MISMATCH
                    ? RemoteDeployFailureCode.HOST_KEY_MISMATCH
                    : RemoteDeployFailureCode.HOST_KEY_UNKNOWN;
        }
        return RemoteDeployFailureCode.SSH_AUTH_FAILED;
    }

    private static String platformProblem(RemoteDeployFailureCode failure, RemotePlatformProbe.Platform platform) {
        return switch (failure) {
            case UNSUPPORTED_PLATFORM -> "远端平台不在支持范围内: " + platform.os() + "/" + platform.arch()
                    + "（当前支持 linux-x64、linux-aarch64、osx-arm64）";
            case MISSING_TAR -> "远端没有 tar，无法解包后端产物";
            case UNSUPPORTED_LIBC -> "远端是 musl 且没有可用的系统 Java 21+，glibc 运行时镜像无法运行";
            default -> "远端平台检查未通过: " + failure;
        };
    }

    private LocalBackendBundle.Manifest parseManifest(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (!trimmed.startsWith("{")) {
            return null;
        }
        try {
            return JSON.readValue(trimmed, LocalBackendBundle.Manifest.class);
        } catch (IOException e) {
            log.debug("远端 manifest 无法解析，按未安装处理: {}", SshClientSetup.messageOf(e));
            return null;
        }
    }

    /** 每个 profile 固定在同一个远端端口上（18088 起）：重连时能连回刚才那个实例。 */
    private static int remotePort(String profile) {
        return REMOTE_PORT_BASE + Math.floorMod(profile.hashCode(), 1000);
    }

    private static String tunnelKey(SshTarget target, String profile) {
        return target.user() + "@" + target.host() + ":" + target.port() + "|" + profile;
    }

    private static String describe(SshTarget target) {
        return target.user() + "@" + target.host() + ":" + target.port();
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private static String snippet(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        return trimmed.length() <= 300 ? trimmed : trimmed.substring(trimmed.length() - 300);
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static TunnelResult tunnelFailure(String label, RemoteDeployStage stage,
                                              RemoteDeployFailureCode code, String message) {
        return new TunnelResult(label, null, null, null, null, null,
                new RemoteDeployResult.Failure(stage, code, message));
    }

    private static RemoteDeployResult failure(DeployContext ctx, RemoteDeployStage stage,
                                              RemoteDeployFailureCode code, String message) {
        return new RemoteDeployResult(ctx.label(), ctx.remoteRoot(), null, null, null, null, null, null, null,
                new RemoteDeployResult.Failure(stage, code, message));
    }

    /** 内部提前收工：带阶段与失败码，顶层统一折成 {@link RemoteDeployResult.Failure}。 */
    private static final class Aborted extends Exception {

        private final RemoteDeployStage stage;
        private final RemoteDeployFailureCode code;

        private Aborted(RemoteDeployStage stage, RemoteDeployFailureCode code, String message) {
            super(message);
            this.stage = stage;
            this.code = code;
        }
    }
}
