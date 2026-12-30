package com.summit.lx.workflow.application.chat;

import com.summit.core.workspace.WorkspaceSpec;
import com.summit.lx.git.application.command.GitBranchDeleteCommand;
import com.summit.lx.git.application.command.GitWorktreeAddCommand;
import com.summit.lx.git.application.command.GitWorktreeRemoveCommand;
import com.summit.lx.git.application.service.GitBranchService;
import com.summit.lx.git.application.service.GitWorktreeService;
import com.summit.lx.git.domain.model.GitWorktree;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.workspace.application.convert.WorkspaceConverter;
import com.summit.lx.workspace.application.policy.WorkspaceDirResolver;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 草稿首条命令的工作树落地：建出工作树、把会话的 {@code cwd} 迁到新目录。
 *
 * <p><b>为什么放在受理事务里</b>：建树、迁 {@code cwd}、清草稿键（转正）与登记执行必须是同一笔事实。
 * 把建树挪到受理之前（解析阶段），后面任何一次拒绝 —— 模型校验不过、用户点了停止 ——
 * 都会在磁盘上留下一个没有任何会话认领的工作树。</p>
 *
 * <p><b>磁盘不是事务资源</b>：{@code git worktree add} 不受数据库回滚约束，所以建树后立刻登记
 * 事务回滚补偿：事务没提交就把刚建的工作树（以及本次新建的空分支）清掉。正常提交时补偿不动作。</p>
 *
 * <p>本类只负责「把上下文改到新目录」，转正与执行登记仍由调用方在同一事务里完成。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DraftWorktreeInitializer {

    /** 只有待发草稿能迁目录：已转正的会话换了目录，历史消息的归属就说不清了。 */
    private static final String NOT_DRAFT = "只有待发草稿会话可以在新工作树中启动";

    private final SessionRepository sessionRepository;
    private final GitWorktreeService gitWorktreeService;
    private final GitBranchService gitBranchService;
    private final WorkspaceConverter workspaceConverter;

    /**
     * 按上下文里的工作树意图建树并迁移 {@code cwd}。
     *
     * <p>无工作树意图时原样返回入参 —— 普通轮次不该为「可能带了意图」付任何代价。</p>
     *
     * <p>本方法必须在事务内调用：会话行要加锁后再确认还处于草稿态，工作树要在事务回滚时被清理。</p>
     *
     * @param context 已解析、尚未落库的运行上下文
     * @return 携带新工作目录的上下文（无意图时就是入参本身）
     * @throws ClientException 会话已不是草稿、缺少基础工作目录或回退迁移未命中该行
     */
    public RuntimeContext relocate(RuntimeContext context) {
        ChatCommand.WorktreeIntent intent = context.worktreeIntent();
        if (intent == null) {
            return context;
        }
        long sessionId = context.executionContext().sessionId();
        // 锁会话行后再判草稿态：并发的两笔首条命令只能有一笔建出工作树。
        Session session = sessionRepository.lockById(sessionId)
                .orElseThrow(() -> new ClientException("会话不存在: " + sessionId));
        if (session.getDraftKey() == null) {
            throw new ClientException(NOT_DRAFT);
        }
        String baseCwd = session.getCwd();
        if (baseCwd == null || baseCwd.isBlank()) {
            throw new ClientException("当前会话未绑定项目目录，无法创建工作树");
        }

        GitWorktree created = gitWorktreeService.add(
                new GitWorktreeAddCommand(baseCwd, intent.branch(), intent.createBranch(), null));
        String worktreePath = WorkspaceDirResolver.resolveExisting(created.path());
        // 建树之后立刻登记补偿：接下来任何一步失败，磁盘上的目录都不该留下。
        registerRollbackCleanup(baseCwd, worktreePath, intent);
        if (!sessionRepository.relocateDraftCwd(sessionId, worktreePath)) {
            // 条件更新未命中说明这一行已经不是草稿：事务回滚，工作树由上面的补偿清掉。
            throw new ClientException(NOT_DRAFT);
        }
        return relocateContext(context, worktreePath);
    }

    /** 事务未提交就把本次新建的工作树清掉；新建的空白分支一并删除。 */
    private void registerRollbackCleanup(String baseCwd, String worktreePath, ChatCommand.WorktreeIntent intent) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    return;
                }
                cleanup(baseCwd, worktreePath, intent);
            }
        });
    }

    /**
     * 回滚补偿：尽力而为，失败只记错误日志。
     *
     * <p>异常绝不能外抛 —— 它发生在事务已经决定回滚之后，盖掉原始异常会让用户看到
     * 一个与真实失败无关的报错。</p>
     */
    private void cleanup(String baseCwd, String worktreePath, ChatCommand.WorktreeIntent intent) {
        try {
            // 回滚补偿只清盘：工作树刚建出来，还没有会话落到这个目录上。
            gitWorktreeService.remove(new GitWorktreeRemoveCommand(baseCwd, worktreePath, true, false));
        } catch (RuntimeException failure) {
            log.error("受理回滚后清理新建工作树失败: path={}", worktreePath, failure);
        }
        if (!intent.createBranch()) {
            return;
        }
        try {
            gitBranchService.delete(new GitBranchDeleteCommand(baseCwd, intent.branch()));
        } catch (RuntimeException failure) {
            log.error("受理回滚后删除新建分支失败: branch={}", intent.branch(), failure);
        }
    }

    /** 重建上下文：执行身份与服务端的会话视图、工作区规格一起指向新目录，不留半新半旧。 */
    private RuntimeContext relocateContext(RuntimeContext context, String worktreePath) {
        WorkspaceSpec workspace = workspaceConverter.toSpec(worktreePath, workspaceConverter.resolveType());
        SessionVO relocated = context.session().toBuilder().cwd(worktreePath).build();
        return context.withRelocatedWorkspace(worktreePath, relocated, workspace);
    }
}
