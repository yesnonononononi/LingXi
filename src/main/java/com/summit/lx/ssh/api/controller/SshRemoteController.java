package com.summit.lx.ssh.api.controller;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.ssh.application.SshRemoteDeployService;
import com.summit.lx.ssh.application.SshRemoteDeployService.DeployRequest;
import com.summit.lx.ssh.domain.model.RemoteDeployResult;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** SSH 远端后端部署接口：装、跑、给出本地隧道地址与启动期接入码。 */
@RestController
@RequestMapping("/ssh/remote")
@RequiredArgsConstructor
@Tag(name = "SSH 远端后端", description = "把随包后端部署到 SSH 主机并建立本地转发")
public class SshRemoteController {

    private final SshRemoteDeployService deployService;

    @Operation(summary = "部署或复用远端后端")
    @PostMapping("/deploy")
    public Result<RemoteDeployResult> deploy(@RequestBody DeployRequest request) {
        return Result.success(deployService.deploy(request));
    }
}
