package com.summit.dp.goal.domain.model;

import com.summit.dp.shared.exception.ClientException;
import lombok.Builder;
import lombok.Getter;

import java.time.Instant;
import java.util.Objects;

/**
 * 会话级目标。
 *
 * <p>状态只能由领域方法推进：判定结果、停滞计数与状态必须原子地一起变，
 * 让应用层「先改状态再改计数」等于把不变量交给调用方自觉。</p>
 */
@Getter
public class SessionGoal {

    private final Long id;
    private final Long sessionId;
    private final String goalText;
    private final GoalAcceptKind acceptKind;
    private final String acceptCommand;
    private GoalStatus status;
    private int goalRounds;
    private int stallCount;
    private String lastGap;
    private String lastGapFingerprint;
    private final Instant createAt;
    private Instant updateAt;

    @Builder
    private SessionGoal(Long id, Long sessionId, String goalText, GoalAcceptKind acceptKind,
                        String acceptCommand, GoalStatus status, int goalRounds, int stallCount,
                        String lastGap, String lastGapFingerprint, Instant createAt, Instant updateAt) {
        this.id = Objects.requireNonNull(id, "目标标识不能为空");
        this.sessionId = Objects.requireNonNull(sessionId, "目标必须归属一个会话");
        this.goalText = GoalRules.requireText(goalText);
        this.acceptKind = Objects.requireNonNullElse(acceptKind, GoalAcceptKind.MANUAL);
        this.acceptCommand = this.acceptKind == GoalAcceptKind.COMMAND
                ? GoalRules.requireCommand(acceptCommand) : null;
        this.status = Objects.requireNonNullElse(status, GoalStatus.ACTIVE);
        this.goalRounds = goalRounds;
        this.stallCount = stallCount;
        this.lastGap = lastGap;
        this.lastGapFingerprint = lastGapFingerprint;
        this.createAt = Objects.requireNonNullElseGet(createAt, Instant::now);
        this.updateAt = Objects.requireNonNullElseGet(updateAt, () -> this.createAt);
    }

    /** 新建目标：轮次与停滞痕迹一律从零开始，绝不继承上一份目标。 */
    public static SessionGoal create(Long id, Long sessionId, String goalText,
                                     GoalAcceptKind acceptKind, String acceptCommand, Instant now) {
        return SessionGoal.builder()
                .id(id)
                .sessionId(sessionId)
                .goalText(goalText)
                .acceptKind(acceptKind)
                .acceptCommand(acceptCommand)
                .status(GoalStatus.ACTIVE)
                .goalRounds(0)
                .stallCount(0)
                .createAt(now)
                .updateAt(now)
                .build();
    }

    /** 仓储重建：按库里的值还原，不重算状态，否则读一次就可能改写事实。 */
    public static SessionGoal restore(Long id, Long sessionId, String goalText, GoalAcceptKind acceptKind,
                                      String acceptCommand, GoalStatus status, int goalRounds, int stallCount,
                                      String lastGap, String lastGapFingerprint,
                                      Instant createAt, Instant updateAt) {
        return SessionGoal.builder()
                .id(id).sessionId(sessionId).goalText(goalText).acceptKind(acceptKind)
                .acceptCommand(acceptCommand).status(status).goalRounds(goalRounds).stallCount(stallCount)
                .lastGap(lastGap).lastGapFingerprint(lastGapFingerprint)
                .createAt(createAt).updateAt(updateAt)
                .build();
    }

    public boolean isActive() {
        return status == GoalStatus.ACTIVE;
    }

    /** 达成：清掉失败痕迹，之后的压缩不再携带过期的失败原因。 */
    public GoalRoundResult recordAchieved() {
        requireActive("记录达成");
        status = GoalStatus.ACHIEVED;
        lastGap = null;
        lastGapFingerprint = null;
        stallCount = 0;
        updateAt = Instant.now();
        return GoalRoundResult.ACHIEVED;
    }

    /**
     * 未达成：计一轮、判停滞、必要时挂起。
     *
     * <p>停滞计数看指纹是否相同，不看原文：模型换一种说法描述同一个失败，
     * 仍然算原地打转。</p>
     */
    public GoalRoundResult recordFailure(String gap) {
        requireActive("记录判定失败");
        goalRounds++;
        String capped = GoalRules.cap(gap, GoalRules.MAX_GAP);
        String fingerprint = GoalRules.fingerprint(capped);
        stallCount = fingerprint.equals(lastGapFingerprint) ? stallCount + 1 : 1;
        lastGap = capped;
        lastGapFingerprint = fingerprint;
        updateAt = Instant.now();
        if (goalRounds >= GoalRules.roundLimit(acceptKind)) {
            status = GoalStatus.BLOCKED;
            return GoalRoundResult.EXHAUSTED;
        }
        if (stallCount >= GoalRules.MAX_STALL) {
            status = GoalStatus.BLOCKED;
            return GoalRoundResult.STALLED;
        }
        return GoalRoundResult.CONTINUE;
    }

    /** 用户撤销：已结束的目标重复撤销不改变任何事实。 */
    public void abandon() {
        if (status != GoalStatus.ACTIVE) {
            return;
        }
        status = GoalStatus.ABANDONED;
        updateAt = Instant.now();
    }

    private void requireActive(String action) {
        if (!isActive()) {
            throw new ClientException("目标已结束，不能" + action);
        }
    }
}
