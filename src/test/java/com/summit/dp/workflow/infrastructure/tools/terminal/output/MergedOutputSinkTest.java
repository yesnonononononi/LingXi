package com.summit.dp.workflow.infrastructure.tools.terminal.output;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link MergedOutputSink} 的收口语义。
 *
 * <p>守一条契约：<b>关闭之前产生的输出必须按唯一递增的偏移送达下游</b>。界面是「快照打底 +
 * 按偏移续写」，两批拿到同一个偏移时后一批会被当成已覆盖内容丢掉 —— 所以只断言「推送过两次」
 * 抓不住缺陷，必须按偏移重组。</p>
 *
 * <p>命中方式是确定性的，不靠 sleep 撞运气：让下游在第一次推送里挂住，把「推送在途」这个窗口
 * 钉死，再在该窗口内追加最后一段输出并收口 —— 这正是 stop / timeout 路径下的时序。</p>
 */
class MergedOutputSinkTest {

    /** 合并窗口给足，让用例自己决定何时推送，不引入后台线程的时序。 */
    private static final long FLUSH_MILLIS = 60_000L;

    /** 首次推送进入即挂住，直到用例放行；批次按偏移归档，断言不受两次推送先后影响。 */
    private static final class BlockingTarget {

        private final Map<Long, List<String>> batches = new TreeMap<>();
        private final CountDownLatch firstPushEntered = new CountDownLatch(1);
        private final CountDownLatch releaseFirstPush = new CountDownLatch(1);

        void accept(long offset, String chunk) {
            synchronized (batches) {
                batches.computeIfAbsent(offset, key -> new ArrayList<>()).add(chunk);
            }
            if (firstPushEntered.getCount() == 0) return;
            firstPushEntered.countDown();
            try {
                assertTrue(releaseFirstPush.await(10, TimeUnit.SECONDS), "用例必须放行首次推送");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        void awaitFirstPush() throws InterruptedException {
            assertTrue(firstPushEntered.await(10, TimeUnit.SECONDS), "首次推送应已进入下游");
        }

        void release() {
            releaseFirstPush.countDown();
        }

        /** 按偏移拼回全文：同一偏移出现两批即视为界面会丢内容，直接失败。 */
        String assembled() {
            StringBuilder text = new StringBuilder();
            synchronized (batches) {
                for (Map.Entry<Long, List<String>> batch : batches.entrySet()) {
                    assertEquals(1, batch.getValue().size(),
                            "偏移 " + batch.getKey() + " 被两批共用，界面会把后一批当成已覆盖内容丢掉");
                    assertEquals(text.length(), batch.getKey().intValue(), "偏移必须连续，不得跳号");
                    text.append(batch.getValue().get(0));
                }
            }
            return text.toString();
        }
    }

    @Test
    @DisplayName("MOS-1 推送在途时追加并关闭：最后一段输出必须按不重复的偏移送达下游")
    void closingDoesNotLoseTheTailAppendedWhileAPushIsInFlight() throws Exception {
        BlockingTarget target = new BlockingTarget();
        MergedOutputSink sink = new MergedOutputSink(target::accept, 1024L, FLUSH_MILLIS);
        sink.onOutput("first");
        Thread pushing = Thread.ofVirtual().start(sink::flushPending);
        String assembled;
        try {
            target.awaitFirstPush();
            // 推送仍卡在下游：此刻追加最后一段并收口，就是丢尾的窗口。
            sink.onOutput("last");
            sink.close();
            target.release();
            pushing.join(TimeUnit.SECONDS.toMillis(10));
            assertFalse(pushing.isAlive(), "推送线程应已结束");
            assembled = target.assembled();
        } finally {
            target.release();
            sink.close();
        }

        assertEquals("firstlast", assembled, "关闭前产生的输出必须全部到达下游，偏移不得被两批共用");
    }
}
