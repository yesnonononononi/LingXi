package com.summit.dp.workspace.application.service.impl;

import com.baomidou.mybatisplus.core.metadata.IPage;
import com.summit.ddd.application.vo.PageResult;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.agentflow.application.service.WorkflowRunService;
import com.summit.dp.shared.exception.ClientException;
import com.summit.dp.shared.vo.WorkspaceVO;
import com.summit.dp.workspace.application.command.WorkspaceCommand;
import com.summit.dp.workspace.application.convert.WorkspaceConverter;
import com.summit.dp.workspace.application.policy.WorkspaceDirResolver;
import com.summit.dp.workspace.application.port.WorkspaceSessionPurgePort;
import com.summit.dp.workspace.application.service.WorkspaceService;
import com.summit.dp.workspace.domain.exception.WorkspaceNoFoundException;
import com.summit.dp.workspace.domain.model.Workspace;
import com.summit.dp.workspace.domain.repository.WorkspaceRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;



@Service
@RequiredArgsConstructor
@Slf4j
public class WorkspaceServiceImpl implements WorkspaceService {

    private final WorkspaceRepository repository;
    /** 运行目录按类型派生，类型来自单例设置，故目录推导也归转换器所有。 */
    private final WorkspaceConverter workspaceConverter;
    /**
     * 会话侧级联清理端口（端口反转）：workspace 不能直接依赖 session 的应用服务，
     * 否则与 {@code SessionServiceImpl → WorkspaceService} 构成构造器循环依赖。
     */
    private final WorkspaceSessionPurgePort sessionPurgePort;
    /** 工作流运行挂在工作区下：删除前先问它还有没有未结束的运行。 */
    private final WorkflowRunService workflowRuns;


    @Override
    public Result<Long> add(WorkspaceCommand command) {
        if (command == null) {
            throw new ClientException("请求参数不能为空");
        }
        // 目录属于后端那台机器：解析、存在性校验、归一化全在服务端完成，相对路径直接拒。
        // 少了这一道，客户端选中的本机目录会被静默登记，直到执行或预览时才炸。
        String hostDir = WorkspaceDirResolver.resolveExisting(command.hostDir());

        // 工作空间只登记「目录」，运行类型不落库：它由单例设置决定，
        // 在这里写死一份只会在切换模式后变成过期快照（见 Workspace 类注释）。
        String name = notBlank(command.name()) ? command.name().trim() : deriveNameFromDir(hostDir);

        Long id = repository.saveAndReturnId(new Workspace(null, name, hostDir));
        return Result.success(id);
    }

    @Override
    public Result<Void> del(Long id) {
        if (id == null) {
            throw new ClientException("workspace id 不能为空");
        }
        Workspace model = requireOwned(id);
        // 还有未结束的工作流运行就拒绝：运行要么被停掉收口，要么无从继续。
        if (workflowRuns.hasUnfinishedByWorkspace(id)) {
            throw new ClientException("该工作空间下还有未结束的工作流运行，请先停止后再删除");
        }
        // 先删该工作空间下的全部会话树，最后删工作区记录。顺序不能反过来：工作区行一消失，
        // 中途失败留下的会话就全是「workspaceId 指向已删工作区」的孤儿。
        // 会话侧的清理口径（整树解析 / 执行闸门 / 逐会话短事务 / 删文件事件）由端口实现复用，本类不碰会话表。
        int purgedRootCount = sessionPurgePort.purgeByWorkspace(id);
        // 终态运行保留历史审计，只把工作区归属抹掉。
        workflowRuns.detachWorkspace(id);
        repository.delete(model);
        log.info("删除工作空间: id={}, 级联删除根会话数={}", id, purgedRootCount);
        return Result.success();
    }

    @Override
    public Result<PageResult<WorkspaceVO>> list(Integer page, Integer pageSize) {
        int current = page == null || page < 1 ? 1 : page;
        int size = pageSize == null || pageSize < 1 ? 10 : pageSize;
        IPage<Workspace> entityPage = repository.queryByPage(current, size);
        PageResult<WorkspaceVO> voPage = new PageResult<>(
                entityPage.getCurrent(),
                entityPage.getSize(),
                entityPage.getTotal(),
                entityPage.getRecords().stream().map(this::toVO).toList()
        );
        return Result.success(voPage);
    }

    @Override
    public Result<WorkspaceVO> findById(Long id) {
        if (id == null) {
            throw new ClientException("id 不能为空");
        }
        // 不存在抛「工作空间不存在」，由全局处理器转 403。不返回「200 + 空 data」：
        // 那会让调用方把「不存在」读成「这个工作空间是空的」。
        return Result.success(toVO(requireOwned(id)));
    }

    /** 按 id 取工作空间；不存在抛「工作空间不存在」。 */
    private Workspace requireOwned(Long id) {
        return repository.findById(id)
                .orElseThrow(WorkspaceNoFoundException::new);
    }

    /**
     * 按宿主目录查找工作空间。
     *
     * <p><b>「未找到」不抛异常</b>，而是返回 {@code Result.success(null)}——这是本方法
     * 与 {@link #findById} 的本质区别：{@code findById} 是「按主键取资源，取不到即资源不存在」，
     * 属于错误；而本方法是「探测这个目录是否已登记」，**查不到是完全正常的业务结果**
     * （{@code CallSubAgentTool} 就依赖它落空来判定沙箱路径不可直用）。
     * 把未找到改成异常会把调用方的正常分支变成异常流。</p>
     */
    @Override
    public Result<WorkspaceVO> findByDir(String workDir) {
        if (workDir == null || workDir.isBlank()) throw new ClientException("工作目录不能为空");
        Workspace ws = repository.findByHostDir(workDir);
        return Result.success(ws == null ? null : toVO(ws));
    }


    @Override
    public Long saveModel(Workspace workspace) {
        if (workspace == null) throw new IllegalArgumentException("工作空间不能为空");
        if (workspace.getId() != null && repository.findById(workspace.getId()).isPresent()) {
            repository.updateById(workspace);
            return workspace.getId();
        }
        return repository.saveAndReturnId(workspace);
    }


    private WorkspaceVO toVO(Workspace model) {
        return WorkspaceVO.builder()
                .id(model.getId())
                .name(model.getName())
                .workDir(workspaceConverter.resolveWorkDir(model))
                .hostDir(model.getHostDir())
                .build();
    }

    private static String deriveNameFromDir(String dir) {
        if (dir == null || dir.isBlank()) {
            return "未命名项目";
        }
        String normalized = dir.replace('\\', '/');
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        int idx = normalized.lastIndexOf('/');
        if (idx >= 0 && idx < normalized.length() - 1) {
            String lastPart = normalized.substring(idx + 1).trim();
            if (!lastPart.isBlank()) {
                return lastPart;
            }
        }
        return normalized.isBlank() ? "未命名项目" : normalized.trim();
    }

    private static boolean notBlank(String value) {
        return value != null && !value.isBlank();
    }
}
