package com.summit.dp.workflow.application.session;

import com.summit.core.conversation.message.Message;
import com.summit.ddd.application.vo.Result;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.application.service.SessionService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.shared.vo.SessionVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 会话分叉入口：校验 → 读历史 → 组装副本 → 事务外写上下文正文 → 短事务落库。
 *
 * <p><b>顺序不能动</b>：校验必须在读历史之前（否则会为一次注定失败的请求读几百轮数据），
 * 组装必须在落库之前（主键重映射要一次算完，边写边算会留下半成品引用）。</p>
 *
 * <p><b>上下文正文在事务外写</b>：落盘是 JSONL + fsync + 原子改名，放进插入事务里会让写锁
 * 一直等到磁盘落定。事务只做「绑定这份正文标识」。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SessionBranchServiceImpl implements SessionBranchService {

    private final SessionBranchValidator validator;
    private final SessionBranchHistoryReader historyReader;
    private final SessionBranchAssembler assembler;
    private final SessionBranchWriter writer;
    private final ModelContextService modelContextService;
    private final SessionService sessionService;

    @Override
    public Result<SessionVO> branch(Long sessionId, Long turnId) {
        Session source = validator.validate(sessionId, turnId);

        SessionBranchSource origin = historyReader.read(sessionId, turnId);

        SessionBranchCopies copies = assembler.assemble(source, origin);

        Long branchSessionId = copies.session().getId();
        String stagedContextBody = this.stageContext(branchSessionId, origin.contextMessages());
        try {
            writer.write(copies, stagedContextBody);
        } catch (RuntimeException failure) {
            // 落库在绑定正文之前就失败时，事务回滚回调还没登记过，预写文件得在这里回收。
            modelContextService.discardStaged(branchSessionId, stagedContextBody);
            throw failure;
        }

        log.info("会话分叉完成: sourceSessionId={}, branchSessionId={}, turnId={}",
                sessionId, branchSessionId, turnId);
        return sessionService.findById(branchSessionId);
    }

    /**
     * 分叉点没有可用的模型上下文时不写正文：新会话从零上下文起跑，历史消息仍然完整可见。
     */
    private String stageContext(long branchSessionId, List<Message> contextMessages) {
        if (contextMessages.isEmpty()) {
            return null;
        }
        return modelContextService.stage(branchSessionId, contextMessages);
    }
}
