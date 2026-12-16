package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import com.summit.dp.workflow.application.agentflow.AgentFlowRunner;
import com.summit.dp.workflow.application.agentflow.AgentFlowStartCommand;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作流触发接口：把一条模板跑起来。
 *
 * <p>落在这里而不是 {@code agentflow} 的控制器：调度属于上层编排域，业务模块禁止反向依赖
 * {@code workflow}，所以「建实例」在 agentflow、「把它跑起来」必须在 workflow。</p>
 */
@RestController
@RequestMapping("/workflows")
@RequiredArgsConstructor
public class AgentFlowController {

    private final AgentFlowRunner runner;

    /**
     * 触发一次运行：立刻返回新建的运行实例（PREPARED），推进在后台异步进行。
     *
     * <p>运行按自己的标识占槽位，与用户在聊天会话里的对话零锁冲突；目标工作区不存在直接拒绝。</p>
     */
    @PostMapping("/{workflowId}/runs")
    public Result<WorkflowRunVO> start(@PathVariable long workflowId, @RequestBody AgentFlowStartCommand command) {
        return Result.success(runner.start(workflowId, command));
    }
}
