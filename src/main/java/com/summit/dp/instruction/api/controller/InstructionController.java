package com.summit.dp.instruction.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.instruction.api.vo.InstructionMetricsVO;
import com.summit.dp.instruction.api.vo.InstructionVO;
import com.summit.dp.instruction.application.service.InstructionMetricsService;
import com.summit.dp.instruction.application.service.InstructionService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
@RequestMapping("/instruction")
public class InstructionController {

    private final InstructionService instructionService;
    private final InstructionMetricsService instructionMetricsService;

    /** 该轮的下一条指令预测：有旧返回旧，没有则按轮次消息生成。 */
    @GetMapping("/next")
    public Result<InstructionVO> next(@RequestParam("sessionId") Long sessionId,
                                      @RequestParam("turnId") Long turnId) {
        return instructionService.next(sessionId, turnId);
    }

    /** 用户按 Tab 采纳了该轮建议：度量正样本，幂等。 */
    @PostMapping("/accept")
    public Result<Void> accept(@RequestParam("sessionId") Long sessionId,
                               @RequestParam("turnId") Long turnId) {
        return instructionService.accept(sessionId, turnId);
    }

    /** 预测质量快照（按提示词口径分桶）：调整上下文前后对照用。 */
    @GetMapping("/metrics")
    public Result<InstructionMetricsVO> metrics(@RequestParam(value = "limit", required = false) Integer limit) {
        return instructionMetricsService.snapshot(limit);
    }
}
