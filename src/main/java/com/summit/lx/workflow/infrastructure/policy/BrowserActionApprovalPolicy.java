package com.summit.lx.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.runtime.loop.LoopInterceptor;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecuteResult;
import com.summit.core.tool.ToolExecution;
import com.summit.lx.execution.UnattendedGuard;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.workflow.application.decision.ApprovalCardRegistrar;
import com.summit.lx.workflow.infrastructure.tools.browser.BuiltinBrowserTools;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 浏览器敏感操作审批：开启「敏感操作前确认」后，内置浏览器 MCP 的自动提交与脚本执行先登记审批卡。
 *
 * <p><b>判据只看工具名与参数</b>：内置浏览器服务的记录名决定工具名前缀，动作名决定这一次调用要不要
 * 人工确认。审批通过后重放的那次调用直接走执行器，不再经过本策略，因此这里放行就等于那一次调用被放行。</p>
 *
 * <p><b>与内置浏览器服务的分工</b>：参数里看得出的敏感动作（页面脚本、自动提交表单）在调用前就能判定，
 * 在此登记审批卡；只有页面 DOM 才认得出的「填的是不是密码框」留在服务侧拦截，两者不重复判同一个事实。
 * 未带 {@code sessionId} 的外部 MCP 客户端不受本策略约束（它不经过执行链），仍由服务侧本地闸门拦截。</p>
 */
@Component
@RequiredArgsConstructor
public class BrowserActionApprovalPolicy implements LoopInterceptor {

    private final ObjectMapper objectMapper;
    private final SettingsProvider settingsProvider;
    private final ApprovalCardRegistrar approvalCards;
    private final ToolCallConverter converter;

    /** 待审批的敏感动作：审批卡展示的动作名与目标摘要。 */
    private record SensitiveAction(String label, String target) {
    }

    /** 与文件越界审批（-800）互不相干，给出自己的次序；并列先后取决于 Spring 注入顺序，不可依赖。 */
    @Override
    public int order() {
        return -700;
    }

    @Override
    public ToolExecuteResult onBeforeToolExecution(ToolExecution execution) {
        ToolDefinition<?> definition = execution.getToolDefinition();
        String name = definition == null ? null : definition.name();
        if (!BuiltinBrowserTools.isBrowserTool(name)) {
            return null;
        }
        String shortName = BuiltinBrowserTools.shortName(name);
        // browser_wait_user 属于显式人工介入等待，不依赖「敏感操作前确认」开关，始终走 PROMISE 挂起。
        if ("browser_wait_user".equals(shortName)) {
            ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "browser manual user handoff");
            if (unattended != null) {
                return unattended;
            }
            JsonNode args = readArgs(execution.getArgs());
            String instruction = text(args, "instruction");
            if (instruction.isEmpty()) {
                instruction = "请完成当前页面操作";
            }
            String tabId = text(args, "tabId");
            approvalCards.register(execution, ToolCallKind.BROWSER_WAIT_USER, "等待页面操作",
                    converter.browserWaitUserContent(instruction, tabId));
            return ToolExecuteResult.promise("Waiting for user to complete manual browser action: " + instruction);
        }
        if (!confirmSensitiveActions()) {
            return null;
        }
        SensitiveAction action = classify(shortName, execution.getArgs());
        if (action == null) {
            return null;
        }
        ToolExecuteResult unattended = UnattendedGuard.reject(execution.getAttributes(), "browser action approval (" + action.label() + ")");
        if (unattended != null) {
            return unattended;
        }
        approvalCards.register(execution, ToolCallKind.BROWSER, "浏览器操作审批",
                converter.browserContent(action.label(), action.target(), execution.getArgs()));
        return ToolExecuteResult.promise("Browser action has not been executed yet; waiting for user approval: " + action.label());
    }

    private boolean confirmSensitiveActions() {
        return settingsProvider.current()
                .map(SettingsView::browserSettings)
                .map(BrowserSettings::getConfirmSensitiveActions)
                .orElse(false);
    }

    /** 判定这次内置浏览器调用是否敏感；不属于敏感操作返回 {@code null}（策略不参与）。 */
    private SensitiveAction classify(String shortName, String argsJson) {
        JsonNode args = readArgs(argsJson);
        return switch (shortName) {
            case "browser_evaluate" -> new SensitiveAction("执行页面脚本", text(args, "expression"));
            case "browser_fill" -> submitFlag(args)
                    ? new SensitiveAction("填写并提交表单", fillTarget(args)) : null;
            case "browser_batch" -> batchTarget(args);
            default -> null;
        };
    }

    /** 批量动作只在含有脚本执行或自动提交的步骤时才敏感；其余动作不弹卡。 */
    private SensitiveAction batchTarget(JsonNode args) {
        JsonNode actions = args.path("actions");
        if (!actions.isArray()) {
            return null;
        }
        int submit = 0;
        int evaluate = 0;
        for (JsonNode step : actions) {
            String tool = step.path("tool").asText();
            if ("browser_evaluate".equals(tool)) {
                evaluate++;
            } else if ("browser_fill".equals(tool) && submitFlag(step.path("args"))) {
                submit++;
            }
        }
        if (submit == 0 && evaluate == 0) {
            return null;
        }
        JsonNode items = args.path("items");
        int repeat = items.isArray() && !items.isEmpty() ? items.size() : 1;
        List<String> parts = new ArrayList<>();
        if (submit > 0) {
            parts.add("填写并提交表单 ×" + (submit * repeat));
        }
        if (evaluate > 0) {
            parts.add("执行页面脚本 ×" + (evaluate * repeat));
        }
        return new SensitiveAction("批量操作页面", String.join("、", parts));
    }

    /** 填写的目标摘要：有 locator 就列出来；批量填表列出首个字段；都没有说明是当前聚焦元素。 */
    private String fillTarget(JsonNode args) {
        String locator = locatorText(args);
        if (!locator.isEmpty()) {
            return locator;
        }
        JsonNode fields = args.path("fields");
        if (fields.isArray() && !fields.isEmpty()) {
            String first = locatorText(fields.get(0));
            return "批量填写 " + fields.size() + " 个字段；首个目标：" + (first.isEmpty() ? "未知" : first);
        }
        return "当前聚焦元素";
    }

    private String locatorText(JsonNode args) {
        List<String> parts = new ArrayList<>();
        for (String key : List.of("selector", "ref", "label", "placeholder")) {
            String value = text(args, key);
            if (!value.isEmpty()) {
                parts.add(key + ": " + value);
            }
        }
        return String.join("，", parts);
    }

    /** 模型下发的布尔参数可能写成字符串，与服务侧同一宽容口径判「是否要提交表单」。 */
    private boolean submitFlag(JsonNode args) {
        JsonNode node = args.path("submit");
        return node.isBoolean() ? node.booleanValue() : node.isTextual() && "true".equalsIgnoreCase(node.asText().trim());
    }

    private String text(JsonNode args, String field) {
        JsonNode node = args.path(field);
        return node.isTextual() ? node.asText().trim() : "";
    }

    private JsonNode readArgs(String argsJson) {
        if (argsJson == null || argsJson.isBlank()) {
            return objectMapper.createObjectNode();
        }
        try {
            JsonNode node = objectMapper.readTree(argsJson);
            return node == null ? objectMapper.createObjectNode() : node;
        } catch (Exception unreadable) {
            return objectMapper.createObjectNode();
        }
    }
}
