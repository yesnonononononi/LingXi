package com.summit.lx.workflow.infrastructure.tools.sub_agent.session;

import cn.hutool.core.util.IdUtil;
import com.summit.core.conversation.message.Message;
import com.summit.lx.agent.application.vo.AgentVO;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionNameRules;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.workflow.application.chat.ChildSessionCreator;
import com.summit.lx.workflow.application.chat.ChildSessionCreator.ChildSessionSpec;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * 子会话的「复用或派生」判定，以及会话行的落库与回收。
 *
 * <p>同一个根会话下的同一个 Agent（或同一个外部 ACP peer）可以有多路并行子会话，每路一个
 * {@code seq}（第几路）。缺省（{@code newSession=false}）复用既有最新一路；显式要新会话时跳过
 * 复用直接派下一路。<b>序号由 {@code MAX(seq)+1} 分配，调用方必须已在根会话控制锁内</b>
 * —— 与 {@code SessionExecutionRegistry#registerPendingChild} 同一把锁；否则并发两路会读到同一个
 * max，唯一索引只把竞态变成一次建行失败。</p>
 *
 * <p><b>建行前移</b>：会话行由委派工具在提交前同步落库（不再在异步体里建），失败、取消与唯一键
 * 冲突都能就地报回模型，而不是「先回执已受理、再异步追认建不出来」。未开跑就撤销时由提交方调
 * {@link #discardSubSession} 收回刚建的行（复用的行不能删，那是既有归属）。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SubSessionResolver {

    private final SessionRepository sessionRepository;
    private final ModelContextService modelContextService;
    private final ChildSessionCreator childSessionCreator;

    /**
     * 解析本次委派应落到哪个子会话；是否加载本地历史上下文由调用方策略显式声明。
     *
     * <p><b>复用判据</b>：{@code root_session_id + agent_id} 同时相等。上下文缺失只降级为空历史，
     * 绝不回退成派生。本方法<b>只读</b>：建行时机交给 {@link #createSubSession}。</p>
     *
     * @param rootSessionId          根会话 id，可为 null
     * @param agent                  本次被委派的 Agent
     * @param newSession             {@code true}=不复用、直接派下一路；{@code false}=命中既有则复用
     * @param loadLocalPriorMessages 命中复用时是否加载本地 {@code session_context} 历史
     */
    public SubSessionTarget resolve(Long rootSessionId, AgentVO agent, boolean newSession,
                                    boolean loadLocalPriorMessages) {
        if (!newSession && rootSessionId != null && agent != null) {
            Optional<Session> existing = sessionRepository.findByRootAndAgent(rootSessionId, agent.getId());
            if (existing.isPresent()) {
                Long subSessionId = existing.get().getId();
                List<Message> priorMessages = loadLocalPriorMessages
                        ? modelContextService.find(subSessionId).orElse(List.of())
                        : List.of();
                return SubSessionTarget.reused(String.valueOf(subSessionId), priorMessages);
            }
        }
        return SubSessionTarget.fresh(String.valueOf(IdUtil.getSnowflakeNextId()));
    }

    /**
     * 为这一路新建子会话行（复用路径<b>不得</b>调用），兜底名称标签由调用方策略提供。
     */
    public void createSubSession(Long subSessionId, Long rootSessionId, String cwd, AgentVO agent,
                                 String task, String fallbackLabel) {
        int seq = sessionRepository.nextSeqByRootAndAgent(rootSessionId, agent == null ? null : agent.getId());
        String resolvedFallback = (fallbackLabel == null || fallbackLabel.isBlank()) ? "子代理会话" : fallbackLabel;
        String name = SessionNameRules.toSubSessionName(
                SessionNameRules.firstNonBlankName(resolvedFallback, agent == null ? null : agent.getName(), task), seq);
        childSessionCreator.create(new ChildSessionSpec(
                subSessionId,
                rootSessionId,
                cwd,
                agent == null ? null : agent.getId(),
                SessionSource.USER,
                name,
                seq));
    }

    /**
     * 未经启动就撤销时，收回刚建好的子会话行。
     *
     * <p>复用的行不能动（那是既有归属）；失败只告警不抛 —— 清理不能把原始失败盖掉，
     * 孤儿行只是垃圾，不是数据损坏。</p>
     */
    public void discardSubSession(Long subSessionId) {
        try {
            sessionRepository.deleteByIds(List.of(subSessionId));
        } catch (RuntimeException e) {
            log.warn("清理未开跑的子会话行失败: subSessionId={}", subSessionId, e);
        }
    }
}
