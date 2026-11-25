package com.summit.dp.workflow.application.session;

import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 会话分叉入口：校验 → 读历史 → 组装副本 → 一个短事务落库。
 *
 * <p><b>顺序不能动</b>：校验必须在读历史之前（否则会为一次注定失败的请求读几百轮数据），
 * 组装必须在落库之前（主键重映射要一次算完，边写边算会留下半成品引用）。</p>
 *
 * <p>写盘在事务外、库内写在事务里：读历史与组装纯内存，落库那一步才开事务，
 * 持锁时间只覆盖插入本身。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionBranchServiceImpl implements SessionBranchService {

    private final SessionBranchValidator validator;
    private final SessionBranchHistoryReader historyReader;
    private final SessionBranchAssembler assembler;
    private final SessionBranchWriter writer;
    private final SessionService sessionService;

    @Override
    public Result<SessionVO> branch(Long sessionId, Long turnId) {
        Session source = validator.validate(sessionId, turnId);

        SessionBranchSource origin = historyReader.read(sessionId, turnId);

        SessionBranchCopies copies = assembler.assemble(source, origin);

        writer.write(copies, origin.contextMessages());

        Long branchSessionId = copies.session().getId();
        log.info("会话分叉完成: sourceSessionId={}, branchSessionId={}, turnId={}",
                sessionId, branchSessionId, turnId);
        return sessionService.findById(branchSessionId);
    }
}
