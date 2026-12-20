package com.summit.dp.workflow.infrastructure.tools.sub_agent.session;

import cn.hutool.core.util.IdUtil;
import com.summit.core.conversation.message.Message;
import com.summit.dp.acp.domain.AcpPeer;
import com.summit.dp.agent.application.vo.AgentVO;
import com.summit.dp.session.application.service.ModelContextService;
import com.summit.dp.session.domain.model.Session;
import com.summit.dp.session.domain.model.SessionNameRules;
import com.summit.dp.session.domain.model.SessionSource;
import com.summit.dp.session.domain.repo.SessionRepository;
import com.summit.dp.workflow.application.chat.ChildSessionCreator;
import com.summit.dp.workflow.application.chat.ChildSessionCreator.ChildSessionSpec;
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

    /** 缺省复用：{@link #resolve(Long, AgentVO, boolean)} 的 {@code newSession=false} 形态。 */
    public SubSessionTarget resolve(Long rootSessionId, AgentVO agent) {
        return resolve(rootSessionId, agent, false);
    }

    /**
     * 解析本次委派应落到哪个子会话。
     *
     * <p><b>复用判据</b>：{@code root_session_id + agent_id} 同时相等，命中时把该会话的
     * {@code session_context} 作为本次执行的既有上下文一并返回 —— 框架约定
     * {@code AgentRequest.messages} 是执行期对话历史的唯一来源（运行时不按 id 回读），
     * 不在把历史交出去，子 Agent 就会「接着聊」却看不到之前聊过什么。</p>
     *
     * <p><b>上下文缺失只降级、不回退</b>：{@code session_context} 可能因压缩失败或历史数据
     * 未迁移而不存在，此时返回空历史，绝不让复用失败而退化成派生 —— 那会凭空产生第二个子会话。</p>
     *
     * <p>本方法<b>只读</b>：不写任何会话行。建行时机交给 {@link #createSubSession}。</p>
     *
     * @param rootSessionId 根会话 id，可为 null
     * @param agent         本次被委派的 Agent
     * @param newSession    {@code true}=不复用、直接派下一路；{@code false}=命中既有则复用
     */
    public SubSessionTarget resolve(Long rootSessionId, AgentVO agent, boolean newSession) {
        if (!newSession && rootSessionId != null && agent != null) {
            Optional<Session> existing = sessionRepository.findByRootAndAgent(rootSessionId, agent.getId());
            if (existing.isPresent()) {
                Long subSessionId = existing.get().getId();
                List<Message> priorMessages = modelContextService.find(subSessionId).orElse(List.of());
                return SubSessionTarget.reused(String.valueOf(subSessionId), priorMessages);
            }
        }
        return SubSessionTarget.fresh(String.valueOf(IdUtil.getSnowflakeNextId()));
    }

    /** 外部标准 ACP 委派的缺省解析，同 {@link #resolve(Long, AgentVO)}。 */
    public SubSessionTarget resolveExternal(Long rootSessionId, AcpPeer peer) {
        return resolveExternal(rootSessionId, peer, false);
    }

    /**
     * 解析外部标准 ACP Agent 委派应落到的子会话：按 {@code (root_session_id, external_peer_key)}
     * 复用，或 {@code newSession=true} 时派新一路；远端上下文由外部 ACP 子进程自行维护，不读本地
     * {@code session_context}。
     */
    public SubSessionTarget resolveExternal(Long rootSessionId, AcpPeer peer, boolean newSession) {
        if (!newSession && rootSessionId != null && peer != null && peer.getPeerKey() != null
                && !peer.getPeerKey().isBlank()) {
            Optional<Session> existing = sessionRepository.findByRootAndExternalPeerKey(rootSessionId, peer.getPeerKey());
            if (existing.isPresent()) {
                return SubSessionTarget.reused(String.valueOf(existing.get().getId()), List.of());
            }
        }
        return SubSessionTarget.fresh(String.valueOf(IdUtil.getSnowflakeNextId()));
    }

    /**
     * 为这一路新建子会话行（复用路径<b>不得</b>调用），写入复用键、序号与带序号后缀的名字。
     *
     * <p><b>调用方必须已在根会话控制锁内</b>：序号是读-改-写（{@code MAX(seq)+1} → INSERT），
     * 锁外取号时两路并发会拿到同一个号，唯一索引把竞态变成一次建行失败。</p>
     *
     * <p>落库时机必须早于子会话第一条消息 / 上下文快照 —— 消息必须挂在已存在的会话上。</p>
     *
     * @param subSessionId  预分配的子会话 id（雪花）
     * @param rootSessionId 所属根会话 id；{@code null} 时按 {@code 0}（自身即根）落库
     * @param cwd           关联工作目录
     * @param agent         被委派的本地 Agent
     * @param task          本轮任务正文（命名兜底）
     */
    public void createSubSession(Long subSessionId, Long rootSessionId, String cwd, AgentVO agent, String task) {
        int seq = sessionRepository.nextSeqByRootAndAgent(rootSessionId, agent == null ? null : agent.getId());
        String name = SessionNameRules.toSubSessionName(
                SessionNameRules.firstNonBlankName("子代理会话", agent == null ? null : agent.getName(), task), seq);
        childSessionCreator.create(new ChildSessionSpec(
                subSessionId,
                rootSessionId,
                cwd,
                agent == null ? null : agent.getId(),
                null,
                SessionSource.USER,
                name,
                seq));
    }

    /**
     * 为外部标准 ACP Agent 新建一路子会话行，与 {@link #createSubSession} 对称（序号按 peerKey 分配）。
     *
     * @see #createSubSession 调用方同样必须已在根会话控制锁内
     */
    public void createExternalSubSession(Long subSessionId, Long rootSessionId, String cwd, AcpPeer peer, String task) {
        String peerKey = peer == null ? null : peer.getPeerKey();
        int seq = sessionRepository.nextSeqByRootAndExternalPeer(rootSessionId, peerKey);
        String name = SessionNameRules.toSubSessionName(SessionNameRules.firstNonBlankName("外部代理会话",
                peer == null ? null : peer.getName(), peerKey, task), seq);
        childSessionCreator.create(new ChildSessionSpec(
                subSessionId,
                rootSessionId,
                cwd,
                null,
                peerKey,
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
