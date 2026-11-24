package com.summit.dp.workspace;

import com.summit.dp.workflow.infrastructure.config.SandboxRuntimeLayout;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SandboxRuntimeLayoutTest {
    @TempDir Path temporary;

    @Test void movingInstallationChangesResolvedNode() {
        Path first = temporary.resolve("First Install");
        Path moved = temporary.resolve("Moved Install");
        SandboxRuntimeLayout original = SandboxRuntimeLayout.resolve(first);
        SandboxRuntimeLayout layout = SandboxRuntimeLayout.resolve(moved);
        Path runtime = moved.resolve("resources/runtime");
        assertNotEquals(original.nodeExecutable(), layout.nodeExecutable());
        assertEquals(runtime, layout.directory());
        assertEquals(runtime.resolve(layout.windows() ? "node/node.exe" : "node/node"), layout.nodeExecutable());
    }

    @Test void checkoutLayoutDoesNotDependOnPreparedRuntimeExisting() throws Exception {
        Path checkout = temporary.resolve("Moved Checkout");
        Files.createDirectories(checkout.resolve("frontend"));
        Files.writeString(checkout.resolve("frontend/package.json"), "{}");
        SandboxRuntimeLayout layout = SandboxRuntimeLayout.resolve(checkout);
        assertEquals(checkout.resolve("frontend/build/runtime"), layout.directory());
        assertFalse(Files.exists(layout.directory()));
    }

    @Test void windowsCommandPathStartsWithBundledNodeThenSystem32AndAppendsHostPath() {
        Path runtime = temporary.resolve("runtime");
        SandboxRuntimeLayout layout = new SandboxRuntimeLayout(runtime, true);
        String configured = layout.commandEnvironment(Map.of("LANG", "C.UTF-8")).get("PATH");
        String[] directories = configured.split(";");
        assertEquals(runtime.resolve("node").toString(), directories[0]);
        // 只有随包 Node：git 用宿主那份，所以不再有随包 git 目录（变异：把 git 目录加回来 → 本断言红）
        assertEquals(Path.of(System.getenv().getOrDefault("SystemRoot", "C:\\Windows"), "System32").toString(), directories[1]);
        // 宿主 PATH 追加在末尾：否则 docker / python / java / git 这类宿主安装的 CLI 在沙箱里
        // 一律 not recognized（自带 node 仍优先）。
        String inherited = System.getenv("PATH");
        if (inherited != null && !inherited.isBlank()) {
            assertTrue(configured.endsWith(inherited), "宿主 PATH 必须被追加，沙箱才能发现宿主 CLI");
        }
        assertEquals("C.UTF-8", layout.commandEnvironment(Map.of("LANG", "C.UTF-8")).get("LANG"));
        assertEquals(Map.of("Path", "custom"), layout.commandEnvironment(Map.of("Path", "custom")));
    }

    @Test void linuxCommandPathKeepsSystemCommandsAlongsideBundledNode() {
        Path runtime = temporary.resolve("runtime");
        SandboxRuntimeLayout layout = new SandboxRuntimeLayout(runtime, false);
        assertEquals(runtime.resolve("node/node"), layout.nodeExecutable());
        assertEquals(runtime.resolve("node") + ":/usr/bin:/bin",
                layout.commandEnvironment(Map.of()).get("PATH"));
    }
}
