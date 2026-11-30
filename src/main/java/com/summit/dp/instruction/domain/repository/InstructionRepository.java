package com.summit.dp.instruction.domain.repository;

import com.summit.ddd.domain.repository.RepositoryTemplate;
import com.summit.dp.instruction.domain.model.Instruction;
import com.summit.dp.instruction.domain.model.InstructionSample;

import java.util.List;
import java.util.Optional;

/** 指令预测结果仓储；按「会话 + 轮次」定位，一轮只维护一条。 */
public interface InstructionRepository extends RepositoryTemplate<Instruction, Long> {

    /** 取该轮已有预测；同一轮重复预测时只保留最新一条。 */
    Optional<Instruction> findBySessionAndTurn(Long sessionId, Long turnId);

    /**
     * 记一次采纳（用户 Tab 补全了这条建议）。
     *
     * <p>只写 {@code accepted_at IS NULL} 的行：同一轮重复上报是幂等的，命中 0 行即已完成。
     * 预测行不存在（越权、过期轮次）同样命中 0 行，不报错 —— 采纳上报是弱信号，不该打断用户。</p>
     */
    void markAccepted(Long sessionId, Long turnId);

    /**
     * 取最近 {@code limit} 条预测样本，附带各会话下一轮的首条用户消息（一次查询，不做 N+1）。
     *
     * <p>按主键倒序取：基线只看最近的表现，越早的样本越不代表当前口径。</p>
     */
    List<InstructionSample> recentSamples(int limit);
}
