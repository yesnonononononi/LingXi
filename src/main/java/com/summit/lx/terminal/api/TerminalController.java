package com.summit.lx.terminal.api;

import com.summit.ddd.application.vo.Result;
import com.summit.lx.terminal.application.ShellCatalog;
import com.summit.lx.terminal.domain.model.ShellDescriptor;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 终端元数据接口：供前端在建立 WebSocket 会话前查询后端宿主机可用 Shell。
 */
@RestController
@RequestMapping("/terminal")
@Tag(name = "终端接口", description = "后端宿主机 Shell 清单")
public class TerminalController {

    private final ShellCatalog shellCatalog;

    public TerminalController(ShellCatalog shellCatalog) {
        this.shellCatalog = shellCatalog;
    }

    @Operation(summary = "列出后端宿主机可用 Shell")
    @GetMapping("/shells")
    public Result<TerminalShellListVO> listShells() {
        return Result.success(new TerminalShellListVO(
                shellCatalog.platformName(),
                shellCatalog.defaultShellKind(),
                shellCatalog.listShells()
        ));
    }

    /**
     * 宿主机 Shell 清单响应。
     *
     * @param platform     当前平台标识（{@code windows} / {@code macos} / {@code linux}）
     * @param defaultShell 默认优先选用的可用 Shell 类型
     * @param shells       候选 Shell 列表
     */
    public record TerminalShellListVO(String platform, String defaultShell, List<ShellDescriptor> shells) {
    }
}
