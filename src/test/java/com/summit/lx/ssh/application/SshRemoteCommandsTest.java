package com.summit.lx.ssh.application;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SshRemoteCommandsTest {

    @Test
    void profileIsNormalizedAndOnlySafeNamesAreAccepted() {
        assertEquals("default", SshRemoteCommands.normalizeProfile(null));
        assertEquals("default", SshRemoteCommands.normalizeProfile("  "));
        assertEquals("ops-1", SshRemoteCommands.normalizeProfile(" ops-1 "));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.normalizeProfile("a/b"));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.normalizeProfile(".."));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.normalizeProfile("a b"));
        assertEquals("$HOME/.lingxi-remote/default", SshRemoteCommands.remoteRoot("default"));
    }

    @Test
    void rootIsCreatedPrivateAndUnpackedFromStdin() {
        String prepare = SshRemoteCommands.prepareRoot("ops");
        assertTrue(prepare.contains("umask 077"));
        assertTrue(prepare.contains("chmod 700"));
        assertTrue(prepare.contains("\"$HOME/.lingxi-remote/ops\""));
        assertTrue(prepare.contains("/app") && prepare.contains("/logs"));
    }

    @Test
    void replaceLayerStagesAndSwapsAtomicallyAndRejectsUnknownLayers() {
        String cmd = SshRemoteCommands.replaceLayerFromStdin("ops", "app");
        assertTrue(cmd.contains(".incoming-app"));
        assertTrue(cmd.contains("tar -xzf - -C \"$tmp\""));
        assertTrue(cmd.contains("test -d \"$tmp/app\""));
        assertTrue(cmd.contains("rm -rf \"$HOME/.lingxi-remote/ops\"/app"));
        assertTrue(cmd.contains("mv \"$tmp/app\" \"$HOME/.lingxi-remote/ops\"/app"));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.replaceLayerFromStdin("ops", "../x"));
    }

    @Test
    void writeFileUsesAtomicTempMoveAndValidatesName() {
        String cmd = SshRemoteCommands.writeFile("ops", "manifest.json");
        assertTrue(cmd.contains("cat > \"$HOME/.lingxi-remote/ops\"/manifest.json.tmp"));
        assertTrue(cmd.contains("mv -f \"$HOME/.lingxi-remote/ops\"/manifest.json.tmp \"$HOME/.lingxi-remote/ops\"/manifest.json"));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.writeFile("ops", "../escape"));
        assertThrows(IllegalArgumentException.class, () -> SshRemoteCommands.writeFile("ops", "a/b"));
    }

    @Test
    void wrapPosixQuotesCommandForSh() {
        assertEquals("sh -c 'echo '\\''hi'\\'''", SshRemoteCommands.wrapPosix("echo 'hi'"));
    }

    @Test
    void startDetachesFromTheExecChannelAndBindsLoopbackOnly() {
        String start = SshRemoteCommands.start("default", "./runtime/bin/java",
                List.of("-Xmx768m", "-Duser.language=zh"), 18088);

        assertTrue(start.contains("nohup ./runtime/bin/java '-Xmx768m' '-Duser.language=zh'"), start);
        assertTrue(start.contains("-jar app/app.jar"));
        assertTrue(start.contains("--server.address=127.0.0.1"), "远端后端只能绑回环");
        assertTrue(start.contains("--server.port=18088"));
        assertTrue(start.contains("--lingxi.home=\"$HOME/.lingxi-remote/default\""), "单根 lingxi.home 是远端隔离的关键");
        assertTrue(start.contains("</dev/null"), "不关 stdin 的进程会把 SSH exec 通道挂住");
        assertTrue(start.contains(">> \"$HOME/.lingxi-remote/default\"/logs/backend-stdout.log 2>&1"));
        assertTrue(start.contains("echo $! > \"$HOME/.lingxi-remote/default\"/backend.pid"), "pid 文件是幂等与停机的依据");
    }

    @Test
    void stopEscalatesFromTermToKillAndClearsPidFile() {
        String stop = SshRemoteCommands.stop("default");

        assertTrue(stop.contains("kill -TERM"));
        assertTrue(stop.contains("kill -KILL"));
        assertTrue(stop.contains("rm -f \"$pidfile\""));
        assertTrue(stop.contains("$( (ps -eo pid,args"), "子 shell 命令替换必须与左括号留空，避免被解析为算术展开");
        assertTrue(!stop.replace("i=$((i+1))", "").contains("$(("),
                "除循环自增外不应出现 $((");
        assertTrue(stop.contains("LX_ROOT=\"$HOME/.lingxi-remote/default\""));
        assertTrue(stop.contains("--lingxi.home="));
        assertTrue(stop.contains("!seen[$0]++"));
    }

    @Test
    void probeReusesTheSingleProbeCommand() {
        assertEquals(RemotePlatformProbe.COMMAND, SshRemoteCommands.probe());
    }

    @Test
    void shellQuoteKeepsSingleQuotesLiteral() {
        assertEquals("'a b'", SshRemoteCommands.shellQuote("a b"));
        assertEquals("'it'\\''s'", SshRemoteCommands.shellQuote("it's"));
    }

    @Test
    void configSyncCommandsArePrivateAndValidateNamesAndStamps() {
        String check = SshRemoteCommands.hasRemoteConfig("ops", List.of("settings.json", "models.json"));
        assertTrue(check.contains("/config/settings.json") && check.contains("/config/models.json"));
        assertTrue(check.contains("found=present"));

        assertThrows(IllegalArgumentException.class,
                () -> SshRemoteCommands.hasRemoteConfig("ops", List.of("../secret")));
        assertThrows(IllegalArgumentException.class,
                () -> SshRemoteCommands.readRemoteConfigFile("ops", "a/b.json"));

        String backup = SshRemoteCommands.backupRemoteConfig("ops", "20261224-130000-001", List.of("models.json"));
        assertTrue(backup.contains("umask 077"));
        assertTrue(backup.contains("chmod 700"));
        assertTrue(backup.contains("/config/.backup/sync-20261224-130000-001"));
        assertTrue(backup.contains("tail -n +4"));
        assertThrows(IllegalArgumentException.class,
                () -> SshRemoteCommands.backupRemoteConfig("ops", "../bad", List.of("models.json")));

        String unpack = SshRemoteCommands.unpackConfigFromStdin("ops");
        assertTrue(unpack.contains("umask 077"));
        assertTrue(unpack.contains("chmod 700"));
        assertTrue(unpack.contains("tar -xzf - -C \"$HOME/.lingxi-remote/ops\"/config"));
    }
}
