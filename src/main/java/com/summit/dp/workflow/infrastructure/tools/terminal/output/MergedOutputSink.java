package com.summit.dp.workflow.infrastructure.tools.terminal.output;

import com.summit.core.runtime.ProcessOutputListener;

/**
 * 把命令输出增量合并成批推给界面。
 *
 * <p><b>为什么必须合并、并且不能就地推送</b>：框架在读取子进程输出的线程上回调
 * {@link #onOutput(String)}，那条线程一旦被拖慢，子进程的管道就会写满、命令直接卡住；而 SSE 是同步写
 * 套接字。所以这里只在内存里追加，真正的推送交给自己的虚拟线程定期取走。</p>
 *
 * <p><b>每批都带绝对偏移</b>：偏移是本批首字符在整条输出里的下标，界面因此可以和快照对齐 ——
 * 中途打开面板时先取快照 {@code [0, len)}，随后只追加 {@code offset >= len} 的部分，
 * 既不会重复也不会漏。没有偏移时，「先快照、再增量」必然要么重放要么断档。</p>
 *
 * <p><b>预算与快照一致</b>：累计推送满 {@code budgetChars} 后不再推送，界面不会因为一条无限输出的
 * 命令而无限增长；被截断的部分由终态的 {@code truncated} 标记交代。</p>
 *
 * <p><b>不抛异常</b>：界面推不出去不是命令失败的理由——框架会把监听器异常当成命令失败并杀掉进程。</p>
 *
 * <p>前台工具调用与后台任务共用本类：两者只在下游与预算上不同，合并、偏移和收口语义没有区别。</p>
 */
public final class MergedOutputSink implements ProcessOutputListener, AutoCloseable {

    /** 合并窗口：界面能接受的刷新频率远低于进程的输出速度。 */
    public static final long DEFAULT_FLUSH_MILLIS = 100;

    /** 增量下游：{@code offset} 是本批首字符在整条输出中的下标。 */
    @FunctionalInterface
    public interface DeltaConsumer {
        void accept(long offset, String chunk);
    }

    private final DeltaConsumer target;
    private final long budgetChars;
    private final StringBuilder pending = new StringBuilder();
    private final Thread flusher;
    private volatile boolean closed;
    private long published;

    /**
     * @param target      接收合并后增量的下游（生产环境是 SSE 推送）
     * @param budgetChars 累计推送上限，与快照的预算保持一致
     * @param flushMillis 合并窗口
     */
    public MergedOutputSink(DeltaConsumer target, long budgetChars, long flushMillis) {
        this.target = target;
        this.budgetChars = budgetChars;
        this.flusher = Thread.ofVirtual().name("command-output-flusher").start(() -> flushLoop(flushMillis));
    }

    @Override
    public void onOutput(String text) {
        if (text.isEmpty()) return;
        synchronized (pending) {
            if (closed || published + pending.length() >= budgetChars) return;
            pending.append(text);
        }
    }

    @Override
    public void close() {
        // 置位与 onOutput 的「检查 + 追加」共用同一把锁：关掉之后不再接受输出这件事必须是确定的，
        // 不能靠 volatile 的写顺序去赌读取线程的时序。
        synchronized (pending) {
            closed = true;
        }
        flusher.interrupt();
        flushPending();
    }

    /**
     * 取走当前批次并推送给界面。
     *
     * <p><b>偏移必须与取批次一起在锁内预约</b>：{@code close()} 会在推送在途时取走最后一批，
     * 若 {@code published} 等下游返回之后才累加，两批就会拿到同一个偏移 ——
     * 界面按偏移去重，后一批（尾巴）会被当成重复内容直接丢掉。</p>
     *
     * @return 是否推了内容
     */
    public boolean flushPending() {
        long offset;
        String chunk;
        synchronized (pending) {
            if (pending.isEmpty()) return false;
            long room = budgetChars - published;
            if (room <= 0) return false;
            int keep = (int) Math.min(pending.length(), room);
            // 预算边界不能切在代理对中间，否则界面最后会留下半个 emoji。
            if (keep < pending.length() && Character.isHighSurrogate(pending.charAt(keep - 1))) keep--;
            if (keep <= 0) return false;
            chunk = pending.substring(0, keep);
            pending.delete(0, keep);
            offset = published;
            published += keep;
        }
        target.accept(offset, chunk);
        return true;
    }

    private void flushLoop(long flushMillis) {
        while (!closed) {
            try {
                Thread.sleep(flushMillis);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            flushPending();
        }
    }
}
