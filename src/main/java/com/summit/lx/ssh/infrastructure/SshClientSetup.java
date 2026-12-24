package com.summit.lx.ssh.infrastructure;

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
import org.apache.sshd.common.keyprovider.KeyIdentityProvider;

import java.io.IOException;
import java.net.SocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.PublicKey;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * SSH 客户端的公共装配：host key 严格校验、不二次读 ssh config、不后台扫描默认私钥。
 *
 * <p>这三点任何一处漂移都会让远端部署悄悄连到另一台主机上，所以探测与部署共用同一份装配。</p>
 */
final class SshClientSetup {

    private SshClientSetup() {
    }

    /** 新建未启动的客户端；调用方负责 {@code start()} 与 {@code stop()}。 */
    static SshClient newClient(ServerKeyVerifier verifier) {
        SshClient client = SshClient.setUpDefaultClient();
        client.setServerKeyVerifier(verifier);
        // 目标已是解析后的生效值：不让 sshd 再读一遍 ~/.ssh/config，避免两套解析口径
        client.setHostConfigEntryResolver(HostConfigEntryResolver.EMPTY);
        // 只使用显式加载到 session 的私钥，不让 sshd 后台扫描本机 ~/.ssh 默认私钥
        client.setKeyIdentityProvider(KeyIdentityProvider.EMPTY_KEYS_PROVIDER);
        return client;
    }

    /** 严格 host key 校验器：未知与不一致都拒绝，且不回写 known_hosts。 */
    static ServerKeyVerifier knownHostsVerifier(Path knownHostsFile) {
        return new KnownHostsServerKeyVerifier(RejectAllServerKeyVerifier.INSTANCE, knownHostsFile);
    }

    /**
     * 建立会话并完成公钥认证：连接、等握手、装私钥、验认证一次做完。
     *
     * <p>调用方负责关闭返回的会话；失败时已把半成品会话关掉，不留泄漏的连接。</p>
     */
    static ClientSession connect(SshClient client, SshTarget target, long timeoutMillis) throws IOException {
        ClientSession session = client.connect(target.user(), target.host(), target.port())
                .verify(timeoutMillis, TimeUnit.MILLISECONDS)
                .getSession();
        try {
            Set<ClientSessionEvent> state = session.waitFor(
                    EnumSet.of(ClientSessionEvent.WAIT_AUTH, ClientSessionEvent.CLOSED), timeoutMillis);
            if (!state.contains(ClientSessionEvent.WAIT_AUTH)) {
                throw new IOException(state.contains(ClientSessionEvent.CLOSED)
                        ? "SSH 握手失败：对端关闭连接或主机指纹被拒"
                        : "SSH 握手超时");
            }
            List<String> problems = new ArrayList<>();
            if (SshIdentityLoader.addIdentities(session, target, problems) == 0) {
                throw new IOException("没有可用私钥: " + String.join("; ", problems));
            }
            session.auth().verify(timeoutMillis, TimeUnit.MILLISECONDS);
            return session;
        } catch (IOException e) {
            session.close(true);
            throw e;
        }
    }

    /** 被拒的 host key 是「known_hosts 里没有这台主机」还是「有记录但对不上」。 */
    static HostKeyStatus classifyHostKey(SshTarget target, Path knownHostsFile) {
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

    /** 提取可读的异常信息；消息为空时退回异常类名。 */
    static String messageOf(Throwable error) {
        String message = error.getMessage();
        return message == null || message.isBlank() ? error.getClass().getSimpleName() : message;
    }

    /**
     * 只记结论的主机 key 校验器：部署路径不需要阶段归因，失败后据此分辨「主机 key 不对」与「认证失败」。
     */
    static final class RecordingVerifier implements ServerKeyVerifier {

        private final ServerKeyVerifier delegate;
        private volatile boolean rejectedKey;

        RecordingVerifier(ServerKeyVerifier delegate) {
            this.delegate = delegate;
        }

        @Override
        public boolean verifyServerKey(ClientSession session, SocketAddress remoteAddress, PublicKey serverKey) {
            boolean accepted = delegate.verifyServerKey(session, remoteAddress, serverKey);
            if (!accepted) {
                rejectedKey = true;
            }
            return accepted;
        }

        boolean rejectedKey() {
            return rejectedKey;
        }
    }
}
