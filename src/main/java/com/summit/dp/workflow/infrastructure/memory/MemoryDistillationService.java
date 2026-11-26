package com.summit.dp.workflow.infrastructure.memory;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 执行收口后的旁路记忆沉淀编排入口。
 *
 * <p>依次执行：开关与压缩模型门禁 → 提取检查点与文件修改 → 工具/编辑触发阈值门禁 →
 * 专用压缩模型 JSON 抽取 → 落盘工作记忆/项目 wiki/用户长期记忆（超限最多单次精简）。</p>
 *
 * <p>链路日志口径：真正进入沉淀后按 {@code step=start/input/model/done} 各打一条 INFO，
 * 统一带 {@code exec=} 与 {@code session=}，配合落盘侧的 {@code step=persist} 可按执行 ID 还原全过程；
 * 门禁未通过的跳过仍留在 DEBUG，避免关闭开关时刷屏。</p>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MemoryDistillationService {

    private final CompactModelClient compactModelClient;
    private final MemoryDistillationContextLoader contextLoader;
    private final MemoryDistillationWriter writer;
    private final MemorySettings settings;

    public void distill(String executionId, Long sessionId) {
        try {
            if (!compactModelClient.isAutoDistillEnabled()) {
                return;
            }
            if (!compactModelClient.hasCompactModel()) {
                log.debug("自动记忆沉淀跳过：未配置专用压缩模型 executionId={}", executionId);
                return;
            }
            MemoryDistillationContextLoader.DistillationContext context =
                    contextLoader.load(executionId, sessionId).orElse(null);
            if (context == null) {
                log.debug("自动记忆沉淀跳过：上下文不可用 executionId={}, sessionId={}", executionId, sessionId);
                return;
            }

            long startNanos = System.nanoTime();
            ExecutionContextExtractor.ExtractedExecution extracted = context.extracted();
            boolean hasEdits = !extracted.editedFiles().isEmpty();
            int minToolCalls = settings.getDistill().getMinToolCalls();
            boolean reachedToolsThreshold = extracted.toolCallCount() >= minToolCalls;
            if (!hasEdits && !reachedToolsThreshold) {
                log.debug("自动记忆沉淀跳过：无文件改动且工具调用次数({})未达阈值({}) executionId={}",
                        extracted.toolCallCount(), minToolCalls, executionId);
                return;
            }
            String workspaceDesc = context.workspace() == null ? "none" : context.workspace().workDir();
            log.info("[记忆沉淀] step=start exec={} session={} workspace={} toolCalls={} editedFiles={} conversationChars={}",
                    executionId, sessionId, workspaceDesc, extracted.toolCallCount(),
                    extracted.editedFiles().size(), extracted.conversationText().length());

            boolean hasWorkspace = context.workspace() != null;
            MemoryDistillationPrompt.UserMemorySnapshot snapshot = writer.userMemorySnapshot();
            List<String> wikiOutline = hasWorkspace ? writer.wikiOutline(context.workspace()) : List.of();
            String userInput = MemoryDistillationPrompt.buildUserInput(
                    new MemoryDistillationPrompt.DistillationInput(
                            extracted.conversationText(),
                            extracted.editedFiles(),
                            snapshot,
                            wikiOutline,
                            hasWorkspace));
            log.info("[记忆沉淀] step=input exec={} session={} userMemoryTokens={}/{} outlineWikis={} inputChars={}",
                    executionId, sessionId, snapshot.tokens(), snapshot.maxTokens(), wikiOutline.size(),
                    userInput.length());

            long modelNanos = System.nanoTime();
            String rawResponse = compactModelClient.chat(MemoryDistillationPrompt.SYSTEM_PROMPT, userInput).orElse(null);
            long modelMillis = millisSince(modelNanos);
            int rawChars = rawResponse == null ? 0 : rawResponse.length();
            MemoryDistillationPrompt.DistillationPayload payload =
                    MemoryDistillationPrompt.parse(rawResponse).orElse(null);
            if (payload == null) {
                log.info("[记忆沉淀] step=done exec={} session={} result=parse-failed modelMs={} rawChars={} costMs={}",
                        executionId, sessionId, modelMillis, rawChars, millisSince(startNanos));
                return;
            }
            if (payload.skip()) {
                log.info("[记忆沉淀] step=done exec={} session={} result=skip modelMs={} rawChars={} costMs={}",
                        executionId, sessionId, modelMillis, rawChars, millisSince(startNanos));
                return;
            }
            writer.persist(context, payload);
            log.info("[记忆沉淀] step=done exec={} session={} result=persisted modelMs={} rawChars={} costMs={}",
                    executionId, sessionId, modelMillis, rawChars, millisSince(startNanos));
        } catch (Exception error) {
            log.warn("旁路记忆沉淀异常（已忽略，不影响主会话）: executionId={}, sessionId={}, reason={}",
                    executionId, sessionId, error.getMessage());
        }
    }

    private long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
