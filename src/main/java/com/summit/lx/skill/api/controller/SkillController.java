package com.summit.lx.skill.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.skill.application.service.SkillQueryService;
import com.summit.lx.skill.application.vo.SkillDetailVO;
import com.summit.lx.skill.application.vo.SkillVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Skill 接口层。
 * <p>端点风格与 {@code McpController} 一致；前端按 {@code /skill/list} 对接。</p>
 */
@RestController
@RequestMapping("/skill")
@RequiredArgsConstructor
public class SkillController {

    private final SkillQueryService skillQueryService;

    /** 本地 Skill 清单；能力未开启时返回空清单。 */
    @GetMapping("/list")
    public Result<List<SkillVO>> list() {
        return Result.success(skillQueryService.listSkills());
    }

    /** 单个 Skill 的详情与正文；名字取自清单，清单里没有时按业务错误返回。 */
    @GetMapping("/detail")
    public Result<SkillDetailVO> detail(@RequestParam("name") String name) {
        return Result.success(skillQueryService.skillDetail(name));
    }
}
