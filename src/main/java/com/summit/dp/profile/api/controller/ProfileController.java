package com.summit.dp.profile.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.profile.api.command.ProfileExportCommand;
import com.summit.dp.profile.api.vo.ProfileImportReportVO;
import com.summit.dp.profile.application.service.ProfileArchiveService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;

/**
 * 配置包接口。
 *
 * <p>导出返回二进制流而不是 {@code Result}：包内容必须原样落到用户选择的文件里，
 * 文件名由 {@code Content-Disposition} 给出；导入走 multipart，口令与文件在同一个请求里。</p>
 */
@RestController
@RequestMapping("/profile")
@RequiredArgsConstructor
public class ProfileController {

    private final ProfileArchiveService service;

    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@RequestBody ProfileExportCommand command) {
        byte[] body = service.export(command.password());
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(service.fileName(), StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .body(body);
    }

    @PostMapping("/import")
    public Result<ProfileImportReportVO> importArchive(@RequestParam("file") MultipartFile file,
                                                       @RequestParam("password") String password) {
        return Result.success(service.importArchive(file, password));
    }
}
