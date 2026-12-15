package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.workflow.application.agentflow.AgentFlowJudgeDecision;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunner;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作流运行控制接口：停止一条在跑的运行、对只读裁判故障拍板。
 *
 * <p>与触发接口同属编排域，因此落在 {@code workflow} 而不是 {@code agentflow} 的控制器里：
 * 停止要做的是「取消执行 + 挡住下一步」，跑的是编排设施，不是业务模块自己的存储。</p>
 */
@RestController
@RequestMapping("/workflow-runs")
@RequiredArgsConstructor
public class AgentFlowRunControlController {

    private final AgentFlowRunner runner;

    /**
     * 停止一条运行：当前节点执行被取消，运行与未完成节点收成 CANCELLED。
     *
     * <p>已经终态的运行再点停止是空操作，不报错 —— 界面上点慢半拍不该弹错误。</p>
     */
    @PostMapping("/{runId}/cancel")
    public Result<Void> cancel(@PathVariable long runId) {
        runner.stop(runId);
        return Result.success();
    }

    /**
     * 对只读裁判故障拍板：运行停在当前节点等这一票，选定后由调度线程接着推进或收口。
     *
     * @param runId    运行实例标识
     * @param decision CONTINUE_SUCCESS / ROUTE_FAIL / RETRY_JUDGE / TERMINATE
     */
    @PostMapping("/{runId}/judge-decision")
    public Result<Void> decideJudgeFault(@PathVariable long runId, @RequestParam String decision) {
        runner.decideJudgeFault(runId, AgentFlowJudgeDecision.parse(decision));
        return Result.success();
    }
}
