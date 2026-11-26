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
                return;
            }

            ExecutionContextExtractor.ExtractedExecution extracted = context.extracted();
            boolean hasEdits = !extracted.editedFiles().isEmpty();
            int minToolCalls = settings.getDistill().getMinToolCalls();
            boolean reachedToolsThreshold = extracted.toolCallCount() >= minToolCalls;
            if (!hasEdits && !reachedToolsThreshold) {
                log.debug("自动记忆沉淀跳过：无文件改动且工具调用次数({})未达阈值({}) executionId={}",
                        extracted.toolCallCount(), minToolCalls, executionId);
                return;
            }

            boolean hasWorkspace = context.workspace() != null;
            MemoryDistillationPrompt.DistillationInput input = new MemoryDistillationPrompt.DistillationInput(
                    extracted.conversationText(),
                    extracted.editedFiles(),
                    writer.userMemorySnapshot(),
                    hasWorkspace ? writer.wikiOutline(context.workspace()) : List.of(),
                    hasWorkspace);
            String userInput = MemoryDistillationPrompt.buildUserInput(input);

            String rawResponse = compactModelClient.chat(MemoryDistillationPrompt.SYSTEM_PROMPT, userInput).orElse(null);
            MemoryDistillationPrompt.DistillationPayload payload =
                    MemoryDistillationPrompt.parse(rawResponse).orElse(null);
            if (payload == null || payload.skip()) {
                return;
            }
            writer.persist(context, payload);
        } catch (Exception error) {
            log.warn("旁路记忆沉淀异常（已忽略，不影响主会话）: executionId={}, sessionId={}, reason={}",
                    executionId, sessionId, error.getMessage());
        }
    }
}
