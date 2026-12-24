package com.summit.lx.ssh.infrastructure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.lx.shared.build.AppBuildInfo;
import com.summit.lx.ssh.application.LocalBackendBundle;
import com.summit.lx.ssh.application.RemotePlatformProbe;
import com.summit.lx.ssh.application.SshRemoteCommands;
import com.summit.lx.ssh.application.port.SshRemoteDeployer;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import com.summit.lx.ssh.domain.model.RemoteDeployResult;
import com.summit.lx.ssh.domain.model.RemoteDeployStage;
import com.summit.lx.ssh.domain.model.SshProbeResult.HostKeyStatus;
import com.summit.lx.ssh.domain.model.SshTarget;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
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
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.concurrent.TimeUnit;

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

    private final ObjectMapper json;
    private final SshTunnelRegistry tunnels;

    @Override
    public RemoteDeployResult deploy(SshTarget target, String profile, Path knownHostsFile,
                                     LocalBackendBundle bundle) {
        String label = describe(target);
        String remoteRoot = SshRemoteCommands.remoteRoot(profile);
        SshClientSetup.RecordingVerifier verifier =
                new SshClientSetup.RecordingVerifier(SshClientSetup.knownHostsVerifier(knownHostsFile));
        SshClient client = SshClientSetup.newClient(verifier);
        try {
            client.start();
            ClientSession session = SshClientSetup.connect(client, target, CONNECT_TIMEOUT_MILLIS);
            try (session) {
                return run(session, target, profile, label, remoteRoot, knownHostsFile, bundle);
            }
        } catch (Aborted aborted) {
            return failure(label, remoteRoot, aborted.stage, aborted.code, aborted.getMessage());
        } catch (IOException e) {
            return failure(label, remoteRoot, RemoteDeployStage.PROBE,
                    classifyOpenFailure(target, knownHostsFile, verifier), messageOf(e));
        } finally {
            if (client.isStarted()) {
                client.stop();
            }
        }
    }

    private RemoteDeployResult run(ClientSession session, SshTarget target, String profile, String label,
                                   String remoteRoot, Path knownHostsFile, LocalBackendBundle bundle)
            throws Aborted {
        RemotePlatformProbe.Platform platform =
                RemotePlatformProbe.parse(execQuiet(session, SshRemoteCommands.probe()));
        RemoteDeployFailureCode platformFailure = RemotePlatformProbe.evaluate(platform);
        if (platformFailure != null) {
            throw new Aborted(RemoteDeployStage.PLATFORM_CHECK, platformFailure,
                    platformProblem(platformFailure, platform));
        }

        boolean localRuntimeUsable = bundle.manifest().platform().equals(platform.platformKey());
        if (!localRuntimeUsable && !platform.hasUsableJava()) {
            throw new Aborted(RemoteDeployStage.BUNDLE_RESOLVE, RemoteDeployFailureCode.RUNTIME_UNAVAILABLE,
                    "本机后端运行时平台为 " + bundle.manifest().platform() + "，与远端 " + platform.platformKey()
                            + " 不同，且远端没有 Java 21+；请先在远端装好 Java 21 再用系统 Java 运行");
        }
        LocalBackendBundle.Manifest remoteManifest =
                parseManifest(execQuiet(session, SshRemoteCommands.readManifest(profile)));
        boolean appChanged = remoteManifest == null
                || !bundle.manifest().appSha256().equals(remoteManifest.appSha256());
        boolean runtimeChanged = localRuntimeUsable
                && (remoteManifest == null
                || !bundle.manifest().runtimeSha256().equals(remoteManifest.runtimeSha256()));
        boolean restartNeeded = appChanged || runtimeChanged;
        boolean running = "running".equals(execQuiet(session, SshRemoteCommands.processState(profile)).trim());

        execRequired(session, SshRemoteCommands.prepareRoot(profile), RemoteDeployStage.UPLOAD,
                RemoteDeployFailureCode.UPLOAD_FAILED, "创建远端安装目录");
        if (restartNeeded) {
            replacePayload(session, bundle, profile, localRuntimeUsable, running, appChanged, runtimeChanged);
        }

        int remotePort = remotePort(profile);
        if (restartNeeded || !running) {
            String javaCommand = localRuntimeUsable ? BUNDLED_JAVA : DEFAULT_JAVA;
            execRequired(session, SshRemoteCommands.start(profile, javaCommand, bundle.manifest().jvmArgs(),
                            remotePort), RemoteDeployStage.START, RemoteDeployFailureCode.START_FAILED,
                    "启动远端后端");
        }

        int localPort;
        try {
            localPort = tunnels.open(tunnelKey(target, profile), target, knownHostsFile, remotePort);
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.TUNNEL, RemoteDeployFailureCode.TUNNEL_FAILED,
                    "建立 SSH 本地转发失败: " + messageOf(e));
        }
        String baseUrl = "http://127.0.0.1:" + localPort;
        waitReady(session, profile, baseUrl);

        JsonNode identity = fetchIdentity(baseUrl);
        String instanceId = text(identity, "instanceId");
        String fingerprint = text(identity, "fingerprint");
        String appVersion = text(identity, "appVersion");
        int protocolVersion = identity.path("protocolVersion").asInt(-1);
        if (protocolVersion != AppBuildInfo.PROTOCOL_VERSION) {
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.PROTOCOL_INCOMPATIBLE,
                    "远端后端接入协议版本为 " + protocolVersion + "，本客户端支持 "
                            + AppBuildInfo.PROTOCOL_VERSION + "，两边需一起升级");
        }
        String code = execQuiet(session, SshRemoteCommands.readBootstrapCode(profile)).trim();
        return new RemoteDeployResult(label, remoteRoot, baseUrl, instanceId, fingerprint, appVersion,
                protocolVersion, code.isEmpty() ? null : code, null);
    }

    /** 替换远端载荷：先停旧进程，再按层上传（app、runtime），最后写清单。 */
    private void replacePayload(ClientSession session, LocalBackendBundle bundle, String profile,
                                boolean localRuntimeUsable, boolean running, boolean appChanged,
                                boolean runtimeChanged) throws Aborted {
        if (running) {
            execRequired(session, SshRemoteCommands.stop(profile), RemoteDeployStage.UPLOAD,
                    RemoteDeployFailureCode.UPLOAD_FAILED, "停止远端后端");
        }
        if (appChanged) {
            uploadDirectory(session, bundle.stageDir(), "app", profile);
        }
        if (runtimeChanged) {
            uploadDirectory(session, bundle.stageDir(), "runtime", profile);
        }
        try {
            writeRemoteFile(session, profile, "manifest.json",
                    json.writeValueAsString(bundle.installedManifest(localRuntimeUsable)));
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.UPLOAD, RemoteDeployFailureCode.UPLOAD_FAILED,
                    "写入远端清单失败: " + messageOf(e));
        }
    }

    /** 把安装目录里的某一层打成 tar.gz 经 SSH stdin 管道送过去，由远端就地解包。 */
    private void uploadDirectory(ClientSession session, Path stageDir, String entry, String profile)
            throws Aborted {
        ChannelExec channel = null;
        Process tar = null;
        try {
            channel = session.createExecChannel(SshRemoteCommands.unpackFromStdin(profile));
            channel.open().verify(UPLOAD_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            tar = new ProcessBuilder("tar", "-czf", "-", "-C", stageDir.toString(), entry)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            try (InputStream packed = tar.getInputStream(); OutputStream remoteIn = channel.getInvertedIn()) {
                packed.transferTo(remoteIn);
            }
            if (tar.waitFor() != 0) {
                throw new IOException("本机打包失败（tar 非零退出）");
            }
            drain(channel.getInvertedOut());
            channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), UPLOAD_TIMEOUT_MILLIS);
            Integer exit = channel.getExitStatus();
            if (exit == null || exit != 0) {
                throw new IOException("远端解包失败（exit=" + exit + "）: " + snippet(readAll(channel.getInvertedErr())));
            }
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.UPLOAD, RemoteDeployFailureCode.UPLOAD_FAILED,
                    "上传 " + entry + " 失败: " + messageOf(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Aborted(RemoteDeployStage.UPLOAD, RemoteDeployFailureCode.UPLOAD_FAILED, "上传被打断");
        } finally {
            if (tar != null) {
                tar.destroy();
            }
            if (channel != null) {
                channel.close(true);
            }
        }
    }

    /** 经隧道轮询 {@code /startup/ready}；期间远端进程退出就立刻停手，不等满超时。 */
    private void waitReady(ClientSession session, String profile, String baseUrl) throws Aborted {
        long deadline = System.currentTimeMillis() + READY_TIMEOUT_MILLIS;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        int polls = 0;
        while (System.currentTimeMillis() < deadline) {
            try {
                HttpResponse<Void> response = http.send(
                        HttpRequest.newBuilder(URI.create(baseUrl + "/startup/ready"))
                                .timeout(Duration.ofSeconds(2)).GET().build(),
                        HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() == 200) {
                    return;
                }
                if (response.statusCode() != 503) {
                    throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.READY_TIMEOUT,
                            "隧道后面不是 LingXi 后端: HTTP " + response.statusCode());
                }
            } catch (IOException e) {
                // 端口刚开、转发未成或后端还在起：继续等
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Aborted(RemoteDeployStage.WAIT_READY, RemoteDeployFailureCode.READY_TIMEOUT,
                        "等待就绪被打断");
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

    private JsonNode fetchIdentity(String baseUrl) throws Aborted {
        try {
            HttpResponse<String> response = HttpClient.newHttpClient().send(
                    HttpRequest.newBuilder(URI.create(baseUrl + "/remote/identity"))
                            .timeout(Duration.ofSeconds(5)).GET().build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() != 200) {
                throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                        "读取远端后端身份失败: HTTP " + response.statusCode());
            }
            JsonNode data = json.readTree(response.body()).path("data");
            if (data.isMissingNode() || !data.hasNonNull("instanceId")) {
                throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                        "远端后端身份响应缺少 instanceId");
            }
            return data;
        } catch (IOException e) {
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                    "读取远端后端身份失败: " + messageOf(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Aborted(RemoteDeployStage.BOOTSTRAP, RemoteDeployFailureCode.IDENTITY_UNAVAILABLE,
                    "读取身份被打断");
        }
    }

    // ------------------------------------------------------------------ 远端命令执行

    private record ExecResult(int exitStatus, String stdout) {
    }

    /** 执行一条必须在成功的命令：非零退出或通道错误按给定阶段与失败码上报。 */
    private String execRequired(ClientSession session, String command, RemoteDeployStage stage,
                                RemoteDeployFailureCode code, String action) throws Aborted {
        ExecResult result;
        try {
            result = exec(session, command, EXEC_TIMEOUT_MILLIS, null);
        } catch (IOException e) {
            throw new Aborted(stage, code, action + "失败: " + messageOf(e));
        }
        if (result.exitStatus() != 0) {
            throw new Aborted(stage, code, action + "失败: " + snippet(result.stdout()));
        }
        return result.stdout();
    }

    /** 只读探测类命令：失败按空串处理，不改变流程走向。 */
    private String execQuiet(ClientSession session, String command) {
        try {
            return exec(session, command, EXEC_TIMEOUT_MILLIS, null).stdout();
        } catch (IOException e) {
            log.debug("远端只读命令失败: {}", messageOf(e));
            return "";
        }
    }

    private ExecResult exec(ClientSession session, String command, long timeoutMillis, byte[] stdin)
            throws IOException {
        ChannelExec channel = session.createExecChannel(command);
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        try {
            channel.open().verify(timeoutMillis, TimeUnit.MILLISECONDS);
            if (stdin != null) {
                try (OutputStream remoteIn = channel.getInvertedIn()) {
                    remoteIn.write(stdin);
                }
            }
            try (InputStream out = channel.getInvertedOut()) {
                out.transferTo(stdout);
            }
            channel.waitFor(EnumSet.of(ClientChannelEvent.CLOSED), timeoutMillis);
            Integer exit = channel.getExitStatus();
            return new ExecResult(exit == null ? -1 : exit, stdout.toString(StandardCharsets.UTF_8));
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
            throw new IOException("写远端文件失败: " + snippet(result.stdout()));
        }
    }

    private static void drain(InputStream stream) throws IOException {
        try (stream) {
            stream.transferTo(OutputStream.nullOutputStream());
        }
    }

    private static String readAll(InputStream stream) {
        try (stream) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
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
            return json.readValue(trimmed, LocalBackendBundle.Manifest.class);
        } catch (IOException e) {
            log.debug("远端 manifest 无法解析，按未安装处理: {}", messageOf(e));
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

    private static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private static void sleepQuietly(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static RemoteDeployResult failure(String target, String remoteRoot, RemoteDeployStage stage,
                                              RemoteDeployFailureCode code, String message) {
        return new RemoteDeployResult(target, remoteRoot, null, null, null, null, null, null,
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
