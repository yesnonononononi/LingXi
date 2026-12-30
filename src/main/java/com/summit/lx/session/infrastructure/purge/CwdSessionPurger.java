package com.summit.lx.session.infrastructure.purge;

import com.summit.lx.session.application.port.SessionExecutionGuard;
import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 按宿主目录定位并级联清掉会话：跨模块「删目录连带删会话」的唯一实现。
 *
 * <p>删工作空间与删工作树是两件事，但「哪些会话属于这个目录」与「怎么连带清掉」必须同口径：
 * 目录归属只走 {@link SessionRepository#findRootSessionsByCwd}，清理只走
 * {@link SessionAggregateService#deleteById}（整树解析 → 执行闸门 → 一个会话一个短事务删 → 发事件）。
 * 拒绝文案由调用方给 —— 同一套判据在不同入口的后果说明不一样。</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class CwdSessionPurger {

    private final SessionRepository sessions;
    private final SessionExecutionGuard executionGuard;
    private final SessionAggregateService aggregate;

    /**
     * 该目录下的根会话。
     *
     * @param cwd 宿主目录路径
     * @return 根会话，按主键升序
     */
    public List<Session> rootsByCwd(String cwd) {
        return sessions.findRootSessionsByCwd(cwd);
    }

    /**
     * 级联删除该目录下的全部会话（含子会话与挂在会话上的侧栏会话）。
     *
     * <p><b>闸门提前到动手之前，且比删单会话更严</b>：按整批判，任一执行还没走完
     * （{@code CREATED} / {@code RUNNING} / {@code SUSPENDED} 挂起待审批）就整批拒绝 ——
     * 整批一起删时，挂起待审批的会话本身还等着用户回来处理，连它一起删等于把一次未走完的执行静默丢掉。</p>
     *
     * @param cwd              宿主目录路径
     * @param rejectionMessage 还有执行没走完时抛给用户的拒绝文案
     * @return 被清掉的根会话数量（子会话与侧栏会话随树带走，不计入）
     */
    public int purgeByCwd(String cwd, String rejectionMessage) {
        List<Long> rootIds = rootsByCwd(cwd).stream().map(Session::getId).toList();
        if (rootIds.isEmpty()) {
            return 0;
        }
        List<Long> allIds = new ArrayList<>();
        for (Long rootId : rootIds) {
            allIds.addAll(sessions.resolveTreeIds(rootId));
        }
        executionGuard.requireNoUnfinishedExecution(allIds, rejectionMessage);
        for (Long rootId : rootIds) {
            aggregate.deleteById(rootId);
        }
        log.info("按目录级联删除会话完成: cwd={}, rootCount={}, sessionCount={}", cwd, rootIds.size(), allIds.size());
        return rootIds.size();
    }
}
