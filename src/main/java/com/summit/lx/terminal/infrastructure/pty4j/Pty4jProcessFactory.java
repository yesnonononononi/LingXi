package com.summit.lx.terminal.infrastructure.pty4j;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;
import com.summit.lx.terminal.application.port.PtyProcessFactory;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 {@code pty4j} 的伪终端进程工厂实现。
 */
@Slf4j
@Component
public class Pty4jProcessFactory implements PtyProcessFactory {

    private final Pty4jNativeBootstrap nativeBootstrap;

    public Pty4jProcessFactory(Pty4jNativeBootstrap nativeBootstrap) {
        this.nativeBootstrap = nativeBootstrap;
    }

    @Override
    public PtyHandle spawn(PtySpawnRequest request) throws IOException {
        nativeBootstrap.ensureReady();
        PtyProcess process = new PtyProcessBuilder(request.command())
                .setEnvironment(request.environment())
                .setDirectory(request.directory())
                .setInitialColumns(request.cols())
                .setInitialRows(request.rows())
                .setConsole(false)
                .setRedirectErrorStream(true)
                .setUseWinConPty(true)
                .start();
        return new Pty4jHandle(process);
    }

    private static final class Pty4jHandle implements PtyHandle {
        private final PtyProcess process;
        private final AtomicBoolean terminated = new AtomicBoolean(false);

        private Pty4jHandle(PtyProcess process) {
            this.process = process;
        }

        @Override
        public long pid() {
            return process.pid();
        }

        @Override
        public InputStream outputStream() {
            return process.getInputStream();
        }

        @Override
        public OutputStream inputStream() {
            return process.getOutputStream();
        }

        @Override
        public void resize(int cols, int rows) {
            if (!terminated.get() && process.isAlive()) {
                process.setWinSize(new WinSize(cols, rows));
            }
        }

        @Override
        public int waitFor() throws InterruptedException {
            return process.waitFor();
        }

        @Override
        public boolean isAlive() {
            return !terminated.get() && process.isAlive();
        }

        @Override
        public void terminateTree() {
            if (!terminated.compareAndSet(false, true)) {
                return;
            }
            // 先关闭 stdin 发 EOF，再按由深到浅强杀子孙进程树，防止 Windows ConPTY 残留孤儿进程。
            closeQuietly(process.getOutputStream());
            try {
                List<ProcessHandle> descendants = process.toHandle().descendants()
                        .sorted(Comparator.comparingLong(ProcessHandle::pid).reversed())
                        .toList();
                for (ProcessHandle child : descendants) {
                    try {
                        child.destroyForcibly();
                    } catch (RuntimeException ignored) {
                        // 子进程可能已在枚举后自行退出。
                    }
                }
            } catch (RuntimeException e) {
                log.debug("枚举 PTY 子进程树失败: pid={}, error={}", process.pid(), e.getMessage());
            }
            try {
                process.destroyForcibly();
            } catch (RuntimeException ignored) {
                // 主进程已退出。
            }
            closeQuietly(process.getInputStream());
            closeQuietly(process.getErrorStream());
        }

        private static void closeQuietly(AutoCloseable closeable) {
            if (closeable == null) {
                return;
            }
            try {
                closeable.close();
            } catch (Exception ignored) {
                // 已断开的管道忽略关闭异常。
            }
        }
    }
}
