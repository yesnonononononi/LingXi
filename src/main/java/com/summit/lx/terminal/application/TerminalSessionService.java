package com.summit.lx.terminal.application;

import com.summit.lx.terminal.application.port.PtyProcessFactory;
import com.summit.lx.terminal.domain.model.ShellDescriptor;
import com.summit.lx.terminal.domain.model.TerminalErrorCode;
import com.summit.lx.terminal.domain.model.TerminalExitInfo;
import com.summit.lx.terminal.domain.model.TerminalSessionSpec;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 交互式终端会话服务：负责并发配额、PTY 生命周期、虚拟线程读写泵与信用滑动窗口背压。
 */
@Slf4j
@Service
public class TerminalSessionService {

    /** 读缓冲大小：16KB 兼顾敲键低延迟与连续输出吞吐。 */
    private static final int READ_BUFFER_BYTES = 16 * 1024;
    /** 进程退出后等待读泵排空剩余输出的最长毫秒数。 */
    private static final long DRAIN_TIMEOUT_MILLIS = 200L;
    /** 未启用远程鉴权时用于配额归桶的内部键。 */
    private static final String DEFAULT_DEVICE_BUCKET = "__local__";

    private final TerminalProperties properties;
    private final ShellCatalog shellCatalog;
    private final PtyProcessFactory ptyProcessFactory;

    private final Map<String, ActiveSession> sessions = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> countByDevice = new ConcurrentHashMap<>();
    private final AtomicInteger totalCount = new AtomicInteger(0);
    private final AtomicLong sessionSeq = new AtomicLong(0L);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);

    public TerminalSessionService(TerminalProperties properties,
                                  ShellCatalog shellCatalog,
                                  PtyProcessFactory ptyProcessFactory) {
        this.properties = properties;
        this.shellCatalog = shellCatalog;
        this.ptyProcessFactory = ptyProcessFactory;
    }

    public TerminalProperties properties() {
        return properties;
    }

    /**
     * 按配额与 Shell 白名单启动一个新终端会话。
     *
     * @param deviceId 设备标识；关闭接入层时可为 {@code null}
     * @param spec     会话创建参数
     * @param listener 输出与退出回调
     * @return 活跃会话句柄
     */
    public TerminalSessionHandle open(String deviceId, TerminalSessionSpec spec, TerminalSessionListener listener) {
        if (shuttingDown.get()) {
            throw new TerminalOperationException(TerminalErrorCode.SESSION_LIMIT_EXCEEDED, "服务正在停机，暂不接受新终端会话");
        }
        ShellDescriptor shell = shellCatalog.resolveShell(spec.shell());
        String deviceBucket = normalizeDeviceBucket(deviceId);
        reserveQuota(deviceBucket);

        String sessionId = "term_" + sessionSeq.incrementAndGet();
        PtyProcessFactory.PtyHandle handle = null;
        try {
            String[] command = ShellLaunchSpec.buildCommand(shell);
            Map<String, String> env = ShellLaunchSpec.buildEnvironment(System.getenv());
            String cwd = ShellLaunchSpec.resolveWorkingDirectory(spec.cwd());
            handle = ptyProcessFactory.spawn(new PtyProcessFactory.PtySpawnRequest(
                    command, env, cwd, spec.cols(), spec.rows()));

            ActiveSession session = new ActiveSession(
                    sessionId, deviceBucket, shell, spec, handle, listener, properties.flowControlWindowBytes());
            sessions.put(sessionId, session);
            session.startPumps();
            log.info("启动终端会话: sessionId={}, device={}, shell={}, pid={}, total={}",
                    sessionId, deviceBucket, shell.kind(), handle.pid(), totalCount.get());
            return session;
        } catch (TerminalOperationException e) {
            releaseQuota(deviceBucket);
            if (handle != null) {
                handle.terminateTree();
            }
            throw e;
        } catch (IOException | RuntimeException e) {
            releaseQuota(deviceBucket);
            if (handle != null) {
                handle.terminateTree();
            }
            log.warn("启动终端会话失败: shell={}, error={}", shell.kind(), e.getMessage());
            throw new TerminalOperationException(TerminalErrorCode.SPAWN_FAILED,
                    "启动终端失败：" + e.getMessage(), e);
        }
    }

    /** 关闭并回收指定会话（幂等）。 */
    public void close(String sessionId) {
        if (sessionId == null || sessionId.isBlank()) {
            return;
        }
        ActiveSession removed = sessions.remove(sessionId);
        if (removed != null) {
            removed.terminate();
            releaseQuota(removed.deviceBucket);
            log.info("关闭终端会话: sessionId={}, total={}", sessionId, totalCount.get());
        }
    }

    /** 当前活跃终端会话数。 */
    public int activeCount() {
        return sessions.size();
    }

    /** 停机清理：拒绝新会话并强杀全部活跃 PTY 进程树。 */
    @PreDestroy
    public void shutdown() {
        shuttingDown.set(true);
        List<ActiveSession> snapshot = new ArrayList<>(sessions.values());
        sessions.clear();
        for (ActiveSession session : snapshot) {
            session.terminate();
            releaseQuota(session.deviceBucket);
        }
        countByDevice.clear();
    }

    private void reserveQuota(String deviceBucket) {
        int currentTotal = totalCount.incrementAndGet();
        if (currentTotal > properties.maxSessions()) {
            totalCount.decrementAndGet();
            throw new TerminalOperationException(TerminalErrorCode.SESSION_LIMIT_EXCEEDED,
                    "终端会话数已达全局上限（" + properties.maxSessions() + "）");
        }
        AtomicInteger deviceCounter = countByDevice.computeIfAbsent(deviceBucket, ignored -> new AtomicInteger(0));
        int currentDevice = deviceCounter.incrementAndGet();
        if (currentDevice > properties.maxSessionsPerDevice()) {
            deviceCounter.decrementAndGet();
            totalCount.decrementAndGet();
            throw new TerminalOperationException(TerminalErrorCode.SESSION_LIMIT_EXCEEDED,
                    "当前设备的终端会话数已达上限（" + properties.maxSessionsPerDevice() + "）");
        }
    }

    private void releaseQuota(String deviceBucket) {
        totalCount.updateAndGet(value -> Math.max(0, value - 1));
        countByDevice.computeIfPresent(deviceBucket, (ignored, counter) ->
                counter.decrementAndGet() <= 0 ? null : counter);
    }

    private static String normalizeDeviceBucket(String deviceId) {
        return deviceId == null || deviceId.isBlank() ? DEFAULT_DEVICE_BUCKET : deviceId.trim();
    }

    /** 终端会话异步事件回调。 */
    public interface TerminalSessionListener {
        void onOutput(byte[] chunk);

        void onExit(TerminalExitInfo exitInfo);
    }

    /** 暴露给接入层的活跃会话操作句柄。 */
    public interface TerminalSessionHandle {
        String sessionId();

        ShellDescriptor shell();

        long pid();

        int cols();

        int rows();

        int flowWindow();

        void write(byte[] data) throws IOException;

        void resize(int cols, int rows);

        void ack(int bytes);

        void close();
    }

    private final class ActiveSession implements TerminalSessionHandle {
        private final String sessionId;
        private final String deviceBucket;
        private final ShellDescriptor shell;
        private final int initialCols;
        private final int initialRows;
        private final PtyProcessFactory.PtyHandle handle;
        private final TerminalSessionListener listener;
        private final int flowWindow;
        private final int maxCredit;

        private final AtomicBoolean closed = new AtomicBoolean(false);
        private final AtomicBoolean exitNotified = new AtomicBoolean(false);
        private final Object writeLock = new Object();

        private final ReentrantLock creditLock = new ReentrantLock();
        private final Condition creditAvailable = creditLock.newCondition();
        private int availableCredit;

        private volatile Thread readThread;
        private volatile Thread waitThread;

        private ActiveSession(String sessionId, String deviceBucket, ShellDescriptor shell,
                              TerminalSessionSpec spec, PtyProcessFactory.PtyHandle handle,
                              TerminalSessionListener listener, int flowWindow) {
            this.sessionId = sessionId;
            this.deviceBucket = deviceBucket;
            this.shell = shell;
            this.initialCols = spec.cols();
            this.initialRows = spec.rows();
            this.handle = handle;
            this.listener = listener;
            this.flowWindow = flowWindow;
            this.maxCredit = flowWindow * 2;
            this.availableCredit = flowWindow;
        }

        private void startPumps() {
            readThread = Thread.ofVirtual().name("pty-read-" + sessionId).start(this::pumpOutput);
            waitThread = Thread.ofVirtual().name("pty-wait-" + sessionId).start(this::awaitExit);
        }

        private void pumpOutput() {
            byte[] buffer = new byte[READ_BUFFER_BYTES];
            InputStream stream = handle.outputStream();
            try {
                while (!closed.get()) {
                    int allowed = awaitCredit();
                    if (allowed <= 0 || closed.get()) {
                        break;
                    }
                    int readLimit = Math.min(buffer.length, allowed);
                    int count = stream.read(buffer, 0, readLimit);
                    if (count < 0) {
                        break;
                    }
                    if (count == 0) {
                        continue;
                    }
                    consumeCredit(count);
                    listener.onOutput(Arrays.copyOf(buffer, count));
                }
            } catch (IOException ignored) {
                // 会话关闭或子进程管道断开属正常结束路径。
            }
        }

        private void awaitExit() {
            Integer exitCode = null;
            try {
                exitCode = handle.waitFor();
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            // 等待读泵尽量把最后一批输出推完，避免 echo + exit 丢失尾行。
            Thread reader = readThread;
            if (reader != null && !closed.get()) {
                try {
                    reader.join(DRAIN_TIMEOUT_MILLIS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }
            if (!closed.get() && exitNotified.compareAndSet(false, true)) {
                TerminalSessionService.this.close(sessionId);
                listener.onExit(new TerminalExitInfo(exitCode, null));
            }
        }

        private int awaitCredit() {
            creditLock.lock();
            try {
                while (availableCredit <= 0 && !closed.get()) {
                    creditAvailable.await();
                }
                return closed.get() ? 0 : availableCredit;
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                return 0;
            } finally {
                creditLock.unlock();
            }
        }

        private void consumeCredit(int bytes) {
            creditLock.lock();
            try {
                availableCredit -= bytes;
            } finally {
                creditLock.unlock();
            }
        }

        @Override
        public void ack(int bytes) {
            if (bytes <= 0 || closed.get()) {
                return;
            }
            creditLock.lock();
            try {
                long next = (long) availableCredit + bytes;
                availableCredit = (int) Math.min(next, maxCredit);
                creditAvailable.signalAll();
            } finally {
                creditLock.unlock();
            }
        }

        @Override
        public void write(byte[] data) throws IOException {
            if (closed.get()) {
                throw new IOException("终端会话已关闭");
            }
            if (data == null || data.length == 0) {
                return;
            }
            synchronized (writeLock) {
                OutputStream out = handle.inputStream();
                out.write(data);
                out.flush();
            }
        }

        @Override
        public void resize(int cols, int rows) {
            if (closed.get() || cols <= 0 || rows <= 0) {
                return;
            }
            int safeCols = TerminalSessionSpec.clampDimension(
                    cols, initialCols, TerminalSessionSpec.MIN_COLS, TerminalSessionSpec.MAX_COLS);
            int safeRows = TerminalSessionSpec.clampDimension(
                    rows, initialRows, TerminalSessionSpec.MIN_ROWS, TerminalSessionSpec.MAX_ROWS);
            try {
                handle.resize(safeCols, safeRows);
            } catch (RuntimeException e) {
                log.debug("调整终端窗口尺寸失败: sessionId={}, error={}", sessionId, e.getMessage());
            }
        }

        @Override
        public void close() {
            TerminalSessionService.this.close(sessionId);
        }

        private void terminate() {
            if (!closed.compareAndSet(false, true)) {
                return;
            }
            creditLock.lock();
            try {
                creditAvailable.signalAll();
            } finally {
                creditLock.unlock();
            }
            handle.terminateTree();
            Thread reader = readThread;
            if (reader != null && reader != Thread.currentThread()) {
                reader.interrupt();
            }
            Thread waiter = waitThread;
            if (waiter != null && waiter != Thread.currentThread()) {
                waiter.interrupt();
            }
        }

        @Override
        public String sessionId() {
            return sessionId;
        }

        @Override
        public ShellDescriptor shell() {
            return shell;
        }

        @Override
        public long pid() {
            return handle.pid();
        }

        @Override
        public int cols() {
            return initialCols;
        }

        @Override
        public int rows() {
            return initialRows;
        }

        @Override
        public int flowWindow() {
            return flowWindow;
        }
    }
}
