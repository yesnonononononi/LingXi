package com.summit.dp.stats.application.service.impl;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.concurrent.ManagedAsyncExecutor;
import com.summit.dp.shared.persistence.TransactionRetryTemplate;
import com.summit.dp.stats.application.service.TokenUsageStatsService;
import com.summit.dp.stats.application.vo.DailyTokenUsagePointVO;
import com.summit.dp.stats.application.vo.DailyTokenUsageVO;
import com.summit.dp.stats.application.vo.TokenUsageSummaryVO;
import com.summit.dp.stats.domain.model.TokenUsageDelta;
import com.summit.dp.stats.domain.model.TokenUsageCalendar;
import com.summit.dp.stats.domain.model.TokenUsageSnapshot;
import com.summit.dp.stats.domain.model.TokenUsageSummary;
import com.summit.dp.stats.domain.model.TurnUsageReconcile;
import com.summit.dp.stats.domain.repository.TokenUsageCalendarRepository;
import com.summit.dp.stats.domain.repository.TokenUsageLedgerRepository;
import com.summit.dp.stats.domain.repository.TokenUsageReconcileRepository;
import com.summit.dp.stats.domain.repository.TokenUsageSummaryRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Token 累计用量的结算与读取。
 *
 * <h2>为什么是「对账」而不是「累加」</h2>
 *
 * <p>终态通知天生不唯一：收口脚本会被 {@code ExecutionStartupReaper} 按
 * {@code closure_pending = 1} 重做；同一轮在 resume 之后再完成时框架会带着该执行的
 * <b>最终</b>用量再收口一次。任何「收到事件就 +=」的实现都会在这些路径上重复计数。</p>
 *
 * <p>本类的做法是把幂等判据放在<b>状态比较</b>上：每次结算先问「库里的轮次用量」与
 * 「账本已计入的用量」差多少，只把这个差值并进快照，并把账本覆盖成当前值。
 * 于是同一轮被处理一次、两次还是五次，结果完全一致 —— 重复触发的代价只是多算一次差值为 0。</p>
 *
 * <h2>为什么结算必须串行</h2>
 *
 * <p>「读差值 → 写账本 → 写快照」跨越多个语句，两个线程交错就能各自读到同一份差异。
 * 这里用单实例锁把结算串成一条线：并发请求不排队，而是合并成「再跑一轮」——
 * 后到的调用只需把 {@code dirty} 置位，正在跑的那一轮结束后会再对一次账，
 * 那时新数据已经落库，差值为 0 或正好补上。</p>
 *
 * <h2>为什么不放在请求线程里</h2>
 *
 * <p>对账要扫一遍 {@code chat_turn}（只读数值列），几十毫秒起步。它的结果不影响用户这一轮
 * 看到的消息，放进终态收口的事务里只会拖长「界面转圈」的时间。因此走
 * {@link ManagedAsyncExecutor} 的虚拟线程，且<b>失败只记日志</b>：下一次任何终态都会重做，
 * 不做补偿队列 —— 权威数据一直在库里，快照只是缓存。</p>
 */
@Slf4j
@Service
public class TokenUsageStatsServiceImpl implements TokenUsageStatsService {

    /** 后台任务名：日志里能认出是谁在扫表。 */
    private static final String TASK_NAME = "token-usage-settle";

    /** 重试动作名，只用于日志区分。 */
    private static final String RETRY_OPERATION = "Token 用量结算";

    private final TokenUsageReconcileRepository reconcileRepository;
    private final TokenUsageLedgerRepository ledgerRepository;
    private final TokenUsageSummaryRepository summaryRepository;
    private final TokenUsageCalendarRepository calendarRepository;
    private final ManagedAsyncExecutor executor;
    private final TransactionRetryTemplate transactionRetry;

    /** 是否已有一个结算任务在跑：决定「提交」还是「只置位」。 */
    private final AtomicBoolean running = new AtomicBoolean(false);
    /** 跑的过程中是否又来了请求：结束后再对一次账。 */
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    public TokenUsageStatsServiceImpl(TokenUsageReconcileRepository reconcileRepository,
                                      TokenUsageLedgerRepository ledgerRepository,
                                      TokenUsageSummaryRepository summaryRepository,
                                      TokenUsageCalendarRepository calendarRepository,
                                      ManagedAsyncExecutor executor,
                                      ObjectProvider<PlatformTransactionManager> transactionManager) {
        this.reconcileRepository = reconcileRepository;
        this.ledgerRepository = ledgerRepository;
        this.summaryRepository = summaryRepository;
        this.calendarRepository = calendarRepository;
        this.executor = executor;
        // 用例里可能没有事务基础设施（直接 new），此时降级为「只跑一次」，行为仍然正确。
        this.transactionRetry = new TransactionRetryTemplate(transactionManager.getIfAvailable(), RETRY_OPERATION);
    }

    @Override
    public void requestRefresh() {
        dirty.set(true);
        if (!running.compareAndSet(false, true)) {
            // 已有一轮在跑：它结束后会看到 dirty 并再对一次，不必排队提交第二个任务。
            return;
        }
        boolean accepted = executor.tryExecute(TASK_NAME, this::drain);
        if (!accepted) {
            // 执行器已关闭（进程在收尾）：本次统计丢失不影响正确性，下次启动首个终态会全量补齐。
            running.set(false);
            log.warn("Token 用量结算任务未被受理，跳过本次（权威数据在库里，下次终态会补齐）");
        }
    }

    /**
     * 连续对账直到没有新请求。
     *
     * <p>{@code finally} 里再检查一次 {@code dirty}：{@code running} 归位与「再次提交」之间
     * 存在一个窗口，此刻到达的请求可能既没被本轮看到、也没能自己提交。补一次提交把它接住。</p>
     */
    private void drain() {
        try {
            while (dirty.getAndSet(false)) {
                try {
                    settleOnce();
                } catch (RuntimeException failure) {
                    // 结算失败不重试：下一次终态会重新对账，账本没有前进所以不会丢账。
                    log.error("Token 用量结算失败: error={}", failure.toString(), failure);
                }
            }
        } finally {
            running.set(false);
            if (dirty.get()) {
                requestRefresh();
            }
        }
    }

    /**
     * 一次完整对账：读差异 → 覆盖账本 → 并入快照，三步同事务。
     *
     * <p>包级可见是为了让用例能同步驱动结算：{@link #requestRefresh()} 走后台线程，
     * 断言只能靠轮询，而「重复对账结果不变」这件事必须被确定性地验证到。</p>
     */
    void settleOnce() {
        transactionRetry.execute(() -> {
            int tzOffsetMinutes = currentSystemOffsetMinutes();
            List<TurnUsageReconcile> pending = reconcileRepository.findPending(tzOffsetMinutes);
            if (pending.isEmpty()) {
                return null;
            }
            // 账本先落库：即便后面写快照失败回滚，事务会把账本一起回滚，不会出现「账本前进而快照没加」。
            for (TurnUsageReconcile row : pending) {
                ledgerRepository.upsert(row.toLedger());
            }
            List<TokenUsageDelta> deltas = pending.stream()
                    .map(TurnUsageReconcile::toDelta)
                    .filter(delta -> !delta.isNoop())
                    .toList();
            if (deltas.isEmpty()) {
                return null;
            }
            TokenUsageSummary summary = summaryRepository.findSingleton();
            Instant now = Instant.now();
            summary.refreshTo(summary.getSnapshot().merge(deltas, now));
            summaryRepository.saveSingleton(summary);
            log.debug("Token 用量结算完成: turns={}, totalTokens={}", deltas.size(),
                    summary.getSnapshot().totalTokens());
            return null;
        });
    }

    @Override
    public Result<TokenUsageSummaryVO> currentSummary() {
        TokenUsageSnapshot snapshot = summaryRepository.findSingleton().getSnapshot();
        LocalDate today = TokenUsageCalendar.today();
        // 日粒度读数一律现算：账本是唯一真源，快照里不存峰值/连续天数（那份状态机会在跨天
        // resume 时把同一轮算到两天，峰值被低估）。一次 GROUP BY 换来两个读数永不分叉。
        TokenUsageCalendar calendar = loadCalendar(today.getYear());
        return Result.success(new TokenUsageSummaryVO(
                snapshot.totalTokens(),
                snapshot.inputTokens(),
                snapshot.outputTokens(),
                snapshot.cacheTokens(),
                snapshot.reasoningTokens(),
                snapshot.turnCount(),
                calendar.peakDailyTokens(),
                calendar.tokensOn(today),
                snapshot.longestTaskMillis(),
                calendar.longestStreakDays(),
                calendar.currentStreakDays(today),
                snapshot.refreshedAt() == null ? null : DateTimeFormatter.ISO_INSTANT.format(snapshot.refreshedAt())));
    }

    @Override
    public Result<DailyTokenUsageVO> currentYearDailyUsage() {
        int year = TokenUsageCalendar.today().getYear();
        TokenUsageCalendar calendar = loadCalendar(year);
        List<DailyTokenUsagePointVO> points = calendar.days().stream()
                .map(day -> new DailyTokenUsagePointVO(day.day(), day.tokens()))
                .toList();
        return Result.success(new DailyTokenUsageVO(year, calendar.totalTokens(),
                calendar.peakDailyTokens(), points));
    }

    /** 按本地日区间从账本聚合某一年；口径与窗口都在领域对象里，这里只做边界换算。 */
    private TokenUsageCalendar loadCalendar(int year) {
        return new TokenUsageCalendar(year, calendarRepository.findDailyTotals(
                TokenUsageCalendar.yearStart(year), TokenUsageCalendar.yearEndExclusive(year)));
    }

    /** 结算用的本地时区偏移：桌面端服务与用户同机，JVM 默认时区即用户时区。 */
    private int currentSystemOffsetMinutes() {
        return ZoneId.systemDefault().getRules().getOffset(LocalDateTime.now()).getTotalSeconds() / 60;
    }
}
