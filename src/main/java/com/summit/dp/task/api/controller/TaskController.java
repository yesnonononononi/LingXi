package com.summit.dp.task.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.task.application.command.TaskCommand;
import com.summit.dp.task.application.service.TaskService;
import com.summit.dp.task.application.vo.TaskVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Task 接口层；保存入参直接用应用层命令，不再维护同形的接口层 DTO。 */
@RestController
@RequestMapping("/task")
@RequiredArgsConstructor
public class TaskController {
    private final TaskService service;

    @GetMapping("/find/{id}")
    public Result<TaskVO> findById(@PathVariable Long id) {
        return service.findById(id);
    }

    @GetMapping("/list")
    public Result<PageResult<TaskVO>> listPage(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer pageSize,
            @RequestParam Long sessionId
    ) {
        return service.findPage(page, pageSize, sessionId);
    }

    @PostMapping("/add")
    public Result<Void> add(@RequestBody TaskCommand command) {
        return service.add(command);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody TaskCommand command) {
        return service.update(command);
    }

    /** 删除任务；只接受 DELETE 的理由见 {@code AgentController#delById}。 */
    @DeleteMapping("/del/{id}")
    public Result<Void> delById(@PathVariable Long id) {
        return service.delById(id);
    }
}
