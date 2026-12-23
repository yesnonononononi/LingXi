package com.summit.lx.stats.application.service.impl;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.shared.concurrent.ManagedAsyncExecutor;
import com.summit.lx.shared.event.TokenUsageAlertEvent;
import com.summit.lx.shared.model.BusinessTimeZone;
import com.summit.lx.shared.persistence.TransactionRetryTemplate;
import com.summit.lx.stats.application.query.TokenUsageBreakdownQuery;
import com.summit.lx.stats.application.query.TokenUsageStatsQuery;
import com.summit.lx.stats.application.service.TokenUsageStatsService;
import com.summit.lx.stats.application.vo.DailyTokenUsagePointVO;
import com.summit.lx.stats.application.vo.DailyTokenUsageVO;
import com.summit.lx.stats.application.vo.TokenUsageBreakdownVO;
import com.summit.lx.stats.application.vo.TokenUsageSummaryVO;
import com.summit.lx.stats.domain.model.*;
import com.summit.lx.stats.domain.repository.TokenUsageLedgerRepository;
import com.summit.lx.stats.domain.repository.TokenUsageReconcileRepository;
import com.summit.lx.stats.domain.repository.TokenUsageSummaryRepository;
import com.summit.lx.user_configs.domain.model.ProfileStats;
import com.summit.lx.user_configs.domain.model.UserConfig;
import com.summit.lx.user_configs.domain.repository.UserConfigRepository;
import com.summit.lx.workspace.domain.model.Workspace;
import com.summit.lx.workspace.domain.repository.WorkspaceRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Token 用量统计的结算与读取。
 *
 * <h2>结算为什么是「对账」而不是「累加」</h2>
 *
 * <p>终态通知天生不唯一：收口脚本会被 {@code ExecutionStartupReaper} 按
 * {@code closure_pending = 1} 重做；同一轮在 resume 之后再完成时框架会带着该执行的
 * <b>最终</b>用量再收口一次。任何「收到事件就 +=」的实现都会在这些路径上重复计数。</p>
 *
 * <p>幂等判据放在<b>值比较</b>上：对账 SQL 直接比「库里的轮次用量」与「账本已计入用量」，
 * 只把差集覆盖写进账本。同一轮被处理一次、两次还是五次，账本都是同一行同样的值。</p>
 *
 * <h2>读数为什么不再走快照</h2>
 *
 * <p>口径可以按「是否剔除定时任务与子代理」切换，而快照存的是单套标量 —— 想支持切换就得存两份
 * 并保证它们永远同步。账本一行一轮、维度（模型 / 工作区 / 来源 / 子代理 / 终态时刻）都在行上，
 * 任意口径都是一次聚合，天然不会漂移，日粒度与分布也不必各自维护一份状态。</p>
 *
 * <h2>为什么结算与读侧都不放在请求线程里/不在请求里做写</h2>
 *
 * <p>对账要扫一遍 {@code chat_turn}（只读数值列），几十毫秒起步，放进终态收口的事务里只会拖长
 * 「界面转圈」的时间。因此走 {@link ManagedAsyncExecutor} 的虚拟线程，且<b>失败只记日志</b>：
 * 下一次任何终态都会重做，不做补偿队列 —— 权威数据一直在库里，账本聚合是纯读。</p>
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
    private final UserConfigRepository userConfigRepository;
    private final WorkspaceRepository workspaceRepository;
    private final ManagedAsyncExecutor executor;
    private final TransactionRetryTemplate transactionRetry;
    private final ApplicationEventPublisher eventPublisher;

    /** 是否已有一个结算任务在跑：决定「提交」还是「只置位」。 */
    private final AtomicBoolean running = new AtomicBoolean(false);
    /** 跑的过程中是否又来了请求：结束后再对一次账。 */
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    public TokenUsageStatsServiceImpl(TokenUsageReconcileRepository reconcileRepository,
                                      TokenUsageLedgerRepository ledgerRepository,
                                      TokenUsageSummaryRepository summaryRepository,
                                      UserConfigRepository userConfigRepository,
                                      WorkspaceRepository workspaceRepository,
                                      ManagedAsyncExecutor executor,
                                      ObjectProvider<PlatformTransactionManager> transactionManager,
                                      ApplicationEventPublisher eventPublisher) {
        this.reconcileRepository = reconcileRepository;
        this.ledgerRepository = ledgerRepository;
        this.summaryRepository = summaryRepository;
        this.userConfigRepository = userConfigRepository;
        this.workspaceRepository = workspaceRepository;
        this.executor = executor;
        // 用例里可能没有事务基础设施（直接 new），此时降级为「只跑一次」，行为仍然正确。
        this.transactionRetry = new TransactionRetryTemplate(transactionManager.getIfAvailable(), RETRY_OPERATION);
        this.eventPublisher = eventPublisher;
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
     * 一次完整对账：读差异 → 覆盖账本 → 推进结算时刻，三步同事务。
     *
     * <p>包级可见是为了让用例能同步驱动结算：{@link #requestRefresh()} 走后台线程，
     * 断言只能靠轮询，而「重复对账结果不变」这件事必须被确定性地验证到。</p>
     */
    void settleOnce() {
        Boolean settled = transactionRetry.execute(() -> {
            int tzOffsetMinutes = currentSystemOffsetMinutes();
            TokenUsageSummary summary = summaryRepository.findSingleton();
            List<TokenUsageLedger> pending =
                    reconcileRepository.findPending(tzOffsetMinutes, summary.getClearedAt());
            if (pending.isEmpty()) {
                return Boolean.FALSE;
            }
            // 清空与结算会交错：写账本前重读一次水位，否则「清空后正处于路上的那次结算」
            // 会把刚被清掉的旧轮次原样写回来。
            TokenUsageSummary latest = summaryRepository.findSingleton();
            if (!Objects.equals(latest.getClearedAt(), summary.getClearedAt())) {
                pending = settledAfter(latest.getClearedAt(), pending);
                if (pending.isEmpty()) {
                    return Boolean.FALSE;
                }
                summary = latest;
            }
            // 账本先落库：即便后面推进结算时刻失败回滚，事务会把账本一起回滚，不会出现「账本前进而状态没写」。
            for (TokenUsageLedger row : pending) {
                ledgerRepository.upsert(row);
            }
            summary.markRefreshed(Instant.now());
            summaryRepository.saveSingleton(summary);
            return Boolean.TRUE;
        });
        if (Boolean.TRUE.equals(settled)) {
            // 提醒判定放在事务之后：账本已经提交，读到的今日用量才代表落库的事实。
            evaluateDailyAlert();
        }
    }

    @Override
    public Result<Void> resetUsage() {
        transactionRetry.execute(() -> {
            ledgerRepository.clearAll();
            // 删账本与置水位必须同事务：只删不置水位，下一次对账就把清空前的轮次全写回去。
            summaryRepository.recordCleared(Instant.now());
            return Boolean.TRUE;
        });
        return Result.success();
    }

    @Override
    public Result<TokenUsageSummaryVO> currentSummary(TokenUsageStatsQuery query) {
        ProfileStats preferences = preferences();
        ResolvedScope scope = resolveScope(query, preferences);
        List<TokenUsageLedger> rows = ledgerRepository.findRows(scope.includeAutomation());
        TokenUsageAggregate aggregate = TokenUsageAggregate.of(rows);
        LocalDate today = TokenUsageCalendar.today(scope.zone());
        TokenUsageCalendar calendar = TokenUsageCalendar.of(today.getYear(), rows, scope.zone());
        long todayTokens = calendar.tokensOn(today);
        long threshold = alertThreshold(preferences);
        boolean alertTriggered = Boolean.TRUE.equals(preferences.getDailyAlertEnabled())
                && threshold > 0L && todayTokens >= threshold;
        Instant refreshedAt = summaryRepository.findSingleton().getRefreshedAt();
        return Result.success(new TokenUsageSummaryVO(
                aggregate.totalTokens(),
                aggregate.inputTokens(),
                aggregate.outputTokens(),
                aggregate.cacheTokens(),
                aggregate.reasoningTokens(),
                aggregate.turnCount(),
                calendar.peakDailyTokens(),
                todayTokens,
                aggregate.longestTaskMillis(),
                calendar.longestStreakDays(),
                calendar.currentStreakDays(today),
                refreshedAt == null ? null : DateTimeFormatter.ISO_INSTANT.format(refreshedAt),
                alertTriggered,
                threshold,
                scope.zone().getId()));
    }

    @Override
    public Result<DailyTokenUsageVO> dailyUsage(Integer year, TokenUsageStatsQuery query) {
        ProfileStats preferences = preferences();
        ResolvedScope scope = resolveScope(query, preferences);
        LocalDate today = TokenUsageCalendar.today(scope.zone());
        int targetYear = year == null ? today.getYear() : year;
        TokenUsageCalendar calendar = TokenUsageCalendar.of(targetYear,
                ledgerRepository.findRows(scope.includeAutomation()), scope.zone());
        List<DailyTokenUsagePointVO> points = calendar.days().stream()
                .map(day -> new DailyTokenUsagePointVO(day.day(), day.tokens()))
                .toList();
        return Result.success(new DailyTokenUsageVO(targetYear, calendar.totalTokens(),
                calendar.peakDailyTokens(), points));
    }

    @Override
    public Result<TokenUsageBreakdownVO> breakdown(TokenUsageBreakdownQuery query) {
        ProfileStats preferences = preferences();
        ResolvedScope scope = resolveScope(query.scope(), preferences);
        TokenUsageBreakdownSpec spec = new TokenUsageBreakdownSpec(query.groupBy(), query.range(),
                scope.zone(), TokenUsageCalendar.today(scope.zone()), query.resolvedLimit(),
                workspaceNames(query.groupBy()));
        TokenUsageBreakdown breakdown = TokenUsageBreakdown.of(
                ledgerRepository.findRows(scope.includeAutomation()), spec);
        return Result.success(TokenUsageBreakdownVO.of(breakdown));
    }

    /**
     * 单日用量越线时推送提醒事件（同一 {@code (本地日, 阈值)} 只推一次）。
     *
     * <p>去重水位落在 {@code token_usage_summary} 单行上：次日日期变了自然重置；
     * 用户当天调高阈值并再次越线时阈值不同，允许再提醒一次。</p>
     */
    private void evaluateDailyAlert() {
        ProfileStats preferences = preferences();
        if (!Boolean.TRUE.equals(preferences.getDailyAlertEnabled())) {
            return;
        }
        long threshold = alertThreshold(preferences);
        if (threshold <= 0L) {
            return;
        }
        boolean includeAutomation = Boolean.TRUE.equals(preferences.getIncludeAutomation());
        ZoneId zone = BusinessTimeZone.resolve(preferences.getBusinessTimeZone());
        LocalDate today = TokenUsageCalendar.today(zone);
        long todayTokens = TokenUsageCalendar.of(today.getYear(),
                ledgerRepository.findRows(includeAutomation), zone).tokensOn(today);
        if (todayTokens < threshold) {
            return;
        }
        String statDay = today.toString();
        Boolean published = transactionRetry.execute(() -> {
            TokenUsageSummary summary = summaryRepository.findSingleton();
            if (summary.alerted(statDay, threshold)) {
                return Boolean.FALSE;
            }
            summary.recordAlert(statDay, threshold);
            summaryRepository.saveSingleton(summary);
            return Boolean.TRUE;
        });
        if (!Boolean.TRUE.equals(published)) {
            return;
        }
        eventPublisher.publishEvent(new TokenUsageAlertEvent(
                "token-alert:" + statDay + ":" + threshold, statDay, todayTokens, threshold,
                includeAutomation, System.currentTimeMillis()));
    }

    /** 生效的统计偏好；设置行缺失时取默认（与 {@code UserConfig#resolveProfileStats} 同一套归一）。 */
    private ProfileStats preferences() {
        return userConfigRepository.findSingleton()
                .map(UserConfig::resolveProfileStats)
                .orElseGet(ProfileStats::defaults);
    }

    /** 查询参数优先，缺省读配置：两处缺省落同一个归一值，不存在「接口默认」与「配置默认」两套。 */
    private ResolvedScope resolveScope(TokenUsageStatsQuery query, ProfileStats preferences) {
        Boolean requestedAutomation = query == null ? null : query.includeAutomation();
        boolean includeAutomation = requestedAutomation != null
                ? requestedAutomation
                : !Boolean.FALSE.equals(preferences.getIncludeAutomation());
        String requestedZone = query == null ? null : query.timeZone();
        String zone = requestedZone == null || requestedZone.isBlank()
                ? preferences.getBusinessTimeZone() : requestedZone;
        return new ResolvedScope(includeAutomation, BusinessTimeZone.resolve(zone));
    }

    private static long alertThreshold(ProfileStats preferences) {
        Long configured = preferences.getDailyAlertThresholdTokens();
        return configured == null ? 0L : configured;
    }

    /** 只留下终态时刻晚于清空水位的轮次；水位为空表示从未清空过（不过滤）。 */
    private static List<TokenUsageLedger> settledAfter(Instant clearedAt, List<TokenUsageLedger> rows) {
        if (clearedAt == null) {
            return rows;
        }
        return rows.stream()
                .filter(row -> row.dimensions().completedAt() != null
                        && row.dimensions().completedAt().isAfter(clearedAt))
                .toList();
    }

    /** 工作区目录 → 工作区名；只在按工作区分组时读一次设置文件（按模型分组不需要它）。 */
    private Map<String, String> workspaceNames(TokenUsageGroupBy groupBy) {
        if (groupBy != TokenUsageGroupBy.WORKSPACE) {
            return Map.of();
        }
        Map<String, String> names = new LinkedHashMap<>();
        for (Workspace workspace : workspaceRepository.findAll()) {
            if (workspace.getHostDir() != null && workspace.getName() != null) {
                names.put(workspace.getHostDir(), workspace.getName());
            }
        }
        return names;
    }

    /** 结算用的本地时区偏移：桌面端服务与用户同机，JVM 默认时区即结算日的时区。 */
    private int currentSystemOffsetMinutes() {
        return ZoneId.systemDefault().getRules().getOffset(LocalDateTime.now()).getTotalSeconds() / 60;
    }

    /** 一次请求里解析好的生效口径：是否计入自动化 + 生效时区。 */
    private record ResolvedScope(boolean includeAutomation, ZoneId zone) {
    }
}
