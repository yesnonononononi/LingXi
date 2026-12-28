package com.summit.lx.acp.api;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.AcpPeerRegistryService;
import com.summit.lx.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.lx.acp.application.AcpPeerRegistryService.SavePeerCommand;
import com.summit.lx.acp.application.LocalAcpAgentScanner;
import com.summit.lx.acp.application.LocalAcpAgentScanner.DiscoveredPeer;
import com.summit.lx.shared.exception.ClientException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 外部标准 ACP Agent 登记册控制面：供前端设置页/输入栏管理 stdio ACP Agent 并按需执行握手测试。
 */
@RestController
@RequestMapping("/acp/peers")
@RequiredArgsConstructor
@Tag(name = "ACP 外部连接接口", description = "外部标准 ACP (stdio) Agent 登记册 CRUD 与握手测试")
public class AcpPeerController {

    private final AcpPeerRegistryService registry;
    private final LocalAcpAgentScanner scanner;

    @Operation(summary = "列出全部外部标准 ACP Agent")
    @GetMapping
    public Result<List<PeerView>> list() {
        return Result.success(registry.listViews());
    }

    @Operation(summary = "扫描本机已安装的内置外部标准 ACP Agent")
    @GetMapping("/discover")
    public Result<List<DiscoveredPeer>> discover() {
        return Result.success(scanner.scan());
    }

    @Operation(summary = "新增外部标准 ACP Agent")
    @PostMapping
    public Result<PeerView> create(@RequestBody SavePeerCommand command) {
        return Result.success(registry.create(command));
    }

    @Operation(summary = "更新外部标准 ACP Agent 配置")
    @PutMapping("/{id}")
    public Result<PeerView> update(@PathVariable Long id, @RequestBody SavePeerCommand command) {
        return Result.success(registry.update(id, command));
    }

    /** 启用状态切换入参：{@code enabled} 必填，缺字段不静默按停用处理。 */
    public record ToggleEnabledCommand(Boolean enabled) {
    }

    @Operation(summary = "切换外部标准 ACP Agent 启用状态")
    @PatchMapping("/{id}/enabled")
    public Result<PeerView> toggleEnabled(@PathVariable Long id, @RequestBody ToggleEnabledCommand command) {
        if (command == null || command.enabled() == null) {
            throw new ClientException("enabled 不能为空");
        }
        return Result.success(registry.toggleEnabled(id, command.enabled()));
    }

    @Operation(summary = "删除外部标准 ACP Agent")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        registry.delete(id);
        return Result.success();
    }

    @Operation(summary = "手动执行标准 ACP stdio 握手测试")
    @PostMapping("/{id}/probe")
    public Result<PeerView> probe(@PathVariable Long id) {
        return Result.success(registry.probeNow(id));
    }

    @Operation(summary = "本机 ACP 健康检查端点")
    @GetMapping("/health")
    public Result<Map<String, String>> health() {
        return Result.success(Map.of("status", "ok"));
    }
}
