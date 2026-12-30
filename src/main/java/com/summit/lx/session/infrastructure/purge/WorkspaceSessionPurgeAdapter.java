package com.summit.lx.session.infrastructure.purge;

import com.summit.lx.workspace.application.port.WorkspaceSessionPurgePort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 工作空间级联删会话端口的 session 侧实现。
 *
 * <p><b>口径全部复用既有删除入口</b>：按目录定位会话与级联清理都在 {@link CwdSessionPurger} 里 ——
 * 一个根会话就是一棵树（根 + 子会话 + 挂在树上的侧栏会话），逐根调
 * {@code SessionAggregateService#deleteById}，由它完成整树解析、执行闸门、按会话短事务删与事件广播。
 * 这里不写任何删表 SQL，也不另立一套「哪个会话属于这个目录」的判据：删工作空间与删工作树共用它。</p>
 *
 * <p><b>闸门提前到动手之前，且比删单会话更严</b>：删单个会话放过 {@code SUSPENDED}（没有线程在写，
 * 删掉正等于放弃挂起）；删工作空间要一次带走多棵树，挂起待审批的会话本身还等着用户回来处理，
 * 连它一起删等于把一次未走完的执行静默丢掉。所以整批校验排在任何一行被删之前，不会留下半删状态。</p>
 */
@Component
@RequiredArgsConstructor
public class WorkspaceSessionPurgeAdapter implements WorkspaceSessionPurgePort {

    /** 工作空间下还有执行没走完时的拒绝文案（前端直接展示这条）。 */
    private static final String REJECTION_MESSAGE = "工作区下仍有会话在执行中（挂起待审批也算），请先结束后再删除工作区";

    private final CwdSessionPurger purger;

    @Override
    public int purgeByCwd(String cwd) {
        return purger.purgeByCwd(cwd, REJECTION_MESSAGE);
    }
}
