package com.summit.lx.ssh.application;

import com.summit.lx.ssh.domain.model.SshConfigHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshConfigParserTest {

    @Test
    void listsLiteralHostsWithEffectiveOptions() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "Host alt",
                "    HostName us-dal02.altare.global",
                "    Port 25436",
                "    User root",
                "    IdentityFile ~/.ssh/id_ed25519",
                "",
                "Host db",
                "    HostName 10.0.0.9"));

        assertEquals(List.of("alt", "db"), hosts.stream().map(SshConfigHost::alias).toList());
        SshConfigHost alt = hosts.get(0);
        assertEquals("us-dal02.altare.global", alt.hostName());
        assertEquals("root", alt.user());
        assertEquals(25436, alt.port());
        assertEquals(List.of("~/.ssh/id_ed25519"), alt.identityFiles());
        assertNull(alt.proxyJump());

        SshConfigHost db = hosts.get(1);
        assertEquals("10.0.0.9", db.hostName());
        assertEquals(22, db.port(), "没写 Port 缺省 22");
        assertNull(db.user());
        assertTrue(db.identityFiles().isEmpty());
    }

    @Test
    void firstObtainedValueWinsAndWildcardBlockOnlySuppliesDefaults() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "Host alt",
                "    HostName first.example.com",
                "    User root",
                "Host cp",
                "    HostName cp.example.com",
                "Host *",
                "    User fallback",
                "    Port 2200",
                "    HostName ignored.example.com"));

        assertEquals(List.of("alt", "cp"), hosts.stream().map(SshConfigHost::alias).toList());
        SshConfigHost alt = hosts.get(0);
        assertEquals("first.example.com", alt.hostName());
        assertEquals("root", alt.user(), "主机块先取到值，通配块不覆盖");
        assertEquals(2200, alt.port(), "通配块补上缺省端口");
        SshConfigHost cp = hosts.get(1);
        assertEquals("cp.example.com", cp.hostName());
        assertEquals("fallback", cp.user());
    }

    @Test
    void patternsAndNegationsAreNotListedAsHosts() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "Host web-?",
                "    User web",
                "Host !bastion",
                "    User nobody",
                "Host app-server",
                "    User app"));

        assertEquals(List.of("app-server"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("app", hosts.get(0).user(), "通配块与否定块都不该给字面主机定值");
    }

    @Test
    void commentsQuotesAndEqualsSeparatorAreHandled() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "# 注释行",
                "Host=eq-host",
                "  HostName=eq.example.com   # 行尾注释",
                "  User \"quoted user\"",
                "  IdentityFile ~/.ssh/id_a",
                "  IdentityFile ~/.ssh/id_b"));

        assertEquals(1, hosts.size());
        SshConfigHost host = hosts.get(0);
        assertEquals("eq-host", host.alias());
        assertEquals("eq.example.com", host.hostName());
        assertEquals("quoted user", host.user());
        assertEquals(List.of("~/.ssh/id_a", "~/.ssh/id_b"), host.identityFiles(), "IdentityFile 是叠加的");
    }

    @Test
    void matchBlockOptionsAreDropped() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "Host alt",
                "    User root",
                "Match host internal.example.com",
                "    User matched",
                "    Port 9999",
                "Host next",
                "    User nextuser"));

        assertEquals(List.of("alt", "next"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("root", hosts.get(0).user());
        assertEquals(22, hosts.get(0).port(), "Match 块里的 Port 不能算到上一个 Host 头上");
        assertEquals("nextuser", hosts.get(1).user());
    }

    @Test
    void invalidPortIsRejected() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> SshConfigParser.parseLines(List.of("Host alt", "    Port not-a-number")));
        assertTrue(error.getMessage().contains("alt"));
    }

    @Test
    void includeFilesAreExpandedInPlace(@TempDir Path dir) throws Exception {
        Path configDir = Files.createDirectories(dir.resolve("config.d"));
        Files.writeString(configDir.resolve("01-db.conf"),
                "Host db\n    HostName db.example.com\n", StandardCharsets.UTF_8);
        Path configFile = dir.resolve("config");
        Files.writeString(configFile,
                "Host alt\n    User root\nInclude config.d/*.conf\nHost tail\n", StandardCharsets.UTF_8);

        List<SshConfigHost> hosts = SshConfigParser.parse(configFile);

        assertEquals(List.of("alt", "db", "tail"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("root", hosts.get(0).user());
        assertEquals("db.example.com", hosts.get(1).hostName());
    }
}
