package com.summit.lx.agent.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.agent.application.command.AgentBatchDeleteCommand;
import com.summit.lx.agent.application.command.AgentBatchModelCommand;
import com.summit.lx.agent.application.command.AgentCommand;
import com.summit.lx.agent.application.service.AgentService;
import com.summit.lx.agent.application.vo.AgentVO;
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

    /**
     * 内置默认智能体：会话未指定执行体时由它执行。
     *
     * <p>它同时也是「全局权限档位」的归属记录——没有全局设置行可改，改的是它的权限档位。</p>
     */
    @GetMapping("/default")
    public Result<AgentVO> defaultAgent() {
        return Result.success(service.defaultAgent());
    }

    /** 新增智能体：回传新建记录（含标识），前端据此选中刚建的那一条。 */
    @PostMapping("/add")
    public Result<AgentVO> add(@RequestBody AgentCommand command) {
        return service.add(command);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody AgentCommand command) {
        return service.update(command);
    }

    /**
     * 删除 Agent。
     *
     * <p>只接受 DELETE：远程接入层对 GET 放行 {@code access_token} 查询参数（媒体地址无法带请求头），
     * 删除若是 GET，凭证泄露后任何网页都能用一张 {@code <img src>} 完成删除且无需读响应；
     * 反过来，预加载与爬虫也会顺着 GET 删库。写操作的方法语义必须由路由保证。</p>
     */
    @DeleteMapping("/del/{id}")
    public Result<Void> delById(@PathVariable Long id) {
        return service.delById(id);
    }

    /** 批量把多个智能体的基座模型统一改成同一个，返回实际更新条数。 */
    @PostMapping("/batch/model")
    public Result<Integer> changeModelBatch(@RequestBody AgentBatchModelCommand command) {
        return service.changeModelBatch(command);
    }

    /** 批量删除智能体：前置校验不可删项（内置 / 通用子代理 / 被会话引用），任一被挡则整批拒绝。 */
    @PostMapping("/batch/del")
    public Result<Integer> batchDel(@RequestBody AgentBatchDeleteCommand command) {
        return service.batchDel(command);
    }
}
