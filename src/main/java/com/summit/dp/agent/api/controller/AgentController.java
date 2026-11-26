package com.summit.dp.agent.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agent.application.command.AgentBatchModelCommand;
import com.summit.dp.agent.application.command.AgentCommand;
import com.summit.dp.agent.application.service.AgentService;
import com.summit.dp.agent.application.vo.AgentVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * Agent 接口层。
 *
 * <p>保存入参直接用应用层命令 {@link AgentCommand}，不再维护一份同名同形的
 * 接口层 DTO —— 两份字段表靠 {@code BeanUtils} 反射复制时，漏一个字段的后果是
 * Jackson 以 {@code Unrecognized field} 拒掉整个请求（前端按 {@code AgentVO} 回填表单）。</p>
 */
@RestController
@RequestMapping("/agent")
@RequiredArgsConstructor
public class AgentController {
    private final AgentService service;

    @GetMapping("/find/{id}")
    public Result<AgentVO> findById(@PathVariable Long id) {
        return service.findById(id);
    }

    @GetMapping("/list")
    public Result<PageResult<AgentVO>> listPage(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer pageSize) {
        return service.findPage(page, pageSize);
    }

    @PostMapping("/add")
    public Result<Void> add(@RequestBody AgentCommand command) {
        return service.add(command);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody AgentCommand command) {
        return service.update(command);
    }

    @GetMapping("/del/{id}")
    public Result<Void> delById(@PathVariable Long id) {
        return service.delById(id);
    }

    /** 批量把多个智能体的基座模型统一改成同一个，返回实际更新条数。 */
    @PostMapping("/batch/model")
    public Result<Integer> changeModelBatch(@RequestBody AgentBatchModelCommand command) {
        return service.changeModelBatch(command);
    }
}
