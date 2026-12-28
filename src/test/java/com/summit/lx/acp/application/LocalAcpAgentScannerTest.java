package com.summit.lx.acp.application;

import com.summit.lx.acp.application.LocalAcpAgentScanner.DiscoveredPeer;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpPeerRepository;
import com.summit.lx.shared.host.HostCommandResolver;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LocalAcpAgentScannerTest {

    @TempDir
    Path tempDir;

    @Test
    void detectsNativeAndAdapterAgentsAndMarksAlreadyAdded() throws Exception {
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.createFile(bin.resolve("agy.exe"));
        Files.createFile(bin.resolve("codex.cmd"));
        Files.createFile(bin.resolve("npx.cmd"));

        AcpPeerRepository repository = mock(AcpPeerRepository.class);
        when(repository.findAll()).thenReturn(List.of(
                AcpPeer.builder()
                        .id(1L)
                        .peerKey("my-agy")
                        .name("My Antigravity")
                        .command("D:\\llm-cli\\antigravity\\agy.exe")
                        .args(List.of("acp"))
                        .build()
        ));

        Map<String, DiscoveredPeer> byKey = scan(repository, bin);

        DiscoveredPeer gemini = byKey.get("gemini-cli");
        assertFalse(gemini.detected());
        assertFalse(gemini.alreadyAdded());
        assertNull(gemini.commandPath());
        assertNull(gemini.hostCliPath());
        assertNull(gemini.missingPrerequisite());

        DiscoveredPeer agy = byKey.get("antigravity");
        assertTrue(agy.detected());
        assertTrue(agy.alreadyAdded(), "按命令基名匹配已登记的 agy.exe");
        assertEquals("agy", agy.command());
        assertEquals(List.of("acp"), agy.args());
        assertEquals(bin.resolve("agy.exe").toString(), agy.commandPath());
        assertNull(agy.hostCliPath(), "原生模式不依赖宿主 CLI");
        assertNull(agy.missingPrerequisite());

        DiscoveredPeer claude = byKey.get("claude-code");
        assertFalse(claude.detected(), "仅有 npx 但未安装 claude CLI 时不应误报");
        assertNull(claude.hostCliPath(), "宿主 CLI 未安装时无路径可报");
        assertNull(claude.missingPrerequisite(), "宿主 CLI 都没装时不提示缺少前置运行时");

        DiscoveredPeer codex = byKey.get("codex");
        assertTrue(codex.detected());
        assertFalse(codex.alreadyAdded());
        assertEquals("npx", codex.command());
        assertEquals(List.of("-y", "@agentclientprotocol/codex-acp"), codex.args());
        assertEquals(bin.resolve("npx.cmd").toString(), codex.commandPath());
        assertEquals(bin.resolve("codex.cmd").toString(), codex.hostCliPath());
        assertNull(codex.missingPrerequisite());
    }

    @Test
    void prefersDirectAdapterBinaryAndReportsMissingNpxWhenOnlyHostCliExists() throws Exception {
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.createFile(bin.resolve("claude-agent-acp.exe"));
        Files.createFile(bin.resolve("codex.exe"));

        Map<String, DiscoveredPeer> byKey = scan(repositoryWith(), bin);

        DiscoveredPeer claude = byKey.get("claude-code");
        assertTrue(claude.detected());
        assertFalse(claude.alreadyAdded());
        assertEquals("claude-agent-acp", claude.command());
        assertEquals(List.of(), claude.args());
        assertEquals(bin.resolve("claude-agent-acp.exe").toString(), claude.commandPath());
        assertNull(claude.hostCliPath(), "直接命中适配器二进制时不需要宿主 CLI");
        assertNull(claude.missingPrerequisite());

        DiscoveredPeer codex = byKey.get("codex");
        assertFalse(codex.detected(), "缺少 npx 时回落链路拉不起来");
        assertNull(codex.commandPath(), "npx 未安装时 command 解析不到可执行文件");
        assertEquals(bin.resolve("codex.exe").toString(), codex.hostCliPath());
        assertEquals("npx", codex.missingPrerequisite());
    }

    @Test
    void marksDirectAdapterBinaryHitAsAlreadyAdded() throws Exception {
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.createFile(bin.resolve("codex-acp.exe"));

        AcpPeerRepository repository = repositoryWith(peer(1L, "my-codex", "codex-acp", List.of()));

        DiscoveredPeer codex = scan(repository, bin).get("codex");
        assertTrue(codex.detected());
        assertTrue(codex.alreadyAdded(), "已登记命令的基名与适配器二进制同名");
        assertEquals(bin.resolve("codex-acp.exe").toString(), codex.commandPath());
    }

    @Test
    void detectsAlreadyAddedByExactPeerKeyAliasOrAdapterArg() throws Exception {
        AcpPeerRepository repository = repositoryWith(
                peer(1L, "gemini", "custom-gemini-wrapper", List.of()),
                peer(2L, "team-claude", "npx", List.of("-y", "@agentclientprotocol/claude-agent-acp")),
                peer(3L, "antigravity", "/opt/vendor/agy-wrapper", List.of())
        );

        Map<String, DiscoveredPeer> byKey = scan(repository, Files.createDirectories(tempDir.resolve("bin")));

        assertTrue(byKey.get("gemini-cli").alreadyAdded(), "别名 peerKey 命中");
        assertTrue(byKey.get("claude-code").alreadyAdded(), "适配器包参数命中");
        assertTrue(byKey.get("antigravity").alreadyAdded(), "peerKey 与规格完全同名命中");
        assertFalse(byKey.get("codex").alreadyAdded());
    }

    @Test
    void posixModeRejectsNonExecutableFileNamedLikeCommand() throws Exception {
        Assumptions.assumeFalse(isWindows(),
                "Windows 文件系统没有 POSIX 执行位，isExecutable 对任意常规文件都为真，本用例只在类 Unix 平台执行");
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Path gemini = Files.createFile(bin.resolve("gemini"));
        Files.setPosixFilePermissions(gemini, PosixFilePermissions.fromString("rw-r--r--"));

        LocalAcpAgentScanner scanner = new LocalAcpAgentScanner(
                repositoryWith(), HostCommandResolver.of(false, Map.of("PATH", bin.toString())));

        DiscoveredPeer discovered = byKey(scanner).get("gemini-cli");
        assertFalse(discovered.detected());
        assertNull(discovered.commandPath());
    }

    private static Map<String, DiscoveredPeer> scan(AcpPeerRepository repository, Path bin) {
        LocalAcpAgentScanner scanner = new LocalAcpAgentScanner(
                repository, HostCommandResolver.of(true, Map.of("PATH", bin.toString())));
        return byKey(scanner);
    }

    private static Map<String, DiscoveredPeer> byKey(LocalAcpAgentScanner scanner) {
        return scanner.scan().stream()
                .collect(Collectors.toMap(DiscoveredPeer::peerKey, Function.identity()));
    }

    private static AcpPeerRepository repositoryWith(AcpPeer... peers) {
        AcpPeerRepository repository = mock(AcpPeerRepository.class);
        when(repository.findAll()).thenReturn(List.of(peers));
        return repository;
    }

    private static AcpPeer peer(long id, String peerKey, String command, List<String> args) {
        return AcpPeer.builder()
                .id(id)
                .peerKey(peerKey)
                .name(peerKey)
                .command(command)
                .args(args)
                .build();
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
