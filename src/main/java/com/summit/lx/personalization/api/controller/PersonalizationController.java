package com.summit.lx.personalization.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.personalization.application.command.PersonalizationCommand;
import com.summit.lx.personalization.application.service.PersonalizationService;
import com.summit.lx.personalization.application.vo.PersonalizationVO;
import com.summit.lx.personalization.application.vo.ReplyStyleVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Personalization 接口层；更新入参直接用应用层命令，不再维护同形的接口层 DTO。 */
@RestController
@RequestMapping("/personalization")
@RequiredArgsConstructor
public class PersonalizationController {
    private final PersonalizationService service;

    @GetMapping("/current")
    public Result<PersonalizationVO> current() {
        return service.current();
    }

    @GetMapping("/find/{id}")
    public Result<PersonalizationVO> findById(@PathVariable Long id) {
        return service.findById(id);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody PersonalizationCommand command) {
        return service.update(command);
    }

    @GetMapping("/reply-styles")
    public Result<List<ReplyStyleVO>> listReplyStyles() {
        return service.listReplyStyles();
    }
}
