package com.summit.dp.workflow.application.filerecord;

import com.summit.dp.turn.domain.model.ChatTurn;

/**
 * 分叉复制出的轮次在 {@code file_record.execution_id} 上使用的归属键。
 *
 * <p>为什么需要它：文件编辑记录按「执行」归属，而分叉不复制执行（{@code chat_turn.execution_id}
 * 有唯一索引，同一执行不能挂两个会话的轮次），复制出的轮次因此没有执行可挂。
 * 用轮次派生一个稳定键，读写两侧都走这里，历史里的文件改动清单才不会因为「查不到记录」而空着。</p>
 */
public final class BranchFileRecordScope {

    /** 前缀把这类键与真实执行 id（纯数字）区分开，排查时一眼能认出来源。 */
    private static final String PREFIX = "branch-turn-";

    private BranchFileRecordScope() {
    }

    /**
     * 轮次对应的归属键。
     *
     * @param turnId 轮次 id
     * @return 归属键，形如 {@code branch-turn-1234567890}
     */
    public static String executionKey(long turnId) {
        return PREFIX + turnId;
    }

    /**
     * 轮次的文件记录归属键：有执行按执行，没有执行（分叉复制出的轮次）按轮次派生。
     *
     * <p><b>只在这里判一次</b>：读侧（历史汇总、二次分叉的整段复制）与写侧（分叉落库）
     * 若各写一份判断，任一侧漏掉「没有执行」这一支，表现就是文件改动清单整段消失。</p>
     *
     * @param turn 轮次
     * @return 归属键
     */
    public static String resolveExecutionKey(ChatTurn turn) {
        return turn.getExecutionId() == null
                ? executionKey(turn.getId())
                : String.valueOf(turn.getExecutionId());
    }

    /**
     * 判断归属键是否来自会话分叉（形如 {@code branch-turn-<turnId>}）。
     *
     * @param executionKey 文件记录归属键
     * @return 来自会话分叉时返回 {@code true}
     */
    public static boolean isBranchKey(String executionKey) {
        return executionKey != null && executionKey.startsWith(PREFIX);
    }
}
