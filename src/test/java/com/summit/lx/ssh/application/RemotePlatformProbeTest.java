package com.summit.lx.ssh.application;

import com.summit.lx.ssh.application.RemotePlatformProbe.Platform;
import com.summit.lx.ssh.domain.model.RemoteDeployFailureCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RemotePlatformProbeTest {

    @Test
    void glibcLinuxWithJava21Passes() {
        Platform platform = RemotePlatformProbe.parse(String.join("\n",
                "os=Linux",
                "arch=x86_64",
                "ldd=ldd (Ubuntu GLIBC 2.35-0ubuntu3.7) 2.35",
                "tar=/usr/bin/tar",
                "java=openjdk version \"21.0.5\" 2024-10-15"));

        assertEquals("linux-x64", platform.platformKey());
        assertEquals("glibc", platform.libc());
        assertTrue(platform.hasTar());
        assertEquals(21, platform.javaMajor());
        assertTrue(platform.hasUsableJava());
        assertNull(RemotePlatformProbe.evaluate(platform));
    }

    @Test
    void muslWithoutUsableJavaIsRejectedButWithJavaIsAllowed() {
        Platform musl = RemotePlatformProbe.parse(String.join("\n",
                "os=Linux", "arch=x86_64", "ldd=musl libc (x86_64)", "tar=/bin/tar", "java="));

        assertEquals("musl", musl.libc());
        assertEquals(RemoteDeployFailureCode.UNSUPPORTED_LIBC, RemotePlatformProbe.evaluate(musl));

        Platform muslWithJava = RemotePlatformProbe.parse(String.join("\n",
                "os=Linux", "arch=x86_64", "ldd=musl libc (x86_64)", "tar=/bin/tar",
                "java=openjdk version \"21.0.5\" 2024-10-15"));
        assertNull(RemotePlatformProbe.evaluate(muslWithJava), "musl 上有系统 Java 就能跑，不该拒之门外");
    }

    @Test
    void missingTarAndUnknownArchitectureAreReportedSeparately() {
        Platform noTar = RemotePlatformProbe.parse("os=Linux\narch=x86_64\nldd=glibc\ntar=\njava=openjdk version \"21.0.5\"");
        assertEquals(RemoteDeployFailureCode.MISSING_TAR, RemotePlatformProbe.evaluate(noTar));

        Platform unknownArch = RemotePlatformProbe.parse("os=Linux\narch=armv7l\nldd=glibc\ntar=/bin/tar\njava=");
        assertNull(unknownArch.platformKey());
        assertEquals(RemoteDeployFailureCode.UNSUPPORTED_PLATFORM, RemotePlatformProbe.evaluate(unknownArch));
    }

    @Test
    void armAndDarwinUseTheSharedPlatformVocabulary() {
        assertEquals("linux-aarch64", RemotePlatformProbe.parse("os=Linux\narch=aarch64").platformKey());
        assertEquals("linux-aarch64", RemotePlatformProbe.parse("os=Linux\narch=arm64").platformKey());
        assertEquals("osx-arm64", RemotePlatformProbe.parse("os=Darwin\narch=arm64").platformKey());
        assertNull(RemotePlatformProbe.parse("os=MINGW64_NT-10.0\narch=x86_64").platformKey(),
                "Windows 不作为 SSH 远端目标");
    }

    @Test
    void legacyOneDotJavaVersionIsReadAsItsRealMajor() {
        Platform legacy = RemotePlatformProbe.parse("os=Linux\narch=x86_64\nldd=glibc\ntar=/bin/tar\njava=java version \"1.8.0_392\"");
        assertEquals(8, legacy.javaMajor());
        assertFalse(legacy.hasUsableJava());

        Platform seventeen = RemotePlatformProbe.parse("os=Linux\narch=x86_64\nldd=glibc\ntar=/bin/tar\njava=openjdk version \"17.0.2\" 2022-01-18");
        assertEquals(17, seventeen.javaMajor());
        assertFalse(seventeen.hasUsableJava(), "17 不够：后端与运行时镜像都按 21 起");
    }

    @Test
    void noisyShellOutputIsIgnored() {
        Platform platform = RemotePlatformProbe.parse(String.join("\n",
                "welcome to server",
                "os=Linux",
                "arch=x86_64",
                "ldd=ldd (GNU libc) 2.36",
                "tar=/usr/bin/tar",
                "java=openjdk version \"21.0.1\" 2023-10-17"));
        assertNull(RemotePlatformProbe.evaluate(platform));
    }
}
