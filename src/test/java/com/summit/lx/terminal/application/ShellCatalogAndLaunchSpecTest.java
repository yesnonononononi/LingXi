package com.summit.lx.terminal.application;

import com.summit.lx.terminal.domain.model.ShellDescriptor;
import com.summit.lx.terminal.domain.model.TerminalErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ShellCatalogAndLaunchSpecTest {

    @Test
    @DisplayName("Windows 候选项严格使用绝对路径，不走 PATH 查找")
    void windowsCatalogUsesAbsolutePathsOnly() {
        ShellCatalog catalog = new ShellCatalog(
                "windows",
                Map.of(
                        "ProgramFiles", "C:\\Program Files",
                        "SystemRoot", "C:\\Windows",
                        "COMSPEC", "C:\\Windows\\System32\\cmd.exe"
                ),
                path -> path.endsWith("cmd.exe")
        );

        List<ShellDescriptor> shells = catalog.listShells();
        assertEquals(List.of("pwsh", "powershell", "cmd"), shells.stream().map(ShellDescriptor::kind).toList());
        for (ShellDescriptor shell : shells) {
            assertTrue(Path.of(shell.path()).isAbsolute(), "Shell 路径必须是绝对路径: " + shell.path());
        }
        assertEquals("cmd", catalog.defaultShellKind());
        assertEquals("cmd", catalog.resolveShell("").kind());

        TerminalOperationException missing = assertThrows(
                TerminalOperationException.class,
                () -> catalog.resolveShell("pwsh"));
        assertEquals(TerminalErrorCode.SHELL_NOT_FOUND, missing.code());
    }

    @Test
    @DisplayName("环境构造补充 UTF-8 locale，同时保留用户显式配置")
    void buildEnvironmentRespectsUserLocale() {
        Map<String, String> filled = ShellLaunchSpec.buildEnvironment(Map.of("PATH", "C:\\Windows"));
        assertEquals(ShellLaunchSpec.UTF8_LOCALE, filled.get("LANG"));
        assertEquals("xterm-256color", filled.get("TERM"));
        assertEquals("C:\\Windows", filled.get("PATH"));

        Map<String, String> userLang = ShellLaunchSpec.buildEnvironment(Map.of("LANG", "zh_CN.GBK"));
        assertEquals("zh_CN.GBK", userLang.get("LANG"));

        Map<String, String> userLcAll = ShellLaunchSpec.buildEnvironment(Map.of("LC_ALL", "zh_CN.GBK"));
        assertNull(userLcAll.get("LANG"));
    }

    @Test
    @DisplayName("Windows Shell 启动参数包含 UTF-8 代码页切换")
    void buildCommandSetsUtf8CodePage() {
        ShellDescriptor cmd = new ShellDescriptor("cmd", "命令提示符", "C:\\Windows\\System32\\cmd.exe", true);
        assertArrayEquals(new String[]{cmd.path(), "/K", "chcp 65001>nul"}, ShellLaunchSpec.buildCommand(cmd));

        ShellDescriptor pwsh = new ShellDescriptor("pwsh", "PowerShell 7", "C:\\pwsh.exe", true);
        String[] pwshCmd = ShellLaunchSpec.buildCommand(pwsh);
        assertEquals("-NoLogo", pwshCmd[1]);
        assertEquals("-NoExit", pwshCmd[2]);
        assertTrue(pwshCmd[4].contains("chcp 65001"));
        assertTrue(pwshCmd[4].contains("[Console]::OutputEncoding=[System.Text.Encoding]::UTF8"));
    }
}
