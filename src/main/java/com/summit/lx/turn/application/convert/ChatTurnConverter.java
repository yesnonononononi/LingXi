package com.summit.lx.turn.application.convert;

import com.summit.lx.turn.application.vo.ChatTurnVO;
import com.summit.lx.turn.domain.model.ChatTurn;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/** 轮次领域模型 → 视图（纯转换，无持久化）。 */
@Component
public class ChatTurnConverter {

    /**
     * 转视图。
     *
     * @param now 本页统一的「查询时刻」基准。整页共用一个 now，避免同页不同行差几毫秒；
     *            进行中的轮次用它算「截至此刻的已历时」。
     */
    public ChatTurnVO toVO(ChatTurn turn, Instant now) {
        if (turn == null) {
            return null;
        }
        return ChatTurnVO.builder()
                .turnId(turn.getId())
                .version(turn.getVersion())
                .parentTurnId(turn.getParentTurnId())
                .status(turn.getStatus() == null ? null : turn.getStatus().name())
                .modelName(turn.getModelName())
                .modelProvider(turn.getModelProvider())
                .reasoningEffort(turn.getReasoningEffort())
                .inputTokens(turn.getInputTokenCount())
                .outputTokens(turn.getOutputTokenCount())
                .totalTokens(turn.getTotalTokenCount())
                .cacheTokens(turn.getCacheTokens())
                .reasoningTokens(turn.getReasoningTokens())
                .modelMillis(turn.getModelMillis())
                .firstTokenMillis(turn.getFirstTokenMillis())
                .generationMillis(turn.getGenerationMillis())
                .modelRoundCount(turn.getModelRoundCount())
                .tokensPerSecond(tokensPerSecond(turn))
                .startedAt(turn.getStartedAt())
                .completedAt(turn.getCompletedAt())
                .errorReason(turn.getErrorReason())
                .notice(turn.getNotice())
                .elapsedMs(elapsedMillis(turn, now))
                .build();
    }

    /**
     * 已历时：首次开始 →（终态时间 或 查询时刻），**包含暂停与等待审批的时间**。
     *
     * <p>未开始（{@code startedAt} 为空）返回 {@code null}：没有开始时间就没有历时可言，
     * 返回 0 会被读成「瞬间完成」。</p>
     */
    private static Long elapsedMillis(ChatTurn turn, Instant now) {
        if (turn.getStartedAt() == null) {
            return null;
        }
        Instant end = turn.getCompletedAt() == null ? now : turn.getCompletedAt();
        return Math.max(Duration.between(turn.getStartedAt(), end).toMillis(), 0L);
    }

    /**
     * 本轮输出速度（tokens/秒）。
     *
     * <p>分母用**纯生成时长**（每轮 output − 该轮 TTFT 的累加），不是模型总用时：总用时里含着
     * 首 token 的等待，用它除会把速度算慢，而且各轮等待时长差得越多、偏差越离谱。</p>
     *
     * <p>任一输入未知、或生成时长不为正时返回 {@code null}（未知），绝不下发 0。</p>
     */
    private static Double tokensPerSecond(ChatTurn turn) {
        Long generationMillis = turn.getGenerationMillis();
        Long outputTokens = turn.getOutputTokenCount();
        if (generationMillis == null || generationMillis <= 0 || outputTokens == null) {
            return null;
        }
        return outputTokens * 1000d / generationMillis;
    }
}
