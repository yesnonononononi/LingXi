package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.domain.model.SshProbeResult;
import com.summit.lx.ssh.domain.model.SshProbeResult.FailureCode;
import com.summit.lx.ssh.domain.model.SshProbeResult.HostKeyStatus;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.config.keys.writer.openssh.OpenSSHKeyPairResourceWriter;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.auth.pubkey.AcceptAllPublickeyAuthenticator;
import org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshdHostProberTest {

    @TempDir
    Path workDir;

    private final SshdHostProber prober = new SshdHostProber();
    private SshServer server;
    private SshTarget target;
    private Path knownHostsFile;

    @AfterEach
    void stopServer() throws Exception {
        if (server != null) {
            server.stop(true);
        }
    }

    @Test
    void unknownHostKeyIsRejectedAndReported() throws Exception {
        startServer((username, key, session) -> true);

        // known_hosts 不存在就等于主机 key 未知：探测不代劳首次信任
        SshProbeResult result = prober.probe(target, knownHostsFile);

        assertFalse(result.ready());
        assertEquals(FailureCode.HOST_KEY_UNKNOWN, result.failure().code());
        assertEquals(HostKeyStatus.UNKNOWN, result.hostKeyStatus());
        assertTrue(result.hostKeyFingerprint().startsWith("SHA256:"));
    }

    @Test
    void knownHostKeyWithAuthorizedKeyIsReady() throws Exception {
        startServer((username, key, session) -> true);
        writeKnownHostEntry(hostKey());

        SshProbeResult result = prober.probe(target, knownHostsFile);

        assertTrue(result.ready(), () -> String.valueOf(result.failure()));
        assertEquals(HostKeyStatus.MATCHED, result.hostKeyStatus());
        assertTrue(result.banner().startsWith("SSH-2.0-"));
        assertTrue(result.hostKeyFingerprint().startsWith("SHA256:"));
    }

    @Test
    void knownHostKeyMismatchIsReportedSeparately() throws Exception {
        startServer((username, key, session) -> true);
        writeKnownHostEntry(generateKeyPair().getPublic());

        SshProbeResult result = prober.probe(target, knownHostsFile);

        assertFalse(result.ready());
        assertEquals(FailureCode.HOST_KEY_MISMATCH, result.failure().code());
        assertEquals(HostKeyStatus.MISMATCH, result.hostKeyStatus());
    }

    @Test
    void unauthorizedKeyFailsAuthentication() throws Exception {
        startServer((username, key, session) -> false);
        writeKnownHostEntry(hostKey());

        SshProbeResult result = prober.probe(target, knownHostsFile);

        assertFalse(result.ready());
        assertEquals(FailureCode.AUTH_FAILED, result.failure().code());
        assertEquals(HostKeyStatus.MATCHED, result.hostKeyStatus());
        assertNotNull(result.banner(), "认证失败也得带回对端标识串，用户才知道连到的是哪台");
    }

    @Test
    void missingIdentityFileIsReported() throws Exception {
        startServer((username, key, session) -> true);
        writeKnownHostEntry(hostKey());
        SshTarget noKey = new SshTarget(
                target.host(), target.port(), target.user(),
                List.of(workDir.resolve("absent_key").toString()), null);

        SshProbeResult result = prober.probe(noKey, knownHostsFile);

        assertFalse(result.ready());
        assertEquals(FailureCode.NO_IDENTITY, result.failure().code());
        assertTrue(result.failure().message().contains("absent_key"));
    }

    @Test
    void proxyJumpIsRejectedExplicitly() {
        SshProbeResult result = prober.probe(
                new SshTarget("127.0.0.1", 22, "probe", List.of(), "bastion"), knownHostsFile);

        assertEquals(FailureCode.PROXY_JUMP_UNSUPPORTED, result.failure().code());
        assertEquals(HostKeyStatus.NOT_REACHED, result.hostKeyStatus());
    }

    private void startServer(PublickeyAuthenticator authenticator) throws Exception {
        KeyPair clientKey = generateKeyPair();
        Path clientKeyFile = workDir.resolve("id_rsa_probe");
        try (OutputStream out = Files.newOutputStream(clientKeyFile)) {
            OpenSSHKeyPairResourceWriter.INSTANCE.writePrivateKey(clientKey, "probe", null, out);
        }
        SimpleGeneratorHostKeyProvider hostKeys =
                new SimpleGeneratorHostKeyProvider(workDir.resolve("server_host_key.ser"));
        hostKeys.setAlgorithm("RSA");
        server = SshServer.setUpDefaultServer();
        server.setHost("127.0.0.1");
        server.setPort(0);
        server.setKeyPairProvider(hostKeys);
        server.setPublickeyAuthenticator(authenticator);
        server.start();
        knownHostsFile = workDir.resolve("known_hosts");
        target = new SshTarget("127.0.0.1", server.getPort(), "probe",
                List.of(clientKeyFile.toString()), null);
    }

    private PublicKey hostKey() throws Exception {
        return server.getKeyPairProvider().loadKeys(null).iterator().next().getPublic();
    }

    private void writeKnownHostEntry(PublicKey key) throws Exception {
        String line = "[" + target.host() + "]:" + target.port() + " " + PublicKeyEntry.toString(key) + "\n";
        Files.writeString(knownHostsFile, line, StandardCharsets.UTF_8);
    }

    private static KeyPair generateKeyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }
}
