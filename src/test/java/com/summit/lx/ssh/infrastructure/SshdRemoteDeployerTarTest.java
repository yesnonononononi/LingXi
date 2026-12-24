package com.summit.lx.ssh.infrastructure;

import com.summit.lx.ssh.application.LocalBackendBundle;
import com.summit.lx.ssh.application.RemotePlatformProbe;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshdRemoteDeployerTarTest {

    @TempDir
    Path stageDir;

    @Test
    void writeTarGzUsesPosixPathsAndPreservesBinExecuteMode() throws Exception {
        Path binDir = stageDir.resolve("runtime/bin");
        Path libDir = stageDir.resolve("runtime/lib");
        Files.createDirectories(binDir);
        Files.createDirectories(libDir);
        Files.writeString(binDir.resolve("java"), "#!/bin/sh\n", StandardCharsets.UTF_8);
        Files.writeString(libDir.resolve("modules"), "data", StandardCharsets.UTF_8);

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        SshdRemoteDeployer.writeTarGz(stageDir, "runtime", out);

        Map<String, Integer> modes = new HashMap<>();
        try (GzipCompressorInputStream gzip = new GzipCompressorInputStream(new ByteArrayInputStream(out.toByteArray()));
             TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
            TarArchiveEntry entry;
            while ((entry = tar.getNextEntry()) != null) {
                assertFalse(entry.getName().contains("\\"), "tar 路径必须使用 POSIX 斜杠: " + entry.getName());
                modes.put(entry.getName(), entry.getMode() & 0777);
            }
        }

        assertTrue(modes.containsKey("runtime/"));
        assertEquals(0755, modes.get("runtime/bin/java"));
        assertEquals(0644, modes.get("runtime/lib/modules"));
    }

    @Test
    void localRuntimeIsRejectedOnMuslOrWhenRuntimeDirIsMissing() throws Exception {
        LocalBackendBundle.Manifest manifest = new LocalBackendBundle.Manifest(
                1, "0.0.35", 1, "linux-x64", "app-sha", "rt-sha", true, false, List.of("-Xmx768m"));
        LocalBackendBundle withoutRuntime = new LocalBackendBundle(stageDir, manifest);
        RemotePlatformProbe.Platform glibc =
                new RemotePlatformProbe.Platform("Linux", "x86_64", "linux-x64", "glibc", true, null);
        RemotePlatformProbe.Platform musl =
                new RemotePlatformProbe.Platform("Linux", "x86_64", "linux-x64", "musl", true, 21);

        assertFalse(SshdRemoteDeployer.isLocalRuntimeUsable(withoutRuntime, glibc),
                "缺少 runtime 目录时不能判为可用");

        Files.createDirectories(stageDir.resolve("runtime/bin"));
        assertTrue(SshdRemoteDeployer.isLocalRuntimeUsable(withoutRuntime, glibc));
        assertFalse(SshdRemoteDeployer.isLocalRuntimeUsable(withoutRuntime, musl),
                "同为 linux-x64 时也不得把 glibc runtime 推到 musl 主机");
    }
}
