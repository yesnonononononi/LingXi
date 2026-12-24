package com.summit.lx.ssh.application;

import com.summit.lx.ssh.application.SshConfigParser.Parsed;
import com.summit.lx.ssh.domain.model.SshConfigHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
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
                "    HostName 10.0.0.9")).hosts();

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
                "    HostName ignored.example.com")).hosts();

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
                "    User app")).hosts();

        assertEquals(List.of("app-server"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("app", hosts.get(0).user(), "通配块与否定块都不该给字面主机定值");
    }

    @Test
    void commentsQuotesAndEqualsSeparatorAreHandled() {
        Parsed parsed = SshConfigParser.parseLines(List.of(
                "# 注释行",
                "Host=eq-host",
                "  HostName=eq.example.com   # 行尾注释",
                "  User \"quoted user\"",
                "  IdentityFile ~/.ssh/id_a",
                "  IdentityFile ~/.ssh/id_b"));

        assertEquals(1, parsed.hosts().size());
        SshConfigHost host = parsed.hosts().get(0);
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
                "    User nextuser")).hosts();

        assertEquals(List.of("alt", "next"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("root", hosts.get(0).user());
        assertEquals(22, hosts.get(0).port(), "Match 块里的 Port 不能算到上一个 Host 头上");
        assertEquals("nextuser", hosts.get(1).user());
    }

    @Test
    void emptyKeywordLinesAreNotTreatedAsEmptyValues() {
        List<SshConfigHost> hosts = SshConfigParser.parseLines(List.of(
                "Host alt",
                "    User",
                "    HostName",
                "    Port")).hosts();

        assertEquals(1, hosts.size());
        SshConfigHost host = hosts.get(0);
        assertNull(host.user(), "只有关键字没有值的行不能当成「用户名是空串」");
        assertEquals("alt", host.hostName(), "HostName 没给值时回退别名");
        assertEquals(22, host.port());
    }

    @Test
    void invalidPortSkipsOnlyThatHostAndLeavesAWarning() {
        Parsed parsed = SshConfigParser.parseLines(List.of(
                "Host broken",
                "    Port not-a-number",
                "Host *",
                "    Port 2200",
                "Host ok",
                "    HostName ok.example.com"));

        assertEquals(List.of("ok"), parsed.hosts().stream().map(SshConfigHost::alias).toList());
        assertEquals(1, parsed.warnings().size());
        assertTrue(parsed.warnings().get(0).contains("broken"), parsed.warnings().get(0));
        assertTrue(parsed.warnings().get(0).contains("not-a-number"), parsed.warnings().get(0));
        assertTrue(parsed.skippedReason("broken").isPresent());
        assertEquals(2200, parsed.hosts().get(0).port());
    }

    @Test
    void invalidPortInTrailingWildcardSkipsOnlyHostsWithoutExplicitPortAndDeduplicatesWarning() {
        Parsed parsed = SshConfigParser.parseLines(List.of(
                "Host explicit",
                "    Port 2222",
                "Host fallback-a",
                "    HostName a.example.com",
                "Host fallback-b",
                "    HostName b.example.com",
                "Host *",
                "    Port bad-port"));

        assertEquals(List.of("explicit"), parsed.hosts().stream().map(SshConfigHost::alias).toList());
        assertEquals(2222, parsed.hosts().get(0).port());
        assertTrue(parsed.skippedReason("fallback-a").isPresent());
        assertTrue(parsed.skippedReason("fallback-b").isPresent());
        assertEquals(1, parsed.warnings().size(), () -> "通配块坏配置只应告警一次: " + parsed.warnings());
        assertTrue(parsed.warnings().get(0).contains("Host *"), parsed.warnings().get(0));
    }

    @Test
    void includeFilesAreExpandedInPlace(@TempDir Path dir) throws Exception {
        Path configDir = Files.createDirectories(dir.resolve("config.d"));
        Files.writeString(configDir.resolve("01-db.conf"),
                "Host db\n    HostName db.example.com\n", StandardCharsets.UTF_8);
        Path configFile = dir.resolve("config");
        Files.writeString(configFile,
                "Host alt\n    User root\nInclude config.d/*.conf\nHost tail\n", StandardCharsets.UTF_8);

        List<SshConfigHost> hosts = SshConfigParser.parse(configFile).hosts();

        assertEquals(List.of("alt", "db", "tail"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("root", hosts.get(0).user());
        assertEquals("db.example.com", hosts.get(1).hostName());
    }

    @Test
    void bomOnFirstLineDoesNotHideTheFirstHost(@TempDir Path dir) throws Exception {
        Path configFile = dir.resolve("config");
        Files.writeString(configFile, "\uFEFFHost alt\n    User root\n", StandardCharsets.UTF_8);

        List<SshConfigHost> hosts = SshConfigParser.parse(configFile).hosts();

        assertEquals(List.of("alt"), hosts.stream().map(SshConfigHost::alias).toList());
    }

    @Test
    void directoryLevelIncludeGlobIsReportedAsWarning(@TempDir Path dir) throws Exception {
        Files.createDirectories(dir.resolve("conf.d"));
        Path configFile = dir.resolve("config");
        Files.writeString(configFile,
                "Host alt\nInclude conf.d/*/extra.conf\nHost tail\n", StandardCharsets.UTF_8);

        Parsed parsed = SshConfigParser.parse(configFile);

        assertEquals(List.of("alt", "tail"), parsed.hosts().stream().map(SshConfigHost::alias).toList());
        assertEquals(1, parsed.warnings().size());
        assertTrue(parsed.warnings().get(0).contains("conf.d/*"));
    }

    @Test
    void includeGlobSkipsSubdirectories(@TempDir Path dir) throws Exception {
        Path configDir = Files.createDirectories(dir.resolve("config.d"));
        Files.createDirectories(configDir.resolve("nested"));
        Files.writeString(configDir.resolve("01-db.conf"),
                "Host db\n    HostName db.example.com\n", StandardCharsets.UTF_8);
        Path configFile = dir.resolve("config");
        Files.writeString(configFile, "Include config.d/*\n", StandardCharsets.UTF_8);

        Parsed parsed = SshConfigParser.parse(configFile);

        assertEquals(List.of("db"), parsed.hosts().stream().map(SshConfigHost::alias).toList());
        assertTrue(parsed.warnings().isEmpty());
    }

    @Test
    void absoluteIncludePathIsExpanded(@TempDir Path dir) throws Exception {
        Path extra = dir.resolve("extra.conf");
        Files.writeString(extra, "Host abs\n    HostName abs.example.com\n", StandardCharsets.UTF_8);
        Path otherDir = Files.createDirectories(dir.resolve("sub"));
        Path configFile = otherDir.resolve("config");
        Files.writeString(configFile, "Include " + extra.toAbsolutePath() + "\n", StandardCharsets.UTF_8);

        List<SshConfigHost> hosts = SshConfigParser.parse(configFile).hosts();

        assertEquals(List.of("abs"), hosts.stream().map(SshConfigHost::alias).toList());
        assertEquals("abs.example.com", hosts.get(0).hostName());
    }
}
