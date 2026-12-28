package com.summit.lx.shared.host;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HostCommandResolverTest {

    @TempDir
    Path tempDir;

    @Test
    void windowsResolvesExeAndCmdWithQuotedDirsAndCaseInsensitivePathKey() throws Exception {
        Path binA = Files.createDirectories(tempDir.resolve("bin a"));
        Path binB = Files.createDirectories(tempDir.resolve("bin-b"));
        Path agyExe = Files.createFile(binA.resolve("agy.exe"));
        Path codexCmd = Files.createFile(binB.resolve("codex.cmd"));

        HostCommandResolver resolver = HostCommandResolver.of(
                true, Map.of("Path", "\"" + binA + "\";" + binB));

        assertEquals(Optional.of(agyExe), resolver.resolve("agy"));
        assertEquals(Optional.of(codexCmd), resolver.resolve("codex"));
        assertEquals(Optional.empty(), resolver.resolve("gemini"));
        assertEquals(Optional.empty(), resolver.resolve("   "), "空白命令名不参与解析");
        assertEquals(Optional.empty(), resolver.resolve(null), "null 命令名不参与解析");
        assertTrue(resolver.isWindows());
        assertFalse(HostCommandResolver.of(false, Map.of()).isWindows());
    }

    @Test
    void windowsPrefersExeOverCmdAndBatInTheSameDirectory() throws Exception {
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Path npxExe = Files.createFile(bin.resolve("npx.exe"));
        Files.createFile(bin.resolve("npx.cmd"));
        Files.createFile(bin.resolve("npx.bat"));

        HostCommandResolver resolver = HostCommandResolver.of(true, Map.of("PATH", bin.toString()));

        assertEquals(Optional.of(npxExe), resolver.resolve("npx"));
        assertEquals(Optional.empty(), resolver.resolve("pnpm"), "未被 PATH 覆盖的命令判未命中");
    }

    @Test
    void posixIgnoresDirectoryNamedLikeCommand() throws Exception {
        Assumptions.assumeFalse(isWindows(),
                "Windows 盘符路径含 ':'，无法表达 POSIX 的 PATH 分隔语义，本用例只在类 Unix 平台执行");
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Files.createDirectories(bin.resolve("gemini"));

        HostCommandResolver resolver = HostCommandResolver.of(false, Map.of("PATH", bin.toString()));

        assertTrue(resolver.resolve("gemini").isEmpty(), "同名目录不是可执行文件");
    }

    @Test
    void posixRequiresExecutableBit() throws Exception {
        Assumptions.assumeFalse(isWindows(), "Windows 文件系统没有 POSIX 执行位，本用例只在类 Unix 平台执行");
        Path bin = Files.createDirectories(tempDir.resolve("bin"));
        Path cli = Files.createFile(bin.resolve("claude"));
        Files.setPosixFilePermissions(cli, PosixFilePermissions.fromString("rw-r--r--"));

        HostCommandResolver resolver = HostCommandResolver.of(false, Map.of("PATH", bin.toString()));

        assertTrue(resolver.resolve("claude").isEmpty(), "无执行位的同名文件不算可执行命令");
        Files.setPosixFilePermissions(cli, PosixFilePermissions.fromString("rwxr-xr-x"));
        assertEquals(Optional.of(cli), resolver.resolve("claude"));
    }

    @Test
    void stripQuotesTrimsAndUnwrapsOneQuoteLayer() {
        assertEquals("", HostCommandResolver.stripQuotes(null));
        assertEquals("", HostCommandResolver.stripQuotes("   "));
        assertEquals("C:\\Program Files\\node", HostCommandResolver.stripQuotes("\"C:\\Program Files\\node\""));
        assertEquals("plain", HostCommandResolver.stripQuotes("  plain  "));
        assertEquals("\"only-leading", HostCommandResolver.stripQuotes("\"only-leading"));
        assertEquals("", HostCommandResolver.stripQuotes("\"\""), "成对空引号同样解成空串");
    }

    @Test
    void normalizedCommandBaseKeepsBaseNameWithoutWindowsExtension() {
        assertEquals("", HostCommandResolver.normalizedCommandBase(null));
        assertEquals("", HostCommandResolver.normalizedCommandBase("  "));
        assertEquals("agy", HostCommandResolver.normalizedCommandBase("D:\\llm-cli\\antigravity\\agy.EXE"));
        assertEquals("codex", HostCommandResolver.normalizedCommandBase("\"C:\\bin\\codex.cmd\""));
        assertEquals("npx", HostCommandResolver.normalizedCommandBase("npx"), "无扩展名命令原样保留");
        assertEquals("my-wrapper", HostCommandResolver.normalizedCommandBase("/usr/local/bin/my-wrapper"));
        assertEquals("npx", HostCommandResolver.normalizedCommandBase("/npx"), "分隔符在首位时只取最后一段");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
