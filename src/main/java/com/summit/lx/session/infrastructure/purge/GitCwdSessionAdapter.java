package com.summit.lx.session.infrastructure.purge;

import com.summit.lx.git.application.port.CwdSessionPort;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 工作树侧「目录绑定的会话」端口实现。
 *
 * <p>扫描与清理都复用 {@link CwdSessionPurger}，不在 git 模块里另写一套查询或删除；拒绝文案替调用方
 * 说清后果（移除工作树时该目录下还有会话在跑）。</p>
 */
@Component
@RequiredArgsConstructor
public class GitCwdSessionAdapter implements CwdSessionPort {

    /** 该目录下仍有执行没走完时的拒绝文案（前端直接展示这条）。 */
    private static final String REJECTION_MESSAGE =
            "该工作树下的会话仍有执行未结束（挂起待审批也算），请先结束执行后再删除这些会话";

    private final CwdSessionPurger purger;

    @Override
    public List<BoundSession> findRootSessionsUnder(String directory) {
        return purger.rootsByCwd(directory).stream()
                .map(session -> new BoundSession(session.getId(), session.getName()))
                .toList();
    }

    @Override
    public void requireNoUnfinishedUnder(String directory) {
        purger.requireNoUnfinishedUnder(directory, REJECTION_MESSAGE);
    }

    @Override
    public int purgeRootSessionsUnder(String directory) {
        return purger.purgeByCwd(directory, REJECTION_MESSAGE);
    }
}
