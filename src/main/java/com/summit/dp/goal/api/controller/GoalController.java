package com.summit.dp.goal.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.goal.api.request.GoalRequest;
import com.summit.dp.goal.application.GoalService;
import com.summit.dp.goal.application.GoalVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 目标没有独立卡片，界面靠这三个入口显示与撤销。 */
@RestController
@RequestMapping("/session/goal")
@RequiredArgsConstructor
public class GoalController {

    private final GoalService service;

    /** 无目标返回空值，界面不需要构造临时实体。 */
    @GetMapping("/current")
    public Result<GoalVO> current(@RequestParam Long sessionId) {
        return Result.success(service.findCurrent(sessionId).orElse(null));
    }

    @PostMapping("/set")
    public Result<GoalVO> set(@RequestBody GoalRequest request) {
        return Result.success(service.setGoal(request.toCommand()));
    }

    @DeleteMapping("/abandon")
    public Result<Void> abandon(@RequestParam Long sessionId) {
        service.abandon(sessionId);
        return Result.success(null);
    }
}
