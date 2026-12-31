package com.summit.lx.shared.host;

import com.summit.lx.workflow.infrastructure.harness.FrameworkHostProcessRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 机器标识：客户端拿它和后端比对来判断同机，取不到或取错都会静默降级成云端模式，
 * 所以「当前平台能算出来」「各平台解析出的值真的是那个标识」都必须是能红的断言。
 *
 * <p>平台命令本机只能跑一个，解析逻辑因此按输出文本测试：注入固定 stdout，
 * 断言解析结果与客户端 {@code host-identity.cjs} 算出的是同一个指纹。</p>
 */
class HostIdentityTest {

    @TempDir
    Path temporary;

    /** 与前端 tests/hostIdentity.test.cjs 共用的固定向量来源。 */
    private static final String VECTOR_GUID = "3f2504e0-4f89-11d3-9a0c-0305e82c3301";
    private static final String VECTOR_ID = "d1bfaf4aff653cb2";
    /** 真实 ioreg 输出的节选：键名与取值各一对引号，中间夹 {@code  =  }。 */
    private static final String PLATFORM_UUID = "9F4C8B2B-3F0A-5D4E-8C2A-1B7E6D5A4F31";
    private static final String IOREG_SAMPLE = """
            {
              "IOPlatformSerialNumber" = "C02ABCDEFGHI"
              "IOPlatformUUID" = "%s"
              "IOPlatformSystemSleepPolicy" = "0x0"
            }
            """.formatted(PLATFORM_UUID);

    @Test
    void producesStableShortFingerprintOnSupportedPlatform() {
        // 平台命令由固定输出注入：受限环境（如安全策略禁止 reg.exe）下也能验证完整解析与缓存链路。
        HostIdentity identity = HostIdentity.withCommandRunner(command -> platformOutput(), System.getProperty("os.name", ""));
        String id = identity.id();

        assertNotNull(id, "本机取不到机器标识，同机判定会整体降级为云端模式");
        assertEquals(16, id.length());
        assertTrue(id.matches("[0-9a-f]{16}"), "对外只暴露哈希前缀，不得输出原始机器 GUID");
        assertEquals(id, identity.id(), "同一进程内必须复用缓存值");
    }

    /** 当前平台命令的固定输出；Linux 直接读 /etc/machine-id，不使用命令输出。 */
    private static String platformOutput() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            return "HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography\r\n"
                    + "    MachineGuid    REG_SZ    " + VECTOR_GUID + "\r\n";
        }
        if (os.contains("mac")) {
            return IOREG_SAMPLE;
        }
        return null;
    }

    @Test
    void fingerprintMatchesSharedVector() {
        // 固定向量与前端 tests/hostIdentity.test.cjs 同步：两侧算法必须得到同一个值。
        assertEquals(VECTOR_ID, HostIdentity.fingerprint(" " + VECTOR_GUID + " "));
    }

    @Test
    void readsPlatformUuidOnMac() {
        HostIdentity identity = HostIdentity.withCommandRunner(command -> IOREG_SAMPLE, "Mac OS X");

        assertEquals(HostIdentity.fingerprint(PLATFORM_UUID), identity.id(),
                "macOS 必须取到真正的 IOPlatformUUID：取成键名与取值之间的 = 会让同机永远判不上");
    }

    @Test
    void yieldsNoPlatformUuidWhenIoregOutputLacksTheKey() {
        HostIdentity identity = HostIdentity.withCommandRunner(command -> "{\n  \"IOPlatformSerialNumber\" = \"C02\"\n}", "Mac OS X");

        assertNull(identity.id());
        assertNull(identity.id(), "取不到也要缓存，不能每轮重试系统命令");
    }

    @Test
    void yieldsNoIdentityWhenTheCommandIsUnavailable() {
        assertNull(HostIdentity.withCommandRunner(command -> null, "Mac OS X").id());
        assertNull(HostIdentity.withCommandRunner(command -> null, "Windows 11").id());
    }

    @Test
    void extractsMachineGuidFromRegistryOutput() {
        String output = "\r\nHKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography\r\n"
                + "    MachineGuid    REG_SZ    " + VECTOR_GUID + "\r\n\r\n";

        assertEquals(VECTOR_ID, HostIdentity.fingerprint(HostIdentity.extractWindowsGuid(output)));
    }

    @Test
    void ignoresUnusableCommandOutput() {
        assertNull(HostIdentity.extractWindowsGuid(null));
        assertNull(HostIdentity.extractWindowsGuid("    MachineGuid    REG_SZ    "));
        assertNull(HostIdentity.extractWindowsGuid("HKEY_LOCAL_MACHINE\\SOFTWARE\\Microsoft\\Cryptography"));
        assertNull(HostIdentity.extractPlatformUuid(null));
        assertNull(HostIdentity.extractPlatformUuid(""));
        assertNull(HostIdentity.extractPlatformUuid("  \"IOPlatformUUID\" = \"\""));
    }

    @Test
    void boundsTheChildProcessByTheGivenTimeout() {
        assumeTrue(isWindows(), "用 cmd 的 ping 造一个必然超时的子进程，验证超时真的生效");
        long startedAt = System.nanoTime();

        String output = HostIdentity.execute(new FrameworkHostProcessRunner(),
                new String[]{"cmd", "/c", "ping -n 10 127.0.0.1"}, 300);
        long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;

        assertNull(output);
        assertTrue(elapsedMillis < 3000,
                "超时必须真能打断：卡在管道读取上会一直等到子进程自然结束，那这条就形同虚设");
    }

    @Test
    void returnsStdoutOnlyOnZeroExit() {
        assumeTrue(isWindows(), "命令行语法按 Windows 验证");

        HostProcessRunner runner = new FrameworkHostProcessRunner();
        assertTrue(HostIdentity.execute(runner, new String[]{"cmd", "/c", "echo 3f25"}, 5000).contains("3f25"));
        assertNull(HostIdentity.execute(runner, new String[]{"cmd", "/c", "exit 1"}, 5000), "非零退出不能当成功输出");
        assertNull(HostIdentity.execute(runner, new String[]{"lingxi-missing-binary"}, 5000), "命令不存在也回 null");
    }

    @Test
    void readsFirstNonEmptyMachineIdFile() throws IOException {
        Path empty = Files.writeString(temporary.resolve("machine-id-empty"), "");
        Path real = Files.writeString(temporary.resolve("machine-id"), "abc123\n");

        assertEquals("abc123", HostIdentity.firstMachineIdFile(new String[]{empty.toString(), real.toString()}),
                "空文件不能当成标识，继续试下一个候选");
        assertEquals("abc123", HostIdentity.firstMachineIdFile(
                new String[]{temporary.resolve("missing").toString(), real.toString()}));
        assertNull(HostIdentity.firstMachineIdFile(new String[]{empty.toString()}));
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
