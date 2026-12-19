package com.summit.dp.mcp.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.mcp.application.command.McpCommand;
import com.summit.dp.mcp.application.service.McpService;
import com.summit.dp.mcp.application.vo.McpConnectionStateVO;
import com.summit.dp.mcp.application.vo.McpConnectionVO;
import com.summit.dp.mcp.application.vo.McpOAuthStateVO;
import com.summit.dp.mcp.application.vo.McpVO;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Mcp 接口层。
 * <p>端点风格与 {@code TeamController} 一致；前端 {@code McpAPI} 按此路径对接。
 * 保存与连接入参直接用应用层命令，不再维护同形的接口层 DTO。</p>
 */
@RestController
@RequestMapping("/mcp")
@RequiredArgsConstructor
public class McpController {
    private final McpService service;

    @GetMapping("/find/{id}")
    public Result<McpVO> findById(@PathVariable Long id) {
        return service.findById(id);
    }

    @GetMapping("/list")
    public Result<PageResult<McpVO>> listPage(
            @RequestParam(defaultValue = "1") Integer page,
            @RequestParam(defaultValue = "10") Integer pageSize) {
        return service.findPage(page, pageSize);
    }

    @PostMapping("/add")
    public Result<Void> add(@RequestBody McpCommand command) {
        return service.add(command);
    }

    @PostMapping("/connect")
    public Result<McpConnectionVO> connect(@RequestBody McpCommand command) {
        return service.connect(command);
    }

    @PostMapping("/update")
    public Result<Void> update(@RequestBody McpCommand command) {
        return service.update(command);
    }

    /** 删除 MCP 服务；只接受 DELETE 的理由见 {@code AgentController#delById}。 */
    @DeleteMapping("/del/{id}")
    public Result<Void> delById(@PathVariable Long id) {
        return service.delById(id);
    }

    /** 桌面宿主专用注册/刷新入口：按名称幂等 upsert `SOURCE_HOST` 记录并返回最新视图。 */
    @PostMapping("/host/register")
    public Result<McpVO> registerHost(@RequestBody McpCommand command) {
        return service.registerHost(command);
    }

    /** 桌面宿主专用注销入口：仅允许删除 `SOURCE_HOST` 托管记录。 */
    @DeleteMapping("/host/del/{id}")
    public Result<Void> unregisterHost(@PathVariable Long id) {
        return service.unregisterHost(id);
    }

    @PostMapping("/reconnect/{id}")
    public Result<McpConnectionStateVO> reconnect(@PathVariable Long id) {
        return service.reconnect(id);
    }

    @GetMapping("/status")
    public Result<List<McpConnectionStateVO>> listStates(@RequestParam(required = false) List<Long> ids) {
        return service.listStates(ids);
    }

    @PostMapping("/oauth/authorize/{id}")
    public Result<String> authorize(@PathVariable Long id) {
        return service.authorize(id);
    }

    /** 未保存的表单配置也要能先授权：否则「新增服务」必须先落库才能登录 */
    @PostMapping("/oauth/authorize")
    public Result<String> authorizeDraft(@RequestBody McpCommand command) {
        return service.authorizeDraft(command);
    }

    @GetMapping("/oauth/state/{id}")
    public Result<McpOAuthStateVO> oauthState(@PathVariable Long id) {
        return service.oauthState(id);
    }
}
