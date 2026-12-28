package com.summit.lx.session.application.service.impl;

import cn.hutool.core.util.IdUtil;
import com.summit.core.conversation.message.Message;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.session.application.service.*;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionNameRules;
import com.summit.lx.session.domain.model.SessionSource;
import com.summit.lx.shared.exception.ClientException;
import com.summit.lx.shared.vo.SideChatVO;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

/**
 * 侧栏聊天会话创建：校验来源 → 继承上下文 → 落一条独立根的 SIDE 会话。
 *
 * <p><b>顺序不能反</b>：上下文必须在会话行落库之前写入 —— 写库失败时只需清掉上下文，
 * 不会留下一条「列表看不见、用户又删不掉」的幽灵会话行。反过来先落库再写上下文，
 * 中途失败就必然留下这种半成品。</p>
 *
 * <p><b>不加事务</b>：上下文写入包含正文落盘（预写 + 原子改名），塞进事务会让写锁等磁盘；
 * 两次写入之间的失败窗口由上面的顺序处理，不需要分布式补偿。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SideChatServiceImpl implements SideChatService {

    private final SessionAggregateService sessionAggregateService;
    private final SessionService sessionService;
    private final ModelContextService modelContextService;
    private final ActiveLoopContextRegistry activeContexts;

    @Autowired(required = false)
    private SessionExternalAgentResolver externalAgentResolver;
    @Autowired(required = false)
    private AcpClient acpClient;
    @Autowired(required = false)
    private AcpRemoteSessionRepository acpRemoteSessions;

    /** 测试注入点：配置外部 ACP 原生分叉协作者。 */
    public void configureExternalFork(SessionExternalAgentResolver resolver, AcpClient client,
                                      AcpRemoteSessionRepository remoteSessions) {
        this.externalAgentResolver = resolver;
        this.acpClient = client;
        this.acpRemoteSessions = remoteSessions;
    }

    @Override
    public Result<SideChatVO> create(Long sourceSessionId) {
        if (sourceSessionId == null) {
            throw new ClientException("来源会话ID不能为空");
        }
        Session source = sessionAggregateService.requireOwned(sourceSessionId);
        // 限一层：侧栏会话本身不再提供侧栏入口，省掉递归关系与递归清理，没有任何收益损失。
        if (source.getSource() == SessionSource.SIDE) {
            throw new ClientException("侧栏会话不支持再开侧栏");
        }

        long sideSessionId = IdUtil.getSnowflakeNextId();
        boolean remoteForked = forkExternalIfNeeded(source, sideSessionId);
        Integer inheritRound = remoteForked ? null : this.inheritContext(sideSessionId, sourceSessionId);
        try {
            sessionAggregateService.save(buildSideSession(source, sideSessionId));
        } catch (RuntimeException failure) {
            // 会话行没落成，写进去的上下文正文与远端指针就没有读者：当场清掉，别等孤儿清扫。
            if (remoteForked && acpRemoteSessions != null) {
                acpRemoteSessions.deleteByOwnerSessionIds(List.of(sideSessionId));
            }
            modelContextService.deleteBySessionIds(List.of(sideSessionId));
            throw failure;
        }
        log.info("创建侧栏会话: sourceSessionId={}, sideSessionId={}, remoteForked={}",
                sourceSessionId, sideSessionId, remoteForked);
        return Result.success(new SideChatVO(sessionService.findById(sideSessionId).getData(), inheritRound));
    }

    /** 外部 ACP 来源会话通过原生 {@code session/fork} 继承主会话上下文；不支持分叉时直接拒绝。 */
    private boolean forkExternalIfNeeded(Session source, long sideSessionId) {
        if (externalAgentResolver == null) {
            return false;
        }
        Optional<AcpPeer> externalPeer = externalAgentResolver.resolveExternalPeer(source);
        if (externalPeer.isEmpty()) {
            return false;
        }
        if (acpClient == null) {
            throw new ClientException("外部 ACP 客户端未就绪，无法开启侧栏对话");
        }
        AcpClient.ForkOutcome outcome = acpClient.forkSession(new AcpClient.ForkCommand(
                source.getId(), sideSessionId, externalPeer.get(), source.getCwd()));
        return outcome != null;
    }

    /**
     * 侧栏会话行：身份与工作区继承来源会话，执行归属独立。
     *
     * <p>{@code root_session_id} 恒为 {@link Session#ROOT_SESSION_ID}：侧栏要能并行执行，
     * 一旦填来源会话 id 就会被当成子代理会话，进入根视图槽位与主会话唤醒链。</p>
     */
    private Session buildSideSession(Session source, long sideSessionId) {
        return Session.builder()
                .id(sideSessionId)
                .name(SessionNameRules.toSideName(source.getName(), Session.MAX_SESSION_NAME_LENGTH, LocalTime.now()))
                // 侧栏名是「来源名 + 类型标签 + 创建时刻」，不参与首条消息改名。
                .nameAuto(false)
                .rootSessionId(Session.ROOT_SESSION_ID)
                .cwd(source.getCwd())
                .modelId(source.getModelId())
                .agentId(source.getAgentId())
                .teamId(source.getTeamId())
                // 执行身份随源会话当时的值复制。
                .executorAgentId(source.getExecutorAgentId())
                .source(SessionSource.SIDE)
                .sideSourceSessionId(source.getId())
                .isRead(true)
                .build();
    }

    /**
     * 继承来源会话的模型上下文快照，并按 tool_call 配对完备性处理。
     *
     * <p><b>优先取运行中的最新轮末视图</b>：来源会话正在跑时，{@code session_context} 还停在上一轮，
     * 只能从 {@link ActiveLoopContextRegistry} 读内存里的当前上下文；没有活跃快照（未运行、已挂起、
     * 已收尾）才回落到已提交的 {@code session_context}。两条来源都走同一份配对判据。</p>
     *
     * <p>配对齐全就整份原样用；残缺（典型情形：来源会话正挂在等审批）就从残缺的那条 AI 消息起
     * 整段丢弃。丢弃后可能为空 —— 此时不写上下文，侧栏从零上下文起步，而不是拒绝对话。</p>
     *
     * @return 继承自活跃快照时的轮次；无活跃快照或继承内容为空时为 {@code null}
     */
    private Integer inheritContext(long sideSessionId, Long sourceSessionId) {
        Optional<ActiveLoopContextRegistry.Snapshot> live = activeContexts.find(sourceSessionId);
        List<Message> snapshot = live.map(ActiveLoopContextRegistry.Snapshot::messages)
                .orElseGet(() -> modelContextService.find(sourceSessionId).orElse(List.of()));
        List<Message> usable = ToolCallPairing.trimmedToPairing(snapshot);
        if (usable.isEmpty()) {
            return null;
        }
        modelContextService.replace(sideSessionId, usable);
        // 继承基准与轮次必须留痕：出「侧栏怎么没跟上主会话」这类问题时，先看它继承的是哪一份。
        log.info("侧栏继承上下文: sourceSessionId={}, sideSessionId={}, basis={}, round={}, messages={}",
                sourceSessionId, sideSessionId, live.isPresent() ? "ACTIVE_LOOP" : "COMMITTED",
                live.map(ActiveLoopContextRegistry.Snapshot::round).orElse(null), usable.size());
        // 只有活跃快照才有「第几轮」可言；已提交上下文是上一轮的结果，不给轮次。
        return live.map(ActiveLoopContextRegistry.Snapshot::round).orElse(null);
    }
}
