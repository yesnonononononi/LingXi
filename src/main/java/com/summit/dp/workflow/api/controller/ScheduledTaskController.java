package com.summit.dp.workflow.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.SessionVO;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskCommand;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskService;
import com.summit.dp.workflow.application.scheduled.ScheduledTaskVO;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * Agent 定时任务管理与审计会话查询入口。
 */
@RestController
@RequestMapping("/scheduled-tasks")
@RequiredArgsConstructor
public class ScheduledTaskController {

    private final ScheduledTaskService service;

    @GetMapping
    public Result<List<ScheduledTaskVO>> list() {
        return Result.success(service.list());
    }

    @GetMapping("/{id}")
    public Result<ScheduledTaskVO> detail(@PathVariable long id) {
        return Result.success(service.findById(id));
    }

    @PostMapping
    public Result<ScheduledTaskVO> create(@RequestBody ScheduledTaskCommand command) {
        return Result.success(service.create(command));
    }

    @PutMapping("/{id}")
    public Result<ScheduledTaskVO> update(@PathVariable long id, @RequestBody ScheduledTaskCommand command) {
        return Result.success(service.update(id, command));
    }

    @PostMapping("/{id}/pause")
    public Result<ScheduledTaskVO> pause(@PathVariable long id) {
        return Result.success(service.pause(id));
    }

    @PostMapping("/{id}/resume")
    public Result<ScheduledTaskVO> resume(@PathVariable long id,
                                          @RequestParam(defaultValue = "false") boolean runImmediately) {
        return Result.success(service.resume(id, runImmediately));
    }

    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable long id) {
        service.delete(id);
        return Result.success();
    }

    @GetMapping("/{id}/sessions")
    public Result<List<SessionVO>> sessions(@PathVariable long id) {
        return Result.success(service.listSessions(id));
    }

    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Result<ScheduledTaskVO> uploadAttachment(@PathVariable long id,
                                                    @RequestParam("image") MultipartFile image) {
        return Result.success(service.uploadAttachment(id, image));
    }

    @GetMapping("/{id}/attachments/{attachmentId}")
    public ResponseEntity<byte[]> readAttachment(@PathVariable long id, @PathVariable String attachmentId) {
        ScheduledTaskService.AttachmentBytes content = service.readAttachment(id, attachmentId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(content.mime()))
                .body(content.data());
    }

    @DeleteMapping("/{id}/attachments/{attachmentId}")
    public Result<ScheduledTaskVO> deleteAttachment(@PathVariable long id, @PathVariable String attachmentId) {
        return Result.success(service.deleteAttachment(id, attachmentId));
    }
}
