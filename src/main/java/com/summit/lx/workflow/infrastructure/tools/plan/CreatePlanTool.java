package com.summit.lx.workflow.infrastructure.tools.plan;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.tool.ConcurrentPolicy;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.execution.UnattendedGuard;
import com.summit.lx.toolcall.application.command.ToolCallRegisterCommand;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.application.service.ToolCallRegistrar;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.tools.application.port.ToolCatalog;
import com.summit.lx.workflow.infrastructure.harness.ExecutionIdentity;
import com.summit.lx.workflow.infrastructure.tools.arguments.PlanCreateArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.PlanDecisionItem;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentException;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** 只登记准备中的计划，旧执行退出后才开放审批。 */
@Slf4j
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.CREATE_PLAN,
    name = ToolCatalog.CREATE_PLAN,
    executor = CreatePlanTool.class,
    description = """
        Submit an implementation plan for user approval; the call blocks until the user accepts or rejects it. Use for multi-file or high-impact work, not single-step edits. create_checklist tracks steps instead.
        """,
    parametersJsonSchema = """
        {
          "type": "object",
          "properties": {
            "title": {
              "type": "string",
              "description": "Plan title."
            },
            "summary": {
              "type": "string",
              "description": "Optional one-line summary."
            },
            "text": {
              "type": "string",
              "description": "Plan Markdown body."
            },
            "decisions": {
              "type": "array",
              "maxItems": 10,
              "description": "Optional branches to decide.",
              "items": {
                "type": "object",
                "properties": {
                  "id": {
                    "type": "string",
                    "description": "Optional; invalid ids become d1, d2, ..."
                  },
                  "question": {
                    "type": "string",
                    "description": "User question."
                  },
                  "options": {
                    "type": "array",
                    "description": "Optional answers.",
                    "items": {
                      "type": "string"
                    }
                  }
                },
                "required": ["question"],
                "additionalProperties": false
              }
            }
          },
          "required": ["title", "text"],
          "additionalProperties": false
        }
        """,
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = false,
    maxOutput = 5_000,
    timeout = 6_000L)
public class CreatePlanTool implements ToolExecutor {

    private static final int MAX_DECISIONS = 10;
    private static final Pattern VALID_DECISION_ID = Pattern.compile("^[A-Za-z0-9]+$");

    private final ObjectMapper objectMapper;
    private final ToolCallRegistrar registrar;
    private final ToolCallConverter converter;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution toolExecution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(toolExecution.getAttributes(), "creating an approval plan");
        if (unattended != null) {
            return unattended;
        }
        String args = toolExecution.getArgs();
        try {
            PlanCreateArgument argument = ToolArgumentReader.read(args, PlanCreateArgument.class);
            ToolCallConverter.PlanContent plan = normalize(argument);
            long executionId = Long.parseLong(toolExecution.getExecutionId());
            long sessionId = ExecutionIdentity.sessionId(toolExecution);
            String toolCallId = toolExecution.getId();

            registrar.registerPromise(ToolCallRegisterCommand.promise(
                    toolCallId, sessionId, executionId, ToolCatalog.CREATE_PLAN, ToolCallKind.PLAN,
                    plan.title(),
                    converter.planContent(plan),
                    converter.rawInput(args)));
            // 工具结果保持中性：模型已看到自己提交的计划书，用户回复随后回填原工具槽位。
            return ToolExecuteResult.promise("Waiting for the user.");
        } catch (ToolArgumentException e) {
            log.info("计划参数不可用: reason={}", e.getMessage());
            return ToolExecuteResult.err(e.getMessage());
        }
    }

    /**
     * 校验并归一化计划书参数；待拍板项缺失、重复或非法 id 按 {@code d1, d2, ...} 分配稳定唯一值。
     */
    static ToolCallConverter.PlanContent normalize(PlanCreateArgument argument) {
        if (argument == null) {
            throw new ToolArgumentException("计划参数不能为空");
        }
        String title = argument.getTitle() == null ? "" : argument.getTitle().trim();
        if (title.isEmpty()) {
            throw new ToolArgumentException("计划标题 title 不能为空");
        }
        String text = argument.getText() == null ? "" : argument.getText();
        if (text.isBlank()) {
            throw new ToolArgumentException("计划正文 text 不能为空");
        }
        String summary = argument.getSummary() == null ? null : argument.getSummary().trim();
        if (summary != null && summary.isEmpty()) {
            summary = null;
        }
        List<ToolCallConverter.PlanDecision> decisions = normalizeDecisions(argument.getDecisions());
        return new ToolCallConverter.PlanContent(title, summary, text, decisions);
    }

    /** 两遍归一化：首遍保留模型给出的首个合法 id，避免自动生成号与后续合法 id 冲突。 */
    private static List<ToolCallConverter.PlanDecision> normalizeDecisions(List<PlanDecisionItem> rawItems) {
        if (rawItems == null || rawItems.isEmpty()) {
            return List.of();
        }
        if (rawItems.size() > MAX_DECISIONS) {
            throw new ToolArgumentException("待拍板项 decisions 最多允许 " + MAX_DECISIONS + " 项");
        }
        List<String> questions = new ArrayList<>(rawItems.size());
        List<List<String>> optionsList = new ArrayList<>(rawItems.size());
        List<String> candidates = new ArrayList<>(rawItems.size());
        Set<String> reserved = new HashSet<>();

        for (int index = 0; index < rawItems.size(); index++) {
            PlanDecisionItem item = rawItems.get(index);
            if (item == null) {
                throw new ToolArgumentException("待拍板项第 " + (index + 1) + " 项不能为空");
            }
            String question = item.getQuestion() == null ? "" : item.getQuestion().trim();
            if (question.isEmpty()) {
                throw new ToolArgumentException("待拍板项第 " + (index + 1) + " 项缺少 question");
            }
            questions.add(question);
            optionsList.add(cleanOptions(item.getOptions()));
            String rawId = item.getId() == null ? "" : item.getId().trim();
            if (VALID_DECISION_ID.matcher(rawId).matches() && reserved.add(rawId)) {
                candidates.add(rawId);
            } else {
                candidates.add(null);
            }
        }

        Set<String> assigned = new HashSet<>(reserved);
        List<ToolCallConverter.PlanDecision> normalized = new ArrayList<>(rawItems.size());
        int nextIndex = 1;
        for (int index = 0; index < rawItems.size(); index++) {
            String id = candidates.get(index);
            if (id == null) {
                do {
                    id = "d" + nextIndex++;
                } while (!assigned.add(id));
            }
            normalized.add(new ToolCallConverter.PlanDecision(id, questions.get(index), optionsList.get(index)));
        }
        return List.copyOf(normalized);
    }

    private static List<String> cleanOptions(List<String> options) {
        if (options == null || options.isEmpty()) {
            return List.of();
        }
        List<String> cleaned = new ArrayList<>(options.size());
        for (String option : options) {
            if (option == null) {
                continue;
            }
            String trimmed = option.trim();
            if (!trimmed.isEmpty()) {
                cleaned.add(trimmed);
            }
        }
        return List.copyOf(cleaned);
    }
}
