package com.summit.lx.workflow.application.session;

import com.summit.lx.session.application.service.SessionAggregateService;
import com.summit.lx.session.application.service.SessionExternalAgentResolver;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.turn.application.service.ChatTurnService;
import com.summit.lx.turn.domain.model.ChatTurn;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Objects;

/** 会话分叉的前置校验：目标会话可复制，且分叉那一轮已经结束；外部 ACP 会话仅允许从最新轮次分叉。 */
@Component
public class SessionBranchValidator {

    private final SessionAggregateService sessionAggregateService;
    private final ChatTurnService chatTurnService;
    private final SessionExternalAgentResolver externalAgentResolver;

    @Autowired
    public SessionBranchValidator(SessionAggregateService sessionAggregateService,
                                  ChatTurnService chatTurnService,
                                  @Autowired(required = false) SessionExternalAgentResolver externalAgentResolver) {
        this.sessionAggregateService = sessionAggregateService;
        this.chatTurnService = chatTurnService;
        this.externalAgentResolver = externalAgentResolver;
    }

    /** 兼容旧单测构造器。 */
    public SessionBranchValidator(SessionAggregateService sessionAggregateService,
                                  ChatTurnService chatTurnService) {
        this(sessionAggregateService, chatTurnService, null);
    }

    /**
     * 校验并返回待分叉的源会话。
     *
     * <p><b>为什么判据是「这一轮已终结」而不是「会话闲置」</b>：复制范围只含分叉点及之前的轮次，
     * 与之后还在跑的轮次无关。早先按会话级执行状态拦，会连历史轮次一起挡掉 —— 用户想从一条
     * 早已完成的对话另开一条线，会话里还有别的轮次在跑并不影响这次复制。</p>
     *
     * <p><b>为什么未终结的轮次必须拒</b>：AI 消息与工具卡片还在流式写入，复制到的是半轮历史，
     * 新会话会停在一个永远补不上的状态。</p>
     *
     * <p>校验必须早于读历史：一次注定失败的请求不该先把几百轮数据读进内存。</p>
     *
     * @throws ClientException 会话不存在、是子会话、轮次不属于该会话，或该轮次尚未结束
     */
    public Session validate(Long sessionId, Long turnId) {
        throwIf(sessionId == null, "会话ID不能为空");
        throwIf(turnId == null, "分叉轮次不能为空");
        Session session = sessionAggregateService.requireOwned(sessionId);
        // 子会话是子 Agent 的派生工作区，它的历史由主理人的委派关系解释；单独分叉出来没有意义。
        throwIf(session.isSubSession(), "子会话不支持分叉");
        ChatTurn branchPoint = chatTurnService.findByIds(List.of(turnId)).get(turnId);
        throwIf(branchPoint == null, "分叉轮次不存在");
        throwIf(!sessionId.equals(branchPoint.getSessionId()), "分叉轮次不属于该会话");
        throwIf(branchPoint.getStatus() == null || !branchPoint.getStatus().isTerminal(),
                "这一轮还没有结束，等它完成后才能分叉");
        if (externalAgentResolver != null && externalAgentResolver.isExternalSession(session)) {
            Long latestTurnId = chatTurnService.findLatestTurnId(sessionId).orElse(null);
            throwIf(latestTurnId != null && !Objects.equals(latestTurnId, turnId),
                    "外部 ACP 会话仅支持从最新一轮分叉");
        }
        return session;
    }

    private void throwIf(boolean condition, String err) {
        if (condition) throw new ClientException(err);
    }
}
