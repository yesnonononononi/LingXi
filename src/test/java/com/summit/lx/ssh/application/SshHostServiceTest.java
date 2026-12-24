package com.summit.lx.ssh.application;

import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.ssh.application.SshHostService.ProbeRequest;
import com.summit.lx.ssh.domain.model.SshProbeResult;
import com.summit.lx.ssh.domain.model.SshProbeResult.HostKeyStatus;
import com.summit.lx.ssh.domain.model.SshTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshHostServiceTest {

    @TempDir
    Path workDir;

    private final AtomicReference<SshTarget> probed = new AtomicReference<>();
    private final SshHostService service = new SshHostService((target, knownHosts) -> {
        probed.set(target);
        return new SshProbeResult(target, null, null, HostKeyStatus.NOT_REACHED, null, 0);
    });

    @Test
    void aliasResolvesThroughConfig() throws Exception {
        String configPath = writeConfig("Host alt\n    HostName us-dal02.altare.global\n"
                + "    Port 25436\n    User root\n    IdentityFile ~/.ssh/id_ed25519\n");

        service.probe(new ProbeRequest("alt", configPath));

        SshTarget target = probed.get();
        assertEquals("us-dal02.altare.global", target.host());
        assertEquals(25436, target.port());
        assertEquals("root", target.user());
        assertEquals(1, target.identityFiles().size());
    }

    @Test
    void unknownAliasFallsBackToRawHost() throws Exception {
        String configPath = writeConfig("Host alt\n    HostName us-dal02.altare.global\n");

        service.probe(new ProbeRequest("unknown-alias", configPath));

        assertEquals("unknown-alias", probed.get().host());
        assertEquals(22, probed.get().port());
    }

    @Test
    void rawTargetIsParsedDirectlyAndUserFallsBackToLocalUser() throws Exception {
        String configPath = writeConfig("Host alt\n    HostName us-dal02.altare.global\n");

        service.probe(new ProbeRequest(" root@10.0.0.9:2022 ", configPath));
        assertEquals("10.0.0.9", probed.get().host());
        assertEquals(2022, probed.get().port());
        assertEquals("root", probed.get().user());

        service.probe(new ProbeRequest("10.0.0.9", configPath));
        assertEquals(System.getProperty("user.name"), probed.get().user(), "没写用户时用本机用户名");
    }

    @Test
    void explicitMissingConfigIsRejectedForBothListingAndProbing() {
        String missing = workDir.resolve("no-ssh-config").toString();

        ClientException listing = assertThrows(ClientException.class, () -> service.listHosts(missing));
        assertTrue(listing.getMessage().contains("不存在"));

        assertThrows(ClientException.class, () -> service.probe(new ProbeRequest("root@10.0.0.9", missing)));
    }

    @Test
    void skippedAliasIsRejectedInsteadOfFallingBackToRawHost() throws Exception {
        String configPath = writeConfig("Host broken\n    Port not-a-number\n");

        ClientException error = assertThrows(ClientException.class,
                () -> service.probe(new ProbeRequest("broken", configPath)));

        assertTrue(error.getMessage().contains("broken"), error.getMessage());
        assertTrue(error.getMessage().contains("端口"), error.getMessage());
        assertNull(probed.get(), "坏配置别名不能降级成裸主机名发起探测");
    }

    @Test
    void rawTargetIsNotBlockedByCorruptConfigEncoding() throws Exception {
        Path badConfig = workDir.resolve("bad-utf8-config");
        Files.write(badConfig, new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0xC3});

        service.probe(new ProbeRequest("root@10.0.0.9:2222", badConfig.toString()));
        assertEquals("10.0.0.9", probed.get().host());
        assertEquals(2222, probed.get().port());

        assertThrows(ClientException.class,
                () -> service.probe(new ProbeRequest("some-alias", badConfig.toString())));
    }

    private String writeConfig(String content) throws Exception {
        Path file = workDir.resolve("ssh-config");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        return file.toString();
    }
}
