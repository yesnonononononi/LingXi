package com.summit.lx.workflow.infrastructure.tools.plan;

import com.fasterxml.jackson.databind.JsonNode;
import com.summit.core.compact.ContextAttachmentProvider;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCallKeys;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.toolcall.domain.model.ToolCallOutcome;
import com.summit.lx.toolcall.domain.model.ToolCallType;
import com.summit.lx.toolcall.domain.repo.ToolCallRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** 计划正文及拍板结论按执行读取，不混入其他模块的附件。 */
@Component
@RequiredArgsConstructor
public class PlanContextAttachmentProvider implements ContextAttachmentProvider {
    private final ToolCallRepository repository;
    private final ToolCallConverter converter;

    @Override
    public int order() { return -800; }

    @Override
    public Optional<String> attachment(Serializable executionId) {
        if (executionId == null) return Optional.empty();
        long id;
        try {
            id = Long.parseLong(executionId.toString());
        } catch (NumberFormatException failure) {
            return Optional.empty();
        }
        return repository.listByExecutionId(id).stream()
                .filter(toolCall -> toolCall.getType() == ToolCallType.PROMISE)
                .filter(toolCall -> converter.resolveKind(toolCall.getContent()) == ToolCallKind.PLAN)
                .reduce((first, second) -> second)
                .map(toolCall -> {
                    JsonNode content = converter.parse(toolCall.getContent());
                    String title = content == null ? "" : content.path(ToolCallKeys.TITLE).asText("");
                    String text = content == null ? "" : content.path(ToolCallKeys.TEXT).asText("");
                    String base = (title.isBlank() ? "" : "# " + title + "\n") + text;
                    Map<String, String> answers = converter.readDecisionAnswers(toolCall.getRawOutput());
                    // 只有已落定的批准/作答结论才进压缩附件：放弃态里用户勾的选择只是参考意见。
                    ToolCallOutcome outcome = converter.readOutcome(toolCall);
                    boolean settled = outcome == ToolCallOutcome.APPROVED || outcome == ToolCallOutcome.ANSWERED;
                    if (answers.isEmpty() || !settled) {
                        return base;
                    }
                    List<ToolCallConverter.PlanDecision> decisions = converter.readPlanDecisions(toolCall.getContent());
                    List<String> lines = formatDecisionLines(decisions, answers);
                    return base + "\n\n## 已拍板结论\n" + String.join("\n", lines);
                });
    }

    /** 按计划书内嵌问题顺序拼入结论行；若有未匹配到题干的键，保留在末尾避免丢失。 */
    private static List<String> formatDecisionLines(List<ToolCallConverter.PlanDecision> decisions,
                                                    Map<String, String> answers) {
        List<String> lines = new ArrayList<>(answers.size());
        Set<String> rendered = new LinkedHashSet<>();
        for (ToolCallConverter.PlanDecision decision : decisions) {
            String answer = answers.get(decision.id());
            if (answer != null) {
                lines.add("- " + decision.question() + " → " + answer);
                rendered.add(decision.id());
            }
        }
        for (Map.Entry<String, String> entry : answers.entrySet()) {
            if (!rendered.contains(entry.getKey())) {
                lines.add("- " + entry.getKey() + " → " + entry.getValue());
            }
        }
        return lines;
    }
}
