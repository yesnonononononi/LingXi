package com.summit.lx.workflow.application.chat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 随包 Python 段的契约测试。
 *
 * <p>这一段的价值全在「模型照着能执行」：路径必须是这台机器上真实存在的绝对路径，
 * 口径必须先宿主后随包，缺库与隔离模式这两条坑要一起说清，
 * 而这份安装没有随包 Python 时必须整段消失，不许给一个找不到的路径。</p>
 */
class BundledPythonPromptTest {

    /** 按真实落点造一份随包解释器文件，位置与 extraResources 的 {@code to} 一致。 */
    private static Path installPython(Path root, String directory) throws IOException {
        Path exe = root.resolve(directory).resolve(BundledPythonPrompt.PYTHON_EXE);
        Files.createDirectories(exe.getParent());
        Files.writeString(exe, "");
        return exe;
    }

    @Test
    void sectionCarriesTheInstalledPathAndTheHostFirstRule(@TempDir Path installRoot) throws IOException {
        Path exe = installPython(installRoot, BundledPythonPrompt.PACKAGED_PYTHON_DIRECTORY);

        String section = new BundledPythonPrompt(installRoot.toString()).load();

        assertTrue(section.startsWith("# Bundled Python"), "段落要有独立标题，便于在整段提示词里定位：" + section);
        assertTrue(section.contains(exe.toString()), "必须给出可执行的绝对路径：" + section);
        assertEquals(2, section.split(java.util.regex.Pattern.quote(exe.toString()), -1).length - 1,
                "路径要在「在哪」与 pip 命令两处都落地，模型不必自己拼：" + section);
        assertTrue(section.contains("Prefer the host's full Python"), "宿主有完整 Python 时不能用随包那份顶掉它：" + section);
        assertTrue(section.contains("pip install --user"), "缺库时给可执行的装包命令：" + section);
        assertTrue(section.contains("PYTHONPATH"), "必须说清隔离模式下 PYTHONPATH 不生效，否则模型会绕在环境变量上：" + section);
        assertFalse(section.endsWith("\n"), "段落末尾不能带换行，否则分段拼接会多出空行");
    }

    @Test
    void sectionFallsBackToTheStagedRuntimeInADevelopmentCheckout(@TempDir Path checkout) throws IOException {
        Path exe = installPython(checkout, BundledPythonPrompt.SOURCE_PYTHON_DIRECTORY);

        String section = new BundledPythonPrompt(checkout.toString()).load();

        assertTrue(section.contains(exe.toString()), "开发态要指向构建脚本的暂存目录：" + section);
    }

    @Test
    void sectionIsSkippedWhenNoBundledPythonExists(@TempDir Path emptyDirectory) {
        assertEquals("", new BundledPythonPrompt(emptyDirectory.toString()).load(),
                "没有随包解释器时整段不注入，不许写一个找不到的路径");
        assertEquals("", new BundledPythonPrompt("  ").load(), "拿不到安装位置时不注入，也不许抛异常");
        assertEquals("", new BundledPythonPrompt().load(), "无参构造（委派链路 defaults()）不注入");
    }
}
