package com.summit.dp.agentflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.agentflow.application.command.WorkflowCommand;
import com.summit.dp.agentflow.application.service.WorkflowService;
import com.summit.dp.agentflow.application.vo.WorkflowVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 工作流模板接口。
 *
 * <p>入参直接用应用层命令，不再维护一份同形的接口层 DTO。</p>
 */
@RestController
@RequestMapping("/workflows")
@RequiredArgsConstructor
public class WorkflowController {

    private final WorkflowService service;

    @GetMapping
    public Result<List<WorkflowVO>> list() {
        return Result.success(service.list());
    }

    @GetMapping("/{id}")
    public Result<WorkflowVO> detail(@PathVariable long id) {
        return Result.success(service.findById(id));
    }

    @PostMapping
    public Result<WorkflowVO> create(@RequestBody WorkflowCommand command) {
        return Result.success(service.create(command));
    }

    @PutMapping("/{id}")
    public Result<WorkflowVO> update(@PathVariable long id, @RequestBody WorkflowCommand command) {
        return Result.success(service.update(id, command));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        service.delete(id);
        return Result.success();
    }
}
