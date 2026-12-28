package com.summit.lx.workflow.application.session;

import com.summit.core.conversation.message.Message;
import com.summit.ddd.application.vo.Result;
import com.summit.lx.acp.application.port.AcpClient;
import com.summit.lx.acp.domain.AcpPeer;
import com.summit.lx.acp.domain.AcpRemoteSessionRepository;
import com.summit.lx.session.application.port.SessionAttachmentStore;
import com.summit.lx.session.application.service.ModelContextService;
import com.summit.lx.session.application.service.SessionExternalAgentResolver;
import com.summit.lx.session.application.service.SessionService;
import com.summit.lx.session.domain.model.MessageAttachment;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.model.SessionMessage;
import com.summit.lx.shared.vo.SessionVO;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecord;
import com.summit.lx.workflow.infrastructure.tools.file.record.FileRecordStore;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.*;

/**
 * 会话分叉入口：校验 → 读历史 → 组装副本 → 事务外写上下文与基线正文 → 短事务落库。
 *
 * <p><b>顺序不能动</b>：校验必须在读历史之前（否则会为一次注定失败的请求读几百轮数据），
 * 组装必须在落库之前（主键重映射要一次算完，边写边算会留下半成品引用）。</p>
 *
 * <p><b>正文写盘在事务外</b>：上下文与文件基线落盘放进插入事务里会把写锁
 * 一直等到磁盘落定。事务只做「绑定标识与路径」。</p>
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
    private final FileRecordStore fileRecordStore;
    private final SessionAttachmentStore sessionAttachments;

    @Autowired(required = false)
    private SessionExternalAgentResolver externalAgentResolver;
    @Autowired(required = false)
    private AcpClient acpClient;
    @Autowired(required = false)
    private AcpRemoteSessionRepository acpRemoteSessions;

    /** 兼容旧单测：在测试中注入外部 ACP 分叉协作者。 */
    void configureExternalFork(SessionExternalAgentResolver resolver, AcpClient client,
                               AcpRemoteSessionRepository remoteSessions) {
        this.externalAgentResolver = resolver;
        this.acpClient = client;
        this.acpRemoteSessions = remoteSessions;
    }

    @Override
    public Result<SessionVO> branch(Long sessionId, Long turnId) {
        Session source = validator.validate(sessionId, turnId);

        SessionBranchSource origin = historyReader.read(sessionId, turnId);

        SessionBranchCopies copies = assembler.assemble(source, origin);

        Long branchSessionId = copies.session().getId();
        boolean remoteForked = forkExternalIfNeeded(source, branchSessionId);
        String stagedContextBody = remoteForked ? null : this.stageContext(branchSessionId, origin.contextMessages());
        StagedBaselines stagedBaselines = StagedBaselines.EMPTY;
        List<String> attachmentIds = collectAttachmentIds(copies.messages());
        try {
            stagedBaselines = this.stageBaselines(copies.fileRecords());
            if (!attachmentIds.isEmpty()) {
                sessionAttachments.copyToSession(sessionId, branchSessionId, attachmentIds);
            }
            writer.write(copies, stagedContextBody, stagedBaselines.pathsByRecordId());
        } catch (RuntimeException failure) {
            // 落库在绑定正文之前就失败时，事务回滚回调还没登记过，预写文件、复制附件与远端指针得在这里回收。
            if (remoteForked && acpRemoteSessions != null) {
                acpRemoteSessions.deleteByOwnerSessionIds(List.of(branchSessionId));
            }
            modelContextService.discardStaged(branchSessionId, stagedContextBody);
            stagedBaselines.discardWith(fileRecordStore);
            if (!attachmentIds.isEmpty()) {
                sessionAttachments.deleteSession(branchSessionId);
            }
            throw failure;
        }

        log.info("会话分叉完成: sourceSessionId={}, branchSessionId={}, turnId={}, remoteForked={}",
                sessionId, branchSessionId, turnId, remoteForked);
        return sessionService.findById(branchSessionId);
    }

    /** 外部 ACP 会话通过原生 {@code session/fork} 派生独立远端会话并写目标指针；非外部会话跳过。 */
    private boolean forkExternalIfNeeded(Session source, long branchSessionId) {
        if (externalAgentResolver == null) {
            return false;
        }
        Optional<AcpPeer> externalPeer = externalAgentResolver.resolveExternalPeer(source);
        if (externalPeer.isEmpty()) {
            return false;
        }
        if (acpClient == null) {
            throw new com.summit.lx.shared.exception.ClientException("外部 ACP 客户端未就绪，无法分叉会话");
        }
        AcpClient.ForkOutcome outcome = acpClient.forkSession(new AcpClient.ForkCommand(
                source.getId(), branchSessionId, externalPeer.get(), source.getCwd()));
        return outcome != null;
    }

    private static List<String> collectAttachmentIds(List<SessionMessage> messages) {
        if (messages == null || messages.isEmpty()) {
            return List.of();
        }
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        for (SessionMessage message : messages) {
            if (message.getAttachments() == null) {
                continue;
            }
            for (MessageAttachment attachment : message.getAttachments()) {
                if (attachment.id() != null && !attachment.id().isBlank()) {
                    ids.add(attachment.id());
                }
            }
        }
        return List.copyOf(ids);
    }

    /** 事务外预写带基线的文件记录正文；中途写盘失败时立即清理本批已建目录再抛出异常。 */
    private StagedBaselines stageBaselines(List<FileRecord> fileRecords) {
        Map<String, String> pathsByRecordId = new HashMap<>();
        Set<String> executionKeys = new LinkedHashSet<>();
        try {
            for (FileRecord record : fileRecords) {
                if (record.baseline() == null) {
                    continue;
                }
                String executionKey = String.valueOf(record.executionId());
                executionKeys.add(executionKey);
                String path = fileRecordStore.stageBaseline(record.executionId(), record.id(), record.baseline());
                pathsByRecordId.put(String.valueOf(record.id()), path);
            }
            return executionKeys.isEmpty()
                    ? StagedBaselines.EMPTY
                    : new StagedBaselines(Map.copyOf(pathsByRecordId), Set.copyOf(executionKeys));
        } catch (RuntimeException failure) {
            fileRecordStore.discardStagedBaselines(executionKeys);
            throw failure;
        }
    }

    private record StagedBaselines(Map<String, String> pathsByRecordId, Set<String> executionKeys) {

        private static final StagedBaselines EMPTY = new StagedBaselines(Map.of(), Set.of());

        private void discardWith(FileRecordStore store) {
            if (!executionKeys.isEmpty()) {
                store.discardStagedBaselines(executionKeys);
            }
        }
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
