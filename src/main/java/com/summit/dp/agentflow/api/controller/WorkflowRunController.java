package com.summit.dp.agentflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.agentflow.application.command.WorkflowNodeRunCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunCreateCommand;
import com.summit.dp.agentflow.application.command.WorkflowRunProgressCommand;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.agentflow.application.vo.WorkflowNodeRunVO;
import com.summit.dp.agentflow.application.vo.WorkflowRunVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 工作流运行实例接口：启动、读取、推进与删除。 */
@RestController
@RequestMapping("/workflow-runs")
@RequiredArgsConstructor
public class WorkflowRunController {

    private final WorkflowRunService service;

    @PostMapping
    public Result<WorkflowRunVO> create(@RequestBody WorkflowRunCreateCommand command) {
        return Result.success(service.create(command));
    }

    @GetMapping("/{runId}")
    public Result<WorkflowRunVO> detail(@PathVariable long runId) {
        return Result.success(service.findRun(runId));
    }

    /** 按会话或按模板查询；两个参数至少给一个，都不给按参数错误返回。 */
    @GetMapping
    public Result<List<WorkflowRunVO>> list(@RequestParam(required = false) Long sessionId,
                                           @RequestParam(required = false) Long workflowId) {
        return Result.success(service.listRuns(sessionId, workflowId));
    }

    @DeleteMapping("/{runId}")
    public Result<Void> delete(@PathVariable long runId) {
        service.deleteRun(runId);
        return Result.success();
    }

    @GetMapping("/{runId}/nodes")
    public Result<List<WorkflowNodeRunVO>> nodeRuns(@PathVariable long runId) {
        return Result.success(service.listNodeRuns(runId));
    }

    @PutMapping("/nodes/{nodeRunId}")
    public Result<WorkflowNodeRunVO> updateNodeRun(@PathVariable long nodeRunId,
                                                   @RequestBody WorkflowNodeRunCommand command) {
        return Result.success(service.updateNodeRun(nodeRunId, command));
    }

    @PostMapping("/{runId}/progress")
    public Result<WorkflowRunVO> progress(@PathVariable long runId,
                                          @RequestBody WorkflowRunProgressCommand command) {
        return Result.success(service.progress(runId, command));
    }
}
