package com.summit.lx.ssh.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.ssh.application.SshHostService;
import com.summit.lx.ssh.application.SshHostService.ConfigView;
import com.summit.lx.ssh.application.SshHostService.ProbeRequest;
import com.summit.lx.ssh.domain.model.SshProbeResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** SSH 主机控制面：按 ssh config 列出可选主机，并对一台主机做一次探测。 */
@RestController
@RequestMapping("/ssh/hosts")
@RequiredArgsConstructor
@Tag(name = "SSH 主机接口", description = "解析本机 ssh config 与探测 SSH 主机连通性、公钥认证")
public class SshHostController {

    private final SshHostService sshHostService;

    @Operation(summary = "列出 ssh config 中声明的 Host")
    @GetMapping
    public Result<ConfigView> list(@RequestParam(required = false) String configPath) {
        return Result.success(sshHostService.listHosts(configPath));
    }

    @Operation(summary = "探测一台 SSH 主机")
    @PostMapping("/probe")
    public Result<SshProbeResult> probe(@RequestBody ProbeRequest request) {
        return Result.success(sshHostService.probe(request));
    }
}
