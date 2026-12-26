package com.summit.lx.workflow.infrastructure.memory;

import com.summit.core.runtime.workspace.Workspace;
import com.summit.lx.session.domain.model.Session;
import com.summit.lx.session.domain.repo.SessionRepository;
import com.summit.lx.shared.model.ModelHeaderTemplates;
import com.summit.runtime.workspace.LocalWorkspace;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * 加载旁路记忆沉淀所需的执行上下文与会话绑定工作空间（仅限根会话）。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationContextLoader {

    private final ExecutionContextExtractor contextExtractor;
    private final SessionRepository sessionRepository;

    public Optional<DistillationContext> load(String executionId, Long sessionId) {
        if (executionId == null || executionId.isBlank() || sessionId == null) {
            log.debug("记忆沉淀上下文缺失：执行或会话标识为空 executionId={}, sessionId={}", executionId, sessionId);
            return Optional.empty();
        }
        Session session = sessionRepository.findById(sessionId).orElse(null);
        if (session == null || session.isSubSession() || session.isScheduled()) {
            log.debug("记忆沉淀上下文跳过：会话不存在、为子会话或定时任务会话 executionId={}, sessionId={}", executionId, sessionId);
            return Optional.empty();
        }
        ExecutionContextExtractor.ExtractedExecution extracted = contextExtractor.extract(executionId).orElse(null);
        if (extracted == null) {
            log.debug("记忆沉淀上下文缺失：无可用执行快照 executionId={}, sessionId={}", executionId, sessionId);
            return Optional.empty();
        }
        Workspace workspace = resolveWorkspace(session.getCwd());
        log.debug("记忆沉淀上下文就绪 executionId={}, sessionId={}, workspace={}", executionId, sessionId,
                workspace == null ? "none" : workspace.workDir());
        return Optional.of(new DistillationContext(executionId, sessionId, workspace, extracted));
    }

    private Workspace resolveWorkspace(String cwd) {
        if (cwd == null || cwd.isBlank()) {
            return null;
        }
        return new LocalWorkspace("memory-distill", cwd);
    }

    public record DistillationContext(
            String executionId,
            Long sessionId,
            Workspace workspace,
            ExecutionContextExtractor.ExtractedExecution extracted) {

        /**
         * 本次沉淀的请求头上下文。
         *
         * <p>装载器已拒给子会话与定时任务会话，所以这里的会话就是根会话；执行标识一并带上，
         * 让 {@code {{executionId}}} 也能渲染。</p>
         */
        public ModelHeaderTemplates.HeaderContext headerContext() {
            return ModelHeaderTemplates.HeaderContext.of(sessionId, sessionId, executionId);
        }
    }
}
