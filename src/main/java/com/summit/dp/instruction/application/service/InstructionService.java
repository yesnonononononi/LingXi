package com.summit.dp.instruction.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionVO;

public interface InstructionService {

    /**
     * 取该轮的下一句指令预测：有旧的就返回旧的，没有且条件满足时生成一条。
     *
     * <p>功能未开启、轮次未终态、队列里还有接力消息时返回 null（data 为空），
     * 这些是「此刻不该预测」而不是错误。</p>
     */
    Result<InstructionVO> next(Long sessionId, Long turnId);

    /**
     * 记一次采纳（用户按 Tab 补全了这条建议）。
     *
     * <p>这是度量的正样本来源。上报本身是弱信号：同一轮重复上报幂等，预测行不存在时静默跳过，
     * 绝不因此打断用户已经开始的输入。</p>
     */
    Result<Void> accept(Long sessionId, Long turnId);
}
