package com.summit.lx.workflow.infrastructure.policy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.summit.core.tool.ToolDefinition;
import com.summit.core.tool.ToolExecution;
import com.summit.core.tool.ToolExecutor;
import com.summit.lx.toolcall.application.convert.ToolCallConverter;
import com.summit.lx.toolcall.domain.model.ToolCallKind;
import com.summit.lx.user_configs.application.service.SettingsProvider;
import com.summit.lx.user_configs.application.vo.SettingsView;
import com.summit.lx.user_configs.domain.model.BrowserSettings;
import com.summit.lx.workflow.application.decision.ApprovalCardRegistrar;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 浏览器敏感操作审批的判定口径：参数里看得出的敏感动作（页面脚本 / 自动提交表单）才登记审批卡，
 * 普通填表与导航等不打扰用户。
 */
class BrowserActionApprovalPolicyTest {

    private static final String FILL = "mcp_lingxi-browser_browser_fill";
    private static final String EVALUATE = "mcp_lingxi-browser_browser_evaluate";
    private static final String BATCH = "mcp_lingxi-browser_browser_batch";

    private final ObjectMapper mapper = new ObjectMapper();
    private final ApprovalCardRegistrar registrar = mock(ApprovalCardRegistrar.class);
    private final SettingsProvider settings = mock(SettingsProvider.class);

    private BrowserActionApprovalPolicy policy(boolean confirmSensitiveActions) {
        BrowserSettings browserSettings = BrowserSettings.builder()
                .confirmSensitiveActions(confirmSensitiveActions)
                .build();
        when(settings.current()).thenReturn(Optional.of(
                SettingsView.builder().browserSettings(browserSettings).build()));
        return new BrowserActionApprovalPolicy(mapper, settings, registrar, new ToolCallConverter(mapper));
    }

    private ToolExecution call(String toolName, String args) {
        return ToolExecution.builder()
                .id("call-1")
                .args(args)
                .toolDefinition(ToolDefinition.builder().id(toolName).name(toolName)
                        .executor(mock(ToolExecutor.class)).maxOutput(100).timeout(5L).build())
                .build();
    }

    @Test
    void gatesScriptEvaluationAndAutoSubmit() {
        BrowserActionApprovalPolicy policy = policy(true);

        assertNotNull(policy.onBeforeToolExecution(call(EVALUATE, "{\"expression\":\"document.title\"}")));
        verify(registrar).register(any(), eq(ToolCallKind.BROWSER), eq("浏览器操作审批"),
                argThat(content -> content.contains("执行页面脚本") && content.contains("document.title")));

        assertNotNull(policy.onBeforeToolExecution(
                call(FILL, "{\"selector\":\"#q\",\"value\":\"x\",\"submit\":true}")));
        verify(registrar).register(any(), eq(ToolCallKind.BROWSER), eq("浏览器操作审批"),
                argThat(content -> content.contains("填写并提交表单") && content.contains("selector: #q")));
    }

    @Test
    void leavesPlainFillAndNavigationAlone() {
        BrowserActionApprovalPolicy policy = policy(true);

        assertNull(policy.onBeforeToolExecution(call(FILL, "{\"selector\":\"#q\",\"value\":\"x\"}")));
        assertNull(policy.onBeforeToolExecution(call("mcp_lingxi-browser_browser_navigate",
                "{\"url\":\"https://example.test\"}")));
        assertNull(policy.onBeforeToolExecution(call(BATCH,
                "{\"actions\":[{\"tool\":\"browser_navigate\",\"args\":{\"url\":\"https://a.test\"}},"
                        + "{\"tool\":\"browser_fill\",\"args\":{\"selector\":\"#q\",\"value\":\"x\"}}]}")));
        verify(registrar, never()).register(any(), any(), any(), any());
    }

    @Test
    void gatesBatchOnlyWhenAStepIsSensitive() {
        BrowserActionApprovalPolicy policy = policy(true);

        assertNotNull(policy.onBeforeToolExecution(call(BATCH,
                "{\"actions\":[{\"tool\":\"browser_fill\",\"args\":{\"selector\":\"#q\","
                        + "\"value\":\"x\",\"submit\":\"true\"}},{\"tool\":\"browser_evaluate\","
                        + "\"args\":{\"expression\":\"1+1\"}}]}")));
        verify(registrar).register(any(), eq(ToolCallKind.BROWSER), eq("浏览器操作审批"),
                argThat(content -> content.contains("批量操作页面")
                        && content.contains("填写并提交表单 ×1、执行页面脚本 ×1")));
    }

    @Test
    void scalesBatchSensitiveCountByItemsLength() {
        BrowserActionApprovalPolicy policy = policy(true);

        assertNotNull(policy.onBeforeToolExecution(call(BATCH,
                "{\"items\":[{\"q\":1},{\"q\":2},{\"q\":3}],"
                        + "\"actions\":[{\"tool\":\"browser_evaluate\","
                        + "\"args\":{\"expression\":\"fill({{json:q}})\"}}]}")));
        verify(registrar).register(any(), eq(ToolCallKind.BROWSER), eq("浏览器操作审批"),
                argThat(content -> content.contains("批量操作页面")
                        && content.contains("执行页面脚本 ×3")));
    }

    @Test
    void doesNothingWhenConfirmationIsOff() {
        BrowserActionApprovalPolicy policy = policy(false);

        assertNull(policy.onBeforeToolExecution(call(EVALUATE, "{\"expression\":\"document.title\"}")));
        verify(registrar, never()).register(any(), any(), any(), any());
    }

    @Test
    void staysOutOfTheWayOfNonBrowserTools() {
        BrowserActionApprovalPolicy policy = policy(true);

        assertNull(policy.onBeforeToolExecution(call("mcp_other_browser_evaluate",
                "{\"expression\":\"document.title\"}")));
        assertNull(policy.onBeforeToolExecution(call("execute_command", "{\"command\":\"dir\"}")));
        assertTrue(policy.order() < 0);
    }
}
