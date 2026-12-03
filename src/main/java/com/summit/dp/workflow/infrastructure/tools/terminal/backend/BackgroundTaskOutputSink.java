package com.summit.dp.workflow.infrastructure.tools.terminal.backend;

import com.summit.core.runtime.ProcessOutputListener;

/**
 * 后台任务的输出增量入口：合并与推送规则全在 {@link com.summit.dp.workflow.infrastructure.tools.terminal.output.MergedOutputSink}，
 * 本类只固定后台任务的预算与窗口，保持既有类名与调用点不变。
 */
final class BackgroundTaskOutputSink implements ProcessOutputListener, AutoCloseable {

    /** 合并窗口：界面能接受的刷新频率远低于进程的输出速度。 */
    static final long FLUSH_MILLIS = 100;

    /** 增量下游：{@code offset} 是本批首字符在整条输出中的下标。 */
    interface DeltaConsumer {
        void accept(long offset, String chunk);
    }

    private final com.summit.dp.workflow.infrastructure.tools.terminal.output.MergedOutputSink delegate;

    /**
     * @param target      接收合并后增量的下游（生产环境是 SSE 推送）
     * @param budgetChars 累计推送上限，与任务快照的预算保持一致
     * @param flushMillis 合并窗口
     */
    BackgroundTaskOutputSink(DeltaConsumer target, long budgetChars, long flushMillis) {
        this.delegate = new com.summit.dp.workflow.infrastructure.tools.terminal.output.MergedOutputSink(
                target::accept, budgetChars, flushMillis);
    }

    @Override
    public void onOutput(String text) {
        delegate.onOutput(text);
    }

    @Override
    public void close() {
        delegate.close();
    }

    /**
     * 取走当前批次并推送给界面。
     *
     * @return 是否推了内容
     */
    boolean flushPending() {
        return delegate.flushPending();
    }
}
