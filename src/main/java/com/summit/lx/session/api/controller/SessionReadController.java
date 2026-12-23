package com.summit.lx.session.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.session.application.service.SessionReadService;
import com.summit.lx.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/session")
@RequiredArgsConstructor
public class SessionReadController {
    private final SessionReadService sessionReadService;

    @PostMapping("/{id}/read")
    public Result<SessionVO> read(@PathVariable Long id,
                                  @RequestParam(required = false) Long expectedVersion) {
        return sessionReadService.read(id, expectedVersion);
    }
}
