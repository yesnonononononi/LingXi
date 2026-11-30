package com.summit.dp.instruction.application.service;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionMetricsVO;

/** 指令预测的质量度量：只管读，不生成、不改写任何预测。 */
public interface InstructionMetricsService {

    /**
     * 取最近若干条预测的质量快照。
     *
     * @param limit 样本上限；为空取默认值，超出上限按上限收敛
     */
    Result<InstructionMetricsVO> snapshot(Integer limit);
}
