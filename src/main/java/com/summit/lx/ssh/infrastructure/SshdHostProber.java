package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.application.SshPaths;
import com.summit.lx.ssh.application.port.SshHostProber;
import com.summit.lx.ssh.domain.model.SshProbeResult;
import com.summit.lx.ssh.domain.model.SshProbeResult.Failure;
import com.summit.lx.ssh.domain.model.SshProbeResult.FailureCode;
import com.summit.lx.ssh.domain.model.SshProbeResult.HostKeyStatus;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.apache.sshd.client.SshClient;
import org.apache.sshd.client.config.hosts.HostConfigEntryResolver;
import org.apache.sshd.client.config.hosts.KnownHostEntry;
import org.apache.sshd.client.keyverifier.KnownHostsServerKeyVerifier;
import org.apache.sshd.client.keyverifier.RejectAllServerKeyVerifier;
import org.apache.sshd.client.keyverifier.ServerKeyVerifier;
import org.apache.sshd.client.session.ClientSession;
import org.apache.sshd.client.session.ClientSession.ClientSessionEvent;
import org.apache.sshd.common.config.keys.FilePasswordProvider;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.digest.BuiltinDigests;
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;
import org.apache.sshd.common.session.Session;
import org.apache.sshd.common.session.SessionListener;
import org.apache.sshd.common.util.io.resource.PathResource;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.channels.InterruptedByTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 用 Apache MINA SSHD 做的探测实现：TCP 连通 → SSH 握手（校验 host key）→ 公钥认证。
 *
 * <p>为什么先单独探 TCP：不先把「主机不可达」和「协议/认证不对」分开，SSH 层只能给出一个笼统的失败，
 * 用户没法判断该去改网络还是改密钥。</p>
 *
 * <p>host key 校验是探测的一部分，不是可选项：未知指纹直接拒绝，不回写 known_hosts ——
 * 首次信任由用户确认，探测不代劳。</p>
 */
@Component
public class SshdHostProber implements SshHostProber {

    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final int HANDSHAKE_TIMEOUT_MILLIS = 10_000;
    private static final int AUTH_TIMEOUT_MILLIS = 10_000;
    private static final List<String> DEFAULT_IDENTITY_NAMES =
            List.of("id_ed25519", "id_ecdsa", "id_rsa", "id_dsa");

    private record ProbeContext(SshTarget target, Path knownHostsFile, long startedAt) {
    }

    @Override
    public SshProbeResult probe(SshTarget target, Path knownHostsFile) {
        long startedAt = System.nanoTime();
        if (target.proxyJump() != null) {
            return new SshProbeResult(target, null, null, HostKeyStatus.NOT_REACHED,
                    new Failure(FailureCode.PROXY_JUMP_UNSUPPORTED,
                            "暂不支持经跳板机探测: ProxyJump=" + target.proxyJump()),
                    elapsedMillis(startedAt));
        }
        SshProbeResult unreachable = checkReachable(target, startedAt);
        if (unreachable != null) {
            return unreachable;
        }
        KeyTrackingVerifier verifier = new KeyTrackingVerifier(
                new KnownHostsServerKeyVerifier(RejectAllServerKeyVerifier.INSTANCE, knownHostsFile));
        AtomicReference<Throwable> sessionFailure = new AtomicReference<>();
        SshClient client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(verifier);
        // 目标已是解析后的生效值：不让 sshd 再读一遍 ~/.ssh/config，避免两套解析口径
        client.setHostConfigEntryResolver(HostConfigEntryResolver.EMPTY);
        // 探测只使用显式加载到 session 的私钥，不让 sshd 后台扫描本机 ~/.ssh 默认私钥
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        client.addSessionListener(new SessionListener() {
            @Override
            public void sessionException(Session session, Throwable t) {
                sessionFailure.compareAndSet(null, t);
            }
        });
        ProbeContext context = new ProbeContext(target, knownHostsFile, startedAt);
        try {
            client.start();
            return connectAndAuthenticate(client, context, verifier, sessionFailure);
        } finally {
            if (client.isStarted()) {
                client.stop();
            }
        }
    }

    /** TCP 层单独先过一遍，才能把不可达的原因说准。返回 {@code null} 表示 TCP 已通。 */
    private SshProbeResult checkReachable(SshTarget target, long startedAt) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(target.host(), target.port()), CONNECT_TIMEOUT_MILLIS);
            return null;
        } catch (UnknownHostException e) {
            return tcpFailure(target, FailureCode.DNS_FAILED, "无法解析主机: " + target.host(), startedAt);
        } catch (SocketTimeoutException e) {
            return tcpFailure(target, FailureCode.CONNECT_TIMEOUT,
                    "TCP 连接超时: " + target.host() + ":" + target.port(), startedAt);
        } catch (ConnectException e) {
            return tcpFailure(target, FailureCode.CONNECT_REFUSED,
                    "TCP 连接被拒绝: " + target.host() + ":" + target.port(), startedAt);
        } catch (IOException e) {
            return tcpFailure(target, FailureCode.CONNECT_FAILED,
                    "TCP 连接失败: " + messageOf(e), startedAt);
        }
    }

    private static SshProbeResult tcpFailure(SshTarget target, FailureCode code, String message, long startedAt) {
        return new SshProbeResult(target, null, null, HostKeyStatus.NOT_REACHED,
                new Failure(code, message), elapsedMillis(startedAt));
    }

    private SshProbeResult connectAndAuthenticate(SshClient client, ProbeContext context,
                                                  KeyTrackingVerifier verifier,
                                                  AtomicReference<Throwable> sessionFailure) {
        SshTarget target = context.target();
        long startedAt = context.startedAt();
        ClientSession session;
        try {
            // 这里的 verify 只等到 TCP 连上：握手与主机 key 校验在密钥交换阶段完成
            session = client.connect(target.user(), target.host(), target.port())
                    .verify(CONNECT_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS)
                    .getSession();
        } catch (IOException e) {
            FailureCode code = causedByTimeout(e) ? FailureCode.HANDSHAKE_TIMEOUT : FailureCode.HANDSHAKE_FAILED;
            return new SshProbeResult(target, null, presentFingerprint(verifier), HostKeyStatus.NOT_REACHED,
                    new Failure(code, "无法建立 SSH 会话: " + messageOf(e)),
                    elapsedMillis(startedAt));
        }
        try {
            // 握手与主机 key 校验的等待单独计时：远端、大 host key 或首读 known_hosts 都比 TCP 慢
            Set<ClientSessionEvent> state = session.waitFor(
                    EnumSet.of(ClientSessionEvent.WAIT_AUTH, ClientSessionEvent.CLOSED), HANDSHAKE_TIMEOUT_MILLIS);
            if (!state.contains(ClientSessionEvent.WAIT_AUTH)) {
                return handshakeFailure(context, verifier, state, sessionFailure.get());
            }
            return authenticate(session, target, verifier, startedAt);
        } finally {
            session.close(true);
        }
    }

    /** 握手阶段失败要分清三件事：主机 key 被拒、host key 未知或变了、协议本身不通。 */
    private SshProbeResult handshakeFailure(ProbeContext context, KeyTrackingVerifier verifier,
                                            Set<ClientSessionEvent> state, Throwable sessionFailure) {
        SshTarget target = context.target();
        long startedAt = context.startedAt();
        KeyTrackingVerifier.Verdict verdict = verifier.verdict();
        String fingerprint = verdict == null ? null : fingerprint(verdict.key());
        if (verdict != null && !verdict.accepted()) {
            HostKeyStatus status = classifyHostKey(target, context.knownHostsFile());
            boolean changed = status == HostKeyStatus.MISMATCH;
            String prefix = changed ? "主机指纹与 known_hosts 记录不一致: " : "主机指纹未记录在 known_hosts: ";
            return new SshProbeResult(target, null, fingerprint, status,
                    new Failure(changed ? FailureCode.HOST_KEY_MISMATCH : FailureCode.HOST_KEY_UNKNOWN,
                            prefix + fingerprint),
                    elapsedMillis(startedAt));
        }
        boolean closed = state.contains(ClientSessionEvent.CLOSED);
        HostKeyStatus status = verdict != null && verdict.accepted()
                ? HostKeyStatus.MATCHED
                : HostKeyStatus.NOT_REACHED;
        if (closed && sessionFailure != null) {
            FailureCode code = causedByTimeout(sessionFailure)
                    ? FailureCode.HANDSHAKE_TIMEOUT
                    : FailureCode.HANDSHAKE_FAILED;
            return new SshProbeResult(target, null, fingerprint, status,
                    new Failure(code, "SSH 握手失败: " + messageOf(sessionFailure)),
                    elapsedMillis(startedAt));
        }
        return new SshProbeResult(target, null, fingerprint, status,
                new Failure(closed ? FailureCode.HANDSHAKE_FAILED : FailureCode.HANDSHAKE_TIMEOUT,
                        closed ? "SSH 握手失败：对端在密钥交换阶段关闭了连接" : "SSH 握手超时"),
                elapsedMillis(startedAt));
    }

    private SshProbeResult authenticate(ClientSession session, SshTarget target,
                                        KeyTrackingVerifier verifier, long startedAt) {
        String banner = session.getServerVersion();
        KeyTrackingVerifier.Verdict verdict = verifier.verdict();
        PublicKey serverKey = verdict != null ? verdict.key() : session.getServerKey();
        String fingerprint = fingerprint(serverKey);
        List<String> problems = new ArrayList<>();
        if (addIdentities(session, target, problems) == 0) {
            String message = problems.isEmpty() ? "找不到可用私钥" : "没有可用私钥: " + String.join("; ", problems);
            return new SshProbeResult(target, banner, fingerprint, HostKeyStatus.MATCHED,
                    new Failure(FailureCode.NO_IDENTITY, message), elapsedMillis(startedAt));
        }
        try {
            session.auth().verify(AUTH_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
        } catch (IOException e) {
            FailureCode code = causedByTimeout(e) ? FailureCode.AUTH_TIMEOUT : FailureCode.AUTH_FAILED;
            return new SshProbeResult(target, banner, fingerprint, HostKeyStatus.MATCHED,
                    new Failure(code, "公钥认证失败: " + messageOf(e)), elapsedMillis(startedAt));
        }
        return new SshProbeResult(target, banner, fingerprint, HostKeyStatus.MATCHED, null, elapsedMillis(startedAt));
    }

    private int addIdentities(ClientSession session, SshTarget target, List<String> problems) {
        int loaded = 0;
        for (Path keyFile : identityFiles(target)) {
            if (!Files.isRegularFile(keyFile)) {
                problems.add("私钥文件不存在: " + keyFile);
                continue;
            }
            try (InputStream input = Files.newInputStream(keyFile)) {
                Iterable<KeyPair> pairs = SecurityUtils.loadKeyPairIdentities(
                        session, new PathResource(keyFile), input, FilePasswordProvider.EMPTY);
                if (pairs == null) {
                    problems.add("私钥格式无法解析: " + keyFile);
                    continue;
                }
                for (KeyPair pair : pairs) {
                    session.addPublicKeyIdentity(pair);
                    loaded++;
                }
            } catch (IOException | GeneralSecurityException e) {
                problems.add("私钥加载失败(" + keyFile + "): " + messageOf(e));
            }
        }
        return loaded;
    }

    /**
     * 配置指定了私钥就只试它（带口令的私钥在探测阶段无法解锁，如实报错）；
     * 没指定才回退到 {@code ~/.ssh} 下的常规私钥名。
     */
    private static List<Path> identityFiles(SshTarget target) {
        if (!target.identityFiles().isEmpty()) {
            return target.identityFiles().stream().map(SshPaths::expandHome).map(Path::of).toList();
        }
        Path sshDir = SshPaths.sshDirectory();
        return DEFAULT_IDENTITY_NAMES.stream()
                .map(sshDir::resolve)
                .filter(Files::isRegularFile)
                .toList();
    }

    /** 被拒的 host key 是「known_hosts 里没有这台主机」还是「有记录但对不上」：两句话对应两种处置。 */
    private static HostKeyStatus classifyHostKey(SshTarget target, Path knownHostsFile) {
        if (!Files.isRegularFile(knownHostsFile)) {
            return HostKeyStatus.UNKNOWN;
        }
        try {
            boolean recorded = KnownHostEntry.readKnownHostEntries(knownHostsFile).stream()
                    .anyMatch(entry -> entry.isHostMatch(target.host(), target.port()));
            return recorded ? HostKeyStatus.MISMATCH : HostKeyStatus.UNKNOWN;
        } catch (IOException e) {
            return HostKeyStatus.UNKNOWN;
        }
    }

    private static String presentFingerprint(KeyTrackingVerifier verifier) {
        KeyTrackingVerifier.Verdict verdict = verifier.verdict();
        return verdict == null ? null : fingerprint(verdict.key());
    }

    private static String fingerprint(PublicKey key) {
        return key == null ? null : KeyUtils.getFingerPrint(BuiltinDigests.sha256, key);
    }

    /** 沿异常链识别超时类型：涵盖 MINA SSHD 包装的 {@code TimeoutException} 及常见 {@code IOException} 超时子类。 */
    private static boolean causedByTimeout(Throwable error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof TimeoutException
                    || cause instanceof SocketTimeoutException
                    || cause instanceof InterruptedByTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    private static long elapsedMillis(long startedAtNanos) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAtNanos);
    }

    /** 记下对端递来的主机 key 以及 known_hosts 校验的结论，供握手失败时区分原因。 */
    private static final class KeyTrackingVerifier implements ServerKeyVerifier {

        /**
         * 一次密钥交换的校验结论：key 与是否接受在同一次写入里发布，读侧不会看见「有 key 但没结论」。
         * 校验本身抛异常时结论保持为空，上层据此走「握手失败」而不是误判成未知主机。
         */
        private record Verdict(PublicKey key, boolean accepted) {
        }

        private final ServerKeyVerifier delegate;
        private volatile Verdict verdict;

        private KeyTrackingVerifier(ServerKeyVerifier delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean verifyServerKey(ClientSession session, SocketAddress remoteAddress, PublicKey serverKey) {
            boolean accepted = delegate.verifyServerKey(session, remoteAddress, serverKey);
            verdict = new Verdict(serverKey, accepted);
            return accepted;
        }

        private Verdict verdict() {
            return verdict;
        }
    }
}
