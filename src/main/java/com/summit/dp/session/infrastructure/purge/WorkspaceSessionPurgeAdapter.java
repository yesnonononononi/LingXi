package com.summit.dp.session.infrastructure.purge;

import com.summit.dp.session.application.port.SessionExecutionGuard;
import com.summit.dp.session.application.service.SessionAggregateService;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.workspace.application.port.WorkspaceSessionPurgePort;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作空间级联删会话端口的 session 侧实现。
 *
 * <p><b>口径全部复用既有删除入口</b>：一个根会话就是一棵树（根 + 子会话 + 挂在树上的侧栏会话），
 * 逐根调 {@link SessionAggregateService#deleteById}，由它完成整树解析、执行闸门、按会话短事务删
 * 与 {@code SessionTreeDeleted} 事件广播。这里不写任何删表 SQL —— 会话级附属数据（消息、轮次、
 * 执行、上下文、图片、草稿……）的清理清单只有那一处权威。</p>
 *
 * <p><b>闸门提前到动手之前，且比删单会话更严</b>：删单个会话放过 {@code SUSPENDED}（没有线程在写，
 * 删掉正等于放弃挂起）；删工作空间要一次带走多棵树，挂起待审批的会话本身还等着用户回来处理，
 * 连它一起删等于把一次未走完的执行静默丢掉。所以这里用
 * {@link SessionExecutionGuard#requireNoUnfinishedExecution}（{@code CREATED} / {@code RUNNING} /
 * {@code SUSPENDED} 全拦），且校验发生在任何一行被删之前 —— 整批拒绝，不会留下半删状态。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WorkspaceSessionPurgeAdapter implements WorkspaceSessionPurgePort {

    /** 工作空间下还有执行没走完时的拒绝文案（前端直接展示这条）。 */
    private static final String REJECTION_MESSAGE = "工作区下仍有会话在执行中（挂起待审批也算），请先结束后再删除工作区";

    private final SessionRepository sessions;
    private final SessionExecutionGuard executionGuard;
    private final SessionAggregateService aggregate;

    @Override
    public int purgeByWorkspace(Long workspaceId) {
        List<Long> rootIds = sessions.findRootSessionIdsByWorkspace(workspaceId);
        if (rootIds.isEmpty()) {
            // 空工作空间是正常情况：没有会话就没有要级联的东西。
            return 0;
        }
        List<Long> allIds = resolveAllSessionIds(rootIds);
        executionGuard.requireNoUnfinishedExecution(allIds, REJECTION_MESSAGE);
        for (Long rootId : rootIds) {
            // 每个根一次 deleteById：它自己会重新解析整棵树，本方法不缓存 id 也不自行删行。
            aggregate.deleteById(rootId);
        }
        log.info("删除工作空间: 级联删除会话完成, workspaceId={}, rootCount={}, sessionCount={}",
                workspaceId, rootIds.size(), allIds.size());
        return rootIds.size();
    }

    /** 把每个根会话展开成整棵树（含侧栏会话），供闸门一次 {@code IN} 判定。 */
    private List<Long> resolveAllSessionIds(List<Long> rootIds) {
        List<Long> allIds = new ArrayList<>();
        for (Long rootId : rootIds) {
            allIds.addAll(sessions.resolveTreeIds(rootId));
        }
        return allIds;
    }
}
