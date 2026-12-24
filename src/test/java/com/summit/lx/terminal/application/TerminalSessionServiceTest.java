package com.summit.lx.terminal.application;

import com.summit.lx.remote.application.RemoteCredentialResolver;
import com.summit.lx.remote.application.RemoteDeviceRevoked;
import com.summit.lx.shared.ws.DeviceWebSocketRegistry;
import com.summit.lx.terminal.application.port.PtyProcessFactory;
import com.summit.lx.terminal.domain.model.TerminalErrorCode;
import com.summit.lx.terminal.domain.model.TerminalExitInfo;
import com.summit.lx.terminal.domain.model.TerminalSessionSpec;
import com.summit.lx.terminal.infrastructure.pty4j.Pty4jNativeBootstrap;
import com.summit.lx.terminal.infrastructure.pty4j.Pty4jProcessFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.socket.WebSocketSession;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TerminalSessionServiceTest {

    @Test
    @DisplayName("全局与单设备并发配额生效，关闭后释放额度")
    void enforcesQuotaAndReleasesOnClose() {
        TerminalProperties props = new TerminalProperties(
                2, 1, Duration.ofSeconds(5), 1024, Duration.ofSeconds(20), null);
        ShellCatalog catalog = new ShellCatalog("windows", Map.of(), p -> p.endsWith("cmd.exe"));
        PtyProcessFactory factory = request -> new FakePtyHandle();
        TerminalSessionService service = new TerminalSessionService(props, catalog, factory);
        try {
            TerminalSessionService.TerminalSessionHandle s1 = service.open(
                    "dev-1", new TerminalSessionSpec("cmd", 80, 24, ""), noopListener());

            TerminalOperationException perDevice = assertThrows(
                    TerminalOperationException.class,
                    () -> service.open("dev-1", new TerminalSessionSpec("cmd", 80, 24, ""), noopListener()));
            assertEquals(TerminalErrorCode.SESSION_LIMIT_EXCEEDED, perDevice.code());

            TerminalSessionService.TerminalSessionHandle s2 = service.open(
                    "dev-2", new TerminalSessionSpec("cmd", 80, 24, ""), noopListener());
            TerminalOperationException global = assertThrows(
                    TerminalOperationException.class,
                    () -> service.open("dev-3", new TerminalSessionSpec("cmd", 80, 24, ""), noopListener()));
            assertEquals(TerminalErrorCode.SESSION_LIMIT_EXCEEDED, global.code());

            s1.close();
            assertEquals(1, service.activeCount());
            TerminalSessionService.TerminalSessionHandle s3 = service.open(
                    "dev-1", new TerminalSessionSpec("cmd", 80, 24, ""), noopListener());
            assertEquals(2, service.activeCount());
            s2.close();
            s3.close();
            assertEquals(0, service.activeCount());
        } finally {
            service.shutdown();
        }
    }

    @Test
    @DisplayName("信用窗口耗尽后暂停读取，收到 ack 后恢复推送")
    void flowControlPausesUntilAck() throws Exception {
        TerminalProperties props = new TerminalProperties(
                4, 4, Duration.ofSeconds(5), 8, Duration.ofSeconds(20), null);
        ShellCatalog catalog = new ShellCatalog("windows", Map.of(), p -> p.endsWith("cmd.exe"));
        FakePtyHandle fake = new FakePtyHandle();
        TerminalSessionService service = new TerminalSessionService(props, catalog, request -> fake);

        ByteArrayOutputStream received = new ByteArrayOutputStream();
        CountDownLatch firstWave = new CountDownLatch(1);
        CountDownLatch secondWave = new CountDownLatch(1);
        try {
            TerminalSessionService.TerminalSessionHandle handle = service.open(
                    "dev-1",
                    new TerminalSessionSpec("cmd", 80, 24, ""),
                    new TerminalSessionService.TerminalSessionListener() {
                        @Override
                        public void onOutput(byte[] chunk) {
                            synchronized (received) {
                                received.writeBytes(chunk);
                                if (received.size() >= 8) {
                                    firstWave.countDown();
                                }
                                if (received.size() >= 16) {
                                    secondWave.countDown();
                                }
                            }
                        }

                        @Override
                        public void onExit(TerminalExitInfo exitInfo) {
                        }
                    });

            fake.emit("0123456789ABCDEF".getBytes(StandardCharsets.UTF_8));
            assertTrue(firstWave.await(3, TimeUnit.SECONDS), "首波 8 字节应立即送达");
            assertFalse(secondWave.await(200, TimeUnit.MILLISECONDS), "未 ack 前不得越过 8 字节窗口继续下发");

            handle.ack(8);
            assertTrue(secondWave.await(3, TimeUnit.SECONDS), "收到 ack 后应恢复下发剩余 8 字节");
            assertEquals("0123456789ABCDEF", received.toString(StandardCharsets.UTF_8));
            handle.close();
        } finally {
            service.shutdown();
        }
    }

    @Test
    @DisplayName("设备撤销时通过 DeviceWebSocketRegistry 级联销毁对应终端会话")
    void deviceRevocationEvictsTerminalSession() throws IOException {
        DeviceWebSocketRegistry registry = new DeviceWebSocketRegistry();
        WebSocketSession ws = mock(WebSocketSession.class);
        when(ws.getId()).thenReturn("ws-1");
        when(ws.isOpen()).thenReturn(true);
        when(ws.getAttributes()).thenReturn(new HashMap<>(Map.of(
                RemoteCredentialResolver.DEVICE_ID_ATTRIBUTE, "mobile-1")));

        AtomicBoolean evicted = new AtomicBoolean(false);
        assertTrue(registry.register(ws, () -> evicted.set(true)));
        registry.onDeviceRevoked(new RemoteDeviceRevoked("mobile-1"));

        assertTrue(evicted.get());
        verify(ws).close();
        assertEquals(0, registry.activeCount());
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @DisplayName("真实 pty4j 在 Windows ConPTY 下可拉起 cmd 并输出 UTF-8 内容与正常退出")
    void realPty4jCmdSmokeTest(@TempDir Path tempDir) throws Exception {
        // Windows 上 JVM 会保持已加载 DLL 的文件句柄映射至进程退出，不能放进 JUnit @TempDir 否则清理阶段会报错。
        Path persistentNativeDir = Path.of(System.getProperty("java.io.tmpdir"), "lingxi-pty4j-test-native");
        TerminalProperties props = new TerminalProperties(
                4, 4, Duration.ofSeconds(5), 131_072, Duration.ofSeconds(20), persistentNativeDir);
        Pty4jProcessFactory factory = new Pty4jProcessFactory(new Pty4jNativeBootstrap(props));
        TerminalSessionService service = new TerminalSessionService(props, new ShellCatalog(), factory);

        StringBuilder output = new StringBuilder();
        CountDownLatch markerSeen = new CountDownLatch(1);
        CountDownLatch exited = new CountDownLatch(1);
        CopyOnWriteArrayList<TerminalExitInfo> exits = new CopyOnWriteArrayList<>();

        try {
            TerminalSessionService.TerminalSessionHandle handle = service.open(
                    "dev-smoke",
                    new TerminalSessionSpec("cmd", 100, 30, tempDir.toString()),
                    new TerminalSessionService.TerminalSessionListener() {
                        @Override
                        public void onOutput(byte[] chunk) {
                            String text = new String(chunk, StandardCharsets.UTF_8);
                            synchronized (output) {
                                output.append(text);
                                if (output.indexOf("LX-PTY4J-OK") >= 0) {
                                    markerSeen.countDown();
                                }
                            }
                        }

                        @Override
                        public void onExit(TerminalExitInfo exitInfo) {
                            exits.add(exitInfo);
                            exited.countDown();
                        }
                    });

            assertTrue(handle.pid() > 0);
            handle.write("echo LX-PTY4J-OK\r\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(markerSeen.await(10, TimeUnit.SECONDS), "应收到 cmd 输出: " + output);
            handle.resize(120, 36);
            handle.write("exit\r\n".getBytes(StandardCharsets.UTF_8));
            assertTrue(exited.await(10, TimeUnit.SECONDS), "cmd 应正常退出");
            assertEquals(1, exits.size());
        } finally {
            service.shutdown();
        }
    }

    private static TerminalSessionService.TerminalSessionListener noopListener() {
        return new TerminalSessionService.TerminalSessionListener() {
            @Override
            public void onOutput(byte[] chunk) {
            }

            @Override
            public void onExit(TerminalExitInfo exitInfo) {
            }
        };
    }

    private static final class FakePtyHandle implements PtyProcessFactory.PtyHandle {
        private final PipedOutputStream producer = new PipedOutputStream();
        private final PipedInputStream consumer;
        private final ByteArrayOutputStream stdin = new ByteArrayOutputStream();
        private final CountDownLatch exitLatch = new CountDownLatch(1);
        private final AtomicBoolean alive = new AtomicBoolean(true);

        private FakePtyHandle() throws IOException {
            this.consumer = new PipedInputStream(producer, 4096);
        }

        private void emit(byte[] data) throws IOException {
            producer.write(data);
            producer.flush();
        }

        @Override
        public long pid() {
            return 42L;
        }

        @Override
        public InputStream outputStream() {
            return consumer;
        }

        @Override
        public OutputStream inputStream() {
            return stdin;
        }

        @Override
        public void resize(int cols, int rows) {
        }

        @Override
        public int waitFor() throws InterruptedException {
            exitLatch.await();
            return 0;
        }

        @Override
        public boolean isAlive() {
            return alive.get();
        }

        @Override
        public void terminateTree() {
            alive.set(false);
            exitLatch.countDown();
            try {
                producer.close();
            } catch (IOException ignored) {
            }
            try {
                consumer.close();
            } catch (IOException ignored) {
            }
        }
    }
}
