package com.summit.lx.git.infrastructure.process;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 宿主 git 版本判定：达标线（2.30）两侧与无法解析的输出各自给出可读结论。 */
class HostGitProbeTest {

    @Test
    void windowsSuffixVersionIsKeptAndAccepted() {
        HostGitProbe.HostGit git = HostGitProbe.parseVersion("git version 2.56.1.windows.2\n");

        assertTrue(git.available());
        assertEquals("2.56.1.windows.2", git.version());
        assertNull(git.reason());
    }

    @Test
    void versionBelowFloorIsUnavailableButStillReported() {
        HostGitProbe.HostGit git = HostGitProbe.parseVersion("git version 2.29.9");

        assertFalse(git.available());
        assertEquals("2.29.9", git.version());
        assertNotNull(git.reason());
    }

    @Test
    void unparsableOutputIsUnavailable() {
        HostGitProbe.HostGit git = HostGitProbe.parseVersion("fatal: not a git command");

        assertFalse(git.available());
        assertNull(git.version());
        assertNotNull(git.reason());
    }
}
