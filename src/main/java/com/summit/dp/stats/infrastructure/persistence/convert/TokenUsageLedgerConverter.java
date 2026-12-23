package com.summit.dp.stats.infrastructure.persistence.convert;

import com.summit.dp.stats.domain.model.TokenUsageDimensions;
import com.summit.dp.stats.domain.model.TokenUsageLedger;
import com.summit.dp.stats.domain.model.TokenUsageTotals;
import com.summit.dp.stats.infrastructure.persistence.po.TokenUsageLedgerPO;

/**
 * 账本行与 PO 的互转。
 *
 * <p>账本仓储与对账读口都要这份映射（对账投影就是同一张表的行形状），
 * 各写一份迟早会漏掉新加的维度列 —— 那种漏法是「编译通过、数字偏了」。</p>
 */
public final class TokenUsageLedgerConverter {

    private TokenUsageLedgerConverter() {
    }

    /** PO → 领域行；数值列空值按 0（列本身 NOT NULL），用时为空表示未知。 */
    public static TokenUsageLedger toModel(TokenUsageLedgerPO po) {
        if (po == null) {
            return null;
        }
        return TokenUsageLedger.of(po.getTurnId(), po.getSessionId(), po.getStatDay(),
                new TokenUsageTotals(orZero(po.getInputTokens()), orZero(po.getOutputTokens()),
                        orZero(po.getTotalTokens()), orZero(po.getCacheTokens()),
                        orZero(po.getReasoningTokens()), po.getTaskMillis()),
                new TokenUsageDimensions(po.getCompletedAt(), po.getModelName(), po.getWorkspaceCwd(),
                        po.getSessionSource(), Boolean.TRUE.equals(po.getSubAgent())));
    }

    /** 领域行 → PO。时间列留空由库内默认值接管，不在这里造时刻。 */
    public static TokenUsageLedgerPO toPO(TokenUsageLedger ledger) {
        TokenUsageTotals totals = ledger.totals();
        TokenUsageDimensions dimensions = ledger.dimensions();
        return TokenUsageLedgerPO.builder()
                .turnId(ledger.turnId())
                .sessionId(ledger.sessionId())
                .statDay(ledger.statDay())
                .inputTokens(totals.inputTokens())
                .outputTokens(totals.outputTokens())
                .totalTokens(totals.totalTokens())
                .cacheTokens(totals.cacheTokens())
                .reasoningTokens(totals.reasoningTokens())
                .taskMillis(totals.taskMillis())
                .completedAt(dimensions.completedAt())
                .modelName(dimensions.modelName())
                .workspaceCwd(dimensions.workspaceCwd())
                .sessionSource(dimensions.sessionSource())
                .subAgent(dimensions.subAgent())
                .build();
    }

    private static long orZero(Long value) {
        return value == null ? 0L : value;
    }
}
