package com.summit.dp.acp.api;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.acp.application.AcpPeerRegistryService;
import com.summit.dp.acp.application.AcpPeerRegistryService.CreatePeerCommand;
import com.summit.dp.acp.application.AcpPeerRegistryService.PeerView;
import com.summit.dp.acp.application.AcpPeerRegistryService.RegisterPeerCommand;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * 外部 ACP Agent 登记册控制面：供前端设置页/输入栏管理，以及外部 Agent 主动自登记。
 */
@RestController
@RequestMapping("/acp/peers")
@RequiredArgsConstructor
@Tag(name = "ACP 外部连接接口", description = "外部 ACP Agent 登记册 CRUD、自登记与健康探活")
public class AcpPeerController {

    private final AcpPeerRegistryService registry;

    @Operation(summary = "列出全部外部 ACP Agent 及实时健康状态")
    @GetMapping
    public Result<List<PeerView>> list() {
        return Result.success(registry.listViews());
    }

    @Operation(summary = "手动新增外部 ACP Agent")
    @PostMapping
    public Result<PeerView> create(@RequestBody CreatePeerCommand command) {
        return Result.success(registry.create(command));
    }

    @Operation(summary = "更新外部 ACP Agent 配置")
    @PutMapping("/{id}")
    public Result<PeerView> update(@PathVariable Long id, @RequestBody CreatePeerCommand command) {
        return Result.success(registry.update(id, command));
    }

    @Operation(summary = "切换外部 ACP Agent 启用状态")
    @PatchMapping("/{id}/enabled")
    public Result<PeerView> toggleEnabled(@PathVariable Long id, @RequestBody Map<String, Boolean> body) {
        boolean enabled = body != null && Boolean.TRUE.equals(body.get("enabled"));
        return Result.success(registry.toggleEnabled(id, enabled));
    }

    @Operation(summary = "删除外部 ACP Agent")
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable Long id) {
        registry.delete(id);
        return Result.success();
    }

    @Operation(summary = "立即探活并重置退避")
    @PostMapping("/{id}/probe")
    public Result<PeerView> probe(@PathVariable Long id) {
        return Result.success(registry.probeNow(id));
    }

    @Operation(summary = "外部 Agent 自登记入口（幂等 upsert）")
    @PostMapping("/register")
    public Result<PeerView> register(@RequestBody RegisterPeerCommand command) {
        return Result.success(registry.register(command));
    }

    @Operation(summary = "本机 ACP 健康检查端点")
    @GetMapping("/health")
    public Result<Map<String, String>> health() {
        return Result.success(Map.of("status", "ok"));
    }
}
