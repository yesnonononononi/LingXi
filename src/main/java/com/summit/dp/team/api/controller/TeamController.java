package com.summit.dp.team.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.team.application.command.TeamCommand;
import com.summit.dp.team.application.service.TeamService;
import com.summit.dp.team.application.vo.TeamVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** Team 接口层；保存入参直接用应用层命令，不再维护同形的接口层 DTO。 */
@RestController
@RequestMapping("/team")
@RequiredArgsConstructor
public class TeamController {
    private final TeamService service;

    @GetMapping("/find/{id}")
    public Result<TeamVO> findById(@PathVariable Long id) {
        return service.findById(id);
    }

    @GetMapping("/list")
    public Result<PageResult<TeamVO>> listPage(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer pageSize) {
        return service.findPage(page, pageSize);
    }

    @PostMapping("/add")
    public Result<Void> add(@RequestBody TeamCommand command) {
        return service.add(command);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody TeamCommand command) {
        return service.update(command);
    }

    /** 删除团队；只接受 DELETE 的理由见 {@code AgentController#delById}。 */
    @DeleteMapping("/del/{id}")
    public Result<Void> delById(@PathVariable Long id) {
        return service.delById(id);
    }
}
