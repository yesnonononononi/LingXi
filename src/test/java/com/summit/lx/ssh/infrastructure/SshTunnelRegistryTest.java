package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.domain.model.SshTarget;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.common.session.helpers.AbstractSession;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.server.SshServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 隧道台账的生命周期。
 *
 * <p>SSH 会话空闲一段时间会被断开，转发端口随之消失；台账里的条目若不同步摘掉，
 * 死隧道会越攒越多，而且每一条还各拖着一套没有收尾的客户端 IO 线程。</p>
 */
class SshTunnelRegistryTest {

    private static final String KEY = "tunnel@127.0.0.1:22/default";

    @TempDir
    Path workDir;

    private SshServer server;
    private final SshTunnelRegistry registry = new SshTunnelRegistry();

    @AfterEach
    void stopServer() throws Exception {
        registry.closeAll();
        if (server != null) {
            server.stop(true);
        }
    }

    @Test
    void sessionClosureEvictsItsTunnelEntryAndClosesThePort() throws Exception {
        SshTarget target = startServer();
        Path knownHosts = writtenKnownHosts(target);
        int port = registry.open(KEY, target, knownHosts, 8088);
        assertTrue(registry.holds(KEY), "刚打开的隧道必须挂在台账里");

        // 对端把会话断掉，等价于隧道空闲到点后被断开的那次断线
        for (AbstractSession session : server.getActiveSessions()) {
            session.close(true);
        }

        assertTrue(evictedWithinFiveSeconds(), "会话结束后台账里的死条目必须被摘掉");
        assertFalse(registry.holds(KEY));
        assertTrue(refusesConnections(port), "转发端口也要跟着关掉");
    }

    /** 起一台只收公钥认证的假 sshd，返回它的目标描述。 */
    private SshTarget startServer() throws Exception {
        KeyPairGenerator edGenerator = SecurityUtils.getKeyPairGenerator("Ed25519");
        KeyPair serverHostKey = edGenerator.generateKeyPair();
        KeyPair clientKey = edGenerator.generateKeyPair();
        Path clientKeyFile = workDir.resolve("id_ed25519_tunnel");
        try (OutputStream out = Files.newOutputStream(clientKeyFile)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(clientKey, "tunnel", null, out);
        }
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(KeyPairProvider.wrap(serverHostKey));
        server.setPublickeyAuthenticator((username, key, session) -> true);
        server.start();
        return new SshTarget("127.0.0.1", server.getPort(), "tunnel",
                List.of(clientKeyFile.toString()), null);
    }

    private Path writtenKnownHosts(SshTarget target) throws Exception {
        Path knownHosts = workDir.resolve("known_hosts");
        KeyPair hostKey = server.getKeyPairProvider().loadKeys(null).iterator().next();
        Files.writeString(knownHosts,
                "[" + target.host() + "]:" + target.port() + " "
                        + PublicKeyEntry.toString(hostKey.getPublic()) + "\n",
                StandardCharsets.UTF_8);
        return knownHosts;
    }

    private boolean evictedWithinFiveSeconds() throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            if (!registry.holds(KEY)) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }

    /** 该端口现在是否拒连；等一小会儿让本地监听撤掉。 */
    private static boolean refusesConnections(int port) throws InterruptedException {
        for (int i = 0; i < 100; i++) {
            try (Socket socket = new Socket()) {
                socket.connect(new InetSocketAddress("127.0.0.1", port), 200);
            } catch (IOException e) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }
}
