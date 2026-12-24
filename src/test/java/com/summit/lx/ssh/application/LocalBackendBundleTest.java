package com.summit.lx.ssh.application;

import com.summit.lx.shared.platform.PlatformId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocalBackendBundleTest {

    @TempDir
    Path installDir;

    @Test
    void locatesBundledBackendUnderResourcesAndReadsManifest() throws Exception {
        writeBundle(installDir.resolve("resources/backend"),
                """
                {"schemaVersion":1,"version":"0.0.35","protocolVersion":1,"platform":"linux-x64",
                 "jdkVersion":"21.0.12","appSha256":"app-sha","runtimeSha256":"runtime-sha",
                 "hasRuntime":true,"hasAppcds":true,"jvmArgs":["-Xmx768m"]}
                """);

        LocalBackendBundle bundle = LocalBackendBundle.locate(installDir);

        assertNotNull(bundle);
        assertEquals("linux-x64", bundle.manifest().platform());
        assertEquals("app-sha", bundle.manifest().appSha256());
        assertEquals("-Xmx768m", bundle.manifest().jvmArgs().get(0));
    }

    @Test
    void devRunWithoutBundleReturnsNull() {
        assertNull(LocalBackendBundle.locate(installDir), "开发态直跑没有随后端产物，不该猜一个目录出来");
        assertNull(LocalBackendBundle.locate(null));
    }

    @Test
    void devRunWithBuiltBundleUnderFrontendBuildIsLocated() throws Exception {
        writeBundle(installDir.resolve("frontend/build/backend/" + PlatformId.currentId()),
                """
                {"schemaVersion":1,"version":"0.0.35","protocolVersion":1,"platform":"win-x64",
                 "jdkVersion":"21.0.12","appSha256":"app-sha","runtimeSha256":"runtime-sha",
                 "hasRuntime":true,"hasAppcds":true,"jvmArgs":["-Xmx768m"]}
                """);

        LocalBackendBundle bundle = LocalBackendBundle.locate(installDir);

        assertNotNull(bundle);
        assertEquals("app-sha", bundle.manifest().appSha256());
    }

    @Test
    void installedManifestRecordsWhatWasActuallyInstalled() throws Exception {
        writeBundle(installDir.resolve("resources/backend"),
                """
                {"schemaVersion":1,"version":"0.0.35","protocolVersion":1,"platform":"win-x64",
                 "jdkVersion":"21.0.12","appSha256":"app-sha","runtimeSha256":"runtime-sha",
                 "hasRuntime":true,"hasAppcds":true,"jvmArgs":["-Xmx768m"]}
                """);
        LocalBackendBundle bundle = LocalBackendBundle.locate(installDir);

        LocalBackendBundle.Manifest systemJava = bundle.installedManifest("linux-x64", false);
        assertEquals("linux-x64", systemJava.platform(), "远端清单必须记录目标平台而非本机构建平台");
        assertNull(systemJava.runtimeSha256(), "用系统 Java 时远端没有 runtime 层，清单不能谎称有");
        assertFalse(systemJava.hasRuntime());
        assertFalse(systemJava.hasAppcds(), "远端不上传 app.jsa");
        assertEquals("app-sha", systemJava.appSha256());

        LocalBackendBundle.Manifest bundled = bundle.installedManifest("linux-x64", true);
        assertEquals("linux-x64", bundled.platform());
        assertEquals("runtime-sha", bundled.runtimeSha256());
        assertTrue(bundled.hasRuntime());
        assertFalse(bundled.hasAppcds(), "远端不上传 app.jsa，清单不能谎称有");
    }

    private static void writeBundle(Path stageDir, String manifestJson) throws Exception {
        Files.createDirectories(stageDir.resolve("app"));
        Files.writeString(stageDir.resolve("manifest.json"), manifestJson, StandardCharsets.UTF_8);
    }
}
