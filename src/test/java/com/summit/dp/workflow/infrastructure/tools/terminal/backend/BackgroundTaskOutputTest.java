package com.summit.dp.workflow.infrastructure.tools.terminal.backend;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackgroundTaskOutputTest {
    /** 记录 "offset|chunk"，偏移本身也是契约：界面靠它与快照拼接。 */
    private final List<String> published = new CopyOnWriteArrayList<>();

    /** 合并窗口给得足够长，让用例自己决定何时取批次，断言不依赖线程调度。 */
    private BackgroundTaskOutputSink sink(long budgetChars) {
        return new BackgroundTaskOutputSink((offset, chunk) -> published.add(offset + "|" + chunk), budgetChars, 60_000L);
    }

    @Test
    void chunksAreCoalescedIntoOneBatchPerFlush() {
        BackgroundTaskOutputSink sink = sink(1024);
        try {
            sink.onOutput("first");
            sink.onOutput("second");

            assertTrue(sink.flushPending());
            assertEquals(List.of("0|firstsecond"), published);
            assertFalse(sink.flushPending());
            assertEquals(List.of("0|firstsecond"), published);
        } finally {
            sink.close();
        }
    }

    @Test
    void eachBatchCarriesTheOffsetOfItsOwnFirstCharacter() {
        BackgroundTaskOutputSink sink = sink(1024);
        try {
            sink.onOutput("abc");
            sink.flushPending();
            sink.onOutput("de");
            sink.flushPending();

            assertEquals(List.of("0|abc", "3|de"), published);
        } finally {
            sink.close();
        }
    }

    @Test
    void closingPushesTheRemainderAndStopsAcceptingOutput() {
        BackgroundTaskOutputSink sink = sink(1024);
        sink.onOutput("tail");
        sink.close();
        sink.onOutput("after-close");

        assertEquals(List.of("0|tail"), published);
    }

    @Test
    void publishedOutputStopsAtTheBudget() {
        BackgroundTaskOutputSink sink = sink(4);
        try {
            sink.onOutput("abcd");
            sink.onOutput("efgh");
            sink.flushPending();
            sink.onOutput("more");
            sink.flushPending();

            assertEquals(List.of("0|abcd"), published);
        } finally {
            sink.close();
        }
    }

    @Test
    void aFullBudgetOfPendingTextIsClippedInsteadOfOvershooting() {
        BackgroundTaskOutputSink sink = sink(3);
        try {
            sink.onOutput("abcdef");

            sink.flushPending();
            assertEquals(List.of("0|abc"), published);
        } finally {
            sink.close();
        }
    }
}
