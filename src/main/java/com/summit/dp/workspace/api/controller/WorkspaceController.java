package com.summit.dp.workspace.api.controller;

import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.shared.vo.WorkspaceBrowseVO;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.workspace.api.dto.WorkspaceRequest;
import com.summit.dp.workspace.application.command.WorkspaceCommand;
import com.summit.dp.workspace.application.service.WorkspaceDirectoryBrowser;
import com.summit.dp.workspace.application.service.WorkspaceService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/** 工作空间管理接口：创建/删除/查询工作空间，供会话绑定与复用。 */
@RestController
@RequestMapping("/workspace")
@Tag(name = "工作空间", description = "工作空间(运行环境)管理")
@RequiredArgsConstructor
public class WorkspaceController {
    private final WorkspaceService workspaceService;
    private final WorkspaceDirectoryBrowser directoryBrowser;

    @Operation(summary = "分页列表")
    @GetMapping("/list")
    public Result<PageResult<WorkspaceVO>> list(Integer page, Integer pageSize) {
        return workspaceService.list(page, pageSize);
    }

    @Operation(summary = "按 id 查询")
    @GetMapping("/find/{id}")
    public Result<WorkspaceVO> findById(@PathVariable Long id) {
        return workspaceService.findById(id);
    }

    @Operation(summary = "按路径查询")
    @GetMapping("/findByDir")
    public Result<WorkspaceVO> findByDir(@RequestParam("dir") String dir) {
        return workspaceService.findByDir(dir);
    }

    @Operation(summary = "浏览后端目录（选择器）")
    @GetMapping("/browse")
    public Result<WorkspaceBrowseVO> browse(@RequestParam(value = "path", required = false) String path,
                                            @RequestParam(value = "offset", required = false) Integer offset) {
        return directoryBrowser.browse(path, offset);
    }

    @Operation(summary = "新增工作空间")
    @PostMapping("/add")
    public Result<Long> add(@RequestBody WorkspaceRequest request) {
        return workspaceService.add(toCommand(request));
    }

    /**
     * 删除工作空间（保留 query 参数形态以维持既有契约）。
     *
     * <p>只接受 DELETE：远程接入层对 GET 放行 {@code access_token}，
     * 删除若为 GET，一张 {@code <img src>} 就能完成删除。理由同 {@code AgentController#delById}。</p>
     */
    @Operation(summary = "删除工作空间 (QueryParam)")
    @DeleteMapping("/del")
    public Result<Void> del(@RequestParam("id") Long id) {
        return workspaceService.del(id);
    }

    @Operation(summary = "删除工作空间 (RESTful)")
    @DeleteMapping("/{id}")
    public Result<Void> deleteById(@PathVariable("id") Long id) {
        return workspaceService.del(id);
    }

    private WorkspaceCommand toCommand(WorkspaceRequest request) {
        return new WorkspaceCommand(request.name(), request.hostDir());
    }
}
