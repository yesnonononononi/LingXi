package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.workflow.application.agentflow.AgentFlowJudgeDecision;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunDeletionService;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunner;
import com.summit.dp.workflow.infrastructure.stream.SseEventPublisher;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * 工作流运行控制接口：独立事件流、停止一条在跑的运行、对只读裁判故障拍板、删除终态运行。
 *
 * <p>与触发接口同属编排域，因此落在 {@code workflow} 而不是 {@code agentflow} 的控制器里：
 * 事件流走的是工作流自己的推送设施，停止要做的是「取消执行 + 挡住下一步」，
 * 跑的是编排设施，不是业务模块自己的存储。</p>
 */
@RestController
@RequestMapping("/workflow-runs")
@RequiredArgsConstructor
public class AgentFlowRunControlController {

    private final AgentFlowRunner runner;
    private final WorkflowRunService runs;
    private final AgentFlowRunDeletionService deletion;
    private final SseEventPublisher sseEventPublisher;

    /**
     * 订阅一条运行的独立事件流：运行、节点、边与裁判事件都按运行标识分桶推到这里。
     *
     * @param runId 运行实例标识
     */
    @GetMapping(value = "/{runId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable long runId) {
        runs.findRun(runId);
        return sseEventPublisher.connect(runId);
    }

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

    /**
     * 删除一条终态运行及其全部节点轨迹；未终态的运行拒绝删除并提示先停止。
     *
     * @param runId 运行实例标识
     */
    @DeleteMapping("/{runId}")
    public Result<Void> delete(@PathVariable long runId) {
        deletion.delete(runId);
        return Result.success();
    }
}
