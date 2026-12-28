package com.summit.lx.workflow.infrastructure.tools.require_choice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.anno.Tool;
import com.summit.core.anno.type.*;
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
import com.summit.lx.workflow.infrastructure.tools.arguments.ChoiceQuestionArgument;
import com.summit.lx.workflow.infrastructure.tools.arguments.ToolArgumentReader;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Component;

/** 提问先登记准备槽位，避免执行尚未退出就接受回答。 */
@RequiredArgsConstructor
@Component
@Tool(
    id = ToolCatalog.REQUIRE_CHOICE,
    name = ToolCatalog.REQUIRE_CHOICE,
    executor = RequireChoiceToolExecutor.class,
    description = "Ask the user a clarifying, decision, or missing-input question mid-task and suspend execution until they answer, then continue in the same run. Prefer this tool over ending your turn with plain-text questions whenever user input, form field values, or a choice is needed to proceed (for manual browser page actions like login/CAPTCHA/2FA/password/payment, call browser_wait_user instead). Omit options when collecting free-text input; when several independent questions or fields are needed, call this tool multiple times in the SAME response so the user can answer them together before execution resumes.",
    parameters = @ObjectValue(
        properties = {
            @ToolProperty(key = "question", value = @Value(
                type = ValueType.STRING)),
            @ToolProperty(key = "options", value = @Value(
                type = ValueType.ARRAY,
                arrayValue = @ArrayValue(itemType = ScalarType.STRING)))
        },
        required = {"question"}),
    concurrentPolicy = ConcurrentPolicy.SERIAL,
    hasSideEffects = false,
    maxOutput = 1_000,
    timeout = 30_000L)
public class RequireChoiceToolExecutor implements ToolExecutor {

    private final ToolCallRegistrar registrar;
    private final ToolCallConverter converter;
    private final ObjectMapper mapper;

    @Override
    public @NonNull ToolExecuteResult execute(ToolExecution execution) {
        ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "interactive user questioning");
        if (unattended != null) {
            return unattended;
        }
        try {
            ChoiceQuestionArgument args = ToolArgumentReader.read(execution.getArgs(), ChoiceQuestionArgument.class);
            long executionId = Long.parseLong(execution.getExecutionId());
            long sessionId = ExecutionIdentity.sessionId(execution);
            String toolCallId = execution.getId();

            registrar.registerPromise(ToolCallRegisterCommand.promise(
                    toolCallId, sessionId, executionId, "require_choice", ToolCallKind.CHOICE,
                    args.getQuestion(),
                    converter.choiceContent(args.getQuestion(), args.getOptions()),
                    converter.rawInput(execution.getArgs())));
            return ToolExecuteResult.promise("Waiting for the user.");
        } catch (Exception e) {
            return ToolExecuteResult.err(e.getMessage());
        }
    }
}
